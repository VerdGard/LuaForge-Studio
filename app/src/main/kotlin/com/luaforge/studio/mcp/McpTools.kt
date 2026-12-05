package com.luaforge.studio.mcp

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Base64
import androidx.core.content.FileProvider
import com.androlua.LuaActivity
import com.androlua.LuaFunctionRegistrar
import com.androlua.LuaLexer
import com.androlua.LuaTokenTypes
import com.luaforge.studio.build.PackageMode
import com.luaforge.studio.langs.lua.tools.CompleteHashmapUtils
import com.luaforge.studio.session.SessionHooks
import com.luaforge.studio.ui.editor.backupProject
import com.luaforge.studio.ui.editor.buildProject
import com.luaforge.studio.ui.editor.getAppNameFromSettings
import com.luaforge.studio.ui.editor.viewmodel.EditorViewModel
import com.luaforge.studio.ui.project.TemplateItem
import com.luaforge.studio.ui.settings.SettingsManager
import com.luaforge.studio.utils.AppPaths
import com.luaforge.studio.utils.ConsoleUtil
import com.luaforge.studio.utils.FileUtil
import com.luaforge.studio.utils.JsonUtil
import com.luaforge.studio.utils.LogCatcher
import com.luaforge.studio.utils.LogFileAccess
import com.luaforge.studio.utils.LuaParserUtil
import com.luaforge.studio.utils.ProjectFileIO
import com.luaforge.studio.utils.ProjectUtil
import com.luaforge.studio.utils.SettingsFile
import com.luaforge.studio.widget.BuiltinWidgets
import com.luajava.LuaObject
import com.luajava.LuaState
import com.luajava.LuaStateFactory
import dalvik.system.DexClassLoader
import java.io.File
import java.lang.reflect.Constructor
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.Locale
import java.util.zip.ZipFile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * MCP 工具集:把编辑器的全部能力(读写代码、调试运行、编译构建、日志等)暴露为 MCP 工具。
 *
 * 所有实现都复用应用内已有逻辑,不重复造轮子:
 * - 打开/切换文件、格式化、保存 → [EditorBridge] 上的 EditorViewModel
 * - 构建 / 备份 → `ui/editor/EditorFunctions.kt`
 * - 导入分析 → LuaLexer + classMap.dat
 */
object McpTools {

    private const val TAG = "McpTools"
    private const val LOG_FILE_PATH =
        AppPaths.EXTERNAL_ROOT + "/" + AppPaths.LOGS_DIR_NAME + "/" + AppPaths.RUNTIME_LOG_NAME
    private const val MAX_READ_BYTES = 2 * 1024 * 1024

    /** 等待编辑器控件就绪的重试次数与间隔(open_file / goto_line 共用)。 */
    private const val CURSOR_MOVE_ATTEMPTS = 10
    private const val CURSOR_MOVE_INTERVAL_MS = 50L

