package com.luaforge.studio.utils

import android.content.Context
import android.net.Uri
import com.luaforge.studio.ProjectItem
import com.luaforge.studio.ui.project.TemplateItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.Date
import java.util.zip.ZipFile

object ProjectUtil {

    /**
     * 从目录加载项目
     */
    suspend fun loadProjectsFromDirectory(
        projectsPath: String,
        onProjectItemsChanged: (List<ProjectItem>) -> Unit
    ) {
        withContext(Dispatchers.IO) {
            if (projectsPath.isEmpty()) {
                withContext(Dispatchers.Main) {
                    onProjectItemsChanged(emptyList())
                }
                return@withContext
            }

            val projectsDir = File(projectsPath)

            if (!projectsDir.exists() || !projectsDir.isDirectory) {
                // 尝试创建目录
                projectsDir.mkdirs()
                withContext(Dispatchers.Main) {
                    onProjectItemsChanged(emptyList())
                }
                return@withContext
            }

            val projectList = mutableListOf<ProjectItem>()

            projectsDir.listFiles()?.forEach { projectDir ->
                if (projectDir.isDirectory) {
                    val projectItem = ProjectItem(
                        id = projectDir.name,
                        name = projectDir.name,
                        path = projectDir.absolutePath,
                        createdDate = Date(projectDir.lastModified()),
                        modifiedDate = Date(projectDir.lastModified())
                    )
                    projectList.add(projectItem)
                }
            }

            // 按修改时间排序，最新的在前面
            projectList.sortByDescending { it.modifiedDate }

            withContext(Dispatchers.Main) {
                onProjectItemsChanged(projectList)
            }
        }
    }

    /**
     * 生成默认项目名称
     */
    fun generateDefaultProjectName(projectsDir: File): String {
        val baseName = "My Application"
        var counter = 1

        while (true) {
            val projectName = "$baseName$counter"
            val projectDir = File(projectsDir, projectName)
            if (!projectDir.exists()) {
                return projectName
            }
            counter++
        }
    }

    /**
     * 生成包名（汉译英转小写）
     */
    fun generatePackageName(projectName: String): String {
        // 简单实现：将非字母数字字符替换为点，转为小写
        val cleanedName = projectName
            .replace("[^a-zA-Z0-9]".toRegex(), " ")
            .trim()
            .replace("\\s+".toRegex(), ".")
            .lowercase()

        return if (cleanedName.isNotEmpty()) {
            "myluaapp.$cleanedName"
        } else {
            "myluaapp.myapplication"
        }
    }

    /** 随机名称/包名用的字母表(只取小写字母,避免大小写混排造成的观感差异)。 */
    private const val RANDOM_ALPHABET = "abcdefghijklmnopqrstuvwxyz"

    /**
     * 生成一个随机项目名称:从 26 个字母中取 4~6 个。
     *
     * 「首字母 + 其余小写」而不是纯随机大小写,是为了让它看起来像个名字而不是
     * base64 片段;也能直接通过 [isValidPackageName] 的段规则。
     *
     * @param length 指定长度(4..6);不传则随机
     */
    fun generateRandomProjectName(length: Int = 0): String {
        val len = if (length in 4..6) length else (4..6).random()
        val sb = StringBuilder(len)
        repeat(len) { sb.append(RANDOM_ALPHABET.random()) }
        // 首字母大写:更像项目名,同时不影响包名生成(那里会 lower)
        return sb.replace(0, 1, sb[0].uppercaseChar().toString()).toString()
    }

    /**
     * 生成一个随机包名:`com.<4~6 个字母>.<4~6 个字母>`。
     *
     * 两段长度各自独立随机,与用户要求的格式一致。
     */
    fun generateRandomPackageName(): String {
        fun seg() = (4..6).random()
            .let { n -> buildString { repeat(n) { append(RANDOM_ALPHABET.random()) } } }
        return "com." + seg() + "." + seg()
    }

