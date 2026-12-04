package com.luaforge.studio.utils

import android.content.Context
import java.io.File

/**
 * 应用所有运行期产物的路径**唯一来源**。
 *
 * ## 为什么要有这个对象
 *
 * 1.7.0 之前这些路径散落在十几个文件里(`LogConfig`、`RuntimeLog`、`BuildLogger`、
 * `CrashRecorder`、`McpTools`、`loadlayout.lua`、`loadlayout2.lua`…),每一处都是
 * 硬编码字符串。结果是改一次目录要全仓库搜替换,且很容易漏掉 Lua 侧那份,变成
 * "Kotlin 写进新目录、Lua 写进老目录"的双写。
 *
 * 现在统一约定为:
 *
 * ```
 * /storage/emulated/0/LuaForge-Studio/
 *   logs/
 *     luaforge.log       运行日志(LogCatcher + RuntimeLog 共用)
 *     build/             每次构建的独立过程日志
 *     crash/             未捕获异常的完整堆栈
 *     screenshot/        capture_screen 的 PNG
 *   build/               APK 等构建产物
 *   backup/              项目备份
 *   project/             项目库(路径可由设置覆盖)
 * ```
 *
 * ## 降级策略
 *
 * 外部目录在未授予「所有文件访问权限」时不可写(Android 11+ 分存储)。此时各
 * `*Dir()` 会回退到应用私有目录 `filesDir/logs/<子目录>`,**不丢数据**。
 * 判断顺序与 [LogCatcher] 一致:先看父目录(容器根)是否可写,再看子目录能否创建。
 *
 * ## 使用约定
 *
 * - 需要写文件时用 `xxxDir(context)`,它保证返回的目录**存在且可写**;
 * - 需要读文件时用 `xxxDir(context)`,再自行判断文件是否存在(读不要求可写);
 * - 不要在别处再拼 `"/storage/emulated/0/LuaForge-Studio/..."`,包括 Lua 脚本 ——
 *   Lua 侧用 `luajava.bindClass("com.luaforge.studio.utils.AppPaths")` 取。
 */
object AppPaths {

    /** 外部存储上的应用容器根(与历史版本一致)。 */
    const val EXTERNAL_ROOT = "/storage/emulated/0/LuaForge-Studio"

    /** 容器根的上一级(用于判断外部目录是否真的可用)。 */
    private const val EXTERNAL_SD = "/storage/emulated/0"

    /** 日志根目录名(位于容器根与私有 `filesDir` 之下同名)。 */
    const val LOGS_DIR_NAME = "logs"

    /** 运行日志文件名。 */
    const val RUNTIME_LOG_NAME = "luaforge.log"

    /** 外部日志根目录。 */
    val externalLogsDir: File get() = File(EXTERNAL_ROOT, LOGS_DIR_NAME)

    // ------------------------------------------------------------------
    // 目录解析
    // ------------------------------------------------------------------

    /**
     * 日志根目录:外部优先(可建可写),否则回退 `filesDir/logs`。
     *
     * @return 已确保存在的目录
     */
    @JvmStatic
    fun logsDir(context: Context): File =
        resolve(File(externalLogsDir), File(context.filesDir, LOGS_DIR_NAME))

    /** 构建过程日志目录。 */
    @JvmStatic
    fun buildLogDir(context: Context): File = child(context, "build")

    /** 崩溃记录目录(不再需要写外部存储权限之外的任何东西)。 */
    @JvmStatic
    fun crashDir(context: Context): File = child(context, "crash")

    /** 截图目录。 */
    @JvmStatic
    fun screenshotDir(context: Context): File = child(context, "screenshot")

    /** 运行日志文件。 */
    @JvmStatic
    fun runtimeLogFile(context: Context): File = File(logsDir(context), RUNTIME_LOG_NAME)

    /** 旧版运行日志位置(仅在迁移时用于判断/搬运)。 */
    @JvmStatic
    fun legacyRuntimeLogFile(): File = File(EXTERNAL_ROOT, RUNTIME_LOG_NAME)

    /** 旧版构建日志目录。 */
    @JvmStatic
    fun legacyBuildLogDir(): File = File(EXTERNAL_ROOT, "buildlogs")

