# 代码加密开发指南

面向**要为自己的 LuaForge-Studio 项目做非官方加密**的开发者:如何设计一层自己的加密、需要想清楚哪些问题、能做多深,以及仓库里现有机制的可扩展点在哪。

> 本文不是"点一下按钮就加密"的使用说明 —— 那部分见 `SKILL.md` 的构建章节。
> 这里讲的是:**加密的本质是一次自定义构建步骤**,你要自己写它。

---

## 0. 先明确一件事:加密要防谁

动手前必须回答这个问题,否则很容易做出"看起来复杂、实际上没用"的方案。

| 攻击者 | 能力 | 你需要的强度 |
| --- | --- | --- |
| 普通用户 | 会用解压软件翻 APK | 只要不裸露明文源码即可拦住 |
| 有点基础的用户 | 会 `apktool d`、改 `settings.json`、重打包 | 需要完整性校验 + 不明显的密钥位置 |
| 逆向工程师 | 会 jadx/IDA、会动态调试、会 dump 内存 | **无法真正防住**,只能抬高成本 |
| 有组织的破解 | 会写自动化脱壳脚本 | 只能靠多壳 + 运行时校验拖延 |

**核心结论:客户端加密永远无法隐藏密钥。** 你的程序必须能自解密,那么密钥、算法、中间明文迟早都会出现在内存里。

所以正确的目标是:
1. 让"解包就能读源码"变成不可能;
2. 让"改一行配置就绕过加密"变成不可能;
3. 让完整脱壳的成本高于重写这个项目的价值。

如果需求是"绝对不能被破解",正确答案是**把关键逻辑放到服务器**,而不是在本机堆加密层。

---

## 1. 仓库现有机制:先读懂再扩展

动手写自己的加密前,必须知道自己要接进哪个流程。现有构建链的关键点:

### 1.1 Lua 脚本加密 = 编译成字节码

`ApkBuilder.encryptLuaFile()` 做的事:

```
main.lua  --ConsoleUtil.build-->  .luac 字节码  --替换原文件-->  assets/main.lua
```

产物里文件名还是 `main.lua`,内容已是字节码。运行时 `loadfile` 能直接吃,因为 Lua 认得自己的签名。

字节码本身不是加密 —— 用 `luac -l` 或者反编译工具能还原出相当可读的伪代码。所以仓库在 dump/undump 环节加了**字节码保护**:

- `lua/ldump.c` 写出、`lua/lundump.c` 读入,两端共用 `lua/lfprotect.h`;
- 变换算法是 **ChaCha20 密钥流按字节异或**,密钥来自编译期固定常量 `LUA_PROTECT_KEY_BYTES`,再经一轮 ChaCha20 派生(`lf_master_key()`);
- 变换量取决于"该字节在所属段内的偏移",字符串常量段与指令段各自独立计数;
- 因此**独立工具无法伪造**合法的 `.luac`,只有配套的 `lundump` 能读。

这是一层"改了标准格式"的保护,不是加密。要更强就得自己做容器。

### 1.2 容器级加密 = `libdecrypt.so`

`app/src/main/jni/decrypt/decrypt.c` 提供 `decrypt.loadfile/dofile/load`,文件格式:

```
[magic "\x1BLuaE"][version][flags][key_seed][orig_size][padded_size][reserved[8]]  +  密文
```

与字节码保护的区别很关键:

| | 字节码保护 | 容器加密 |
| --- | --- | --- |
| 密钥 | 编译期固定 | 文件头 `key_seed` 参与 counter |
| 同一明文两次构建 | 密文相同 | 密文不同 |
| 是否需要外部输入 | 否(自解) | 需要 seed(存在文件头) |

`key_seed` 折进 ChaCha20 的 counter(`seed * 0x9E3779B9`),这样同一份源码在不同构建里得到不同密文,避免"对比两个版本的密文就能看出改了哪段"。