    /**
     * 构建辅助:把版本名改成当天日期(`yyyy.MM.dd`),版本代码在原值上 +1。
     *
     * ## 行为
     *
     * - 版本名**覆盖**为构建当天日期,不做递增 —— 用户要的是"这个包是哪天的";
     * - 版本代码必须递增,否则 Android 拒绝覆盖安装;非数字或缺失时从 1 起算;
     * - 结果**写回** `settings.json`,所以下一次构建是在这次的基础上再 +1,
     *   而不是每次都从同一个旧值加一(否则永远装不上覆盖包);
     * - 写回失败不影响本次构建 —— 版本号已经拿到了,只是下次不会递增。
     *
     * @return 生效的 (versionName, versionCode);失败时返回 null,调用方沿用原值
     */
    fun autoVersionForBuild(
        settingsFile: File,
        currentName: String,
        currentCode: String,
        now: java.util.Date = java.util.Date()
    ): Pair<String, String>? {
        val dateName = java.text.SimpleDateFormat("yyyy.MM.dd", java.util.Locale.US).format(now)
        val nextCode = ((currentCode.toIntOrNull() ?: 0) + 1).coerceAtLeast(1).toString()

        try {
            val jsonMap = JsonUtil.parseObject(SettingsFile.readText(settingsFile)).toMutableMap()
            jsonMap["versionName"] = dateName
            jsonMap["versionCode"] = nextCode
            SettingsFile.write(settingsFile, org.json.JSONObject(jsonMap).toString(4))
        } catch (e: Exception) {
            LogCatcher.e("ProjectUtil", "写回自动版本号失败(本次构建仍使用新版本号)", e)
        }
        // 记录一次便于排查"为什么商店里的版本号是这个"
        LogCatcher.i("ProjectUtil", "构建辅助:版本 $currentName($currentCode) → $dateName($nextCode)")
        return dateName to nextCode
    }

    /**
     * 验证包名格式
     */
    fun isValidPackageName(packageName: String): Boolean {
        return packageName.matches("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)*$".toRegex())
    }

    /**
     * 加载模板列表
     */
    suspend fun loadTemplates(
        context: Context,
        onLoaded: (List<TemplateItem>) -> Unit
    ) {
        withContext(Dispatchers.IO) {
            try {
                val templates = mutableListOf<TemplateItem>()

                // 列出 assets/templates 目录下的 zip 文件
                val assetManager = context.assets
                val templateFiles = assetManager.list("templates") ?: emptyArray()

                templateFiles.forEach { fileName ->
                    if (fileName.endsWith(".zip")) {
                        val templateName = fileName
                            .removeSuffix(".zip")
                            .replace("_", " ")
                            .replace("-", " ")
                            .split(" ")
                            .joinToString(" ") { it.replaceFirstChar { char -> char.uppercase() } }

                        // 尝试提取预览图片
                        val previewUri = extractPreviewImage(context, fileName)

                        templates.add(
                            TemplateItem(
                                name = templateName,
                                zipFileName = fileName,
                                previewUri = previewUri
                            )
                        )
                    }
                }

                // 按名称排序，但把Default.zip放在第一个
                templates.sortWith(
                    compareBy(
                        { !it.zipFileName.equals("Default.zip", ignoreCase = true) },
                        { it.name }
                    ))

                withContext(Dispatchers.Main) {
                    onLoaded(templates)
                }
            } catch (e: Exception) {
                e.printStackTrace()
                withContext(Dispatchers.Main) {
                    onLoaded(emptyList())
                }
            }
        }
    }

