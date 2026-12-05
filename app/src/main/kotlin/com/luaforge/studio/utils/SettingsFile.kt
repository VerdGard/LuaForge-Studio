package com.luaforge.studio.utils

import org.json.JSONObject
import java.io.File

/**
 * 项目 `settings.json` 的唯一读写入口。
 *
 * ## 为什么必须有这一层
 *
 * 1.7.1 起 `settings.json` 在**落盘时加密**(见 [SettingsCipher])。加密一旦引入,
 * "读"与"写"就不再对称:
 *
 * - 读:要同时接受明文(老项目、手工改过的文件)和密文;
 * - 写:必须一律写成密文。
 *
 * 如果任由各处直接 `file.readText()` / `file.writeText()`,只要漏一处就会
 * 出现"IDE 里改了设置但运行时不生效"(写明文、读不解密)或
 * "运行时读不出配置"(读明文逻辑撞上密文)这类难查的问题。
 *
 * 因此所有设置读写都走这里,加密细节不外泄。
 *
 * ## 使用约定
 *
 * ```kotlin
 * val map = SettingsFile.readAsMap(file) ?: return   // 解析失败返回 null
 * map["versionName"] = "1.2.0"
 * SettingsFile.write(file, JSONObject(map).toString(4))
 * ```
 *
 * 不要为了"看一眼"而绕过本类——那会让加密形同虚设。
 */
object SettingsFile {

    /**
     * 读取并解密,返回原始文本。
     *
     * @return 明文 JSON 字符串;文件不存在或无法读取时抛出异常
     */
    @JvmStatic
    fun readText(file: File): String = SettingsCipher.decrypt(file.readText(Charsets.UTF_8))

    /**
     * 读取并解析为 Map。
     *
     * @return 解析结果;文件不存在、内容损坏或解密失败时返回 null
     */
    @JvmStatic
    fun readAsMap(file: File): MutableMap<String, Any?>? = try {
        if (!file.isFile) {
            null
        } else {
            JsonUtil.parseObject(readText(file)).toMutableMap()
        }
    } catch (e: Exception) {
        LogCatcher.e("SettingsFile", "读取 settings.json 失败: ${file.absolutePath}", e)
        null
    }

    /**
     * 加密写入。
     *
     * 先写临时文件再改名:写在原文件上时若进程中途被杀,会留下半个 JSON,
     * 整个项目就再也打不开设置了。
     */
    @JvmStatic
    fun write(file: File, plainJson: String) {
        val encrypted = SettingsCipher.encrypt(plainJson)
        // parentFile 可能为 null(相对路径文件),此时直接覆盖写
        val parent = file.parentFile
        if (parent == null) {
            file.writeText(encrypted, Charsets.UTF_8)
            return
        }
        val tmp = File(parent, file.name + ".tmp")
        tmp.writeText(encrypted, Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            // rename 在某些文件系统上会失败(目标已存在),退回覆盖写
            file.writeText(encrypted, Charsets.UTF_8)
            tmp.delete()
        }
    }

    /**
     * 以"读 → 改 → 写回"的原子方式更新。
     *
     * @param mutate 接收可变的 Map,就地修改即可
     * @return 是否成功(读取失败或写盘失败时为 false)
     */
    @JvmStatic
    fun update(file: File, mutate: (MutableMap<String, Any?>) -> Unit): Boolean {
        val map = readAsMap(file) ?: return false
        return try {
            mutate(map)
            write(file, JSONObject(map).toString(4))
            true
        } catch (e: Exception) {
            LogCatcher.e("SettingsFile", "写入 settings.json 失败: ${file.absolutePath}", e)
            false
        }
    }
}
