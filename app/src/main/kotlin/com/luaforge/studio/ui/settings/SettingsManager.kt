package com.luaforge.studio.ui.settings

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.LocaleList
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.getSystemService
import androidx.core.os.LocaleListCompat
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.luaforge.studio.ui.theme.ThemeType
import com.luaforge.studio.utils.IconManager
import com.luaforge.studio.utils.LogCatcher
import com.luaforge.studio.utils.SecurePrefs
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File

// DataStore 实例
private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "app_settings")

// 定义所有存储键
private object PreferencesKeys {
    val THEME_TYPE = stringPreferencesKey("theme_type")
    val DARK_MODE = stringPreferencesKey("dark_mode")
    val FONT_SIZE_SCALE = floatPreferencesKey("font_size_scale")
    val SHAPE_SIZE_INDEX = intPreferencesKey("shape_size_index")
    val FONT_FAMILY_TYPE = stringPreferencesKey("font_family_type")
    val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
    val EDITOR_FONT_TYPE = stringPreferencesKey("editor_font_type")
    val CUSTOM_FONT_PATH = stringPreferencesKey("custom_font_path")
    val ENABLE_TAB_HISTORY = booleanPreferencesKey("enable_tab_history")
    val INDENT_GUIDE_ENABLED = booleanPreferencesKey("indentGuideEnabled")
    val PROJECT_STORAGE_PATH = stringPreferencesKey("project_storage_path")

    // 语法高亮颜色
    val CLASS_NAME_COLOR = intPreferencesKey("syntax_class_name_color")
    val LOCAL_VAR_COLOR = intPreferencesKey("syntax_local_var_color")
    val KEYWORD_COLOR = intPreferencesKey("syntax_keyword_color")
    val FUNCTION_NAME_COLOR = intPreferencesKey("syntax_function_color")
    val LITERAL_COLOR = intPreferencesKey("syntax_literal_color")
    val COMMENT_COLOR = intPreferencesKey("syntax_comment_color")
    val SELECTED_LINE_COLOR = intPreferencesKey("selected_line_color")

    val SELECTED_APP_ICON = stringPreferencesKey("selected_app_icon")

    // 补全大小写敏感设置项
    val COMPLETION_CASE_SENSITIVE = booleanPreferencesKey("completion_case_sensitive")

    // 排序方式和置顶项目列表
    val SORT_ORDER = stringPreferencesKey("sort_order")
    val PINNED_PROJECTS = stringPreferencesKey("pinned_projects")

    // 长按选中整行开关
    val LONG_PRESS_SELECT_LINE = booleanPreferencesKey("long_press_select_line")

    // Toast 位置
    val TOAST_POSITION = stringPreferencesKey("toast_position")
    // Toast 边框开关
    val TOAST_BORDER_ENABLED = booleanPreferencesKey("toast_border_enabled")

    val EDITOR_WORD_WRAP = booleanPreferencesKey("editor_word_wrap")
    // 三方控件支持:允许项目 libs/*.dex 里的自定义控件
    val THIRD_PARTY_WIDGET_SUPPORT = booleanPreferencesKey("third_party_widget_support")
    // 项目间自动换行独立:开=每项目独立换行状态;关=全局共享
    val EDITOR_WORD_WRAP_INDEPENDENT = booleanPreferencesKey("editor_word_wrap_independent")
    val EDITOR_WORD_WRAP_PROJECTS = stringPreferencesKey("editor_word_wrap_projects")

    // 【新增】每个项目上次选择的构建类型(JSON: {项目路径: BuildType.name})
    val BUILD_TYPE_BY_PROJECT = stringPreferencesKey("build_type_by_project")

    // 语言设置（使用 DataStore，不再用 SharedPreferences）
    val LANGUAGE_TAG = stringPreferencesKey("language_tag")

    // 【新增】十六进制颜色高亮开关
    val HEX_COLOR_HIGHLIGHT_ENABLED = booleanPreferencesKey("hex_color_highlight_enabled")

    // 【新增】MCP 服务设置
    val MCP_ENABLED = booleanPreferencesKey("mcp_enabled")
    val MCP_PORT = intPreferencesKey("mcp_port")
    val MCP_REQUIRE_TOKEN = booleanPreferencesKey("mcp_require_token")
    val MCP_TOKEN = stringPreferencesKey("mcp_token")

    // 【新增】MCP 前台保活与通知栏常驻
    val MCP_FOREGROUND_KEEPALIVE = booleanPreferencesKey("mcp_foreground_keepalive")
    val MCP_PERSISTENT_NOTIFICATION = booleanPreferencesKey("mcp_persistent_notification")
    val MCP_BATTERY_EXEMPT = booleanPreferencesKey("mcp_battery_exempt")

    // 【新增】符号自动补全开关:底部符号栏点击左括号/引号时自动补全配对并居中光标
    val SYMBOL_AUTO_PAIR = booleanPreferencesKey("symbol_auto_pair")

    // 【新增】打包目标架构:ARM32 / ARM64 / UNIVERSAL
    val ABI_TARGET = stringPreferencesKey("abi_target")

