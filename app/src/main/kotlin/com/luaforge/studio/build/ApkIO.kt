package com.luaforge.studio.build

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * 构建流程用到的纯文件/IO 工具。
 *
 * ## 为什么从 ApkBuilder 里抽出来
 *
 * 这些函数与构建状态无关 —— 不依赖 LuaState、不依赖配置、只吃 File 吐
 * File/ByteArray。留在 `ApkBuilder` 里有两个代价:
 *
 * 1. 那个类已经有近 3000 行、15 个步骤,再往里加东西越来越难定位;
 * 2. 它们**本可以单测**(给临时目录就能验证),但藏在 private 方法里测不到。
 *
 * 抽出来后,`ApkBuilder` 只保留"编排",具体怎么做交给这里。
 *
 * ## 约定
 *
 * 全部是 `@JvmStatic` 的无状态方法,调用方直接 `ApkIO.xxx(...)`。
 * 不做异常包装:IO 异常原样抛出,由构建流程决定如何汇总与上报。
 */
object ApkIO {

    /**
     * 以点开头、但**必须**打进产物的文件名。
     *
     * 构建期清单是运行时的关键输入,不能因为 `File.isHidden` 就丢掉。
     */
    private val MUST_PACK_DOTFILES = setOf(".merged_dex", ".merged_so")

    /** 读整个文件。JDK 8 兼容写法(不用 Files.readAllBytes,保持与既有风格一致)。 */
    @JvmStatic
    fun readBytes(file: File): ByteArray {
        FileInputStream(file).use { fis ->
            ByteArrayOutputStream().use { bos ->
                val buffer = ByteArray(8192)
                var length: Int
                while (fis.read(buffer).also { length = it } > 0) {
                    bos.write(buffer, 0, length)
                }
                return bos.toByteArray()
            }
        }
    }

    /** 计算文件的 CRC32(APK 打包时 STORED 条目需要)。 */
    @JvmStatic
    fun crc32(file: File): Long {
        val crc = CRC32()
        FileInputStream(file).use { fis ->
            val buffer = ByteArray(8192)
            var length: Int
            while (fis.read(buffer).also { length = it } != -1) {
                crc.update(buffer, 0, length)
            }
        }
        return crc.value
    }

    /** 计算字节数组的 CRC32。 */
    @JvmStatic
    fun crc32(data: ByteArray): Long {
        val crc = CRC32()
        crc.update(data)
        return crc.value
    }

    /** 递归统计目录下的文件数(供构建日志展示规模)。 */
    @JvmStatic
    fun countFiles(dir: File): Int {
        val files = dir.listFiles() ?: return 0
        var total = 0
        for (f in files) {
            total += if (f.isDirectory) countFiles(f) else 1
        }
        return total
    }

    /** 递归复制目录;目标已存在时合并覆盖。 */
    @JvmStatic
    fun copyDirectory(source: File, destination: File) {
        if (source.isDirectory) {
            if (!destination.exists()) {
                destination.mkdirs()
            }
            source.list()?.forEach { name ->
                copyDirectory(File(source, name), File(destination, name))
            }
        } else {
            FileInputStream(source).use { input ->
                FileOutputStream(destination).use { output ->
                    val buffer = ByteArray(8192)
                    var length: Int
                    while (input.read(buffer).also { length = it } > 0) {
                        output.write(buffer, 0, length)
                    }
                }
            }
        }
    }

    /**
     * 递归删除目录。
     *
     * 删除失败**不抛异常**也不返回错误 —— 调用方多用于清理临时目录,
     * 删不掉最多是留下垃圾,不该让构建本身失败。
     */
    @JvmStatic
    fun deleteDirectory(dir: File) {
        if (!dir.exists()) return
        dir.listFiles()?.forEach { file ->
            if (file.isDirectory) deleteDirectory(file) else file.delete()
        }
        dir.delete()
    }

    /** 取 file 相对 baseDir 的路径;不在其下时返回绝对路径。 */
    @JvmStatic
    fun relativePath(baseDir: File, file: File): String {
        val basePath = baseDir.absolutePath
        val filePath = file.absolutePath
        return if (filePath.startsWith(basePath)) {
            filePath.substring(basePath.length + 1)
        } else {
            filePath
        }
    }

    /**
     * 把异常链压成一行可读文本。
     *
     * 构建失败信息常被层层包装(`RuntimeException("...失败: null")`),
     * 单看最外层什么也看不出;这里把每一层的 message 都串起来,并去重
     * (同一句话被反复包装很常见)。
     */
    @JvmStatic
    fun describeChain(t: Throwable): String {
        val parts = ArrayList<String>(4)
        var cur: Throwable? = t
        var depth = 0
        // 限深 5 层:足够覆盖构建流程的包装层数,又能防环
        while (cur != null && depth < 5) {
            val msg = cur.message
            if (!msg.isNullOrBlank() && parts.none { it == msg }) {
                parts.add(msg)
            }
            cur = cur.cause
            depth++
        }
        return if (parts.isEmpty()) t.javaClass.simpleName else parts.joinToString(" <- ")
    }

