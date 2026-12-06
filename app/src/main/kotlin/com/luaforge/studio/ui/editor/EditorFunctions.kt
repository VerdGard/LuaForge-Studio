package com.luaforge.studio.ui.editor

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import com.luaforge.studio.R
import com.luaforge.studio.build.ApkBuilder
import com.luaforge.studio.build.BuildType
import com.luaforge.studio.build.PackageMode
import com.luaforge.studio.ui.editor.viewmodel.EditorViewModel
import com.luaforge.studio.ui.settings.AbiTarget
import com.luaforge.studio.ui.settings.SettingsManager
import com.luaforge.studio.utils.ConsoleUtil
import com.luaforge.studio.utils.JsonUtil
import com.luaforge.studio.utils.LogCatcher
import com.luaforge.studio.utils.NonBlockingToastState
import com.luaforge.studio.utils.ProjectUtil
import com.luaforge.studio.utils.SettingsFile
import com.luajava.LuaState
import com.luajava.LuaStateFactory
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 编译当前文件
 */
suspend fun compileCurrentFile(
    viewModel: EditorViewModel,
    toast: NonBlockingToastState,
    context: Context,
    isCompilingFile: (Boolean) -> Unit
) {
    val currentFile = viewModel.activeFileState?.file
    if (currentFile == null) {
        toast.showToast(context.getString(R.string.code_editor_no_active_file))
        return
    }

    val fileName = currentFile.name
    val filePath = currentFile.absolutePath

    // 检查文件类型
    val isLuaFile = fileName.endsWith(".lua", ignoreCase = true)
    val isAlyFile = fileName.endsWith(".aly", ignoreCase = true)

    if (!isLuaFile && !isAlyFile) {
        toast.showToast(context.getString(R.string.code_editor_only_lua_aly))
        return
    }

    // 显示编译进度
    isCompilingFile(true)

    try {
        // 在后台线程执行编译
        val (compiledPath, errorMsg) = withContext(Dispatchers.IO) {
            var luaState: LuaState? = null
            try {
                // 先保存当前文件
                viewModel.saveCurrentFileSilently()

                // 创建 LuaState
                luaState = LuaStateFactory.newLuaState()
                luaState.openLibs()

                // 使用 ConsoleUtil.build 编译文件（自动处理 lua 和 aly 类型）
                val result = ConsoleUtil.build(luaState, filePath)
                val resultTable = result as? Map<*, *>
                val path = resultTable?.get("path") as? String
                val error = resultTable?.get("error") as? String

                Pair(path, error)
            } catch (e: Exception) {
                LogCatcher.e("CodeEditScreen", "编译文件失败: $filePath", e)
                Pair(null, e.message)
            } finally {
                // **必须 close()**。
                //
                // 旧实现只 `gc()` 就撒手,注释还写着"不关闭 LuaState" —— 但这里是
                // 每个文件编译都 `LuaStateFactory.newLuaState()` 新建的**私有**实例,
                // 不是共享状态。LuaState 持有 native lua_State 与 JNI 全局引用,
                // 只靠 finalize 兜底意味着:每次「运行/编译」都留下一整个 Lua
                // 虚拟机,直到 GC 与终结器队列轮到它为止。连续编译几十次就会看到
                // native 内存持续上涨。
                //
                // close() 是幂等的(内部先置 0 再释放),因此不必担心二次关闭;
                // 这里也仍保留 gc(),让循环引用在关闭前先释放,减少一次性峰值。
                luaState?.let {
                    try {
                        it.gc(LuaState.LUA_GCCOLLECT, 1)
                        it.top = 0 // 清理栈
                    } catch (e: Exception) {
                        LogCatcher.e("CodeEditScreen", "清理LuaState失败", e)
                    }
                    try {
                        if (!it.isClosed) it.close()
                    } catch (e: Exception) {
                        LogCatcher.e("CodeEditScreen", "关闭LuaState失败", e)
                    }
                }
            }
        }

        if (compiledPath != null) {
            // 显示成功消息
            toast.showToast(context.getString(R.string.code_editor_compile_success, compiledPath))

            // 重新加载编译后的文件
            if (isAlyFile) {
                val newFile = File(filePath.replace(".aly", ".lua"))
                if (newFile.exists()) {
                    // 重新打开编译后的文件
                    withContext(Dispatchers.Main) {
                        viewModel.openFile(newFile, currentFile.parent ?: "")
                    }
                }
            } else {
                // 对于.lua文件，重新加载当前文件以显示编译后的内容
                viewModel.reloadCurrentFile()
            }
        } else {
            // 显示具体的错误信息
            val displayError = errorMsg ?: context.getString(R.string.unknown_error)
            toast.showToast(context.getString(R.string.code_editor_compile_failed, displayError))
        }
    } catch (e: Exception) {
        LogCatcher.e("CodeEditScreen", "编译文件异常", e)
        toast.showToast(context.getString(R.string.code_editor_compile_exception, e.message))
    } finally {
        // 隐藏编译进度
        isCompilingFile(false)
    }
}