    // 【新增】构建精简:只把项目声明/引用到的类打进 APK,并剔除与模板重复的类
    val BUILD_SLIM = booleanPreferencesKey("build_slim_enabled")

    // 【新增】构建方式(Lua 载荷藏在哪):enc / dex / so
    val PACKAGE_MODE = stringPreferencesKey("package_mode")

    // 【新增】构建辅助:构建时按当前日期改写版本名、版本代码 +1 并写回 settings.json
    val BUILD_AUTO_VERSION = booleanPreferencesKey("build_auto_version")

    /**
     * 是否用项目名替换字节码签名里的 "LuaForge-Studio"。
     *
     * 默认关闭:签名属于"什么算本 VM 的字节码"这一契约,dump 与 load 必须
     * 用同一个值。默认关闭可以保证升级到本版本后,已有构建行为完全不变。
     */
    val BUILD_USE_PROJECT_SIGNATURE = booleanPreferencesKey("build_use_project_signature")

    // 【新增】局域网协同开发
    val COLLAB_ENABLED = booleanPreferencesKey("collab_enabled")
    val COLLAB_ROLE = stringPreferencesKey("collab_role")
    val COLLAB_PORT = intPreferencesKey("collab_port")
    val COLLAB_TOKEN = stringPreferencesKey("collab_token")
    val COLLAB_REMOTE_HOST = stringPreferencesKey("collab_remote_host")
    val COLLAB_REMOTE_PORT = intPreferencesKey("collab_remote_port")
    val COLLAB_SHARED_PROJECT = stringPreferencesKey("collab_shared_project")
    val COLLAB_LOCAL_PROJECT = stringPreferencesKey("collab_local_project")

    // 【新增】自定义签名文件
    val SIGN_ENABLED = booleanPreferencesKey("sign_custom_enabled")
    val SIGN_STORE_PATH = stringPreferencesKey("sign_store_path")
    val SIGN_STORE_PASSWORD = stringPreferencesKey("sign_store_password")
    val SIGN_KEY_ALIAS = stringPreferencesKey("sign_key_alias")
    val SIGN_KEY_PASSWORD = stringPreferencesKey("sign_key_password")
}

// 排序方式枚举
enum class SortOrder {
    NAME_ASC,           // 名称 A-Z
    NAME_DESC,          // 名称 Z-A
    DATE_MODIFIED_NEWEST, // 修改时间 最新
    DATE_MODIFIED_OLDEST  // 修改时间 最早
}

// Toast 位置枚举
enum class ToastPosition {
    TOP, BOTTOM
}

/**
 * 打包目标架构。
 * - [UNIVERSAL] 通用版:同时包含 armeabi-v7a 与 arm64-v8a,兼容所有设备(体积最大)
 * - [ARM64]     arm64-v8a(64 位):只保留 arm64-v8a
 * - [ARM32]     armeabi-v7a(32 位):只保留 armeabi-v7a
 *
 * [artifactTag] 是该架构在产物文件名中的片段,与 `构建类型` 一起构成
 * `名称_架构_类型.apk`;通用版写作 `aut`(自动适配设备 ABI)。
 */
enum class AbiTarget(val artifactTag: String) {
    UNIVERSAL("aut"), ARM64("arm64-v8a"), ARM32("armeabi-v7a")
}

object SettingsManager {

    private const val TAG = "SettingsManager"