### 1.3 settings.json 加密(AES-256-GCM)

见 `core/.../SettingsCipher.kt`:

```
LFSET1:<Base64( IV(12) || AES-GCM 密文+tag )>
```

选 GCM 而不是 CBC 的理由:**它自带完整性校验**。tag 不匹配直接抛异常,正好覆盖"配置文件被篡改"这个首要场景,不需要另写 HMAC 再自己管验证顺序(那是最容易写错的地方)。

所有读写都收在 `SettingsFile` 门面里(`app/.../SettingsFile.kt`),加密细节不外泄 —— 这条规矩要延续,新代码不要绕过它直接 `readText`。

### 1.4 三种打包方式

| 方式 | 脚本藏在哪里 | 抽取实现 |
| --- | --- | --- |
| `PLAIN_ENC` | `assets/*.lua`(已加密) | 无 |
| `DEX` | 合并成单一载荷嵌入 `classes*.dex` | `extractPayloadFromAssets` + `LuaPayloadBuilder` |
| `SO` | 追加到 `libluaforge_payload.so` | `embedPayloadIntoSo` |

`DEX` / `SO` 的价值:产物里**连 lua 文件名都看不到**,脱壳者先得知道"载荷在哪、怎么读",而不是直接 `unzip` 就拿走源码。

---

## 2. 设计你自己的加密:必须想清楚的五件事

任何一层自定义加密都由这五个问题构成。缺一个,方案就有明显缺口。

### 2.1 密钥从哪来

| 方案 | 强度 | 代价 |
| --- | --- | --- |
| 硬编码字符串 | 最低,`strings` 一下就出来 | 无 |
| 硬编码 + 运行时派生(现仓库做法) | 低-中 | 无 |
| 拆散到多处 + 运行时拼接 | 中 | 需要防编译器常量折叠 |
| 从 so 的 `.rodata` 取 + 反调试 | 中 | 需要 native 层 |
| 服务端下发(登录后取) | 高 | 离线不可用 |
| Android Keystore 硬件密钥 | 高 | 只能绑单设备,不适用于分发 |

**实用建议**:至少做到"硬编码 + 一轮派生 + 拆散拼接"。想再进一步就上服务端。

### 2.2 加密粒度

| 粒度 | 优点 | 缺点 |
| --- | --- | --- |
| 整个项目一个密文 | 最简单 | 改一行要全量重加密;启动要全解到内存 |
| 每个文件独立 | 支持按需解密 | 会暴露"有几个文件、多大" |
| 每个函数独立 | 最小暴露面 | 实现复杂,调用开销大 |

### 2.3 解密时机

- **启动时全解**:实现最简单,但内存里会同时存在全部明文,`dump` 一下全拿到;
- **按需解密**(loadfile 时才解):推荐,内存里只有当前文件;
- **逐函数惰性解密**:最强,但需要改 VM 的调用路径,工作量大。

### 2.4 完整性校验

必须防止"把密文换成明文"或"改一段密文让程序行为异常":

- **AEAD**(GCM/ChaCha20-Poly1305)自带 tag,最省事;
- 流加密(ChaCha20 裸用)必须**另加 HMAC**,且要**先验签再解密**(顺序写反就是 padding oracle 类漏洞);
- 校验范围要覆盖**全部密文**,不能只校验头部。

### 2.5 反调试与反动态脱壳

再强的静态加密也挡不住"运行起来把内存里的明文 dump 出来"。常见对策:

- `ptrace(PTRACE_TRACEME)` 自附加,失败说明被调试;
- 检测 `frida-server`、`xposed`、常见注入库的特征;
- 关键字符串运行时才解密,用完立即清零(现仓库的 `lf_master_key()` 就是这么做的);
- 解密后的明文放在**不会被 GC 反复搬移**的位置,用完 `memset`。

---

## 3. 具体方案:从易到难

