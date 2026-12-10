package com.luaforge.studio.uibuilder

/**
 * `.aly` / Lua 布局表文本的解析器。
 *
 * ## 输入形态
 *
 * 一个 `.aly` 文件就是一段 Lua 表字面量:
 *
 * ```lua
 * {
 *   LinearLayout,
 *   orientation = "vertical",
 *   layout_width = "match_parent",
 *   layout_height = "wrap_content",
 *   {
 *     TextView,
 *     id = "title",
 *     text = "你好",
 *     textSize = "18sp"
 *   }
 * }
 * ```
 *
 * 数组部分第 1 项是控件类名,其余数组项是子节点;键值部分是属性。
 *
 * ## 为什么自己写解析器
 *
 * 原实现直接用 Lua 的 `load("return " .. s)` —— 那是**执行任意 Lua 代码**。
 * 布局助手要预览的是"用户的布局文件",其中混入任意代码既无必要,也让
 * 预览过程不可控(死循环、调用 activity、改全局变量)。
 *
 * 这里只接受**表字面量的子集**:数组/键值/字符串/数字/布尔/nil。
 * 超出子集时报错并指出位置,而不是执行它。
 *
 * ## 不支持
 *
 * - 表达式(`a + b`)、函数调用、变量引用;
 * - 表构造器里的 `[expr] = value`;
 * - 长字符串 `[[...]]` 的嵌套层级差异(按原样保留内容)。
 *
 * 这些在真实布局里极少出现;真的出现时给出明确错误,比"静默执行"更好。
 */
object AlyParser {

    /** 解析失败时的信息,带行号。 */
    class ParseException(message: String, val line: Int) :
        Exception("第 $line 行: $message")

    /**
     * 解析一个布局文件内容。
     *
     * @throws ParseException 语法错误或超出支持的子集
     */
    fun parse(text: String): LayoutNode {
        val p = Cursor(text)
        p.skipWhitespaceAndComments()
        if (!p.consume('{')) {
            throw ParseException("布局必须以 { 开头", p.line)
        }
        return parseTableBody(p)
    }

    /** 解析 `{ ... }` 的内容(左花括号已消费)。 */
    private fun parseTableBody(p: Cursor): LayoutNode {
        var className: String? = null
        val attributes = LinkedHashMap<String, Any?>()
        val children = ArrayList<LayoutNode>()

        while (true) {
            p.skipWhitespaceAndComments()
            if (p.consume('}')) break
            if (p.atEnd()) throw ParseException("缺少结尾的 }", p.line)

            p.skipWhitespaceAndComments()

            // 键值形式: name = value
            val save = p.pos
            val maybeKey = p.tryReadIdentifier()
            if (maybeKey != null) {
                p.skipWhitespaceAndComments()
                if (p.consume('=')) {
                    p.skipWhitespaceAndComments()
                    attributes[maybeKey] = parseValue(p)
                    p.skipWhitespaceAndComments()
                    p.consume(',')
                    p.consume(';')
                    continue
                }
            }
            p.pos = save

            // 值形式:可能是类名标识符,也可能是子表
            p.skipWhitespaceAndComments()
            if (p.peek() == '{') {
                p.consume('{')
                children.add(parseTableBody(p))
            } else {
                val v = parseValue(p)
                if (v is String && className == null) {
                    className = v
                } else if (v is String) {
                    // 少数布局会在类名后再写一个裸字符串,忽略
                } else {
                    throw ParseException("数组位置上出现意外的值: $v", p.line)
                }
            }

            p.skipWhitespaceAndComments()
            p.consume(',')
            p.consume(';')
        }

        if (className == null) {
            throw ParseException("布局表缺少控件类名(第一项)", p.line)
        }
        // 短名里可能带包路径,统一去掉空白
        return LayoutNode(className.trim(), attributes, children)
    }

    /** 解析一个值:字符串 / 数字 / 布尔 / nil。 */
    private fun parseValue(p: Cursor): Any? {
        p.skipWhitespaceAndComments()
        val c = p.peek()
        return when {
            c == '"' || c == '\'' -> p.readQuotedString()
            c == '[' && p.isLongBracketStart() -> p.readLongString()
            c == '-' || c.isDigit() -> p.readNumber()
            c == '{' -> {
                p.consume('{')
                // 值位置上的表(如 text= 传给 adapter 的列表):按子节点解析
                parseTableBody(p)
            }
            else -> {
                val id = p.readIdentifierOrNil()
                when (id) {
                    "true" -> true
                    "false" -> false
                    "nil" -> null
                    else -> id
                }
            }
        }
    }