    /**
     * 设置持久化专用协程作用域(进程级)。
     *
     * 旧实现每次保存都 `CoroutineScope(Dispatchers.IO).launch { ... }`:每个
     * 调用点新建一个**无父作用域、无法取消**的 scope。用户在设置页连着拨几个
     * 开关就会并发起多个 Datastore 写,它们彼此无序 —— 最后落盘的不一定是
     * 最后一次改动(经典的"设置改完重启又变回去")。
     *
     * 现在统一成一个作用域,配合 DataStore 自身的串行 edit 保证写入有序;
     * `CoroutineExceptionHandler` 兜住异常,避免单个写失败让整个 scope 失效。
     */
    private val saveScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, t ->
            LogCatcher.e(TAG, "设置持久化失败", t as? Exception)
        }
    )

    // 当前设置状态
    var currentSettings by mutableStateOf(SettingsData())

    // 设置变化监听器列表
    private val listeners = mutableListOf<(SettingsData) -> Unit>()

    /**
     * 获取固定项目存储路径（外部存储根目录）
     */
    private fun getFixedProjectStoragePath(): String {
        val baseDir = Environment.getExternalStorageDirectory()
        return File(baseDir, "LuaForge-Studio/project").absolutePath
    }

    // 注册设置变化监听器
    fun addListener(listener: (SettingsData) -> Unit) {
        listeners.add(listener)
    }

    // 移除设置变化监听器
    fun removeListener(listener: (SettingsData) -> Unit) {
        listeners.remove(listener)
    }

    // 更新设置并通知所有监听器
    fun updateSettings(newSettings: SettingsData) {
        currentSettings = newSettings
        notifyListeners()
    }

    // 通知所有监听器
    private fun notifyListeners() {
        listeners.forEach { listener ->
            listener(currentSettings)
        }
    }

    // 从 DataStore 异步加载设置
    suspend fun loadSavedSettings(context: Context) {
        val preferences = context.dataStore.data.first()

        val themeType = ThemeType.valueOf(
            preferences[PreferencesKeys.THEME_TYPE] ?: "GREEN"
        )
        val darkMode = DarkMode.valueOf(
            preferences[PreferencesKeys.DARK_MODE] ?: "FOLLOW_SYSTEM"
        )
        val fontSizeScale = preferences[PreferencesKeys.FONT_SIZE_SCALE] ?: 1.0f
        val shapeSizeIndex = preferences[PreferencesKeys.SHAPE_SIZE_INDEX] ?: 2
        val fontFamilyType = FontFamilyType.valueOf(
            preferences[PreferencesKeys.FONT_FAMILY_TYPE] ?: "DEFAULT"
        )
        // 默认开启:Android 12+ 优先用系统动态取色,低版本自动回退到主题色(见 Theme.kt)。
        val dynamicColor = preferences[PreferencesKeys.DYNAMIC_COLOR] ?: true
        val editorFontType = EditorFontType.valueOf(
            preferences[PreferencesKeys.EDITOR_FONT_TYPE] ?: "JETBRAINS_MONO"
        )
        val customFontPath = preferences[PreferencesKeys.CUSTOM_FONT_PATH] ?: ""
        val enableTabHistory = preferences[PreferencesKeys.ENABLE_TAB_HISTORY] ?: true
        val indentGuideEnabled = preferences[PreferencesKeys.INDENT_GUIDE_ENABLED] ?: true

        val fixedPath = getFixedProjectStoragePath()

        val classNameColor = preferences[PreferencesKeys.CLASS_NAME_COLOR] ?: 0xFF6E81D9.toInt()
        val localVariableColor = preferences[PreferencesKeys.LOCAL_VAR_COLOR] ?: 0xFFAAAA88.toInt()
        val keywordColor = preferences[PreferencesKeys.KEYWORD_COLOR] ?: 0xFFFF565E.toInt()
        val functionNameColor =
            preferences[PreferencesKeys.FUNCTION_NAME_COLOR] ?: 0xFF2196F3.toInt()
        val literalColor = preferences[PreferencesKeys.LITERAL_COLOR] ?: 0xFF008080.toInt()
        val commentColor = preferences[PreferencesKeys.COMMENT_COLOR] ?: 0xFFA7A8A8.toInt()
        val selectedLineColor =
            preferences[PreferencesKeys.SELECTED_LINE_COLOR] ?: 0x33000000

        // 加载补全大小写敏感设置项
        val completionCaseSensitive =
            preferences[PreferencesKeys.COMPLETION_CASE_SENSITIVE] ?: true

        val selectedAppIconName = preferences[PreferencesKeys.SELECTED_APP_ICON] ?: "PLAY_STORE"
        val selectedAppIcon = try {
            IconManager.AppIcon.valueOf(selectedAppIconName)
        } catch (_: Exception) {
            IconManager.AppIcon.PLAY_STORE
        }

        // 加载排序方式
        val sortOrderName = preferences[PreferencesKeys.SORT_ORDER] ?: "NAME_ASC"
        val sortOrder = try {
            SortOrder.valueOf(sortOrderName)
        } catch (_: Exception) {
            SortOrder.NAME_ASC
        }

        // 加载置顶项目列表（存储为 JSON 字符串）
        val pinnedProjectsJson = preferences[PreferencesKeys.PINNED_PROJECTS] ?: "[]"
        val pinnedProjects: Set<String> = try {
            val type = object : TypeToken<Set<String>>() {}.type
            Gson().fromJson(pinnedProjectsJson, type)
        } catch (_: Exception) {
            emptySet()
        }

        // 加载长按选中整行开关(默认开启)
        val longPressSelectLine = preferences[PreferencesKeys.LONG_PRESS_SELECT_LINE] ?: true

        // 加载 Toast 位置
        val toastPositionName = preferences[PreferencesKeys.TOAST_POSITION] ?: "BOTTOM"
        val toastPosition = try {
            ToastPosition.valueOf(toastPositionName)
        } catch (_: Exception) {
            ToastPosition.BOTTOM
        }

        // 加载 Toast 边框开关
        val toastBorderEnabled = preferences[PreferencesKeys.TOAST_BORDER_ENABLED] ?: false

        val editorWordWrap = preferences[PreferencesKeys.EDITOR_WORD_WRAP] ?: false
        val thirdPartyWidgetSupport = preferences[PreferencesKeys.THIRD_PARTY_WIDGET_SUPPORT] ?: true
        val perProjectWordWrap = preferences[PreferencesKeys.EDITOR_WORD_WRAP_INDEPENDENT] ?: true
        val editorWordWrapByProject: Map<String, Boolean> = try {
            val type = object : TypeToken<Map<String, Boolean>>() {}.type
            Gson().fromJson(preferences[PreferencesKeys.EDITOR_WORD_WRAP_PROJECTS] ?: "{}", type)
                ?: emptyMap()
        } catch (_: Exception) {
            emptyMap()
        }

        // 从 DataStore 加载语言设置（未设置时跟随系统，避免强制切换语言）
        val languageTag = preferences[PreferencesKeys.LANGUAGE_TAG] ?: ""

        // 【新增】加载十六进制颜色高亮开关
        val hexColorHighlightEnabled = preferences[PreferencesKeys.HEX_COLOR_HIGHLIGHT_ENABLED] ?: true

        // 【新增】加载 MCP 服务设置
        val mcpEnabled = preferences[PreferencesKeys.MCP_ENABLED] ?: false
        val mcpPort = preferences[PreferencesKeys.MCP_PORT] ?: 9123
        val mcpRequireToken = preferences[PreferencesKeys.MCP_REQUIRE_TOKEN] ?: false
        // 敏感值落盘是密文,读出来要解密(见 SecurePrefs)
        val mcpToken = SecurePrefs.open(preferences[PreferencesKeys.MCP_TOKEN])

        val mcpForegroundKeepAlive = preferences[PreferencesKeys.MCP_FOREGROUND_KEEPALIVE] ?: false
        val mcpPersistentNotification = preferences[PreferencesKeys.MCP_PERSISTENT_NOTIFICATION] ?: false

        // 【新增】符号自动补全(默认开启)
        val symbolAutoPair = preferences[PreferencesKeys.SYMBOL_AUTO_PAIR] ?: true

        // 【新增】打包目标架构(默认通用版)
        val abiTargetName = preferences[PreferencesKeys.ABI_TARGET] ?: "UNIVERSAL"
        val abiTarget = try {
            AbiTarget.valueOf(abiTargetName)
        } catch (_: Exception) {
            AbiTarget.UNIVERSAL
        }

        // 【新增】构建精简(默认关闭:首次使用者应拿到与旧版完全一致的包)
        val buildSlimEnabled = preferences[PreferencesKeys.BUILD_SLIM] ?: false

        // 【新增】构建方式(默认普通加密:不改变老用户产物的既有形态)
        val packageMode = com.luaforge.studio.build.PackageMode.fromName(
            preferences[PreferencesKeys.PACKAGE_MODE]
        )

        // 【新增】构建辅助(默认关闭)
        val buildAutoVersion = preferences[PreferencesKeys.BUILD_AUTO_VERSION] ?: false
        val buildUseProjectSignature =
            preferences[PreferencesKeys.BUILD_USE_PROJECT_SIGNATURE] ?: false

        // 【新增】每项目上次的构建类型
        val buildTypeByProject: Map<String, String> = try {
            val type = object : TypeToken<Map<String, String>>() {}.type
            Gson().fromJson(preferences[PreferencesKeys.BUILD_TYPE_BY_PROJECT] ?: "{}", type)
                ?: emptyMap()
        } catch (_: Exception) {
            emptyMap()
        }

        // 【新增】加载协同设置
        val collabEnabled = preferences[PreferencesKeys.COLLAB_ENABLED] ?: false
        val collabRole = preferences[PreferencesKeys.COLLAB_ROLE] ?: "HOST"
        val collabPort = preferences[PreferencesKeys.COLLAB_PORT] ?: 9188
        val collabToken = preferences[PreferencesKeys.COLLAB_TOKEN] ?: ""
        val collabRemoteHost = preferences[PreferencesKeys.COLLAB_REMOTE_HOST] ?: ""
        val collabRemotePort = preferences[PreferencesKeys.COLLAB_REMOTE_PORT] ?: 9188
        val collabSharedProject = preferences[PreferencesKeys.COLLAB_SHARED_PROJECT] ?: ""
        val collabLocalProject = preferences[PreferencesKeys.COLLAB_LOCAL_PROJECT] ?: ""

        // 【新增】加载自定义签名文件
        val signCustomEnabled = preferences[PreferencesKeys.SIGN_ENABLED] ?: false
        val signStorePath = preferences[PreferencesKeys.SIGN_STORE_PATH] ?: ""
        val signStorePassword = SecurePrefs.open(preferences[PreferencesKeys.SIGN_STORE_PASSWORD])
        val signKeyAlias = preferences[PreferencesKeys.SIGN_KEY_ALIAS] ?: ""
        val signKeyPassword = SecurePrefs.open(preferences[PreferencesKeys.SIGN_KEY_PASSWORD])

        updateSettings(
            SettingsData(
                themeType = themeType,
                darkMode = darkMode,
                projectStoragePath = fixedPath,
                fontSizeScale = fontSizeScale,
                shapeSizeIndex = shapeSizeIndex,
                fontFamilyType = fontFamilyType,
                dynamicColor = dynamicColor,
                editorFontType = editorFontType,
                customFontPath = customFontPath,
                enableTabHistory = enableTabHistory,
                classNameColor = Color(classNameColor),
                localVariableColor = Color(localVariableColor),
                keywordColor = Color(keywordColor),
                functionNameColor = Color(functionNameColor),
                literalColor = Color(literalColor),
                commentColor = Color(commentColor),
                selectedLineColor = Color(selectedLineColor),
                indentGuideEnabled = indentGuideEnabled,
                selectedAppIcon = selectedAppIcon,
                completionCaseSensitive = completionCaseSensitive,
                sortOrder = sortOrder,
                pinnedProjects = pinnedProjects,
                longPressSelectLine = longPressSelectLine,
                toastPosition = toastPosition,
                toastBorderEnabled = toastBorderEnabled,
                editorWordWrap = editorWordWrap,
                thirdPartyWidgetSupport = thirdPartyWidgetSupport,
                perProjectWordWrap = perProjectWordWrap,
                editorWordWrapByProject = editorWordWrapByProject,
                languageTag = languageTag,
                hexColorHighlightEnabled = hexColorHighlightEnabled,
                mcpEnabled = mcpEnabled,                  // 【新增】
                mcpPort = mcpPort,                        // 【新增】
                mcpRequireToken = mcpRequireToken,        // 【新增】
                mcpToken = mcpToken,                      // 【新增】
                mcpForegroundKeepAlive = mcpForegroundKeepAlive,      // 【新增】
                mcpPersistentNotification = mcpPersistentNotification, // 【新增】
                symbolAutoPair = symbolAutoPair,                    // 【新增】
                abiTarget = abiTarget,                             // 【新增】
                buildSlimEnabled = buildSlimEnabled,               // 【新增】
                packageMode = packageMode,                         // 【新增】
                buildAutoVersion = buildAutoVersion,
                buildUseProjectSignature = buildUseProjectSignature,               // 【新增】
                buildTypeByProject = buildTypeByProject,           // 【新增】
                collabEnabled = collabEnabled,                     // 【新增】
                collabRole = collabRole,                           // 【新增】
                collabPort = collabPort,                           // 【新增】
                collabToken = collabToken,                         // 【新增】
                collabRemoteHost = collabRemoteHost,               // 【新增】
                collabRemotePort = collabRemotePort,               // 【新增】
                collabSharedProject = collabSharedProject,         // 【新增】
                collabLocalProject = collabLocalProject,           // 【新增】
                signCustomEnabled = signCustomEnabled,             // 【新增】
                signStorePath = signStorePath,                     // 【新增】
                signStorePassword = signStorePassword,             // 【新增】
                signKeyAlias = signKeyAlias,                       // 【新增】
                signKeyPassword = signKeyPassword                  // 【新增】
            )
        )
    }

    // 异步保存设置到 DataStore
    suspend fun saveSettingsAsync(context: Context) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.THEME_TYPE] = currentSettings.themeType.name
            preferences[PreferencesKeys.DARK_MODE] = currentSettings.darkMode.name
            preferences[PreferencesKeys.FONT_SIZE_SCALE] = currentSettings.fontSizeScale
            preferences[PreferencesKeys.SHAPE_SIZE_INDEX] = currentSettings.shapeSizeIndex
            preferences[PreferencesKeys.FONT_FAMILY_TYPE] = currentSettings.fontFamilyType.name
            preferences[PreferencesKeys.DYNAMIC_COLOR] = currentSettings.dynamicColor
            preferences[PreferencesKeys.EDITOR_FONT_TYPE] = currentSettings.editorFontType.name
            preferences[PreferencesKeys.CUSTOM_FONT_PATH] = currentSettings.customFontPath
            preferences[PreferencesKeys.ENABLE_TAB_HISTORY] = currentSettings.enableTabHistory
            preferences[PreferencesKeys.INDENT_GUIDE_ENABLED] = currentSettings.indentGuideEnabled
            preferences[PreferencesKeys.PROJECT_STORAGE_PATH] = currentSettings.projectStoragePath

            preferences[PreferencesKeys.CLASS_NAME_COLOR] = currentSettings.classNameColor.toArgb()
            preferences[PreferencesKeys.LOCAL_VAR_COLOR] =
                currentSettings.localVariableColor.toArgb()
            preferences[PreferencesKeys.KEYWORD_COLOR] = currentSettings.keywordColor.toArgb()
            preferences[PreferencesKeys.FUNCTION_NAME_COLOR] =
                currentSettings.functionNameColor.toArgb()
            preferences[PreferencesKeys.LITERAL_COLOR] = currentSettings.literalColor.toArgb()
            preferences[PreferencesKeys.COMMENT_COLOR] = currentSettings.commentColor.toArgb()
            preferences[PreferencesKeys.SELECTED_LINE_COLOR] =
                currentSettings.selectedLineColor.toArgb()

            preferences[PreferencesKeys.COMPLETION_CASE_SENSITIVE] =
                currentSettings.completionCaseSensitive

            preferences[PreferencesKeys.SELECTED_APP_ICON] = currentSettings.selectedAppIcon.name

            preferences[PreferencesKeys.SORT_ORDER] = currentSettings.sortOrder.name

            val pinnedJson = Gson().toJson(currentSettings.pinnedProjects)
            preferences[PreferencesKeys.PINNED_PROJECTS] = pinnedJson

            preferences[PreferencesKeys.LONG_PRESS_SELECT_LINE] = currentSettings.longPressSelectLine

            preferences[PreferencesKeys.TOAST_POSITION] = currentSettings.toastPosition.name

            preferences[PreferencesKeys.TOAST_BORDER_ENABLED] = currentSettings.toastBorderEnabled

            preferences[PreferencesKeys.EDITOR_WORD_WRAP] = currentSettings.editorWordWrap
            preferences[PreferencesKeys.THIRD_PARTY_WIDGET_SUPPORT] = currentSettings.thirdPartyWidgetSupport
            preferences[PreferencesKeys.EDITOR_WORD_WRAP_INDEPENDENT] = currentSettings.perProjectWordWrap
            preferences[PreferencesKeys.EDITOR_WORD_WRAP_PROJECTS] =
                Gson().toJson(currentSettings.editorWordWrapByProject)

            // 保存语言设置到 DataStore
            preferences[PreferencesKeys.LANGUAGE_TAG] = currentSettings.languageTag

            // 【新增】保存十六进制颜色高亮开关
            preferences[PreferencesKeys.HEX_COLOR_HIGHLIGHT_ENABLED] = currentSettings.hexColorHighlightEnabled
       

            // 【新增】保存 MCP 服务设置
            preferences[PreferencesKeys.MCP_ENABLED] = currentSettings.mcpEnabled
            preferences[PreferencesKeys.MCP_PORT] = currentSettings.mcpPort
            preferences[PreferencesKeys.MCP_REQUIRE_TOKEN] = currentSettings.mcpRequireToken
            preferences[PreferencesKeys.MCP_TOKEN] = SecurePrefs.seal(currentSettings.mcpToken)
            preferences[PreferencesKeys.MCP_FOREGROUND_KEEPALIVE] = currentSettings.mcpForegroundKeepAlive
            preferences[PreferencesKeys.MCP_PERSISTENT_NOTIFICATION] = currentSettings.mcpPersistentNotification
            preferences[PreferencesKeys.MCP_BATTERY_EXEMPT] = currentSettings.mcpBatteryExempt

            // 【新增】保存符号自动补全与打包目标架构
            preferences[PreferencesKeys.SYMBOL_AUTO_PAIR] = currentSettings.symbolAutoPair
            preferences[PreferencesKeys.ABI_TARGET] = currentSettings.abiTarget.name
            preferences[PreferencesKeys.BUILD_SLIM] = currentSettings.buildSlimEnabled
            preferences[PreferencesKeys.PACKAGE_MODE] = currentSettings.packageMode.name
            preferences[PreferencesKeys.BUILD_AUTO_VERSION] = currentSettings.buildAutoVersion
            preferences[PreferencesKeys.BUILD_USE_PROJECT_SIGNATURE] =
                currentSettings.buildUseProjectSignature
            preferences[PreferencesKeys.BUILD_TYPE_BY_PROJECT] =
                Gson().toJson(currentSettings.buildTypeByProject)

            // 【新增】保存协同设置
            preferences[PreferencesKeys.COLLAB_ENABLED] = currentSettings.collabEnabled
            preferences[PreferencesKeys.COLLAB_ROLE] = currentSettings.collabRole
            preferences[PreferencesKeys.COLLAB_PORT] = currentSettings.collabPort
            preferences[PreferencesKeys.COLLAB_TOKEN] = currentSettings.collabToken
            preferences[PreferencesKeys.COLLAB_REMOTE_HOST] = currentSettings.collabRemoteHost
            preferences[PreferencesKeys.COLLAB_REMOTE_PORT] = currentSettings.collabRemotePort
            preferences[PreferencesKeys.COLLAB_SHARED_PROJECT] = currentSettings.collabSharedProject
            preferences[PreferencesKeys.COLLAB_LOCAL_PROJECT] = currentSettings.collabLocalProject

            // 【新增】保存自定义签名文件
            preferences[PreferencesKeys.SIGN_ENABLED] = currentSettings.signCustomEnabled
            preferences[PreferencesKeys.SIGN_STORE_PATH] = currentSettings.signStorePath
            preferences[PreferencesKeys.SIGN_STORE_PASSWORD] = SecurePrefs.seal(currentSettings.signStorePassword)
            preferences[PreferencesKeys.SIGN_KEY_ALIAS] = currentSettings.signKeyAlias
            preferences[PreferencesKeys.SIGN_KEY_PASSWORD] = SecurePrefs.seal(currentSettings.signKeyPassword)
        }
        notifyListeners()
    }

    // 保存设置（在后台协程中执行）
    fun saveSettings(context: Context) {
        saveScope.launch { saveSettingsAsync(context) }
    }

    /** 每项目换行状态的规范化键(去掉结尾分隔符,避免同一路径出现两种写法)。 */
    private fun normalizeProjectPath(projectPath: String): String =
        projectPath.trimEnd('/', '\\')

    /**
     * 读取某项目上次确认的构建类型。
     *
     * @return 记录值;没有记录或值非法时返回 null,由调用方决定默认值
     */
    fun getBuildType(projectPath: String?): com.luaforge.studio.build.BuildType? {
        if (projectPath.isNullOrBlank()) return null
        // 没有记录时返回 null,交给调用方决定默认值(构建对话框用自己的默认);
        // 有记录则走枚举的统一解析,避免"这里一套规则、别处另一套"。
        val name = currentSettings.buildTypeByProject[normalizeProjectPath(projectPath)] ?: return null
        return com.luaforge.studio.build.BuildType.fromName(name)
    }

    /** 记住某项目这次确认的构建类型。 */
    suspend fun setBuildType(context: Context, projectPath: String?, typeName: String) {
        if (projectPath.isNullOrBlank()) return
        val key = normalizeProjectPath(projectPath)
        updateSettings(
            currentSettings.copy(
                buildTypeByProject = currentSettings.buildTypeByProject + (key to typeName)
            )
        )
    }

    /**
     * 读取某项目应使用的自动换行状态。
     * 独立开关关闭或未指定项目时 → 全局 editorWordWrap;
     * 否则取项目级记录,缺失时回退全局值。
     */
    fun getEditorWordWrap(projectPath: String?): Boolean {
        val global = currentSettings.editorWordWrap
        if (!currentSettings.perProjectWordWrap || projectPath.isNullOrBlank()) return global
        return currentSettings.editorWordWrapByProject[normalizeProjectPath(projectPath)] ?: global
    }

    /** 写入某项目的自动换行状态:独立开关开启且路径有效 → 项目级;否则写全局。 */
    fun setEditorWordWrap(context: Context, projectPath: String?, value: Boolean) {
        if (currentSettings.perProjectWordWrap && !projectPath.isNullOrBlank()) {
            val key = normalizeProjectPath(projectPath)
            updateSettings(
                currentSettings.copy(
                    editorWordWrapByProject = currentSettings.editorWordWrapByProject + (key to value)
                )
            )
        } else {
            updateSettings(currentSettings.copy(editorWordWrap = value))
        }
        saveSettings(context)
    }

    /**
     * 确保项目目录存在
     */
    fun ensureProjectDirectoryExists(): Boolean {
        val projectDir = File(currentSettings.projectStoragePath)
        return try {
            if (!projectDir.exists()) {
                // mkdirs 失败常见于上级目录不存在或权限不足,先补建上级再重试
                projectDir.mkdirs()
            }
            if (!projectDir.exists()) {
                // 兜底:用系统 mkdir 再试一次。
                // **不再 Thread.sleep(200)** —— 旧实现在这里等待 200ms,而该方法
                // 由 MainActivity 的 LaunchedEffect 在主线程调用,每次切换存储路径
                // 都会让首帧卡顿 200ms。改为 waitFor 且带超时,并把整段调用挪到
                // IO 线程(见 MainActivity)。
                val process = Runtime.getRuntime()
                    .exec(arrayOf("mkdir", "-p", projectDir.absolutePath))
                process.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)
            }
            projectDir.exists() && projectDir.canWrite()
        } catch (e: Exception) {
            LogCatcher.e(TAG, "确保项目目录存在失败", e)
            false
        }
    }

    /**
     * 生成一个随机的 MCP 访问令牌
     */
    fun generateMcpToken(): String =
        java.util.UUID.randomUUID().toString().replace("-", "").take(24)

    /**
     * 设置应用语言（兼容 Android 13+ 和旧版本）
     * 会自动重启 Activity 使语言生效
     */
    fun setAppLanguage(context: Context, languageTag: String) {
        // 更新内存中的设置
        val newSettings = currentSettings.copy(languageTag = languageTag)
        updateSettings(newSettings)

        // 异步保存到 DataStore
        saveScope.launch {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.LANGUAGE_TAG] = languageTag
            }
        }

        // 设置系统语言
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val localeManager = context.getSystemService<LocaleManager>()
            localeManager?.applicationLocales = LocaleList.forLanguageTags(languageTag)
        } else {
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(languageTag))
        }

    }

    /**
     * 同步加载语言设置（用于启动时）
     * 从 DataStore 读取，如果失败返回默认值
     */
    fun loadLanguageSync(context: Context): String {
        return try {
            // 尝试从 DataStore 同步读取（使用 runBlocking 或直接访问）
            // 但由于 DataStore 是异步的，这里用 currentSettings 作为回退
            currentSettings.languageTag
        } catch (_: Exception) {
            "zh"
        }
    }
}