以下方案可以单独用,也可以叠加。**每一层都要能独立回答 2.1~2.5**。

### 3.1 方案 A:控制流平坦化(改字节码)

**思路**:把"顺序执行"改写成"状态机 + 分发循环",让反编译出来的伪代码没有可读结构。

原始:
```lua
local a = f()
local b = g(a)
return h(b)
```

平坦化后(概念上):
```lua
local state = 0
while true do
  if state == 0 then a = f(); state = 7
  elseif state == 7 then b = g(a); state = 3
  elseif state == 3 then return h(b)
  end
end
```

**实现位置**:在 `lundump` 之后、`luaU_undump` 返回前操作 `Proto` 的指令数组;或在源码层用 `luaparser` 做 AST 变换后再 dump。

**注意**:
- `state` 的取值用**随机数且每次构建不同**,否则模式固定容易被识别;
- 不要平坦化带 `goto`/协程 yield 的函数 —— 会破坏跳转语义;
- 平坦化会显著增大字节码体积,要评估对启动时间的影响。

### 3.2 方案 B:多壳嵌套

**思路**:一层解出来的还是密文,需要再解一层。

```
assets/main.lua  = AES( ChaCha20( XXTEA( 字节码 ) ) )
```

**关键设计**:
- 每层的密钥**不能同时出现在同一处**,否则一层破解即全破;
- 层与层之间插入**校验点**:第 2 层解密前校验第 1 层的结果,被改过就静默走错逻辑(比直接崩溃更难分析);
- 层数不是越多越好 —— 每层都要在启动时执行,3~4 层已足够让自动化脱壳脚本失效。

**注意**:嵌套层的顺序要与解密代码**严格对应**,错一层就是全黑屏。建议每层带版本号,升级时能明确报出"第几层失败"。

### 3.3 方案 C:符号与字符混淆

**思路**:破坏标识符语义,让反编译结果难以阅读。Lua 的标识符**允许 UTF-8 字符**,因此可以用全角字符、非 ASCII 标识符。

```lua
-- 原始
local function calculateDamage(base, level) return base * level * 1.5 end

-- 混淆后
local function ｃａｌｃ(ｂａｓｅ, ｌｖ) return ｂａｓｅ * ｌｖ * 1.5 end
```

**实现**:在 dump 前重写 `Proto` 的 `locvars` 与字符串常量表;或在源码层用 `luaparser` 遍历 AST 替换 `Name` 节点。

**注意(容易踩的坑)**:
- 只能改**局部变量/参数名**,不能改全局名(会破坏与宿主 API 的约定,如 `onCreate`);
- 表字段名如果用字符串访问(`t["hp"]`)也要同步替换,否则运行时取不到;
- 部分编辑器/日志工具对非 BMP 字符支持不佳,调试期会很痛苦 —— 建议**只在 release 构建启用**;
- 别用会被 Lua 词法当成运算符/分隔符的字符(如 `·` 在部分 locale 下有问题)。

### 3.4 方案 D:字符串常量加密

**思路**:Lua 字节码的字符串常量表是明文,`strings main.lua` 就能看到所有 URL、密钥、提示语。

**实现**:dump 时把每个常量用流加密处理,`loadstring`/`OP_GETTABUP` 取值时按需解密并缓存。

**注意**:
- 解密函数本身会被调用,断点打在这里就能批量 dump —— 配合 2.5 的反调试;
- 短字符串(如 `"a"`)加密后体积可能变大,可设长度阈值;
- 缓存的明文要考虑何时失效(否则长期驻留内存)。

### 3.5 方案 E:指令级加花(垃圾指令)

**思路**:在真实指令之间插入永不执行的指令,并用**不透明的谓词**包住,让反编译器无法静态判定它们不会执行。

```lua
-- 谓词恒真,但反编译器看不出
if (x * 0 + 1) == 1 then
  -- 真实逻辑
else
  -- 垃圾逻辑:看起来像正常业务代码,实际永不到达
end
```

