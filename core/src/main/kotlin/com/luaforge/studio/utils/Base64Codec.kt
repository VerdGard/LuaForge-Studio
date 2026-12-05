package com.luaforge.studio.utils

/**
 * 极简 Base64 编解码(标准字母表、无换行)。
 *
 * ## 为什么不直接用现成的
 *
 * - `android.util.Base64`:在 JVM 单元测试里是桩实现(抛 `Stub!`),
 *   导致 [SettingsCipher] 无法被测试覆盖 —— 而它是"写坏就打不开设置"的关键路径;
 * - `java.util.Base64`:要 API 26,本项目 minSdk 24,直接调会在 24/25 崩。
 *
 * 自己实现 40 行,换来"两条平台都能跑、可测",这个取舍是划算的。
 *
 * 只支持标准表(`A-Za-z0-9+/`)与 `=` 填充,不支持 URL-safe 变体 ——
 * 我们只把自己的密文写进自己的文件,不需要兼容外部变体。
 */
internal object Base64Codec {

    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    /** 反查表:字符码 → 0..63,非法字符为 -1。 */
    private val DECODE = IntArray(128) { -1 }.also { table ->
        for (i in ALPHABET.indices) {
            table[ALPHABET[i].code] = i
        }
    }

    fun encode(data: ByteArray): String {
        if (data.isEmpty()) return ""
        val sb = StringBuilder((data.size + 2) / 3 * 4)
        var i = 0
        while (i + 2 < data.size) {
            val n = ((data[i].toInt() and 0xFF) shl 16) or
                ((data[i + 1].toInt() and 0xFF) shl 8) or
                (data[i + 2].toInt() and 0xFF)
            sb.append(ALPHABET[(n ushr 18) and 0x3F])
            sb.append(ALPHABET[(n ushr 12) and 0x3F])
            sb.append(ALPHABET[(n ushr 6) and 0x3F])
            sb.append(ALPHABET[n and 0x3F])
            i += 3
        }
        when (data.size - i) {
            1 -> {
                val n = (data[i].toInt() and 0xFF) shl 16
                sb.append(ALPHABET[(n ushr 18) and 0x3F])
                sb.append(ALPHABET[(n ushr 12) and 0x3F])
                sb.append("==")
            }
            2 -> {
                val n = ((data[i].toInt() and 0xFF) shl 16) or
                    ((data[i + 1].toInt() and 0xFF) shl 8)
                sb.append(ALPHABET[(n ushr 18) and 0x3F])
                sb.append(ALPHABET[(n ushr 12) and 0x3F])
                sb.append(ALPHABET[(n ushr 6) and 0x3F])
                sb.append('=')
            }
        }
        return sb.toString()
    }

    /**
     * @throws IllegalArgumentException 含非法字符或长度不合法
     */
    fun decode(text: String): ByteArray {
        val clean = text.filterNot { it == '\n' || it == '\r' || it == ' ' }
        if (clean.isEmpty()) return ByteArray(0)
        if (clean.length % 4 != 0) {
            throw IllegalArgumentException("Base64 长度必须是 4 的倍数,实际 ${clean.length}")
        }

        // 去掉填充后的有效字符数
        var pad = 0
        if (clean.endsWith("==")) pad = 2 else if (clean.endsWith("=")) pad = 1
        val outSize = clean.length / 4 * 3 - pad
        val out = ByteArray(outSize)

        var o = 0
        var i = 0
        while (i < clean.length) {
            var n = 0
            for (k in 0 until 4) {
                val ch = clean[i + k]
                val v = if (ch == '=') 0 else {
                    val idx = ch.code
                    if (idx >= 128 || DECODE[idx] < 0) {
                        throw IllegalArgumentException("非法 Base64 字符: '$ch'")
                    }
                    DECODE[idx]
                }
                n = (n shl 6) or v
            }
            if (o < outSize) out[o++] = ((n ushr 16) and 0xFF).toByte()
            if (o < outSize) out[o++] = ((n ushr 8) and 0xFF).toByte()
            if (o < outSize) out[o++] = (n and 0xFF).toByte()
            i += 4
        }
        return out
    }
}
