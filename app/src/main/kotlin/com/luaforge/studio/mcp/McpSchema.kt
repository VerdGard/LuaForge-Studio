package com.luaforge.studio.mcp

import org.json.JSONArray
import org.json.JSONObject

/**
 * MCP 工具 JSON Schema 的构造助手。
 *
 * ## 为什么单独抽出来
 *
 * `McpTools` 里 59 个工具的声明全部由这几个小函数拼出来,而工具声明本身
 * 占了文件的大半。把"怎么描述一个参数"与"有哪些工具"分开之后:
 *
 * - 新增工具时只关心工具本身,不必翻过两千行 schema 代码;
 * - 这些函数是纯 JSON 构造,**可以单测**(给参数断言输出结构);
 * - `McpTools` 从 4419 行降到只保留"工具清单 + 分发"。
 *
 * ## 命名约定
 *
 * 用 `obj` / `strProp` 这种短名,是因为它们会在每个工具声明里出现十几次,
 * 长名会让声明表难以扫读。短名的代价是必须集中放在这里、并写清语义。
 */
internal object McpSchema {

    /**
     * 构造一个工具声明。
     *
     * @param properties 参数名 → 参数 schema
     * @param required   必填参数名(会以 JSONArray 形式写入 inputSchema)
     */
    fun tool(
        name: String,
        description: String,
        properties: JSONObject,
        required: Array<String> = emptyArray()
    ): JSONObject =
        JSONObject()
            .put("name", name)
            .put("description", description)
            .put(
                "inputSchema",
                JSONObject()
                    .put("type", "object")
                    .put("properties", properties)
                    .put("required", JSONArray(required.toList()))
            )

    /** 把若干 (参数名, 参数 schema) 组成 properties 对象。 */
    fun obj(vararg pairs: Pair<String, JSONObject>): JSONObject {
        val result = JSONObject()
        pairs.forEach { (key, value) -> result.put(key, value) }
        return result
    }

    /** 字符串参数。 */
    fun strProp(description: String): JSONObject =
        JSONObject().put("type", "string").put("description", description)

    /** 整数参数。 */
    fun intProp(description: String): JSONObject =
        JSONObject().put("type", "integer").put("description", description)

    /** 布尔参数。 */
    fun boolProp(description: String): JSONObject =
        JSONObject().put("type", "boolean").put("description", description)
}