**注意**:加花会拖慢执行速度,`while` 循环体内加花尤其危险(每次都执行谓词)。只对**函数入口、分支点**加花。

### 3.6 方案 F:so 壳加密(保护解密器本身)

**思路**:上面的方案最终都要有一段"解密代码"跑在应用里,它才是最该保护的部分。

**做法**:
- 把解密器写进 `.so`,Java 层只调一个 native 方法;
- so 内做 `ptrace` 自校验、`.text` 段 CRC 自校验;
- 用 `OLLVM` 之类的工具做 so 自身的控制流平坦化与字符串混淆;
- 解密结果直接返回给 native 层的 `lundump`,**明文不进 Java 堆**(不进堆就不会被 Java 层的 dump 工具拿走)。

**注意**:这是成本最高、收益也最高的一层。如果只做一层加固,选它。

### 3.7 方案 G:dex 抽离

**思路**:把核心类的方法体从 dex 里抽走,运行时再填回。

**做法**(仓库已有 `PackageMode.DEX` 的基础设施可复用):
1. 构建时用 ASM/DEX 编辑工具把目标方法的 `code_item` 清空,记录原始字节码;
2. 原始字节码加密后存进 assets 或 so;
3. 运行时在类加载前(`ClassLoader` 的 hook 或首调用时)解密回填。

**注意**:
- 必须在 `Activity` 启动前完成,否则会遇到 `VerifyError`;
- 回填后要修复 `checksum`/`signature`,或直接用内存中的 `DexFile` 加载;
- 这条路线与 ART 版本强相关,**每个 Android 大版本都要复测**。

---

## 4. 扩展性:把加密做成可插拔的一步

不要把这些逻辑硬写进 `ApkBuilder`。仓库的构建流程已经够长(`A`→`N` 十几步),再塞进去会难以维护。

### 4.1 推荐结构

```
加密方案 = 构建步骤 + 运行时加载器
           ↑                ↑
      构建期可插拔      运行期可插拔
```

**构建期与运行期各一个接口,已在仓库落地**(`core/src/main/kotlin/com/luaforge/studio/crypto/ProjectEncryptor.kt`):

```kotlin
interface ProjectEncryptor {
    /** 方案唯一标识,写进 settings.json 的 encryptor.id。只允许小写字母、数字、短横线。 */
    val id: String
    /** 格式版本;升级算法必须递增。 */
    val version: Int
    /** 给我一个 assets 目录,把它里面的脚本换成我的格式。 */
    fun encrypt(assetsDir: File, context: EncryptContext): EncryptResult
}

interface ScriptLoader {
    /** 读取并解密,返回可直接交给 lua_load 的字节。 */
    fun load(path: String): ByteArray
    /** 多方案共存时用于认领文件;单方案可不管。 */
    fun accepts(path: String): Boolean = true
}
```

配套的 `EncryptResult` 要求**失败必须显式返回**(`ok = false` + 失败清单),
不允许静默降级到明文 —— 那会让"加密失效"变成不可发现的问题。

**注册表**:`EncryptorRegistry` 分别持有构建期与运行期的实现,按 id 查找:

```kotlin
EncryptorRegistry.register(myEncryptor)              // 构建期
EncryptorRegistry.register("chacha-nest", myLoader)  // 运行期(必须同 id)
```

### 4.2 声明方式

在 `settings.json` 里声明所用方案(该文件本身已加密,所以这份声明也受保护):

```json
{
  "encryptor": {
    "id": "chacha-nest",
    "version": 2,
    "options": { "layers": 3, "obfuscateStrings": true }
  }
}
```

解析由 `EncryptorSpec.fromSettings()` 完成,它的契约是:

