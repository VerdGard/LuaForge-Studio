package com.luaforge.studio.uibuilder

import android.content.Context
import android.graphics.Color
import android.util.TypedValue
import androidx.core.content.res.ResourcesCompat
import kotlin.math.roundToInt

/**
 * 属性值的解析:把布局里写的字符串变成 Java 侧能接受的类型。
 *
 * ## 为什么单独成类
 *
 * 原实现在 `loadlayout2.lua` 里把这些规则散在 `parseDimension` / `parseColor` /
 * `parseConstants` 三处,并被 `setAttribute` 内联调用。搬到 Kotlin 后单独抽出来,
 * 才能:
 * - 单测每条规则(`"12dp"` → 12×density,`"#FFF"` → 白);
 * - 让 `setAttribute` 只关心"用哪个 setter",不关心"值怎么解析"。
 *
 * ## 与 Lua 版的对应
 *
 * 规则逐条对齐,包括几个容易忽略的细节:
 * - 尺寸支持 `px/dp/sp/pt/in/mm` 与 `%w/%h`(相对屏幕宽高的百分比);
 * - 颜色支持 `#RGB`、`#ARGB`、`#RRGGBB`、`#AARRGGBB`、数字与 `?attr/name`;
 * - 枚举常量支持 `A|B` 的位或组合。
 */
class AttributeValueParser(private val context: Context) {

    private val resources = context.resources
    private val metrics = resources.displayMetrics

    /** 尺寸换算缓存。布局里同一个值会重复出现很多次(如 `layout_width = "match"`)。 */
    private val dimensionCache = HashMap<String, Float>()

    /**
     * 解析尺寸,返回 **px**。
     *
     * 与 Lua 版一致:`"16dp"` 这类带单位的按密度换算,纯数字视为 px。
     * 失败返回 null(调用方记录告警并跳过该属性,而不是让整棵布局失败)。
     */
    fun parseDimension(raw: String): Float? {
        dimensionCache[raw]?.let { return it }

        // 纯数字:按 px 处理
        raw.trim().toFloatOrNull()?.let { return it }

        val match = DIMENSION_PATTERN.find(raw.trim()) ?: return null
        val num = match.groupValues[1].toFloatOrNull() ?: return null
        val unit = match.groupValues[2].lowercase()

        val px = convertUnit(
            num, unit,
            density = metrics.density,
            scaledDensity = metrics.scaledDensity,
            xdpi = metrics.xdpi,
            widthPixels = metrics.widthPixels,
            heightPixels = metrics.heightPixels
        ) ?: return null
        dimensionCache[raw] = px
        return px
    }

    /** 解析尺寸并四舍五入成 Int(供 `setPadding` 等需要 int 的 setter 使用)。 */
    fun parseDimensionInt(raw: String): Int? = parseDimension(raw)?.roundToInt()

    /**
     * 解析颜色,返回 ARGB int。
     *
     * 支持:
     * - 数字(`0xFF0000FF`);
     * - `#RGB` / `#ARGB` / `#RRGGBB` / `#AARRGGBB`;
     * - `?attr/colorPrimary` 这类主题属性引用;
     * - 主题里定义的 `colorPrimary` 等名字。
     */
    fun parseColor(raw: String): Int? {
        val text = raw.trim()
        text.toLongOrNull()?.let { return it.toInt() }

        // 以 # 开头:标准十六进制色值
        if (text.startsWith("#")) {
            return try {
                Color.parseColor(text)
            } catch (e: IllegalArgumentException) {
                null
            }
        }

        // ?attr/xxx 或 ?xxx:引用主题属性
        if (text.startsWith("?")) {
            val attrName = text.removePrefix("?").removePrefix("attr/")
            val attrId = resources.getIdentifier(attrName, "attr", context.packageName)
            if (attrId != 0) {
                val value = TypedValue()
                if (context.theme.resolveAttribute(attrId, value, true)) {
                    if (value.type >= TypedValue.TYPE_FIRST_COLOR_INT &&
                        value.type <= TypedValue.TYPE_LAST_COLOR_INT
                    ) {
                        return value.data
                    }
                    // 指向另一个资源(如 @color/xxx)
                    if (value.resourceId != 0) {
                        return try {
                            ResourcesCompat.getColor(resources, value.resourceId, context.theme)
                        } catch (e: Exception) {
                            null
                        }
                    }
                }
            }
            return null
        }

        // 最后尝试当作颜色资源名(如 @color/primary 或 primary)
        val resId = resources.getIdentifier(
            text.removePrefix("@color/"), "color", context.packageName
        )
        if (resId != 0) {
            return try {
                ResourcesCompat.getColor(resources, resId, context.theme)
            } catch (e: Exception) {
                null
            }
        }
        return null
    }

