package com.luaforge.studio.uibuilder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [AlyWriter] 的序列化。
 *
 * ## 为什么必须测
 *
 * 写出的文本要能被 [AlyParser] 重新读进来。写错一个引号或分号,
 * 用户点「保存」之后布局文件就打不开了 —— 而那时编辑器里已经替换了内容,
 * 用户的原始布局也就没了。
 *
 * 所以这里做**往返测试**:写出来再读回去,结构必须一致。
 */
class AlyWriterTest {

    @Test
    fun `最小节点往返一致`() {
        val node = LayoutNode("TextView")
        val text = AlyWriter.write(node)
        val back = AlyParser.parse(text)
        assertEquals(node.className, back.className)
    }

    @Test
    fun `带属性往返一致`() {
        val node = LayoutNode(
            "TextView",
            mapOf("id" to "title", "text" to "你好", "textSize" to "18sp")
        )
        val back = AlyParser.parse(AlyWriter.write(node))
        assertEquals("TextView", back.className)
        assertEquals("title", back.attributes["id"])
        assertEquals("你好", back.attributes["text"])
        assertEquals("18sp", back.attributes["textSize"])
    }

    @Test
    fun `嵌套子节点往返一致`() {
        val node = LayoutNode(
            "LinearLayout",
            mapOf("orientation" to "vertical"),
            listOf(
                LayoutNode("TextView", mapOf("text" to "a")),
                LayoutNode("Button", mapOf("text" to "b"))
            )
        )
        val back = AlyParser.parse(AlyWriter.write(node))
        assertEquals(2, back.children.size)
        assertEquals("a", back.children[0].attributes["text"])
        assertEquals("b", back.children[1].attributes["text"])
    }

    @Test
    fun `多层嵌套往返一致`() {
        val node = LayoutNode(
            "FrameLayout",
            emptyMap(),
            listOf(
                LayoutNode(
                    "LinearLayout",
                    emptyMap(),
                    listOf(LayoutNode("TextView", mapOf("text" to "deep")))
                )
            )
        )
        val back = AlyParser.parse(AlyWriter.write(node))
        assertEquals("deep", back.children[0].children[0].attributes["text"])
    }

    @Test
    fun `含引号的字符串能安全往返`() {
        // 引号是最容易破坏语法的字符,必须用长括号包裹
        val node = LayoutNode("TextView", mapOf("text" to """他说"你好""""))
        val back = AlyParser.parse(AlyWriter.write(node))
        assertEquals("""他说"你好"""", back.attributes["text"])
    }

    @Test
    fun `含换行的字符串能安全往返`() {
        val node = LayoutNode("TextView", mapOf("text" to "第一行\n第二行"))
        val back = AlyParser.parse(AlyWriter.write(node))
        assertEquals("第一行\n第二行", back.attributes["text"])
    }

    @Test
    fun `数字与布尔往返一致`() {
        val node = LayoutNode(
            "View",
            mapOf("layout_width" to -1, "alpha" to 0.5, "enabled" to true)
        )
        val back = AlyParser.parse(AlyWriter.write(node))
        assertEquals(-1.0, back.attributes["layout_width"])
        assertEquals(0.5, back.attributes["alpha"])
        assertEquals(true, back.attributes["enabled"])
    }

    @Test
    fun `整数不写成小数形式`() {
        // 用户手写 -1 比 -1.0 自然,且与原有 .aly 风格一致
        val text = AlyWriter.write(LayoutNode("View", mapOf("layout_width" to -1)))
        assertTrue("不该出现 -1.0", !text.contains("-1.0"))
        assertTrue(text.contains("-1"))
    }

    @Test
    fun `非法键名被跳过`() {
        // 不是合法 Lua 标识符的键写回去会语法错误,必须丢弃
        val node = LayoutNode("View", mapOf("a-b" to "x", "ok_key" to "y"))
        val text = AlyWriter.write(node)
        assertTrue(!text.contains("a-b"))
        assertTrue(text.contains("ok_key"))
        // 丢弃非法键后仍然能被解析
        AlyParser.parse(text)
    }

    @Test
    fun `输出的文本能被解析器接受`() {
        // 这是最核心的保证:写出的任何内容都必须是合法布局
        val node = LayoutNode(
            "ConstraintLayout",
            mapOf(
                "layout_width" to "match_parent",
                "layout_height" to "match_parent",
                "background" to "#FFEEEE",
                "alpha" to 0.8
            ),
            listOf(
                LayoutNode("TextView", mapOf("text" to "含\"引号\"与\n换行")),
                LayoutNode(
                    "Button",
                    mapOf("text" to "按钮"),
                    emptyList()
                )
            )
        )
        val text = AlyWriter.write(node)
        val back = AlyParser.parse(text)
        assertEquals("ConstraintLayout", back.className)
        assertEquals(2, back.children.size)
    }

    @Test
    fun `空属性与空子节点往返`() {
        val node = LayoutNode("View", emptyMap(), emptyList())
        val back = AlyParser.parse(AlyWriter.write(node))
        assertEquals("View", back.className)
        assertTrue(back.attributes.isEmpty())
        assertTrue(back.children.isEmpty())
    }

    @Test
    fun `输出带缩进且以花括号包裹`() {
        val text = AlyWriter.write(
            LayoutNode("LinearLayout", emptyMap(), listOf(LayoutNode("TextView")))
        )
        assertTrue(text.trimStart().startsWith("{"))
        assertTrue(text.trimEnd().endsWith("};"))
        // 子节点有缩进
        assertTrue(text.contains("  {"))
    }
}
