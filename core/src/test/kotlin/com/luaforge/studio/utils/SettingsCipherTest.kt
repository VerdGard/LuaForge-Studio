package com.luaforge.studio.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [SettingsCipher] 的加解密与篡改检测。
 *
 * ## 为什么要测这一层
 *
 * `settings.json` 一旦写坏,项目就打不开设置了;而它的读取点散布在 20 多处,
 * 任何一处格式不一致都会表现成"IDE 改了设置但运行时不生效"这类难查的问题。
 *
 * 这里覆盖的都是**契约**:明文可读、密文必变、篡改必失败。
 *
 * 注意:本测试跑在 JVM 上,`SettingsCipher` 用了 `android.util.Base64`。
 * 为了让测试不依赖 Android 运行时,下面的用例只走**往返**路径
 * (encrypt 后立刻 decrypt),不手工构造 Base64 字面量 —— 若将来替换掉
 * Base64 实现,测试仍然有效。
 */
class SettingsCipherTest {

    @Test
    fun `明文原样返回`() {
        val plain = """{"package":"com.example.app"}"""
        // 未加密的内容必须原样透传:老项目、手工改过的文件都靠这条路径
        assertEquals(plain, SettingsCipher.decrypt(plain))
    }

    @Test
    fun `明文不被误判为密文`() {
        assertFalse(SettingsCipher.isEncrypted("""{"a":1}"""))
        assertFalse(SettingsCipher.isEncrypted(""))
        assertFalse(SettingsCipher.isEncrypted(null))
    }

    @Test
    fun `加密后带前缀且可被识别`() {
        val out = SettingsCipher.encrypt("""{"a":1}""")
        assertTrue(SettingsCipher.isEncrypted(out))
        assertTrue(out.startsWith(SettingsCipher.PREFIX))
    }

    @Test
    fun `往返一致`() {
        val plain = """{"package":"com.example.app","versionName":"1.0","nested":{"k":[1,2,3]}}"""
        assertEquals(plain, SettingsCipher.decrypt(SettingsCipher.encrypt(plain)))
    }

    @Test
    fun `同一明文两次加密结果不同`() {
        // 每次用随机 IV。若两次密文相同,说明 IV 被复用 ——
        // 流/CTR 类模式复用 IV 会导致明文可被异或还原,这是致命缺陷。
        val plain = """{"a":1}"""
        assertNotEquals(SettingsCipher.encrypt(plain), SettingsCipher.encrypt(plain))
    }

    @Test
    fun `两条不同密文都能解回原文`() {
        val plain = """{"a":1}"""
        val c1 = SettingsCipher.encrypt(plain)
        val c2 = SettingsCipher.encrypt(plain)
        assertEquals(plain, SettingsCipher.decrypt(c1))
        assertEquals(plain, SettingsCipher.decrypt(c2))
    }

    @Test
    fun `篡改密文会被拒绝`() {
        val cipher = SettingsCipher.encrypt("""{"package":"com.example.app"}""")
        // 改掉正文里中间某个字符(GCM 的 tag 校验应当失败)
        val body = cipher.removePrefix(SettingsCipher.PREFIX)
        val idx = body.length / 2
        val tamperedChar = if (body[idx] == 'A') 'B' else 'A'
        val tampered = SettingsCipher.PREFIX +
            body.substring(0, idx) + tamperedChar + body.substring(idx + 1)

        val failed = try {
            SettingsCipher.decrypt(tampered)
            false
        } catch (e: IllegalStateException) {
            true
        }
        assertTrue("篡改后的密文必须解密失败", failed)
    }

    @Test
    fun `空明文可以往返`() {
        assertEquals("", SettingsCipher.decrypt(SettingsCipher.encrypt("")))
    }

    @Test
    fun `前缀后内容损坏时抛出明确异常`() {
        // 用户可能手工把文件截断,这时应得到可读的错误而不是底层异常
        val failed = try {
            SettingsCipher.decrypt(SettingsCipher.PREFIX + "!!!not-base64!!!")
            false
        } catch (e: IllegalStateException) {
            true
        }
        assertTrue(failed)
    }

    @Test
    fun `长度不足的密文被拒绝`() {
        val failed = try {
            SettingsCipher.decrypt(SettingsCipher.PREFIX + "AAAA")
            false
        } catch (e: IllegalStateException) {
            true
        }
        assertTrue(failed)
    }

    @Test
    fun `中文与特殊字符往返一致`() {
        // settings.json 里 label 常是中文,ECJ 相关字段可能有反斜杠与引号
        val plain = """{"label":"我的应用","path":"C:\\a\\b","q":"he said \"hi\""}"""
        assertEquals(plain, SettingsCipher.decrypt(SettingsCipher.encrypt(plain)))
    }

    @Test
    fun `大内容往返一致`() {
        // settings.json 里可能有很长的 global_utils 或依赖列表
        val big = "x".repeat(200_000)
        assertEquals(big, SettingsCipher.decrypt(SettingsCipher.encrypt(big)))
    }
}
