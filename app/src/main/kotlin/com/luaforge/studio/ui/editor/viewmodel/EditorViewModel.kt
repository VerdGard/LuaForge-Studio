package com.luaforge.studio.ui.editor.viewmodel

import android.content.Context
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.ViewGroup
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.androlua.LuaFunctionRegistrar
import com.luaforge.studio.langs.lua.LuaIncrementalAnalyzeManager
import com.luaforge.studio.langs.lua.LuaLanguage
import com.luaforge.studio.langs.lua.completion.CompletionName
import com.luaforge.studio.langs.lua.completion.ProjectFunctionScanner
import com.luaforge.studio.ui.editor.EditorColorSchemeManager
import com.luaforge.studio.ui.editor.persistence.ProjectEditorStateManager
import com.luaforge.studio.ui.settings.FontManager
import com.luaforge.studio.ui.settings.SettingsData
import com.luaforge.studio.ui.settings.SettingsManager
import com.luaforge.studio.utils.JsonUtil
import com.luaforge.studio.utils.LogCatcher
import com.luaforge.studio.utils.NonBlockingToastState
import com.luaforge.studio.utils.ProjectFileIO
import com.luaforge.studio.utils.SettingsFile
import io.github.rosemoe.sora.event.SelectionChangeEvent
import io.github.rosemoe.sora.event.SubscriptionReceipt
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.EditorSearcher
import io.github.rosemoe.sora.widget.component.EditorAutoCompletion
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme
import java.io.File
import kotlinx.coroutines.Dispatchers as KotlinDispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class CodeEditorState(
    val file: File,
    val languageType: String,
) {
    var content by mutableStateOf("")
    var savedContent by mutableStateOf("")
    val isModified: Boolean get() = content != savedContent
    var contentHash by mutableStateOf("")
        private set

    /**
     * 非空表示该缓冲区是**只读占位**(如文件超过 1MB),内容不是真实文件内容。
     * 值为原因描述,供 UI 提示。只读缓冲区必须禁止写回磁盘,
     * 否则会把占位文本当成用户代码覆盖掉原文件。
     */
    var readOnlyReason by mutableStateOf<String?>(null)
        private set

    /** 是否可以安全地把 [content] 写回磁盘。 */
    val isWritable: Boolean get() = readOnlyReason == null

    fun onContentLoaded(loadedContent: String) {
        content = loadedContent
        savedContent = loadedContent
        readOnlyReason = null
        updateContentHash()
    }

    /**
     * 载入"只读占位":内容仅用于展示,禁止保存。
     *
     * 用于文件过大/无法解码等只想让用户看一眼、不能回写的场景。
     */
    fun onPlaceholderLoaded(placeholder: String, reason: String) {
        content = placeholder
        savedContent = placeholder
        readOnlyReason = reason
        updateContentHash()
    }

    fun onContentSaved() {
        savedContent = content
        updateContentHash()
    }

    fun updateContentHash() {
        contentHash = calculateContentHash(content)
    }

    private fun calculateContentHash(text: String): String = try {
        val bytes = text.toByteArray(Charsets.UTF_8)
        java.security.MessageDigest.getInstance("MD5")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }
    } catch (_: Exception) {
        ""
    }
}

class EditorViewModel : ViewModel(), CompletionDataManager.OnCompletionDataListener {
    var hasShownInitialLoader by mutableStateOf(false); private set
    var openFiles by mutableStateOf<List<CodeEditorState>>(emptyList()); private set
    var activeFileIndex by mutableIntStateOf(-1); private set
    var isCompletionDataLoading by mutableStateOf(false); private set
    var completionDataProgress by mutableStateOf(0f)    // 新增进度状态
    private var _isInitialized by mutableStateOf(false)
    val isInitialized: Boolean get() = _isInitialized
    val activeFileState: CodeEditorState?
        get() = if (activeFileIndex in openFiles.indices) openFiles[activeFileIndex] else null

    private val editorInstances = mutableMapOf<String, CodeEditor>()
    private val cursorListeners = mutableMapOf<String, SubscriptionReceipt<SelectionChangeEvent>>()
    private lateinit var appContext: Context
    private lateinit var stateManager: ProjectEditorStateManager

    private var currentEditorFontType = SettingsManager.currentSettings.editorFontType
    private var currentCustomFontPath = SettingsManager.currentSettings.customFontPath
    private var currentIndentGuideEnabled by mutableStateOf(SettingsManager.currentSettings.indentGuideEnabled)
    private var currentSyntaxColors by mutableStateOf(
        mapOf(
            "className" to SettingsManager.currentSettings.classNameColor,
            "localVariable" to SettingsManager.currentSettings.localVariableColor,
            "keyword" to SettingsManager.currentSettings.keywordColor,
            "functionName" to SettingsManager.currentSettings.functionNameColor,
            "literal" to SettingsManager.currentSettings.literalColor,
            "comment" to SettingsManager.currentSettings.commentColor,
            "selectedLine" to SettingsManager.currentSettings.selectedLineColor
        )
    )
    /**
     * 设置变化监听器引用。
     *
     * 之前 onCleared 里用 `removeListener { }` 移除 —— 传入的是新 lambda,equals 不成立,
     * 原监听器始终留在 SettingsManager(单例)里,持续持有已销毁的 EditorViewModel,
     * 造成每次进/出编辑器就泄漏一个 ViewModel。改为保存同一引用后按引用移除。
     */
    private var settingsListener: ((SettingsData) -> Unit)? = null

    private var currentProjectPath: String? = null
    /** 跨文件 `function` 定义 + global_utils 注册的全局函数,注入补全。 */
    private var extraCompletionFunctions: Map<String, String> = emptyMap()
    var completionDataLoaded by mutableStateOf(false); private set

    // ---------- 选中的短类名 ----------
    var selectedClassName by mutableStateOf<String?>(null)
        private set
    var selectedClassCandidates by mutableStateOf<List<String>?>(null)
        private set

    // ---------- 导航到 API 阅览器的类名 ----------
    private var _navigateToApiClass by mutableStateOf<String?>(null)
    val navigateToApiClass: String? get() = _navigateToApiClass

    fun consumeNavigateToApiClass(): String? {
        val result = _navigateToApiClass
        _navigateToApiClass = null
        return result
    }

    fun requestNavigateToApiClass(className: String) {
        _navigateToApiClass = className
    }

    // 根据选中的短类名检查是否存在
    fun checkAndSetSelectedClass(selectedText: String) {
        val (classMap, _, _) = CompletionDataManager.getCompletionData()
        if (classMap == null) {
            clearSelectedClass()
            return
        }
        val candidates = classMap[selectedText]
        if (candidates != null && candidates.isNotEmpty()) {
            selectedClassName = selectedText
            selectedClassCandidates = candidates
        } else {
            clearSelectedClass()
        }
    }

    fun clearSelectedClass() {
        selectedClassName = null
        selectedClassCandidates = null
    }
    // ----------------------------------------