/**
 * 构建项目核心逻辑
 */
suspend fun buildProject(
    context: Context,
    projectPath: String,
    buildType: BuildType = BuildType.PROJECT_DEFAULT,
    abiTarget: AbiTarget = SettingsManager.currentSettings.abiTarget,
    packageMode: PackageMode = SettingsManager.currentSettings.packageMode
): String =
    withContext(Dispatchers.IO) {
        LogCatcher.i("CodeEditScreen", "开始构建项目，路径: $projectPath")
        LogCatcher.i("CodeEditScreen", "构建类型: $buildType")

        // 在构建前清理内存
        System.gc()

        // 读取 settings.json 文件
        val settingsFile = File(projectPath, "settings.json")
        if (!settingsFile.exists()) {
            return@withContext "error: ${context.getString(R.string.editor_build_settings_not_found)}"
        }

        // 使用JsonUtil解析settings.json
        val settings = try {
            val jsonString = SettingsFile.readText(settingsFile)
            JsonUtil.parseObject(jsonString)
        } catch (e: Exception) {
            LogCatcher.e("CodeEditScreen", "解析 settings.json 失败", e)
            return@withContext "error: ${context.getString(R.string.editor_build_parse_settings_failed, e.message)}"
        }

        // 提取构建所需参数
        val packageName = settings["package"] as? String ?: "com.example.myapp"
        var versionName = settings["versionName"] as? String ?: "1.0.0"
        var versionCode = settings["versionCode"] as? String ?: "1"

        // 构建辅助(设置 → 构建):自动把版本名改成当天日期、版本代码 +1,
        // 并写回 settings.json。默认关闭 —— 它会修改用户的项目文件。
        if (SettingsManager.currentSettings.buildAutoVersion) {
            ProjectUtil.autoVersionForBuild(settingsFile, versionName, versionCode, Date())
                ?.let { (name, code) ->
                    versionName = name
                    versionCode = code
                }
        }

        // 获取应用名称
        val appName = try {
            val application = JsonUtil.asMap(settings["application"])
            (application?.get("label") as? String) ?: File(projectPath).name
        } catch (e: Exception) {
            File(projectPath).name
        }

        // 获取调试模式
        val isDebug = try {
            val application = JsonUtil.asMap(settings["application"])
            (application?.get("debugmode") as? Boolean) ?: false
        } catch (e: Exception) {
            false
        }

        // 获取权限列表
        val permissions = try {
            val permissionList = settings["user_permission"] as? List<*>
            permissionList?.filterIsInstance<String>()?.toTypedArray() ?: emptyArray<String>()
        } catch (e: Exception) {
            emptyArray<String>()
        }
        
// 获取 Maven 依赖列表
val mavenDependencies = try {
    val implList = settings["implementation"] as? List<*>
    implList?.filterIsInstance<String>() ?: emptyList()
} catch (e: Exception) {
    emptyList<String>()
}

        // 获取图标路径（取自 settings.json 顶层 iconPath，净化后回退根 icon.png）
        val rawIcon = (settings["iconPath"] as? String ?: "icon.png").trim()
        val safeIcon = if (rawIcon.isEmpty() || rawIcon.startsWith("/") || rawIcon.contains("..")) {
            "icon.png"
        } else {
            rawIcon
        }
        val iconFile = File(projectPath, safeIcon)
        val iconPath = if (iconFile.exists()) iconFile.absolutePath else null

        // 获取加密项目开关（默认开启）
        val encryptProject = try {
            val application = JsonUtil.asMap(settings["application"])
            (application?.get("encrypt") as? Boolean) ?: true
        } catch (e: Exception) {
            true
        }

        // 获取合并 libs dex 开关（默认开启）
        val mergeDexEnabled = try {
            val application = JsonUtil.asMap(settings["application"])
            (application?.get("mergeDex") as? Boolean) ?: true
        } catch (e: Exception) {
            true
        }

        // 获取跳过编译(不加密)的文件列表(相对项目根路径,默认空)
        val skipCompileFiles = try {
            val application = JsonUtil.asMap(settings["application"])
            (application?.get("skipCompile") as? List<*>)?.mapNotNull { it as? String } ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }

        // 构建精简:全局设置开关(默认关闭)。开启后只把项目声明/引用的类打进 APK,
        // 并剔除与模板重复的类;详见 BuildSlimmer。
        val buildSlimEnabled = SettingsManager.currentSettings.buildSlimEnabled

        // 获取minSdkVersion和targetSdkVersion
        var minSdkVersion = 21  // 默认值
        var targetSdkVersion = 29 // 默认值

        try {
            val usesSdk = JsonUtil.asMap(settings["uses_sdk"])
            if (usesSdk != null) {
                val minSdkStr = usesSdk["minSdkVersion"] as? String
                val targetSdkStr = usesSdk["targetSdkVersion"] as? String

                if (minSdkStr != null) {
                    minSdkVersion = minSdkStr.toIntOrNull() ?: 21
                }

                if (targetSdkStr != null) {
                    targetSdkVersion = targetSdkStr.toIntOrNull() ?: 29
                }

                // 如果上面没有找到，尝试直接作为数字获取
                if (minSdkVersion == 21) {
                    minSdkVersion = (usesSdk["minSdkVersion"] as? Int) ?: 21
                }

                if (targetSdkVersion == 29) {
                    targetSdkVersion = (usesSdk["targetSdkVersion"] as? Int) ?: 29
                }
            }
        } catch (e: Exception) {
            LogCatcher.e("CodeEditScreen", "解析uses_sdk失败，使用默认值", e)
        }

        // 检查必要的文件
        val mainLuaFile = File(projectPath, "main.lua")
        if (!mainLuaFile.exists()) {
            return@withContext "error: ${context.getString(R.string.code_editor_main_lua_not_found)}"
        }

        // 设置外部存储的输出路径
        val externalStorageDir = File("/storage/emulated/0/LuaForge-Studio/build/")
        if (!externalStorageDir.exists()) {
            externalStorageDir.mkdirs()
        }

        // 产物命名:`名称_架构_构建类型.apk`
        //
        // 旧实现只写 `名称.apk`,再靠时间戳区分多次构建 —— 同一项目的
        // arm64 版与 32 位版、debug 与 release 版混在一个目录里无法凭文件名辨别,
        // 装错包排查成本很高。现在把两个正交维度直接写进文件名:
        //   架构    universal -> aut,arm64-v8a -> arm64-v8a,armeabi-v7a -> armeabi-v7a
        //   类型    PROJECT_DEFAULT -> aut,DEBUG -> debug,RELEASE -> release
        // 名称本身只替换文件名非法字符(保留 Unicode 字母,中文项目名不丢)。
        val cleanAppName = appName.replace("[\\\\W]".toRegex(), "_")
        val baseApkName = "${cleanAppName}_${abiTarget.artifactTag}_${buildType.artifactTag}_${packageMode.artifactTag}.apk"
        val apkFile = File(externalStorageDir, baseApkName)

        // 重名不覆盖:同名产物仍可能存在(例如同参数连续构建),此时追加时间戳后缀,
        // 保持「先构建的包不会被悄悄替换」这一既有行为。
        val finalApkFile = if (apkFile.exists()) {
            val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
            File(
                externalStorageDir,
                "${cleanAppName}_${abiTarget.artifactTag}_${buildType.artifactTag}_${packageMode.artifactTag}_$timestamp.apk"
            )
        } else {
            apkFile
        }

        val externalApkPath = finalApkFile.absolutePath

        LogCatcher.i("CodeEditScreen", "输出APK路径: $externalApkPath")

        // 调用新的 ApkBuilder 进行构建
        return@withContext try {
            val runtime = Runtime.getRuntime()
            val maxMemory = runtime.maxMemory()
            val usedMemory = runtime.totalMemory() - runtime.freeMemory()
            LogCatcher.i(
                "CodeEditScreen",
                "构建前内存 - 最大: ${maxMemory / 1024 / 1024}MB, 已用: ${usedMemory / 1024 / 1024}MB"
            )

            if ((usedMemory.toFloat() / maxMemory) > 0.8) {
                LogCatcher.w("CodeEditScreen", "内存使用过高，强制GC")
                System.gc()
                delay(500)
            }

            // 调用新的 ApkBuilder.bin 方法
            val result = ApkBuilder.bin(
                context,                     // context
                context.filesDir.absolutePath, // mRootDir
                projectPath,                 // projectPath
                appName,                     // appName
                packageName,                 // packageName
                versionName,                 // versionName
                versionCode,                 // versionCode
                iconPath,                    // iconPath
                permissions,                 // permissions
                isDebug,                     // isDebug
                externalApkPath,             // outputPath
                minSdkVersion,               // minSdkVersion
                targetSdkVersion,             // targetSdkVersion
                mavenDependencies,
                buildType,                   // 构建类型(跟随项目 / 未加密 / Debug / Release)
                encryptProject,              // settings.json 的 encrypt（PROJECT_DEFAULT 时生效）
                mergeDexEnabled,             // settings.json 的 mergeDex
                abiTarget,                   // 打包目标架构(通用/arm64-v8a/armeabi-v7a)
                skipCompileFiles,            // 跳过编译(不加密)的文件
                buildSlimEnabled,            // 构建精简(全局设置,默认关闭)
                packageMode,                 // 打包方式(普通加密 / dex / so)
                // 是否用项目名替换字节码签名里的 "LuaForge-Studio"
                SettingsManager.currentSettings.buildUseProjectSignature
            )

            // 构建后再次检查内存
            val finalUsedMemory = runtime.totalMemory() - runtime.freeMemory()
            LogCatcher.i("CodeEditScreen", "构建后内存 - 已用: ${finalUsedMemory / 1024 / 1024}MB")

            result
        } catch (e: Throwable) {
            if (e is OutOfMemoryError) {
                LogCatcher.e(
                    "CodeEditScreen",
                    "构建过程中内存溢出",
                    Exception("内存溢出: ${e.message}")
                )
                "error: ${context.getString(R.string.editor_build_out_of_memory)}"
            } else {
                val exception = if (e is Exception) e else Exception(e.toString(), null)
                LogCatcher.e("CodeEditScreen", "调用 ApkBuilder 构建失败", exception)
                "error: ${context.getString(R.string.code_editor_build_exception, e.message)}"
            }
        }
    }