    /** 旧版崩溃记录目录。 */
    @JvmStatic
    fun legacyCrashDir(): File = File(EXTERNAL_ROOT, "crash")

    /** 旧版截图目录。 */
    @JvmStatic
    fun legacyScreenshotDir(): File = File(EXTERNAL_ROOT, "screenshot")

    // ------------------------------------------------------------------
    // 迁移
    // ------------------------------------------------------------------

    /**
     * 把旧版散落在容器根的日志/崩溃/截图**移动**到 `logs/` 下。
     *
     * 只在外部目录可写时执行;移动失败按"复制后删除",都失败就保留原处不动 ——
     * 宁可留着一份旧的,也不能把用户的历史现场弄丢。
     *
     * 幂等:目标已存在且大小不为 0 时跳过,不覆盖。
     *
     * @return 实际迁移的条目数
     */
    @JvmStatic
    fun migrateLegacyLayout(context: Context): Int {
        val logs = logsDir(context)
        // 只有落到外部目录时才迁移 —— 私有目录本来就没有旧布局
        if (!logs.absolutePath.startsWith(EXTERNAL_SD)) return 0

        var moved = 0

        // 1) 运行日志文件
        val oldLog = legacyRuntimeLogFile()
        val newLog = runtimeLogFile(context)
        if (oldLog.isFile && (!newLog.exists() || newLog.length() == 0L)) {
            if (moveFile(oldLog, newLog)) moved++
        }

        // 2) 目录:buildlogs -> logs/build,crash -> logs/crash,screenshot -> logs/screenshot
        moved += mergeDir(legacyBuildLogDir(), buildLogDir(context))
        moved += mergeDir(legacyCrashDir(), crashDir(context))
        moved += mergeDir(legacyScreenshotDir(), screenshotDir(context))

        if (moved > 0) {
            LogCatcher.i("AppPaths", "已迁移 $moved 个旧路径条目到 ${logs.absolutePath}")
        }
        return moved
    }

    // ------------------------------------------------------------------
    // 内部实现
    // ------------------------------------------------------------------

    /** 子目录;父目录由 [logsDir] 保证存在。 */
    private fun child(context: Context, name: String): File {
        val dir = File(logsDir(context), name)
        if (!dir.exists()) runCatching { dir.mkdirs() }
        return dir
    }

    /**
     * 解析"外部优先"的目录。
     *
     * 判断用的是**能否创建/写入**而不是 `Environment.getExternalStorageState()`:
     * 后者只反映介质挂载状态,拿不到 Android 11 分存储下的写权限结论。
     */
    private fun resolve(external: File, fallback: File): File {
        if (canUse(external)) return external
        if (!fallback.exists()) runCatching { fallback.mkdirs() }
        return fallback
    }

    private fun canUse(dir: File): Boolean = try {
        val sd = File(EXTERNAL_SD)
        if (!sd.exists() || !sd.canWrite()) {
            false
        } else {
            if (!dir.exists()) dir.mkdirs()
            dir.isDirectory && dir.canWrite()
        }
    } catch (_: Throwable) {
        false
    }

    /** 单文件移动;跨分区时退化复制 + 删除。 */
    private fun moveFile(from: File, to: File): Boolean {
        val parent = to.parentFile
        if (parent != null && !parent.exists()) runCatching { parent.mkdirs() }
        return try {
            if (from.renameTo(to)) true
            else {
                from.copyTo(to, overwrite = true)
                from.delete()
                true
            }
        } catch (_: Throwable) {
            false
        }
    }

    /** 把 `from` 目录下所有文件并入 `to`(不覆盖同名非空文件)。 */
    private fun mergeDir(from: File, to: File): Int {
        if (!from.isDirectory) return 0
        if (!to.exists()) runCatching { to.mkdirs() }
        val files = from.listFiles() ?: return 0
        var n = 0
        for (f in files) {
            val dst = File(to, f.name)
            if (dst.exists() && dst.length() > 0) continue
            if (f.isDirectory) {
                n += mergeDir(f, dst)
            } else if (moveFile(f, dst)) {
                n++
            }
        }
        // 目录空了就删掉,避免容器根长期留着空壳
        runCatching { if (from.listFiles()?.isEmpty() == true) from.delete() }
        return n
    }
}
