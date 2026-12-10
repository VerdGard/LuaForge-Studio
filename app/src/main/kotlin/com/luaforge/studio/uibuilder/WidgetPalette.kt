package com.luaforge.studio.uibuilder

/**
 * 控件面板:可添加控件清单与常用属性建议。
 *
 * ## 它解决的核心问题
 *
 * 原实现把可添加控件硬编码在 `layoutData.lua` 的 `wds`/`wds2` 里(10 组、
 * 上百个类名)。这份清单的问题是:
 *
 * - **不会随依赖更新** —— 依赖升级删掉或改了某个控件,清单里还留着,
 *   用户一点就崩(`classes.lua` 的 `bindClass` 直接抛异常);
 * - **新增控件容易漏** —— 加了控件忘了同步清单,用户找不到;
 * - **分组靠人维护** —— `wds` 与 `wds2` 长度必须严格对齐,历史上就出过
 *   长短不一致导致控件错位的问题。
 *
 * 这里改成:**候选清单声明 + 运行时可用性过滤**。清单只声明"我们打算支持
 * 哪些",真正的答案由 [WidgetClassResolver.isAvailable] 在运行时给出。
 * 不存在的控件不会出现在面板里,也就不会被点崩。
 */
object WidgetPalette {

    /** 一个可添加控件。 */
    data class Widget(
        /** 类名(短名即可,解析器会按前缀表补齐)。 */
        val className: String,
        /** 显示名。 */
        val label: String,
        /** 分组(仅用于排序与展示)。 */
        val group: String
    )

    /**
     * 候选控件清单。
     *
     * 刻意保持"常用优先"的顺序 —— 面板里最常加的控件应该在最前面。
     * 这不是可用性判断,只是候选;能不能用由 [availableWidgets] 决定。
     */
    private val CANDIDATES: List<Widget> = listOf(
        // 布局容器
        Widget("LinearLayout", "线性布局", "布局"),
        Widget("FrameLayout", "帧布局", "布局"),
        Widget("RelativeLayout", "相对布局", "布局"),
        Widget("ConstraintLayout", "约束布局", "布局"),
        Widget("ScrollView", "滚动视图", "布局"),
        Widget("NestedScrollView", "嵌套滚动视图", "布局"),
        Widget("CoordinatorLayout", "协调布局", "布局"),

        // 基础控件
        Widget("TextView", "文本", "基础"),
        Widget("Button", "按钮", "基础"),
        Widget("EditText", "输入框", "基础"),
        Widget("ImageView", "图片", "基础"),
        Widget("CheckBox", "复选框", "基础"),
        Widget("RadioButton", "单选按钮", "基础"),
        Widget("Switch", "开关", "基础"),
        Widget("SeekBar", "拖动条", "基础"),
        Widget("ProgressBar", "进度条", "基础"),
        Widget("Spinner", "下拉框", "基础"),
        Widget("View", "空白占位", "基础"),
        Widget("Space", "间距", "基础"),

        // Material
        Widget("MaterialButton", "Material 按钮", "Material"),
        Widget("MaterialTextView", "Material 文本", "Material"),
        Widget("MaterialCardView", "Material 卡片", "Material"),
        Widget("TextInputLayout", "输入框容器", "Material"),
        Widget("TextInputEditText", "Material 输入框", "Material"),
        Widget("MaterialToolbar", "工具栏", "Material"),
        Widget("TabLayout", "标签栏", "Material"),
        Widget("Chip", "标签片", "Material"),
        Widget("ChipGroup", "标签组", "Material"),
        Widget("SwitchMaterial", "Material 开关", "Material"),
        Widget("MaterialSwitch", "Material 开关(新版)", "Material"),
        Widget("FloatingActionButton", "浮动按钮", "Material"),
        Widget("BottomNavigationView", "底部导航", "Material"),
        Widget("NavigationView", "侧滑导航", "Material"),
        Widget("LinearProgressIndicator", "线性进度", "Material"),
        Widget("CircularProgressIndicator", "环形进度", "Material"),

        // 列表与分页
        Widget("RecyclerView", "列表", "列表"),
        Widget("ListView", "经典列表", "列表"),
        Widget("GridView", "网格", "列表"),
        Widget("ViewPager2", "分页容器", "列表"),
        Widget("SwipeRefreshLayout", "下拉刷新", "列表"),
        Widget("DrawerLayout", "抽屉布局", "列表"),
        Widget("SlidingPaneLayout", "滑动面板", "列表"),

        // IDE 自带控件
        Widget("com.luaforge.studio.widget.textfield.MaterialTextField", "Material 文本框", "IDE"),
        Widget("com.luaforge.studio.ui.components.MarkdownView", "Markdown 视图", "IDE"),
        Widget("com.androlua.LuaWebView", "WebView", "IDE")
    )