/**
 * 备份项目核心逻辑
 */
suspend fun backupProject(context: Context, projectPath: String): String = withContext(Dispatchers.IO) {
    LogCatcher.i("CodeEditScreen", "开始备份项目，路径: $projectPath")

    // 创建备份目录
    val backupDir = File("/storage/emulated/0/LuaForge-Studio/backup/")
    if (!backupDir.exists()) {
        val created = backupDir.mkdirs()
        if (!created) {
            return@withContext "error: ${context.getString(R.string.editor_backup_dir_create_failed)}"
        }
    }

    // 获取项目名称
    val projectName = File(projectPath).name
    val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
    val backupFileName = "${projectName}_${timestamp}.zip"
    val backupFile = File(backupDir, backupFileName)

    try {
        // 用 use{} 保证异常路径也关闭:早期版本手动 zipOut.close(),一旦遍历中
        // 某个文件读取失败(权限不足/文件已被删),ZipOutputStream 连同它持有的
        // FileOutputStream(以及没写完的 zip 中央目录)都不会被关闭 —— 既泄漏 fd,
        // 也留下一个半截的备份文件,下次恢复时才炸。
        val projectFile = File(projectPath)
        ZipOutputStream(FileOutputStream(backupFile)).use { zipOut ->
            projectFile.walk().forEach { file ->
                if (file.isFile) {
                    // 计算相对路径
                    val relativePath = file.relativeTo(projectFile).path
                    val zipEntry = ZipEntry(relativePath)

                    // 设置压缩参数
                    zipEntry.time = file.lastModified()

                    // 添加文件到zip
                    zipOut.putNextEntry(zipEntry)

                    FileInputStream(file).use { input ->
                        input.copyTo(zipOut, bufferSize = 8192)
                    }

                    zipOut.closeEntry()
                }
            }
        }

        LogCatcher.i("CodeEditScreen", "备份成功，保存到: ${backupFile.absolutePath}")
        return@withContext backupFile.absolutePath

    } catch (e: Exception) {
        LogCatcher.e("CodeEditScreen", "备份项目失败", e)
        return@withContext "error: ${context.getString(R.string.code_editor_backup_failed, e.message)}"
    }
}

