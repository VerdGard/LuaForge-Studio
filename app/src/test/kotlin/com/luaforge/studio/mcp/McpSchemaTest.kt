package com.luaforge.studio.mcp

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [McpSchema] 生成的工具声明结构。
 *
 * ## 为什么值得测
 *
 * 工具声明是**对外契约**:MCP 客户端按它构造请求。字段名或层级写错不会让
 * 编译失败,而是让客户端"看不懂这个工具" —— 表现为工具在对方列表里出现
 * 但调用时报参数错误,排查时很难想到是 schema 的问题。
 */
class McpSchemaTest {

    @Test
    fun `tool 生成完整三层结构`() {
        val t = McpSchema.tool("do_thing", "做点什么", McpSchema.obj())

        assertEquals("do_thing", t.getString("name"))
        assertEquals("做点什么", t.getString("description"))

        val schema = t.getJSONObject("inputSchema")
        assertEquals("object", schema.getString("type"))
        assertTrue(schema.has("properties"))
        assertTrue(schema.has("required"))
    }

    @Test
    fun `required 缺省为空数组`() {
        val t = McpSchema.tool("x", "d", McpSchema.obj())
        assertEquals(0, t.getJSONObject("inputSchema").getJSONArray("required").length())
    }

    @Test
    fun `required 按传入顺序保留`() {
        val t = McpSchema.tool("x", "d", McpSchema.obj(), arrayOf("a", "b"))
        val arr = t.getJSONObject("inputSchema").getJSONArray("required")
        assertEquals("a", arr.getString(0))
        assertEquals("b", arr.getString(1))
    }

    @Test
    fun `obj 保留全部参数且顺序稳定`() {
        val props = McpSchema.obj(
            "path" to McpSchema.strProp("路径"),
            "count" to McpSchema.intProp("数量"),
            "force" to McpSchema.boolProp("强制")
        )
        assertEquals(3, props.length())
        assertEquals("string", props.getJSONObject("path").getString("type"))
        assertEquals("integer", props.getJSONObject("count").getString("type"))
        assertEquals("boolean", props.getJSONObject("force").getString("type"))
    }

    @Test
    fun `各类型 property 的 type 字段正确`() {
        assertEquals("string", McpSchema.strProp("d").getString("type"))
        assertEquals("integer", McpSchema.intProp("d").getString("type"))
        assertEquals("boolean", McpSchema.boolProp("d").getString("type"))
    }

    @Test
    fun `property 都带 description`() {
        // 没有 description 的参数在客户端里只显示成裸字段名,使用者只能猜含义
        for (p in listOf(
            McpSchema.strProp("说明A"),
            McpSchema.intProp("说明B"),
            McpSchema.boolProp("说明C")
        )) {
            assertEquals(true, p.has("description"))
            assertTrue(p.getString("description").isNotBlank())
        }
    }

    @Test
    fun `空 obj 生成空 properties`() {
        val props = McpSchema.obj()
        assertEquals(0, props.length())
    }

    @Test
    fun `tool 的 properties 与传入对象一致`() {
        val props = McpSchema.obj("a" to McpSchema.strProp("x"))
        val t = McpSchema.tool("n", "d", props, arrayOf("a"))
        val schema = t.getJSONObject("inputSchema")
        assertTrue(schema.getJSONObject("properties").has("a"))
        // 同一对象引用被写入,不应被复制成空表
        assertEquals(
            props.getJSONObject("a").getString("type"),
            schema.getJSONObject("properties").getJSONObject("a").getString("type")
        )
    }
}