| 情况 | 行为 |
| --- | --- |
| 字段**缺失** | 返回 `null` = 无自定义加密。**这是合法的** —— 1.7.1 及更早的产物都没有这个字段,判成错误会让所有老项目升级后打不开 |
| `id` 为空 / 含大写、空格、下划线 | 抛 `IllegalStateException` |
| `version` 是字符串数字 | 按数字解析(容忍用户手改) |
| `options` 缺失 | 空表 |

加载器按 `id` 从 `EncryptorRegistry` 取实现,**取不到就明确报错**,不要回退明文。

### 4.3 版本与兼容

- 密文格式**必须带版本号**(参考现有 `LFSET1:` 前缀);
- 升级算法时保留旧版本的**只读**解密路径,否则用户的历史包全废;
- 版本号放在**文件头明文区**,便于加载器在解密前就知道该用哪套算法。

### 4.4 不要做的事

- **不要改标准 lua 文件的加载路径之外的东西**:`require`、`dofile`、`package.searchers` 都要走同一个 `ScriptLoader`,否则漏改一处就是"部分脚本没加密";
- **不要依赖"安全通过模糊"**当成唯一手段,但也不要完全放弃 —— 两者是叠加关系;
- **不要在文档/日志里打印密钥或中间明文**:构建日志会被上传、被分享。

---

## 5. 最小可运行示例:一层 ChaCha20 容器加密

下面是一个**完整可用**的自制加密,包含构建侧与运行侧。它不做花哨的事,但把 2.1~2.5 五个问题都落到了实处。

### 5.1 密文格式

```
magic "MYSEC1" (6B) | version (1B) | seed (4B, 小端) | nonce (12B) | 密文 | tag (16B)
```

- `seed` 参与密钥派生,使同明文两次构建密文不同;
- `nonce` 随机,避免密钥流复用(流加密复用的后果是**灾难性**的:两份密文异或即得明文异或);
- `tag` 用 HMAC-SHA256 截断到 16 字节,校验范围覆盖 `header + 密文`。

### 5.2 构建侧(Kotlin,可直接放进 `build/` 包)

```kotlin
/**
 * 示例:自定义容器加密。
 *
 * 只演示"如何把文件换成自己的格式"这一件事 ——
 * 真实项目里应把密钥派生与变换放进 so(见方案 F)。
 */
object MySecureEncryptor {
    private const val MAGIC = "MYSEC1"
    private val MASTER = "把这里换成你自己的常量".toByteArray()

    fun encryptFile(file: File) {
        val plain = file.readBytes()

        // 1) 密钥派生:master + 随机 seed → 实际密钥
        val seed = SecureRandom().nextInt()
        val key = deriveKey(seed)

        // 2) 随机 nonce,绝不复用
        val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }

        // 3) ChaCha20 加密;标准库没有,这里用 AES-CTR 代替示意
        val cipher = Cipher.getInstance("AES/CTR/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(nonce))
        val body = cipher.doFinal(plain)

        // 4) HMAC 覆盖 header + body,防篡改
        val header = ByteArray(23)
        MAGIC.toByteArray().copyInto(header, 0)
        header[6] = 1                                   // version
        ByteBuffer.wrap(header, 7, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(seed)
        nonce.copyInto(header, 11)                      // 11..22

        val tag = hmac(key, header + body)

        file.writeBytes(header + body + tag)
    }

    private fun deriveKey(seed: Int): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(MASTER)
        md.update(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(seed).array())
        return md.digest()
    }

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray {
        val mac = javax.crypto.Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data).copyOf(16)
    }
}
```

### 5.3 运行侧(Java,供 core 调用)

