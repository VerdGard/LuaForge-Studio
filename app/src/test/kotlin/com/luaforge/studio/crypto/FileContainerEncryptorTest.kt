package com.luaforge.studio.crypto

import com.luaforge.studio.build.PayloadCrypto
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * LFC1 容器的封装/解封装往返。
 *
 * ## 为什么这个测试放在 app 模块
 *
 * 往返需要**加密端**(`PayloadCrypto.encrypt`),它只在 app 模块 —— 运行期
 * 只有 `PayloadDecryptor.decrypt`,刻意不包含加密方向(见 PayloadDecryptor
 * 的类注释:构建期加密代码不该进用户 APK)。
 *
 * ## 为什么必须测
 *
 * 这是"构建期写、运行期读"的契约。段号、头部长度、版本字段位置任何一处
 * 不一致,表现都是**装到设备上启动即失败**,而构建阶段完全看不出问题。
 */
class FileContainerEncryptorTest {

    /** 按加密器的实际做法封装一次。 */
    private fun seal(plain: ByteArray, seed: Int): ByteArray {
        val cipher = PayloadCrypto.encrypt(plain, seed, FileContainer.SEGMENT)
        return FileContainer.seal(cipher, seed)
    }

    @Test
    fun `产物以魔数开头`() {
        val sealed = seal("hello".toByteArray(), 1)
        assertTrue(FileContainer.isContainer(sealed))
        assertEquals("LFC1", String(sealed.copyOfRange(0, 4), Charsets.US_ASCII))
    }

    @Test
    fun `往返一致`() {
        val plain = "print('你好')\n-- 中文与换行".toByteArray()
        assertArrayEquals(plain, FileContainer.open(seal(plain, 42)))
    }

    @Test
    fun `空内容往返一致`() {
        assertArrayEquals(ByteArray(0), FileContainer.open(seal(ByteArray(0), 1)))
    }

    @Test
    fun `大内容往返一致`() {
        val plain = ByteArray(300_000) { (it * 31 % 251).toByte() }
        assertArrayEquals(plain, FileContainer.open(seal(plain, 7)))
    }

    @Test
    fun `不同 seed 得到不同密文但都能解回`() {
        // seed 参与密钥流派生。若换 seed 结果不变,说明 seed 没起作用,
        // 同一主密钥下会产生重复密钥流。
        val plain = "same".toByteArray()
        val a = seal(plain, 100)
        val b = seal(plain, 200)
        assertFalse(a.contentEquals(b))
        assertArrayEquals(plain, FileContainer.open(a))
        assertArrayEquals(plain, FileContainer.open(b))
    }

    @Test
    fun `相同 seed 可复现`() {
        val plain = "reproducible".toByteArray()
        assertArrayEquals(seal(plain, 12345), seal(plain, 12345))
    }

    @Test
    fun `非容器字节被判否`() {
        assertFalse(FileContainer.isContainer("plain lua source".toByteArray()))
        assertFalse(FileContainer.isContainer(ByteArray(0)))
        assertFalse(FileContainer.isContainer("LFC".toByteArray()))
    }

    @Test
    fun `对非容器调用 open 抛明确异常`() {
        val failed = try {
            FileContainer.open("not a container".toByteArray())
            false
        } catch (e: IllegalArgumentException) {
            e.message!!.contains("LFC1")
        }
        assertTrue(failed)
    }

    @Test
    fun `头部被截断时抛异常`() {
        val sealed = seal("data".toByteArray(), 1)
        val truncated = sealed.copyOfRange(0, FileContainer.HEADER_SIZE - 1)
        val failed = try {
            FileContainer.open(truncated)
            false
        } catch (e: IllegalArgumentException) {
            true
        }
        assertTrue(failed)
    }

    @Test
    fun `版本不匹配时拒绝`() {
        val sealed = seal("data".toByteArray(), 1)
        sealed[FileContainer.MAGIC.size] = 99   // 篡改版本字节
        val failed = try {
            FileContainer.open(sealed)
            false
        } catch (e: IllegalArgumentException) {
            e.message!!.contains("版本")
        }
        assertTrue(failed)
    }

    @Test
    fun `段号与 dex so 载荷区分开`() {
        // 与 LuaPayloadBuilder 的 PAYLOAD_SEGMENT(0x3000)必须不同,
        // 否则同一主密钥下会产生重复密钥流。
        assertEquals(0x4C464331, FileContainer.SEGMENT)
        assertTrue(FileContainer.SEGMENT != 0x3000)
    }

    @Test
    fun `篡改密文不会静默解回原文`() {
        // 纯密钥流加密,没有 AEAD 的完整性校验。这里记录事实:
        // 篡改会被检测为"结果不同",而不是抛异常。
        val plain = "integrity".toByteArray()
        val sealed = seal(plain, 7)
        sealed[sealed.size - 1] = (sealed[sealed.size - 1].toInt() xor 0xFF).toByte()
        assertFalse(plain.contentEquals(FileContainer.open(sealed)))
    }

    @Test
    fun `目标扩展名覆盖 lua 与 aly`() {
        assertTrue("lua" in FileContainer.TARGET_EXTENSIONS)
        assertTrue("aly" in FileContainer.TARGET_EXTENSIONS)
    }

    @Test
    fun `加密器与加载器共用一个 id`() {
        // 构建期写、运行期读,靠这个 id 对上。不一致就会出现
        // "包能打出来但跑不起来"。
        assertEquals(FileContainer.ID, FileContainerEncryptor().id)
    }
}