    /**
     * 返回当前**真实可用**的控件。
     *
     * 这是与原硬编码清单的关键差异:不可用的控件直接不出现,
     * 而不是出现了再崩。
     *
     * @param includeThirdParty 关闭时排除 `com.androlua.` 与项目自带类,
     *                          与设置里的「三方控件支持」开关对应
     */
    fun availableWidgets(
        resolver: WidgetClassResolver,
        includeThirdParty: Boolean = true
    ): List<Widget> = CANDIDATES.filter { w ->
        if (!includeThirdParty && isThirdPartyOnly(w.className)) {
            false
        } else {
            resolver.isAvailable(w.className)
        }
    }

    /**
     * 诊断用:返回候选里**当前不可用**的类名。
     *
     * 面板只列可用控件是刻意的(不可用的点不出来),但用户看不到
     * "为什么少了几个"。把缺失项暴露出来,界面就能给出可读的提示。
     */
    fun unavailableWidgets(
        resolver: WidgetClassResolver,
        includeThirdParty: Boolean = true
    ): List<Widget> = CANDIDATES.filter { w ->
        if (!includeThirdParty && isThirdPartyOnly(w.className)) {
            false
        } else {
            !resolver.isAvailable(w.className)
        }
    }

    /** 按分组聚拢,便于面板分层展示。 */
    fun grouped(widgets: List<Widget>): Map<String, List<Widget>> =
        widgets.groupBy { it.group }

    /**
     * 该控件是否属于"三方"范畴。
     *
     * 判据与 `loadlayout2.lua` 的 `builtinWidgetPrefixes` 一致:Android 框架
     * 与 material 自带的不算三方;`com.androlua.` 与用户 dex 里的算。
     */
    private fun isThirdPartyOnly(className: String): Boolean {
        val builtin = listOf(
            "android.widget.", "android.view.", "android.webkit.",
            "androidx.", "com.google.android.material.",
            "com.luaforge.studio."
        )
        return builtin.none { className.startsWith(it) }
    }

    /**
     * 某个控件的常用属性(编辑面板里预先列出)。
     *
     * 只列**通用且有明确取值**的那些。任意属性仍然可以手写进 `.aly`,
     * 这里不试图穷举 —— 穷举清单必然滞后。
     */
    fun commonAttributesFor(className: String): List<String> {
        val base = mutableListOf(
            "layout_width", "layout_height",
            "layout_margin", "padding"
        )
        when {
            className.contains("LinearLayout", true) -> base.add("orientation")
            className.contains("TextView", true) -> {
                base.addAll(listOf("text", "textSize", "textColor", "gravity"))
            }
            className.contains("Button", true) -> base.add("text")
            className.contains("ImageView", true) -> base.add("scaleType")
            className.contains("Card", true) -> base.add("cardCornerRadius")
        }
        base.addAll(listOf("backgroundColor", "visibility", "enabled"))
        return base.distinct()
    }

    /** 常见属性的候选取值(有明确选项的才给)。 */
    fun suggestionsFor(key: String): List<String> = when (key) {
        "layout_width", "layout_height" -> listOf("match_parent", "wrap_content")
        "orientation" -> listOf("vertical", "horizontal")
        "visibility" -> listOf("visible", "invisible", "gone")
        "enabled", "clickable", "singleLine", "fitsSystemWindows" ->
            listOf("true", "false")
        "gravity", "layout_gravity" -> listOf(
            "left", "center", "right",
            "top", "bottom",
            "center_horizontal", "center_vertical",
            "bottom|end", "center"
        )
        "scaleType" -> listOf(
            "matrix", "fitXY", "fitStart", "fitCenter", "fitEnd",
            "center", "centerCrop", "centerInside"
        )
        else -> emptyList()
    }
}
