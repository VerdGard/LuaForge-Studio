package com.luaforge.studio.build

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipFile

/**
 * [ApkIO] 的文件/压缩工具。
 *
 * ## 为什么这些必须测
 *
 * APK 本质是一个 ZIP,`zipDirectory` 写错的下场是**产物装不上**或
 * **安装后资源读不到**,而不是编译失败 —— 属于最后一公里出错。
 *
 * 尤其 `resources.arsc` 必须 STORED:这是 Android R+ 的硬性要求,
 * 压缩后表现是 `INSTALL_PARSE_FAILED`,且错误信息完全不提 arsc。
 */
class ApkIOTest {

    @get:Rule
    val tmp = TemporaryFolder()

    // ---------------- 基础 IO ----------------

    @Test
    fun `readBytes 读回原内容`() {
        val f = tmp.newFile("a.bin")
        val data = ByteArray(10_000) { (it % 251).toByte() }
        f.writeBytes(data)
        assertTrue(data.contentEquals(ApkIO.readBytes(f)))
    }

    @Test
    fun `readBytes 对空文件返回空数组`() {
        val f = tmp.newFile("empty.bin")
        assertEquals(0, ApkIO.readBytes(f).size)
    }

    @Test
    fun `crc32 与标准实现一致`() {
        val data = "hello world".toByteArray()
        val f = tmp.newFile("t.txt")
        f.writeBytes(data)

        val expect = CRC32().apply { update(data) }.value
        assertEquals(expect, ApkIO.crc32(data))
        assertEquals(expect, ApkIO.crc32(f))
    }

    @Test
    fun `countFiles 递归计数且不含目录`() {
        val root = tmp.newFolder("r")
        File(root, "a.txt").writeText("x")
        val sub = File(root, "sub").apply { mkdirs() }
        File(sub, "b.txt").writeText("y")
        File(sub, "c.txt").writeText("z")
        assertEquals(3, ApkIO.countFiles(root))
    }

    @Test
    fun `countFiles 对空目录返回 0`() {
        assertEquals(0, ApkIO.countFiles(tmp.newFolder("e")))
    }

    @Test
    fun `copyDirectory 复制出完整树`() {
        val src = tmp.newFolder("src")
        File(src, "a.txt").writeText("A")
        val sub = File(src, "d").apply { mkdirs() }
        File(sub, "b.txt").writeText("B")

        val dst = File(tmp.root, "dst")
        ApkIO.copyDirectory(src, dst)

        assertEquals("A", File(dst, "a.txt").readText())
        assertEquals("B", File(dst, "d/b.txt").readText())
    }

    @Test
    fun `deleteDirectory 连子目录一并删除`() {
        val root = tmp.newFolder("del")
        val sub = File(root, "s").apply { mkdirs() }
        File(sub, "f.txt").writeText("x")

        ApkIO.deleteDirectory(root)
        assertFalse(root.exists())
    }

    @Test
    fun `deleteDirectory 对不存在的目录不抛异常`() {
        // 清理路径会在多个分支里被调用,重复删除必须安全
        ApkIO.deleteDirectory(File(tmp.root, "nope"))
    }

    @Test
    fun `relativePath 在基目录下返回相对段`() {
        val base = tmp.newFolder("base")
        val f = File(base, "x/y.txt")
        assertEquals("x/y.txt", ApkIO.relativePath(base, f))
    }

    @Test
    fun `relativePath 在基目录外返回绝对路径`() {
        val base = tmp.newFolder("base2")
        val outside = tmp.newFile("outside.txt")
        assertEquals(outside.absolutePath, ApkIO.relativePath(base, outside))
    }

    @Test
    fun `describeChain 串联多层 message`() {
        val t = RuntimeException("最外层", IllegalStateException("中间", java.io.IOException("根因")))
        val text = ApkIO.describeChain(t)
        assertTrue(text.contains("最外层"))
        assertTrue(text.contains("中间"))
        assertTrue(text.contains("根因"))
    }

    @Test
    fun `describeChain 对无 message 的异常回退到类名`() {
        val t = RuntimeException()
        assertEquals("RuntimeException", ApkIO.describeChain(t))
    }

    // ---------------- ZIP ----------------

