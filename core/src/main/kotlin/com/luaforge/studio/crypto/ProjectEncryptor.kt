package com.luaforge.studio.crypto

import androidx.annotation.Keep
import java.io.File

/**
 * 一次自定义加密步骤(构建期)。
 *
 * ## 设计意图
 *
 * 加密方案不该硬写进 `ApkBuilder` —— 那条构建流水已经有十几步,再塞进去
 * 会难以维护。这个接口让方案自己声明"给我一个目录、我把它换掉",
 * 排序、失败汇总、日志记录仍由构建流程统一负责。
 *
 * ## 实现约定
 *
 * 1. **只改 assets 里的文件**,不要碰 `settings.json`、图标等非脚本资源;
 * 2. 处理完要删除原文,否则产物里会同时存在明文与密文;
 * 3. 任何失败都必须让 [Result.ok] 为 false —— 静默降级到明文是最坏的结果,
 *    它会让"加密失效"变成不可发现的问题;
 * 4. 运行期必须能通过 [ScriptLoader] 读回自己写出的格式,二者要配套发布。
 *
 * 具体方案见 `devdoc/ENCRYPTION.md`。
 */
interface ProjectEncryptor {

    /**
     * 方案唯一标识,写进 `settings.json` 的 `encryptor.id`。
     *
     * 只允许小写字母、数字与短横线 —— 它会出现在构建日志与产物文件名里,
     * 带空格或大写会给自动化工具有制造歧义。
     */
    val id: String

    /**
     * 格式版本号,写进 `settings.json` 的 `encryptor.version`。
     *
     * 升级算法时**必须**递增:运行期靠它决定用哪套解密路径,也靠它判断
     * "这个包是用旧版打的、需要走只读兼容分支"。
     */
    val version: Int

    /**
     * 处理项目脚本。
     *
     * @param assetsDir 待处理的 assets 根目录
     * @param context   构建上下文状态(LuaState、跳过列表等)
     * @return 处理结果
     */
    fun encrypt(assetsDir: File, context: EncryptContext): EncryptResult
}

/**
 * 构建上下文:加密步骤可能需要知道的、但不由自己管理的东西。
 *
 * 刻意保持很小 —— 传得越多,方案与构建流程耦合越紧,将来越难替换。
 */
class EncryptContext(
    /**
     * 不参与加密的文件(相对路径,已归一化为 `/` 分隔)。
     *
     * 用户可能显式要求某些脚本保持明文(便于在产物里调试),加密步骤必须尊重它。
     */
    val skipFiles: Set<String>
)

/** 加密步骤的结果。 */
class EncryptResult(
    val ok: Boolean,
    /** 处理成功的文件数。 */
    val succeeded: Int = 0,
    /** 失败的文件与原因;ok 为 false 时至少有一条。 */
    val failures: List<Failure> = emptyList(),
    /** 供构建日志使用的一行摘要。 */
    val summary: String = ""
) {
    class Failure(val path: String, val reason: String)

    companion object {
        fun success(succeeded: Int, summary: String = "") =
            EncryptResult(ok = true, succeeded = succeeded, summary = summary)

        fun failure(failures: List<Failure>, summary: String = "") =
            EncryptResult(ok = false, succeeded = 0, failures = failures, summary = summary)
    }
}

/**
 * 脚本读取策略(运行期)。
 *
 * ## 为什么需要它
 *
 * 加密方案一旦落地,脚本就不再是"直接 `readBytes` 就能用"。所有加载路径 ——
 * `require`、`dofile`、`loadlayout` 读 `.aly` —— 都必须走同一个读取器,
 * 漏改一处就是运行时的 "attempt to load a binary chunk"。
 *
 * 把读取收敛到一个接口,是为了让"哪里读脚本"这件事只有一个答案。
 */
interface ScriptLoader {

    /**
     * 读取并解密一个脚本。
     *
     * @param path 脚本路径(绝对路径或相对项目根)
     * @return 可直接交给 `lua_load` 的字节(明文或字节码)
     * @throws Exception 文件不存在、校验失败、解密失败
     */
    fun load(path: String): ByteArray

    /**
     * 该方案是否能识别这个文件。
     *
     * 用于多方案共存:加载器按顺序询问,第一个认领的负责处理。
     * 默认实现认领一切 —— 单一方案时不必关心。
     */
    fun accepts(path: String): Boolean = true
}

/**
 * 加密方案的注册表。
 *
 * 构建期与运行期各持一份:构建期按 `settings.json` 里的 `encryptor.id` 找
 * [ProjectEncryptor],运行期找配套的 [ScriptLoader]。
 *
 * **找不到时明确报错**,不要静默回退到明文 —— 那会让加密方案失效得毫无声息。
 */
@Keep
object EncryptorRegistry {

    private val encryptors = LinkedHashMap<String, ProjectEncryptor>()
    private val loaders = LinkedHashMap<String, ScriptLoader>()

    @Synchronized
    @JvmStatic
    fun register(encryptor: ProjectEncryptor) {
        encryptors[encryptor.id] = encryptor
    }

    @Synchronized
    @JvmStatic
    fun register(id: String, loader: ScriptLoader) {
        loaders[id] = loader
    }

    @Synchronized
    @JvmStatic
    fun findEncryptor(id: String?): ProjectEncryptor? =
        if (id.isNullOrBlank()) null else encryptors[id]

    @Synchronized
    @JvmStatic
    fun findLoader(id: String?): ScriptLoader? =
        if (id.isNullOrBlank()) null else loaders[id]

    /** 已注册的构建期方案 id(供构建日志与 MCP 查询)。 */
    @Synchronized
    @JvmStatic
    fun encryptorIds(): List<String> = encryptors.keys.toList()

    /** 已注册的运行期加载器 id。 */
    @Synchronized
    @JvmStatic
    fun loaderIds(): List<String> = loaders.keys.toList()
}