    /**
     * 把值转成 Int,支持 `A|B` 位或组合。
     *
     * 布局里写 `gravity = "center|bottom"` 这类组合很常见;枚举常量本身由
     * 各控件的 setter 自己解释,这里只负责把组合拼成整数。
     *
     * @param resolveConstant 单个符号 → 数值;不认识时返回 null
     */
    fun parseFlags(raw: String, resolveConstant: (String) -> Int?): Int? {
        raw.trim().toIntOrNull()?.let { return it }

        var result = 0
        var matchedAny = false
        for (part in raw.split("|")) {
            val token = part.trim()
            if (token.isEmpty()) continue
            val v = token.toIntOrNull() ?: resolveConstant(token)
            if (v == null) {
                return null
            }
            result = result or v
            matchedAny = true
        }
        return if (matchedAny) result else null
    }

    /**
     * 把值转成 Float,支持带单位尺寸。
     *
     * 很多 setter 收 float(如 `setTextSize(float)`、`setElevation(float)`)。
     */
    fun parseFloat(raw: String): Float? = raw.trim().toFloatOrNull() ?: parseDimension(raw)

    companion object {
        /**
         * 匹配 `12`、`12.5`、`-3` 后跟单位(`dp`/`sp`/`%w` 等)。
         *
         * 单位部分写成 `(%?[a-zA-Z]+)` 而不是 `[%a]+`:
         * `%a` 是 **Lua** 的字母类写法,在 Java/Kotlin 正则里 `[%a]` 表示
         * "字符 `%` 或 `a`",完全不是字母 —— 那样会连 `16dp` 都匹配不上
         * (从 Lua 移植时踩过)。`%?` 前缀用于 `%w` / `%h` 这类相对尺寸。
         */
        private val DIMENSION_PATTERN =
            Regex("([+-]?[0-9]*\\.?[0-9]+)\\s*(%?[a-zA-Z]+)")

        /**
         * 单位换算(纯函数,与 Android API 无关,可单测)。
         *
         * 换算系数与 `loadlayout2.lua` 的 `dimensionConverterMap` 逐项对齐:
         * `pt` 用 1/72 英寸、`in` 用 xdpi、`mm` 用 0.03937 英寸、`%w/%h`
         * 相对屏幕像素的百分比。
         *
         * @return 换算后的 px;未知单位返回 null
         */
        fun convertUnit(
            num: Float,
            unit: String,
            density: Float,
            scaledDensity: Float,
            xdpi: Float,
            widthPixels: Int,
            heightPixels: Int
        ): Float? = when (unit) {
            "px" -> num
            "dp", "dip" -> num * density
            "sp" -> num * scaledDensity
            "pt" -> num * xdpi * 0.013888889f
            "in" -> num * xdpi
            "mm" -> num * xdpi * 0.03937008f
            "%w" -> widthPixels * num * 0.01f
            "%h" -> heightPixels * num * 0.01f
            else -> null
        }

        /**
         * 从形如 `"16dp"` / `"50%w"` 的文本里拆出数值与单位(纯函数)。
         *
         * @return (数值, 小写单位);格式不符返回 null
         */
        fun splitDimension(raw: String): Pair<Float, String>? {
            val match = DIMENSION_PATTERN.find(raw.trim()) ?: return null
            val num = match.groupValues[1].toFloatOrNull() ?: return null
            return num to match.groupValues[2].lowercase()
        }
    }
}
