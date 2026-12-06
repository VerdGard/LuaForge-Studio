package com.luaforge.studio.crypto

/**
 * LFC1 容器格式:整文件加密的**读取端**与格式常量。
 *
 * ## 为什么加密与解密分在不同模块
 *
 * - **解密**要随产物一起发布(用户设备上运行),只能放 `core`;
 * - **加密**只在 IDE 构建时用,放 `app`。
 *
 * 项目里已有的 dex/so 载荷就是这个分法:`PayloadCrypto`(app,构建期)与
 * `PayloadDecryptor`(core,运行期)。本容器沿用同一约定,避免把构建期
 * 加密代码和主密钥一起打进用户 APK。
 *
 * ## 格式
 *
 * ```
 *   magic  : "LFC1"     4 字节
 *   version: uint8      格式版本
 *   seed   : uint32 BE  每次加密随机,参与密钥流派生
 *   body   : 密文       与明文等长
 * ```
 *
 * ## 诚实边界
 *
 * 密钥在 APK 内(见 lfprotect.h 的"诚实边界")。挡的是直接翻看 assets 与
 * 简单批量提取,不是有耐心的逆向。
 *
 * ## 没有完整性校验
 *
 * 这是纯密钥流加密,不是 AEAD:篡改密文不会被检测出来,只会解出错误字节。
 * 之所以可以接受:Lua 字节码本身有版本与格式校验,解错后 undump 会失败,
 * 不会静默执行错误代码。若要防篡改,应换用带 MAC 的方案(见 ENCRYPTION.md)。
 */
object FileContainer {

    /** 方案标识,同时是 settings.json 的 encryptor.id 与加载器注册键。 */
    const val ID = "lfc1"

    /** 格式版本。改动 body 布局时必须递增。 */
    const val VERSION = 1

    /** 文件头魔数。 */
    val MAGIC = "LFC1".toByteArray(Charsets.US_ASCII)

    /** 头部长度:magic + version + seed。 */
    const val HEADER_SIZE = 4 + 1 + 4

    /**
     * 参与密钥流派生的段号。
     *
     * 与 dex/so 载荷用的段号区分开,避免同一主密钥下产生重复密钥流。
     */
    const val SEGMENT = 0x4C464331 // "LFC1"

    /** 会被加密的扩展名。 */
    val TARGET_EXTENSIONS = setOf("lua", "aly")

    /** 判断一段字节是否是本容器。 */
    @JvmStatic
    fun isContainer(data: ByteArray): Boolean =
        data.size > MAGIC.size && data.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)

    /**
     * 解开容器。非法输入抛 IllegalArgumentException。
     *
     * 解密走 `PayloadDecryptor` —— 它与构建期的 `PayloadCrypto` 逐行对称,
     * 是 core 里已有的运行期实现,不必再引入第三份算法。
     */
    @JvmStatic
    fun open(data: ByteArray): ByteArray {
        if (!isContainer(data)) {
            throw IllegalArgumentException("不是 LFC1 容器")
        }
        if (data.size < HEADER_SIZE) {
            throw IllegalArgumentException("LFC1 容器头部被截断")
        }
        val ver = data[MAGIC.size].toInt() and 0xFF
        if (ver != VERSION) {
            throw IllegalArgumentException("不支持的 LFC1 版本: $ver")
        }
        val seed = readIntBE(data, MAGIC.size + 1)
        return com.luaforge.studio.payload.PayloadDecryptor.decrypt(
            data.copyOfRange(HEADER_SIZE, data.size), seed, SEGMENT
        )
    }

    /** 把明文包成容器(仅构建期使用,由 app 模块的加密器调用)。 */
    @JvmStatic
    fun seal(cipher: ByteArray, seed: Int): ByteArray {
        val out = ByteArray(HEADER_SIZE + cipher.size)
        MAGIC.copyInto(out, 0)
        out[MAGIC.size] = VERSION.toByte()
        writeIntBE(out, MAGIC.size + 1, seed)
        cipher.copyInto(out, HEADER_SIZE)
        return out
    }

    private fun writeIntBE(dst: ByteArray, off: Int, v: Int) {
        dst[off] = (v ushr 24).toByte()
        dst[off + 1] = (v ushr 16).toByte()
        dst[off + 2] = (v ushr 8).toByte()
        dst[off + 3] = v.toByte()
    }

    private fun readIntBE(src: ByteArray, off: Int): Int =
        ((src[off].toInt() and 0xFF) shl 24) or
            ((src[off + 1].toInt() and 0xFF) shl 16) or
            ((src[off + 2].toInt() and 0xFF) shl 8) or
            (src[off + 3].toInt() and 0xFF)
}