    @Test
    fun `zipDirectory 产出可读的 zip 且内容一致`() {
        val src = tmp.newFolder("zip_src")
        File(src, "a.txt").writeText("AAA")
        val sub = File(src, "assets").apply { mkdirs() }
        File(sub, "b.txt").writeText("BBB")

        val out = File(tmp.root, "out.zip").absolutePath
        ApkIO.zipDirectory(src.absolutePath, out)

        ZipFile(out).use { z ->
            assertEquals("AAA", z.getInputStream(z.getEntry("a.txt")).bufferedReader().readText())
            assertEquals(
                "BBB",
                z.getInputStream(z.getEntry("assets/b.txt")).bufferedReader().readText()
            )
        }
    }

    @Test
    fun `resources_arsc 必须 STORED`() {
        // Android R+ 的硬性要求:压缩的 arsc 会导致安装失败
        val src = tmp.newFolder("arsc_src")
        File(src, "resources.arsc").writeBytes(ByteArray(64) { 7 })

        val out = File(tmp.root, "arsc.zip").absolutePath
        ApkIO.zipDirectory(src.absolutePath, out)

        ZipFile(out).use { z ->
            val e = z.getEntry("resources.arsc")
            assertEquals(java.util.zip.ZipEntry.STORED, e.method)
            assertEquals(64L, e.size)
        }
    }

    @Test
    fun `普通文件用 DEFLATED`() {
        val src = tmp.newFolder("deflate_src")
        File(src, "a.txt").writeText("a".repeat(1000))

        val out = File(tmp.root, "deflate.zip").absolutePath
        ApkIO.zipDirectory(src.absolutePath, out)

        ZipFile(out).use { z ->
            assertEquals(java.util.zip.ZipEntry.DEFLATED, z.getEntry("a.txt").method)
        }
    }

    @Test
    fun `隐藏文件不被打包`() {
        // .git / .idea 之类不该进 APK
        val src = tmp.newFolder("hidden_src")
        File(src, "keep.txt").writeText("k")
        File(src, ".hidden").writeText("h")

        val out = File(tmp.root, "hidden.zip").absolutePath
        ApkIO.zipDirectory(src.absolutePath, out)

        ZipFile(out).use { z ->
            assertTrue(z.getEntry("keep.txt") != null)
            assertTrue(z.getEntry(".hidden") == null)
        }
    }

    @Test
    fun `zipDirectory 覆盖已存在的输出文件`() {
        val src = tmp.newFolder("ow_src")
        File(src, "a.txt").writeText("new")

        val outFile = tmp.newFile("ow.zip")
        outFile.writeText("stale content")

        ApkIO.zipDirectory(src.absolutePath, outFile.absolutePath)
        ZipFile(outFile).use { z ->
            assertEquals("new", z.getInputStream(z.getEntry("a.txt")).bufferedReader().readText())
        }
    }

    @Test
    fun `unzip 还原出 zip 内全部条目`() {
        val src = tmp.newFolder("uz_src")
        File(src, "a.txt").writeText("AAA")
        File(src, "d").mkdirs()
        File(src, "d/b.txt").writeText("BBB")

        val zip = File(tmp.root, "uz.zip").absolutePath
        ApkIO.zipDirectory(src.absolutePath, zip)

        val dest = File(tmp.root, "uz_out")
        ApkIO.unzip(zip, dest.absolutePath)

        assertEquals("AAA", File(dest, "a.txt").readText())
        assertEquals("BBB", File(dest, "d/b.txt").readText())
    }

    @Test
    fun `zip 往返后 CRC 不变`() {
        val src = tmp.newFolder("crc_src")
        val payload = ByteArray(4096) { (it * 7 % 256).toByte() }
        File(src, "p.bin").writeBytes(payload)

        val zip = File(tmp.root, "crc.zip").absolutePath
        ApkIO.zipDirectory(src.absolutePath, zip)

        val dest = File(tmp.root, "crc_out")
        ApkIO.unzip(zip, dest.absolutePath)

        val restored = File(dest, "p.bin").readBytes()
        assertEquals(ApkIO.crc32(payload), ApkIO.crc32(restored))
        assertTrue(payload.contentEquals(restored))
    }
}
