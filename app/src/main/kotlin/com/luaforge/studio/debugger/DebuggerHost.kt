package com.luaforge.studio.debugger

import android.content.Context
import com.androlua.LuaActivity
import com.androlua.LuaSessionHook
import com.luaforge.studio.utils.LogCatcher
import com.luajava.LuaState
import java.io.File

/**
 * 调试浮窗宿主。
 *
 * ## 架构(重构后)
 *
 * 原来浮窗的**全部逻辑**都在 `assets/debugger.lua`(413 行):建视图、拖动、
 * 弹菜单、缓冲区、print 接管,全靠 Lua + luajava 反射拼出来。每一次样式设置
 * 都要 `pcall(function() x:setY(...) end)` 兜底,因为 luajava 的属性赋值在
 * 既无 setter 又无同名字段时会抛 "not a field"。
 *
 * 现在界面与缓冲都在 Kotlin([DebugFloatingView] / [DebugWindow]),Lua 侧只留
 * 一小段桥接脚本,职责仅剩一件:**接管 `_G.print` 与 `_G.onError`** ——
 * 这件事只能由 Lua 自己做。
 *
 * ## 与 MCP 的契约保持不变
 *
 * MCP 的 `debugger_status` / `debugger_outputs` / `debugger_clear` 这几个工具
 * 通过运行实例上的 Lua 全局 `__lfDebugger.prints`(表)读数据。这是既有契约,
 * 改掉要同时动 MCP 侧,所以桥接脚本仍然维护这个表 ——
 * 它是"给 MCP 看的镜像",界面渲染用 Kotlin 侧的 [DebugWindow]。
 *
 * ## 为什么保留 Lua 桥而不是全 Kotlin
 *
 * `print` 是 Lua 全局函数,只有 Lua 侧能替换。Kotlin 无法拦截一次 Lua 函数
 * 调用 —— 除非改 Lua VM。所以最小桥接是必要的,但要压到最少。
 */
object DebuggerHost : LuaSessionHook {

    private const val TAG = "DebuggerHost"

    /** 每个运行会话对应的浮窗实例。 */
    private val windows = HashMap<LuaState, DebugWindow>()

    @Volatile
    private var appContext: Context? = null

    /** 主线程 Handler:浮窗的显示/移除都必须回到主线程执行。 */
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    @Synchronized
    fun install(context: Context) {
        appContext = context.applicationContext
        LuaActivity.addSessionHook(this)
    }

    /**
     * Lua 侧桥接脚本。
     *
     * 只做三件事:
     * 1. 接管 `_G.print` / `_G.onError`,把内容交给 [DebugWindow];
     * 2. 维护 `__lfDebugger.prints` 这张表(MCP 的既有契约);
     * 3. 暴露 `__lfDebuggerDump` / `__lfDebuggerCount` / `__lfDebuggerClear`。
     *
     * 所有界面与缓冲都委托给 `__lfDebug`(Kotlin 侧注入的对象),
     * 这里不再有任何 View 操作。
     */
    private const val BRIDGE = """
-- 浮窗对象由 Kotlin 侧放在 __lfDebugWindow 全局里。
-- 这里用 local 别名收窄作用域,脚本结束时不会残留。
local window = __lfDebugWindow
local old_print = _G.print
local old_onError = _G.onError
local prints = {}
local MAX = 2000

local function push(s)
  local n = #prints + 1
  prints[n] = s
  if n > MAX then table.remove(prints, 1) end
end

-- 接管 print:先记进 MCP 镜像表,再转给 Kotlin 侧缓冲
_G.print = function (...)
  local n = select('#', ...)
  local buf = ''
  for i = 1, n do
    buf = buf .. tostring((select(i, ...)))
    if i < n then buf = buf .. '    ' end
  end
  push(buf)
  pcall(function () window:onPrint(buf) end)
  -- 刻意**不**把内容回传给宿主 Activity 的 sendMsg:
  -- 那条链最终会弹一个 Toast,高频 print 会重现"每条日志一个 Toast"的卡顿
  -- (编辑器内运行卡顿的主因之一)。浮窗本身就是展示出口。
end

-- 只接管 onError,不改写全局 error()(那会破坏 pcall/assert 语义)
_G.onError = function (...)
  local parts = {}
  for i = 1, select('#', ...) do
    parts[i] = tostring((select(i, ...)))
  end
  local joined = table.concat(parts, '  ')
  push(joined)
  pcall(function () window:onPrint(joined) end)
  if old_onError then pcall(old_onError, ...) end
end

-- 暴露给 MCP 的只读入口(契约不变)
_G.__lfDebugger = { prints = prints }
_G.__lfDebuggerDump = function ()
  local out = {}
  for i = 1, #prints do out[i] = prints[i] end
  return out
end
_G.__lfDebuggerCount = function () return #prints end
_G.__lfDebuggerClear = function ()
  for i = #prints, 1, -1 do prints[i] = nil end
  pcall(function () window:onClear() end)
  return true
end
_G.__lfDebuggerOldPrint = old_print
"""