    // 布局助手返回
    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    /**
     * 布局助手返回后,把编辑结果写回磁盘并**原地**刷新编辑器。
     *
     * ## 为什么不再"关掉再重开"
     *
     * 原实现是 `closeFile(index)` + `openFile(file)` 走一遍完整的打开流程。
     * 那条路径会做这些事,而且都在主线程上串起来:
     *
     *   1. `closeFile` 里 `editorInstances.remove(it)?.release()` ——
     *      **销毁整个 sora 编辑器实例**,释放文本缓冲与增量分析器;
     *   2. `openFileInternal` 重新 `readText` 整个文件(磁盘 I/O);
     *   3. 新建 `CodeEditorState`,重新触发 Lua 增量语法分析;
     *   4. `editorInstances` 为空 → Compose 侧重建编辑器 View,
     *      字体度量、行布局、滚动位置全部重算;
     *   5. `stateManager.addOrUpdateFileToCurrentProject` 再写一次项目状态。
     *
     * 表现就是"从布局助手返回后卡一下,tab 标签也闪一下"。
     * 而实际需要同步的只有一件事:**这段文本变了**。
     *
     * ## 现在的做法
     *
     * 磁盘照样原子写(与 MCP 写入、外部写入互斥),然后直接在已有的
     * `CodeEditorState` 上 `onContentLoaded`,再把新文本推给活着的编辑器实例。
     * 编辑器实例、增量分析缓存、滚动位置、tab 顺序全部保留。
     *
     * 写盘仍在 IO 线程、UI 变更回主线程 —— 大文件写盘不会卡帧。
     */
    fun replaceCurrentFileContent(newContent: String) {
        val state = activeFileState ?: return
        val file = state.file
        val filePath = file.absolutePath
        val index = activeFileIndex

        // 内容与当前缓冲区完全一致时直接返回:布局助手"打开又原样取消"
        // 也会走到这里,没必要写盘、也没必要触碰编辑器状态。
        if (state.content == newContent && !state.isModified) {
            LogCatcher.i("EditorViewModel", "布局助手返回,内容无变化: $filePath")
            return
        }

        viewModelScope.launch(KotlinDispatchers.IO) {
            var saved = false
            try {
                if (file.exists() && file.canWrite()) {
                    // 原子写 + 项目级锁:与 MCP 写入/外部写入互斥,避免半截文件
                    ProjectFileIO.writeTextAtomic(file, newContent, projectLockFor(file))
                    saved = true
                    LogCatcher.i("EditorViewModel", "布局助手返回,已保存文件: $filePath")
                } else {
                    LogCatcher.w("EditorViewModel", "文件不可写,无法保存: $filePath")
                }
            } catch (e: Exception) {
                LogCatcher.e("EditorViewModel", "布局助手返回保存文件失败: ${file.name}", e)
            }

            withContext(KotlinDispatchers.Main) {
                // 索引可能已变(用户在等待期间切了 tab),按路径重新定位
                val currentIndex = openFiles.indexOfFirst { it.file.absolutePath == filePath }
                val target = if (currentIndex >= 0) openFiles[currentIndex] else state

                // 盘中写成功才同步缓冲区;写失败时保留用户原本看到的内容,
                // 否则会出现"界面显示 A、磁盘是 B"的静默不一致。
                //
                // `onContentLoaded` 会同时设置 content 与 savedContent,
                // 因此 isModified 自动变回 false —— 不需要(也不能)单独赋值。
                if (saved) {
                    target.onContentLoaded(newContent)
                }

                // 只推送文本,不重建编辑器:
                // editorInstances 里若没有实例,说明该 tab 没被展示过,
                // 下次渲染时会从 state.content 初始化,不需要额外处理。
                editorInstances[filePath]?.let { editor ->
                    if (editor.text.toString() != target.content) {
                        editor.setText(target.content)
                    }
                    editor.postInvalidate()
                }

                // 保持当前 tab 不变;若用户在等待期间切走了,不强行抢回来
                if (index >= 0 && currentIndex < 0) {
                    // 文件被关掉了:按原语义重新打开一次(这是用户主动关闭的结果)
                    openFile(file)
                }

                LogCatcher.i("EditorViewModel", "布局助手返回:编辑器已原地刷新,未重建")
            }
        }
    }

    // 补全数据监听
    override fun onProgress(progress: Float) {
    LogCatcher.d("EditorViewModel", "onProgress: $progress")
    viewModelScope.launch(KotlinDispatchers.Main.immediate) {
        completionDataProgress = progress
    }
}

    override fun onCompletionDataLoaded(
        classMap: HashMap<String, List<String>>?,
        baseMap: HashMap<String, HashMap<String, CompletionName>>?,
        androidClasses: MutableSet<String>?
    ) {
        LogCatcher.i(
            "EditorViewModel",
            "onCompletionDataLoaded 被调用，classMap=${classMap?.size}, baseMap=${baseMap?.size}, androidClasses=${androidClasses?.size}"
        )
        // 先把界面状态收尾再做重活:updateAllEditorsCompletionData 会遍历所有
        // 编辑器实例,一旦某个实例抛异常,后面的状态复位就被跳过,
        // 进度条会一直转下去。这里用 try/finally 保证"无论如何都复位"。
        viewModelScope.launch(KotlinDispatchers.Main) {
            completionDataLoaded = true
            isCompletionDataLoading = false
            completionDataProgress = 1f   // 确保进度到头
            LogCatcher.i(
                "EditorViewModel",
                "设置 completionDataLoaded=true, isCompletionDataLoading=false"
            )
        }
        try {
            updateAllEditorsCompletionData(classMap, baseMap, androidClasses)
        } catch (e: Exception) {
            LogCatcher.e("EditorViewModel", "应用补全数据失败(状态已复位,不影响编辑)", e)
        }
    }

    override fun onCompletionDataLoadFailed(error: String?) {
        LogCatcher.e("EditorViewModel", "onCompletionDataLoadFailed: $error")
        editorInstances.values.forEach { editor ->
            try {
                val language = LuaLanguage()
                language.setCompletionCaseSensitive(SettingsManager.currentSettings.completionCaseSensitive)
                .setHighlightHexColorsEnabled(SettingsManager.currentSettings.hexColorHighlightEnabled)
                editor.setEditorLanguage(language)
            } catch (e: Exception) {
                LogCatcher.e("EditorViewModel", "创建基础LuaLanguage失败", e)
            }
        }
        viewModelScope.launch(KotlinDispatchers.Main) {
            completionDataLoaded = false
            isCompletionDataLoading = false
            completionDataProgress = 0f   // 重置进度
            LogCatcher.i(
                "EditorViewModel",
                "设置 completionDataLoaded=false, isCompletionDataLoading=false"
            )
        }
    }

