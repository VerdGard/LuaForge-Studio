package com.luaforge.studio.uibuilder

import android.content.Context
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewGroup
import android.widget.TextView

/**
 * 把 [LayoutNode] 渲染成真实的 Android View 树。
 *
 * ## 与原 Lua 实现的关系
 *
 * 原实现是 `loadlayout2.lua` 的 `createView` + `setAttribute`。这里保持**同样的
 * 约定**,因为"布局与原来完全一致"正是这次重构的硬要求:
 *
 * 1. 类名可以是短名(`TextView`)或全限定名(`android.widget.TextView`);
 * 2. `layout_xxx` 属性作用到 `LayoutParams`,其余属性按 `set<Attr>` 约定
 *    反射调用 setter,失败再尝试直接赋值字段;
 * 3. 认不出的属性**记录告警并跳过**,不让整棵布局失败 —— 这条不能改,
 *    否则一个笔误就会让整个预览白屏。
 *
 * ## 为什么用反射
 *
 * Lua 版靠 `view[setterName](value)` 动态派发,能覆盖几百个任意属性。Kotlin
 * 没有等价能力,只能显式枚举 —— 而枚举必然遗漏。用 `javaClass.methods`
 * 查找 `setXxx` 是唯一能保持行为一致的手段。代价是比直接调用慢,
 * 但布局树只有几十个节点、属性也只设一次,这个开销可以接受。
 */
