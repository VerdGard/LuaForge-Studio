package com.luaforge.studio.crypto

import com.luaforge.studio.build.PayloadCrypto
import java.io.File

/**
 * 内置的"整文件容器"加密方案(构建期)。
 *
 * ## 它解决什么问题
 *
 * 在此之前 [ProjectEncryptor] 只有接口与注册表,**没有任何实现** ——
 * 用户能声明一个方案,却没有任何东西会真的去加密。这是第一个可直接用的方案,
 * 同时可作为自定义方案的参考实现。
 *
 * ## 与既有三层保护的关系
 *
 * 不替代,而是**再叠一层**:
 * 1. `lfprotect.h` 字节码混淆(dump/undump 内,透明);
 * 2. `libdecrypt.so` 容器;
 * 3. `settings.json` 加密。
 *
 * 本方案作用于 assets 里的脚本文件本身,在构建流程中位于「按打包方式处理」
 * 之前,所以 dex/so 模式抽走的也是密文。
 *
 * ## 分工
 *
 * 格式与加解密在 `core` 的 [FileContainer](运行期也要用,而构建出的包只有
 * core 模块);本类只负责**遍历 assets 并调用它**:
 * 遍历属于构建期职责,不该塞进运行期模块。
 */
class FileContainerEncryptor : ProjectEncryptor {

    override val id: String = FileContainer.ID

    override val version: Int = FileContainer.VERSION

    override fun encrypt(assetsDir: File, context: EncryptContext): EncryptResult {
        if (!assetsDir.isDirectory) {
            return EncryptResult.failure(
                listOf(EncryptResult.Failure(assetsDir.path, "assets 目录不存在")),
                "assets 目录不存在"
            )
        }

        val skip = context.skipFiles
        var ok = 0
        val failures = ArrayList<EncryptResult.Failure>()

        val candidates = assetsDir.walkTopDown()
            .filter { it.isFile }
            .filter { it.extension.lowercase() in FileContainer.TARGET_EXTENSIONS }
            .toList()

        for (file in candidates) {
            val rel = file.relativeTo(assetsDir).invariantSeparatorsPath
            if (rel in skip) continue

            try {
                val plain = file.readBytes()
                if (plain.isEmpty()) continue

                // 已经是容器的不再套一层:嵌套容器需要运行期按顺序剥多层,
                // 而当前格式没有"层数"字段能表达这点。
                if (FileContainer.isContainer(plain)) continue

                // 加密在 app 侧(PayloadCrypto),容器封装在 core 侧(FileContainer.seal):
                // 前者含主密钥的加密方向,不该进用户 APK;后者是纯头部拼装。
                val seed = java.security.SecureRandom().nextInt()
                val cipher = PayloadCrypto.encrypt(plain, seed, FileContainer.SEGMENT)
                file.writeBytes(FileContainer.seal(cipher, seed))
                ok++
            } catch (e: Exception) {
                failures.add(EncryptResult.Failure(rel, e.message ?: e.javaClass.simpleName))
            }
        }

        return if (failures.isEmpty()) {
            EncryptResult.success(ok, "已加密 $ok 个脚本(LFC1 容器)")
        } else {
            EncryptResult.failure(failures, "${failures.size} 个文件加密失败")
        }
    }
}