    private const val DESTROY = """
if _G.__lfDebuggerOldPrint then
  _G.print = _G.__lfDebuggerOldPrint
  _G.__lfDebuggerOldPrint = nil
end
_G.__lfDebugger = nil
_G.__lfDebuggerDump = nil
_G.__lfDebuggerCount = nil
_G.__lfDebuggerClear = nil
"""

    override fun onSessionStart(
        L: LuaState,
        luaDir: String,
        luaPath: String,
        debugMode: Boolean,
        toolLaunch: Boolean
    ) {
        // 仅调试运行;工具型启动(布局助手预览)不注入浮窗
        if (toolLaunch || !debugMode) return
        val context = appContext ?: return
        // 仅真实项目会话:布局预览等私有目录不注入
        if (!File(luaDir, "settings.json").exists()) return

        val window = DebugWindow(context)
        synchronized(windows) { windows[L] = window }

        try {
            synchronized(L) {
                // 把 Kotlin 侧的浮窗对象放进全局,桥接脚本从那里取 ——
                // 避免脚本里出现长串类名。
                L.pushJavaObject(window)
                L.setGlobal("__lfDebugWindow")

                val bytes = BRIDGE.toByteArray(Charsets.UTF_8)
                if (L.LloadBuffer(bytes, "debugger_bridge") == 0) {
                    if (L.pcall(0, 0, 0) != 0) {
                        LogCatcher.e(TAG, "调试桥接注入执行失败: ${L.toString(-1)}")
                    }
                } else {
                    LogCatcher.e(TAG, "调试桥接注入编译失败: ${L.toString(-1)}")
                }
                L.setTop(0)
            }

            // 浮窗显示在主线程。
            //
            // 注意:onSessionStart 在 LuaActivity.registerRunning() **之前**被调用
            // (见 LuaActivity 第 307 行与 312 行),此刻按 luaDir 还查不到实例。
            // 所以这里 post 到主线程队列,等页面注册完成后再取。
            mainHandler.post {
                val activity = LuaActivity.getActivityByLuaDir(luaDir)
                if (activity == null) {
                    LogCatcher.w(TAG, "未找到运行中的页面,浮窗跳过显示: $luaDir")
                } else {
                    window.show(activity, dp(context, 12f).toInt(), dp(context, 120f).toInt())
                }
            }
        } catch (e: Exception) {
            LogCatcher.e(TAG, "调试浮窗注入失败", e)
        }
    }

    override fun onSessionEnd(L: LuaState) {
        val window = synchronized(windows) { windows.remove(L) }
        try {
            synchronized(L) {
                val bytes = DESTROY.toByteArray(Charsets.UTF_8)
                if (L.LloadBuffer(bytes, "debugger_destroy") == 0) {
                    L.pcall(0, 0, 0)
                }
                L.setTop(0)
            }
        } catch (e: Exception) {
            LogCatcher.w(TAG, "移除调试桥接失败: ${e.message}")
        }
        // 浮窗移除必须在主线程
        mainHandler.post { window?.dismiss() }
    }

    /** 供 MCP 或其它组件读取某个会话的缓冲。 */
    fun windowOf(L: LuaState): DebugWindow? = synchronized(windows) { windows[L] }

    private fun dp(context: Context, v: Float): Float =
        v * context.resources.displayMetrics.density
}
