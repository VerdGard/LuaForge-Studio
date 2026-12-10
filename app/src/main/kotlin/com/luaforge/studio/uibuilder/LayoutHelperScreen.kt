package com.luaforge.studio.uibuilder

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.AppCompatTextView
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.appbar.MaterialToolbar

/**
 * 布局助手的外壳界面。
 *
 * ## 结构必须与原来的 Lua 版本逐项对齐
 *
 * 原 `assets/layouthelper/layouthelper.lua` 定义的是:
 *
 * ```lua
 * CoordinatorLayout           layout_width/height = match_parent
 *   ├ AppBarLayout            fitsSystemWindows = true
 *   │   └ MaterialToolbar     backgroundColor = Colors.colorBackground
 *   │                         title = "布局助手"
 *   │                         layout_height = actionBarSize() + dp(8)
 *   └ LinearLayoutCompat      orientation = vertical
 *                             layout_margin = "18dp"
 *                             layout_behavior = appbar_scrolling_view_behavior
 * ```
 *
 * 这不是"随便搭一个能显示的外壳"就行 —— 工具栏高度、背景色、内容区边距
 * 任何一处不同,用户看到的界面就和原来不一样。所以这里逐项复刻,
 * 包括 `actionBarSize() + 8dp` 这个看起来奇怪但真实存在的尺寸计算。
 *
 * ## 为什么不直接用 UIBuilder 渲染这个外壳
 *
 * 外壳是助手自己的界面,不是用户的布局。用 [LayoutRenderer] 去渲染它反而
 * 多绕一层(还要依赖 `layout_behavior` 这类尚未移植的属性)。这里直接构造,
 * 尺寸与颜色与 Lua 版本一一对应,更容易核对。
 */
class LayoutHelperScreen(private val context: Context) {