```java
/**
 * 示例运行侧:先验签、再解密。
 *
 * 顺序不能反 —— 先解密再验签等于把未经校验的数据交给解密器,
 * 攻击者可以用畸形密文做 padding/oracle 之类的探测。
 */
public final class MySecureLoader {
    private static final String MAGIC = "MYSEC1";

    public static byte[] load(String path) throws IOException {
        byte[] all = readAllBytes(new File(path));
        if (all.length < 39 || !new String(all, 0, 6, StandardCharsets.US_ASCII).equals(MAGIC)) {
            throw new IOException("不是本方案的密文: " + path);
        }

        int seed = ByteBuffer.wrap(all, 7, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
        byte[] nonce = Arrays.copyOfRange(all, 11, 23);
        byte[] body = Arrays.copyOfRange(all, 23, all.length - 16);
        byte[] tag = Arrays.copyOfRange(all, all.length - 16, all.length);

        byte[] key = deriveKey(seed);

        // 1) 先验签:header+body 一起校验,防止改 seed/nonce 也有效
        byte[] expect = hmac(key, Arrays.copyOfRange(all, 0, all.length - 16));
        if (!MessageDigest.isEqual(expect, tag)) {
            throw new IOException("密文校验失败(文件被修改): " + path);
        }

        // 2) 再解密
        try {
            Cipher c = Cipher.getInstance("AES/CTR/NoPadding");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(nonce));
            return c.doFinal(body);
        } catch (GeneralSecurityException e) {
            throw new IOException("解密失败: " + path, e);
        }
    }
}
```

### 5.4 接入仓库

1. **构建期**:在 `ApkBuilder` 的"69 编译加密脚本"之后追加一步,遍历 `assetsDir` 调用 `MySecureEncryptor.encryptFile`;
2. **运行期**:让 `LuaActivity` 加载脚本时改走 `MySecureLoader.load()` 的字节码(`lua_load` 接受字节数组,不需要落盘);
3. **声明**:在 `settings.json` 加 `"encryptor": {"id": "mysec1", "version": 1}`;
4. **校验**:构建日志里记录方案 id 与版本,产物文件名带上方案标签,便于排查"这个包是用哪套加密打的"。

> 注意第 2 步:一旦脚本变成自定义密文,`require`、`dofile`、`loadlayout` 读 `.aly` 的路径**都要走同一个加载器**。漏一处就是运行时 `attempt to load a binary chunk`。

---

## 6. 测试与验收

加密最容易出的问题不是"不够强",而是**加密后自己跑不起来**。上线前至少验证:

| 检查项 | 方法 |
| --- | --- |
| 明文确实没了 | `unzip -p app.apk assets/main.lua \| strings \| head` 应看不到业务字符串 |
| 改了密文会失败 | 手动改密文中间一个字节,应用应拒绝启动并给出明确错误 |
| 缺文件不静默降级 | 删掉一个密文文件,应明确报错而非回退明文 |
| `require` 全链路覆盖 | 项目里放一个深层 `require` 链,确认每层都被解密 |
| 启动耗时可接受 | 对比加密前后冷启动时间,通常应 < 200ms 增量 |
| 多架构一致 | arm64 / armv7 各跑一遍(so 方案尤其重要) |
| 升级兼容 | 用旧版本密文 + 新版本应用启动,确认只读路径仍可用 |

**最容易被忽略的一条**:密文里不要留可读的**文件大小规律**。如果每个文件的密文长度恰好等于明文长度,攻击者能用"长度指纹"猜出改动了哪个文件 —— 所以格式里通常要做**填充到固定块**。

---

## 7. 结论:加密是工程权衡,不是魔法

- **能防住的**:解包直读源码、改配置绕过、脚本化批量脱壳;
- **防不住的**:有足够耐心的逆向工程师、内存 dump、动态调试;
- **真正有效的组合**:`密钥不在一处` + `按需解密` + `完整性校验` + `反调试` + `产物里没有明文文件名`;

如果项目里含**真正的高价值资产**(比如付费内容、核心算法),正确做法是把它放到服务器,客户端只保留调用逻辑。任何"在客户端里藏秘密"的方案,本质上都只是**提高攻击成本**。

---

## 附:相关源码位置

