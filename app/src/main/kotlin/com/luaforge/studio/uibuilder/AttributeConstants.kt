package com.luaforge.studio.uibuilder

/**
 * 属性名 → 常量值的映射表。
 *
 * ## 为什么必须有这一层
 *
 * 布局里写 `orientation = "vertical"`、`gravity = "center|bottom"`、
 * `scaleType = "fitCenter"`,这些都是**字符串 → 整型常量**的转换。
 * 只靠反射是做不到的:`LinearLayout.setOrientation(int)` 需要一个 int,
 * 传进去的 `"vertical"` 既不是 int 也无法被 `toIntOrNull` 解析。
 *
 * 缺了这层映射,`orientation` 之类的属性会静默失败(只记一条告警),
 * 于是所有子控件都按默认方向排列 —— 用户看到的就是"布局完全混乱"。
 *
 * ## 表从哪来
 *
 * 逐项照抄 `assets/layouthelper/loadlayout2.lua` 里的 `gravityConstants`、
 * `viewConstants` 等表。数值必须与原版完全一致,否则同一个 `.aly` 在
 * 预览与构建产物里会渲染成两种样子。
 */
object AttributeConstants {

    /**
     * `gravity` / `layout_gravity` 的取值。
     *
     * 数值取自 `android.view.Gravity` 的公开常量。
     */
    val GRAVITY: Map<String, Int> = mapOf(
        "axis_clip" to 8,
        "axis_pull_after" to 4,
        "axis_pull_before" to 2,
        "axis_specified" to 1,
        "axis_x_shift" to 0,
        "axis_y_shift" to 4,
        "bottom" to 80,
        "center" to 17,
        "center_horizontal" to 1,
        "center_vertical" to 16,
        "clip_horizontal" to 8,
        "clip_vertical" to 128,
        "display_clip_horizontal" to 16777216,
        "display_clip_vertical" to 268435456,
        "fill" to 119,
        "fill_horizontal" to 7,
        "fill_vertical" to 112,
        "horizontal_gravity_mask" to 7,
        "left" to 3,
        "no_gravity" to 0,
        "relative_horizontal_gravity_mask" to 8388615,
        "relative_layout_direction" to 8388608,
        "right" to 5,
        "start" to 8388611,
        "top" to 48,
        "vertical_gravity_mask" to 112,
        "end" to 8388613
    )

    /** `orientation` 的取值。 */
    val ORIENTATION: Map<String, Int> = mapOf(
        "horizontal" to 0,
        "vertical" to 1
    )

    /** `ImageView.scaleType` 的取值(按 `ScaleType` 枚举序)。 */
    val SCALE_TYPE: Map<String, Int> = mapOf(
        "matrix" to 0,
        "fitXY" to 1,
        "fitStart" to 2,
        "fitCenter" to 3,
        "fitEnd" to 4,
        "center" to 5,
        "centerCrop" to 6,
        "centerInside" to 7
    )

    /** `visibility` 的取值。 */
    val VISIBILITY: Map<String, Int> = mapOf(
        "visible" to 0,
        "invisible" to 4,
        "gone" to 8
    )

    /** `importantForAccessibility` 的取值。 */
    val IMPORTANT_FOR_ACCESSIBILITY: Map<String, Int> = mapOf(
        "auto" to 0,
        "yes" to 1,
        "no" to 2
    )

    /** `layerType` 的取值。 */
    val LAYER_TYPE: Map<String, Int> = mapOf(
        "none" to 0,
        "software" to 1,
        "hardware" to 2
    )

    /** `textAlignment` 的取值。 */
    val TEXT_ALIGNMENT: Map<String, Int> = mapOf(
        "inherit" to 0,
        "gravity" to 1,
        "textStart" to 2,
        "textEnd" to 3,
        "center" to 4,
        "viewStart" to 5,
        "viewEnd" to 6
    )

    /** `ellipsize`(`TextUtils.TruncateAt`)。 */
    val ELLIPSIZE: Map<String, Any> = mapOf(
        "start" to android.text.TextUtils.TruncateAt.START,
        "middle" to android.text.TextUtils.TruncateAt.MIDDLE,
        "end" to android.text.TextUtils.TruncateAt.END,
        "marquee" to android.text.TextUtils.TruncateAt.MARQUEE
    )

    /** `layoutDirection` 等通用枚举常量。 */
    val VIEW_CONSTANTS: Map<String, Int> = mapOf(
        "ltr" to 0,
        "rtl" to 1,
        "inherit" to 2,
        "locale" to 3
    )

    /** `layout_scrollFlags` 的取值(AppBarLayout)。 */
    val SCROLL_FLAGS: Map<String, Int> = mapOf(
        "noScroll" to 0,
        "scroll" to 1,
        "exitUntilCollapsed" to 2,
        "enterAlways" to 4,
        "enterAlwaysCollapsed" to 8,
        "snap" to 16,
        "snapMargins" to 32
    )

    /**
     * `layout_behavior` 的取值:行为别名 → 全限定类名。
     *
     * 这些是协调布局的 Behavior,布局里写别名即可。
     */
    val LAYOUT_BEHAVIOR: Map<String, String> = mapOf(
        "appbar_scrolling_view_behavior" to
            "com.google.android.material.appbar.AppBarLayout\$ScrollingViewBehavior",
        "bottom_sheet_behavior" to
            "com.google.android.material.bottomsheet.BottomSheetBehavior",
        "fab_transformation_scrim_behavior" to
            "com.google.android.material.transformation.FabTransformationScrimBehavior",
        "fab_transformation_sheet_behavior" to
            "com.google.android.material.transformation.FabTransformationSheetBehavior",
        "hide_bottom_view_on_scroll_behavior" to
            "com.google.android.material.behavior.HideBottomViewOnScrollBehavior"
    )

    /**
     * 按名字查常量,支持 `A|B` 位或组合与直接写数字。
     *
     * @return 解析失败返回 null(调用方记录告警并跳过该属性)
     */
    fun resolveFlags(raw: String, table: Map<String, Int>): Int? {
        raw.trim().toIntOrNull()?.let { return it }

        var result = 0
        var matched = false
        for (part in raw.split("|")) {
            val token = part.trim()
            if (token.isEmpty()) continue
            val v = token.toIntOrNull() ?: table[token]
            if (v == null) return null
            result = result or v
            matched = true
        }
        return if (matched) result else null
    }
}