data class SettingsData(
    val themeType: ThemeType = ThemeType.GREEN,
    val darkMode: DarkMode = DarkMode.FOLLOW_SYSTEM,
    val projectStoragePath: String = "/storage/emulated/0/LuaForge-Studio/project/",
    val fontSizeScale: Float = 1.0f,
    val shapeSizeIndex: Int = 2,
    val fontFamilyType: FontFamilyType = FontFamilyType.DEFAULT,
    /** 动态取色(Android 12+),默认开启 */
    val dynamicColor: Boolean = true,
    val editorFontType: EditorFontType = EditorFontType.JETBRAINS_MONO,
    val customFontPath: String = "",
    val enableTabHistory: Boolean = true,
    val classNameColor: Color = Color(0xFF6E81D9),
    val localVariableColor: Color = Color(0xFFAAAA88),
    val keywordColor: Color = Color(0xFFFF565E),
    val functionNameColor: Color = Color(0xFF2196F3),
    val literalColor: Color = Color(0xFF008080),
    val commentColor: Color = Color(0xFFA7A8A8),
    val selectedLineColor: Color = Color(0x1A000000),
    val indentGuideEnabled: Boolean = true,
    val selectedAppIcon: IconManager.AppIcon = IconManager.AppIcon.PLAY_STORE,
    val completionCaseSensitive: Boolean = true,
    val sortOrder: SortOrder = SortOrder.NAME_ASC,
    val pinnedProjects: Set<String> = emptySet(),
    /** 长按选中整行(默认开启);关闭时长按交回编辑器默认的选词行为 */
    val longPressSelectLine: Boolean = true,
    val toastPosition: ToastPosition = ToastPosition.BOTTOM,
    val toastBorderEnabled: Boolean = false,
    val editorWordWrap: Boolean = false,
    /** 三方控件支持:默认开启 */
    val thirdPartyWidgetSupport: Boolean = true,
    /** 项目间自动换行独立:默认开启(每项目独立换行状态) */
    val perProjectWordWrap: Boolean = true,
    /** 项目路径 → 该项目的自动换行状态(仅当 perProjectWordWrap 为 true 时生效) */
    val editorWordWrapByProject: Map<String, Boolean> = emptyMap(),
    val languageTag: String = "zh",
    val hexColorHighlightEnabled: Boolean = true,  // 十六进制颜色高亮开关(默认开启)
    val mcpEnabled: Boolean = false,                 // 【新增】MCP 服务开关
    val mcpPort: Int = 9123,                         // 【新增】MCP 服务端口
    val mcpRequireToken: Boolean = false,            // 【新增】MCP 是否要求令牌
    val mcpToken: String = "",                       // 【新增】MCP 访问令牌
    /** 符号自动补全:底部符号栏点击左括号或引号时自动补全配对并居中光标 */
    val symbolAutoPair: Boolean = true,
    /** 打包目标架构(默认通用版) */
    val abiTarget: AbiTarget = AbiTarget.UNIVERSAL,
    /**
     * 构建精简:只保留项目声明/引用到的类,并剔除与 core.apk 模板重复的类。
     *
     * 默认关闭 —— 关闭时构建行为与旧版逐字节一致;开启后依赖 R8 做可达性裁剪,
     * 见 [com.luaforge.studio.build.BuildSlimmer]。
     */
    val buildSlimEnabled: Boolean = false,
    /**
     * 构建方式:Lua 载荷以何种形态放进产物。
     *
     * 1.7.1 起从构建弹窗移到设置里 —— 它属于"这个项目长期怎么发"的偏好,
     * 而不是"这一次构建怎么跑"的临时选择。构建弹窗只保留构建类型(调试/发布)。
     */
    val packageMode: com.luaforge.studio.build.PackageMode =
        com.luaforge.studio.build.PackageMode.PLAIN_ENC,
    /**
     * 构建辅助:构建时自动改写版本信息。
     *
     * 开启后每次构建把版本名写成当天日期(`yyyy.MM.dd`),版本代码在原值 +1,
     * 并同步写回项目的 `settings.json`。默认关闭 —— 它会修改用户的项目文件。
     */
    val buildAutoVersion: Boolean = false,
    /** 用项目名替换字节码签名里的 "LuaForge-Studio"(见 PREFERENCES 注释)。 */
    val buildUseProjectSignature: Boolean = false,
    /**
     * 每个项目上次确认的构建类型(值为 [com.luaforge.studio.build.BuildType] 的 name)。
     *
     * 按项目记忆而不是全局记忆:同一个用户常常在不同项目里跑不同的构建类型
     * (调试某个项目时反复出 Debug 包),全局记忆会让另一个项目"莫名沿用上次的选择"。
     */
    val buildTypeByProject: Map<String, String> = emptyMap(),
    /** MCP 前台保活:启用前台服务避免退后台被系统回收 */
    val mcpForegroundKeepAlive: Boolean = false,
    /** MCP 通知栏常驻:保活时显示常驻通知,点击可复制 MCP 地址 */
    val mcpPersistentNotification: Boolean = false,
    /** 是否已申请过电池优化豁免(仅作记录,实际状态以系统为准) */
    val mcpBatteryExempt: Boolean = false,
    /** 是否启用局域网协同开发 */
    val collabEnabled: Boolean = false,
    /** 协同角色:HOST(共享端)/ CLIENT(连接端) */
    val collabRole: String = "HOST",
    /** 共享端监听端口 */
    val collabPort: Int = 9188,
    /** 协同访问令牌(可空) */
    val collabToken: String = "",
    /** 连接端:远端主机 */
    val collabRemoteHost: String = "",
    /** 连接端:远端端口 */
    val collabRemotePort: Int = 9188,
    /** 共享端:被共享的项目路径 */
    val collabSharedProject: String = "",
    /** 连接端:项目同步到本地的目录 */
    val collabLocalProject: String = "",
    /** 是否使用自定义签名文件(关闭则用内置默认签名) */
    val signCustomEnabled: Boolean = false,
    /** 自定义签名文件(.jks/.keystore)绝对路径 */
    val signStorePath: String = "",
    /** 签名文件库口令 */
    val signStorePassword: String = "",
    /** 密钥别名 */
    val signKeyAlias: String = "",
    /** 密钥口令 */
    val signKeyPassword: String = "",
)