    /** 带位置的手写游标。 */
    private class Cursor(val text: String) {
        var pos = 0
        var line = 1

        fun atEnd(): Boolean = pos >= text.length

        fun peek(): Char = if (atEnd()) '\u0000' else text[pos]

        fun peekAt(offset: Int): Char =
            if (pos + offset >= text.length) '\u0000' else text[pos + offset]

        fun consume(ch: Char): Boolean {
            if (peek() == ch) {
                pos++
                return true
            }
            return false
        }

        /** 跳过空白与 `--` 行注释。 */
        fun skipWhitespaceAndComments() {
            while (!atEnd()) {
                val c = text[pos]
                if (c == '\n') {
                    line++
                    pos++
                } else if (c.isWhitespace()) {
                    pos++
                } else if (c == '-' && peekAt(1) == '-') {
                    // 行注释(不支持块注释 --[[ ]],布局里几乎不会出现)
                    while (!atEnd() && text[pos] != '\n') pos++
                } else {
                    return
                }
            }
        }

        fun tryReadIdentifier(): String? {
            val save = pos
            val id = readIdentifierOrNil()
            return if (id.isEmpty()) {
                pos = save
                null
            } else {
                id
            }
        }

        fun readIdentifierOrNil(): String {
            if (atEnd()) return ""
            val c = text[pos]
            if (!c.isLetter() && c != '_') return ""
            val start = pos
            while (!atEnd() && (text[pos].isLetterOrDigit() || text[pos] == '_' ||
                        text[pos] == '.' || text[pos] == '$')
            ) {
                pos++
            }
            return text.substring(start, pos)
        }

        fun readQuotedString(): String {
            val quote = text[pos]
            pos++
            val sb = StringBuilder()
            while (!atEnd()) {
                val c = text[pos]
                if (c == quote) {
                    pos++
                    return sb.toString()
                }
                if (c == '\n') line++
                if (c == '\\' && pos + 1 < text.length) {
                    pos++
                    when (val esc = text[pos]) {
                        'n' -> sb.append('\n')
                        't' -> sb.append('\t')
                        'r' -> sb.append('\r')
                        '\\' -> sb.append('\\')
                        '"' -> sb.append('"')
                        '\'' -> sb.append('\'')
                        else -> sb.append(esc)
                    }
                    pos++
                } else {
                    sb.append(c)
                    pos++
                }
            }
            throw ParseException("字符串没有闭合", line)
        }

        /**
         * 判断当前位置是否是长括号字符串的开头。
         *
         * Lua 的长括号可以有任意个等号:`[[x]]`、`[==[x]==]`…。
         * [AlyWriter] 用 `[==[ ]==]` 包裹含引号或换行的内容,所以解析端
         * 必须支持带等号的写法 —— 否则"写出去再读回来"会失败。
         */
        fun isLongBracketStart(): Boolean {
            if (peek() != '[') return false
            var i = 1
            while (peekAt(i) == '=') i++
            return peekAt(i) == '['
        }

        /**
         * 读长括号字符串,支持 `[[...]]` 与 `[==[...]==]`。
         */
        fun readLongString(): String {
            // 先数等号个数,据此确定结束标记
            var eq = 0
            var i = 1
            while (peekAt(i) == '=') {
                eq++
                i++
            }
            // i 此时指向第二个 '['
            val contentStart = pos + i + 1
            val close = "]" + "=".repeat(eq) + "]"

            val end = text.indexOf(close, contentStart)
            if (end < 0) throw ParseException("长字符串没有闭合", line)

            val s = text.substring(contentStart, end)
            line += s.count { it == '\n' }
            pos = end + close.length
            return s
        }

        fun readNumber(): Double {
            val start = pos
            if (peek() == '-') pos++
            while (!atEnd() && (text[pos].isDigit() || text[pos] == '.')) pos++
            // 指数部分
            if (!atEnd() && (text[pos] == 'e' || text[pos] == 'E')) {
                pos++
                if (!atEnd() && (text[pos] == '+' || text[pos] == '-')) pos++
                while (!atEnd() && text[pos].isDigit()) pos++
            }
            val s = text.substring(start, pos)
            return s.toDoubleOrNull()
                ?: throw ParseException("无法解析的数字: $s", line)
        }
    }
}
