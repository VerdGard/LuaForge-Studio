package com.luaforge.studio.uibuilder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [AlyParser] 的表字面量解析。
 *
 * ## 为什么必须测
 *
 * 这个解析器是"把用户的布局文件变成界面"的第一道关口。它解析错了,
 * 后面渲染得再对也没用 —— 而且表现往往是"预览空白"或"控件层级错乱",
 * 很难反推到解析阶段。
 *
 * 尤其要覆盖:类名与属性的区分、嵌套子节点、注释与尾逗号这些真实文件里
 * 一定会出现的写法。
 */
class AlyParserTest {

    @Test
    fun `解析最小布局`() {
        val node = AlyParser.parse("""{ TextView }""")
        assertEquals("TextView", node.className)
        assertTrue(node.attributes.isEmpty())
        assertTrue(node.children.isEmpty())
    }

    @Test
    fun `解析属性`() {
        val node = AlyParser.parse(
            """
            {
              TextView,
              id = "title",
              text = "你好",
              textSize = "18sp",
              enabled = true
            }
            """.trimIndent()
        )
        assertEquals("TextView", node.className)
        assertEquals("title", node.attributes["id"])
        assertEquals("你好", node.attributes["text"])
        assertEquals("18sp", node.attributes["textSize"])
        assertEquals(true, node.attributes["enabled"])
    }

    @Test
    fun `解析嵌套子节点`() {
        val node = AlyParser.parse(
            """
            {
              LinearLayout,
              orientation = "vertical",
              { TextView, text = "a" },
              { Button, text = "b" }
            }
            """.trimIndent()
        )
        assertEquals("LinearLayout", node.className)
        assertEquals(2, node.children.size)
        assertEquals("TextView", node.children[0].className)
        assertEquals("a", node.children[0].attributes["text"])
        assertEquals("Button", node.children[1].className)
    }

    @Test
    fun `解析多层嵌套`() {
        val node = AlyParser.parse(
            """
            {
              FrameLayout,
              { LinearLayout, { TextView, text = "deep" } }
            }
            """.trimIndent()
        )
        assertEquals(1, node.children.size)
        assertEquals(1, node.children[0].children.size)
        assertEquals("deep", node.children[0].children[0].attributes["text"])
    }

    @Test
    fun `忽略行注释`() {
        val node = AlyParser.parse(
            """
            {
              -- 这是注释
              TextView,   -- 行尾注释
              text = "x"  -- 又一个
            }
            """.trimIndent()
        )
        assertEquals("TextView", node.className)
        assertEquals("x", node.attributes["text"])
    }

    @Test
    fun `容忍尾逗号`() {
        val node = AlyParser.parse("""{ TextView, text = "x", }""")
        assertEquals("x", node.attributes["text"])
    }

    @Test
    fun `解析数字与负数`() {
        val node = AlyParser.parse("""{ View, layout_width = -1, alpha = 0.5 }""")
        assertEquals(-1.0, node.attributes["layout_width"])
        assertEquals(0.5, node.attributes["alpha"])
    }

    @Test
    fun `解析布尔与 nil`() {
        val node = AlyParser.parse("""{ View, a = true, b = false, c = nil }""")
        assertEquals(true, node.attributes["a"])
        assertEquals(false, node.attributes["b"])
        assertNull(node.attributes["c"])
    }

    @Test
    fun `解析全限定类名`() {
        val node = AlyParser.parse("""{ android.widget.TextView, text = "x" }""")
        assertEquals("android.widget.TextView", node.className)
    }

    @Test
    fun `解析转义字符`() {
        val node = AlyParser.parse("""{ TextView, text = "行1\n行2\tTab" }""")
        assertEquals("行1\n行2\tTab", node.attributes["text"])
    }

    @Test
    fun `缺少类名时报错`() {
        val failed = try {
            AlyParser.parse("""{ text = "x" }""")
            false
        } catch (e: AlyParser.ParseException) {
            e.message!!.contains("类名")
        }
        assertTrue(failed)
    }

    @Test
    fun `未闭合时报错`() {
        val failed = try {
            AlyParser.parse("""{ TextView, text = "x" """)
            false
        } catch (e: AlyParser.ParseException) {
            true
        }
        assertTrue(failed)
    }

    @Test
    fun `不以花括号开头时报错`() {
        val failed = try {
            AlyParser.parse("TextView")
            false
        } catch (e: AlyParser.ParseException) {
            e.message!!.contains("{")
        }
        assertTrue(failed)
    }

    @Test
    fun `注释里的花括号不影响解析`() {
        val node = AlyParser.parse(
            """
            {
              -- 这里的 } 不该提前结束
              TextView
            }
            """.trimIndent()
        )
        assertEquals("TextView", node.className)
    }

    @Test
    fun `解析长括号字符串`() {
        val node = AlyParser.parse("""{ TextView, text = [[原样 "内容"]] }""")
        assertEquals("""原样 "内容"""", node.attributes["text"])
    }

    @Test
    fun `解析带等号的长括号`() {
        // AlyWriter 用 [==[ ]==] 包裹含引号或换行的内容,解析端必须能读回,
        // 否则"写出去再读回来"会失败(这个缺陷实际发生过一次)。
        val node = AlyParser.parse("""{ TextView, text = [==[他说"你好"]==] }""")
        assertEquals("""他说"你好"""", node.attributes["text"])
    }

    @Test
    fun `带等号的长括号可含换行`() {
        val node = AlyParser.parse("{ TextView, text = [==[第一行\n第二行]==] }")
        assertEquals("第一行\n第二行", node.attributes["text"])
    }

    @Test
    fun `describe 给出可读摘要`() {
        val node = AlyParser.parse("""{ LinearLayout, orientation = "vertical", { TextView } }""")
        val d = node.describe()
        assertTrue(d.contains("LinearLayout"))
        assertTrue(d.contains("×1"))
    }
}