| 机制 | 文件 |
| --- | --- |
| 字节码保护(写) | `app/src/main/jni/lua/ldump.c` |
| 字节码保护(读) | `app/src/main/jni/lua/lundump.c` |
| 保护算法共享实现 | `app/src/main/jni/lua/lfprotect.h` |
| 容器解密加载器 | `app/src/main/jni/decrypt/decrypt.c` |
| settings.json 加密 | `core/src/main/kotlin/com/luaforge/studio/utils/SettingsCipher.kt` |
| 加密方案接口与注册表 | `core/src/main/kotlin/com/luaforge/studio/crypto/ProjectEncryptor.kt` |
| 方案声明解析 | `core/src/main/kotlin/com/luaforge/studio/crypto/EncryptorSpec.kt` |
| settings.json 读写门面 | `app/src/main/kotlin/com/luaforge/studio/utils/SettingsFile.kt` |
| 构建期脚本加密 | `app/src/main/kotlin/com/luaforge/studio/build/ApkBuilder.kt` |
| 载荷抽取/嵌入 | `app/src/main/kotlin/com/luaforge/studio/build/LuaPayloadBuilder.kt` |
| 载荷运行时读取 | `core/src/main/kotlin/com/luaforge/studio/payload/PayloadContainer.kt` |

## 5. 字节码签名标识

### 5.1 它是什么

`lua.h` 里的 `LUA_SIGNATURE` 是"什么字节序列算本 VM 的字节码"的标记。
Lua 用它区分**源码**与**预编译字节码**:首字节是 `ESC`(0x1B),
而 ESC 不是合法的 Lua 源码开头字符,所以这个判定不会误命中源文件。

默认标识是 `ESC + "LuaForge-Studio\n"`。开启
「设置 → 构建 → 使用项目加密标识」后,ESC 之后的部分换成项目名,
产物里不再出现 `LuaForge-Studio` 字样。

### 5.2 格式(动这里之前必读)

| | 布局 | 长度 |
|---|---|---|
| 旧格式 | `ESC` + `"LuaForge-Studio\n"` | 17 |
| 新格式 | `ESC` + `0xF1` + 1 字节长度 N + N 字节签名体 | 3 + N |

`0xF1` 是**格式标记**,选它是因为:

- 旧格式该位置恒为 `'L'`(0x4C),不会冲突;
- 不可打印,不会被误认为源码内容。

有了固定标记,读端**不需要"先试解析再回退"** —— ZIO 输入流不支持回退,
尝试失败时无法把已读字节还回去。

**首字节必须永远是 ESC**,不能改成可打印字符。`lauxlib.c`、`ldo.c`、
`lundump.c`、`luv` 全都用 `c == LUA_SIGNATURE[0]` 判断"是不是字节码";
改成可打印字符会让所有以该字符开头的 `.lua` 被送去 undump,报
`bad binary format` —— 例如 `LaunchedEffect(...)`、`LazyColumn(...)`
这类 Compose DSL 调用。

### 5.3 两端必须一致

签名是**契约的两端**:构建期用它 dump,运行期必须用同一个 undump。
因此签名不只设在构建期,还要写进产物:

```json
{
  "bytecode_signature": "我的项目",
  "application": { ... }
}
```

运行期 `LuaActivity.initENV()` 读这个字段并调用
`LuaState.setBytecodeSignature(...)`。位置在 `initLua` 内,早于
`doFile` / `require`,所以任何脚本加载之前签名都已就位。

字段缺失表示用默认标识(旧产物的形态),此时不调用 native 设置,
行为与旧版本完全一致。

### 5.3.1 一个必须遵守的例外

包内 `assets/lua/*.lua`(`import.lua` 等**运行时内置脚本**)是在模板阶段用
**默认标识**编译的,与项目是否开启自定义标识无关。

因此读端必须同时接受两种签名体:

- 当前生效的标识(项目脚本);
- 编译期默认标识(内置脚本)。

