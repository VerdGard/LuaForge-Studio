package com.luaforge.studio.uibuilder

/**
 * 布局节点:一棵从 `.aly` / Lua 表解析出来的界面树。
 *
 * ## 为什么需要中间表示
 *
 * 原实现是"Lua 表 → 直接反射创建 View"一步到位。搬到 Kotlin 后如果也这么做,
 * 解析与渲染就绑死了:既不能单独测试解析结果,也无法在渲染前做校验
 * (例如"这个控件类不存在")。
 *
 * 拆出这层中间表示之后:
 * - 解析可以单测(输入文本 → 断点树结构);
 * - 渲染前就能报出"未知控件/未知属性",而不是等反射失败;
 * - 布局助手做"添加控件"时可以直接操作树,不必重新拼字符串。
 *
 * ## 与 Lua 表的对应关系
 *
 * `.aly` / `loadlayout` 的布局表是"数组第 1 项是类名,其余键是属性/子节点":
 *
 * ```lua
 * { LinearLayout, orientation = "vertical",
 *   { TextView, text = "hi" },
 *   { Button, text = "ok" } }
 * ```
 *
 * 对应到这里就是 [className] + [attributes] + [children]。
 */
data class LayoutNode(
    /** 控件类名(短名如 `TextView`,或全限定名 `android.widget.TextView`)。 */
    val className: String,

    /**
     * 属性表。键保留原始写法(`text`、`layout_width`、`marginTop` 等),
     * 归一化与解析交给渲染阶段 —— 这样解析器的职责单一,且错误信息能引用
     * 用户实际写的那个键名。
     */
    val attributes: Map<String, Any?> = emptyMap(),

    /** 子节点。仅对 ViewGroup 有意义,但解析阶段不区分。 */
    val children: List<LayoutNode> = emptyList()
) {
    /** 供错误信息与调试用的简短描述。 */
    fun describe(): String = buildString {
        append(className)
        if (attributes.isNotEmpty()) {
            append("(")
            append(attributes.keys.take(4).joinToString(", "))
            if (attributes.size > 4) append(", ...")
            append(")")
        }
        if (children.isNotEmpty()) {
            append(" ×").append(children.size)
        }
    }
}
