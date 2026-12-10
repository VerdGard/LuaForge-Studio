package com.luaforge.studio.uibuilder

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup

/**
 * 布局助手的编辑交互:点选、高亮、改属性、增删控件。
 *
 * ## 与原 `main.lua` / `method.lua` 的关系
 *
 * 原来的交互是:
 * - `method.onTouch` 捕获点击,按坐标找被点中的 View;
 * - `getCurr` 切换选中态,给 View 换一个 [GradientDrawable] 描边作高亮;
 * - 每次改动都 `loadlayout2` **整棵重建**再 `showlayout`。
 *
 * 这里保留前两步的语义,但把"改动"做成**就地生效**:
 * 改一个属性只重设该属性,不重建整棵树。原实现的"每改一个字符就整棵重建"
 * 是布局预览卡顿的直接来源之一。
 *
 * ## 高亮实现
 *
 * 用 [GradientDrawable] 描边,与原实现一致。注意要**保存原始背景**并在
 * 取消选中时还原,否则连着点几个控件之后所有控件都带着描边。
 */
class LayoutEditor(
    private val context: Context,
    private val session: LayoutSession
) {

    /** 每个被改过背景的 View 的原始背景,取消选中时还原。 */
    private val originalBackgrounds = HashMap<View, android.graphics.drawable.Drawable?>()

    /** 高亮描边宽度(px)。 */
    private val strokeWidth = dp(2)

    /** 选中某个节点并高亮。传 null 清除高亮。 */
    fun select(node: LayoutNode?) {
        clearHighlight()
        session.select(node)
        val view = node?.let { session.viewOf(it) } ?: return
        originalBackgrounds[view] = view.background
        view.background = highlightDrawable()
    }

    /** 清除所有高亮,还原原始背景。 */
    fun clearHighlight() {
        for ((view, bg) in originalBackgrounds) {
            view.background = bg
        }
        originalBackgrounds.clear()
    }

    /**
     * 点击命中测试:从根开始找被点中的最深节点。
     *
     * 原实现依赖 `method.onTouch` 里对每个 View 装监听。这里改成在根 View 上
     * 装一个总监听 + 命中测试 —— 避免给几十个 View 各装一个监听,
     * 也避免重建后监听丢失。
     */
    fun findNodeAt(rootView: View, x: Float, y: Float): LayoutNode? {
        return hitTest(rootView, x, y)
    }

    /**
     * 命中测试:找出坐标 (x, y) 处最深的那一层控件。
     *
     * 用 [View.getHitRect] 判断,而不是自己算 `x - child.left` ——
     * 后者漏掉了 translation / rotation 与父容器的滚动偏移,在滚动过的容器里
     * 会选错控件。getHitRect 给出的是"该 View 在**父坐标系**里占据的矩形",
     * 只需要把点击点换算到父坐标系即可,语义清晰也不易错。
     *
     * 递归顺序是"后加的先测",与绘制顺序一致:叠在上面的控件优先命中。
     */
    private fun hitTest(view: View, x: Float, y: Float): LayoutNode? {
        if (view.visibility != View.VISIBLE) return null

        if (view is ViewGroup) {
            val rect = android.graphics.Rect()
            // child 在父坐标系中的位置
            for (i in view.childCount - 1 downTo 0) {
                val child = view.getChildAt(i)
                child.getHitRect(rect)
                // 传入的 x/y 是相对 view(父)的,rect 也是父坐标系 —— 直接比较
                if (rect.contains(x.toInt(), y.toInt())) {
                    // 递归到子 View 时,把坐标换算成相对子 View 的
                    val cx = x - rect.left + child.scrollX
                    val cy = y - rect.top + child.scrollY
                    hitTest(child, cx, cy)?.let { return it }
                }
            }
        }
        return session.nodeViewsReverse(view)
    }

    /// ---- 属性编辑 ----

    /**
     * 读取某个节点的属性,返回可展示的字符串。
     *
     * 属性不存在时返回 null —— 界面据此显示"未设置",而不是空串。
     */
    fun getAttribute(node: LayoutNode, key: String): String? =
        node.attributes[key]?.toString()

    /**
     * 设置属性。
     *
     * 会同时更新数据模型与已渲染的 View。**不重建整棵树** ——
     * 这是与原实现的主要差异,也是布局预览不再卡顿的关键。
     *
     * @return 是否成功应用(未知属性返回 false,但仍会写入模型)
     */
    fun setAttribute(node: LayoutNode, key: String, value: String?): Boolean {
        session.setAttribute(node, key, value)
        val view = session.viewOf(node) ?: return false
        return AttributeApplier(context).apply(view, key, value)
    }

    /// ---- 结构编辑 ----

    /** 在选中节点下追加子控件;返回新树。 */
    fun addChild(parent: LayoutNode, className: String): LayoutNode {
        val child = LayoutNode(
            className,
            mapOf(
                "layout_width" to "wrap_content",
                "layout_height" to "wrap_content"
            )
        )
        return session.addChild(parent, child)
    }

    /** 删除选中节点。根节点不可删。 */
    fun deleteNode(node: LayoutNode): Boolean = session.remove(node)

    /** 取父节点(供"父控件"跳转)。 */
    fun parentOf(node: LayoutNode): LayoutNode? = session.parentOf(node)?.first

    /** 取子节点列表(供"子控件"选择)。 */
    fun childrenOf(node: LayoutNode): List<LayoutNode> = node.children

    /// ---- 视觉 ----

    private fun highlightDrawable(): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setStroke(strokeWidth, accentColor())
        cornerRadius = dp(4).toFloat()
    }

    /**
     * 取主题主色。
     *
     * 用 `resolveAttribute` 而不是 `MaterialColors.getColor`:后者的重载在不同
     * material 版本间不一致,反射/静态调用都容易踩到"参数不匹配"。
     * 取不到时退回一个醒目但不刺眼的蓝,保证高亮始终可见。
     */
    private fun accentColor(): Int {
        // 按**名字**查属性 id,而不是直接引用某个库的 R.attr.colorPrimary:
        // 该属性在 appcompat / material / 应用自身的 R 类里都可能存在,
        // 写死某一个在依赖变动后会编译失败(实际踩过)。
        val attrId = context.resources.getIdentifier(
            "colorPrimary", "attr", context.packageName
        )
        if (attrId == 0) return 0xFF3F51B5.toInt()

        val tv = android.util.TypedValue()
        val resolved = context.theme.resolveAttribute(attrId, tv, true)
        if (!resolved) return 0xFF3F51B5.toInt()
        if (tv.type >= android.util.TypedValue.TYPE_FIRST_COLOR_INT &&
            tv.type <= android.util.TypedValue.TYPE_LAST_COLOR_INT
        ) {
            return tv.data
        }
        return if (tv.resourceId != 0) {
            androidx.core.content.res.ResourcesCompat.getColor(
                context.resources, tv.resourceId, context.theme
            )
        } else {
            0xFF3F51B5.toInt()
        }
    }

    private fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).toInt()
}
