package com.luaforge.studio.uibuilder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * [AttributeValueParser] 里与 Android API 无关的换算逻辑。
 *
 * ## 为什么只测这部分
 *
 * `parseColor` / `parseDimension` 依赖 `Resources` 与 `DisplayMetrics`,
 * 在 JVM 单测里拿不到(需要 Robolectric)。但**单位换算系数本身**是纯算术,
 * 而它正是最容易写错的地方 —— 例如把 `pt` 当成 1/72 英寸、`mm` 的系数
 * 少写一位小数,都会让所有布局的尺寸整体偏移,却不会报任何错。
 *
 * 所以把换算式提成纯函数,在这里逐单位核对。
 */
class AttributeValueParserTest {

    /** 用一组具体的屏幕参数做断言,便于人工核对。 */
    private val density = 2.75f
    private val scaledDensity = 2.75f
    private val xdpi = 400f
    private val widthPixels = 1080
    private val heightPixels = 2400

    private fun convert(num: Float, unit: String) = AttributeValueParser.convertUnit(
        num, unit, density, scaledDensity, xdpi, widthPixels, heightPixels
    )

    @Test
    fun `px 原样返回`() {
        assertEquals(16f, convert(16f, "px")!!, 0.001f)
    }

    @Test
    fun `dp 按 density 换算`() {
        assertEquals(16f * 2.75f, convert(16f, "dp")!!, 0.001f)
        // dip 是 dp 的同义写法
        assertEquals(16f * 2.75f, convert(16f, "dip")!!, 0.001f)
    }

    @Test
    fun `sp 按 scaledDensity 换算`() {
        assertEquals(18f * 2.75f, convert(18f, "sp")!!, 0.001f)
    }

    @Test
    fun `pt 是 1 slash 72 英寸`() {
        // 72pt = 1 英寸 = xdpi px
        assertEquals(xdpi, convert(72f, "pt")!!, 0.01f)
    }

    @Test
    fun `in 按 xdpi 换算`() {
        assertEquals(xdpi, convert(1f, "in")!!, 0.01f)
        assertEquals(xdpi * 2f, convert(2f, "in")!!, 0.01f)
    }

    @Test
    fun `mm 换算为英寸的千分之一`() {
        // 25.4mm = 1 英寸
        assertEquals(xdpi, convert(25.4f, "mm")!!, 0.5f)
    }

    @Test
    fun `百分比宽度`() {
        // 50%w = 屏幕宽的一半
        assertEquals(540f, convert(50f, "%w")!!, 0.01f)
        assertEquals(1080f, convert(100f, "%w")!!, 0.01f)
    }

    @Test
    fun `百分比高度`() {
        assertEquals(1200f, convert(50f, "%h")!!, 0.01f)
    }

    @Test
    fun `未知单位返回 null`() {
        assertNull(convert(1f, "em"))
        assertNull(convert(1f, "vw"))
    }

    @Test
    fun `拆分尺寸文本`() {
        assertEquals(16f to "dp", AttributeValueParser.splitDimension("16dp"))
        assertEquals(16.5f to "dp", AttributeValueParser.splitDimension("16.5dp"))
        assertEquals(-3f to "px", AttributeValueParser.splitDimension("-3px"))
        assertEquals(50f to "%w", AttributeValueParser.splitDimension("50%w"))
        // 数字与单位之间有空格也能解析
        assertEquals(12f to "sp", AttributeValueParser.splitDimension("12 sp"))
    }

    @Test
    fun `拆分大小写不同的单位`() {
        // 单位统一转小写,避免 "16DP" 解析失败
        assertEquals(16f to "dp", AttributeValueParser.splitDimension("16DP"))
    }

    @Test
    fun `纯数字无法拆分出单位`() {
        assertNull(AttributeValueParser.splitDimension("16"))
    }

    @Test
    fun `非尺寸文本返回 null`() {
        assertNull(AttributeValueParser.splitDimension("match_parent"))
        assertNull(AttributeValueParser.splitDimension(""))
        assertNull(AttributeValueParser.splitDimension("abc"))
    }
}