    // 初始化
    fun initialize(context: Context) {
        if (_isInitialized) {
            LogCatcher.i("EditorViewModel", "initialize 已初始化，跳过")
            return
        }
        LogCatcher.i("EditorViewModel", "initialize 开始")
        appContext = context.applicationContext
        stateManager = ProjectEditorStateManager.getInstance(context)
        CompletionDataManager.addListener(this)
        if (CompletionDataManager.isInitialized()) {
            LogCatcher.i("EditorViewModel", "CompletionDataManager 已初始化，立即获取数据")
            val (classMap, baseMap, androidClasses) = CompletionDataManager.getCompletionData()
            updateAllEditorsCompletionData(classMap, baseMap, androidClasses)
            completionDataLoaded = true
            isCompletionDataLoading = false
            completionDataProgress = 1f
            LogCatcher.i(
                "EditorViewModel",
                "已从 CompletionDataManager 获取数据，设置 completionDataLoaded=true, isCompletionDataLoading=false"
            )
        } else {
            LogCatcher.i(
                "EditorViewModel",
                "CompletionDataManager 未初始化，设置 isCompletionDataLoading=true"
            )
            isCompletionDataLoading = true
            completionDataProgress = 0f
            CompletionDataManager.initialize(context)
        }

        val listener: (SettingsData) -> Unit = { newSettings ->
            val fontChanged = newSettings.editorFontType != currentEditorFontType ||
                    newSettings.customFontPath != currentCustomFontPath
            if (fontChanged) {
                updateEditorFonts()
                currentEditorFontType = newSettings.editorFontType
                currentCustomFontPath = newSettings.customFontPath
            }
            val indentGuideChanged = newSettings.indentGuideEnabled != currentIndentGuideEnabled
            if (indentGuideChanged) {
                updateEditorIndentGuides()
                currentIndentGuideEnabled = newSettings.indentGuideEnabled
            }
            val newSyntaxColors = mapOf(
                "className" to newSettings.classNameColor,
                "localVariable" to newSettings.localVariableColor,
                "keyword" to newSettings.keywordColor,
                "functionName" to newSettings.functionNameColor,
                "literal" to newSettings.literalColor,
                "comment" to newSettings.commentColor,
                "selectedLine" to newSettings.selectedLineColor
            )
            if (newSyntaxColors != currentSyntaxColors) {
                currentSyntaxColors = newSyntaxColors
                updateEditorSyntaxColors(newSettings)
            }
            editorInstances.values.forEach { editor ->
                (editor.editorLanguage as? LuaLanguage)?.setCompletionCaseSensitive(newSettings.completionCaseSensitive)
                ?.setHighlightHexColorsEnabled(SettingsManager.currentSettings.hexColorHighlightEnabled)
            }
        }
        settingsListener = listener
        SettingsManager.addListener(listener)

        _isInitialized = true
        LogCatcher.i("EditorViewModel", "initialize 完成")
    }