    /**
     * `luaforge.log` 的时间头格式。
     *
     * `SimpleDateFormat` 非线程安全,而 [parseLogLines] 在 IO 线程池上可能并发调用,
     * 用 ThreadLocal 各持一份。
     */
    private val LOG_TIME_FORMAT = object : ThreadLocal<java.text.SimpleDateFormat>() {
        override fun initialValue() =
            java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault())
    }

    /** call_global_util 的分隔字符串实参类型推断。 */
    private val INTEGER_ARG = Regex("^[+-]?\\d+$")
    private val DECIMAL_ARG = Regex("^[+-]?(?:\\d+\\.\\d*|\\.\\d+|\\d+)(?:[eE][+-]?\\d+)?$")

    /**
     * 能由 JSON / 字面量表达的形参类型;其余(控件、Java 对象、LuaObject 等)无法经 MCP 传参。
     *
     * 注意 KClass.java 给的是原始类型(int/long...),装箱类型要另取 javaObjectType:
     * 两者都列进来,否则形参写成 java.lang.Integer 的方法会被误判为不可调用。
     */
    private val SCALAR_PARAM_TYPES: Set<Class<*>> = setOf(
        String::class.java,
        Any::class.java,
        Number::class.java,
        Int::class.java, Int::class.javaObjectType,
        Long::class.java, Long::class.javaObjectType,
        Double::class.java, Double::class.javaObjectType,
        Float::class.java, Float::class.javaObjectType,
        Short::class.java, Short::class.javaObjectType,
        Byte::class.java, Byte::class.javaObjectType,
        Boolean::class.java, Boolean::class.javaObjectType,
        Char::class.java, Char::class.javaObjectType
    )

    // ------------------------------------------------------------------
    // 工具清单
    // ------------------------------------------------------------------

    fun listTools(): JSONArray {
        val tools = JSONArray()
        tools.put(tool("list_projects", "列出所有项目(名称与路径)", obj()))

        tools.put(
            tool(
                "list_files",
                "列出项目或指定目录下的文件树",
                obj(
                    "path" to strProp("相对项目根目录的路径,缺省为项目根"),
                    "recursive" to boolProp("是否递归,默认 true"),
                    "maxEntries" to intProp("最多返回条目数,默认 500")
                )
            )
        )

        tools.put(
            tool(
                "read_file",
                "读取文本文件内容。默认返回 JSON(含行数/MD5 等元信息);" +
                    "raw=true 时直接把文件原文作为返回文本,不做转义,换行保持原样。" +
                    "大文件用 startLine/endLine 按行读取(1 起算,闭区间),避免整文件返回",
                obj(
                    "path" to strProp("文件路径(可相对项目根目录)"),
                    "startLine" to intProp("起始行号,1 起算;省略则从第 1 行"),
                    "endLine" to intProp("结束行号,含该行;省略则到文件末尾"),
                    "raw" to boolProp("true=返回文件原文(不转义、不包裹 JSON),默认 false"),
                    "withMd5" to boolProp("是否附带文件整体 MD5 与行数,默认 true")
                ),
                required = arrayOf("path")
            )
        )

        tools.put(
            tool(
                "write_file",
                "写入文本文件(自动创建父目录)。默认整体覆盖;" +
                    "mode=replaceLines 时用 startLine/endLine 按行替换;" +
                    "mode=append 时追加。可传 expectedMd5 / expectedLines 做写入前完整性校验,不符则拒绝写入",
                obj(
                    "path" to strProp("文件路径(可相对项目根目录)"),
                    "content" to strProp("写入内容"),
                    "mode" to strProp("overwrite(默认) / replaceLines / append"),
                    "startLine" to intProp("mode=replaceLines 时的起始行号,1 起算,必填"),
                    "endLine" to intProp("mode=replaceLines 时的结束行号,含该行;省略时仅替换 startLine 一行"),
                    "expectedMd5" to strProp("写入前文件期望 MD5,不符则拒绝写入"),
                    "expectedLines" to intProp("写入前文件期望行数,不符则拒绝写入")
                ),
                required = arrayOf("path", "content")
            )
        )

        tools.put(
            tool(
                "create_file",
                "新建文件,已存在时默认不覆盖",
                obj(
                    "path" to strProp("文件路径(可相对项目根目录)"),
                    "content" to strProp("初始内容,默认空"),
                    "overwrite" to boolProp("已存在时是否覆盖,默认 false")
                ),
                required = arrayOf("path")
            )
        )

        tools.put(
            tool(
                "delete_file",
                "删除文件或空目录",
                obj("path" to strProp("文件或目录路径")),
                required = arrayOf("path")
            )
        )

        tools.put(
            tool(
                "copy_file",
                "从其他项目(或其他目录)复制文件/目录到当前项目内。" +
                    "source 可为绝对路径,或 \"项目名/相对路径\"(相对项目根目录);" +
                    "传入 fromProject 时,source 相对该项目根解析。" +
                    "默认复制到当前项目根下的同名文件,可用 target 指定目标相对路径(项目内)。",
                obj(
                    "source" to strProp("源文件/目录路径:绝对路径、或相对 fromProject/项目根目录"),
                    "fromProject" to strProp("源所在项目名或路径,缺省先在项目根目录下按 source 查找"),
                    "target" to strProp("目标路径(项目内相对路径);缺省用源文件名置于项目根目录"),
                    "overwrite" to boolProp("目标已存在时是否覆盖,默认 false"),
                    "recursive" to boolProp("复制目录时是否递归,默认 true")
                ),
                required = arrayOf("source")
            )
        )


        tools.put(
            tool(
                "get_project_info",
                "获取项目信息(settings.json、文件数量、图标等)",
                obj("path" to strProp("项目路径,缺省为当前打开的项目"))
            )
        )

        tools.put(tool("get_editor_state", "获取编辑器状态:已打开标签、活动文件、未保存改动", obj()))

        tools.put(
            tool(
                "open_file",
                "在编辑器中打开文件",
                obj(
                    "path" to strProp("文件路径(可相对项目根目录)"),
                    "line" to intProp("打开后跳转的行号(可选,从 1 开始)"),
                    "column" to intProp("与 line 配合的列号(可选,从 0 开始)")
                ),
                required = arrayOf("path")
            )
        )

        tools.put(
            tool(
                "set_editor_content",
                "替换当前活动文件的全部内容并落盘",
                obj("content" to strProp("新的完整内容")),
                required = arrayOf("content")
            )
        )

        tools.put(
            tool(
                "insert_text",
                "在当前活动文件的光标处插入文本",
                obj("text" to strProp("要插入的文本")),
                required = arrayOf("text")
            )
        )

        tools.put(tool("save_files", "保存所有已修改的文件", obj()))
        tools.put(tool("format_code", "格式化当前活动文件", obj()))

        tools.put(
            tool(
                "compile_file",
                "编译单个 .lua/.aly 文件(等价于编辑器“编译文件”)。默认在验证成功后删除 .luac/.alyc 产物,避免污染项目",
                obj(
                    "path" to strProp("文件路径,缺省为当前活动文件"),
                    "keepOutput" to boolProp("true=保留编译产物(.luac/.alyc),默认 false 即验证后删除")
                )
            )
        )

        tools.put(
            tool(
                "build_apk",
                "构建项目为已签名 APK(与编辑器“构建”一致),返回输出路径",
                obj(
                    "path" to strProp("项目路径,缺省为当前项目"),
                    "packageMode" to strProp(
                        "构建方式:enc(普通加密) / dex(脚本并入 dex) / " +
                            "so(脚本追加到原生库)。dex 与 so 的产物中不含 lua 源文件。" +
                            "省略时用「设置 → 构建」里的当前选择。"
                    )
                )
            )
        )

        tools.put(
            tool(
                "run_project",
                "调试运行项目:启动 LuaActivity 加载 main.lua。默认只启动(供后续 wait_for_text / check_screen);" +
                    "若传 stop=true 则在 waitMs 后抓取 capture 指定内容、结束运行并退回编辑界面,一次性拿到本次运行信息。" +
                    "项目已在运行时先结束旧实例再启动新的(始终只有一个运行页面);传 reuse=true 则直接复用运行中的实例不重启",
                obj(
                    "path" to strProp("项目路径,缺省为当前项目"),
                    "waitMs" to intProp("启动后等待多少毫秒再抓取输出;缺省时 stop=true 用 1500,否则 0;上限 60000"),
                    "capture" to strProp(
                        "抓取内容,逗号分隔: debugger(调试浮窗缓冲) / errors(日志中的错误) / log(日志尾部);" +
                            "默认 debugger,errors"
                    ),
                    "clearLogs" to boolProp("启动前先清空 luaforge.log,便于取得本次运行的干净现场,默认 false"),
                    "captureLines" to intProp("errors/log 抓取的最大行数,默认 200"),
                    "stop" to boolProp("抓取后结束运行并退回编辑界面,默认 false(保持 run 后界面可继续断言)"),
                    "returnToEditor" to boolProp("stop=true 时结束后回到编辑界面,默认 true"),
                    "reuse" to boolProp(
                        "项目已在运行时是否直接复用该实例、不重新启动,默认 false。" +
                            "默认会先结束旧实例再启动新的 —— 否则会叠加第二个运行页面," +
                            "且后续 capture / 断言可能命中旧实例的旧会话"
                    )
                )
            )
        )

        tools.put(
            tool(
                "stop_project",
                "结束运行中的项目并回到编辑界面(可指定 page 或 path);用于 MCP 拿完信息后收尾",
                obj(
                    "page" to strProp("目标页面名(pageName),存在多个运行页面时用于精确指定"),
                    "path" to strProp("目标项目路径,缺省用当前打开的项目"),
                    "returnToEditor" to boolProp("结束后回到编辑界面,默认 true"),
                    "timeoutMs" to intProp("等待运行实例退出的毫秒数,默认 3000")
                )
            )
        )

        tools.put(
            tool(
                "install_apk",
                "唤起系统安装器安装指定 APK",
                obj("path" to strProp("APK 文件路径")),
                required = arrayOf("path")
            )
        )

        tools.put(
            tool(
                "backup_project",
                "备份项目到 LuaForge-Studio/backup 目录,返回备份文件路径",
                obj("path" to strProp("项目路径,缺省为当前项目"))
            )
        )

        tools.put(
            tool(
                "analyze_imports",
                "分析代码中用到的类,生成 import 语句列表",
                obj("content" to strProp("要分析的代码;缺省时分析当前活动文件"))
            )
        )

        tools.put(tool("list_widgets", "列出随 IDE 发布的内置控件(如 MaterialTextField),含短名、分类与可写属性", obj()))

        tools.put(
            tool(
                "list_project_libraries",
                "列出项目的原生库与三方库:lib/<abi>/*.so 与 libs/*.dex|jar,并返回设备首选 ABI",
                obj("path" to strProp("项目路径,缺省为当前打开的项目"))
            )
        )

        tools.put(
            tool(
                "get_logs",
                "读取应用调试日志(luaforge.log 原始文本)",
                obj("lines" to intProp("返回末尾行数,默认 200"))
            )
        )

        tools.put(
            tool(
                "list_build_logs",
                "列出每次构建的独立日志文件(按秒命名),最新在前",
                obj("limit" to intProp("最多返回条数,默认 20"))
            )
        )

        tools.put(
            tool(
                "read_build_log",
                "读取一次构建的完整过程日志(逐步耗时 + 失败处堆栈);不传 path 则读最近一次",
                obj(
                    "path" to strProp("日志文件名或绝对路径,缺省为最近一次构建"),
                    "maxChars" to intProp("最多读取字符数,默认 200000")
                )
            )
        )

        tools.put(
            tool(
                "get_editor_logs",
                "读取 luaforge.log 并按级别/tag/关键字过滤,返回时间、级别、tag、正文与异常栈。" +
                    "与 get_logs 的区别:get_logs 给原始文本尾部,这里给**结构化条目**(可精确按级别过滤)",
                obj(
                    "level" to strProp("最低级别 VERBOSE/DEBUG/INFO/WARN/ERROR,默认 VERBOSE"),
                    "tag" to strProp("标签子串过滤"),
                    "query" to strProp("正文或标签关键字过滤(忽略大小写)"),
                    "limit" to intProp("最多返回条数,默认 200")
                )
            )
        )

        tools.put(tool("get_settings", "读取当前应用设置(编辑器/主题等)", obj()))

        tools.put(
            tool(
                "dump_screen",
                "导出当前前台界面的控件树(调试运行后确认屏幕内容)",
                obj(
                    "includeInvisible" to boolProp("是否包含不可见控件,默认 false"),
                    "maxDepth" to intProp("最大递归深度,默认 40")
                )
            )
        )

        tools.put(
            tool(
                "capture_screen",
                "对当前前台界面截屏并保存为 PNG,返回文件路径/尺寸/文件大小;可选内联 base64。" +
                    "用于 run_project 之后确认界面究竟渲染出了什么 —— " +
                    "dump_screen 只给控件树,拿不到自绘内容、图片与颜色。",
                obj(
                    "maxWidth" to intProp("最长边像素上限,默认 1280;超过则等比缩放"),
                    "inline" to boolProp("是否在结果里内联 base64 PNG,默认 false(仅返回路径)"),
                    "path" to strProp(
                        "自定义输出文件路径;缺省写到 LuaForge-Studio/logs/screenshot/"
                    )
                )
            )
        )

        tools.put(
            tool(
                "check_screen",
                "按预期校验当前界面(文本/控件数量/错误弹窗),返回是否通过及差异",
                obj(
                    "expectTexts" to strProp("必须出现的文本,JSON 数组或换行/逗号分隔"),
                    "expectAnyOf" to strProp("至少出现一个的文本,JSON 数组或换行/逗号分隔"),
                    "absentTexts" to strProp("必须不出现的文本,JSON 数组或换行/逗号分隔"),
                    "minViews" to intProp("可见控件数量下限"),
                    "includeInvisible" to boolProp("是否包含不可见控件,默认 false")
                )
            )
        )

        tools.put(
            tool(
                "get_runtime_errors",
                "读取日志中的运行时错误(Lua 报错、布局加载失败等)",
                obj("lines" to intProp("返回末尾错误行数,默认 50"))
            )
        )

        tools.put(tool("clear_logs", "清空 luaforge.log,便于每次运行前取得干净的错误现场", obj()))

        tools.put(
            tool(
                "debugger_status",
                "调试浮窗(debugger.lua)状态:当前运行页面 / 项目 / 浮窗缓冲条数。" +
                    "用于确认调试运行是否已注入浮窗、以及是否有 print/报错现场可读",
                obj(
                    "page" to strProp("目标页面名(pageName),存在多个运行页面时用于精确指定"),
                    "path" to strProp("目标项目路径,缺省用当前打开的项目")
                )
            )
        )

        tools.put(
            tool(
                "debugger_outputs",
                "读取调试浮窗缓冲:项目运行期间经全局 print 与 Lua 报错(onError)汇入的全部条目。" +
                    "与 get_logs 读 luaforge.log 文本互补,这里读的是浮窗同源缓冲",
                obj(
                    "page" to strProp("目标页面名(pageName),存在多个运行页面时用于精确指定"),
                    "path" to strProp("目标项目路径,缺省用当前打开的项目"),
                    "limit" to intProp("返回最新条目数,默认 200"),
                    "keyword" to strProp("只返回包含该关键词的条目")
                )
            )
        )

        tools.put(
            tool(
                "debugger_clear",
                "清空调试浮窗缓冲(不动 luaforge.log),便于每次运行前取得干净的现场",
                obj(
                    "page" to strProp("目标页面名(pageName),存在多个运行页面时用于精确指定"),
                    "path" to strProp("目标项目路径,缺省用当前打开的项目")
                )
            )
        )

        tools.put(
            tool(
                "refresh_editor",
                "把磁盘上的最新内容重新载入编辑器(外部修改文件后强制刷新界面);缺省刷新全部已打开文件",
                obj("path" to strProp("文件路径,缺省刷新全部已打开文件"))
            )
        )

        tools.put(
            tool(
                "clean_compiled",
                "清理项目内的编译产物(.luac/.alyc)。compile_file 已默认自动清理,此工具用于清理历史残留",
                obj(
                    "path" to strProp("项目路径,缺省为当前项目"),
                    "dryRun" to boolProp("true=只列出不删除,默认 false")
                )
            )
        )

        tools.put(tool("get_selection", "读取编辑器当前选中的文本与光标位置", obj()))

        tools.put(
            tool(
                "editor_history",
                "撤销/重做当前活动文件的编辑",
                obj("action" to strProp("undo 或 redo,默认 undo")),
                required = arrayOf("action")
            )
        )

        tools.put(
            tool(
                "goto_line",
                "把光标移动到指定行(1 起算)",
                obj(
                    "line" to intProp("目标行号,1 起算"),
                    "column" to intProp("目标列号,0 起算,默认 0")
                ),
                required = arrayOf("line")
            )
        )

        tools.put(
            tool(
                "search_in_files",
                "在项目内按文本或正则搜索,返回命中的文件与行号",
                obj(
                    "path" to strProp("搜索目录,缺省为当前项目"),
                    "query" to strProp("搜索内容"),
                    "regex" to boolProp("true=按正则匹配,默认 false 字面量"),
                    "ignoreCase" to boolProp("是否忽略大小写,默认 true"),
                    "maxResults" to intProp("最多返回条数,默认 200")
                ),
                required = arrayOf("query")
            )
        )

        tools.put(
            tool(
                "read_files",
                "一次读取多个文本文件;支持 startLine/endLine 按行读取与 withMd5 校验",
                obj(
                    "paths" to strProp("文件路径列表,JSON 数组或换行分隔"),
                    "startLine" to intProp("起始行号(对所有文件生效),1 起算;省略则从第 1 行"),
                    "endLine" to intProp("结束行号(对所有文件生效),含该行;省略则到文件末尾"),
                    "withMd5" to boolProp("是否附带各文件整体 MD5,默认 true")
                ),
                required = arrayOf("paths")
            )
        )

        tools.put(
            tool(
                "replace_in_file",
                "在单个文件中替换文本(支持正则与出现次数断言)",
                obj(
                    "path" to strProp("文件路径"),
                    "find" to strProp("被替换内容"),
                    "replace" to strProp("替换为"),
                    "regex" to boolProp("true=按正则,默认 false"),
                    "ignoreCase" to boolProp("是否忽略大小写,默认 false"),
                    "expectCount" to intProp("期望出现次数,不符则不改写")
                ),
                required = arrayOf("path", "find", "replace")
            )
        )

        tools.put(
            tool(
                "replace_in_files",
                "在项目内批量替换文本,支持 dryRun 预览",
                obj(
                    "path" to strProp("项目或目录,缺省为当前项目"),
                    "find" to strProp("被替换内容"),
                    "replace" to strProp("替换为"),
                    "regex" to boolProp("true=按正则,默认 false"),
                    "ignoreCase" to boolProp("是否忽略大小写,默认 false"),
                    "dryRun" to boolProp("true=只统计不写入,默认 false")
                ),
                required = arrayOf("find", "replace")
            )
        )

        tools.put(
            tool(
                "rename_file",
                "重命名/移动文件或目录,并同步编辑器标签",
                obj(
                    "from" to strProp("原路径"),
                    "to" to strProp("新路径"),
                    "overwrite" to boolProp("目标已存在时是否覆盖,默认 false")
                ),
                required = arrayOf("from", "to")
            )
        )

        tools.put(
            tool(
                "make_directory",
                "创建目录(递归)",
                obj("path" to strProp("目录路径")),
                required = arrayOf("path")
            )
        )

        tools.put(
            tool(
                "file_info",
                "获取文件/目录信息(大小、修改时间、行数、MD5)",
                obj("path" to strProp("路径")),
                required = arrayOf("path")
            )
        )

        tools.put(
            tool(
                "check_syntax",
                "对 Lua/ALY 代码做语法检查,返回是否通过及错误行",
                obj(
                    "path" to strProp("文件路径;缺省时使用 content 或当前活动文件"),
                    "content" to strProp("直接检查的代码内容")
                )
            )
        )

        tools.put(
            tool(
                "wait_for_text",
                "轮询等待界面出现(或消失)指定文本,用于运行后确认界面就绪",
                obj(
                    "text" to strProp("等待出现的文本"),
                    "absent" to boolProp("true=等待该文本消失,默认 false"),
                    "timeoutMs" to intProp("超时毫秒,默认 10000,上限 60000"),
                    "intervalMs" to intProp("轮询间隔毫秒,默认 500")
                ),
                required = arrayOf("text")
            )
        )

        tools.put(tool("list_templates", "列出可用于新建项目的模板", obj()))

        tools.put(
            tool(
                "create_project",
                "按模板新建项目",
                obj(
                    "name" to strProp("项目名,缺省自动生成"),
                    "packageName" to strProp("包名,缺省由项目名推导"),
                    "template" to strProp("模板 zip 文件名(见 list_templates),缺省不使用模板"),
                    "debugMode" to boolProp("是否开启调试模式,默认 false"),
                    "globalUtils" to strProp("全局工具类列表,JSON 数组或换行分隔"),
                    "overwrite" to boolProp("同名项目存在时是否覆盖,默认 false")
                )
            )
        )

        tools.put(
            tool(
                "restore_backup",
                "把 backup 目录中的备份 zip 还原为项目",
                obj(
                    "backupPath" to strProp("备份 zip 路径"),
                    "projectName" to strProp("还原后的项目名,缺省由备份文件名推导"),
                    "overwrite" to boolProp("同名项目存在时是否覆盖,默认 false")
                ),
                required = arrayOf("backupPath")
            )
        )

        tools.put(
            tool(
                "list_global_utils",
                "查看项目 global_utils 配置,以及这些工具类在运行时会注册的 Lua 全局函数" +
                    "(参数、返回类型、是否自动注入 context、同名覆盖)",
                obj("path" to strProp("项目路径,缺省为当前打开的项目"))
            )
        )

        tools.put(
            tool(
                "call_global_util",
                "在运行中的项目里调用 global_utils 注册的 Lua 全局函数(需先 run_project)。" +
                    "与项目自身调用走同一条路径,因此需要项目正在运行",
                obj(
                    "name" to strProp("Lua 全局函数名,如 dp2px"),
                    "args" to strProp("实参:JSON 数组,或换行/逗号分隔的字符串(分隔形式会自动推断 number/boolean)"),
                    "page" to strProp("目标页面名(pageName),存在多个运行页面时用于精确指定"),
                    "path" to strProp("目标项目路径,缺省用当前打开的项目"),
                    "timeoutMs" to intProp("等待毫秒,默认 5000,上限 30000")
                ),
                required = arrayOf("name")
            )
        )

        tools.put(
            tool(
                "list_lib_classes",
                "查看用户导入 libs/ 中 .dex/.jar 内含的类;传 className 时额外返回该类的构造器/静态与实例方法/字段" +
                    "(类名离线即可列出;查看成员时优先复用运行实例的类加载器)",
                obj(
                    "path" to strProp("项目路径,缺省为当前打开的项目"),
                    "lib" to strProp("只看某个库(文件名,如 demo.jar)"),
                    "filter" to strProp("按类名子串过滤(忽略大小写)"),
                    "className" to strProp("全限定类名;指定后额外返回其成员"),
                    "page" to strProp("运行中的页面名,存在多个运行页面时用于精确指定"),
                    "maxResults" to intProp("每个库最多返回类数,默认 500")
                )
            )
        )

        tools.put(
            tool(
                "invoke_lib_method",
                "反射调用项目 libs/ 库内类的静态方法或构造器,支持基本类型/字符串参数",
                obj(
                    "className" to strProp("全限定类名,如 com.example.Foo"),
                    "method" to strProp("方法名;省略则视为构造器"),
                    "args" to strProp("实参:JSON 数组,或换行/逗号分隔的字符串(分隔形式会自动推断 number/boolean)"),
                    "constructor" to boolProp("为 true 时按构造器调用(忽略 method)"),
                    "page" to strProp("目标页面名(pageName),存在多个运行页面时用于精确指定"),
                    "path" to strProp("目标项目路径,缺省用当前打开的项目"),
                    "timeoutMs" to intProp("等待毫秒,默认 5000,上限 30000")
                ),
                required = arrayOf("className")
            )
        )

        tools.put(
            tool(
                "list_dev_docs",
                "列出随 IDE 打包的开发文档(开发文档目录 devdoc/)。" +
                    "开始写代码前应先调用本工具,再按需用 read_dev_doc 读取具体内容",
                obj()
            )
        )

        tools.put(
            tool(
                "read_dev_doc",
                "读取开发文档。**写 Lua/ALY 代码前应优先查文档**,而不是猜测 API:" +
                    "SKILL.md(控件复用铁律/运行时/工具清单)、MCP.md(MCP 协议与工具参考)、" +
                    "NETWORK.md(网络请求与防火墙限制)、" +
                    "WidgetsCatalog.md(全部内置控件索引)、RuntimeAPI.md(全局对象与工具类)、" +
                    "以及各控件/工具类的独立文档。省略 name 时返回目录与推荐阅读顺序",
                obj(
                    "name" to strProp(
                        "文档名,如 SKILL.md / MCP.md / NETWORK.md / WidgetsCatalog.md / " +
                            "RuntimeAPI.md / WidgetsCatalog.md;省略则返回文档目录"
                    ),
                    "startLine" to intProp("起始行号,1 起算;省略则从第 1 行"),
                    "endLine" to intProp("结束行号,含该行;省略则到文档末尾"),
                    "maxChars" to intProp("单次返回的最大字符数,默认 40000;超出请用 startLine/endLine 分段读取")
                )
            )
        )

        return tools
    }

    // ------------------------------------------------------------------
    // 调度
    // ------------------------------------------------------------------

    suspend fun call(context: Context, name: String, args: JSONObject): JSONObject {
        LogCatcher.i(TAG, "调用工具: $name")
        return try {
            when (name) {
                "list_projects" -> listProjects(context)
                "list_files" -> listFiles(context, args)
                "read_file" -> readFile(context, args)
                "write_file" -> writeFile(context, args)
                "create_file" -> createFile(context, args)
                "delete_file" -> deleteFile(context, args)
                "copy_file" -> copyFile(context, args)
                "get_project_info" -> getProjectInfo(context, args)
                "get_editor_state" -> getEditorState()
                "open_file" -> openFile(context, args)
                "set_editor_content" -> setEditorContent(context, args)
                "insert_text" -> insertText(args)
                "save_files" -> saveFiles()
                "format_code" -> formatCode()
                "refresh_editor" -> refreshEditor(context, args)
                "clean_compiled" -> cleanCompiled(context, args)
                "search_in_files" -> searchInFiles(context, args)
                "read_files" -> readFiles(context, args)
                "replace_in_file" -> replaceInFile(context, args)
                "replace_in_files" -> replaceInFiles(context, args)
                "rename_file" -> renameFile(context, args)
                "make_directory" -> makeDirectory(context, args)
                "file_info" -> fileInfo(context, args)
                "check_syntax" -> checkSyntax(context, args)
                "get_selection" -> getSelection()
                "editor_history" -> editorHistory(args)
                "goto_line" -> gotoLine(args)
                "wait_for_text" -> waitForText(args)
                "list_templates" -> listTemplates(context)
                "create_project" -> createProject(context, args)
                "restore_backup" -> restoreBackup(context, args)
                "compile_file" -> compileFile(context, args)
                "build_apk" -> buildApk(context, args)
                "run_project" -> runProject(context, args)
                "stop_project" -> stopProject(context, args)
                "install_apk" -> installApk(context, args)
                "backup_project" -> backupProjectTool(context, args)
                "analyze_imports" -> analyzeImports(context, args)
                "list_widgets" -> listWidgets()
                "list_project_libraries" -> listProjectLibraries(context, args)
                "get_logs" -> getLogs(context, args)
                "get_editor_logs" -> getEditorLogs(context, args)
                "list_build_logs" -> listBuildLogs(context, args)
                "read_build_log" -> readBuildLog(context, args)
                "get_settings" -> getSettings()
                "dump_screen" -> dumpScreen(args)
                "capture_screen" -> captureScreen(context, args)
                "check_screen" -> checkScreen(args)
                "get_runtime_errors" -> getRuntimeErrors(context, args)
                "clear_logs" -> clearLogs(context)
                "debugger_status" -> debuggerStatus(context, args)
                "debugger_outputs" -> debuggerOutputs(context, args)
                "debugger_clear" -> debuggerClear(context, args)
                "list_global_utils" -> listGlobalUtils(context, args)
                "call_global_util" -> callGlobalUtil(context, args)
                "list_lib_classes" -> listLibClasses(context, args)
                "invoke_lib_method" -> invokeLibMethod(context, args)
                "list_dev_docs" -> listDevDocs(context)
                "read_dev_doc" -> readDevDoc(context, args)
                else -> errorResult("未知工具: $name")
            }
        } catch (e: Exception) {
            LogCatcher.e(TAG, "工具 $name 执行异常", e)
            errorResult("执行失败: ${e.message}")
        }
    }

    // ------------------------------------------------------------------
    // 项目与文件
    // ------------------------------------------------------------------

    private suspend fun listProjects(context: Context): JSONObject {
        val projectsPath = FileUtil.getProjectsPath(context)
        val deferred = CompletableDeferred<List<com.luaforge.studio.ProjectItem>>()
        ProjectUtil.loadProjectsFromDirectory(projectsPath) { deferred.complete(it) }
        val items = withTimeoutOrNull(8000) { deferred.await() } ?: emptyList()

        val array = JSONArray()
        items.forEach { item ->
            array.put(
                JSONObject()
                    .put("name", item.name)
                    .put("path", item.path)
                    .put("modified", item.modifiedDate.time)
            )
        }
        return textResult(
            JSONObject()
                .put("projectsRoot", projectsPath)
                .put("count", items.size)
                .put("projects", array)
                .toString(2)
        )
    }

    private suspend fun listFiles(context: Context, args: JSONObject): JSONObject {
        val base = resolveProject(context, args.optString("path", ""))
        if (!base.exists()) return errorResult("路径不存在: ${base.absolutePath}")
        if (!isAllowed(context, base)) return errorResult("路径不在允许范围内: ${base.absolutePath}")

        val recursive = args.optBoolean("recursive", true)
        val maxEntries = args.optInt("maxEntries", 500).coerceIn(1, 5000)

        val entries = JSONArray()
        var truncated = false

        if (base.isFile) {
            entries.put(describe(base, base.parentFile ?: base))
        } else {
            val queue = ArrayDeque<File>()
            queue.add(base)
            var count = 0
            while (queue.isNotEmpty() && count < maxEntries) {
                val dir = queue.removeFirst()
                val children = dir.listFiles()?.sortedBy { it.name } ?: continue
                for (child in children) {
                    if (count >= maxEntries) {
                        truncated = true
                        break
                    }
                    entries.put(describe(child, base))
                    count++
                    if (recursive && child.isDirectory) queue.add(child)
                }
            }
        }

        return textResult(
            JSONObject()
                .put("path", base.absolutePath)
                .put("truncated", truncated)
                .put("entries", entries)
                .toString(2)
        )
    }

    private fun describe(file: File, base: File): JSONObject =
        JSONObject()
            .put("path", file.absolutePath)
            .put("relative", runCatching { file.relativeTo(base).path }.getOrDefault(file.name))
            .put("directory", file.isDirectory)
            .put("size", if (file.isFile) file.length() else 0L)

    /**
     * 读取文本文件。
     *
     * 两类返回:
     * - raw=true:直接把文件原文作为 MCP 的 text 内容返回,**不包 JSON、不做任何转义**,
     *   换行就是真实换行。这样调用方拿到什么就是文件里有什么,不会被 \n 二次转义。
     * - raw=false(默认):返回 JSON 元信息 + content 字段,便于与 file_info 一起做完整性校验。
     *
     * 大文件用 startLine/endLine 按行读取(1 起算,闭区间),无需整文件塞进上下文。
     */
    private suspend fun readFile(context: Context, args: JSONObject): JSONObject {
        val raw = args.optString("path", "")
        if (raw.isBlank()) return errorResult("缺少参数 path")
        val file = resolveProject(context, raw)
        if (!file.exists() || !file.isFile) return errorResult("文件不存在: ${file.absolutePath}")
        if (!isAllowed(context, file)) return errorResult("路径不在允许范围内: ${file.absolutePath}")
        if (file.length() > MAX_READ_BYTES) {
            return errorResult(
                "文件过大(${file.length()} 字节),超过 2MB 限制;" +
                    "请用 startLine/endLine 按行读取,或改用 search_in_files 定位"
            )
        }

        val content = withContext(Dispatchers.IO) {
            runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
        } ?: return errorResult("读取失败(可能是二进制文件): ${file.absolutePath}")

        // 按行切片:行号 1 起算、闭区间。末尾换行不加空行(lines() 已丢弃终止空串)。
        val totalLines = content.lineSequence().count()
        val startLine = if (args.has("startLine")) args.optInt("startLine", 1) else 1
        val endLine = if (args.has("endLine")) args.optInt("endLine", totalLines) else totalLines
        val rangeRequested = args.has("startLine") || args.has("endLine")

        val sliced: String
        val fromLine: Int
        val toLine: Int
        if (rangeRequested) {
            if (startLine < 1) return errorResult("startLine 必须 >= 1")
            if (endLine < startLine) return errorResult("endLine($endLine) 不能小于 startLine($startLine)")
            val lines = content.split("\n")
            // 去掉之前 split 产生的行尾 \r,统一以 \n 表达换行
            val from = (startLine - 1).coerceAtMost(lines.size)
            val to = endLine.coerceAtMost(lines.size)
            if (from >= lines.size) {
                return errorResult("startLine($startLine) 超出文件总行数($totalLines)")
            }
            sliced = lines.subList(from, to).joinToString("\n") { it.trimEnd('\r') }
            fromLine = from + 1
            toLine = to
        } else {
            sliced = content
            fromLine = 1
            toLine = totalLines
        }

        if (args.optBoolean("raw", false)) {
            return textResult(sliced)
        }

        val json = JSONObject()
            .put("path", file.absolutePath)
            .put("size", file.length())
            .put("totalLines", totalLines)
            .put("startLine", fromLine)
            .put("endLine", toLine)
            .put("returnedLines", sliced.lineSequence().count())
            .put("content", sliced)
        if (args.optBoolean("withMd5", true)) {
            json.put("md5", md5Of(content))
            json.put("sliceMd5", md5Of(sliced))
        }
        return textResult(json.toString())
    }

    /**
     * 写入文本文件。
     *
     * mode:
     * - overwrite(默认):整体覆盖
     * - replaceLines:用 startLine/endLine 闭区间替换为 content 指定的若干行
     * - append:追加到文件末尾
     *
     * 完整性校验:传 expectedMd5 / expectedLines 时,先比对写入前的文件状态,不符直接拒绝。
     * 这样 MCP 在"读一段 → 改一段 → 写回"的流程里能拦住并发改动导致的覆盖。
     */
    private suspend fun writeFile(context: Context, args: JSONObject): JSONObject {
        val raw = args.optString("path", "")
        if (raw.isBlank()) return errorResult("缺少参数 path")
        if (!args.has("content")) return errorResult("缺少参数 content")
        val file = resolveProject(context, raw)
        if (!isAllowed(context, file)) return errorResult("路径不在允许范围内: ${file.absolutePath}")

        val content = args.optString("content", "")
        val mode = args.optString("mode", "overwrite").trim().lowercase()
        if (mode !in setOf("overwrite", "replacelines", "append")) {
            return errorResult("不支持的 mode: $mode(可用 overwrite / replaceLines / append)")
        }

        val existing = if (file.exists() && file.isFile) {
            withContext(Dispatchers.IO) { runCatching { file.readText(Charsets.UTF_8) }.getOrNull() }
        } else null

        // 写入前完整性校验
        if (args.has("expectedMd5")) {
            val expected = args.optString("expectedMd5", "")
            val actual = existing?.let { md5Of(it) }
            if (actual == null) return errorResult("文件不存在,无法校验 expectedMd5: ${file.absolutePath}")
            if (!actual.equals(expected, ignoreCase = true)) {
                return errorResult("MD5 校验失败: 期望 $expected,实际 $actual(未做任何修改)")
            }
        }
        if (args.has("expectedLines")) {
            val expected = args.optInt("expectedLines", 0)
            val actual = existing?.lineSequence()?.count() ?: 0
            if (actual != expected) {
                return errorResult("行数校验失败: 期望 $expected,实际 $actual(未做任何修改)")
            }
        }

        val finalContent: String
        val replacedFrom: Int
        val replacedTo: Int
        when (mode) {
            "append" -> {
                finalContent = (existing ?: "") + content
                replacedFrom = 0
                replacedTo = 0
            }
            "replacelines" -> {
                if (!args.has("startLine")) return errorResult("mode=replaceLines 需要 startLine")
                val startLine = args.optInt("startLine", 1)
                if (startLine < 1) return errorResult("startLine 必须 >= 1")
                val oldLines = (existing ?: "").split("\n")
                if (startLine > oldLines.size + 1) {
                    return errorResult("startLine($startLine) 超出可写范围(当前 ${oldLines.size} 行)")
                }
                val endLine = if (args.has("endLine")) args.optInt("endLine", startLine) else startLine
                if (endLine < startLine) return errorResult("endLine($endLine) 不能小于 startLine($startLine)")
                val from = startLine - 1
                val to = endLine.coerceAtMost(oldLines.size)
                val newLines = if (content.isEmpty()) emptyList() else content.split("\n")
                val merged = ArrayList<String>(oldLines.size + newLines.size)
                merged.addAll(oldLines.subList(0, from))
                merged.addAll(newLines)
                if (to < oldLines.size) merged.addAll(oldLines.subList(to, oldLines.size))
                finalContent = merged.joinToString("\n")
                replacedFrom = startLine
                replacedTo = to
            }
            else -> {
                finalContent = content
                replacedFrom = 0
                replacedTo = 0
            }
        }

        withContext(Dispatchers.IO) {
            file.parentFile?.mkdirs()
            // 原子写 + 项目级锁:与编辑器保存、协同落盘互斥,避免交错写/半截文件
            ProjectFileIO.writeTextAtomic(file, finalContent, ProjectFileIO.lockForProjectFile(file))
        }
        // 该文件若正在编辑器中打开,必须把新内容推回编辑器;
        // 否则编辑器仍持有旧内容,用户之后一保存就会把外部写入覆盖掉。
        val synced = syncEditorIfOpen(file.absolutePath)
        // 协同共享端:把本次写入登记为变更,连接端据此实时同步
        val result = JSONObject()
            .put("path", file.absolutePath)
            .put("mode", mode)
            .put("bytes", finalContent.toByteArray(Charsets.UTF_8).size)
            .put("lines", finalContent.lineSequence().count())
            .put("md5", md5Of(finalContent))
            .put("editorSynced", synced)
            .put("message", "写入成功")
        if (mode == "replacelines") {
            result.put("replacedLines", JSONObject().put("from", replacedFrom).put("to", replacedTo))
        }
        return textResult(result.toString(2))
    }

    /**
     * 从其他项目/目录复制文件(或目录)到当前项目内。
     *
     * 源解析顺序:
     * 1. source 为绝对路径 → 直接使用;
     * 2. 传了 fromProject → 先按项目名在项目根下解析,否则当作路径;
     * 3. 否则先在项目根目录下按 source 相对路径查找,再回退到「项目名/相对路径」拆分解析。
     *
     * 目标始终限制在当前项目根目录内(isAllowed 校验),避免越界写入。
     */
    private suspend fun copyFile(context: Context, args: JSONObject): JSONObject {
        val rawSource = args.optString("source", "").trim()
        if (rawSource.isBlank()) return errorResult("缺少参数 source")

        val fromProject = args.optString("fromProject", "").trim()
        val overwrite = args.optBoolean("overwrite", false)
        val recursive = args.optBoolean("recursive", true)

        val source = resolveCopySource(context, rawSource, fromProject)
            ?: return errorResult("源路径不存在: $rawSource")
        if (!isAllowed(context, source)) return errorResult("源路径不在允许范围内: ${source.absolutePath}")

        // 目标:项目根目录内。target 缺省取源文件名
        val targetRaw = args.optString("target", "").ifBlank { source.name }
        val target = resolveProject(context, targetRaw)
        if (!isAllowed(context, target)) {
            return errorResult("目标路径不在允许范围内(仅允许项目内): ${target.absolutePath}")
        }

        if (!source.exists()) return errorResult("源路径不存在: ${source.absolutePath}")
        if (source.isDirectory && !recursive) {
            return errorResult("源为目录且 recursive=false: ${source.absolutePath}")
        }

        if (target.exists() && !overwrite) {
            return errorResult("目标已存在(overwrite=false): ${target.absolutePath}")
        }

        val copied = withContext(Dispatchers.IO) {
            runCatching {
                if (source.isDirectory) {
                    copyDirectory(source, target)
                } else {
                    target.parentFile?.mkdirs()
                    source.copyTo(target, overwrite = true)
                }
            }.getOrElse { e ->
                return@withContext e
            }
        }
        if (copied is Throwable) {
            return errorResult("复制失败: ${copied.message}")
        }

        val files = if (source.isDirectory) countFiles(target) else 1
        return textResult(
            JSONObject()
                .put("source", source.absolutePath)
                .put("target", target.absolutePath)
                .put("isDirectory", source.isDirectory)
                .put("filesCopied", files)
                .put("bytes", if (source.isDirectory) 0L else source.length())
                .put("message", "复制成功")
                .toString(2)
        )
    }

    /** 解析复制源:绝对路径优先,其次 fromProject,再次项目根与「项目名/子路径」。 */
    private fun resolveCopySource(context: Context, rawSource: String, fromProject: String): File? {
        val direct = File(rawSource)
        if (direct.isAbsolute) return direct

        val projectsRoot = projectsRoot(context)

        if (fromProject.isNotBlank()) {
            val projDir = run {
                val f = File(fromProject)
                if (f.isAbsolute) f else File(projectsRoot, fromProject)
            }
            val candidate = File(projDir, rawSource)
            if (candidate.exists()) return candidate
        }

        // 先按项目根下相对路径
        val inRoot = File(projectsRoot, rawSource)
        if (inRoot.exists()) return inRoot

        // 再按「项目名/子路径」拆分
        val firstSlash = rawSource.indexOf('/')
        if (firstSlash > 0) {
            val projName = rawSource.substring(0, firstSlash)
            val rest = rawSource.substring(firstSlash + 1)
            val candidate = File(File(projectsRoot, projName), rest)
            if (candidate.exists()) return candidate
        }
        return null
    }

    /** 递归复制目录(覆盖同名文件)。 */
    private fun copyDirectory(src: File, dst: File) {
        if (!dst.exists()) dst.mkdirs()
        src.listFiles()?.forEach { child ->
            val targetChild = File(dst, child.name)
            if (child.isDirectory) {
                copyDirectory(child, targetChild)
            } else {
                targetChild.parentFile?.mkdirs()
                child.copyTo(targetChild, overwrite = true)
            }
        }
    }

    /** 统计目录下文件数量。 */
    private fun countFiles(dir: File): Int {
        var count = 0
        val queue = ArrayDeque<File>()
        queue.add(dir)
        while (queue.isNotEmpty()) {
            val d = queue.removeFirst()
            d.listFiles()?.forEach { child ->
                if (child.isDirectory) queue.add(child) else count++
            }
        }
        return count
    }

    private suspend fun createFile(context: Context, args: JSONObject): JSONObject {
        val raw = args.optString("path", "")
        if (raw.isBlank()) return errorResult("缺少参数 path")
        val file = resolveProject(context, raw)
        if (!isAllowed(context, file)) return errorResult("路径不在允许范围内: ${file.absolutePath}")

        val overwrite = args.optBoolean("overwrite", false)
        val existedBefore = file.exists()
        if (existedBefore && !overwrite) {
            return errorResult("文件已存在(overwrite=false): ${file.absolutePath}")
        }

        val content = args.optString("content", "")
        withContext(Dispatchers.IO) {
            file.parentFile?.mkdirs()
            ProjectFileIO.writeTextAtomic(file, content, ProjectFileIO.lockForProjectFile(file))
        }
        // 覆盖已有文件时同样要刷新编辑器,避免旧缓冲区回写覆盖
        val synced = syncEditorIfOpen(file.absolutePath)
        return textResult(
            JSONObject()
                .put("path", file.absolutePath)
                .put("created", true)
                .put("overwritten", existedBefore)
                .put("editorSynced", synced)
                .toString(2)
        )
    }

    private suspend fun deleteFile(context: Context, args: JSONObject): JSONObject {
        val raw = args.optString("path", "")
        if (raw.isBlank()) return errorResult("缺少参数 path")
        val file = resolveProject(context, raw)
        if (!isAllowed(context, file)) return errorResult("路径不在允许范围内: ${file.absolutePath}")
        if (!file.exists()) return errorResult("路径不存在: ${file.absolutePath}")

        val deleted = withContext(Dispatchers.IO) { file.delete() }
        if (!deleted) {
            return errorResult("删除失败(目录非空或无权限): ${file.absolutePath}")
        }
        // 该文件若在编辑器中打开,需关闭标签;否则标签会指向已删除的文件
        val closed = closeEditorIfOpen(file.absolutePath)
        return textResult(
            JSONObject()
                .put("path", file.absolutePath)
                .put("deleted", true)
                .put("editorTabClosed", closed)
                .toString(2)
        )
    }

    private suspend fun getProjectInfo(context: Context, args: JSONObject): JSONObject {
        val project = resolveProjectPath(context, args.optString("path", ""))
            ?: return errorResult("无法确定项目路径,请先在前台打开项目或传入 path")
        if (!isAllowed(context, File(project))) return errorResult("路径不在允许范围内: $project")
        val info = ProjectUtil.getProjectInfo(project)

        // 注意:getProjectInfo 返回的 Map 里含 java.util.Date,JSONObject 无法直接序列化,
        // 这里显式挑出可序列化的字段逐项转换。
        val json = JSONObject()
        json.put("name", info["name"] ?: JSONObject.NULL)
        json.put("path", info["path"] ?: JSONObject.NULL)
        val lastModified = info["lastModified"]
        json.put(
            "lastModified",
            if (lastModified is java.util.Date) lastModified.time else JSONObject.NULL
        )
        json.put("hasIcon", info["hasIcon"] ?: false)
        json.put("fileCount", info["fileCount"] ?: 0)

        json.put("settings", toJsonSafe(info["settings"]))
        json.put("global_utils", toJsonSafe(info["global_utils"] ?: emptyList<Any>()))

        return textResult(json.toString(2))
    }

    // ------------------------------------------------------------------
    // 编辑器操作
    // ------------------------------------------------------------------

    private fun getEditorState(): JSONObject {
        val vm = EditorBridge.currentViewModel()
        if (vm == null) return errorResult("编辑器未打开")

        val openFiles = JSONArray()
        vm.openFiles.forEach { state ->
            openFiles.put(
                JSONObject()
                    .put("path", state.file.absolutePath)
                    .put("name", state.file.name)
                    .put("modified", state.isModified)
            )
        }
        val active = vm.activeFileState
        return textResult(
            JSONObject()
                .put("projectPath", EditorBridge.currentProjectPath() ?: "")
                .put("activeFile", active?.file?.absolutePath ?: JSONObject.NULL)
                .put("hasUnsavedChanges", active?.isModified ?: false)
                .put("openFiles", openFiles)
                .toString(2)
        )
    }

    // EditorViewModel.openFile 标注了 @RequiresApi(VANILLA_ICE_CREAM);编辑器界面本身也仅在
    // API 34+ 可用,这里显式抑制 NewApi 提示(非编译错误)。
    @Suppress("NewApi")
    private suspend fun openFile(context: Context, args: JSONObject): JSONObject {
        val vm = EditorBridge.currentViewModel() ?: return errorResult("编辑器未打开")
        val project = EditorBridge.currentProjectPath()
            ?: resolveProjectPath(context, "") ?: return errorResult("无法确定项目路径")

        val raw = args.optString("path", "")
        if (raw.isBlank()) return errorResult("缺少参数 path")
        val file = resolveProject(context, raw)
        if (!isAllowed(context, file)) return errorResult("路径不在允许范围内: ${file.absolutePath}")
        if (!file.exists() || !file.isFile) return errorResult("文件不存在: ${file.absolutePath}")

        withContext(Dispatchers.Main) {
            vm.openFile(file, project)
        }

        val line = args.optInt("line", 0)
        var jumped = false
        if (line > 0) {
            jumped = withContext(Dispatchers.Main) {
                moveCursorTo(vm, file.absolutePath, line, args.optInt("column", 0))
            }
        }
        return textResult(
            JSONObject()
                .put("opened", file.absolutePath)
                .put("line", line)
                .put("cursorMoved", jumped)
                .toString(2)
        )
    }

    /**
     * 把光标移到指定文件的活动编辑器上(1 起算行号)。
     *
     * openFile 内部是异步的,编辑器控件可能尚未创建或尚未切到目标文件,
     * 因此这里带重试地等待编辑器就绪;必须在主线程调用。
     *
     * @return 是否成功移动光标
     */
    private suspend fun moveCursorTo(
        vm: EditorViewModel,
        filePath: String,
        line: Int,
        column: Int
    ): Boolean {
        repeat(CURSOR_MOVE_ATTEMPTS) { attempt ->
            val active = vm.activeFileState
            if (active != null && active.file.absolutePath == filePath) {
                val editor = vm.getActiveEditor()
                if (editor != null) {
                    try {
                        val lineCount = editor.text.lineCount
                        val targetLine = (line - 1).coerceIn(0, maxOf(0, lineCount - 1))
                        val lineLength = editor.text.getColumnCount(targetLine)
                        val targetColumn = column.coerceAtLeast(0).coerceIn(0, lineLength)
                        editor.setSelection(targetLine, targetColumn)
                        return true
                    } catch (e: Exception) {
                        LogCatcher.e(TAG, "移动光标失败: $filePath", e)
                        return false
                    }
                }
            }
            if (attempt < CURSOR_MOVE_ATTEMPTS - 1) delay(CURSOR_MOVE_INTERVAL_MS)
        }
        return false
    }

    private suspend fun setEditorContent(context: Context, args: JSONObject): JSONObject {
        val vm = EditorBridge.currentViewModel() ?: return errorResult("编辑器未打开")
        if (!args.has("content")) return errorResult("缺少参数 content")
        val active = vm.activeFileState ?: return errorResult("没有活动文件")
        val file = active.file
        if (!isAllowed(context, file)) return errorResult("文件不在允许范围内: ${file.absolutePath}")

        val content = args.optString("content", "")
        withContext(Dispatchers.IO) {
            ProjectFileIO.writeTextAtomic(file, content, ProjectFileIO.lockForProjectFile(file))
        }
        val reloaded = withContext(Dispatchers.Main) { vm.reloadCurrentFile() }
        return textResult(
            JSONObject()
                .put("path", file.absolutePath)
                .put("reloaded", reloaded)
                .put("bytes", content.toByteArray(Charsets.UTF_8).size)
                .toString(2)
        )
    }

    /**
     * 关闭指定文件在编辑器中的标签(仅当它已打开)。
     *
     * 删除/重命名文件后必须调用,否则标签会指向已不存在的路径。
     */
    private suspend fun closeEditorIfOpen(filePath: String): Boolean {
        val vm = EditorBridge.currentViewModel() ?: return false
        return withContext(Dispatchers.Main) {
            val index = vm.openFiles.indexOfFirst { it.file.absolutePath == filePath }
            if (index < 0) return@withContext false
            runCatching { vm.closeFile(index) }.isSuccess
        }
    }

    private suspend fun insertText(args: JSONObject): JSONObject {
        val vm = EditorBridge.currentViewModel() ?: return errorResult("编辑器未打开")
        if (!args.has("text")) return errorResult("缺少参数 text")
        val text = args.optString("text", "")
        withContext(Dispatchers.Main) {
            vm.insertSymbolToCorrectEditor(text)
        }
        return textResult(JSONObject().put("inserted", text.length).toString(2))
    }

    private suspend fun saveFiles(): JSONObject {
        val vm = EditorBridge.currentViewModel() ?: return errorResult("编辑器未打开")
        val saved = withContext(Dispatchers.Main) { vm.saveAllFilesSilently() }
        return textResult(JSONObject().put("saved", saved).toString(2))
    }

    /**
     * 把磁盘内容推回编辑器(仅当该文件已在编辑器中打开)。
     *
     * write_file / create_file 等外部写入之后必须调用,否则编辑器缓冲区仍是旧内容,
     * 用户随后保存会把外部写入覆盖掉。
     */
    /**
     * 把磁盘上的最新内容同步到已打开的编辑器。
     *
     * 标记 `fromExternal = true`:这是 MCP 的外部写入,如果用户此刻正有未保存的编辑,
     * 不能静默覆盖 —— 由 [EditorViewModel.refreshEditorFromDisk] 登记冲突并交给用户裁决。
     * 返回 false 表示"没有覆盖缓冲区"(未打开 / 冲突被拦下),不是错误。
     */
    private suspend fun syncEditorIfOpen(filePath: String, source: String = "MCP 写入"): Boolean {
        val vm = EditorBridge.currentViewModel() ?: return false
        return withContext(Dispatchers.Main) {
            runCatching {
                vm.refreshEditorFromDisk(filePath, fromExternal = true, source = source)
            }.getOrDefault(false)
        }
    }

    private suspend fun refreshEditor(context: Context, args: JSONObject): JSONObject {
        val vm = EditorBridge.currentViewModel() ?: return errorResult("编辑器未打开")
        val raw = args.optString("path", "")

        // 缺省刷新全部已打开文件(统一回到"以磁盘为准")
        if (raw.isBlank()) {
            val refreshed = ArrayList<String>()
            for (state in vm.openFiles) {
                val path = state.file.absolutePath
                // 这是用户显式要求"以磁盘为准"的工具调用,不拦冲突
                val ok = withContext(Dispatchers.Main) {
                    runCatching { vm.refreshEditorFromDisk(path) }.getOrDefault(false)
                }
                if (ok) refreshed.add(path)
            }
            return textResult(
                JSONObject()
                    .put("refreshed", refreshed.size)
                    .put("paths", JSONArray(refreshed))
                    .put("editorSynced", refreshed.isNotEmpty())
                    .toString(2)
            )
        }

        val target = resolveProject(context, raw)
        if (!isAllowed(context, target)) return errorResult("路径不在允许范围内: ${target.absolutePath}")
        val ok = withContext(Dispatchers.Main) {
            runCatching { vm.refreshEditorFromDisk(target.absolutePath) }.getOrDefault(false)
        }
        return if (ok) {
            textResult(
                JSONObject()
                    .put("path", target.absolutePath)
                    .put("refreshed", true)
                    .put("editorSynced", true)
                    .toString(2)
            )
        } else {
            errorResult("刷新失败(文件未在编辑器中打开或不可读): ${target.absolutePath}")
        }
    }

    private suspend fun formatCode(): JSONObject {
        val vm = EditorBridge.currentViewModel() ?: return errorResult("编辑器未打开")
        withContext(Dispatchers.Main) { vm.formatCode() }
        return textResult(JSONObject().put("formatted", true).toString(2))
    }

    // ------------------------------------------------------------------
    // 编译 / 构建 / 运行 / 安装 / 备份
    // ------------------------------------------------------------------

    private suspend fun compileFile(context: Context, args: JSONObject): JSONObject {
        val vm = EditorBridge.currentViewModel()
        val raw = args.optString("path", "")
        val activeFile = vm?.activeFileState
        val file = when {
            raw.isNotBlank() -> resolveProject(context, raw)
            activeFile != null -> activeFile.file
            else -> return errorResult("缺少参数 path 且编辑器没有活动文件")
        }
        if (!isAllowed(context, file)) return errorResult("路径不在允许范围内: ${file.absolutePath}")
        if (!file.exists()) return errorResult("文件不存在: ${file.absolutePath}")

        val extension = file.extension.lowercase()
        if (extension != "lua" && extension != "aly") {
            return errorResult("只支持编译 .lua/.aly 文件,当前: .$extension")
        }

        // 先落盘,保证编译的是最新内容
        vm?.let { viewModel -> withContext(Dispatchers.Main) { viewModel.saveAllFilesSilently() } }

        val result = withContext(Dispatchers.IO) {
            var luaState: LuaState? = null
            try {
                val state = LuaStateFactory.newLuaState()
                luaState = state
                state.openLibs()
                val raw = ConsoleUtil.build(state, file.absolutePath)
                val table = raw as? Map<*, *>
                val path = table?.get("path") as? String
                val error = table?.get("error") as? String
                Pair(path, error)
            } catch (e: Exception) {
                LogCatcher.e(TAG, "编译失败: ${file.absolutePath}", e)
                Pair(null, e.message)
            } finally {
                try {
                    luaState?.let { state ->
                        state.gc(LuaState.LUA_GCCOLLECT, 1)
                        state.top = 0
                        // 私有实例必须显式关闭:否则每次 compile_file 都留下一整个
                        // Lua 虚拟机,直到终结器轮到为止(见 EditorFunctions 同名说明)
                        if (!state.isClosed) state.close()
                    }
                } catch (_: Exception) {
                }
            }
        }

        val (compiledPath, errorMsg) = result
        if (compiledPath == null) {
            return errorResult("编译失败: ${errorMsg ?: "未知错误"}")
        }

        // 编译产物(.luac/.alyc)只是语法验证的副产物,不参与项目构建;
        // 默认在验证成功后删除,避免残留污染项目目录。
        val keepOutput = args.optBoolean("keepOutput", false)
        val outputFile = File(compiledPath)
        val outputExists = outputFile.exists() && outputFile.isFile
        var deleted = false
        if (!keepOutput && outputExists && isCompiledArtifact(outputFile) && isAllowed(context, outputFile)) {
            deleted = withContext(Dispatchers.IO) { outputFile.delete() }
        }

        return textResult(
            JSONObject()
                .put("success", true)
                .put("source", file.absolutePath)
                .put("output", compiledPath)
                .put("outputExisted", outputExists)
                .put("outputDeleted", deleted)
                .put("outputKept", outputExists && !deleted)
                .put("note", if (deleted) "编译成功,产物已自动删除(keepOutput=true 可保留)" else "编译成功")
                .toString(2)
        )
    }

    /** 判断是否是编辑器编译产物(.luac/.alyc)。 */
    private fun isCompiledArtifact(file: File): Boolean {
        val name = file.name.lowercase()
        return name.endsWith(".luac") || name.endsWith(".alyc")
    }

    /**
     * 清理项目内的编译产物(.luac/.alyc)。
     *
     * 编译产物由 compile_file / 编辑器"编译文件"生成,不应留在项目里:
     * 它们既会污染文件树,也可能被后续打包误收。
     */
    private suspend fun cleanCompiled(context: Context, args: JSONObject): JSONObject {
        val project = resolveProjectPath(context, args.optString("path", ""))
            ?: return errorResult("无法确定项目路径,请先在前台打开项目或传入 path")
        if (!isAllowed(context, File(project))) return errorResult("路径不在允许范围内: $project")
        val dryRun = args.optBoolean("dryRun", false)

        val deleted = withContext(Dispatchers.IO) {
            val root = File(project)
            if (!root.exists() || !root.isDirectory) return@withContext null
            val artifacts = root.walk()
                .filter { it.isFile && isCompiledArtifact(it) }
                .toList()
            if (dryRun) {
                artifacts.map { it.absolutePath }
            } else {
                artifacts.filter { it.delete() }.map { it.absolutePath }
            }
        } ?: return errorResult("项目目录不存在: $project")

        return textResult(
            JSONObject()
                .put("projectPath", project)
                .put("dryRun", dryRun)
                .put("count", deleted.size)
                .put("files", JSONArray(deleted))
                .toString(2)
        )
    }

    private suspend fun buildApk(context: Context, args: JSONObject): JSONObject {
        val project = resolveProjectPath(context, args.optString("path", ""))
            ?: return errorResult("无法确定项目路径,请先在前台打开项目或传入 path")
        if (!isAllowed(context, File(project))) return errorResult("路径不在允许范围内: $project")
        if (!File(project, "main.lua").exists()) {
            return errorResult("项目缺少 main.lua: $project")
        }
        // 构建前先保存编辑器内的改动
        EditorBridge.currentViewModel()?.let { viewModel ->
            withContext(Dispatchers.Main) { viewModel.saveAllFilesSilently() }
        }

        // 构建方式:显式传参优先;未传时跟随「设置 → 构建」里的长期偏好
        // (1.7.1 起它不再是每次构建都要选一次的临时项)
        val modeArg = args.optString("packageMode", "").trim().lowercase(Locale.ROOT)
        val packageMode = when (modeArg) {
            "dex" -> PackageMode.DEX
            "so" -> PackageMode.SO
            "enc" -> PackageMode.PLAIN_ENC
            else -> SettingsManager.currentSettings.packageMode
        }

        val result = withContext(Dispatchers.IO) {
            buildProject(context, project, packageMode = packageMode)
        }
        return if (result.startsWith("error")) {
            errorResult(result)
        } else {
            textResult(
                JSONObject()
                    .put("success", true)
                    .put("projectPath", project)
                    .put("apkPath", result)
                    .put("appName", getAppNameFromSettings(project) ?: JSONObject.NULL)
                    .toString(2)
            )
        }
    }

    /**
     * 调试运行项目。
     *
     * 与编辑器「运行」按钮同一条启动路径(Intent → LuaActivity 加载 main.lua),区别在于按需在
     * 运行一段时间后抓取输出、结束运行并退回编辑界面,便于 MCP 一次性拿到本次运行的信息。
     */
    private suspend fun runProject(context: Context, args: JSONObject): JSONObject {
        val project = resolveProjectPath(context, args.optString("path", ""))
            ?: return errorResult("无法确定项目路径,请先在前台打开项目或传入 path")
        if (!isAllowed(context, File(project))) return errorResult("路径不在允许范围内: $project")
        val mainLua = File(project, "main.lua")
        if (!mainLua.exists()) return errorResult("项目缺少 main.lua: ${mainLua.absolutePath}")

        val stop = args.optBoolean("stop", false)
        val returnToEditor = args.optBoolean("returnToEditor", true)
        val clearBefore = args.optBoolean("clearLogs", false)
        // 默认「先结束后启动」,始终只保留一个运行页面。
        //
        // 旧实现无条件 startActivity:同一个项目被 run_project 调用第二次时会再叠
        // 一个 LuaActivity —— 前一个实例仍登记在运行实例表里(旧实现是
        // sLuaActivityMap)并被 getActivityByLuaDir 优先命中,于是后续的 capture /
        // 断言全部打到**旧实例**上;旧实例的调试浮窗早已随上一次会话结束(或压根
        // 不是本次注入),表现就是「MCP 重复启动 APP、调试窗口不注入」。
        //
        // 之所以不默认复用旧实例:复用不会重跑脚本(改了代码看不到效果),也不会
        // 重新走 onSessionStart 注入 —— 上一会话没注入成功时复用等于把问题留在原地。
        val reuse = args.optBoolean("reuse", false)
        val capture = args.optString("capture", "debugger,errors")
            .split(',', ';').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        val captureLines = args.optInt("captureLines", 200).coerceIn(1, 5000)
        // 未显式给出 waitMs 时:要结束运行就等到脚本有执行机会(默认 1500ms),否则不等待
        val waitMs = if (args.has("waitMs")) {
            args.optInt("waitMs", 0).coerceIn(0, 60000)
        } else if (stop) {
            1500
        } else {
            0
        }

        EditorBridge.currentViewModel()?.let { viewModel ->
            withContext(Dispatchers.Main) { viewModel.saveAllFilesSilently() }
        }

        if (clearBefore) {
            withContext(Dispatchers.IO) {
                runCatching { LogFileAccess.clear() }
            }
        }

        // 启动运行前确保 IDE 会话钩子已安装(防火墙 / 调试浮窗)。
        // 进程被系统回收后由保活服务 START_STICKY 重建时不会重走启动页,
        // 若这里不补,新起的运行实例拿不到钩子 —— 调试浮窗不会注入。
        try {
            SessionHooks.ensure(context)
        } catch (e: Exception) {
            LogCatcher.e(TAG, "安装会话钩子失败", e)
        }

        // 启动前先记录该项目已在运行的实例(按对象身份,不是按 pageName)。
        // 等待新实例时只认「不在这个集合里的那个」,避免命中旧实例。
        val before = withContext(Dispatchers.Main) {
            LuaActivity.getActivitiesByLuaDir(project).toMutableList()
        }

        // reuse=true:直接复用最近启动的那个实例,不再叠加新页面
        val reused: LuaActivity? = if (reuse) before.lastOrNull() else null

        val running: LuaActivity? = reused ?: run {
            // 先结束该项目的所有旧实例:既避免叠加第二个运行页面,也保证新会话
            // 重新走 onSessionStart(调试浮窗必定按本次会话重新注入)
            for (old in before) {
                stopRunningActivity(context, old, false, 3000)
            }
            val launched = withContext(Dispatchers.Main) {
                try {
                    val intent = Intent(context, com.androlua.LuaActivity::class.java).apply {
                        data = Uri.fromFile(mainLua)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                    true
                } catch (e: Exception) {
                    LogCatcher.e(TAG, "启动运行失败", e)
                    false
                }
            }
            if (!launched) return errorResult("启动失败: 无法启动 LuaActivity")

            // 等**本次**新注册的运行实例出现(onCreate 阶段),再按 waitMs 让脚本跑一会儿
            waitForNewRunningActivity(project, before, 5000)
        }
        if (waitMs > 0) delay(waitMs.toLong())

        val result = JSONObject()
            .put("started", true)
            .put("reused", reused != null)
            .put("restarted", reused == null && before.isNotEmpty())
            .put("entry", mainLua.absolutePath)
            .put("projectPath", project)

        val captured = captureOutputs(running, capture, captureLines)
        if (captured != null) result.put("output", captured)

        if (stop) {
            val stopped = stopRunningActivity(context, running, returnToEditor, 3000)
            result.put("stopped", stopped)
            result.put("returnedToEditor", returnToEditor)
        }

        return textResult(result.toString(2))
    }

    /**
     * 结束运行项目并回到编辑界面。
     *
     * 用于 MCP 在 run_project 抓取完运行信息后收尾;也可单独调用以关闭残留的运行实例。
     */
    private suspend fun stopProject(context: Context, args: JSONObject): JSONObject {
        val returnToEditor = args.optBoolean("returnToEditor", true)
        val timeoutMs = args.optInt("timeoutMs", 3000).coerceIn(500, 30000)
        val activity = resolveRunningActivity(context, args)
            ?: return errorResult(
                "没有匹配的运行实例。当前运行页面: " +
                    LuaActivity.getRunningActivities().keys.joinToString(", ").ifBlank { "无" }
            )
        val page = activity.getPageName()
        val stopped = stopRunningActivity(context, activity, returnToEditor, timeoutMs)
        return textResult(
            JSONObject()
                .put("stopped", stopped)
                .put("page", page ?: JSONObject.NULL)
                .put("returnedToEditor", returnToEditor)
                .toString(2)
        )
    }

    /**
     * 等待**本次新注册**的运行实例出现(启动到 onCreate 注册存在短暂窗口)。
     *
     * <p>不能简单地"按 luaDir 取任意一个":项目已经跑着一个旧实例时,那样会立刻
     * 返回**旧实例** —— 后续 capture_screen / debugger_outputs 全部打到旧会话上,
     * 看起来就像"重复启动 APP、调试窗口没注入"。这里用启动前的实例快照做差集,
     * 只认新出现的那个(按对象身份比较,同名页面不会混淆)。
     *
     * @return 匹配到的实例;超时返回 null(调用方仍可继续抓取日志等不依赖实例的内容)。
     */
    private suspend fun waitForNewRunningActivity(
        project: String,
        before: List<LuaActivity>,
        timeoutMs: Int
    ): LuaActivity? {
        val started = System.currentTimeMillis()
        while (System.currentTimeMillis() - started < timeoutMs) {
            val fresh = withContext(Dispatchers.Main) {
                LuaActivity.getActivitiesByLuaDir(project).firstOrNull { it !in before }
            }
            if (fresh != null) return fresh
            delay(100)
        }
        return withContext(Dispatchers.Main) {
            LuaActivity.getActivitiesByLuaDir(project).firstOrNull { it !in before }
        }
    }

    /**
     * 结束运行实例:主线程 finish,等待其从运行表中移除,并按需把编辑界面带回前台。
     *
     * @return true 表示结束后运行表中已无该实例。
     */
    private suspend fun stopRunningActivity(
        context: Context,
        activity: LuaActivity?,
        returnToEditor: Boolean,
        timeoutMs: Int
    ): Boolean {
        if (activity != null) {
            withContext(Dispatchers.Main) {
                try {
                    activity.finish()
                } catch (e: Exception) {
                    LogCatcher.e(TAG, "结束运行实例失败", e)
                }
            }
            // 按**对象身份**等它退出:旧实现用 getActivity(pageName) 判断,
            // 同名的另一个实例还在跑时会一直等到超时(误判"没停掉");
            // 被停的实例已从表里移除、而同名的另一个仍在跑时同理。
            val started = System.currentTimeMillis()
            while (System.currentTimeMillis() - started < timeoutMs) {
                val stillRunning = withContext(Dispatchers.Main) {
                    LuaActivity.isRunningInstance(activity)
                }
                if (!stillRunning) break
                delay(100)
            }
        }
        if (returnToEditor) {
            withContext(Dispatchers.Main) {
                try {
                    val intent = Intent(context, com.luaforge.studio.MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                    }
                    context.startActivity(intent)
                } catch (e: Exception) {
                    LogCatcher.e(TAG, "回到编辑界面失败", e)
                }
            }
        }
        return true
    }

    /**
     * 抓取运行输出。
     *
     * capture 取值:debugger(调试浮窗缓冲) / errors(日志中的错误行) / log(日志尾部)。
     * 任一类型抓取失败都只忽略该项,不影响整体返回。
     */
    private suspend fun captureOutputs(
        activity: LuaActivity?,
        capture: List<String>,
        lines: Int
    ): JSONObject? {
        if (capture.isEmpty()) return null
        val output = JSONObject()

        if (capture.contains("debugger")) {
            if (activity != null) {
                val entries = withContext(Dispatchers.Main) {
                    activity.getLuaState()?.let { readDebuggerPrints(it) }
                }
                if (entries != null) {
                    val tail = if (entries.size > lines) entries.subList(entries.size - lines, entries.size) else entries
                    output.put("debuggerCount", entries.size)
                    output.put("debugger", JSONArray(tail))
                } else {
                    output.put("debugger", JSONArray())
                    output.put("debuggerNote", "该运行实例未注入调试浮窗(需 settings.json 的 debugmode 为 true)")
                }
            } else {
                output.put("debuggerNote", "未定位到运行实例,跳过调试浮窗抓取")
            }
        }

        if (capture.contains("errors") || capture.contains("log")) {
            // 走 LogFileAccess 的解析:日志可能在外部目录,也可能回退到私有目录。
            // 本函数没有 context 形参,用运行中的 activity 取;没有 activity 时
            // 交给 LogFileAccess 在候选路径里自行挑选。
            val file = LogFileAccess.existingLogFile(activity)
            if (file != null) {
                val content = withContext(Dispatchers.IO) { readTailText(file, 512 * 1024) }
                if (capture.contains("errors")) {
                    val matched = content.lines().filter { line ->
                        line.contains("[ERROR]") || line.contains("[WARN]") ||
                            line.contains("Runtime error") || line.contains("traceback") ||
                            line.contains("is not a field")
                    }
                    val tail = if (matched.size > lines) matched.subList(matched.size - lines, matched.size) else matched
                    output.put("errorCount", matched.size)
                    output.put("errors", JSONArray(tail))
                }
                if (capture.contains("log")) {
                    val all = content.lines()
                    val tail = if (all.size > lines) all.subList(all.size - lines, all.size) else all
                    output.put("log", JSONArray(tail))
                }
            } else {
                output.put("logNote", "日志文件不存在(已检查外部与私有目录)")
            }
        }

        return output
    }

    private suspend fun installApk(context: Context, args: JSONObject): JSONObject {
        val raw = args.optString("path", "")
        if (raw.isBlank()) return errorResult("缺少参数 path")
        val file = resolveProject(context, raw)
        if (!isAllowed(context, file)) return errorResult("路径不在允许范围内: ${file.absolutePath}")
        if (!file.exists() || !file.isFile) return errorResult("APK 不存在: ${file.absolutePath}")

        return withContext(Dispatchers.Main) {
            try {
                val apkUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                } else {
                    Uri.fromFile(file)
                }
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(apkUri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    context.packageManager
                        .queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
                        .forEach { info ->
                            context.grantUriPermission(
                                info.activityInfo.packageName,
                                apkUri,
                                Intent.FLAG_GRANT_READ_URI_PERMISSION
                            )
                        }
                }
                context.startActivity(intent)
                textResult(JSONObject().put("installerLaunched", true).put("apk", file.absolutePath).toString(2))
            } catch (e: Exception) {
                LogCatcher.e(TAG, "安装 APK 失败", e)
                errorResult("安装失败: ${e.message}")
            }
        }
    }

    private suspend fun backupProjectTool(context: Context, args: JSONObject): JSONObject {
        val project = resolveProjectPath(context, args.optString("path", ""))
            ?: return errorResult("无法确定项目路径,请先在前台打开项目或传入 path")
        if (!isAllowed(context, File(project))) return errorResult("路径不在允许范围内: $project")
        val result = withContext(Dispatchers.IO) { backupProject(context, project) }
        return if (result.startsWith("error")) {
            errorResult(result)
        } else {
            textResult(JSONObject().put("success", true).put("backupPath", result).toString(2))
        }
    }

    // ------------------------------------------------------------------
    // 分析 / 日志 / 设置
    // ------------------------------------------------------------------

    /**
     * 列出随 IDE 发布的内置控件。
     *
     * 数据源为 [com.luaforge.studio.widget.BuiltinWidgets]:布局助手与运行时
     * 均绑定这些 Android View 子类,外部工具据此即可知道有哪些控件可用、
     * 每个控件可写哪些属性(属性名即去掉 set 前缀首字母小写的 setter)。
     */
    private fun listWidgets(): JSONObject {
        val widgets = JSONArray()
        BuiltinWidgets.all.forEach { w ->
            val props = JSONObject()
            w.properties.forEach { (k, v) -> props.put(k, v) }
            widgets.put(
                JSONObject()
                    .put("className", w.className)
                    .put("shortName", w.shortName)
                    .put("displayName", w.displayName)
                    .put("group", w.group)
                    .put("properties", props)
                    .put("doc", w.doc.ifBlank { JSONObject.NULL })
            )
        }
        return textResult(
            JSONObject()
                .put("count", BuiltinWidgets.all.size)
                .put("widgets", widgets)
                .put(
                    "note",
                    "布局中直接写短名即可(如 { MaterialTextField, layout_width=\"match_parent\", " +
                        "layout_height=\"48dp\", hint=\"请输入\" });properties 为可直接写入布局表的属性名。"
                )
                .toString(2)
        )
    }

    private suspend fun analyzeImports(context: Context, args: JSONObject): JSONObject {
        var code = args.optString("content", "")
        if (code.isBlank()) {
            val file = EditorBridge.currentViewModel()?.activeFileState?.file
                ?: return errorResult("缺少参数 content 且编辑器没有活动文件")
            code = withContext(Dispatchers.IO) { file.readText(Charsets.UTF_8) }
        }

        val imports = withContext(Dispatchers.IO) {
            val classMap = CompleteHashmapUtils.loadHashMapFromFile2(context, "classMap.dat")
                ?: return@withContext emptyList<String>()
            val found = LinkedHashSet<String>()
            try {
                val lexer = LuaLexer(code)
                var lastToken: LuaTokenTypes? = null
                while (true) {
                    val token = lexer.advance() ?: break
                    if (lastToken != LuaTokenTypes.DOT && token == LuaTokenTypes.NAME) {
                        val identifier = lexer.yytext()
                        if (identifier.isNotEmpty() && identifier[0].isUpperCase()) {
                            classMap[identifier]?.let { found.addAll(it) }
                        }
                    }
                    lastToken = token
                }
            } catch (e: Exception) {
                LogCatcher.e(TAG, "分析导入失败", e)
            }
            found.sorted()
        }

        val array = JSONArray()
        imports.forEach { array.put(it) }
        val importStatements = imports.joinToString("\n") { "import \"$it\"" }
        return textResult(
            JSONObject()
                .put("count", imports.size)
                .put("classes", array)
                .put("imports", importStatements)
                .toString(2)
        )
    }

    /**
     * 读取文本文件末尾至多 maxBytes 字节。
     *
     * 用 RandomAccessFile.seek 精确定位:InputStream.skip 允许返回小于请求值(甚至 0),
     * 原实现不校验返回值,大文件下会从错误偏移开始读,导致返回内容错位。
     */
    private fun readTailText(file: File, maxBytes: Int): String {
        val len = file.length()
        if (len <= maxBytes) return file.readText(Charsets.UTF_8)
        java.io.RandomAccessFile(file, "r").use { raf ->
            raf.seek(len - maxBytes)
            val buf = ByteArray(maxBytes)
            var offset = 0
            while (offset < maxBytes) {
                val n = raf.read(buf, offset, maxBytes - offset)
                if (n <= 0) break
                offset += n
            }
            return String(buf, 0, offset, Charsets.UTF_8)
        }
    }

    private suspend fun getLogs(context: Context, args: JSONObject): JSONObject {
        val lines = args.optInt("lines", 200).coerceIn(1, 5000)
        val file = LogFileAccess.existingLogFile(context)
            ?: return errorResult("日志文件不存在(已检查外部与私有目录)")

        val content = withContext(Dispatchers.IO) {
            // 大文件只读取末尾部分,避免占用内存
            val maxBytes = 256 * 1024
            readTailText(file, maxBytes)
        }
        val all = content.lines()
        val tail = if (all.size > lines) all.subList(all.size - lines, all.size) else all
        return textResult(
            JSONObject()
                .put("path", file.absolutePath)
                .put("lines", tail.size)
                .put("content", tail.joinToString("\n"))
                .toString()
        )
    }

    /** 构建日志目录(与 ApkBuilder 写入口同一处解析)。 */
    private fun buildLogDir(context: Context): File =
        com.luaforge.studio.build.BuildLogger.logDir(context)

    /**
     * 列出每次构建的独立日志。
     *
     * 构建日志按 `build_yyyy-MM-dd_HH-mm-ss.log` 命名,**文件名本身即时间**,
     * 因此倒序文件名就是时间倒序 —— 不需要解析内容、也不依赖文件系统时间
     * (某些 ROM 上 mtime 精度只有秒甚至更粗,同一秒的多次构建会乱序)。
     */
    private suspend fun listBuildLogs(context: Context, args: JSONObject): JSONObject =
        withContext(Dispatchers.IO) {
            val limit = args.optInt("limit", 20).coerceIn(1, 500)
            val dir = buildLogDir(context)
            if (!dir.isDirectory) {
                return@withContext textResult(
                    JSONObject().put("dir", dir.absolutePath)
                        .put("count", 0).put("files", JSONArray()).toString(2)
                )
            }
            val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".log") }
                ?.sortedByDescending { it.name }
                ?: emptyList()

            val arr = JSONArray()
            files.take(limit).forEach { f ->
                arr.put(
                    JSONObject()
                        .put("name", f.name)
                        .put("path", f.absolutePath)
                        .put("size", f.length())
                        .put("modified", f.lastModified())
                )
            }
            textResult(
                JSONObject()
                    .put("dir", dir.absolutePath)
                    .put("count", files.size)
                    .put("files", arr)
                    .toString(2)
            )
        }

    /**
     * 读取一次构建的过程日志。
     *
     * 未指定 path 时读最近一次 —— 这正是"构建刚失败、想立刻看堆栈"的主路径。
     */
    private suspend fun readBuildLog(context: Context, args: JSONObject): JSONObject =
        withContext(Dispatchers.IO) {
            val maxChars = args.optInt("maxChars", 200_000).coerceIn(1000, 4_000_000)
            val dir = buildLogDir(context)
            val raw = args.optString("path", "")
            val file = if (raw.isBlank()) {
                dir.listFiles { f -> f.isFile && f.name.endsWith(".log") }
                    ?.maxByOrNull { it.name }
            } else {
                val direct = File(raw)
                if (direct.isAbsolute) direct
                else dir.listFiles { f -> f.name == raw }?.firstOrNull() ?: File(dir, raw)
            }

            if (file == null || !file.isFile) {
                return@withContext errorResult("构建日志不存在(目录: ${dir.absolutePath})")
            }
            if (!isAllowed(context, file)) {
                return@withContext errorResult("路径不在允许范围内: ${file.absolutePath}")
            }

            var text = file.readText(Charsets.UTF_8)
            if (text.length > maxChars) {
                text = "...(前部已省略)\n" + text.takeLast(maxChars)
            }
            textResult(
                JSONObject()
                    .put("path", file.absolutePath)
                    .put("size", file.length())
                    .put("content", text)
                    .toString(2)
            )
        }

    /**
     * 读取编辑器日志并按结构化字段过滤。
     *
     * **数据源是磁盘日志 `luaforge.log` 本身**,不再依赖任何内存缓冲 ——
     * 侧边栏「日志」页已移除,日志的唯一权威来源就是落盘文件。
     * 好处是:进程重启后历史仍在、外部脚本看到的与 MCP 看到的完全一致、
     * 也不会因为缓冲容量上限丢掉早期现场。
     *
     * 行格式(由 `LogCatcher` / `RuntimeLog` 统一写入):
     * `[yyyy-MM-dd HH:mm:ss.SSS] [LEVEL] [tag] 正文`,
     * 异常栈作为后续不带时间头的行并入上一条。
     *
     * @param level 最低级别(排序 VERBOSE < DEBUG < INFO < WARN < ERROR)
     * @param tag   tag 子串(忽略大小写)
     * @param query 正文或 tag 的关键字子串(忽略大小写)
     * @param limit 最多返回条数,从最新往回取
     */
    private suspend fun getEditorLogs(context: Context, args: JSONObject): JSONObject {
        val levelText = args.optString("level", "VERBOSE").uppercase(Locale.ROOT)
        val minLevel = runCatching { LogBufferLevel.valueOf(levelText) }.getOrDefault(LogBufferLevel.VERBOSE)
        val tagNeedle = args.optString("tag", "").trim()
        val textNeedle = args.optString("query", "").trim()
        val limit = args.optInt("limit", 200).coerceIn(1, 5000)

        return withContext(Dispatchers.IO) {
            val file = LogFileAccess.existingLogFile(context)
                ?: return@withContext errorResult(
                    "日志文件不存在(已检查 ${AppPaths.runtimeLogFile(context).absolutePath}、" +
                        "旧路径 ${LogFileAccess.LEGACY_LOG_FILE_PATH} 与私有目录)"
                )
            val content = readTailText(file, 512 * 1024)
            val parsed = parseLogLines(content)

            val matched = parsed.asSequence()
                .filter { it.level.ordinal >= minLevel.ordinal }
                .filter { tagNeedle.isEmpty() || it.tag.contains(tagNeedle, ignoreCase = true) }
                .filter {
                    textNeedle.isEmpty() ||
                        it.message.contains(textNeedle, ignoreCase = true) ||
                        it.tag.contains(textNeedle, ignoreCase = true)
                }
                .toList()
                .let { if (it.size > limit) it.subList(it.size - limit, it.size) else it }

            val items = JSONArray()
            matched.forEach { e ->
                items.put(
                    JSONObject()
                        .put("time", e.timeText)
                        .put("timestamp", e.timestamp)
                        .put("level", e.level.name)
                        .put("tag", e.tag)
                        .put("message", e.message)
                        .apply {
                            if (!e.stack.isNullOrBlank()) put("stack", e.stack)
                        }
                )
            }

            textResult(
                JSONObject()
                    .put("path", file.absolutePath)
                    .put("total", parsed.size)
                    .put("matched", matched.size)
                    .put("minLevel", minLevel.name)
                    .put("entries", items)
                    .toString()
            )
        }
    }

    /** 日志级别(与 [LogCatcher] 落盘的级别文本对应)。 */
    private enum class LogBufferLevel { VERBOSE, DEBUG, INFO, WARN, ERROR }

    /** 解析后的一行日志。 */
    private class ParsedLogLine(
        val timestamp: Long,
        val timeText: String,
        val level: LogBufferLevel,
        val tag: String,
        val message: String,
        val stack: String?
    )

    /**
     * 把 `luaforge.log` 文本解析成结构化条目。
     *
     * 认不出格式的行(异常栈续行、截断提示)并入上一条的 `stack`;
     * 出现在任何时间头之前的行直接丢弃 —— 那是文件被尾部截断后残缺的首条。
     */
    private fun parseLogLines(text: String): List<ParsedLogLine> {
        val head = Regex("^\\[(\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}\\.\\d{3})] \\[(\\w+)] \\[([^]]*)] ?(.*)$")
        val out = ArrayList<ParsedLogLine>(256)
        var lastIndex = -1
        for (line in text.lineSequence()) {
            if (line.isBlank()) continue
            val m = head.find(line)
            if (m != null) {
                val ts = runCatching {
                    LOG_TIME_FORMAT.get()!!.parse(m.groupValues[1])?.time
                }.getOrNull() ?: System.currentTimeMillis()
                val level = when (m.groupValues[2].uppercase(Locale.ROOT)) {
                    "V", "VERBOSE" -> LogBufferLevel.VERBOSE
                    "D", "DEBUG" -> LogBufferLevel.DEBUG
                    "W", "WARN" -> LogBufferLevel.WARN
                    "E", "ERROR", "FATAL" -> LogBufferLevel.ERROR
                    else -> LogBufferLevel.INFO
                }
                out.add(
                    ParsedLogLine(
                        timestamp = ts,
                        timeText = m.groupValues[1],
                        level = level,
                        tag = m.groupValues[3],
                        message = m.groupValues[4],
                        stack = null
                    )
                )
                lastIndex = out.size - 1
            } else if (lastIndex >= 0) {
                val prev = out[lastIndex]
                out[lastIndex] = ParsedLogLine(
                    timestamp = prev.timestamp,
                    timeText = prev.timeText,
                    level = prev.level,
                    tag = prev.tag,
                    message = prev.message,
                    stack = (prev.stack?.plus("\n") ?: "") + line
                )
            }
        }
        return out
    }

    // ------------------------------------------------------------------
    // 运行时界面检查
    // ------------------------------------------------------------------

    /** 接受 JSON 数组,或换行/逗号分隔的字符串。 */
    private fun stringList(args: JSONObject, key: String): List<String> {
        val array = args.optJSONArray(key)
        if (array != null) {
            val out = ArrayList<String>(array.length())
            for (i in 0 until array.length()) {
                val value = array.optString(i, "")
                if (value.isNotBlank()) out.add(value)
            }
            return out
        }
        val raw = args.optString(key, "")
        if (raw.isBlank()) return emptyList()
        return raw.split('\n', ',').map { it.trim() }.filter { it.isNotEmpty() }
    }

    private suspend fun dumpScreen(args: JSONObject): JSONObject {
        val includeInvisible = args.optBoolean("includeInvisible", false)
        val maxDepth = args.optInt("maxDepth", 40).coerceIn(1, 100)
        return withContext(Dispatchers.Main) {
            val activity = ActivityTracker.current()
            if (activity == null) {
                errorResult("没有前台 Activity,请先调用 run_project 启动界面")
            } else {
                textResult(RuntimeInspector.dumpScreen(activity, includeInvisible, maxDepth).toString(2))
            }
        }
    }

    /**
     * 对当前前台界面截屏并落盘为 PNG。
     *
     * 与 [dumpScreen] 互补:控件树只能证明"控件在",截屏才能证明"真的画出来了"
     * (自绘 View、图片、颜色、重叠遮挡都只有像素能反映)。
     */
    private suspend fun captureScreen(context: Context, args: JSONObject): JSONObject {
        val maxWidth = args.optInt("maxWidth", 1280).coerceIn(64, 4096)
        val inline = args.optBoolean("inline", false)
        val customPath = args.optString("path", "").trim()

        val capture = withContext(Dispatchers.Main) {
            val activity = ActivityTracker.current()
            if (activity == null) null
            else RuntimeInspector.captureScreen(activity, maxWidth)
        } ?: return errorResult("截屏失败:没有前台 Activity(请先 run_project)或界面尺寸为 0")

        return withContext(Dispatchers.IO) {
            try {
                val target = if (customPath.isNotEmpty()) {
                    File(customPath)
                } else {
                    val dir = AppPaths.screenshotDir(context)
                    File(dir, "screen_" + System.currentTimeMillis() + ".png")
                }
                target.parentFile?.let { if (!it.exists()) it.mkdirs() }
                target.writeBytes(capture.png)

                val result = JSONObject()
                    .put("path", target.absolutePath)
                    .put("width", capture.width)
                    .put("height", capture.height)
                    .put("bytes", capture.png.size)
                    .put("scaledDown", capture.scaledDown)
                if (inline) {
                    result.put("mimeType", "image/png")
                    result.put("base64", Base64.encodeToString(capture.png, Base64.NO_WRAP))
                }
                textResult(result.toString(2))
            } catch (e: Exception) {
                LogCatcher.e(TAG, "保存截图失败", e)
                errorResult("保存截图失败: ${e.message}")
            }
        }
    }

    private suspend fun checkScreen(args: JSONObject): JSONObject {
        val expectTexts = stringList(args, "expectTexts")
        val expectAnyOf = stringList(args, "expectAnyOf")
        val absentTexts = stringList(args, "absentTexts")
        val minViews = if (args.has("minViews")) args.optInt("minViews", 0) else null
        val includeInvisible = args.optBoolean("includeInvisible", false)

        if (expectTexts.isEmpty() && expectAnyOf.isEmpty() &&
            absentTexts.isEmpty() && minViews == null
        ) {
            return errorResult("至少需要指定 expectTexts / expectAnyOf / absentTexts / minViews 之一")
        }

        return withContext(Dispatchers.Main) {
            val activity = ActivityTracker.current()
            if (activity == null) {
                errorResult("没有前台 Activity,请先调用 run_project 启动界面")
            } else {
                val json = RuntimeInspector.checkScreen(
                    activity, expectTexts, expectAnyOf, absentTexts, minViews, includeInvisible
                )
                val result = textResult(json.toString(2))
                // 未通过时置 isError,便于客户端直接据此判断
                if (!json.optBoolean("passed", false)) result.put("isError", true)
                result
            }
        }
    }

    private suspend fun getRuntimeErrors(context: Context, args: JSONObject): JSONObject {
        val lines = args.optInt("lines", 50).coerceIn(1, 2000)
        val file = LogFileAccess.existingLogFile(context)
            ?: return errorResult("日志文件不存在(已检查外部与私有目录)")

        val content = withContext(Dispatchers.IO) {
            val maxBytes = 512 * 1024
            readTailText(file, maxBytes)
        }
        val matched = content.lines().filter { line ->
            line.contains("[ERROR]") || line.contains("[WARN]") ||
                line.contains("Runtime error") || line.contains("traceback") ||
                line.contains("is not a field")
        }
        val tail = if (matched.size > lines) matched.subList(matched.size - lines, matched.size) else matched
        return textResult(
            JSONObject()
                .put("path", file.absolutePath)
                .put("matched", matched.size)
                .put("lines", tail.size)
                .put("content", tail.joinToString("\n"))
                .toString(2)
        )
    }

    private suspend fun clearLogs(context: Context): JSONObject = withContext(Dispatchers.IO) {
        try {
            // 同时清空外部与私有两处,避免"清了外部、私有里还有旧内容"
            val targets = listOfNotNull(
                LogFileAccess.existingLogFile(context),
                runCatching { LogFileAccess.privateLogFile(context) }.getOrNull()
            ).distinct()
            val cleared = LogFileAccess.clear()
            if (cleared) {
                textResult(
                    JSONObject().put("cleared", true)
                        .put("paths", JSONArray(targets.map { it.absolutePath }))
                        .toString(2)
                )
            } else {
                textResult(
                    JSONObject().put("cleared", false)
                        .put("reason", "日志文件不存在").toString(2)
                )
            }
        } catch (e: Exception) {
            LogCatcher.e(TAG, "清空日志失败", e)
            errorResult("清空日志失败: ${e.message}")
        }
    }

    // ------------------------------------------------------------------
    // 调试浮窗(debugger.lua)
    // ------------------------------------------------------------------

    /**
     * 读调试浮窗状态。
     *
     * 注入脚本(assets/debugger.lua)在运行 LuaState 上暴露只读全局 `__lfDebugger`(实例),
     * 其 `prints` 字段为缓冲数组。这里在运行实例上按字段读取,与浮窗展示同源。
     */
    private suspend fun debuggerStatus(context: Context, args: JSONObject): JSONObject {
        val activity = resolveRunningActivity(context, args)
            ?: return debuggerNoSession(context)
        return withContext(Dispatchers.Main) {
            val state = activity.getLuaState()
            if (state == null) return@withContext errorResult("运行实例没有 LuaState")
            val prints = readDebuggerPrints(state)
            textResult(
                JSONObject()
                    .put("page", activity.getPageName() ?: JSONObject.NULL)
                    .put("projectPath", activity.getLuaDir() ?: JSONObject.NULL)
                    .put("debuggerActive", prints != null)
                    .put("bufferCount", prints?.size ?: 0)
                    .toString(2)
            )
        }
    }

    private suspend fun debuggerOutputs(context: Context, args: JSONObject): JSONObject {
        val activity = resolveRunningActivity(context, args)
            ?: return debuggerNoSession(context)
        val limit = args.optInt("limit", 200).coerceIn(1, 5000)
        val keyword = args.optString("keyword", "").trim()
        return withContext(Dispatchers.Main) {
            val state = activity.getLuaState()
            if (state == null) return@withContext errorResult("运行实例没有 LuaState")
            val entries = readDebuggerPrints(state) ?: return@withContext errorResult(
                "当前运行实例未注入调试浮窗。请确认项目 settings.json 的 debugmode 为 true 后重新 run_project。"
            )
            val filtered = if (keyword.isEmpty()) entries else entries.filter { it.contains(keyword) }
            val tail = if (filtered.size > limit) filtered.subList(filtered.size - limit, filtered.size) else filtered
            textResult(
                JSONObject()
                    .put("page", activity.getPageName() ?: JSONObject.NULL)
                    .put("projectPath", activity.getLuaDir() ?: JSONObject.NULL)
                    .put("total", entries.size)
                    .put("matched", filtered.size)
                    .put("returned", tail.size)
                    .put("entries", JSONArray(tail))
                    .toString(2)
            )
        }
    }

    private suspend fun debuggerClear(context: Context, args: JSONObject): JSONObject {
        val activity = resolveRunningActivity(context, args)
            ?: return debuggerNoSession(context)
        return withContext(Dispatchers.Main) {
            val state = activity.getLuaState()
            if (state == null) return@withContext errorResult("运行实例没有 LuaState")
            val outcome = runCatching {
                val dbg = state.getLuaObject("__lfDebugger")
                if (dbg == null || dbg.isNil()) error("调试浮窗未注入")
                val fn = state.getLuaObject("__lfDebuggerClear")
                if (fn == null || fn.isNil()) error("调试浮窗清空入口不存在")
                fn._call_aux(arrayOfNulls<Any>(0), 1)
                true
            }
            outcome.fold(
                onSuccess = {
                    textResult(JSONObject().put("cleared", true).toString(2))
                },
                onFailure = { e ->
                    errorResult("清空调试缓冲失败: ${e.message ?: e}")
                }
            )
        }
    }

    private fun debuggerNoSession(context: Context): JSONObject {
        val running = LuaActivity.getRunningActivities()
        return if (running.isEmpty()) {
            errorResult("没有正在运行的项目。请先 run_project 启动调试运行,再读取调试浮窗。")
        } else {
            errorResult(
                "未匹配到运行中的项目(当前运行页面: ${running.keys.joinToString(", ")})。" +
                    "请用 page 指定 pageName,或用 path 指定项目。"
            )
        }
    }

    /** 读取 `__lfDebugger.prints` 缓冲为字符串列表;浮窗未注入 / 非表时返回 null。 */
    private fun readDebuggerPrints(state: LuaState): List<String>? {
        return try {
            val dbg = state.getLuaObject("__lfDebugger")
            if (dbg == null || dbg.isNil()) return null
            val prints = dbg.getField("prints")
            if (prints == null || prints.isNil() || !prints.isTable()) return null
            prints.asArray().map { it?.toString() ?: "" }
        } catch (e: Exception) {
            LogCatcher.e(TAG, "读取调试浮窗缓冲失败", e)
            null
        }
    }

    private fun getSettings(): JSONObject {
        val s = SettingsManager.currentSettings
        return textResult(
            JSONObject()
                .put("themeType", s.themeType.name)
                .put("darkMode", s.darkMode.name)
                .put("fontSizeScale", s.fontSizeScale.toDouble())
                .put("editorFontType", s.editorFontType.name)
                .put("editorWordWrap", s.editorWordWrap)
                .put("indentGuideEnabled", s.indentGuideEnabled)
                .put("enableTabHistory", s.enableTabHistory)
                .put("hexColorHighlightEnabled", s.hexColorHighlightEnabled)
                .put("completionCaseSensitive", s.completionCaseSensitive)
                .put("languageTag", s.languageTag)
                .put("projectStoragePath", s.projectStoragePath)
                .put("mcpEnabled", s.mcpEnabled)
                .put("mcpPort", s.mcpPort)
                .put("mcpRequireToken", s.mcpRequireToken)
                .toString(2)
        )
    }

    // ------------------------------------------------------------------
    // 路径解析与权限
    // ------------------------------------------------------------------

    /** 项目存储根目录(所有允许访问的项目都在其下)。 */
    private fun projectsRoot(context: Context): File = File(FileUtil.getProjectsPath(context))

    /**
     * 额外允许目录:构建输出、备份、日志均位于 /storage/emulated/0/LuaForge-Studio 下。
     */
    private val extraAllowedDirs: List<String> = listOf(
        "/storage/emulated/0/LuaForge-Studio/build",
        "/storage/emulated/0/LuaForge-Studio/backup",
        "/storage/emulated/0/LuaForge-Studio"
    )

    private fun isAllowed(context: Context, file: File): Boolean {
        val target = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }
        val roots = ArrayList<String>()
        // 可配置的项目根目录
        roots.add(FileUtil.getProjectsPath(context))
        // 日志目录 + 构建/备份输出
        roots.add(runCatching { File(LOG_FILE_PATH).parentFile?.canonicalPath }.getOrNull() ?: "/storage/emulated/0/LuaForge-Studio")
        // 日志回退到私有目录时,MCP 也要能清理它(否则 clear_logs 对其无效)
        roots.add(runCatching { File(context.filesDir, AppPaths.LOGS_DIR_NAME).canonicalPath }.getOrNull() ?: "")
        // logs/ 下的构建日志、崩溃记录、截图
        roots.add(runCatching { AppPaths.logsDir(context).canonicalPath }.getOrNull() ?: "")
        // 构建日志目录(可能在外部,也可能回退到私有)
        roots.add(runCatching { buildLogDir(context).canonicalPath }.getOrNull() ?: "")
        roots.addAll(extraAllowedDirs)
        return roots.any { root ->
            val normalized = runCatching { File(root).canonicalPath }.getOrElse { root }.trimEnd('/')
            // 过滤空值与文件系统根,避免误放行
            normalized.isNotEmpty() && normalized != "/" &&
                (target == normalized || target.startsWith("$normalized/"))
        }
    }

    /** 解析相对项目根的路径;绝对路径原样返回。 */
    private fun resolveProject(context: Context, raw: String): File {
        if (raw.isBlank()) {
            return resolveProjectPath(context, "")?.let { File(it) } ?: projectsRoot(context)
        }
        val file = File(raw)
        if (file.isAbsolute) return file
        val root = resolveProjectPath(context, "") ?: return file
        return File(root, raw)
    }

    /** 得到项目绝对路径:优先参数,其次当前打开的项目,最后若根目录只有一个项目则使用它。 */
    private fun resolveProjectPath(context: Context, raw: String): String? {
        if (raw.isNotBlank()) {
            val file = File(raw)
            if (file.isAbsolute) return file.absolutePath
            val root = projectsRoot(context)
            return File(root, raw).absolutePath
        }
        EditorBridge.currentProjectPath()?.takeIf { it.isNotBlank() }?.let { return it }

        val root = projectsRoot(context)
        val children = root.listFiles()?.filter { it.isDirectory } ?: emptyList()
        return if (children.size == 1) children[0].absolutePath else null
    }

    // ------------------------------------------------------------------
    // 搜索 / 批量文件操作
    // ------------------------------------------------------------------

    /** 在目录内收集可搜索的文本文件(跳过二进制与构建目录)。 */
    private fun collectTextFiles(root: File, max: Int): List<File> {
        if (!root.exists()) return emptyList()
        val out = ArrayList<File>()
        val queue = ArrayDeque<File>()
        queue.add(root)
        while (queue.isNotEmpty() && out.size < max) {
            val dir = queue.removeFirst()
            val children = dir.listFiles()?.sortedBy { it.name } ?: continue
            for (child in children) {
                if (out.size >= max) break
                if (child.isDirectory) {
                    // 跳过体积大且与代码无关的目录
                    if (child.name == ".git" || child.name == "build" || child.name == "node_modules") continue
                    queue.add(child)
                } else {
                    val name = child.name.lowercase()
                    val isBinary = name.endsWith(".png") || name.endsWith(".jpg") ||
                        name.endsWith(".jpeg") || name.endsWith(".zip") || name.endsWith(".apk") ||
                        name.endsWith(".dex") || name.endsWith(".so") || name.endsWith(".jks") ||
                        name.endsWith(".keystore") || name.endsWith(".luac") || name.endsWith(".alyc")
                    if (!isBinary && child.length() <= MAX_READ_BYTES) out.add(child)
                }
            }
        }
        return out
    }

    private suspend fun searchInFiles(context: Context, args: JSONObject): JSONObject {
        val query = args.optString("query", "")
        if (query.isBlank()) return errorResult("缺少参数 query")
        val root = resolveProject(context, args.optString("path", ""))
        if (!root.exists()) return errorResult("路径不存在: ${root.absolutePath}")
        if (!isAllowed(context, root)) return errorResult("路径不在允许范围内: ${root.absolutePath}")

        val useRegex = args.optBoolean("regex", false)
        val ignoreCase = args.optBoolean("ignoreCase", true)
        val maxResults = args.optInt("maxResults", 200).coerceIn(1, 5000)

        val regex = if (useRegex) {
            try {
                if (ignoreCase) Regex(query, RegexOption.IGNORE_CASE) else Regex(query)
            } catch (e: Exception) {
                return errorResult("正则表达式无效: ${e.message}")
            }
        } else null

        val started = System.currentTimeMillis()
        val matches = withContext(Dispatchers.IO) {
            val result = JSONArray()
            var truncated = false
            val files = if (root.isFile) listOf(root) else collectTextFiles(root, 3000)
            outer@ for (file in files) {
                val text = try {
                    file.readText(Charsets.UTF_8)
                } catch (_: Exception) {
                    continue
                }
                val lines = text.lines()
                for (index in lines.indices) {
                    if (result.length() >= maxResults) {
                        truncated = true
                        break@outer
                    }
                    val line = lines[index]
                    val hit = if (regex != null) {
                        regex.containsMatchIn(line)
                    } else {
                        line.contains(query, ignoreCase = ignoreCase)
                    }
                    if (hit) {
                        result.put(
                            JSONObject()
                                .put("path", file.absolutePath)
                                .put("line", index + 1)
                                .put("text", line.take(500))
                        )
                    }
                }
            }
            Pair(result, truncated)
        }

        return textResult(
            JSONObject()
                .put("query", query)
                .put("regex", useRegex)
                .put("root", root.absolutePath)
                .put("count", matches.first.length())
                .put("truncated", matches.second)
                .put("elapsedMs", System.currentTimeMillis() - started)
                .put("matches", matches.first)
                .toString(2)
        )
    }

    private suspend fun readFiles(context: Context, args: JSONObject): JSONObject {
        val paths = stringList(args, "paths")
        if (paths.isEmpty()) return errorResult("缺少参数 paths")

        val withMd5 = args.optBoolean("withMd5", true)
        val rangeRequested = args.has("startLine") || args.has("endLine")
        val startLine = if (args.has("startLine")) args.optInt("startLine", 1) else 1
        val endLineArg = if (args.has("endLine")) args.optInt("endLine", Int.MAX_VALUE) else Int.MAX_VALUE

        val results = JSONArray()
        for (raw in paths) {
            val file = resolveProject(context, raw)
            val item = JSONObject().put("requested", raw).put("path", file.absolutePath)
            when {
                !isAllowed(context, file) -> item.put("error", "路径不在允许范围内")
                !file.exists() || !file.isFile -> item.put("error", "文件不存在")
                file.length() > MAX_READ_BYTES -> item.put("error", "文件过大(${file.length()} 字节)")
                else -> {
                    val content = withContext(Dispatchers.IO) {
                        runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
                    }
                    if (content == null) {
                        item.put("error", "读取失败(可能是二进制文件)")
                    } else if (rangeRequested && startLine < 1) {
                        item.put("error", "startLine 必须 >= 1")
                    } else {
                        val totalLines = content.lineSequence().count()
                        item.put("size", file.length()).put("totalLines", totalLines)
                        val slice = if (rangeRequested) {
                            val lines = content.split("\n")
                            val from = (startLine - 1).coerceAtMost(lines.size)
                            if (from >= lines.size) {
                                item.put("error", "startLine($startLine) 超出文件总行数($totalLines)")
                                null
                            } else {
                                val to = endLineArg.coerceAtMost(lines.size)
                                item.put("startLine", from + 1).put("endLine", to)
                                lines.subList(from, to).joinToString("\n") { it.trimEnd('\r') }
                            }
                        } else {
                            content
                        }
                        if (slice != null) {
                            item.put("content", slice)
                            if (withMd5) item.put("md5", md5Of(content))
                        }
                    }
                }
            }
            results.put(item)
        }

        val ok = (0 until results.length()).count { !results.getJSONObject(it).has("error") }
        return textResult(
            JSONObject()
                .put("requested", paths.size)
                .put("succeeded", ok)
                .put("files", results)
                .toString(2)
        )
    }

    /** 统计并(可选)替换文本:返回出现次数与替换后内容。 */
    private fun applyReplacement(
        source: String,
        find: String,
        replace: String,
        useRegex: Boolean,
        ignoreCase: Boolean
    ): Pair<String, Int> {
        return if (useRegex) {
            val regex = if (ignoreCase) Regex(find, RegexOption.IGNORE_CASE) else Regex(find)
            val count = regex.findAll(source).count()
            Pair(regex.replace(source, replace), count)
        } else {
            var count = 0
            var index = source.indexOf(find, 0, ignoreCase)
            while (index >= 0) {
                count++
                index = source.indexOf(find, index + find.length, ignoreCase)
            }
            val replaced = if (ignoreCase) {
                // 保大小写的字面量替换
                val regex = Regex(Regex.escape(find), RegexOption.IGNORE_CASE)
                regex.replace(source, Regex.escapeReplacement(replace))
            } else {
                source.replace(find, replace)
            }
            Pair(replaced, count)
        }
    }

    private suspend fun replaceInFile(context: Context, args: JSONObject): JSONObject {
        val raw = args.optString("path", "")
        if (raw.isBlank()) return errorResult("缺少参数 path")
        if (!args.has("find")) return errorResult("缺少参数 find")
        val file = resolveProject(context, raw)
        if (!file.exists() || !file.isFile) return errorResult("文件不存在: ${file.absolutePath}")
        if (!isAllowed(context, file)) return errorResult("路径不在允许范围内: ${file.absolutePath}")

        val find = args.optString("find", "")
        if (find.isEmpty()) return errorResult("find 不能为空")
        val replace = args.optString("replace", "")
        val useRegex = args.optBoolean("regex", false)
        val ignoreCase = args.optBoolean("ignoreCase", false)

        val source = withContext(Dispatchers.IO) {
            runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
        } ?: return errorResult("读取失败: ${file.absolutePath}")

        val outcome = try {
            applyReplacement(source, find, replace, useRegex, ignoreCase)
        } catch (e: Exception) {
            return errorResult("正则表达式无效: ${e.message}")
        }
        val (updated, count) = outcome

        if (args.has("expectCount")) {
            val expected = args.optInt("expectCount", 0)
            if (count != expected) {
                return errorResult("出现次数不符: 期望 $expected,实际 $count(未做任何修改)")
            }
        }

        if (count == 0) {
            return textResult(
                JSONObject()
                    .put("path", file.absolutePath)
                    .put("occurrences", 0)
                    .put("changed", false)
                    .put("message", "未找到匹配内容")
                    .toString(2)
            )
        }

        withContext(Dispatchers.IO) {
            ProjectFileIO.writeTextAtomic(file, updated, ProjectFileIO.lockForProjectFile(file))
        }
        val synced = syncEditorIfOpen(file.absolutePath)
        return textResult(
            JSONObject()
                .put("path", file.absolutePath)
                .put("occurrences", count)
                .put("changed", true)
                .put("editorSynced", synced)
                .toString(2)
        )
    }

    private suspend fun replaceInFiles(context: Context, args: JSONObject): JSONObject {
        if (!args.has("find")) return errorResult("缺少参数 find")
        val find = args.optString("find", "")
        if (find.isEmpty()) return errorResult("find 不能为空")
        val replace = args.optString("replace", "")
        val useRegex = args.optBoolean("regex", false)
        val ignoreCase = args.optBoolean("ignoreCase", false)
        val dryRun = args.optBoolean("dryRun", false)

        val root = resolveProject(context, args.optString("path", ""))
        if (!root.exists()) return errorResult("路径不存在: ${root.absolutePath}")

        // 先校验正则,避免扫到一半才失败
        if (useRegex) {
            try {
                if (ignoreCase) Regex(find, RegexOption.IGNORE_CASE) else Regex(find)
            } catch (e: Exception) {
                return errorResult("正则表达式无效: ${e.message}")
            }
        }

        val summary: List<Any> = withContext(Dispatchers.IO) {
            val details = JSONArray()
            var fileCount = 0
            var totalOccurrences = 0
            var skipped = 0
            val files = if (root.isFile) listOf(root) else collectTextFiles(root, 3000)
            for (file in files) {
                if (!isAllowed(context, file)) {
                    skipped++
                    continue
                }
                val source = runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
                if (source == null) {
                    skipped++
                    continue
                }
                val (updated, count) = try {
                    applyReplacement(source, find, replace, useRegex, ignoreCase)
                } catch (_: Exception) {
                    skipped++
                    continue
                }
                if (count == 0) continue
                fileCount++
                totalOccurrences += count
                if (!dryRun) {
                    ProjectFileIO.writeTextAtomic(file, updated, ProjectFileIO.lockForProjectFile(file))
                }
                details.put(
                    JSONObject()
                        .put("path", file.absolutePath)
                        .put("occurrences", count)
                )
            }
            listOf(details, fileCount, totalOccurrences, skipped)
        }

        // 批量写入后统一刷新编辑器,避免缓冲区回写覆盖
        if (!dryRun) {
            val vm = EditorBridge.currentViewModel()
            if (vm != null) {
                withContext(Dispatchers.Main) {
                    // 批量替换是外部写入,冲突由编辑器登记而不是静默覆盖
                    vm.openFiles.forEach {
                        runCatching {
                            vm.refreshEditorFromDisk(
                                it.file.absolutePath,
                                fromExternal = true,
                                source = "MCP 批量替换"
                            )
                        }
                    }
                }
            }
        }

        return textResult(
            JSONObject()
                .put("root", root.absolutePath)
                .put("dryRun", dryRun)
                .put("changedFiles", summary[1])
                .put("occurrences", summary[2])
                .put("skipped", summary[3])
                .put("files", summary[0])
                .toString(2)
        )
    }

    private suspend fun renameFile(context: Context, args: JSONObject): JSONObject {
        val fromRaw = args.optString("from", "")
        val toRaw = args.optString("to", "")
        if (fromRaw.isBlank() || toRaw.isBlank()) return errorResult("缺少参数 from / to")
        val from = resolveProject(context, fromRaw)
        if (!from.exists()) return errorResult("源路径不存在: ${from.absolutePath}")
        if (!isAllowed(context, from)) return errorResult("源路径不在允许范围内: ${from.absolutePath}")

        val to = resolveProject(context, toRaw)
        if (!isAllowed(context, to)) return errorResult("目标路径不在允许范围内: ${to.absolutePath}")
        // 禁止把目录移入自身
        if (to.absolutePath.startsWith(from.absolutePath + File.separator)) {
            return errorResult("目标路径不能位于源目录内部: ${to.absolutePath}")
        }

        val overwrite = args.optBoolean("overwrite", false)
        val targetExisting = to.exists()

        if (targetExisting && !overwrite) {
            return errorResult("目标已存在(overwrite=false): ${to.absolutePath}")
        }

        val success = withContext(Dispatchers.IO) {
            runCatching {
                to.parentFile?.mkdirs()
                if (targetExisting && overwrite && to.isDirectory) {
                    // 覆盖目录需先清空,否则 renameTo 会失败
                    to.deleteRecursively()
                } else if (targetExisting && overwrite) {
                    to.delete()
                }
                from.renameTo(to)
            }.getOrDefault(false)
        }

        if (!success) return errorResult("重命名失败: ${from.absolutePath} -> ${to.absolutePath}")

        // 同步编辑器:关闭旧标签(路径已失效)
        val closed = closeEditorIfOpen(from.absolutePath)

        return textResult(
            JSONObject()
                .put("from", from.absolutePath)
                .put("to", to.absolutePath)
                .put("renamed", true)
                .put("overwritten", targetExisting)
                .put("editorTabClosed", closed)
                .toString(2)
        )
    }

    private suspend fun makeDirectory(context: Context, args: JSONObject): JSONObject {
        val raw = args.optString("path", "")
        if (raw.isBlank()) return errorResult("缺少参数 path")
        val dir = resolveProject(context, raw)
        if (!isAllowed(context, dir)) return errorResult("路径不在允许范围内: ${dir.absolutePath}")

        val existed = dir.exists()
        val created = withContext(Dispatchers.IO) { dir.mkdirs() || dir.isDirectory }
        if (!created) return errorResult("创建目录失败: ${dir.absolutePath}")

        return textResult(
            JSONObject()
                .put("path", dir.absolutePath)
                .put("existed", existed)
                .put("created", true)
                .toString(2)
        )
    }

    private suspend fun fileInfo(context: Context, args: JSONObject): JSONObject {
        val raw = args.optString("path", "")
        if (raw.isBlank()) return errorResult("缺少参数 path")
        val file = resolveProject(context, raw)
        if (!file.exists()) return errorResult("路径不存在: ${file.absolutePath}")
        if (!isAllowed(context, file)) return errorResult("路径不在允许范围内: ${file.absolutePath}")

        return withContext(Dispatchers.IO) {
            val json = JSONObject()
                .put("path", file.absolutePath)
                .put("name", file.name)
                .put("directory", file.isDirectory)
                .put("size", file.length())
                .put("lastModified", file.lastModified())
                .put("readable", file.canRead())
                .put("writable", file.canWrite())

            if (file.isDirectory) {
                val children = file.listFiles() ?: emptyArray()
                json.put("childCount", children.size)
                    .put("fileCount", children.count { it.isFile })
                    .put("dirCount", children.count { it.isDirectory })
            } else {
                json.put("extension", file.extension.lowercase())
                // 文本文件补充行数/MD5,便于比对
                if (file.length() <= MAX_READ_BYTES) {
                    val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
                    if (text != null) {
                        json.put("lines", text.lineSequence().count())
                        json.put("md5", md5Of(text))
                    }
                }
            }
            textResult(json.toString(2))
        }
    }

    private fun md5Of(text: String): String = try {
        java.security.MessageDigest.getInstance("MD5")
            .digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    } catch (_: Exception) {
        ""
    }

    // ------------------------------------------------------------------
    // 语法检查 / 编辑器光标
    // ------------------------------------------------------------------

    private suspend fun checkSyntax(context: Context, args: JSONObject): JSONObject {
        val raw = args.optString("path", "")
        val code = when {
            args.has("content") -> args.optString("content", "")
            raw.isNotBlank() -> {
                val file = resolveProject(context, raw)
                if (!file.exists() || !file.isFile) return errorResult("文件不存在: ${file.absolutePath}")
                if (!isAllowed(context, file)) return errorResult("路径不在允许范围内: ${file.absolutePath}")
                withContext(Dispatchers.IO) { runCatching { file.readText(Charsets.UTF_8) }.getOrNull() }
                    ?: return errorResult("读取失败: ${file.absolutePath}")
            }
            else -> EditorBridge.currentViewModel()?.activeFileState?.content
                ?: return errorResult("缺少参数 path/content,且编辑器没有活动文件")
        }

        val target = raw.ifBlank { EditorBridge.currentViewModel()?.activeFileState?.file?.absolutePath ?: "" }
        val lowerName = target.lowercase()
        if (target.isNotBlank() && !lowerName.endsWith(".lua") && !lowerName.endsWith(".aly")) {
            return errorResult("只支持检查 .lua/.aly,当前: ${target.substringAfterLast('.')}")
        }

        val result = withContext(Dispatchers.IO) {
            runCatching { LuaParserUtil.parse(code) }.getOrNull()
        } ?: return errorResult("语法检查器不可用(原生库未加载)")

        val parsed = runCatching { JsonUtil.parseObject(result) }.getOrNull()
            ?: return errorResult("语法检查结果解析失败")

        val status = parsed["status"] as? Boolean ?: false
        val line = (parsed["line"] as? Number)?.toInt() ?: 0
        val message = parsed["message"] as? String ?: ""

        return textResult(
            JSONObject()
                .put("passed", status)
                .put("status", status)
                .put("line", line)
                .put("message", message)
                .put("path", target)
                .put("codeLength", code.length)
                .toString(2)
        )
    }

    private fun getSelection(): JSONObject {
        val vm = EditorBridge.currentViewModel() ?: return errorResult("编辑器未打开")
        val state = vm.activeFileState ?: return errorResult("没有活动文件")
        val editor = vm.getActiveEditor() ?: return errorResult("活动编辑器尚未创建")
        return textResult(
            JSONObject()
                .put("path", state.file.absolutePath)
                .put("fileName", state.file.name)
                .put("isModified", state.isModified)
                .put("cursorLine", editor.cursor.leftLine)
                .put("cursorColumn", editor.cursor.leftColumn)
                .put("selectionEndLine", editor.cursor.rightLine)
                .put("hasSelection", editor.cursor.isSelected)
                .put("selectedText", runCatching {
                    val left = editor.cursor.left
                    val right = editor.cursor.right
                    if (right > left) editor.text.subSequence(left, right).toString() else ""
                }.getOrDefault(""))
                .toString(2)
        )
    }

    private suspend fun editorHistory(args: JSONObject): JSONObject {
        val vm = EditorBridge.currentViewModel() ?: return errorResult("编辑器未打开")
        if (vm.activeFileState == null) return errorResult("没有活动文件")
        val action = args.optString("action", "undo").lowercase()
        if (action != "undo" && action != "redo") return errorResult("action 只支持 undo / redo")

        withContext(Dispatchers.Main) {
            if (action == "undo") vm.undo() else vm.redo()
        }
        return textResult(JSONObject().put("action", action).put("done", true).toString(2))
    }

    private suspend fun gotoLine(args: JSONObject): JSONObject {
        val vm = EditorBridge.currentViewModel() ?: return errorResult("编辑器未打开")
        val state = vm.activeFileState ?: return errorResult("没有活动文件")
        val line = args.optInt("line", 0)
        if (line <= 0) return errorResult("line 必须大于 0(1 起算)")
        val column = args.optInt("column", 0).coerceAtLeast(0)

        return withContext(Dispatchers.Main) {
            val editor = vm.getActiveEditor()
                ?: return@withContext errorResult("活动编辑器尚未创建,无法跳转")
            try {
                val lineCount = editor.text.lineCount
                val targetLine = (line - 1).coerceIn(0, maxOf(0, lineCount - 1))
                val lineLength = editor.text.getColumnCount(targetLine)
                val targetColumn = column.coerceIn(0, lineLength)
                editor.setSelection(targetLine, targetColumn)
                textResult(
                    JSONObject()
                        .put("path", state.file.absolutePath)
                        .put("line", targetLine + 1)
                        .put("column", targetColumn)
                        .put("moved", true)
                        .toString(2)
                )
            } catch (e: Exception) {
                LogCatcher.e(TAG, "跳转行失败", e)
                errorResult("跳转失败: ${e.message}")
            }
        }
    }

    // ------------------------------------------------------------------
    // 运行时等待 / 项目创建 / 备份还原
    // ------------------------------------------------------------------

    private suspend fun waitForText(args: JSONObject): JSONObject {
        val text = args.optString("text", "")
        if (text.isBlank()) return errorResult("缺少参数 text")
        val absent = args.optBoolean("absent", false)
        val timeoutMs = args.optInt("timeoutMs", 10000).coerceIn(200, 60000)
        val intervalMs = args.optInt("intervalMs", 500).coerceIn(50, 5000)

        val started = System.currentTimeMillis()
        var lastTexts: List<String> = emptyList()

        while (System.currentTimeMillis() - started < timeoutMs) {
            val texts = withContext(Dispatchers.Main) {
                val activity = ActivityTracker.current() ?: return@withContext null
                RuntimeInspector.collectVisibleTexts(activity, false)
            }
            if (texts == null) {
                delay(intervalMs.toLong())
                continue
            }
            lastTexts = texts
            val present = texts.any { it.contains(text) }
            if (present != absent) {
                return textResult(
                    JSONObject()
                        .put("text", text)
                        .put("absent", absent)
                        .put("matched", true)
                        .put("elapsedMs", System.currentTimeMillis() - started)
                        .put("texts", JSONArray(texts.take(50)))
                        .toString(2)
                )
            }
            delay(intervalMs.toLong())
        }

        val description = if (absent) "在 $timeoutMs ms 内未消失" else "在 $timeoutMs ms 内未出现"
        // 与 check_screen 一致:保留结构化结果,同时置 isError 便于客户端直接判定
        return textResult(
            JSONObject()
                .put("text", text)
                .put("absent", absent)
                .put("matched", false)
                .put("elapsedMs", System.currentTimeMillis() - started)
                .put("texts", JSONArray(lastTexts.take(50)))
                .put("message", "文本$description")
                .toString(2)
        ).put("isError", true)
    }

    // 列出项目的原生库与三方库,便于外部工具发现可复用的 .so / .dex。
    // - lib/<abi>/ 下的 .so:按设备首选 ABI 分目录的原生库(运行时经 require "模块名" 调用)
    // - libs/ 下的 .dex / .jar:项目三方库,动态类加载后裸类名/FQN 均可用
    // - libs/ 下的 .so:兼容的扁平原生库
    //
    // 注:此处不用 KDoc,因为 Kotlin 块注释可嵌套,描述里的 /*.so 会再开一层注释导致无法闭合。
    private suspend fun listProjectLibraries(context: Context, args: JSONObject): JSONObject {
        val project = resolveProjectPath(context, args.optString("path", ""))
            ?: return errorResult("无法确定项目路径,请先在前台打开项目或传入 path")
        val root = File(project)
        if (!isAllowed(context, root)) return errorResult("路径不在允许范围内: $project")

        // SUPPORTED_ABIS 自 API 21 起可用且真机恒非空;不再回退到已弃用的 Build.CPU_ABI。
        val primaryAbi = Build.SUPPORTED_ABIS.firstOrNull() ?: ""

        fun collectSo(dir: File): JSONArray {
            val arr = JSONArray()
            dir.listFiles()?.sortedBy { it.name }?.forEach { f ->
                if (f.isFile && f.name.endsWith(".so")) arr.put(f.name)
            }
            return arr
        }

        // lib/:按 ABI 子目录分组;同时给出与设备匹配的那一组
        val libRoot = File(root, "lib")
        val libByAbi = JSONObject()
        var matchedAbi: String? = null
        var matchedLibs: JSONArray = JSONArray()
        if (libRoot.isDirectory) {
            libRoot.listFiles()?.sortedBy { it.name }?.forEach { entry ->
                if (entry.isDirectory) {
                    libByAbi.put(entry.name, collectSo(entry))
                }
            }
            val abiDir = File(libRoot, primaryAbi)
            if (abiDir.isDirectory) {
                matchedAbi = primaryAbi
                matchedLibs = collectSo(abiDir)
            } else {
                // 无匹配 ABI 子目录时退回 lib/ 下的扁平 .so(运行时同样按此规则回退)
                matchedAbi = null
                matchedLibs = collectSo(libRoot)
            }
        }

        // libs/:只认 dex/jar。这里的 .so 已不再被加载器支持(见 LuaDexLoader.loadLibs),
        // 但仍是"项目里存在却没生效"的东西 —— 单独列出来并明确标注,比直接隐藏好:
        // 用户看到自己放的库没生效时,需要知道它为什么不生效。
        val libsDir = File(root, "libs")
        val dexLibs = JSONArray()
        val unsupportedSo = JSONArray()
        if (libsDir.isDirectory) {
            libsDir.listFiles()?.sortedBy { it.name }?.forEach { f ->
                if (!f.isFile) return@forEach
                // 合并清单是构建产物标记,不是用户放的库
                if (f.name == ".merged_dex") return@forEach
                when {
                    f.name.endsWith(".dex") || f.name.endsWith(".jar") -> dexLibs.put(f.name)
                    f.name.endsWith(".so") -> unsupportedSo.put(f.name)
                }
            }
        }

        return textResult(
            JSONObject()
                .put("project", root.absolutePath)
                .put("deviceAbi", primaryAbi)
                .put("libMatchedAbi", matchedAbi ?: JSONObject.NULL)
                .put("libByAbi", libByAbi)
                .put("nativeLibs", matchedLibs)
                .put("dexLibs", dexLibs)
                .put("unsupportedSoInLibs", unsupportedSo)
                .put(
                    "note",
                    "原生库**必须**放 lib/<abi>/(arm64-v8a 或 armeabi-v7a),Lua 侧 require \"模块名\"(如 libcjson.so -> require \"cjson\");" +
                        "三方 dex/jar 放 libs/,动态加载后裸类名与全限定名均可用(如 Http.get)。" +
                        "libs/ 下的 .so 自 1.7.1 起不再被加载,若 unsupportedSoInLibs 非空请把它们移到 lib/<abi>/。"
                )
                .toString(2)
        )
    }

    private suspend fun listTemplates(context: Context): JSONObject {
        val deferred = CompletableDeferred<List<TemplateItem>>()
        ProjectUtil.loadTemplates(context) { deferred.complete(it) }
        val templates = withTimeoutOrNull(8000) { deferred.await() } ?: emptyList()

        val array = JSONArray()
        templates.forEach { item ->
            array.put(
                JSONObject()
                    .put("name", item.name)
                    .put("zipFileName", item.zipFileName)
                    .put("hasPreview", item.previewUri != null)
            )
        }
        return textResult(
            JSONObject()
                .put("count", templates.size)
                .put("templates", array)
                .toString(2)
        )
    }

    private suspend fun createProject(context: Context, args: JSONObject): JSONObject {
        val root = projectsRoot(context)
        val name = args.optString("name", "").ifBlank {
            ProjectUtil.generateDefaultProjectName(root)
        }
        if (name.contains('/') || name.contains('\\')) {
            return errorResult("项目名不能包含路径分隔符: $name")
        }

        val packageName = args.optString("packageName", "").ifBlank {
            ProjectUtil.generatePackageName(name)
        }
        if (!ProjectUtil.isValidPackageName(packageName)) {
            return errorResult("包名无效: $packageName")
        }

        val projectDir = File(root, name)
        val overwrite = args.optBoolean("overwrite", false)
        if (projectDir.exists()) {
            if (!overwrite) return errorResult("项目已存在(overwrite=false): ${projectDir.absolutePath}")
            if (!isAllowed(context, projectDir)) {
                return errorResult("路径不在允许范围内: ${projectDir.absolutePath}")
            }
            val cleared = withContext(Dispatchers.IO) { projectDir.deleteRecursively() }
            if (!cleared) return errorResult("无法清空已存在的项目目录: ${projectDir.absolutePath}")
        }

        val debugMode = args.optBoolean("debugMode", false)
        val globalUtils = stringList(args, "globalUtils")
        val templateName = args.optString("template", "")

        // 复用 UI 侧同一套模板检索逻辑,保证模板名与新建界面一致
        var template: TemplateItem? = null
        if (templateName.isNotBlank()) {
            val deferred = CompletableDeferred<List<TemplateItem>>()
            ProjectUtil.loadTemplates(context) { deferred.complete(it) }
            val templates = withTimeoutOrNull(8000) { deferred.await() } ?: emptyList()
            template = templates.firstOrNull {
                it.zipFileName.equals(templateName, ignoreCase = true) ||
                    it.name.equals(templateName, ignoreCase = true) ||
                    it.zipFileName.equals("$templateName.zip", ignoreCase = true)
            } ?: return errorResult(
                "模板不存在: $templateName(可用: ${templates.joinToString { it.zipFileName }})"
            )
        }

        val created = withContext(Dispatchers.IO) {
            runCatching {
                projectDir.mkdirs()
                template?.let {
                    ProjectUtil.extractTemplate(context, it, projectDir, name, packageName, debugMode)
                }
                ProjectUtil.saveSettingsFile(projectDir, name, packageName, debugMode, globalUtils)
                if (template == null) {
                    // 无模板时补一个可运行的 main.lua
                    ProjectUtil.createDefaultMainLuaFile(projectDir, name)
                }
                true
            }.getOrElse { e ->
                LogCatcher.e(TAG, "创建项目失败: $name", e as? Exception ?: Exception(e))
                false
            }
        }

        if (!created) return errorResult("创建项目失败: ${projectDir.absolutePath}")

        return textResult(
            JSONObject()
                .put("name", name)
                .put("path", projectDir.absolutePath)
                .put("packageName", packageName)
                .put("template", template?.zipFileName ?: JSONObject.NULL)
                .put("debugMode", debugMode)
                .put("created", true)
                .toString(2)
        )
    }

    private suspend fun restoreBackup(context: Context, args: JSONObject): JSONObject {
        val raw = args.optString("backupPath", "")
        if (raw.isBlank()) return errorResult("缺少参数 backupPath")
        val backup = File(raw)
        if (!backup.exists() || !backup.isFile) return errorResult("备份文件不存在: ${backup.absolutePath}")
        if (!isAllowed(context, backup)) {
            return errorResult("备份文件不在允许范围内: ${backup.absolutePath}")
        }
        if (!backup.name.lowercase().endsWith(".zip")) {
            return errorResult("只支持还原 .zip 备份: ${backup.name}")
        }

        val projectName = args.optString("projectName", "").ifBlank {
            // 备份命名规则: 项目名_yyyyMMdd_HHmmss.zip
            backup.nameWithoutExtension.replace(Regex("_\\d{8}_\\d{6}$"), "")
        }
        if (projectName.isBlank()) return errorResult("无法从备份文件名推导项目名,请显式传入 projectName")

        val targetDir = File(projectsRoot(context), projectName)
        if (!isAllowed(context, targetDir)) {
            return errorResult("目标路径不在允许范围内: ${targetDir.absolutePath}")
        }

        val overwrite = args.optBoolean("overwrite", false)
        if (targetDir.exists()) {
            if (!overwrite) return errorResult("项目已存在(overwrite=false): ${targetDir.absolutePath}")
            val cleared = withContext(Dispatchers.IO) { targetDir.deleteRecursively() }
            if (!cleared) return errorResult("无法清空已存在的项目目录: ${targetDir.absolutePath}")
        }

        val restored = withContext(Dispatchers.IO) {
            targetDir.mkdirs()
            FileUtil.extractZip(backup, targetDir)
        }
        if (!restored) return errorResult("还原失败: ${backup.absolutePath}")

        // 关闭编辑器中可能残留的同名文件标签
        val vm = EditorBridge.currentViewModel()
        if (vm != null) {
            val prefix = targetDir.absolutePath + File.separator
            val stale = vm.openFiles.map { it.file.absolutePath }.filter { it.startsWith(prefix) }
            withContext(Dispatchers.Main) {
                stale.forEach { path ->
                    val index = vm.openFiles.indexOfFirst { it.file.absolutePath == path }
                    if (index >= 0) runCatching { vm.closeFile(index) }
                }
            }
        }

        return textResult(
            JSONObject()
                .put("backupPath", backup.absolutePath)
                .put("projectName", projectName)
                .put("projectPath", targetDir.absolutePath)
                .put("restored", true)
                .toString(2)
        )
    }

    // ------------------------------------------------------------------
    // global_utils(全局工具类)
    // ------------------------------------------------------------------

    /** 读取项目 settings.json 中的 global_utils。 */
    private fun readGlobalUtils(settingsFile: File): List<String> {
        if (!settingsFile.exists() || !settingsFile.isFile) return emptyList()
        return try {
            val map = JsonUtil.parseObject(SettingsFile.readText(settingsFile))
            val raw = map["global_utils"] as? List<*>
            raw?.mapNotNull { it?.toString()?.trim() }?.filter { it.isNotEmpty() } ?: emptyList()
        } catch (e: Exception) {
            LogCatcher.e(TAG, "读取 global_utils 失败: ${settingsFile.absolutePath}", e)
            emptyList()
        }
    }

    /**
     * 查看项目的 global_utils 以及运行时**实际会注册**的 Lua 全局函数。
     *
     * 注册清单来自 [LuaFunctionRegistrar.describeFunctions],与运行时反射注册共用同一套规则,
     * 因此不会与运行结果漂移。
     */
    private suspend fun listGlobalUtils(context: Context, args: JSONObject): JSONObject {
        val project = resolveProjectPath(context, args.optString("path", ""))
            ?: return errorResult("无法确定项目路径,请先在前台打开项目或传入 path")
        if (!isAllowed(context, File(project))) return errorResult("路径不在允许范围内: $project")
        val settingsFile = File(project, "settings.json")
        if (!settingsFile.exists()) {
            return errorResult("项目缺少 settings.json: ${settingsFile.absolutePath}")
        }

        val selected = readGlobalUtils(settingsFile)

        val functions = JSONArray()
        LuaFunctionRegistrar.describeFunctions(selected).forEach { info ->
            functions.put(
                JSONObject()
                    .put("name", info.name)
                    .put("source", info.source)
                    .put("params", JSONArray(info.params))
                    .put("returns", info.returnType)
                    .put("varArgs", info.varArgs)
                    .put("contextInjected", info.contextInjected)
                    .put("overrides", info.overrides ?: JSONObject.NULL)
                    .put("note", info.note ?: JSONObject.NULL)
            )
        }

        val running = LuaActivity.getRunningActivities()
        val pages = JSONArray()
        running.forEach { (page, activity) ->
            pages.put(
                JSONObject()
                    .put("page", page)
                    .put("luaDir", activity.getLuaDir() ?: JSONObject.NULL)
                    .put("isCurrentProject", sameDir(activity.getLuaDir(), project))
            )
        }

        return textResult(
            JSONObject()
                .put("projectPath", project)
                .put("global_utils", JSONArray(selected))
                .put("available", JSONArray(LuaFunctionRegistrar.getUtilNames()))
                // 名字拼错时运行时只会跳过并不会报错,这里显式点出来
                .put(
                    "unknown",
                    JSONArray(selected.filter { it !in LuaFunctionRegistrar.getUtilNames() })
                )
                .put("registeredFunctions", functions)
                .put("runningPages", pages)
                .put(
                    "note",
                    "registeredFunctions 按当前 settings.json 推导运行时会注册的 Lua 全局函数;" +
                        "overrides 表示同名函数被后注册者覆盖;" +
                        "http 函数注册在全局表 Https 下(Https.get/Https.post/Https.upload/Https.download);" +
                        "裸全局名 get/post/upload/download 自 1.7.1 起已移除,调用会得到 nil;" +
                        "修改 global_utils 后需重新运行项目才生效。调用请用 call_global_util。"
                )
                .toString(2)
        )
    }

    /**
     * 在**运行中**的项目里调用 global_utils 注册的 Lua 全局函数。
     *
     * 走 LuaObject.call 而非 LuaActivity.runFunc:后者有 isFunction 守卫,而 global_utils
     * 注册的是带 __call 元方法的 userdata,lua_isfunction 为 false,会被静默跳过。
     */
    private suspend fun callGlobalUtil(context: Context, args: JSONObject): JSONObject {
        val name = args.optString("name", "").trim()
        if (name.isBlank()) return errorResult("缺少参数 name")

        val running = LuaActivity.getRunningActivities()
        val activity = resolveRunningActivity(context, args)
        if (activity == null) {
            if (running.isEmpty()) {
                return errorResult("没有正在运行的项目。请先 run_project 启动调试运行,再调用 global_utils 函数。")
            }
            val pages = running.keys.joinToString(", ")
            return errorResult("未匹配到运行中的项目(当前运行页面: $pages)。请用 page 指定 pageName,或用 path 指定项目。")
        }

        val luaDir = activity.getLuaDir()
        if (luaDir.isNullOrBlank()) return errorResult("运行实例没有项目目录,无法读取 global_utils")

        val selected = readGlobalUtils(File(luaDir, "settings.json"))
        val registered = LuaFunctionRegistrar.describeFunctions(selected)
        val info = registered.firstOrNull { it.name == name }
        if (info == null) {
            val hint = if (registered.isEmpty()) {
                "当前 global_utils = $selected"
            } else {
                "可用函数: " + registered.joinToString(", ") { it.name }
            }
            return errorResult(
                "函数 $name 未由该项目的 global_utils 注册,无法调用。$hint"
            )
        }

        // 手工注册的 http / recycler 函数需要 Lua 回调或控件对象,JSON 表达不了。
        // 尤其 http 函数必须在后台线程执行才会走网络审批,放这里会绕过审批,因此直接拒绝。
        if (info.source == "http") {
            return errorResult(
                "$name 是网络请求函数:需要 Lua 回调,且必须在后台线程执行以走网络审批流程,不支持经 MCP 调用。请在项目代码中调用。"
            )
        }
        if (info.source == "recycler") {
            return errorResult("$name 需要 Lua 回调或控件对象作参数,不支持经 MCP 调用。请在项目代码中调用。")
        }

        val method = LuaFunctionRegistrar.findUtilMethod(name, selected)
        if (method != null) {
            val unsupported = unsupportedParam(method, info.contextInjected)
            if (unsupported != null) {
                return errorResult(
                    "$name 的参数类型 $unsupported 需要控件或 Java 对象,无法经 JSON 传入。" +
                        "请在项目代码中调用。签名: $name(${info.params.joinToString(", ")})"
                )
            }
        }

        val luaArgs = parseLuaArgs(args)

        if (method != null) {
            val luaSideCount = method.parameterTypes.size - (if (info.contextInjected) 1 else 0)
            val min = if (method.isVarArgs) (luaSideCount - 1).coerceAtLeast(0) else luaSideCount
            val max = if (method.isVarArgs) Int.MAX_VALUE else luaSideCount
            if (luaArgs.size < min || luaArgs.size > max) {
                val expect = if (method.isVarArgs) "至少 $min 个" else "$min 个"
                return errorResult(
                    "参数个数不符:$name 需要 $expect(Lua 侧),实际 ${luaArgs.size} 个。" +
                        "签名: $name(${info.params.joinToString(", ")})"
                )
            }
        }

        val state = activity.getLuaState() ?: return errorResult("运行实例没有 LuaState")
        val timeoutMs = args.optInt("timeoutMs", 5000).coerceIn(200, 30000)

        // 与项目自身调用一致:在运行实例的主线程上执行,因此 UI 相关函数也能正常生效。
        // 代价是脚本忙时本调用需排队,超时后如实报告"尚未完成"。
        val outcome = withTimeoutOrNull(timeoutMs.toLong()) {
            withContext(Dispatchers.Main) {
                runCatching {
                    val fn = state.getLuaObject(name)
                    if (fn == null || fn.isNil()) {
                        error("全局函数 $name 当前不存在(项目可能尚未初始化完成,或注册失败)")
                    }
                    if (!fn.isFunction() && !fn.isTable() && !fn.isUserdata()) {
                        error("全局变量 $name 不是可调用的对象")
                    }
                    fn._call_aux(luaArgs.toTypedArray(), LuaState.LUA_MULTRET).toList()
                }
            }
        } ?: return errorResult(
            "调用 $name 超时(${timeoutMs}ms)。Lua 主线程可能正忙,调用尚未返回;请稍后重试。"
        )

        val results = outcome.getOrElse { e ->
            return errorResult("调用 $name 失败: ${e.message ?: e.toString()}")
        }

        val values = JSONArray()
        results.forEach { values.put(luaValueToJson(it)) }

        return textResult(
            JSONObject()
                .put("name", name)
                .put("page", activity.getPageName() ?: JSONObject.NULL)
                .put("projectPath", luaDir)
                .put("returnCount", results.size)
                .put("result", results.firstOrNull()?.let { luaValueToJson(it) } ?: JSONObject.NULL)
                .put("results", values)
                .put("note", "调用在运行实例主线程执行(与项目自身调用同一路径),会受脚本忙碌程度影响。")
                .toString(2)
        )
    }

    // ------------------------------------------------------------------
    // libs/ 库类查看与调用
    // ------------------------------------------------------------------

    /** 项目 libs/ 下的 .dex / .jar 三方库(按文件名排序)。 */
    private fun libArchiveFiles(root: File): List<File> {
        val dir = File(root, "libs")
        if (!dir.isDirectory) return emptyList()
        return dir.listFiles()
            ?.filter { it.isFile && (it.name.endsWith(".dex") || it.name.endsWith(".jar")) }
            ?.sortedBy { it.name }
            ?: emptyList()
    }

    private fun u32le(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8) or
            ((b[off + 2].toInt() and 0xFF) shl 16) or ((b[off + 3].toInt() and 0xFF) shl 24)

    /** 跳过 uleb128,返回其后的位置。 */
    private fun skipUleb128(b: ByteArray, pos: Int): Int {
        var p = pos
        while (p < b.size) {
            val cur = b[p].toInt() and 0xFF
            p++
            if (cur and 0x80 == 0) break
        }
        return p
    }

    /**
     * 直接解析 dex 的字符串池取出类描述符,不构造 [dalvik.system.DexFile]。
     *
     * 这样在 API 34+ 上不会触碰 DexFile 构造限制,也无需类已加载。
     */
    private fun dexClassNames(bytes: ByteArray): List<String> {
        if (bytes.size < 0x70) return emptyList()
        if (bytes[0].toInt().toChar() != 'd' || bytes[1].toInt().toChar() != 'e' ||
            bytes[2].toInt().toChar() != 'x'
        ) {
            return emptyList()
        }
        val stringIdsSize = u32le(bytes, 0x38)
        val stringIdsOff = u32le(bytes, 0x3C)
        if (stringIdsSize <= 0 || stringIdsOff <= 0) return emptyList()
        val out = LinkedHashSet<String>()
        var i = 0
        while (i < stringIdsSize) {
            val idOff = stringIdsOff + i * 4
            if (idOff + 4 > bytes.size) break
            val dataOff = u32le(bytes, idOff)
            if (dataOff in 1 until bytes.size) {
                var p = skipUleb128(bytes, dataOff)
                val sb = StringBuilder()
                while (p < bytes.size && bytes[p].toInt() != 0 && sb.length < 512) {
                    sb.append((bytes[p].toInt() and 0xFF).toChar())
                    p++
                }
                val str = sb.toString()
                if (str.length >= 3 && str[0] == 'L' && str.endsWith(";") && str.indexOf('/') > 0) {
                    out.add(str.substring(1, str.length - 1).replace('/', '.'))
                }
            }
            i++
        }
        return out.toList()
    }

    /** 从 .dex 或 .jar(内含 classes*.dex / *.class)提取类名。 */
    private fun archiveClassNames(file: File): List<String> {
        return try {
            if (file.name.endsWith(".dex")) {
                dexClassNames(file.readBytes())
            } else {
                val out = LinkedHashSet<String>()
                ZipFile(file).use { zip ->
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val e = entries.nextElement()
                        if (e.isDirectory) continue
                        val n = e.name
                        when {
                            n.endsWith(".dex") -> out.addAll(dexClassNames(zip.getInputStream(e).readBytes()))
                            n.endsWith(".class") -> out.add(n.removeSuffix(".class").replace('/', '.'))
                        }
                    }
                }
                out.toList()
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** 加载库类:优先用运行实例已加载 libs 的类加载器,其次临时 DexClassLoader。 */
    private fun loadLibClass(context: Context, root: File, activity: LuaActivity?, name: String): Class<*>? {
        if (activity != null) {
            runCatching { activity.classLoaders }.getOrNull()?.forEach { loader ->
                runCatching { Class.forName(name, false, loader) }.getOrNull()?.let { return it }
            }
        }
        val libs = libArchiveFiles(root)
        if (libs.isNotEmpty()) {
            val dexPath = libs.joinToString(File.pathSeparator) { it.absolutePath }
            runCatching {
                val loader = DexClassLoader(
                    dexPath, context.codeCacheDir.absolutePath, null, context.classLoader
                )
                Class.forName(name, false, loader)
            }.getOrNull()?.let { return it }
        }
        return runCatching { Class.forName(name, false, context.classLoader) }.getOrNull()
    }

    /** 反射导出类的构造器 / 方法 / 字段。 */
    private fun classMembers(clazz: Class<*>): JSONObject {
        val constructors = JSONArray()
        clazz.declaredConstructors.sortedBy { it.parameterTypes.size }.forEach { c ->
            constructors.put(JSONObject().put("params", JSONArray(c.parameterTypes.map { it.simpleName })))
        }
        val methods = JSONArray()
        clazz.declaredMethods.sortedBy { it.name }.forEach { m ->
            methods.put(
                JSONObject()
                    .put("name", m.name)
                    .put("static", Modifier.isStatic(m.modifiers))
                    .put("params", JSONArray(m.parameterTypes.map { it.simpleName }))
                    .put("returns", m.returnType.simpleName)
            )
        }
        val fields = JSONArray()
        clazz.declaredFields.sortedBy { it.name }.forEach { f ->
            fields.put(
                JSONObject()
                    .put("name", f.name)
                    .put("type", f.type.simpleName)
                    .put("static", Modifier.isStatic(f.modifiers))
            )
        }
        return JSONObject()
            .put("name", clazz.name)
            .put("superclass", clazz.superclass?.name ?: JSONObject.NULL)
            .put("interfaces", JSONArray(clazz.interfaces.map { it.name }))
            .put("constructors", constructors)
            .put("methods", methods)
            .put("fields", fields)
    }

    private fun listLibClasses(context: Context, args: JSONObject): JSONObject {
        val project = resolveProjectPath(context, args.optString("path", ""))
            ?: return errorResult("无法确定项目路径,请先在前台打开项目或传入 path")
        val root = File(project)
        if (!isAllowed(context, root)) return errorResult("路径不在允许范围内: $project")

        val libFilter = args.optString("lib", "").trim()
        val filter = args.optString("filter", "").trim()
        val maxResults = args.optInt("maxResults", 500).coerceIn(1, 20000)
        val className = args.optString("className", "").trim()

        val allLibs = libArchiveFiles(root)
        val libsDir = File(root, "libs").absolutePath
        if (allLibs.isEmpty()) {
            return textResult(
                JSONObject()
                    .put("project", root.absolutePath)
                    .put("libsDir", libsDir)
                    .put("libraryCount", 0)
                    .put("libraries", JSONArray())
                    .put("note", "libs/ 下没有 .dex/.jar 三方库。把库放到 项目/libs/ 后重新运行项目即可加载。")
                    .toString(2)
            )
        }

        val libsArr = JSONArray()
        val targets = if (libFilter.isBlank()) allLibs else allLibs.filter { it.name == libFilter }
        for (f in targets) {
            var names = archiveClassNames(f)
            if (filter.isNotBlank()) names = names.filter { it.contains(filter, ignoreCase = true) }
            val truncated = names.size > maxResults
            libsArr.put(
                JSONObject()
                    .put("name", f.name)
                    .put("classCount", names.size)
                    .put("truncated", truncated)
                    .put("classes", JSONArray(if (truncated) names.take(maxResults) else names))
            )
        }

        val result = JSONObject()
            .put("project", root.absolutePath)
            .put("libsDir", libsDir)
            .put("libraryCount", targets.size)
            .put("libraries", libsArr)

        if (className.isNotBlank()) {
            val activity = resolveRunningActivity(context, args)
            val clazz = loadLibClass(context, root, activity, className)
            result.put("className", className)
            if (clazz == null) {
                result.put("members", JSONObject.NULL)
                result.put(
                    "membersNote",
                    "无法加载类 $className:请用上面的类名列表核对它确实在该项目的 libs/ 库中。"
                )
            } else {
                result.put("members", classMembers(clazz))
            }
        }

        result.put(
            "note",
            "类名通过解析 dex/jar 字符串池得出(离线可用,无需运行)。" +
                "调用类成员请用 invoke_lib_method(仅支持静态方法与构造器)。"
        )
        return textResult(result.toString(2))
    }

    /** 参数无法匹配目标类型时的哨兵。 */
    private object NoMatch

    private fun boxOf(target: Class<*>): Class<*> = when (target) {
        Int::class.java -> Int::class.javaObjectType
        Long::class.java -> Long::class.javaObjectType
        Double::class.java -> Double::class.javaObjectType
        Float::class.java -> Float::class.javaObjectType
        Short::class.java -> Short::class.javaObjectType
        Byte::class.java -> Byte::class.javaObjectType
        Char::class.java -> Char::class.javaObjectType
        Boolean::class.java -> Boolean::class.javaObjectType
        else -> target
    }

    /** 把 JSON/字面量实参转成目标形参类型;不能安全转换时返回 [NoMatch]。 */
    private fun tryCoerce(value: Any?, target: Class<*>): Any? {
        if (value == null) return if (target.isPrimitive) NoMatch else null
        if (boxOf(target).isInstance(value)) return value
        if (value is Number) {
            return when (target) {
                Int::class.java, Int::class.javaObjectType -> value.toInt()
                Long::class.java, Long::class.javaObjectType -> value.toLong()
                Double::class.java, Double::class.javaObjectType -> value.toDouble()
                Float::class.java, Float::class.javaObjectType -> value.toFloat()
                Short::class.java, Short::class.javaObjectType -> value.toShort()
                Byte::class.java, Byte::class.javaObjectType -> value.toByte()
                Char::class.java, Char::class.javaObjectType -> value.toInt().toChar()
                Number::class.java -> value
                else -> NoMatch
            }
        }
        if (value is String) {
            return when (target) {
                CharSequence::class.java, String::class.java -> value
                Char::class.java, Char::class.javaObjectType -> if (value.length == 1) value[0] else NoMatch
                else -> NoMatch
            }
        }
        return NoMatch
    }

    private fun coerceAll(args: List<Any?>, types: Array<Class<*>>): Array<Any?>? {
        val out = arrayOfNulls<Any?>(args.size)
        for (i in args.indices) {
            val c = tryCoerce(args[i], types[i])
            if (c === NoMatch) return null
            out[i] = c
        }
        return out
    }

    private fun pickConstructor(clazz: Class<*>, args: List<Any?>): Constructor<*>? =
        clazz.constructors
            .filter { it.parameterTypes.size == args.size }
            .firstOrNull { coerceAll(args, it.parameterTypes) != null }

    private fun pickStaticMethod(clazz: Class<*>, name: String, args: List<Any?>): Method? =
        clazz.methods
            .filter { it.name == name && Modifier.isStatic(it.modifiers) }
            .firstOrNull { it.parameterTypes.size == args.size && coerceAll(args, it.parameterTypes) != null }

    private fun javaValueToJson(value: Any?): Any = when (value) {
        null -> JSONObject.NULL
        is String, is Boolean, is Number -> value
        is Char -> value.toString()
        else -> toJsonValue(value)
    }

    private suspend fun invokeLibMethod(context: Context, args: JSONObject): JSONObject {
        val className = args.optString("className", "").trim()
        if (className.isBlank()) return errorResult("缺少参数 className")

        val project = resolveProjectPath(context, args.optString("path", ""))
            ?: return errorResult("无法确定项目路径,请先在前台打开项目或传入 path")
        val root = File(project)
        if (!isAllowed(context, root)) return errorResult("路径不在允许范围内: $project")

        val activity = resolveRunningActivity(context, args)
        val clazz = loadLibClass(context, root, activity, className)
            ?: return errorResult(
                "无法加载类 $className。请确认它在项目 libs/ 的 .dex/.jar 中;" +
                    "如类依赖运行环境,请先 run_project 再调用。"
            )

        val luaArgs = parseLuaArgs(args)
        val isCtor = args.optBoolean("constructor", false) || args.optString("method", "").trim().isBlank()

        // 不能用 java.lang.reflect.Executable(API 26+),minSdk=24;这里分开持有构造器与方法。
        val ctor: Constructor<*>?
        val method: Method?
        val types: Array<Class<*>>
        val memberName: String
        if (isCtor) {
            ctor = pickConstructor(clazz, luaArgs) ?: return errorResult(
                "未找到匹配的构造器:$className,实参 ${luaArgs.size} 个。"
            )
            method = null
            types = ctor.parameterTypes
            memberName = "<init>"
        } else {
            val methodName = args.optString("method", "").trim()
            method = pickStaticMethod(clazz, methodName, luaArgs) ?: return errorResult(
                "未找到匹配的静态方法 $className.$methodName(...)。" +
                    "invoke_lib_method 仅支持静态方法与构造器。"
            )
            ctor = null
            types = method.parameterTypes
            memberName = method.name
        }

        val timeoutMs = args.optInt("timeoutMs", 5000).coerceIn(200, 30000)
        val outcome = withTimeoutOrNull(timeoutMs.toLong()) {
            withContext(Dispatchers.Main) {
                runCatching {
                    val co = coerceAll(luaArgs, types)
                        ?: error("参数无法转换为目标类型")
                    if (ctor != null) ctor.newInstance(*co) else method!!.invoke(null, *co)
                }
            }
        } ?: return errorResult("调用超时(${timeoutMs}ms)。")

        val result = outcome.getOrElse { e ->
            val cause = (e as? InvocationTargetException)?.targetException ?: e
            return errorResult("调用失败: ${cause.javaClass.name}: ${cause.message ?: cause.toString()}")
        }

        return textResult(
            JSONObject()
                .put("className", className)
                .put("member", memberName)
                .put("isConstructor", isCtor)
                .put("page", activity?.pageName ?: JSONObject.NULL)
                .put("projectPath", root.absolutePath)
                .put("resultType", result?.javaClass?.name ?: "void")
                .put("result", javaValueToJson(result))
                .put("note", "仅支持静态方法与构造器;实例方法需先构造对象,暂不支持跨调用传句柄。")
                .toString(2)
        )
    }

    /** 定位要调用的运行实例:page 优先,其次 path,再退化为当前项目 / 唯一页面。 */
    private fun resolveRunningActivity(context: Context, args: JSONObject): LuaActivity? {
        val page = args.optString("page", "").trim()
        if (page.isNotBlank()) return LuaActivity.getActivity(page)

        val running = LuaActivity.getRunningActivities()
        if (running.isEmpty()) return null

        val raw = args.optString("path", "").trim()
        if (raw.isNotBlank()) {
            val project = resolveProjectPath(context, raw) ?: return null
            return LuaActivity.getActivityByLuaDir(project)
        }

        EditorBridge.currentProjectPath()?.takeIf { it.isNotBlank() }?.let { current ->
            LuaActivity.getActivityByLuaDir(current)?.let { return it }
        }
        return if (running.size == 1) running.values.first() else null
    }

    /** 返回第一个无法经 JSON 表达的形参类型名;全部可表达时返回 null。 */
    private fun unsupportedParam(method: Method, contextInjected: Boolean): String? {
        val types = method.parameterTypes
        for ((index, type) in types.withIndex()) {
            // 首个 Context 形参由框架注入,不需要 Lua 侧传
            if (contextInjected && index == 0) continue
            val target = if (method.isVarArgs && index == types.size - 1) type.componentType else type
            if (target != null && target !in SCALAR_PARAM_TYPES) return target.simpleName
        }
        return null
    }

    /** 解析实参:JSON 数组保留类型;分隔字符串按字面量推断。 */
    private fun parseLuaArgs(args: JSONObject): List<Any?> {
        val array = args.optJSONArray("args")
        if (array != null) {
            return (0 until array.length()).map { index -> jsonArgToJava(array.opt(index)) }
        }
        val raw = args.opt("args")
        val text = when (raw) {
            null, JSONObject.NULL -> ""
            is String -> raw
            else -> raw.toString()
        }
        if (text.isBlank()) return emptyList()
        return text.split('\n', ',').map { it.trim() }.filter { it.isNotEmpty() }.map { inferScalar(it) }
    }

    private fun jsonArgToJava(value: Any?): Any? = when (value) {
        null, JSONObject.NULL -> null
        is Boolean, is String, is Number -> value
        else -> value.toString()
    }

    private fun inferScalar(text: String): Any? = when {
        text.equals("true", true) -> true
        text.equals("false", true) -> false
        text.equals("nil", true) || text.equals("null", true) -> null
        INTEGER_ARG.matches(text) -> text.toLongOrNull() ?: text
        DECIMAL_ARG.matches(text) -> text.toDoubleOrNull() ?: text
        else -> text
    }

    /** 把 Lua 返回值转成 org.json 可序列化的形式。 */
    private fun luaValueToJson(value: LuaObject): Any {
        return try {
            when {
                value.isNil() -> JSONObject.NULL
                value.isBoolean() -> value.getBoolean()
                value.isInteger() -> value.getInteger()
                value.isNumber() -> value.getNumber()
                value.isString() -> value.getString()
                value.isTable() -> toJsonValue(value.getTable())
                value.isUserdata() -> {
                    val obj = runCatching { value.getObject() }.getOrNull()
                    if (obj == null) value.toString() else toJsonValue(obj)
                }
                else -> value.toString()
            }
        } catch (e: Exception) {
            "无法转换返回值: ${e.message}"
        }
    }

    /** 保证结果能被 org.json 序列化:非 JSON 类型退化为字符串。 */
    private fun toJsonValue(value: Any?): Any {
        val safe = toJsonSafe(value)
        // JSONObject.NULL 不是 JSONObject 实例,若落到 toString() 会变成字符串 "null"
        if (safe === JSONObject.NULL) return JSONObject.NULL
        return if (safe is JSONObject || safe is JSONArray || safe is String ||
            safe is Boolean || safe is Number
        ) safe else safe.toString()
    }

    private fun sameDir(a: String?, b: String?): Boolean {
        if (a.isNullOrBlank() || b.isNullOrBlank()) return false
        return runCatching { File(a).canonicalPath == File(b).canonicalPath }.getOrDefault(false)
    }

    // ------------------------------------------------------------------
    // 开发文档
    // ------------------------------------------------------------------

    /**
     * 读取并缓存某个 assets 下的文档文本。
     *
     * 文档随 APK 打包、构建后不再变化,因此首次读取后常驻内存,避免每次调用都做
     * 一次 IO + 解码。缓存键是 assets 内相对路径。
     */
    private val devDocCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** 必读文档及其推荐阅读顺序(与 assets/devdoc 保持一致)。 */
    private val CORE_DEV_DOCS = listOf(
        "SKILL.md" to "首要入口:控件复用铁律、Lua 运行时、MCP 工具清单与端到端流程",
        "MCP.md" to "MCP 协议细节与全部工具的参数参考",
        "NETWORK.md" to "网络权限与自动申请、两条 Lua 网络通道(Http / Https)",
        "ENCRYPTION.md" to "自研代码加密开发指南:威胁模型、现有机制、控制流平坦化/多壳/符号混淆等方案与可插拔接入"
    )

    /** 控件/运行时参考文档(与 assets/doc 保持一致)。 */
    private val REF_DEV_DOCS = listOf(
        "WidgetsCatalog.md" to "全部内置控件索引(先在这里找现成控件)",
        "Compose.md" to "在 Lua 里写 Compose:compose/state/remember 与组件属性速查",
        "LuaDraw.md" to "Lua 自定义绘制:LuaDrawable 回调语义 + canvas 原生模块逐函数参考与示例",
        "RuntimeAPI.md" to "全局对象与内置工具类(避免手写已有能力)",
        "MaterialTextField.md" to "输入框控件",
        "BitmapUtil.md" to "位图工具",
        "GlideUtil.md" to "图片加载工具",
        "OkHttpUtil.md" to "网络请求工具",
        "FastIOUtil.md" to "C 语言实现的快速文件读写工具",
        "RecyclerAdapterUtil.md" to "列表适配器工具"
    )

    private suspend fun listDevDocs(context: Context): JSONObject = withContext(Dispatchers.IO) {
        val listed = JSONArray()
        CORE_DEV_DOCS.forEachIndexed { index, (name, desc) ->
            listed.put(
                JSONObject()
                    .put("name", name)
                    .put("dir", DEVDOC_DIR)
                    .put("priority", index + 1)
                    .put("description", desc)
                    .put("available", devDocExists(context, DEVDOC_DIR, name))
            )
        }
        REF_DEV_DOCS.forEachIndexed { index, (name, desc) ->
            listed.put(
                JSONObject()
                    .put("name", name)
                    .put("dir", DOC_DIR)
                    .put("priority", CORE_DEV_DOCS.size + index + 1)
                    .put("description", desc)
                    .put("available", devDocExists(context, DOC_DIR, name))
            )
        }

        // 附带实际存在于 assets 的文件,便于发现清单之外新增的文档
        val onDisk = JSONArray()
        (readAssetList(context, DEVDOC_DIR) + readAssetList(context, DOC_DIR)).forEach { onDisk.put(it) }

        textResult(
            JSONObject()
                .put("hint", "写代码前先读 SKILL.md;需要具体控件/工具类时再读对应文档")
                .put("docs", listed)
                .put("filesOnDisk", onDisk)
                .toString(2)
        )
    }

    private suspend fun readDevDoc(context: Context, args: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        val rawName = args.optString("name", "").trim()

        // 省略 name:返回目录,等价于 list_dev_docs,方便"先看一眼有哪些"
        if (rawName.isEmpty()) return@withContext listDevDocs(context)

        val fileName = rawName.replace('\\', '/').substringAfterLast('/')
        if (!fileName.endsWith(".md", ignoreCase = true)) {
            return@withContext errorResult("只支持读取 .md 文档: $rawName")
        }
        if (fileName.contains("..")) {
            return@withContext errorResult("文档名非法: $rawName")
        }

        // 先查 devdoc/(核心开发文档),再查 doc/(控件参考)
        val dir = when {
            devDocExists(context, DEVDOC_DIR, fileName) -> DEVDOC_DIR
            devDocExists(context, DOC_DIR, fileName) -> DOC_DIR
            else -> return@withContext errorResult(
                "未找到文档: $fileName。可用 list_dev_docs 查看全部可用文档"
            )
        }

        val text = devDocCache.getOrPut("$dir/$fileName") {
            context.assets.open("$dir/$fileName").use { it.readBytes().toString(Charsets.UTF_8) }
        }
        val lines = text.split("\n")

        val startLine = args.optInt("startLine", 1).coerceAtLeast(1)
        val endLine = args.optInt("endLine", lines.size).let {
            if (it <= 0) lines.size else it.coerceAtMost(lines.size)
        }
        val maxChars = args.optInt("maxChars", 40000).let {
            if (it <= 0) 40000 else it.coerceAtMost(200000)
        }
        if (startLine > endLine) {
            return@withContext errorResult("startLine($startLine) 大于 endLine($endLine)")
        }

        val totalLines = lines.size
        var slice = lines.subList(startLine - 1, endLine).joinToString("\n")

        // 还有下文却被 maxChars 截断时,给出准确的续读位置
        var truncatedAt: Int? = null
        if (slice.length > maxChars) {
            val cut = slice.substring(0, maxChars)
            truncatedAt = startLine - 1 + cut.count { it == '\n' }
            slice = cut
        }

        textResult(
            JSONObject()
                .put("name", fileName)
                .put("dir", dir)
                .put("totalLines", totalLines)
                .put("startLine", startLine)
                .put("endLine", endLine)
                .put("truncated", truncatedAt != null)
                .put(
                    "nextStartLine",
                    truncatedAt?.let { it + 2 } ?: (if (endLine < totalLines) endLine + 1 else JSONObject.NULL)
                )
                .put("content", slice)
                .toString(2)
        )
    }

    /** assets 内的开发文档目录。 */
    private const val DEVDOC_DIR = "devdoc"

    /** assets 内的控件/运行时参考文档目录。 */
    private const val DOC_DIR = "doc"

    private fun devDocExists(context: Context, dir: String, name: String): Boolean =
        runCatching { context.assets.open("$dir/$name").use { true } }.getOrDefault(false)

    private fun readAssetList(context: Context, dir: String): List<String> =
        runCatching {
            context.assets.list(dir)?.filter { it.endsWith(".md", ignoreCase = true) }
                ?.map { "$dir/$it" }
                ?.sorted()
                ?: emptyList()
        }.getOrDefault(emptyList())

    // ------------------------------------------------------------------
    // JSON 辅助
    // ------------------------------------------------------------------

    private fun textResult(text: String): JSONObject =
        JSONObject()
            .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text)))
            .put("isError", false)

    private fun errorResult(message: String): JSONObject =
        JSONObject()
            .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", message)))
            .put("isError", true)

    private fun tool(name: String, description: String, properties: JSONObject, required: Array<String> = emptyArray()): JSONObject =
        JSONObject()
            .put("name", name)
            .put("description", description)
            .put(
                "inputSchema",
                JSONObject()
                    .put("type", "object")
                    .put("properties", properties)
                    .put("required", JSONArray(required.toList()))
            )

    /**
     * 把 Map/List/基本类型递归转换为 JSONObject/JSONArray。
     *
     * Android 的 org.json 在 toString 时遇到未知类型(如 HashMap)会抛异常,
     * 因此解析 settings.json 得到的嵌套 Map 必须先转换。
     */
    private fun toJsonSafe(value: Any?): Any {
        return when (value) {
            null -> JSONObject.NULL
            is Map<*, *> -> {
                val o = JSONObject()
                value.forEach { (k, v) -> if (k != null) o.put(k.toString(), toJsonSafe(v)) }
                o
            }
            is Iterable<*> -> {
                val a = JSONArray()
                value.forEach { a.put(toJsonSafe(it)) }
                a
            }
            is Array<*> -> {
                val a = JSONArray()
                value.forEach { a.put(toJsonSafe(it)) }
                a
            }
            else -> value
        }
    }

    private fun obj(vararg pairs: Pair<String, JSONObject>): JSONObject {
        val result = JSONObject()
        pairs.forEach { (key, value) -> result.put(key, value) }
        return result
    }

    private fun strProp(description: String): JSONObject =
        JSONObject().put("type", "string").put("description", description)

    private fun intProp(description: String): JSONObject =
        JSONObject().put("type", "integer").put("description", description)

    private fun boolProp(description: String): JSONObject =
        JSONObject().put("type", "boolean").put("description", description)
}