    /** 解压 ZIP 到目录(会先创建目标目录)。 */
    @JvmStatic
    fun unzip(zipFilePath: String, destDirectory: String) {
        val destDir = File(destDirectory)
        if (!destDir.exists()) {
            destDir.mkdirs()
        }

        ZipFile(zipFilePath).use { zipFile ->
            val entries = zipFile.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                val filePath = destDirectory + File.separator + entry.name

                if (!entry.isDirectory) {
                    File(filePath).parentFile?.mkdirs()
                    zipFile.getInputStream(entry).use { input ->
                        FileOutputStream(filePath).use { output ->
                            val buffer = ByteArray(8192)
                            var length: Int
                            while (input.read(buffer).also { length = it } > 0) {
                                output.write(buffer, 0, length)
                            }
                        }
                    }
                } else {
                    File(filePath).mkdirs()
                }
            }
        }
        // 解压是构建的关键节点:失败时"解到哪一步"往往是唯一线索
        com.luaforge.studio.utils.LogCatcher.i(
            "ApkIO", "ZIP 解压完成: $zipFilePath -> $destDirectory"
        )
    }

    /**
     * 压缩目录为 ZIP(APK 其实就是 ZIP)。
     *
     * ## 压缩策略
     *
     * - `resources.arsc` 必须 **STORED**(Android R+ 的硬性要求,压缩后装不上);
     * - 其余条目 DEFLATED。
     *
     * 注意这里**没有**对 `lib` 下的 `.so` 做 STORED:应用未设置
     * `extractNativeLibs=false` 时系统会自行解压,用 DEFLATED 是合法的,
     * 而且 zipalign 之后仍然满足 16KB 页对齐要求。
     */
    @JvmStatic
    fun zipDirectory(sourceDir: String, zipFilePath: String) {
        val sourceDirFile = File(sourceDir)
        if (!sourceDirFile.exists()) {
            throw java.io.IOException("源目录不存在: $sourceDir")
        }

        val zipFile = File(zipFilePath)
        zipFile.parentFile?.takeIf { !it.exists() }?.mkdirs()
        if (zipFile.exists()) {
            zipFile.delete()
        }

        ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
            compressRecursive(sourceDirFile, "", zos)
        }
    }

    /**
     * 递归压缩。
     *
     * 与原始实现保持逐字节一致的行为,几处细节不能改:
     * - **跳过隐藏文件**(`.git`、`.idea` 之类不该进 APK);
     * - 目录条目的名字**不带尾斜杠**(改成 `dir/` 会让部分工具认不出来);
     * - 根目录自身不写条目(relativePath 为空时跳过)。
     */
    private fun compressRecursive(file: File, relativePath: String, zos: ZipOutputStream) {
        // 跳过隐藏文件(.git / .idea 等不该进 APK)。
        //
        // 但有一类"点开头"的文件**必须**打进去:构建期自己写的清单
        // (`.merged_dex`)。它用来告诉运行时"这些 libs/*.dex 已经被合并进
        // 宿主 APK 了",若被当作隐藏文件跳过,运行时就仍按原路径找文件,
        // 报 "X.dex not found"。
        if (file.isHidden && !MUST_PACK_DOTFILES.contains(file.name)) return

        if (file.isDirectory) {
            var dirPath = relativePath
            if (dirPath.isNotEmpty() && !dirPath.endsWith("/")) {
                dirPath += "/"
            }
            if (dirPath.isNotEmpty()) {
                zos.putNextEntry(ZipEntry(dirPath))
                zos.closeEntry()
            }
            file.listFiles()?.forEach { child ->
                compressRecursive(child, dirPath + child.name, zos)
            }
            return
        }

        val entry = ZipEntry(relativePath)
        if (file.name == "resources.arsc") {
            // Android R+ 要求 resources.arsc 必须 STORED(不压缩),否则装不上
            val data = readBytes(file)
            entry.method = ZipEntry.STORED
            entry.size = data.size.toLong()
            entry.compressedSize = data.size.toLong()
            entry.crc = crc32(data)
            zos.putNextEntry(entry)
            zos.write(data)
            zos.closeEntry()
        } else {
            entry.method = ZipEntry.DEFLATED
            FileInputStream(file).use { fis ->
                zos.putNextEntry(entry)
                val buffer = ByteArray(8192)
                var length: Int
                while (fis.read(buffer).also { length = it } > 0) {
                    zos.write(buffer, 0, length)
                }
                zos.closeEntry()
            }
        }
    }
}