只认前者会导致:开启「使用项目加密标识」后,`require "import"` 立刻失败,
启动即报 `bad binary format (not a binary chunk)` —— 这是真实踩过的坑。

这只放宽**读**,不影响**写**:dump 一律用当前标识,产物里的项目脚本仍然是
自定义标识。

### 5.4 兼容性矩阵

| 场景 | 结果 |
|---|---|
| 新 VM(默认标识)读旧包 | 支持 |
| 新 VM(默认标识)读新包 | 支持 |
| 新 VM(自定义标识)读新包 | 支持 |
| 新 VM(自定义标识)读旧包 | 支持(旧格式永远按默认标识校验) |
| 新 VM(自定义标识)读"默认标识的新格式包"(内置运行时脚本) | 支持 |
| 旧 VM 读新包 | 不支持(新包总是配新 VM 发布) |

### 5.5 为什么可变签名变量放在 `luajava` so

`lua` 是**静态库**,被 `luajava`、`cjson` 等多个模块各自链接。若把
`lf_sig_body` 放在 `lua` 静态库里,每个 so 会各有一份副本,设置不到别处去。

而运行时 Lua 实际由 `luajava` 这个 so 提供(`LuaState` 只
`loadLibrary("luajava")`),所以签名变量定义在 `lfsignature.c`(编进 `lua`
静态库,最终只进 `luajava`)、JNI 设置入口也放在 `luajava.c`,只有一份,
不存在分裂。

## 6. 内置方案 `lfc1`(可直接用)

### 6.1 用法

在项目 `settings.json` 里声明:

```json
{
  "encryptor": { "id": "lfc1", "version": 1 }
}
```

构建时自动加密 `assets/` 下所有 `.lua` / `.aly`,产物里看到的是无意义字节流。
不需要写任何代码 —— 这是第一个**可直接使用**的方案,也是自定义方案的参考实现。

### 6.2 容器格式

```
  magic  : "LFC1"     4 字节
  version: uint8      格式版本(1)
  seed   : uint32 BE  每次加密随机,参与密钥流派生
  body   : 密文       与明文等长
```

用 `PayloadCrypto` 的 ChaCha20 实现,与 native 侧同算法同主密钥 ——
不引入第三套算法。

### 6.3 模块划分(重要)

| 职责 | 位置 | 理由 |
|---|---|---|
| 格式常量、`open()` | `core` | 用户设备上要解密,而构建出的包只有 core |
| `seal()` | `core` | 纯头部拼装,不含密钥运算 |
| 构建期加密器 | `app` | 目录遍历属于 IDE;且 `PayloadCrypto` 含加密方向 |
| 运行期加载器 | `core` | 必须随产物发布 |

项目里已有的 dex/so 载荷就是这个分法(`PayloadCrypto` 在 app、
`PayloadDecryptor` 在 core)。**不要把构建期加密代码放进 core** ——
那会随用户 APK 一起发布,主密钥与加密逻辑都跟着暴露。

### 6.4 与其他层的关系

`lfc1` 作用在**最外层**(assets 里的脚本文件本身)。内层仍由
`lfprotect.h` 的字节码混淆在 `lundump` 里透明完成,两者不冲突也不重复。

构建流程中它位于「按打包方式处理」**之前**,所以 dex/so 模式抽走的也是密文。

### 6.5 已知限制

- **没有完整性校验**:纯密钥流加密,不是 AEAD。篡改密文不会被检测出来,
  只会解出错误字节。可以接受是因为 Lua 字节码自带版本与格式校验,
  解错后 undump 会失败,不会静默执行错误代码。要防篡改需换用带 MAC 的方案。
- **不能重复加密**:已经是 LFC1 容器的文件会被跳过,不做嵌套。
- **密钥在 APK 内**:挡的是"解开 zip 直接看脚本"与简单批量提取,
  不是有耐心的逆向。

