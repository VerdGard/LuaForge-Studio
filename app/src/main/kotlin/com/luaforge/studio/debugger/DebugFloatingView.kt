package com.luaforge.studio.debugger

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.widget.AppCompatTextView
import com.google.android.material.card.MaterialCardView

/**
 * 调试浮窗外壳:可拖动的胶囊 + 点击弹菜单。
 *
 * ## 与原 `debugger.lua` 的关系
 *
 * 保留原实现的全部关键行为:
 * - 挂到运行界面的 **DecorView** 上,而不是系统级悬浮窗 ——
 *   后者独立于界面生命周期,返回编辑器后仍会残留,还会浮在其它应用之上;
 * - 胶囊尺寸/圆角/内边距与原实现一致(12sp 字体、14dp 圆角、14dp/6dp 内边距);
 * - 拖动改变位置,点击弹菜单。
 *
 * ## 为什么改成 Kotlin
 *
 * 原实现每一处样式都要 `pcall(function() x:setY(...) end)` —— luajava 的属性
 * 赋值在既无 setter 又无同名字段时会抛 "not a field",所以到处包 pcall。
 * 这在 Kotlin 里直接调用强类型 API 即可,不必再靠 pcall 兜底。
 */
class DebugFloatingView(private val context: Context) {

    /** 胶囊卡片。 */
    val card: MaterialCardView = MaterialCardView(context).apply {
        radius = dp(14f)
        cardElevation = dp(4f)
        strokeWidth = 0
    }

    /** 显示当前状态文字(INFO / ERROR 等)。 */
    val label: TextView = AppCompatTextView(context).apply {
        setPadding(dp(14f).toInt(), dp(6f).toInt(), dp(14f).toInt(), dp(6f).toInt())
        textSize = 12f
        isSingleLine = true
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        setBackgroundColor(Color.TRANSPARENT)
    }

    private lateinit var decorView: FrameLayout

    private var layoutParams: FrameLayout.LayoutParams = FrameLayout.LayoutParams(
        FrameLayout.LayoutParams.WRAP_CONTENT,
        FrameLayout.LayoutParams.WRAP_CONTENT
    )

    /** 供宿主(Activity)移除浮窗时使用。 */
    var attached: Boolean = false
        private set

    init {
        card.addView(label)
        card.setOnClickListener { onCardClick?.invoke(card) }
        card.setOnTouchListener(DragHandler())
    }

    /** 点击回调(由 [DebugWindow] 接上弹菜单)。 */
    var onCardClick: ((View) -> Unit)? = null

    /**
     * 把浮窗挂到当前界面的 DecorView。
     *
     * 用 DecorView 而不是 WindowManager 的理由见类注释:浮窗应当随界面隐藏、
     * 随界面销毁 —— 它属于运行界面的一部分。
     */
    fun attach(activity: android.app.Activity, x: Int = 0, y: Int = 0) {
        val decor = activity.window.decorView as? FrameLayout ?: return
        decorView = decor
        layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            leftMargin = x
            topMargin = y
        }
        if (card.parent != null) {
            (card.parent as? FrameLayout)?.removeView(card)
        }
        decor.addView(card, layoutParams)
        attached = true
    }

    /** 从界面上移除。幂等:重复调用不会抛异常。 */
    fun detach() {
        if (!attached) return
        try {
            (card.parent as? FrameLayout)?.removeView(card)
        } catch (e: Throwable) {
            // 界面已销毁时移除会失败,忽略即可
        }
        attached = false
    }

    /** 设置显示文字与配色。 */
    fun setState(text: String, background: Int) {
        label.text = text
        card.setCardBackgroundColor(background)
    }

    /** 设置错误态(红色)与普通态。 */
    fun setErrorMode(isError: Boolean) {
        setState(
            label.text.toString(),
            if (isError) PILL_COLOR_ERROR else primaryColor()
        )
    }

    /**
     * 拖动处理。
     *
     * 只处理 ACTION_DOWN / ACTION_MOVE,其余交给父容器 —— 这样点击事件
     * 仍能正常派发(靠 [View.performClick] 手动触发,因为一旦在
     * onTouch 里 return true,View 自身的点击判定就不会执行了)。
     */
    private inner class DragHandler : View.OnTouchListener {
        private var startX = 0f
        private var startY = 0f
        private var originX = 0
        private var originY = 0
        private var dragging = false

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouch(v: View, event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.rawX
                    startY = event.rawY
                    originX = layoutParams.leftMargin
                    originY = layoutParams.topMargin
                    dragging = false
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - startX
                    val dy = event.rawY - startY
                    // 超过阈值才算拖动,避免手指微抖被当成拖拽
                    if (!dragging && (kotlin.math.abs(dx) > 8f || kotlin.math.abs(dy) > 8f)) {
                        dragging = true
                    }
                    if (dragging) {
                        layoutParams.leftMargin = originX + dx.toInt()
                        layoutParams.topMargin = originY + dy.toInt()
                        card.layoutParams = layoutParams
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragging) {
                        // 没移动就当作点击
                        v.performClick()
                    }
                    return true
                }
            }
            return false
        }
    }

    private fun primaryColor(): Int {
        val tv = android.util.TypedValue()
        val id = context.resources.getIdentifier("colorPrimary", "attr", context.packageName)
        if (id != 0 && context.theme.resolveAttribute(id, tv, true) &&
            tv.type >= android.util.TypedValue.TYPE_FIRST_COLOR_INT &&
            tv.type <= android.util.TypedValue.TYPE_LAST_COLOR_INT
        ) {
            return tv.data
        }
        return DEFAULT_PRIMARY
    }

    private fun dp(v: Float): Float = v * context.resources.displayMetrics.density

    companion object {
        /** 错误态胶囊色(与原实现一致)。 */
        const val PILL_COLOR_ERROR = 0xFFAA3437.toInt()

        /** 取不到主题主色时的兜底。 */
        const val DEFAULT_PRIMARY = 0xFF6750A4.toInt()

        /** 圆角(与原实现的 CORNER_RADIUS_DP 一致)。 */
        const val CORNER_RADIUS_DP = 14
    }
}
