package com.luaforge.studio.debugger

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import com.luaforge.studio.utils.LogCatcher
import java.util.ArrayDeque

/**
 * 调试浮窗的运行时状态与交互。
 *
 * ## 职责
 *
 * - 持有 print/onError 的输出缓冲(有界);
 * - 管理浮窗的显示与移除;
 * - 提供"查看输出/查看变量/清空"的菜单。
 *
 * ## 与原 `debugger.lua` 的差异
 *
 * 原实现**接管 Lua 全局 `print`**:所有输出先落到 Lua 侧缓冲,再转给宿主。
 * 那意味着每条 print 都要穿过一层 Lua 函数调用 + 一次跨语言调用。
 *
 * Kotlin 版改为:浮窗只提供**接收与展示**的接口,print 的接管仍然发生在
 * Lua 侧(见 DebuggerHost 的注入脚本)—— 因为只有 Lua 侧才能替换 `_G.print`。
 * 但缓冲与去重放在 Kotlin,避免高频 print 时在 Lua 里反复操作长表。
 *
 * ## 缓冲策略
 *
 * 用 [ArrayDeque] 环形裁剪到 [MAX_LINES]。原实现在 Lua 里用 `table.remove(t, 1)`,
 * 每次都是 O(n) 搬移;ArrayDeque 的头尾操作都是 O(1),高频输出下差别明显。
 */
class DebugWindow(private val context: Context) {

    /** 输出缓冲(有界)。 */
    private val lines = ArrayDeque<String>()

    /** 浮窗视图;null 表示尚未显示或已移除。 */
    private var floatingView: DebugFloatingView? = null

    /** 宿主 Activity(用于挂 DecorView)。 */
    private var host: Activity? = null

    /** 当前是否处于错误态(影响浮球配色)。 */
    private var errorMode = false

    /** 已接收行数(用于状态展示,MCP 也有读取)。 */
    val lineCount: Int get() = lines.size

    /** 当前错误态。 */
    val isErrorMode: Boolean get() = errorMode

    /**
     * 显示浮窗。
     *
     * 幂等:已经显示时只更新状态,不重复添加 View(重复添加会叠出多个胶囊)。
     */
    fun show(activity: Activity, x: Int = 0, y: Int = 0) {
        host = activity
        if (floatingView == null) {
            floatingView = DebugFloatingView(activity).also { view ->
                view.onCardClick = { anchor -> showMenu(anchor) }
                view.setState(if (errorMode) "ERR" else "LOG", colorForState())
            }
        }
        floatingView?.attach(activity, x, y)
    }

    /** 移除浮窗并释放视图。幂等。 */
    fun dismiss() {
        floatingView?.detach()
        floatingView = null
        host = null
    }

    /**
     * 追加一行输出。
     *
     * 超出上限时丢弃最旧的一行 —— 长跑项目里 print 会无限增长,
     * 不裁剪的话既占内存又拖慢界面。
     */
    fun append(line: String) {
        lines.addLast(line)
        while (lines.size > MAX_LINES) {
            lines.removeFirst()
        }
        // 出现错误特征时把胶囊切到错误色,便于一眼看出"运行出问题了"
        if (!errorMode && looksLikeError(line)) {
            setErrorMode(true)
        }
    }

    /**
     * 供 Lua 桥接脚本回调:收到一条输出。
     *
     * 命名与 lua 脚本里的 `window:onPrint(s)` 对应 —— luajava 按方法名调用,
     * 名字必须一致。
     */
    fun onPrint(line: String) {
        append(line)
    }

    /** 供 Lua 桥接脚本回调:清空缓冲(与 MCP 的 debugger_clear 同源)。 */
    fun onClear() {
        clear()
    }

    /** 显式设置错误态。 */
    fun setErrorMode(isError: Boolean) {
        errorMode = isError
        floatingView?.setState(if (isError) "ERR" else "LOG", colorForState())
    }