/**
 * 安装APK函数
 */
fun installApk(
    context: Context,
    filePath: String,
    toast: NonBlockingToastState,
    scope: CoroutineScope
) {
    try {
        val file = File(filePath)
        if (!file.exists()) {
            LogCatcher.e("CodeEditScreen", "APK文件不存在: $filePath")
            scope.launch {
                toast.showToast(context.getString(R.string.editor_install_apk_not_exists))
            }
            return
        }

        val intent = Intent(Intent.ACTION_VIEW).apply {
            // 检查Android版本
            val apkUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                // Android 7.0及以上使用FileProvider
                FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    file
                )
            } else {
                // Android 7.0以下使用传统方式
                Uri.fromFile(file)
            }

            setDataAndType(apkUri, "application/vnd.android.package-archive")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

            // 对于Android 7.0及以上，需要明确授予临时权限
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val resInfoList = context.packageManager
                    .queryIntentActivities(this, PackageManager.MATCH_DEFAULT_ONLY)
                for (resolveInfo in resInfoList) {
                    val packageName = resolveInfo.activityInfo.packageName
                    context.grantUriPermission(
                        packageName,
                        apkUri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }
            }
        }

        context.startActivity(intent)

        LogCatcher.i("CodeEditScreen", "正在安装APK: $filePath")

    } catch (e: ActivityNotFoundException) {
        LogCatcher.e("CodeEditScreen", "未找到安装程序", e)
        scope.launch {
            toast.showToast(context.getString(R.string.code_editor_install_not_found))
        }
    } catch (e: SecurityException) {
        LogCatcher.e("CodeEditScreen", "权限不足，无法安装", e)
        scope.launch {
            toast.showToast(context.getString(R.string.code_editor_install_permission_denied))
        }
    } catch (e: Exception) {
        LogCatcher.e("CodeEditScreen", "安装APK失败", e)
        scope.launch {
            toast.showToast(context.getString(R.string.code_editor_install_failed, e.message))
        }
    }
}

/**
 * 从项目的 settings.json 文件中读取 application.label
 */
fun getAppNameFromSettings(projectPath: String): String? {
    return try {
        val settingsFile = File(projectPath, "settings.json")
        if (settingsFile.exists() && settingsFile.isFile) {
            val jsonString = SettingsFile.readText(settingsFile)
            val settings = JsonUtil.parseObject(jsonString)

            val application = JsonUtil.asMap(settings["application"])
            val label = application?.get("label") as? String

            label
        } else {
            null
        }
    } catch (e: Exception) {
        LogCatcher.e("CodeEditScreen", "读取 settings.json 失败", e)
        null
    }
}