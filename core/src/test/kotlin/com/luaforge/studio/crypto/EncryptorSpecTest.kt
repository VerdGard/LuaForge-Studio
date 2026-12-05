package com.luaforge.studio.crypto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [EncryptorSpec] 的解析契约。
 *
 * ## 为什么这几条必须测
 *
 * 它决定"这个包该怎么解密"。解析错误的表现是**应用启动即黑屏**,
 * 且错误信息指向加载脚本而非配置,很难反查到根因。
 *
 * 尤其重要的是"缺失 = 合法"这条:1.7.1 及更早的产物根本没有 `encryptor` 字段,
 * 若把它们判成错误,所有老项目升级后直接不可用。
 */
class EncryptorSpecTest {

    @Test
    fun `字段缺失返回 null 而不是报错`() {
        // 老项目/未启用自定义加密的产物,必须按"无自定义加密"处理
        assertNull(EncryptorSpec.fromSettings(null))
        assertNull(EncryptorSpec.fromSettings(emptyMap()))
        assertNull(EncryptorSpec.fromSettings(mapOf("package" to "com.a.b")))
    }

    @Test
    fun `正常声明被完整解析`() {
        val spec = EncryptorSpec.fromSettings(
            mapOf(
                EncryptorSpec.FIELD to mapOf(
                    "id" to "chacha-nest",
                    "version" to 2,
                    "options" to mapOf("layers" to 3)
                )
            )
        )
        assertEquals("chacha-nest", spec?.id)
        assertEquals(2, spec?.version)
        assertEquals(3, spec?.options?.get("layers"))
    }

    @Test
    fun `version 缺省为 0`() {
        val spec = EncryptorSpec.fromSettings(
            mapOf(EncryptorSpec.FIELD to mapOf("id" to "x1"))
        )
        assertEquals(0, spec?.version)
    }

    @Test
    fun `options 缺省为空表`() {
        val spec = EncryptorSpec.fromSettings(
            mapOf(EncryptorSpec.FIELD to mapOf("id" to "x1"))
        )
        assertTrue(spec!!.options.isEmpty())
    }

    @Test
    fun `id 为空时抛出明确异常`() {
        val failed = try {
            EncryptorSpec.fromSettings(mapOf(EncryptorSpec.FIELD to mapOf("id" to "  ")))
            false
        } catch (e: IllegalStateException) {
            e.message!!.contains("id")
        }
        assertTrue(failed)
    }

    @Test
    fun `id 含非法字符时被拒绝`() {
        // 大写、空格、下划线都会让"方案 id"在文件名与日志里产生歧义
        for (bad in listOf("MyScheme", "a b", "a_b", "a.b")) {
            val failed = try {
                EncryptorSpec.fromSettings(mapOf(EncryptorSpec.FIELD to mapOf("id" to bad)))
                false
            } catch (e: IllegalStateException) {
                true
            }
            assertTrue("应拒绝 id=$bad", failed)
        }
    }

    @Test
    fun `encryptor 不是对象时报错`() {
        val failed = try {
            EncryptorSpec.fromSettings(mapOf(EncryptorSpec.FIELD to "not-an-object"))
            false
        } catch (e: IllegalStateException) {
            true
        }
        assertTrue(failed)
    }

    @Test
    fun `toMap 与 fromSettings 往返一致`() {
        val original = EncryptorSpec(id = "abc-1", version = 7, options = mapOf("k" to "v"))
        val round = EncryptorSpec.fromSettings(
            mapOf(EncryptorSpec.FIELD to EncryptorSpec.toMap(original))
        )
        assertEquals(original.id, round?.id)
        assertEquals(original.version, round?.version)
        assertEquals(original.options, round?.options)
    }

    @Test
    fun `version 为字符串数字时也能解析`() {
        // settings.json 由用户手改过的情况:版本被写成 "2"
        val spec = EncryptorSpec.fromSettings(
            mapOf(EncryptorSpec.FIELD to mapOf("id" to "x1", "version" to "2"))
        )
        assertEquals(2, spec?.version)
    }
}