    /** 取全部输出(供 MCP 读取)。 */
    fun snapshot(): List<String> = lines.toList()

    /** 取尾部若干行。 */
    fun tail(limit: Int): List<String> {
        if (limit >= lines.size) return lines.toList()
        return lines.toList().subList(lines.size - limit, lines.size)
    }

    /** 清空缓冲。 */
    fun clear() {
        lines.clear()
        setErrorMode(false)
    }

    /**
     * 弹出功能菜单。
     *
     * ## 为什么不用 PopupMenu
     *
     * 浮窗挂在**运行界面**的 DecorView 上,而运行界面(LuaActivity)没有在
     * manifest 里指定主题,用的是系统默认 `Theme.DeviceDefault.Light.DarkActionBar`
     * —— 它不含 AppCompat 属性。`androidx.appcompat.widget.PopupMenu.show()`
     * 会去 inflate `abc_popup_menu_item_layout`,该布局引用 `?attr/actionBarSize`
     * 一类的 AppCompat 属性,在系统默认主题下解析失败,抛:
     *
     *     InflateException: Failed to resolve attribute at index 1
     *     TypedArray.getLayoutDimension → MarginLayoutParams.<init>
     *
     * 换句话说,只要在运行界面里用 AppCompat 的弹出菜单就会崩,
     * 与本项目是否正常无关 —— 这是主题不匹配的必然结果。
     *
     * 这里改用自绘的 PopupWindow:纯代码构建、不加载任何 XML 布局、
     * 不依赖主题属性,所以在任何主题下都能用。
     */
    private fun showMenu(anchor: View) {
        val activity = host ?: return

        val container = android.widget.LinearLayout(context).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            setPadding(0, dp(4), 0, dp(4))
            // 圆角 + 描边,视觉上接近原菜单
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(Color.WHITE)
                setStroke(dp(1), 0x22000000)
            }
            elevation = dp(4).toFloat()
        }

        val popup = android.widget.PopupWindow(
            container,
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
            true
        ).apply {
            isOutsideTouchable = true
            // 不设 backgroundDrawable 时,点击外部无法关闭
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        }

        fun addItem(label: String, action: () -> Unit) {
            val item = android.widget.TextView(context).apply {
                text = label
                setTextColor(0xFF202124.toInt())
                textSize = 14f
                setPadding(dp(20), dp(12), dp(20), dp(12))
                isClickable = true
                setOnClickListener {
                    popup.dismiss()
                    action()
                }
            }
            container.addView(item)
        }

        addItem("Show prints") { showOutputDialog(activity) }
        addItem("Clear") { clear() }

        // 贴在浮球下方;空间不足时向上弹
        popup.showAsDropDown(anchor, 0, dp(4))
    }

    private fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).toInt()

    /** 展示输出列表。 */
    private fun showOutputDialog(activity: Activity) {
        val content = if (lines.isEmpty()) {
            "(no output yet)"
        } else {
            lines.joinToString("\n")
        }
        com.google.android.material.dialog.MaterialAlertDialogBuilder(activity)
            .setTitle("Prints (${lines.size})")
            .setMessage(content)
            .setPositiveButton("Clear") { _, _ -> clear() }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun colorForState(): Int =
        if (errorMode) DebugFloatingView.PILL_COLOR_ERROR else DebugFloatingView.DEFAULT_PRIMARY

    /** 粗略判断一行是否像错误。只用于切换胶囊配色,不参与过滤。 */
    private fun looksLikeError(line: String): Boolean =
        ERROR_MARKERS.any { line.contains(it, ignoreCase = true) }

    companion object {
        private const val MENU_PRINTS = 100
        private const val MENU_CLEAR = 101

        /** 缓冲上限。与原实现的 MAX_PRINTS 一致(2000)。 */
        const val MAX_LINES = 2000

        private val ERROR_MARKERS = listOf(
            "error", "exception", "traceback", "failed",
            "错误", "失败", "异常"
        )
    }
}