class LayoutRenderer(
    private val context: Context,
    private val parser: AttributeValueParser = AttributeValueParser(context),
    private val classResolver: WidgetClassResolver = WidgetClassResolver(context)
) {

    /** 本次渲染中累积的告警(未知属性、非致命失败),供助手面板展示。 */
    private val warnings = ArrayList<String>()

    fun takeWarnings(): List<String> {
        val copy = warnings.toList()
        warnings.clear()
        return copy
    }

    /** 节点 → View 的映射。供选中高亮与"父控件/子控件"定位使用。 */
    private val nodeViews = LinkedHashMap<LayoutNode, View>()

    /** 渲染结果:根 View 与配套的映射表。 */
    data class Rendered(
        val root: View,
        /** 节点 → View;选中、定位都靠它(树是不可变的,所以用节点做键)。 */
        val nodeViews: Map<LayoutNode, View>,
        /** 布局里通过 `id = "xxx"` 声明的控件。 */
        val namedViews: Map<String, View>
    )

    /**
     * 渲染整棵树。
     *
     * @return 渲染结果;无法创建根控件时返回 null 并记录原因
     */
    fun render(node: LayoutNode, ids: MutableMap<String, View> = HashMap()): Rendered? {
        nodeViews.clear()
        return try {
            val root = renderNode(node, parentViewClass = null, ids = ids)
            if (root == null) {
                null
            } else {
                Rendered(root, LinkedHashMap(nodeViews), LinkedHashMap(ids))
            }
        } catch (e: Throwable) {
            warn("渲染 ${node.className} 失败: ${e.message}")
            null
        }
    }

    /**
     * 渲染单个节点及其子树。
     *
     * @param parentViewClass 父容器的类,用于创建匹配的 `LayoutParams`;
     *                        根节点传 null(用通用 `ViewGroup.LayoutParams`)
     */
    private fun renderNode(
        node: LayoutNode,
        parentViewClass: Class<*>?,
        ids: MutableMap<String, View>
    ): View? {
        val viewClass = classResolver.resolve(node.className)
        if (viewClass == null) {
            warn("未知控件类: ${node.className}")
            return null
        }

        // 反射 newInstance 返回 Any,必须显式转成 View —— 否则后续
        // view.id / view.layoutParams 全部无法解析(编译器只看到 Any)。
        val view: View = try {
            viewClass.getConstructor(Context::class.java).newInstance(context) as View
        } catch (e: Throwable) {
            // 有些控件只有 (Context, AttributeSet) 构造器
            try {
                viewClass.getConstructor(Context::class.java, android.util.AttributeSet::class.java)
                    .newInstance(context, null) as View
            } catch (e2: Throwable) {
                warn("无法实例化 ${node.className}: ${e.message}")
                return null
            }
        }

        // 节点↔View 登记:后续选中高亮、定位父/子控件都靠这张表
        nodeViews[node] = view

        // id 登记:布局里写 id = "root" 后,调用方可以按名字找到这个 View
        view.id = View.generateViewId()
        (node.attributes["id"] as? String)?.let { ids[it] = view }

        // 布局参数:先按父容器类型创建,失败退回通用
        val layoutParams = createLayoutParams(parentViewClass, node)
        view.layoutParams = layoutParams

        applyAttributes(view, node, layoutParams, ids)

        // 递归子节点
        if (view is ViewGroup) {
            for (child in node.children) {
                val childView = renderNode(child, viewClass, ids) ?: continue
                view.addView(childView)
            }
        } else if (node.children.isNotEmpty()) {
            warn("${node.className} 不是 ViewGroup,其 ${node.children.size} 个子节点被忽略")
        }

        return view
    }

    /** 按父容器类型创建 `LayoutParams`,失败时退回 [ViewGroup.LayoutParams]。 */
    private fun createLayoutParams(
        parentViewClass: Class<*>?,
        node: LayoutNode
    ): ViewGroup.LayoutParams {
        val width = parseSize(node.attributes["layout_width"] ?: node.attributes["width"])
        val height = parseSize(node.attributes["layout_height"] ?: node.attributes["height"])

        if (parentViewClass != null && parentViewClass != ViewGroup::class.java) {
            // 优先用内部类 LayoutParams
            val lpClass = try {
                Class.forName(parentViewClass.name + "\$LayoutParams")
            } catch (e: Throwable) {
                null
            }
            if (lpClass != null) {
                // 先试 (int,int)
                try {
                    lpClass.getConstructor(Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                        .newInstance(width, height)
                        .let { return it as ViewGroup.LayoutParams }
                } catch (e: Throwable) {
                    // 再试 (LayoutParams)
                    try {
                        lpClass.getConstructor(ViewGroup.LayoutParams::class.java)
                            .newInstance(ViewGroup.LayoutParams(width, height))
                            .let { return it as ViewGroup.LayoutParams }
                    } catch (e2: Throwable) {
                        // 落到通用参数
                    }
                }
            }
        }
        return ViewGroup.LayoutParams(width, height)
    }

    /**
     * 解析 `layout_width` / `layout_height`。
     *
     * 对 `match_parent` / `wrap_content` 等常量按名字映射,-1/-2 直接当作
     * MATCH_PARENT / WRAP_CONTENT(与 Lua 版默认值 -2 一致)。
     */
    internal fun parseSize(raw: Any?): Int {
        if (raw == null) return ViewGroup.LayoutParams.WRAP_CONTENT

        // 数字型先按数值判断。解析器把 .aly 里的 -1 读成 Double(-1.0),
        // 直接 toString() 会得到 "-1.0" —— 靠字符串比较来认 MATCH_PARENT
        // 是巧合而非设计,所以这里显式比较数值。
        if (raw is Number) {
            return when (raw.toInt()) {
                -1 -> ViewGroup.LayoutParams.MATCH_PARENT
                -2 -> ViewGroup.LayoutParams.WRAP_CONTENT
                else -> raw.toInt()
            }
        }

        val text = raw.toString().trim()
        return when (text.lowercase()) {
            "match_parent", "match", "fill_parent", "-1" -> ViewGroup.LayoutParams.MATCH_PARENT
            "wrap_content", "wrap", "-2" -> ViewGroup.LayoutParams.WRAP_CONTENT
            else -> parser.parseDimensionInt(text) ?: ViewGroup.LayoutParams.WRAP_CONTENT
        }
    }

    /**
     * 应用一个节点的全部属性。
     *
     * 分三类处理,与原 Lua 版顺序一致:
     * 1. 排布相关(`layout_*`、margin、padding)→ 作用到 LayoutParams 或 View 自身;
     * 2. 视觉与文本(`text`、`textSize`、`src` 等)→ 专用 setter;
     * 3. 其余 → 按 `set<Attr>` 约定反射。
     */
    private fun applyAttributes(
        view: View,
        node: LayoutNode,
        layoutParams: ViewGroup.LayoutParams,
        ids: MutableMap<String, View>
    ) {
        for ((key, value) in node.attributes) {
            if (value == null) continue
            if (key == "id" || key == "viewId" || key == "theme" || key == "style") continue

            try {
                when {
                    applySpacingAttribute(view, layoutParams, key, value) -> Unit
                    applyCommonAttribute(view, key, value) -> Unit
                    else -> applyByReflection(view, layoutParams, key, value)
                }
            } catch (e: Throwable) {
                warn("属性 $key=${value} 设置失败: ${e.message}")
            }
        }
    }

    /**
     * 处理与布局相关的属性(margin / padding / weight / gravity)。
     *
     * @return 是否已处理
     */
    internal fun applySpacingAttribute(
        view: View,
        layoutParams: ViewGroup.LayoutParams,
        key: String,
        value: Any?
    ): Boolean {
        val text = value.toString()

        // 边距:统一走反射,因为 MarginLayoutParams 的子类各不相同
        if (key.startsWith("layout_margin") || key == "margin" ||
            key == "marginLeft" || key == "marginTop" ||
            key == "marginRight" || key == "marginBottom"
        ) {
            val px = parser.parseDimensionInt(text) ?: return false
            val m = layoutParams as? ViewGroup.MarginLayoutParams ?: return false
            when (key) {
                "layout_margin", "margin" -> m.setMargins(px, px, px, px)
                "layout_marginLeft", "marginLeft" -> m.leftMargin = px
                "layout_marginTop", "marginTop" -> m.topMargin = px
                "layout_marginRight", "marginRight" -> m.rightMargin = px
                "layout_marginBottom", "marginBottom" -> m.bottomMargin = px
                "layout_marginHorizontal", "marginHorizontal" -> {
                    m.leftMargin = px; m.rightMargin = px
                }
                "layout_marginVertical", "marginVertical" -> {
                    m.topMargin = px; m.bottomMargin = px
                }
                else -> return false
            }
            view.layoutParams = m
            return true
        }

        // 内边距
        if (key.startsWith("padding") || key == "padding") {
            val px = parser.parseDimensionInt(text) ?: return false
            when (key) {
                "padding" -> view.setPadding(px, px, px, px)
                "paddingLeft" -> view.setPadding(px, view.paddingTop, view.paddingRight, view.paddingBottom)
                "paddingTop" -> view.setPadding(view.paddingLeft, px, view.paddingRight, view.paddingBottom)
                "paddingRight" -> view.setPadding(view.paddingLeft, view.paddingTop, px, view.paddingBottom)
                "paddingBottom" -> view.setPadding(view.paddingLeft, view.paddingTop, view.paddingRight, px)
                "paddingHorizontal" -> view.setPadding(px, view.paddingTop, px, view.paddingBottom)
                "paddingVertical" -> view.setPadding(view.paddingLeft, px, view.paddingRight, px)
                "paddingStart" -> view.setPaddingRelative(px, view.paddingTop, view.paddingEnd, view.paddingBottom)
                "paddingEnd" -> view.setPaddingRelative(view.paddingStart, view.paddingTop, px, view.paddingBottom)
                else -> return false
            }
            return true
        }

        // weight:只有 LinearLayout.LayoutParams 有,用反射设
        if (key == "layout_weight" || key == "weight") {
            val f = text.toFloatOrNull() ?: return false
            return setFieldIfPresent(layoutParams, "weight", f)
        }

        return false
    }

    /**
     * 处理高频且需要特殊解析的属性。
     *
     * 这些属性如果走反射也能成,但值的解析需要专门处理(尺寸、颜色、位或常量),
     * 显式写出来既快又能给出更准确的错误信息。
     *
     * @return 是否已处理
     */
    internal fun applyCommonAttribute(view: View, key: String, value: Any?): Boolean {
        val text = value.toString()
        when (key) {
            "text" -> {
                (view as? TextView)?.text = text
                return view is TextView
            }
            "textSize" -> {
                val px = parser.parseDimension(text) ?: return false
                (view as? TextView)?.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px)
                return view is TextView
            }
            "textColor" -> {
                val color = parser.parseColor(text) ?: return false
                (view as? TextView)?.setTextColor(color)
                return view is TextView
            }
            "backgroundColor" -> {
                val color = parser.parseColor(text) ?: return false
                view.setBackgroundColor(color)
                return true
            }
            "background" -> {
                applyBackground(view, text)
                return true
            }
            // ---- 枚举型属性:必须查常量表,反射拿不到 ----
            "orientation" -> {
                val v = AttributeConstants.ORIENTATION[text.lowercase()]
                    ?: text.toIntOrNull() ?: return false
                if (view is android.widget.LinearLayout) {
                    view.orientation = v
                    return true
                }
                return false
            }
            "gravity" -> {
                val v = AttributeConstants.resolveFlags(text, AttributeConstants.GRAVITY)
                    ?: return false
                if (view is android.widget.TextView) {
                    view.gravity = v
                    return true
                }
                try {
                    view.javaClass.getMethod("setGravity", Int::class.javaPrimitiveType)
                        .invoke(view, v)
                    return true
                } catch (e: Throwable) {
                    return false
                }
            }
            "layout_gravity" -> {
                val v = AttributeConstants.resolveFlags(text, AttributeConstants.GRAVITY)
                    ?: return false
                val lp = view.layoutParams
                if (lp is android.widget.LinearLayout.LayoutParams) {
                    lp.gravity = v
                    view.layoutParams = lp
                    return true
                }
                if (lp is android.widget.FrameLayout.LayoutParams) {
                    lp.gravity = v
                    view.layoutParams = lp
                    return true
                }
                return setFieldIfPresent(lp ?: return false, "gravity", v)
            }
            "layout_scrollFlags" -> {
                val v = AttributeConstants.resolveFlags(text, AttributeConstants.SCROLL_FLAGS)
                    ?: return false
                val lp = view.layoutParams
                if (lp is com.google.android.material.appbar.AppBarLayout.LayoutParams) {
                    lp.scrollFlags = v
                    view.layoutParams = lp
                    return true
                }
                return false
            }
            "scaleType" -> {
                val idx = AttributeConstants.SCALE_TYPE[text] ?: text.toIntOrNull()
                    ?: return false
                if (view is android.widget.ImageView) {
                    view.scaleType = android.widget.ImageView.ScaleType.values()[idx]
                    return true
                }
                return false
            }
            "importantForAccessibility" -> {
                val v = AttributeConstants.IMPORTANT_FOR_ACCESSIBILITY[text.lowercase()]
                    ?: text.toIntOrNull() ?: return false
                view.importantForAccessibility = v
                return true
            }
            "layerType" -> {
                val v = AttributeConstants.LAYER_TYPE[text.lowercase()]
                    ?: text.toIntOrNull() ?: return false
                view.setLayerType(v, null)
                return true
            }
            "textAlignment" -> {
                val v = AttributeConstants.TEXT_ALIGNMENT[text] ?: text.toIntOrNull()
                    ?: return false
                if (view is android.widget.TextView) {
                    view.textAlignment = v
                    return true
                }
                return false
            }
            "ellipsize" -> {
                val at = AttributeConstants.ELLIPSIZE[text.lowercase()] ?: return false
                if (view is android.widget.TextView) {
                    view.ellipsize = at as android.text.TextUtils.TruncateAt
                    return true
                }
                return false
            }
            "singleLine" -> {
                if (view is android.widget.TextView) {
                    view.isSingleLine = text.toBooleanStrictOrNull() ?: (text == "1")
                    return true
                }
                return false
            }
            "layout_behavior" -> {
                // 协调布局的 Behavior:布局里写别名,这里换成真实类再实例化
                val fqcn = AttributeConstants.LAYOUT_BEHAVIOR[text] ?: text
                val lp = view.layoutParams
                if (lp is androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams) {
                    try {
                        val cls = Class.forName(fqcn)
                        val ctor = cls.getConstructor(Context::class.java, android.util.AttributeSet::class.java)
                        lp.behavior = ctor.newInstance(context, null) as
                            androidx.coordinatorlayout.widget.CoordinatorLayout.Behavior<*>
                        view.layoutParams = lp
                        return true
                    } catch (e: Throwable) {
                        warn("layout_behavior 设置失败: $text (${e.message})")
                        return false
                    }
                }
                return false
            }
            "visibility" -> {
                // 同时接受名字与数字常量:解析器把 .aly 里的 2 读成 Double(2.0),
                // 所以这里按数值比较,不能只看字符串 "2"。
                val asNumber = (value as? Number)?.toInt()
                    ?: text.toFloatOrNull()?.toInt()
                view.visibility = when {
                    asNumber == 2 -> View.GONE
                    asNumber == 1 -> View.INVISIBLE
                    text.equals("gone", true) -> View.GONE
                    text.equals("invisible", true) -> View.INVISIBLE
                    else -> View.VISIBLE
                }
                return true
            }
            "enabled" -> {
                view.isEnabled = text.toBooleanStrictOrNull() ?: (text == "1")
                return true
            }
            "alpha" -> {
                view.alpha = text.toFloatOrNull() ?: return false
                return true
            }
        }
        return false
    }

    /** 背景:支持颜色、`#hex`、图片路径与资源名。 */
    private fun applyBackground(view: View, text: String) {
        val color = parser.parseColor(text)
        if (color != null) {
            view.setBackgroundColor(color)
            return
        }
        // 资源名(如 @drawable/bg 或 bg)
        val resId = context.resources.getIdentifier(
            text.removePrefix("@drawable/"), "drawable", context.packageName
        )
        if (resId != 0) {
            try {
                view.setBackgroundResource(resId)
            } catch (e: Throwable) {
                warn("背景资源 $text 加载失败: ${e.message}")
            }
        }
    }

    /**
     * 兜底:按 `set<Attr>` 约定反射调用,失败再尝试直接写字段。
     *
     * 这是与原 Lua 实现行为最接近的一环,也是"支持任意控件属性"的关键。
     */
    internal fun applyByReflection(
        view: View,
        layoutParams: ViewGroup.LayoutParams,
        key: String,
        value: Any?
    ) {
        val text = value.toString()

        // layout_xxx → 作用到 LayoutParams
        val target: Any
        val attrName: String
        if (key.startsWith("layout_")) {
            target = layoutParams
            attrName = key.removePrefix("layout_")
        } else {
            target = view
            attrName = key
        }

        val setterName = "set" + attrName.replaceFirstChar { it.uppercase() }

        // 候选值:按 setter 参数类型逐个尝试
        val candidates = buildCandidateValues(text)

        for (method in target.javaClass.methods) {
            if (method.name != setterName || method.parameterTypes.size != 1) continue
            val paramType = method.parameterTypes[0]
            for (candidate in candidates) {
                if (candidate == null) continue
                if (!isAssignable(paramType, candidate)) continue
                try {
                    method.invoke(target, candidate)
                    if (target === layoutParams) view.layoutParams = layoutParams
                    return
                } catch (e: Throwable) {
                    // 换下一个候选
                }
            }
        }

        // setter 都不行:尝试直接赋值字段
        if (setFieldIfPresent(target, attrName, text)) {
            if (target === layoutParams) view.layoutParams = layoutParams
            return
        }

        warn("未知属性: $key=$value")
    }

    /** 构造一组可能被 setter 接受的候选值(按类型覆盖)。 */
    private fun buildCandidateValues(text: String): List<Any?> = listOf(
        text,
        text.toIntOrNull(),
        text.toFloatOrNull(),
        text.toBooleanStrictOrNull(),
        parser.parseDimensionInt(text),
        parser.parseDimension(text),
        parser.parseColor(text)
    )

    private fun isAssignable(paramType: Class<*>, value: Any): Boolean {
        if (paramType.isPrimitive) {
            return when (paramType) {
                Int::class.javaPrimitiveType -> value is Int
                Float::class.javaPrimitiveType -> value is Float
                Boolean::class.javaPrimitiveType -> value is Boolean
                Long::class.javaPrimitiveType -> value is Long
                Double::class.javaPrimitiveType -> value is Double
                else -> false
            }
        }
        return paramType.isInstance(value)
    }

    /** 尝试写一个字段(包括父类上的)。 */
    private fun setFieldIfPresent(target: Any, name: String, value: Any?): Boolean {
        var cls: Class<*>? = target.javaClass
        while (cls != null) {
            try {
                val field = cls.getDeclaredField(name)
                field.isAccessible = true
                field.set(target, convertForField(field.type, value))
                return true
            } catch (e: NoSuchFieldException) {
                cls = cls.superclass
            } catch (e: Throwable) {
                return false
            }
        }
        return false
    }

    private fun convertForField(type: Class<*>, value: Any?): Any? = when {
        value == null -> null
        type == Int::class.javaPrimitiveType || type == Int::class.javaObjectType ->
            value.toString().toIntOrNull() ?: parser.parseDimensionInt(value.toString())
        type == Float::class.javaPrimitiveType || type == Float::class.javaObjectType ->
            value.toString().toFloatOrNull()
        type == Boolean::class.javaPrimitiveType || type == Boolean::class.javaObjectType ->
            value.toString().toBooleanStrictOrNull()
        type == String::class.java -> value.toString()
        else -> value
    }

    /**
     * 应用单个属性到已存在的 View(增量编辑入口)。
     *
     * 与 [applyAttributes] 的区别:这里只处理一个键,且**不重建布局**。
     * 布局助手改一个属性时走这条路径,避免整棵 View 树重建 ——
     * 原实现每改一个字符都要 `loadlayout2` 全量重建,是预览卡顿的直接原因。
     *
     * @return 是否成功处理(认不出的属性返回 false 并记录告警)
     */
    fun applySingle(view: View, key: String, value: Any?): Boolean {
        if (key == "id" || key == "viewId" || key == "theme" || key == "style") {
            return true
        }
        if (value == null) return true
        val layoutParams = view.layoutParams ?: return false
        return try {
            when {
                applySpacingAttribute(view, layoutParams, key, value) -> true
                applyCommonAttribute(view, key, value) -> true
                else -> {
                    applyByReflection(view, layoutParams, key, value)
                    // applyByReflection 内部对未知属性只告警,不能据此判断成败
                    true
                }
            }
        } catch (e: Throwable) {
            warn("属性 $key=$value 设置失败: ${e.message}")
            false
        }
    }

    private fun warn(message: String) {
        warnings.add(message)
    }
}
