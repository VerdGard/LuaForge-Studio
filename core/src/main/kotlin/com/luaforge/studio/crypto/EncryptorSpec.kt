package com.luaforge.studio.crypto

/**
 * `settings.json` 里的加密方案声明(运行时视图)。
 *
 * ## 为什么要把方案写进配置
 *
 * 密文本身是自描述的(有 magic 与 version),但**加载器**需要一个入口去
 * 知道"该用哪个解密实现"。把方案 id 写进 `settings.json` 有两个好处:
 *
 * 1. 加载器不必靠"试错"来判断格式 —— 试错会在方案升级期产生难以定位的
 *    静默失败;
 * 2. 同一个项目可以在不同构建里用不同方案(比如灰度验证新方案),
 *    而产物自己能说清用的是哪个。
 *
 * ## 字段
 *
 * ```json
 * {
 *   "encryptor": {
 *     "id": "chacha-nest",
 *     "version": 2,
 *     "options": { "layers": 3 }
 *   }
 * }
 * ```
 *
 * ## 与历史版本的关系
 *
 * `encryptor` 缺失表示"没有自定义加密"(1.7.1 及更早的产物都是这种)。
 * **这种情况是合法的**,不能按错误处理 —— 否则所有老项目升级后都打不开。
 * 只有在 `encryptor` 存在但 `id` 未知时才是真正的错误。
 *
 * @param id      方案标识,对应 [ProjectEncryptor.id] / [ScriptLoader] 注册键
 * @param version 格式版本;0 表示未声明
 * @param options 方案自定义参数(由方案自己解释,框架不碰)
 */
data class EncryptorSpec(
    val id: String,
    val version: Int = 0,
    val options: Map<String, Any?> = emptyMap()
) {
    companion object {

        /** `settings.json` 里的字段名。 */
        const val FIELD = "encryptor"

        /**
         * 从解析后的 settings Map 读取声明。
         *
         * @return 未声明时返回 null(表示无自定义加密,合法)
         * @throws IllegalStateException 声明存在但格式非法
         */
        @JvmStatic
        fun fromSettings(settings: Map<String, Any?>?): EncryptorSpec? {
            val raw = settings?.get(FIELD) ?: return null

            @Suppress("UNCHECKED_CAST")
            val map = raw as? Map<String, Any?>
                ?: throw IllegalStateException(
                    "settings.json 的 $FIELD 必须是对象,实际是 ${raw.javaClass.simpleName}"
                )

            val id = (map["id"] as? String)?.trim().orEmpty()
            if (id.isEmpty()) {
                throw IllegalStateException("settings.json 的 $FIELD.id 不能为空")
            }
            if (!ID_PATTERN.matches(id)) {
                throw IllegalStateException(
                    "settings.json 的 $FIELD.id 只允许小写字母、数字与短横线: $id"
                )
            }

            val version = when (val v = map["version"]) {
                null -> 0
                is Number -> v.toInt()
                is String -> v.toIntOrNull() ?: 0
                else -> 0
            }

            @Suppress("UNCHECKED_CAST")
            val options = (map["options"] as? Map<String, Any?>) ?: emptyMap()

            return EncryptorSpec(id = id, version = version, options = options)
        }

        /** 写入声明所需的 Map(供构建期回写 settings.json)。 */
        @JvmStatic
        fun toMap(spec: EncryptorSpec): Map<String, Any?> = mapOf(
            "id" to spec.id,
            "version" to spec.version,
            "options" to spec.options
        )

        private val ID_PATTERN = Regex("^[a-z0-9][a-z0-9-]{0,62}$")
    }
}
