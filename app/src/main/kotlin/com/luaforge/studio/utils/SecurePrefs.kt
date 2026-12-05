package com.luaforge.studio.utils

/**
 * DataStore 里**敏感字符串**的透明加解密。
 *
 * ## 保护什么
 *
 * - `mcpToken`:MCP 服务的访问令牌,拿到它就能驱动编辑器读写项目;
 * - `sign_store_password` / `sign_key_password`:用户自定义签名的口令。
 *
 * 这些值目前存在 DataStore(明文 XML/Preferences)。root 设备或有备份权限的
 * 应用可以直接读出来 —— 对签名口令来说,泄漏等于把私钥交出去。
 *
 * ## 为什么不用 EncryptedSharedPreferences
 *
 * `androidx.security:security-crypto` 长期停留在 alpha/beta,且其 1.1 版本
 * 曾因 Tink 依赖问题被大量项目回退。为一个"加密几个字符串"的需求引入
 * 整套库与它的传递依赖,收益不划算。
 *
 * 这里复用已经过验证的 [SettingsCipher](AES-256-GCM + 随机 IV + tag 校验),
 * 只加一层"值级"包装:
 *
 * - 写入时加密,读取时解密;
 * - 明文历史值(升级前写入的)原样返回,首次写回时自动转为密文;
 * - 解密失败(换机恢复备份、文件被改)返回空串而不是抛异常 ——
 *   一个坏掉的令牌不该让整个设置页崩掉。
 *
 * ## 边界
 *
 * 这**不是** Keystore 级别的保护:密钥仍在 APK 里,能逆向的人可以还原。
 * 它防的是"普通应用或人直接读文件"这个最常见的泄漏面。要做到更强,
 * 得把密钥放进 Android Keystore —— 但那样备份恢复到新设备后就解不开了,
 * 对"用户换机"这个场景是净损失。
 */
object SecurePrefs {

    /**
     * 加密一个待写入 DataStore 的值。
     *
     * 空串不加密:保持"未设置"的语义,避免设置页把空值显示成密文。
     */
    @JvmStatic
    fun seal(plain: String): String =
        if (plain.isEmpty()) "" else SettingsCipher.encrypt(plain)

    /**
     * 解密从 DataStore 读到的值。
     *
     * 同时兼容明文(升级前的历史数据)与密文,解密失败时返回空串。
     */
    @JvmStatic
    fun open(stored: String?): String {
        if (stored.isNullOrEmpty()) return ""
        if (!SettingsCipher.isEncrypted(stored)) return stored
        return try {
            SettingsCipher.decrypt(stored)
        } catch (e: Exception) {
            LogCatcher.w("SecurePrefs", "敏感设置解密失败,按未设置处理: ${e.message}")
            ""
        }
    }
}
