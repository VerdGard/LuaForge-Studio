package com.luaforge.studio.uibuilder

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.bottomsheet.BottomSheetDialog

/**
 * 布局助手的外壳界面(替代 `main.lua` 里用 Lua 拼的那套 UI)。
 *
 * ## 与原来的关系
 *
 * 原来的界面结构是:
 *
 * ```lua
 * CoordinatorLayout
 *   ├ AppBarLayout
 *   │   └ MaterialToolbar  (id=toolbar, title=布局助手)
 *   └ LinearLayoutCompat   (id=root, margin=18dp)   ← 用户布局渲染进这里
 * ```
 *
 * 这里用同样的层级与同样的尺寸/边距重建,**视觉一致**是硬要求。区别只在
 * 实现语言:不再需要先 loadlayout 一个 Lua 表再反射建 View。
 *
 * ## 为什么不用 Compose
 *
 * 助手内部要展示的是**用户布局解析出的传统 View 树**。塞进 Compose 得套
 * AndroidView 互操作层,反而增加一层不必要的中转与测量开销。这里直接用
 * View 体系,渲染出来就是最终形态。
 */
class LayoutHelperScreen(private val context: Context) {

    /** 渲染用户布局的容器(id=root)。 */
    val rootContainer: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        // 与 layouthelper.lua 里的 layout_margin = "18dp" 对齐
        layoutParams = ViewGroup.MarginLayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ).apply {
            val m = dp(18)
            setMargins(m, m, m, m)
        }
    }

    val toolbar: MaterialToolbar = MaterialToolbar(context).apply {
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(56)
        )
        title = "布局助手"
    }

    private val appBar: AppBarLayout = AppBarLayout(context).apply {
        fitsSystemWindows = true
        addView(toolbar)
    }

    /**
     * 整页根视图。
     *
     * 手写 CoordinatorLayout 的等价结构:AppBar 在上,内容在下。
     * 不引入 CoordinatorLayout 是因为这里不需要折叠/滚动联动 ——
     * 原布局里 `layout_behavior = "appbar_scrolling_view_behavior"` 的实际效果
     * 就是"内容在 AppBar 下方",用垂直 LinearLayout 表达更直接、更便宜。
     */
    private val page: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(appBar, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        addView(rootContainer, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            0, 1f
        ))
    }

    /** 供 Activity 使用的内容视图。 */
    fun contentView(): View = page

    /**
     * 把渲染出的布局挂到容器里。
     *
     * 替换而非追加:助手每次编辑后都是"显示最新的布局",
     * 旧内容必须清掉,否则会层层堆叠。
     */
    fun setRenderedLayout(view: View?) {
        rootContainer.removeAllViews()
        if (view == null) {
            rootContainer.addView(buildErrorHint())
            return
        }
        // 用户布局自身可能带 layout_margin,统一交给父容器接管布局参数
        view.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        rootContainer.addView(view)
    }

    /** 布局渲染失败时的占位提示,避免用户面对一片空白。 */
    private fun buildErrorHint(): TextView = AppCompatTextView(context).apply {
        text = "布局为空或无法渲染"
        gravity = Gravity.CENTER
        setPadding(dp(16), dp(32), dp(16), dp(32))
        setTextColor(0xFF888888.toInt())
    }

    private fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).toInt()

    /**
     * 显示一个简单的列表选择面板。
     *
     * 对应原来的 `MyBottomSheetDialog` + `ListView`:标题 + 若干可选条目。
     * 用 BottomSheetDialog 保持一致的下滑手势与视觉。
     */
    @SuppressLint("SetTextI18n")
    fun showListSheet(
        title: String,
        items: List<String>,
        onPick: (Int) -> Unit
    ): BottomSheetDialog {
        val dialog = BottomSheetDialog(context)
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(16), dp(8), dp(16))
        }

        container.addView(AppCompatTextView(context).apply {
            text = title
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(12))
        })

        items.forEachIndexed { index, label ->
            container.addView(AppCompatTextView(context).apply {
                text = label
                textSize = 15f
                setPadding(dp(20), dp(14), dp(20), dp(14))
                isClickable = true
                setOnClickListener {
                    dialog.dismiss()
                    onPick(index)
                }
            })
        }

        dialog.setContentView(container)
        dialog.show()
        return dialog
    }

    /**
     * 在工具栏上加一个文字按钮。
     *
     * 不用 menu XML:助手只有一个「保存」动作,为它建一个资源文件不划算,
     * 也避免菜单 id 与其它界面冲突。
     */
    fun showToolbarAction(label: String, onClick: () -> Unit) {
        val action = AppCompatTextView(context).apply {
            text = label
            textSize = 15f
            setPadding(dp(16), dp(8), dp(16), dp(8))
            isClickable = true
            setOnClickListener { onClick() }
        }
        toolbar.addView(action)
    }

    companion object {
        /** 让内容避开系统栏(与原 `applyEdgeToEdgePreference` 的意图一致)。 */
        fun applyEdgeToEdge(view: View) {
            ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
                val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
        }
    }
}
