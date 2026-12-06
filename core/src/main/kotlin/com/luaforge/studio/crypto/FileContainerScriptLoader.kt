package com.luaforge.studio.crypto

/**
 * [FileContainer] 的运行期配套加载器。
 *
 * ## 为什么必须在 core
 *
 * 构建出的包里只有 `core`(见 core-apk 模块依赖),没有 `app`。加载器要在
 * 用户设备上运行,所以只能放这里。
 *
 * ## 与构建期方案成对出现
 *
 * 加密方案是契约的两端:构建期用什么格式写,运行期就得用什么格式读。
 * 两者的注册键必须一致(都是 `lfc1`)—— 只注册加密器不注册加载器,
 * 包能打出来但跑不起来。
 */
class FileContainerScriptLoader : ScriptLoader {

    override fun accepts(path: String): Boolean {
        val file = java.io.File(path)
        if (!file.isFile || file.length() < FileContainer.HEADER_SIZE) return false
        return try {
            file.inputStream().use { input ->
                val head = ByteArray(FileContainer.MAGIC.size)
                if (input.read(head) != head.size) return false
                head.contentEquals(FileContainer.MAGIC)
            }
        } catch (e: Exception) {
            false
        }
    }

    override fun load(path: String): ByteArray =
        FileContainer.open(java.io.File(path).readBytes())
}