    private fun updateAllEditorsCompletionData(
        classMap: HashMap<String, List<String>>?,
        baseMap: HashMap<String, HashMap<String, CompletionName>>?,
        androidClasses: MutableSet<String>?
    ) {
        LogCatcher.i(
            "EditorViewModel",
            "updateAllEditorsCompletionData 开始，编辑器数量: ${editorInstances.size}"
        )
        editorInstances.values.forEach { editor ->
            try {
                val language = editor.editorLanguage
                if (language is LuaLanguage) {
                    androidClasses?.let { classes ->
                        val analyzer = language.analyzeManager
                        if (analyzer is LuaIncrementalAnalyzeManager) {
                            analyzer.setClassMap(classes)
                            baseMap?.let { bMap ->
                                classMap?.let { cMap ->
                                    val newLanguage = LuaLanguage(bMap, cMap, classes.toTypedArray()).apply {
                                        setCompletionCaseSensitive(SettingsManager.currentSettings.completionCaseSensitive)
                                        setHighlightHexColorsEnabled(SettingsManager.currentSettings.hexColorHighlightEnabled)
                                    }
                                    editor.setEditorLanguage(newLanguage)
                                    LogCatcher.i("EditorViewModel", "已更新编辑器语言")
                                }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                LogCatcher.e("EditorViewModel", "更新编辑器补全数据失败", e)
            }
        }
    }

    // 编辑器外观更新
    fun updateEditorIndentGuides() {
        val settings = SettingsManager.currentSettings
        val baseFlags = 0
        editorInstances.values.forEach { editor ->
            editor.nonPrintablePaintingFlags = if (settings.indentGuideEnabled) 81 else baseFlags
            editor.postInvalidate()
        }
    }

    fun changeActiveFileIndex(index: Int) {
        if (index in openFiles.indices) activeFileIndex = index
    }

    fun getActiveEditor(): CodeEditor? = if (activeFileIndex in openFiles.indices) {
        editorInstances[openFiles[activeFileIndex].file.absolutePath]
    } else null

    /**
     * 符号栏点击入口:根据「符号自动补全」设置决定是否补全配对。
     * 例如点击 `(` 时插入 `()` 并把光标移到括号中间;关闭时退化为直接插入。
     */
    fun insertSymbolFromBar(symbol: String) {
        val pair = if (SettingsManager.currentSettings.symbolAutoPair) autoPairFor(symbol) else null
        if (pair != null) {
            insertSymbolToCorrectEditor(pair.first, pair.second)
        } else {
            insertSymbolToCorrectEditor(symbol)
        }
    }

    /** 左半符号 → (待插入文本, 光标落在文本内的偏移)。非成对符号返回 null。 */
    private fun autoPairFor(symbol: String): Pair<String, Int>? = when (symbol) {
        "(" -> "()" to 1
        "[" -> "[]" to 1
        "{" -> "{}" to 1
        "\"" -> "\"\"" to 1
        "'" -> "''" to 1
        else -> null
    }

    fun insertSymbolToCorrectEditor(symbol: String, selectionOffset: Int = symbol.length) {
        val validIndex = activeFileIndex.coerceIn(0, maxOf(0, openFiles.size - 1))
        if (activeFileIndex != validIndex) activeFileIndex = validIndex
        if (activeFileIndex in openFiles.indices) {
            val state = openFiles[activeFileIndex]
            val filePath = state.file.absolutePath
            val editor = editorInstances[filePath]
            if (editor != null) {
                editor.requestFocus()
                val validOffset = selectionOffset.coerceIn(0, symbol.length)
                editor.insertText(symbol, validOffset)
                val newText = editor.text.toString()
                if (state.content != newText) state.content = newText
            } else {
                val newEditor = getOrCreateEditor(appContext, state)
                newEditor.requestFocus()
                newEditor.insertText(symbol, selectionOffset.coerceIn(0, symbol.length))
                val newText = newEditor.text.toString()
                if (state.content != newText) state.content = newText
            }
        }
    }

    // 项目状态管理
    suspend fun setCurrentProject(projectPath: String, projectName: String) {
        if (!_isInitialized) throw IllegalStateException("EditorViewModel must be initialized before calling setCurrentProject")
        currentProjectPath = projectPath
        stateManager.setCurrentProject(projectPath, projectName)
        refreshExtraFunctions()
    }

    suspend fun removeFileFromHistory(filePath: String) = withContext(KotlinDispatchers.IO) {
        stateManager.removeFileFromCurrentProject(filePath)
    }

    suspend fun getLastOpenedFile(): File? = withContext(KotlinDispatchers.IO) {
        val filePath = stateManager.getLastOpenedFile()
        filePath?.let { path ->
            val file = File(path)
            if (file.exists() && file.isFile && file.canRead()) file
            else {
                stateManager.removeFileFromCurrentProject(path)
                null
            }
        }
    }

    suspend fun getAllHistoryFiles(): List<File> = withContext(KotlinDispatchers.IO) {
        stateManager.currentProjectState.value?.openFiles?.let { fileStates ->
            fileStates.sortedByDescending { it.lastAccessed }
                .mapNotNull { fileState ->
                    val file = File(fileState.filePath)
                    if (file.exists() && file.isFile && file.canRead()) file
                    else {
                        stateManager.removeFileFromCurrentProject(fileState.filePath)
                        null
                    }
                }
        } ?: emptyList()
    }

    // 光标/滚动
    fun getFileCursorPosition(filePath: String): Pair<Int, Int> {
        if (!_isInitialized) {
            LogCatcher.w("EditorViewModel", "getFileCursorPosition called before initialization")
            return Pair(0, 0)
        }
        return stateManager.getFileCursorPosition(filePath)
    }

    fun updateCursorPosition(filePath: String, line: Int, column: Int) {
        viewModelScope.launch(KotlinDispatchers.IO) {
            stateManager.updateFileCursorPosition(filePath, line, column)
        }
    }

    fun updateFileSavedState(filePath: String, isSaved: Boolean) {
        viewModelScope.launch(KotlinDispatchers.IO) {
            stateManager.updateFileSavedState(filePath, isSaved)
        }
    }

    private fun restoreCursorPosition(filePath: String, line: Int, column: Int) {
        editorInstances[filePath]?.let { editor ->
            editor.post {
                try {
                    val lineCount = editor.text.lineCount
                    val targetLine = line.coerceIn(0, maxOf(0, lineCount - 1))
                    val lineLength = editor.text.getColumnCount(targetLine)
                    val targetColumn = column.coerceIn(0, lineLength)
                    editor.setSelection(targetLine, targetColumn)
                } catch (e: Exception) {
                    LogCatcher.e("EditorViewModel", "恢复光标位置失败", e)
                }
            }
        }
    }

    fun resetForNewProject(projectPath: String) {
        cleanupEditors()
        openFiles = emptyList()
        activeFileIndex = -1
        hasShownInitialLoader = false
        currentProjectPath = projectPath
        extraCompletionFunctions = emptyMap()
    }

    fun onInitialLoaderShown() {
        hasShownInitialLoader = true
    }

    fun updateEditorTheme(
        seedColor: Color, isDark: Boolean,
        primaryColor: Int, backgroundColor: Int, onBackgroundColor: Int,
        outlineColor: Int, surfaceColor: Int, onSurfaceColor: Int
    ) {
        val settings = SettingsManager.currentSettings
        editorInstances.values.forEach { editor ->
            EditorColorSchemeManager.applyNonComposableThemeColors(
                scheme = editor.colorScheme,
                seedColor = seedColor,
                isDark = isDark,
                primaryColor = primaryColor,
                backgroundColor = backgroundColor,
                onBackgroundColor = onBackgroundColor,
                outlineColor = outlineColor,
                surfaceColor = surfaceColor,
                onSurfaceColor = onSurfaceColor,
                classNameColor = settings.classNameColor.toArgb(),
                localVariableColor = settings.localVariableColor.toArgb(),
                keywordColor = settings.keywordColor.toArgb(),
                functionNameColor = settings.functionNameColor.toArgb(),
                literalColor = settings.literalColor.toArgb(),
                commentColor = settings.commentColor.toArgb(),
                selectedLineColor = settings.selectedLineColor.toArgb()
            )
            editor.postInvalidate()
        }
    }

    fun updateEditorSyntaxColors(settings: com.luaforge.studio.ui.settings.SettingsData) {
        editorInstances.values.forEach { editor ->
            val scheme = editor.colorScheme
            scheme.setColor(EditorColorScheme.CLASS_NAME, settings.classNameColor.toArgb())
            scheme.setColor(EditorColorScheme.LOCAL_VARIABLE, settings.localVariableColor.toArgb())
            scheme.setColor(EditorColorScheme.KEYWORD, settings.keywordColor.toArgb())
            scheme.setColor(EditorColorScheme.FUNCTION_NAME, settings.functionNameColor.toArgb())
            scheme.setColor(EditorColorScheme.LITERAL, settings.literalColor.toArgb())
            scheme.setColor(EditorColorScheme.COMMENT, settings.commentColor.toArgb())
            scheme.setColor(
                EditorColorScheme.SELECTED_TEXT_BACKGROUND,
                settings.selectedLineColor.toArgb()
            )
            editor.postInvalidate()
        }
    }

    fun updateEditorFonts() {
        editorInstances.values.forEach { editor ->
            FontManager.getEditorTypeface(appContext, SettingsManager.currentSettings)
                ?.let { typeface ->
                    editor.setTypefaceText(typeface)
                    editor.setTypefaceLineNumber(typeface)
                    editor.getComponent(EditorAutoCompletion::class.java).setEnabledAnimation(true)
                }
        }
    }

    fun formatCode() {
        openFiles.getOrNull(activeFileIndex)?.let { state ->
            editorInstances[state.file.absolutePath]?.formatCodeAsync()
        }
    }

    fun cleanupEditors() {
        cursorListeners.values.forEach { receipt ->
            try {
                receipt.unsubscribe()
            } catch (e: Exception) {
                LogCatcher.e("EditorViewModel", "取消订阅光标监听器失败", e)
            }
        }
        cursorListeners.clear()
        editorInstances.values.forEach { editor ->
            try {
                (editor.parent as? ViewGroup)?.removeView(editor)
                editor.release()
            } catch (e: Exception) {
                LogCatcher.e("EditorViewModel", "清理编辑器失败", e)
            }
        }
        editorInstances.clear()
    }

    @Synchronized
    fun getOrCreateEditor(context: Context, state: CodeEditorState): CodeEditor {
        val filePath = state.file.absolutePath
        val isActiveEditor = activeFileIndex in openFiles.indices &&
                openFiles[activeFileIndex].file.absolutePath == filePath

        editorInstances[filePath]?.let { existingEditor ->
            existingEditor.post {
                val currentText = existingEditor.text.toString()
                if (currentText != state.content) {
                    existingEditor.setText(state.content)
                    LogCatcher.d("EditorViewModel", "缓存编辑器内容不同步，已修正: $filePath")
                }
                if (isActiveEditor) existingEditor.requestFocus() else existingEditor.clearFocus()
            }
            (existingEditor.parent as? ViewGroup)?.removeView(existingEditor)
            return existingEditor
        }

        val (cursorLine, cursorColumn) = getFileCursorPosition(filePath)
        val settings = SettingsManager.currentSettings
        val luaLanguage = createLuaLanguageWithCompletion()

        val editor = CodeEditor(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setText(state.content)
            setTextSizePx(45f)
            
            setLineNumberAlign(Paint.Align.CENTER)
            lineNumberMarginLeft = 0f
            isDisplayLnPanel = false
            setHardwareAcceleratedDrawAllowed(true)
            isCursorAnimationEnabled = false
            isStickyTextSelection = true
            isVerticalScrollBarEnabled = true
            val density = context.resources.displayMetrics.density
            verticalScrollbarThumbDrawable = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 8f * density
                setColor(Color.Transparent.copy(alpha = 0.2f).toArgb())
            }
            
            isHorizontalScrollBarEnabled = false
            tabWidth = 4
            isWordwrap = false
            nonPrintablePaintingFlags = if (settings.indentGuideEnabled) 81 else 0
            setEditorLanguage(luaLanguage)
            colorScheme = EditorColorScheme()
            EditorColorSchemeManager.applyNonComposableThemeColors(
                scheme = colorScheme,
                seedColor = when (settings.themeType) {
                    com.luaforge.studio.ui.theme.ThemeType.GREEN -> Color(0xFF2E6A44)
                    com.luaforge.studio.ui.theme.ThemeType.BLUE -> Color(0xFF36618E)
                    com.luaforge.studio.ui.theme.ThemeType.PINK -> Color(0xFF8D4A5A)
                },
                isDark = when (settings.darkMode) {
                    com.luaforge.studio.ui.settings.DarkMode.FOLLOW_SYSTEM ->
                        android.content.res.Configuration.UI_MODE_NIGHT_YES ==
                                context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK

                    com.luaforge.studio.ui.settings.DarkMode.DARK -> true
                    com.luaforge.studio.ui.settings.DarkMode.LIGHT -> false
                },
                primaryColor = Color.Transparent.toArgb(),
                backgroundColor = Color.Transparent.toArgb(),
                onBackgroundColor = Color.Transparent.toArgb(),
                outlineColor = Color.Transparent.toArgb(),
                surfaceColor = Color.Transparent.toArgb(),
                onSurfaceColor = Color.Transparent.toArgb(),
                classNameColor = settings.classNameColor.toArgb(),
                localVariableColor = settings.localVariableColor.toArgb(),
                keywordColor = settings.keywordColor.toArgb(),
                functionNameColor = settings.functionNameColor.toArgb(),
                literalColor = settings.literalColor.toArgb(),
                commentColor = settings.commentColor.toArgb(),
                selectedLineColor = settings.selectedLineColor.toArgb()
            )
            FontManager.getEditorTypeface(context, SettingsManager.currentSettings)
                ?.let { typeface ->
                    setTypefaceText(typeface)
                    setTypefaceLineNumber(typeface)
                    getComponent(EditorAutoCompletion::class.java).setEnabledAnimation(true)
                }
            post {
                try {
                    val lineCount = text.lineCount
                    val targetLine = cursorLine.coerceIn(0, maxOf(0, lineCount - 1))
                    val lineLength = text.getColumnCount(targetLine)
                    val targetColumn = cursorColumn.coerceIn(0, lineLength)
                    setSelection(targetLine, targetColumn)
                } catch (e: Exception) {
                    LogCatcher.e("EditorViewModel", "设置光标位置失败", e)
                }
            }
            isFocusable = true
            isFocusableInTouchMode = true
            if (isActiveEditor) {
                post {
                    try {
                        requestFocus()
                    } catch (e: Exception) {
                        LogCatcher.e("EditorViewModel", "请求焦点失败", e)
                    }
                }
            }
            text.addContentListener(object : io.github.rosemoe.sora.text.ContentListener {
                override fun beforeReplace(content: io.github.rosemoe.sora.text.Content) {}
                override fun afterInsert(
                    content: io.github.rosemoe.sora.text.Content,
                    startLine: Int,
                    startColumn: Int,
                    endLine: Int,
                    endColumn: Int,
                    inserted: CharSequence
                ) {
                    val newText = content.toString()
                    if (state.content != newText) state.content = newText
                }

                override fun afterDelete(
                    content: io.github.rosemoe.sora.text.Content,
                    startLine: Int,
                    startColumn: Int,
                    endLine: Int,
                    endColumn: Int,
                    deleted: CharSequence
                ) {
                    val newText = content.toString()
                    if (state.content != newText) state.content = newText
                }
            })
        }

        val receipt = editor.subscribeEvent(SelectionChangeEvent::class.java) { _, _ ->
            updateCursorPosition(filePath, editor.cursor.leftLine, editor.cursor.leftColumn)
        }
        cursorListeners[filePath] = receipt
        editorInstances[filePath] = editor
        return editor
    }

    private fun createLuaLanguageWithCompletion(): LuaLanguage {
        val (classMap, baseMap, androidClasses) = CompletionDataManager.getCompletionData()
        val language = if (classMap != null && baseMap != null && androidClasses != null) {
            LuaLanguage(baseMap, classMap, androidClasses.toTypedArray()).apply {
                setCompletionCaseSensitive(SettingsManager.currentSettings.completionCaseSensitive)
                setHighlightHexColorsEnabled(SettingsManager.currentSettings.hexColorHighlightEnabled)
            }
        } else {
            LuaLanguage().apply {
                setCompletionCaseSensitive(SettingsManager.currentSettings.completionCaseSensitive)
                setHighlightHexColorsEnabled(SettingsManager.currentSettings.hexColorHighlightEnabled)
            }
        }
        // 项目函数 / 全局函数补全
        language.addExtraFunctions(extraCompletionFunctions)
        return language
    }

    /**
     * 重新扫描当前项目,汇总「跨文件 `function` 定义 + global_utils 注册的全局函数」,
     * 并注入所有已打开编辑器。扫描在 IO 线程执行,失败时保留上一次的结果。
     */
    private suspend fun refreshExtraFunctions() = withContext(KotlinDispatchers.IO) {
        val root = currentProjectPath?.let { File(it) } ?: return@withContext

        val projectFunctions = runCatching {
            ProjectFunctionScanner.scan(root).functions
        }.getOrElse {
            // getOrElse 的 it 是 Throwable,而 LogCatcher.e 只接受 Exception?
            LogCatcher.e("EditorViewModel", "扫描项目函数失败", it as? Exception)
            emptyMap()
        }

        val globalFunctions = runCatching {
            val settingsFile = File(root, "settings.json")
            if (!settingsFile.exists()) {
                emptyMap()
            } else {
                val map = JsonUtil.parseObject(SettingsFile.readText(settingsFile))
                val selected = (map["global_utils"] as? List<*>)
                    ?.mapNotNull { it?.toString()?.trim() }
                    ?.filter { it.isNotEmpty() }
                    ?: emptyList()
                LuaFunctionRegistrar.describeFunctions(selected)
                    .associate { it.name to ("全局函数(" + it.source + ")") }
            }
        }.getOrElse {
            LogCatcher.e("EditorViewModel", "读取 global_utils 失败", it as? Exception)
            emptyMap()
        }

        val merged = LinkedHashMap<String, String>()
        merged.putAll(projectFunctions)
        merged.putAll(globalFunctions) // 全局函数优先
        extraCompletionFunctions = merged
        LogCatcher.i(
            "EditorViewModel",
            "补全数据刷新:项目函数 ${projectFunctions.size} 个,全局函数 ${globalFunctions.size} 个"
        )

        withContext(KotlinDispatchers.Main) {
            editorInstances.values.forEach { editor ->
                (editor.editorLanguage as? LuaLanguage)?.addExtraFunctions(merged)
            }
        }
    }

    /**
     * 取该文件所属项目的写锁。
     *
     * 锁粒度按**项目根**而不是全局:不同项目可以并行保存,同一项目内串行。
     * 项目根探测统一交给 [ProjectFileIO.lockForProjectFile](按 settings.json /
     * .luaforge / .git 标记向上找),因此编辑器保存、MCP 写入、协同落盘
     * 必然落在同一把锁上 —— 这是"协同同步把文件写坏"的根因修复点。
     */
    private fun projectLockFor(file: File): Any = ProjectFileIO.lockForProjectFile(file)

    override fun onCleared() {
        super.onCleared()
        LogCatcher.i("EditorViewModel", "onCleared")
        cleanupEditors()
        settingsListener?.let { SettingsManager.removeListener(it) }
        settingsListener = null
        CompletionDataManager.removeListener(this)
        editorInstances.values.forEach { (it.editorLanguage as? LuaLanguage)?.releaseMemory() }
        isCompletionDataLoading = false
        completionDataLoaded = false
        _isInitialized = false
    }

    // 保存文件
    suspend fun saveAllModifiedFiles(toast: NonBlockingToastState) {
        withContext(KotlinDispatchers.IO) {
            val modifiedFiles = openFiles.filter { it.isModified }
            if (modifiedFiles.isEmpty()) {
                withContext(KotlinDispatchers.Main) { toast.showToast("没有需要保存的文件") }
                return@withContext
            }
            var successCount = 0
            val errorMessages = mutableListOf<String>()
            modifiedFiles.forEach { state ->
                try {
                    // 只读占位(超大/读失败)的内容不是真实文件内容,绝不能写回
                    if (!state.isWritable) {
                        errorMessages.add("${state.file.name} 为只读预览,已跳过保存")
                        return@forEach
                    }
                    if (!state.file.canWrite()) {
                        errorMessages.add("文件 ${state.file.name} 不可写")
                        return@forEach
                    }
                    // 原子写:先写临时文件再 rename,读者永远看不到半截内容
                    ProjectFileIO.writeTextAtomic(state.file, state.content, projectLockFor(state.file))
                    state.onContentSaved()
                    updateFileSavedState(state.file.absolutePath, true)
                    successCount++
                } catch (e: Exception) {
                    LogCatcher.e("EditorViewModel", "保存文件失败: ${state.file.name}", e)
                    errorMessages.add("保存 ${state.file.name} 失败: ${e.message}")
                }
            }
            val finalMessage = buildString {
                if (successCount > 0) append("已保存 $successCount 个文件")
                if (errorMessages.isNotEmpty()) {
                    if (successCount > 0) append("，但有错误")
                    else append("保存失败:")
                    errorMessages.forEach { append("\n$it") }
                }
            }
            withContext(KotlinDispatchers.Main) {
                toast.showToast(finalMessage)
            }
        }
    }

    suspend fun saveAllFilesSilently(): Boolean =
        withContext(KotlinDispatchers.IO) {
            val modifiedFiles = openFiles.filter { it.isModified }
            if (modifiedFiles.isEmpty()) return@withContext true
            var successCount = 0
            modifiedFiles.forEach { state ->
                try {
                    if (!state.isWritable) return@forEach
                    if (!state.file.canWrite()) return@forEach
                    // 原子写:先写临时文件再 rename,读者永远看不到半截内容
                    ProjectFileIO.writeTextAtomic(state.file, state.content, projectLockFor(state.file))
                    state.onContentSaved()
                    updateFileSavedState(state.file.absolutePath, true)
                    successCount++
                } catch (e: Exception) {
                    LogCatcher.e("EditorViewModel", "静默保存文件失败: ${state.file.name}", e)
                }
            }
            return@withContext successCount == modifiedFiles.size
        }

    suspend fun saveCurrentFileSilently(): Boolean =
        withContext(KotlinDispatchers.IO) {
            val state = activeFileState ?: return@withContext false
            try {
                if (!state.isWritable) return@withContext false
                if (!state.file.canWrite()) return@withContext false
                ProjectFileIO.writeTextAtomic(state.file, state.content, projectLockFor(state.file))
                state.onContentSaved()
                updateFileSavedState(state.file.absolutePath, true)
                true
            } catch (e: Exception) {
                LogCatcher.e("EditorViewModel", "保存当前文件失败: ${state.file.name}", e)
                false
            }
        }

    suspend fun reloadCurrentFile(): Boolean = withContext(KotlinDispatchers.IO) {
        val state = activeFileState ?: return@withContext false
        try {
            if (!state.file.exists() || !state.file.canRead()) return@withContext false
            val tooLarge = state.file.length() > MAX_EDITABLE_BYTES
            val content = if (tooLarge) TOO_LARGE_PLACEHOLDER else state.file.readText(Charsets.UTF_8)
            // 超大文件走只读占位:内容不是真实文件内容,禁止保存回磁盘
            if (tooLarge) {
                state.onPlaceholderLoaded(content, "文件超过 1MB,仅只读预览")
            } else {
                state.onContentLoaded(content)
            }
            editorInstances[state.file.absolutePath]?.let { editor ->
                editor.post {
                    editor.setText(content)
                    val (cursorLine, cursorColumn) = getFileCursorPosition(state.file.absolutePath)
                    try {
                        val lineCount = editor.text.lineCount
                        val targetLine = cursorLine.coerceIn(0, maxOf(0, lineCount - 1))
                        val lineLength = editor.text.getColumnCount(targetLine)
                        val targetColumn = cursorColumn.coerceIn(0, lineLength)
                        editor.setSelection(targetLine, targetColumn)
                    } catch (e: Exception) {
                        LogCatcher.e("EditorViewModel", "恢复光标位置失败: ${state.file.name}", e)
                    }
                }
            }
            true
        } catch (e: Exception) {
            LogCatcher.e("EditorViewModel", "重新加载文件失败: ${state.file.name}", e)
            false
        }
    }

    /**
     * 把磁盘上的最新内容同步到编辑器缓冲区与控件。
     *
     * 供 MCP 的 write_file / create_file、协同同步等"外部写入"调用:否则编辑器仍持有
     * 旧内容,用户随后触发保存会把外部写入的代码覆盖回去。
     *
     * ## 为什么不无脑覆盖
     *
     * 用户正在编辑器里改这个文件(缓冲区 `isModified`)、同时外部把磁盘改了 ——
     * 无脑覆盖会**吞掉用户未保存的输入**。这时只登记一条 [FileConflict]
     * (见 [fileConflicts]),由用户自己决定"接受外部版本"还是"保留我的"。
     *
     * 区分两种调用者:
     * - **内部刷新**(`fromExternal = false`,如"重新加载"菜单):用户明确要求以磁盘为准,
     *   不做冲突拦截;
     * - **外部写入**(`fromExternal = true`,MCP / 协同):必须拦截未保存编辑。
     *
     * @param fromExternal 是否为外部写入触发的刷新
     * @param source 触发者描述,仅用于日志与冲突展示(如 "协同同步"、"MCP write_file")
     * @return 缓冲区内容是否被更新;因冲突被拦下或文件未打开时返回 false
     */
    suspend fun refreshEditorFromDisk(
        filePath: String,
        fromExternal: Boolean = false,
        source: String = ""
    ): Boolean {
        val state = openFiles.firstOrNull { it.file.absolutePath == filePath }
            ?: return false
        return withContext(KotlinDispatchers.IO) {
            try {
                if (!state.file.exists() || !state.file.canRead()) return@withContext false
                if (state.file.length() > MAX_EDITABLE_BYTES) return@withContext false
                val content = state.file.readText(Charsets.UTF_8)
                // 外部写入 + 本地有未保存编辑 → 不覆盖,登记冲突交给用户裁决
                if (fromExternal && state.isModified && state.content != content) {
                    // 冲突状态是 Compose State,写入必须回主线程
                    withContext(KotlinDispatchers.Main) { addFileConflict(filePath, source) }
                    return@withContext false
                }
                // 以磁盘为准:重载后不再标记为已修改
                withContext(KotlinDispatchers.Main) {
                    state.onContentLoaded(content)
                    editorInstances[filePath]?.let { editor ->
                        if (editor.text.toString() != content) editor.setText(content)
                        editor.postInvalidate()
                    }
                    clearFileConflict(filePath)
                }
                true
            } catch (e: Exception) {
                LogCatcher.e("EditorViewModel", "刷新编辑器失败: $filePath", e)
                false
            }
        }
    }

    // ------------------------------------------------------------------
    // 外部写入与未保存编辑的冲突
    // ------------------------------------------------------------------

    /** 一处冲突:定位于某文件,等待用户裁决"用外部覆盖"还是"保留我的"。 */
    data class FileConflict(
        val filePath: String,
        val fileName: String,
        val source: String,
        val at: Long = System.currentTimeMillis()
    )

    /** 当前待裁决的冲突。UI 可观察此状态弹出提示。 */
    var fileConflicts by mutableStateOf<List<FileConflict>>(emptyList())
        private set

    /** 登记冲突。**必须在主线程调用**(写 Compose State)。 */
    private fun addFileConflict(filePath: String, source: String) {
        if (fileConflicts.any { it.filePath == filePath }) return
        val name = File(filePath).name
        LogCatcher.w(
            "EditorViewModel",
            "${source.ifBlank { "外部写入" }} 修改了 $name,但本地有未保存的编辑,已保留本地内容"
        )
        fileConflicts = fileConflicts + FileConflict(filePath, name, source.ifBlank { "外部写入" })
    }

    fun clearFileConflict(filePath: String) {
        if (fileConflicts.none { it.filePath == filePath }) return
        fileConflicts = fileConflicts.filterNot { it.filePath == filePath }
    }

    fun clearAllFileConflicts() {
        if (fileConflicts.isNotEmpty()) fileConflicts = emptyList()
    }

    /**
     * 裁决一处冲突。
     *
     * @param keepMine true = 保留编辑器里的内容(丢弃磁盘版本);false = 接受磁盘版本
     * @return 是否处理完成
     */
    suspend fun resolveFileConflict(filePath: String, keepMine: Boolean): Boolean {
        val state = openFiles.firstOrNull { it.file.absolutePath == filePath }
            ?: return false.also { clearFileConflict(filePath) }
        if (keepMine) {
            // 保留本地:用当前缓冲区内容覆盖磁盘(原子写),随后视为已保存。
            // 写盘只在 IO 线程,缓冲区与冲突状态(Compose State)回主线程更新。
            val ok = withContext(KotlinDispatchers.IO) {
                runCatching {
                    ProjectFileIO.writeTextAtomic(state.file, state.content, projectLockFor(state.file))
                    true
                }.getOrDefault(false)
            }
            if (ok) {
                withContext(KotlinDispatchers.Main) {
                    state.onContentSaved()
                    clearFileConflict(filePath)
                }
                updateFileSavedState(filePath, true)
            }
            return ok
        }
        // 接受磁盘:丢掉未保存编辑,以磁盘为准强制重载
        val content = withContext(KotlinDispatchers.IO) {
            runCatching {
                if (state.file.exists() && state.file.length() <= MAX_EDITABLE_BYTES) {
                    state.file.readText(Charsets.UTF_8)
                } else null
            }.getOrNull()
        } ?: return false
        withContext(KotlinDispatchers.Main) {
            state.onContentLoaded(content)
            editorInstances[filePath]?.let { editor ->
                if (editor.text.toString() != content) editor.setText(content)
                editor.postInvalidate()
            }
            clearFileConflict(filePath)
        }
        return true
    }

    // 文件操作
    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    private suspend fun openFileInternal(file: File): Boolean {
        return try {
            val (cursorLine, cursorColumn) = getFileCursorPosition(file.absolutePath)
            // 读失败/超大 都不能把提示语当成文件内容塞进缓冲区:
            // 一旦用户按保存,真实文件就会被这句提示覆盖。改用只读占位 + 禁止保存。
            var placeholderReason: String? = null
            val content = withContext(KotlinDispatchers.IO) {
                if (file.length() > MAX_EDITABLE_BYTES) {
                    placeholderReason = "文件超过 1MB,仅只读预览"
                    TOO_LARGE_PLACEHOLDER
                } else {
                    try {
                        file.readText(Charsets.UTF_8)
                    } catch (e: Exception) {
                        placeholderReason = "无法读取文件: ${e.message}"
                        "-- 无法读取该文件:${e.message}\n-- 此缓冲区为只读,保存已被禁用。"
                    }
                }
            }
            val languageType = getLanguageType(file.extension)
            val newState = CodeEditorState(file = file, languageType = languageType)
            val reason = placeholderReason
            if (reason != null) newState.onPlaceholderLoaded(content, reason)
            else newState.onContentLoaded(content)
            openFiles = openFiles + newState
            withContext(KotlinDispatchers.IO) {
                stateManager.addOrUpdateFileToCurrentProject(
                    filePath = file.absolutePath,
                    displayName = file.name,
                    cursorLine = cursorLine,
                    cursorColumn = cursorColumn
                )
            }
            true
        } catch (e: Exception) {
            LogCatcher.e("EditorViewModel", "打开文件内部失败: ${file.name}", e)
            false
        }
    }

    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    fun openFile(file: File, projectPath: String) {
        if (currentProjectPath != projectPath) {
            resetForNewProject(projectPath)
            viewModelScope.launch { setCurrentProject(projectPath, File(projectPath).name) }
        }
        if (file.isDirectory || !file.exists() || !file.canRead()) return
        viewModelScope.launch {
            val existingIndex = openFiles.indexOfFirst { it.file.absolutePath == file.absolutePath }
            if (existingIndex != -1) {
                activeFileIndex = existingIndex
                val state = openFiles[existingIndex]
                val (cursorLine, cursorColumn) = getFileCursorPosition(file.absolutePath)
                editorInstances[file.absolutePath]?.let { editor ->
                    editor.post {
                        val currentText = editor.text.toString()
                        if (currentText != state.content) editor.setText(state.content)
                        try {
                            val lineCount = editor.text.lineCount
                            val targetLine = cursorLine.coerceIn(0, maxOf(0, lineCount - 1))
                            val lineLength = editor.text.getColumnCount(targetLine)
                            val targetColumn = cursorColumn.coerceIn(0, lineLength)
                            editor.setSelection(targetLine, targetColumn)
                        } catch (e: Exception) {
                            LogCatcher.e("EditorViewModel", "恢复光标位置失败", e)
                        }
                    }
                } ?: restoreCursorPosition(file.absolutePath, cursorLine, cursorColumn)
            } else {
                val success = openFileInternal(file)
                if (success) activeFileIndex = openFiles.lastIndex
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    suspend fun openMultipleFiles(files: List<File>, projectPath: String) {
        if (files.isEmpty()) return
        if (currentProjectPath != projectPath) {
            resetForNewProject(projectPath)
            setCurrentProject(projectPath, File(projectPath).name)
        }
        val existingIndices = mutableMapOf<File, Int>()
        files.forEachIndexed { _, file ->
            val existingIndex = openFiles.indexOfFirst { it.file.absolutePath == file.absolutePath }
            if (existingIndex != -1) existingIndices[file] = existingIndex
        }
        val newFiles = files.filter { it !in existingIndices }
        for (file in newFiles) {
            if (file.isDirectory || !file.exists() || !file.canRead()) continue
            openFileInternal(file)
        }
        if (activeFileIndex == -1 && openFiles.isNotEmpty()) activeFileIndex = 0
    }

    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    fun openFile(file: File) = openFile(file, file.parentFile?.absolutePath ?: "")

    // 编辑操作
    fun undo() =
        openFiles.getOrNull(activeFileIndex)?.let { editorInstances[it.file.absolutePath]?.undo() }

    fun redo() =
        openFiles.getOrNull(activeFileIndex)?.let { editorInstances[it.file.absolutePath]?.redo() }

    // 搜索
    private var lastSearchQuery by mutableStateOf("")
    private var isIgnoreCase by mutableStateOf(true)
    fun searchText(query: String, ignoreCase: Boolean = isIgnoreCase) {
        lastSearchQuery = query
        isIgnoreCase = ignoreCase
        getActiveEditor()?.apply {
            if (query.isNotEmpty()) searcher.search(
                query,
                EditorSearcher.SearchOptions(ignoreCase, false)
            )
            else searcher.stopSearch()
        }
    }

    fun searchNext() = getActiveEditor()?.let {
        if (lastSearchQuery.isNotEmpty()) try {
            it.searcher.gotoNext()
        } catch (e: IllegalStateException) {
            LogCatcher.e("EditorViewModel", "searchNext: pattern not set", e)
        }
    }

    fun searchPrev() = getActiveEditor()?.let {
        if (lastSearchQuery.isNotEmpty()) try {
            it.searcher.gotoPrevious()
        } catch (e: IllegalStateException) {
            LogCatcher.e("EditorViewModel", "searchPrev: pattern not set", e)
        }
    }

    fun replaceCurrent(text: String) = getActiveEditor()?.let {
        if (lastSearchQuery.isNotEmpty()) try {
            it.searcher.replaceCurrentMatch(text)
        } catch (e: IllegalStateException) {
            LogCatcher.e("EditorViewModel", "replaceCurrent: pattern not set", e)
        }
    }

    fun replaceAll(text: String) = getActiveEditor()?.let {
        if (lastSearchQuery.isNotEmpty()) try {
            it.searcher.replaceAll(text)
        } catch (e: IllegalStateException) {
            LogCatcher.e("EditorViewModel", "replaceAll: pattern not set", e)
        }
    }

    fun stopSearch() {
        getActiveEditor()?.searcher?.stopSearch(); lastSearchQuery = ""
    }

    // 关闭文件
    fun closeAllFiles() {
        openFiles.forEach {
            viewModelScope.launch(KotlinDispatchers.IO) {
                stateManager.removeFileFromCurrentProject(
                    it.file.absolutePath
                )
            }
        }
        cleanupEditors()
        openFiles = emptyList()
        activeFileIndex = -1
    }

    fun closeOtherFiles(indexToKeep: Int) {
        if (indexToKeep !in openFiles.indices) return
        openFiles.forEachIndexed { index, state ->
            if (index != indexToKeep) {
                viewModelScope.launch(KotlinDispatchers.IO) {
                    stateManager.removeFileFromCurrentProject(
                        state.file.absolutePath
                    )
                }
                cursorListeners.remove(state.file.absolutePath)?.unsubscribe()
                editorInstances.remove(state.file.absolutePath)?.release()
            }
        }
        openFiles = listOf(openFiles[indexToKeep])
        activeFileIndex = 0
    }

    fun closeFile(indexToClose: Int) {
        if (indexToClose !in openFiles.indices) return
        val filePath = openFiles[indexToClose].file.absolutePath
        viewModelScope.launch(KotlinDispatchers.IO) {
            stateManager.removeFileFromCurrentProject(
                filePath
            )
        }
        cursorListeners.remove(filePath)?.unsubscribe()
        openFiles.getOrNull(indexToClose)?.file?.absolutePath?.let {
            editorInstances.remove(it)?.release()
        }
        openFiles = openFiles.toMutableList().also { it.removeAt(indexToClose) }
        if (openFiles.isEmpty()) activeFileIndex = -1
        else if (activeFileIndex >= indexToClose) activeFileIndex =
            (activeFileIndex - 1).coerceAtLeast(0)
    }

    fun handleFileRenamed(oldFile: File) {
        viewModelScope.launch {
            try {
                val oldPath = oldFile.absolutePath
                val index = openFiles.indexOfFirst { it.file.absolutePath == oldPath }
                if (index != -1) closeFile(index)
                withContext(KotlinDispatchers.IO) {
                    stateManager.removeFileFromCurrentProject(
                        oldPath
                    )
                }
            } catch (e: Exception) {
                LogCatcher.e("EditorViewModel", "处理文件重命名失败", e)
            }
        }
    }

    fun handleFileDeleted(file: File) {
        viewModelScope.launch {
            try {
                val filePath = file.absolutePath
                val index = openFiles.indexOfFirst { it.file.absolutePath == filePath }
                if (index != -1) closeFile(index)
                withContext(KotlinDispatchers.IO) {
                    stateManager.removeFileFromCurrentProject(
                        filePath
                    )
                }
            } catch (e: Exception) {
                LogCatcher.e("EditorViewModel", "处理文件删除失败", e)
            }
        }
    }

    fun cleanupNonExistentFiles() {
        viewModelScope.launch {
            val existingFiles = openFiles.filter { state ->
                val exists = state.file.exists() && state.file.isFile
                if (!exists) withContext(KotlinDispatchers.IO) {
                    stateManager.removeFileFromCurrentProject(
                        state.file.absolutePath
                    )
                }
                exists
            }
            if (existingFiles.size != openFiles.size) {
                openFiles = existingFiles
                if (activeFileIndex >= openFiles.size) activeFileIndex =
                    maxOf(0, openFiles.size - 1)
            }
        }
    }

    private fun getLanguageType(extension: String): String = when (extension.lowercase()) {
        "lua" -> "lua"
        "aly" -> "aly"
        "json" -> "json"
        else -> "plain"
    }

    companion object {
        /**
         * 编辑器可承载的单文件上限(1MB)。
         *
         * 超过这个体积不再把全文读进缓冲区 —— 但**绝不能**退化成把一句
         * "文件过大"当成文件内容塞进去:那样用户随手一保存,真实文件就被
         * 这句提示覆盖、不可恢复。正确做法是把文件标记为**只读占位**
         * (见 [CodeEditorState.readOnlyReason])并禁止保存。
         */
        const val MAX_EDITABLE_BYTES = 1024 * 1024L

        /** 文件过大时写入缓冲区的占位内容。只用于展示,永远不能被保存回磁盘。 */
        private const val TOO_LARGE_PLACEHOLDER =
            "-- 文件过大(超过 1MB),已跳过加载。\n-- 为避免覆盖真实内容,此缓冲区为只读:\n-- 请在文件管理器中查看,或用 MCP read_file 分段读取。"
    }
}