    /**
     * 提取模板预览图片
     */
    private fun extractPreviewImage(
        context: Context,
        zipFileName: String
    ): Uri? {
        return try {
            val cacheDir = File(context.cacheDir, "template_previews")
            cacheDir.mkdirs()

            val previewFile = File(cacheDir, "$zipFileName.preview.png")

            // 如果缓存文件已存在，直接返回
            if (previewFile.exists()) {
                return Uri.fromFile(previewFile)
            }

            // 从 assets 读取 zip 文件
            val assetManager = context.assets
            assetManager.open("templates/$zipFileName").use { inputStream ->
                // 将 zip 文件复制到临时文件
                val tempZipFile = File(cacheDir, "$zipFileName.temp")
                FileOutputStream(tempZipFile).use { outputStream ->
                    inputStream.copyTo(outputStream)
                }

                // 从 zip 文件中提取 Preview.png
                ZipFile(tempZipFile).use { zipFile ->
                    val previewEntry = zipFile.entries().toList().find {
                        it.name.equals("Preview.png", ignoreCase = true)
                    }

                    previewEntry?.let { entry ->
                        zipFile.getInputStream(entry).use { zipInputStream ->
                            FileOutputStream(previewFile).use { fileOutputStream ->
                                zipInputStream.copyTo(fileOutputStream)
                            }
                        }

                        // 清理临时文件
                        tempZipFile.delete()

                        return Uri.fromFile(previewFile)
                    }
                }

                // 清理临时文件
                tempZipFile.delete()
            }

            null
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    /**
     * 从缓存加载模板预览
     */
    fun loadTemplatePreview(
        context: Context,
        template: TemplateItem
    ): Any? {
        val cacheDir = File(context.cacheDir, "template_previews")
        val previewFile = File(cacheDir, "${template.zipFileName}.preview.png")

        return if (previewFile.exists()) {
            Uri.fromFile(previewFile)
        } else {
            null
        }
    }

    /**
     * 解压模板文件
     */
    fun extractTemplate(
        context: Context,
        template: TemplateItem,
        projectDir: File,
        projectName: String,
        packageName: String,
        debugMode: Boolean
    ) {
        val cacheDir = File(context.cacheDir, "template_extract")
        cacheDir.mkdirs()

        // 从 assets 读取 zip 文件
        val assetManager = context.assets
        assetManager.open("templates/${template.zipFileName}").use { inputStream ->
            // 将 zip 文件复制到临时文件
            val tempZipFile = File(cacheDir, "${template.zipFileName}.temp")
            FileOutputStream(tempZipFile).use { outputStream ->
                inputStream.copyTo(outputStream)
            }

            // 解压 zip 文件
            ZipFile(tempZipFile).use { zipFile ->
                for (entry in zipFile.entries()) {
                    // 跳过 Preview.png 文件
                    if (entry.name.equals("Preview.png", ignoreCase = true)) {
                        continue
                    }

                    val entryFile = File(projectDir, entry.name)

                    if (entry.isDirectory) {
                        entryFile.mkdirs()
                    } else {
                        // 确保父目录存在
                        entryFile.parentFile?.mkdirs()

                        // 写入文件
                        zipFile.getInputStream(entry).use { zipInputStream ->
                            FileOutputStream(entryFile).use { fileOutputStream ->
                                zipInputStream.copyTo(fileOutputStream)
                            }
                        }

                        // 如果是 settings.json 或 main.lua，需要替换内容
                        when {
                            entry.name.endsWith("settings.json") -> {
                                // 这里不处理globalUtils，由saveSettingsFile处理
                                updateSettingsFile(entryFile, projectName, packageName, debugMode)
                            }

                            entry.name.endsWith("main.lua") -> {
                                updateMainLuaFile(entryFile, projectName)
                            }
                        }
                    }
                }
            }

            // 清理临时文件
            tempZipFile.delete()
        }

        // 所有模板统一补上库目录,便于直接放原生库与三方库:
        //   libs/                  三方 dex/jar 与扁平原生库
        //   lib/arm64-v8a/         64 位原生库
        //   lib/armeabi-v7a/       32 位原生库
        // 空目录无法稳定存进 zip,故在此统一创建(对全部模板生效)。
        listOf("libs", "lib/arm64-v8a", "lib/armeabi-v7a").forEach { rel ->
            val dir = File(projectDir, rel)
            if (!dir.exists()) dir.mkdirs()
        }

        // 清理缓存目录
        cacheDir.deleteRecursively()
    }

    /**
     * 更新 main.lua 文件
     */
    fun updateMainLuaFile(mainLuaFile: File, projectName: String) {
        try {
            val content = mainLuaFile.readText()
            val updatedContent = content.replace("AppName", projectName)
            mainLuaFile.writeText(updatedContent)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    /**
     * 更新 settings.json 文件
     */
    fun updateSettingsFile(
        settingsFile: File,
        projectName: String,
        packageName: String,
        debugMode: Boolean
    ) {
        try {
            val jsonString = SettingsFile.readText(settingsFile)
            val jsonMap = JsonUtil.parseObject(jsonString).toMutableMap()

            // 更新包名
            jsonMap["package"] = packageName

            // 更新应用信息
            val applicationMap =
                JsonUtil.asMutableMap(jsonMap["application"]) ?: mutableMapOf()
            applicationMap["label"] = projectName
            applicationMap["debugmode"] = debugMode
            jsonMap["application"] = applicationMap

            // 写回文件 - 使用格式化输出（缩进4个空格）
            val updatedJson = JSONObject(jsonMap).toString(4)
            SettingsFile.write(settingsFile, updatedJson)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    /**
     * 更新 settings.json 文件（带全局Utils）
     */
    fun updateSettingsFile(
        settingsFile: File,
        projectName: String,
        packageName: String,
        debugMode: Boolean,
        globalUtils: List<String>
    ) {
        try {
            val jsonString = SettingsFile.readText(settingsFile)
            val jsonMap = JsonUtil.parseObject(jsonString).toMutableMap()

            // 更新包名
            jsonMap["package"] = packageName

            // 更新应用信息
            val applicationMap =
                JsonUtil.asMutableMap(jsonMap["application"]) ?: mutableMapOf()
            applicationMap["label"] = projectName
            applicationMap["debugmode"] = debugMode
            jsonMap["application"] = applicationMap

            // 更新全局Utils
            if (globalUtils.isNotEmpty()) {
                jsonMap["global_utils"] = globalUtils
            } else {
                // 如果没有选择任何全局Utils，则设置为空数组
                jsonMap["global_utils"] = emptyList<String>()
            }

            // 自动申请权限:模板里的 settings.json 还没有这个键,补一个默认 false,
            // 让用户直接打开文件就能看到开关存在,不必先跑一遍「项目属性」保存。
            if (!jsonMap.containsKey("auto_request_permissions")) {
                jsonMap["auto_request_permissions"] = false
            }

            // 写回文件 - 使用格式化输出（缩进4个空格）
            val updatedJson = JSONObject(jsonMap).toString(4)
            SettingsFile.write(settingsFile, updatedJson)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    /**
     * 保存 settings.json 文件（基础版本）
     */
    fun saveSettingsFile(
        projectDir: File,
        projectName: String,
        packageName: String,
        debugMode: Boolean
    ) {
        saveSettingsFile(projectDir, projectName, packageName, debugMode, emptyList())
    }

    /**
     * 保存 settings.json 文件（带全局Utils版本）
     */
    fun saveSettingsFile(
        projectDir: File,
        projectName: String,
        packageName: String,
        debugMode: Boolean,
        globalUtils: List<String>
    ) {
        val settingsFile = File(projectDir, "settings.json")

        // 如果已经存在（从模板复制），则更新它
        if (settingsFile.exists()) {
            updateSettingsFile(settingsFile, projectName, packageName, debugMode, globalUtils)
            return
        }

        // 创建默认的 settings.json - 使用明确的类型转换
        val settings = mutableMapOf<String, Any?>(
            "versionName" to "1.0",
            "versionCode" to "1",
            "uses_sdk" to mapOf(
                "minSdkVersion" to "21",
                "targetSdkVersion" to "29"
            ),
            "package" to packageName,
            "application" to mapOf(
                "label" to projectName,
                "debugmode" to debugMode
            ),
            "user_permission" to listOf(
                "WRITE_EXTERNAL_STORAGE",
                "READ_EXTERNAL_STORAGE",
                "INTERNET"
            ),
            // 自动申请权限:默认关闭。运行时的 LuaActivity 启动时读它,
            // 为 true 才向用户申请 user_permission 里尚未授予的运行时权限。
            "auto_request_permissions" to false,
            "implementation" to emptyList<String>(),
            "global_utils" to globalUtils  // 使用传入的globalUtils
        )

        try {
            // 使用格式化输出（缩进4个空格）
            val jsonString = JSONObject(settings as Map<*, *>).toString(4)
            SettingsFile.write(settingsFile, jsonString)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    /**
     * 创建默认的 main.lua 文件（备用）
     */
    fun createDefaultMainLuaFile(
        projectDir: File,
        projectName: String
    ) {
        val mainLuaFile = File(projectDir, "main.lua")

        // 如果已经存在（从模板复制），则跳过
        if (mainLuaFile.exists()) {
            return
        }

        val content = """
            require "import"
            import "android.app.*"
            import "android.os.*"
            import "android.widget.*"
            import "android.view.*"
            import "androidx.appcompat.widget.LinearLayoutCompat"

            activity
            .setTheme(R.style.Theme_Material3_Blue)
            .setTitle("$projectName")
            .setContentView(loadlayout("layout"))
        """.trimIndent()

        try {
            mainLuaFile.writeText(content)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    /**
     * 复制图标到项目
     */
    fun copyIconToProject(
        context: Context,
        iconUri: Uri,
        projectDir: File
    ) {
        try {
            val iconFile = File(projectDir, "icon.png")

            context.contentResolver.openInputStream(iconUri)?.use { inputStream ->
                FileOutputStream(iconFile).use { outputStream ->
                    inputStream.copyTo(outputStream)
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    /**
     * 解析项目图标路径（相对项目根）。
     *
     * 取 settings.json 顶层 `iconPath`；为空、绝对路径或含 `..` 时回退 `icon.png`，
     * 避免脏值引入项目外文件。同时兼容旧的 `icon` 键名。
     */
    fun projectIconPath(projectDir: File): String {
        val raw = try {
            val settingsFile = File(projectDir, "settings.json")
            if (!settingsFile.exists() || !settingsFile.isFile) {
                "icon.png"
            } else {
                val jsonMap = JsonUtil.parseObject(SettingsFile.readText(settingsFile))
                ((jsonMap["iconPath"] as? String) ?: (jsonMap["icon"] as? String) ?: "icon.png")
                    .trim()
            }
        } catch (e: Exception) {
            "icon.png"
        }
        return if (raw.isEmpty() || raw.startsWith("/") || raw.contains("..")) "icon.png" else raw
    }

    /**
     * 获取项目信息
     */
    suspend fun getProjectInfo(projectPath: String): Map<String, Any?> {
        return withContext(Dispatchers.IO) {
            val projectDir = File(projectPath)
            val info = mutableMapOf<String, Any?>()

            if (projectDir.exists() && projectDir.isDirectory) {
                // 基本信息
                info["name"] = projectDir.name
                info["path"] = projectDir.absolutePath
                info["lastModified"] = Date(projectDir.lastModified())

                // 检查settings.json文件
                val settingsFile = File(projectDir, "settings.json")
                if (settingsFile.exists() && settingsFile.isFile) {
                    try {
                        val jsonString = SettingsFile.readText(settingsFile)
                        val jsonMap = JsonUtil.parseObject(jsonString)
                        info["settings"] = jsonMap

                        // 获取全局Utils信息
                        val globalUtils = (jsonMap["global_utils"] as? List<*>) ?: emptyList<Any>()
                        info["global_utils"] = globalUtils
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }

                // 检查项目图标（遵从 settings.json 的 iconPath）
                val iconFile = File(projectDir, projectIconPath(projectDir))
                info["hasIcon"] = iconFile.exists() && iconFile.isFile

                // 统计文件数量
                val fileCount = projectDir.walk().filter { it.isFile }.count()
                info["fileCount"] = fileCount
            }

            info
        }
    }
}