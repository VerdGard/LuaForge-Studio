package com.luaforge.studio.utils

import android.content.Context
import androidx.annotation.Keep
import java.io.File

/**
 * 运行期产物路径的**core 侧**解析入口。
 *
 * ## 为什么 core 里还要有一份
 *
 * app 模块有更完整的 `AppPaths`,但 core 不能反向依赖 app(会成环),而
 * core 自己与随包 Lua 脚本都需要知道:
 *
 * - 运行日志写哪儿(`RuntimeLog`);
 * - 布局属性告警追加到哪个文件(`loadlayout.lua` 与 `layouthelper` 下的脚本);
 * - 崩溃记录放哪儿。
 *
 * 因此这里提供一份**最小**实现,目录布局与 app 侧 `AppPaths` 保持一致:
 *
 * ```
 * <容器根>/logs/luaforge.log
 * <容器根>/logs/crash/
 * ```
 *
 * ## Lua 侧怎么用
 *
 * ```lua
 * local ok, LfPaths = pcall(function()
 *   return luajava.bindClass("com.luaforge.studio.utils.LfPaths")
 * end)
 * local logPath = ok and LfPaths.logFile(activity) or "/storage/emulated/0/LuaForge-Studio/logs/luaforge.log"
 * ```
 *
 * 用 `pcall` 包住是必要的:用户把脚本拷到别的运行时里跑时类不存在,不能因此报错。
 */
@Keep
object LfPaths {

    /** 容器根。 */
    const val ROOT = "/storage/emulated/0/LuaForge-Studio"

    /** 日志子目录名。 */
    const val LOGS = "logs"

    /** 外部日志目录。 */
    private val externalLogs: File get() = File(ROOT, LOGS)

    /**
     * 解析日志目录:外部可写用它,否则回退 `filesDir/logs`。
     *
     * @param context 可为 null(纯 Java 调用场景),为 null 时一律返回外部路径
     */
    @JvmStatic
    @JvmOverloads
    fun logsDir(context: Context? = null): File {
        val ext = externalLogs
        val usable = try {
            val sd = File("/storage/emulated/0")
            if (!sd.exists() || !sd.canWrite()) {
                false
            } else {
                if (!ext.exists()) ext.mkdirs()
                ext.isDirectory && ext.canWrite()
            }
        } catch (_: Throwable) {
            false
        }
        if (usable || context == null) return ext
        val fallback = File(File(context.filesDir, LOGS), "")
        if (!fallback.exists()) fallback.mkdirs()
        return fallback
    }

    /** 运行日志文件路径(字符串形式,Lua 侧直接 `io.open`)。 */
    @JvmStatic
    @JvmOverloads
    fun logFile(context: Context? = null): String =
        File(logsDir(context), "luaforge.log").absolutePath

    /** 崩溃记录目录。 */
    @JvmStatic
    @JvmOverloads
    fun crashDir(context: Context? = null): File = File(logsDir(context), "crash")

    /** 构建过程日志目录。 */
    @JvmStatic
    @JvmOverloads
    fun buildLogDir(context: Context? = null): File = File(logsDir(context), "build")

    /** 截图目录。 */
    @JvmStatic
    @JvmOverloads
    fun screenshotDir(context: Context? = null): File = File(logsDir(context), "screenshot")
}