    /**
     * 渲染用户布局的容器(id = `root`)。
     *
     * 与 Lua 版一致:垂直 `LinearLayoutCompat`,整体留 18dp 边距。
     * 边距加在**容器自身的 LayoutParams** 上,而不是给内部 View 加 padding ——
     * 后者会让用户的背景色画不到边缘,与原版视觉不一致。
     */
    val rootContainer: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = CoordinatorLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ).apply {
            val m = dp(18)
            setMargins(m, m, m, m)
            // 原版用 layout_behavior = appbar_scrolling_view_behavior,
            // 让内容自动排在 AppBar 下方并随其滚动。这里用
            // AppBarLayout.ScrollingViewBehavior 达到同样效果。
            behavior = AppBarLayout.ScrollingViewBehavior()
        }
    }

    /**
     * 工具栏。
     *
     * 高度取 `actionBarSize + 8dp`:原版就是这么算的,少这 8dp 会让标题
     * 显得拥挤、与原界面有肉眼可见的差异。
     */
    val toolbar: MaterialToolbar = MaterialToolbar(context).apply {
        layoutParams = AppBarLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            actionBarSize() + dp(8)
        ).apply {
            // layout_scrollFlags = 3 → scroll | enterAlways
            scrollFlags = AppBarLayout.LayoutParams.SCROLL_FLAG_SCROLL or
                AppBarLayout.LayoutParams.SCROLL_FLAG_ENTER_ALWAYS
        }
        // 原版 backgroundColor = Colors.colorBackground(取主题属性)
        setBackgroundColor(themeColor("colorBackground", 0xFFFFFFFF.toInt()))
        title = "布局助手"
    }

    private val appBar: AppBarLayout = AppBarLayout(context).apply {
        fitsSystemWindows = true
        layoutParams = CoordinatorLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        addView(toolbar)
    }

    /** 根视图(CoordinatorLayout,与 Lua 版一致)。 */
    private val page: CoordinatorLayout = CoordinatorLayout(context).apply {
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        addView(appBar)
        addView(rootContainer)
    }

    /** 供 Activity 使用的内容视图。 */
    fun contentView(): View = page

    /**
     * 把渲染出的布局挂到容器里。
     *
     * 替换而非追加:助手每次编辑后都要显示最新的布局,
     * 旧内容必须清掉,否则会层层堆叠。
     */
    fun setRenderedLayout(view: View?) {
        rootContainer.removeAllViews()
        if (view == null) {
            rootContainer.addView(buildErrorHint())
            return
        }
        // 用户的根控件吃满容器 —— 原版 loadlayout2 也是把它 addView 进 root,
        // 未额外指定布局参数时由容器决定。
        rootContainer.addView(
            view,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
    }

    /** 布局渲染失败时的占位提示,避免用户面对一片空白。 */
    private fun buildErrorHint(): TextView = AppCompatTextView(context).apply {
        text = "布局为空或无法渲染"
        gravity = Gravity.CENTER
        textSize = 14f
        setPadding(dp(16), dp(32), dp(16), dp(32))
        setTextColor(themeColor("colorOnBackground", 0xFF888888.toInt()))
    }

    /**
     * 在工具栏上加一个文字按钮。
     *
     * 不用 menu XML:助手只有一个「保存」动作,为它建一个资源文件不划算,
     * 也避免菜单 id 与其它界面冲突。
     *
     * 颜色取主题的 `colorOnPrimary`/`colorOnSurface`,与原版工具栏前景一致 ——
     * 写死白色在浅色主题下会看不见。
     */
    fun showToolbarAction(label: String, onClick: () -> Unit) {
        val action = AppCompatTextView(context).apply {
            text = label
            textSize = 15f
            setPadding(dp(16), dp(8), dp(16), dp(8))
            setTextColor(themeColor("colorOnSurface", 0xFF000000.toInt()))
            isClickable = true
            setOnClickListener { onClick() }
        }
        toolbar.addView(action)
    }

    /**
     * 显示一个简单的列表选择面板。
     *
     * 用自绘 PopupWindow 而不是 AlertDialog / BottomSheetDialog:
     * 助手运行在 IDE 进程里,但它的主题链未必带 AppCompat/Material 的
     * 全部属性(运行界面 LuaActivity 甚至没指定主题)。自绘窗口只依赖
     * 代码构建,不加载任何 XML,主题缺失也不会崩。
     */
    fun showListSheet(
        title: String,
        items: List<String>,
        onPick: (Int) -> Unit
    ) {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(themeColor("colorSurface", 0xFFFFFFFF.toInt()))
                setStroke(dp(1), 0x22000000)
            }
            elevation = dp(6).toFloat()
            setPadding(0, dp(8), 0, dp(8))
        }

        container.addView(AppCompatTextView(context).apply {
            text = title
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(20), dp(12), dp(20), dp(8))
            setTextColor(themeColor("colorPrimary", 0xFF6750A4.toInt()))
        })

        val popup = android.widget.PopupWindow(
            container,
            dp(280),
            ViewGroup.LayoutParams.WRAP_CONTENT,
            true
        ).apply {
            isOutsideTouchable = true
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0))
        }

        if (items.isEmpty()) {
            container.addView(AppCompatTextView(context).apply {
                text = "(无可选项)"
                textSize = 14f
                setPadding(dp(20), dp(10), dp(20), dp(10))
                setTextColor(themeColor("colorOnSurface", 0xFF666666.toInt()))
            })
        }

        items.forEachIndexed { index, label ->
            container.addView(AppCompatTextView(context).apply {
                text = label
                textSize = 14f
                setPadding(dp(20), dp(12), dp(20), dp(12))
                setTextColor(themeColor("colorOnSurface", 0xFF202124.toInt()))
                isClickable = true
                setOnClickListener {
                    popup.dismiss()
                    onPick(index)
                }
            })
        }

        // 居中弹出,避免依赖锚点视图
        popup.showAtLocation(page, Gravity.CENTER, 0, 0)
    }

    /**
     * 从主题解析颜色属性,失败时返回兜底值。
     *
     * 按**名字**查找而不是引用某个库的 `R.attr`:该属性在 appcompat /
     * material / 应用自身的 R 类里都可能存在,写死某一个会在依赖变动后编译失败。
     */
    private fun themeColor(name: String, fallback: Int): Int {
        val attrId = context.resources.getIdentifier(name, "attr", context.packageName)
        if (attrId == 0) return fallback
        val tv = TypedValue()
        if (!context.theme.resolveAttribute(attrId, tv, true)) return fallback
        if (tv.type >= TypedValue.TYPE_FIRST_COLOR_INT && tv.type <= TypedValue.TYPE_LAST_COLOR_INT) {
            return tv.data
        }
        return if (tv.resourceId != 0) {
            androidx.core.content.res.ResourcesCompat.getColor(
                context.resources, tv.resourceId, context.theme
            )
        } else {
            fallback
        }
    }

    /**
     * 取系统的 actionBarSize,失败时退回 56dp。
     *
     * 与 Lua 版 `Luadiv.actionBarSize()` 的取法一致:解析 `?attr/actionBarSize`。
     */
    private fun actionBarSize(): Int {
        val attrId = context.resources.getIdentifier(
            "actionBarSize", "attr", "android"
        )
        if (attrId != 0) {
            val tv = TypedValue()
            if (context.theme.resolveAttribute(attrId, tv, true)) {
                return when {
                    tv.type == TypedValue.TYPE_DIMENSION ->
                        TypedValue.complexToDimensionPixelSize(tv.data, context.resources.displayMetrics)
                    tv.type >= TypedValue.TYPE_FIRST_INT && tv.type <= TypedValue.TYPE_LAST_INT ->
                        tv.data
                    else -> dp(56)
                }
            }
        }
        return dp(56)
    }

    private fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).toInt()

    companion object {
        /**
         * 让内容避开系统栏。
         *
         * 与原 Lua 版的 `Luadiv.applyEdgeToEdgePreference(window, true)` 对应。
         */
        fun applyEdgeToEdge(view: View) {
            ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
                val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
        }
    }
}
