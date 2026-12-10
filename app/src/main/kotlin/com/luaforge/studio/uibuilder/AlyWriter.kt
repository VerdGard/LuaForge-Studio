package com.luaforge.studio.uibuilder

/**
 * 把 [LayoutNode] 序列化回 `.aly` 文本。
 *
 * ## 为什么要能写回去
 *
 * 布局助手编辑完要把结果交回编辑器(`layout_result`)。原实现是
 * `method.dumplayout`,输出的格式必须能被 `.aly` 加载链重新读进来 ——
 * 写错一个引号或分号,用户保存后布局就打不开了。
 *
 * ## 格式与 `dumplayout` 对齐
 *
 * ```lua
 * {
 *   LinearLayout;
 *   orientation = "vertical";
 *   {
 *     TextView;
 *     text = "hi";
 *   };
 * };
 * ```
 *
 * 几个容易出错的细节:
 * - 类名后是 `;` 而不是 `,`(Lua 里两者都合法,但保持与原输出一致);
 * - 字符串里的引号/换行要用 `[==[ ]==]` 包裹,否则会破坏语法;
 * - 数字直接输出,布尔输出 `true`/`false`。
 */
object AlyWriter {

    /** 序列化整棵树。 */
    fun write(node: LayoutNode): String {
        val sb = StringBuilder()
        writeNode(sb, node, indent = "", isRoot = true)
        return sb.toString()
    }

    private fun writeNode(sb: StringBuilder, node: LayoutNode, indent: String, isRoot: Boolean) {
        // 根节点不缩进(与原 dumplayout 一致)
        val current = if (isRoot) "" else indent
        val next = "$current  "

        sb.append(current).append("{\n")
        sb.append(next).append(node.className).append(";\n")

        // 属性
        for ((key, value) in node.attributes) {
            if (!isValidKey(key)) continue
            sb.append(next).append(key).append(" = ")
            sb.append(formatValue(value))
            sb.append(";\n")
        }

        // 子节点
        for (child in node.children) {
            writeNode(sb, child, next, isRoot = false)
        }

        sb.append(current).append("};\n")
    }

    /** 键名必须是合法的 Lua 标识符,否则写回去会语法错误。 */
    private fun isValidKey(key: String): Boolean {
        if (key.isEmpty()) return false
        if (!key[0].isLetter() && key[0] != '_') return false
        return key.all { it.isLetterOrDigit() || it == '_' }
    }

    /** 把一个属性值格式化成 Lua 字面量。 */
    private fun formatValue(value: Any?): String = when (value) {
        null -> "nil"
        is Boolean -> value.toString()
        is String -> formatString(value)
        is Number -> formatNumber(value)
        else -> formatString(value.toString())
    }

    /**
     * 字符串字面量。
     *
     * 含引号、换行、回车时用长括号 `[==[ ]==]`,避免逐个转义出错。
     * 若内容本身含 `]==]`(极罕见),退回逐字符转义。
     */
    private fun formatString(s: String): String {
        val needsLongBracket = s.contains('"') || s.contains('\'') ||
            s.contains('\n') || s.contains('\r')

        if (!needsLongBracket) {
            return "\"$s\""
        }
        if (!s.contains("]==]")) {
            return "[==[$s]==]"
        }
        // 极端情况:内容里有 ]==],逐字符转义
        val escaped = buildString {
            for (c in s) {
                when (c) {
                    '"' -> append("\\\"")
                    '\\' -> append("\\\\")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> append(c)
                }
            }
        }
        return "\"$escaped\""
    }

    /** 数字:Lua 不区分 int/float,但去掉多余的 `.0` 更贴近手写习惯。 */
    private fun formatNumber(n: Number): String {
        val d = n.toDouble()
        return if (d == d.toLong().toDouble()) {
            d.toLong().toString()
        } else {
            d.toString()
        }
    }
}
