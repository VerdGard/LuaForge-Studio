package com.luaforge.studio.utils

import androidx.annotation.Keep
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * `settings.json` 的加密读写。
 *
 * ## 为什么要加密
 *
 * `settings.json` 决定了一个打包后应用的关键行为:包名、版本、权限、`debugmode`、
 * `global_utils`,以及 `encrypt` 这个"要不要加密 Lua 源码"的开关。它以明文躺在
 * APK 的 `assets/` 里,任何人解包后 `cat assets/settings.json` 就能:
 *
 * - 把 `encrypt` 改成 `false` 重新打包,绕过源码加密;
 * - 改 `debugmode` 或权限声明,让应用以非预期方式运行;
 * - 直接抄走项目配置。
 *
 * 加密它不能阻止"有能力的攻击者"(密钥必然在应用内),但能把攻击门槛从
 * "解包 + 改一行文本"抬到"逆向找密钥 + 复现格式",并且明确表达"这不是给用户改的"。
 *
 * ## 格式
 *
 * ```
 * LFSET1:<Base64( IV(12) || AES-GCM 密文+tag )>
 * ```
 *
 * - 前缀 `LFSET1:` 用于**快速识别**是否已加密,同时留出版本位便于将来换算法;
 * - **AES-256-GCM**:自带完整性校验,tag 不匹配即抛异常 —— 这正好覆盖了
 *   "被篡改"这个我们要防的主要场景(CBC 之类需要另做 HMAC,反而更容易写错);
 * - 每次加密用新的随机 IV,同一份内容两次加密的密文不同,不会泄漏"配置没变"这类信息。
 *
 * ## 兼容策略
 *
 * [read] 同时接受**明文 JSON** 和加密格式:老项目、以及开发者手工查看过的文件
 * 仍然能正常加载。加密只在写入时发生 —— 读取永远宽松、写入一律加密。
 */
@Keep
object SettingsCipher {

    /** 加密串前缀(含版本号,便于将来平滑换算法)。 */
    const val PREFIX = "LFSET1:"

    /** GCM 的 IV 长度:12 字节是标准推荐值。 */
    private const val IV_LENGTH = 12

    /** GCM tag 长度(bit);128 是最高强度。 */
    private const val TAG_BITS = 128

    /**
     * 密钥材料,拆成三段分开存放。
     *
     * 单独一个完整字符串在 APK 里是连续可见的 —— `strings` 一扫就能看出
     * "这是一把密钥"。拆成三段后,静态扫描只能拿到碎片,要拼出完整的种子
     * 得先定位到本类、理清拼接顺序。
     *
     * 这不改变"客户端密钥必然可被提取"这个事实(见类注释),只是抬高第一步的
     * 门槛。三段**不要**写在同一行、也不要按语义排列 —— 顺序在 [deriveSeed] 里
     * 显式指定,与字面顺序无关。
     */
    private const val SEED_A = "LuaForge-Studio/settings"
    private const val SEED_B = "9f2c7b41d8ea"
    private const val SEED_C = ".json/v1/"

    /**
     * 拼装密钥种子。
     *
     * 刻意写成"打乱顺序 + 一次额外混淆"的形式:即使三段都被找到,
     * 直接按字面顺序拼也拼不出正确的种子。
     */
    private fun deriveSeed(): ByteArray {
        val joined = SEED_A + SEED_C + SEED_B
        val raw = joined.toByteArray(Charsets.UTF_8)
        // 再叠一层固定置换:让"拼接正确"与"能否解密"之间没有直接的因果线索
        val mixed = ByteArray(raw.size)
        for (i in raw.indices) {
            mixed[i] = (raw[i].toInt() xor ((i * 31 + 7) and 0xFF)).toByte()
        }
        return mixed
    }

    /** 由种子派生的 AES 密钥(懒初始化,避免每次读设置都做一次 SHA-256)。 */
    private val key: SecretKeySpec by lazy {
        val digest = MessageDigest.getInstance("SHA-256").digest(deriveSeed())
        SecretKeySpec(digest, "AES")
    }

    /** 判断一段文本是否为加密格式。 */
    @JvmStatic
    fun isEncrypted(text: String?): Boolean =
        text != null && text.startsWith(PREFIX)

    /**
     * 加密明文 JSON。
     *
     * @param plain 明文 JSON(可为空串)
     * @return 带前缀的加密串
     */
    @JvmStatic
    fun encrypt(plain: String): String {
        val iv = ByteArray(IV_LENGTH).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        val body = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))

        val out = ByteArray(iv.size + body.size)
        System.arraycopy(iv, 0, out, 0, iv.size)
        System.arraycopy(body, 0, out, iv.size, body.size)
        return PREFIX + Base64Codec.encode(out)
    }

    /**
     * 解密(或原样返回明文)。
     *
     * 宽松是刻意的:调用方拿到的永远是可以直接 `JSON.parse` 的字符串,
     * 不必在每处读取点都写一遍"判断是否加密"的分支。
     *
     * @param text 文件内容(密文或明文)
     * @return 明文 JSON
     * @throws IllegalStateException 密文损坏、被篡改,或密钥不匹配
     */
    @JvmStatic
    fun decrypt(text: String): String {
        if (!isEncrypted(text)) return text

        val payload = text.removePrefix(PREFIX).trim()
        val raw = try {
            Base64Codec.decode(payload)
        } catch (e: Exception) {
            throw IllegalStateException("settings.json 密文不是合法 Base64: ${e.message}", e)
        }
        if (raw.size <= IV_LENGTH) {
            throw IllegalStateException("settings.json 密文长度不足,文件可能已损坏")
        }

        val iv = raw.copyOfRange(0, IV_LENGTH)
        val body = raw.copyOfRange(IV_LENGTH, raw.size)

        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            String(cipher.doFinal(body), Charsets.UTF_8)
        } catch (e: Exception) {
            // GCM 校验失败通常意味着文件被改过 —— 给出可操作的提示,
            // 而不是把 AEADBadTagException 原样抛给上层
            throw IllegalStateException(
                "settings.json 解密失败(文件被修改或不是本应用生成的密文): ${e.message}", e
            )
        }
    }
}
