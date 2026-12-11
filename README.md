# 更新日志

## 1.7.1

### 界面

- **MCP 页关闭态改为「调暗 + 禁止编辑」,并按功能拆卡**(详见下方同名条目)
  - 开关关闭时不再隐藏内容,而是把各卡片内容降到 38% 不透明度并吞掉点击/输入,
    总开关本身保持原色可点;`LazyColumn` 不受影响,关闭状态仍可上下滑动
  - 理由:隐藏会让开关切换时页面高度剧变、也看不出有哪些能力可开
- **崩溃记录默认折叠**:出问题才看的诊断信息不该在浏览设置时占一整屏
- **新建项目支持随机名称 / 随机包名**
  - 项目名、包名输入框右侧各加一个随机按钮(自绘单段圆弧 + 箭头的刷新符号,随主题取色)
  - 项目名:26 个字母随机 4~6 位,首字母大写
  - 包名:`com.<随机 4~6 字母>.<随机 4~6 字母>`
- **构建方式迁入设置,并与 CPU 架构统一为胶囊分段选择器**
  - 「普通加密 / 封装进 dex / 封装进 so」从构建弹窗移到「设置 → 构建」,更名「构建方式」
  - CPU 架构与构建方式改用同一套胶囊控件:滑块 280ms 缓动平移、文字颜色随位置插值、
    配色全部取自主题(自动适配深色模式),段数由选项数决定
  - 顺带删掉了构建弹窗里的打包方式单选与对应的三行说明,弹窗只保留构建类型
- **构建类型按项目记忆**:上次选 Debug 的项目,重启后再构建仍是 Debug;不同项目互不影响
- **构建项目弹窗改用胶囊分段**
  - 三选一(跟随项目 / Debug / Release)从三张单选卡片改为胶囊,说明文字只显示当前选中项
  - 顺带修掉选项标签借用「构建类型」这个标题文案的问题,新增「跟随项目」短标签
- **输入框统一单行**
  - 新建项目:项目名、包名输入框加 `singleLine`(多行会撑高输入框,让右侧随机按钮与文本错位)
  - 项目属性:图标路径、minSdk / targetSdk 下拉、权限搜索框原先都漏了 `singleLine`,一并补齐
    (该页 8 个输入框现已全部为单行)
- **构建辅助开关**(设置 → 构建,默认关闭)
  - 开启后每次构建把版本名写成当天日期(`yyyy.MM.dd`)、版本代码在原值 +1,
    并**写回 `settings.json`** —— 因此下次构建是在这次的基础上再 +1,不会出现同号覆盖安装失败

- **新建项目输入行精简**
  - 项目名、包名输入框去掉前置图标与尾部清除按钮,两个输入框各自留出更多文本宽度
  - 移除"包名随项目名自动变化":改项目名不再覆盖已填的包名,只在首次打开时给一次建议值
  - 随机按钮图标简化为**单段圆弧 + 一个箭头**,并去掉外圈圆形底色 —— 原先双弧加圆底
    在窄输入行旁体量偏大

- **编辑器支持 Markdown / 网页预览**
  - 打开 `.md` / `.markdown` / `.html` / `.htm` / `.php` 时,编辑区右上角出现「预览 / 编辑」
    胶囊,点击即在两者间切换
  - Markdown 复用文档对话框同款 `MarkdownView`,按当前主题注入调色板(深色模式下不刺眼);
    内容取**编辑器缓冲区**,改一半也能直接看效果
  - 网页用 `WebView` + `loadDataWithBaseURL`,baseURL 取文件所在目录 ——
    页面里 `./style.css`、`img/logo.png` 这类相对引用会命中磁盘真实文件,
    即"直接加载本地资源的预览";外链交给系统浏览器,站内 `file://` 跳转留在预览内
  - 胶囊浮层用 30dp 紧凑尺寸,并下移到文件 Tab 栏(48dp)之下 —— 原先贴在容器顶部,
    会盖住文件名 Tab 的点击区
- **MCP 页按功能拆卡**
  - 原来一张超长卡片拆成五张:**服务开关**(关闭态下唯一可点的控件)、**连接参数**
    (端口 / 令牌)、**后台保活**、**通知**(常驻通知 + 电池优化豁免)、**运行状态与地址**
  - 关闭态下只把**卡片内容**调暗并禁点,`LazyColumn` 本身不受影响 ——
    因此服务关闭时仍可上下滑动翻看各分区
  - 禁点用一层**透明遮罩 + `detectTapGestures`**:它只认点击、不消费滑动。
    早先用 `awaitPointerEvent().consume()` 吞掉全部指针事件,连拖动一起吃掉,
    这才是"关闭后滑不动"的真正原因
  - 「通知」卡只在保活开启时出现,避免出现一张只有说明文字的空卡

- **布局助手:控件清单大修 + 保存按钮跟随主题**
  - 删掉源码里根本不存在的 `FlexibleListView`、`NumberProgressBar`（点了必然崩）
  - 修正「中文显示名」与「类名」两张表**错位**的老问题：`wds` 与 `wds2` 分组条数不一致，
    导致点某些中文名插入的是别的控件。现已逐组对齐，10 个分类全部一一对应
  - 补上 `WebView`（解析为运行时的 `LuaWebView`，带 Lua 侧 js 桥）
  - 补上 `MarkdownView`（仅布局助手内可用，属 IDE 本体，项目里引用会 ClassNotFound，
    文档已注明）
  - 右上角「保存」图标改为按 `?attr/textColorPrimary` 着色，深色主题下不再黑底黑字
- **布局助手与调试浮窗回到 Lua 实现，并整体重构这批脚本**
  - 1.7.1 开发期曾把两者改写成 Kotlin(`uibuilder` / `debugger` 包,约 4000 行),
    现全部撤回:助手与浮窗的价值在"跟随运行时行为",用两套实现描述同一件事
    迟早会分叉,而分叉本身就是缺陷来源
  - `luadiv.lua` 升级为**唯一的公共基础模块**,新增三组能力:
    `themeColor`(按主题属性取色)、`isLightTheme` / `applyStatusBarAppearance`
    (状态栏明暗跟随主题)、`log` / `info` / `warn` / `error`(统一日志出口)
  - 顺带消掉 `main.lua` 与 `loadlayout2.lua` 里**逐字重复**的两份"解析日志路径
    + 追加一行"逻辑(约 20 行 × 2);标签拼法只在一处维护
  - `main.lua`:
    - 去掉 `try/catch` 方言语法,改标准 `pcall` —— 原来这个文件 `luac` 都解析不了,
      等于完全进不了静态检查
    - **参数缺失先报错**:`luapath` 为 nil 时不再崩在几十行之后的
      `attempt to index a nil value`,而是开头给出可读原因
    - **状态栏按主题走、不再隐藏导航栏**:原实现无条件
      `LIGHT_STATUS_BAR | HIDE_NAVIGATION`,深色主题下状态栏图标看不清,
      三键导航还被整个藏掉
    - 属性改动/添加控件的"渲染失败回滚"收成一个函数(原来 4 处各写一遍)
  - `method.lua`:
    - **`dumplayout` 不再输出非法文本**:布局表里可以有函数(如
      `{ function(v) return ListView(v) end }` 这种工厂节点),原实现走
      `tostring(v)` 分支写成 `function: 0x7f...`,存回去之后 `.aly` 直接语法错误,
      用户下次打开就废了
    - **属性输出顺序稳定**:按 `pairs` 顺序输出时,同一份布局每次保存得到不同排列,
      git diff 全是噪点。改为按属性名排序
    - 删掉从未被调用的 `getAbs` / `toWH` / `to`(其中 `toWH` 还依赖本项目方言的
      `tointeger`,标准 Lua 里没有)
    - `isInstance` 包住 `luajava.instanceof`:类未绑定时传 nil 会抛
      ClassCastException,一个"没绑定"会变成"整个属性面板刷不出来"
  - `loadlayout2.lua`:
    - **子控件改为按 `1,2,3…` 下标升序创建**(原来用 `pairs` 遍历,顺序不保证)。
      LinearLayout 里的控件顺序会与 `.aly` 里写的顺序不一致 —— 所见即所得工具里
      这是硬伤
    - 属性先于子控件应用(减少每加一个子控件就触发一次重排)
    - 删掉未被引用的 `dump` 函数与 `override` / `tableConcat` 局部变量
  - `classes.lua`(1.7.1 前半段已有):逐个 `pcall` 绑定,缺失项收进
    `_G.__lfMissingClasses`,不再"一个类没了整个助手起不来"
- **调试浮窗(`debugger.lua`)**
  - **菜单不再依赖 appcompat 的 XML 布局**:`PopupMenu.show()` 会 inflate
    `abc_popup_menu_item_layout`,该布局引用 `?attr/actionBarSize` 一类属性;
    而 `LuaActivity` **在 manifest 里没有指定主题**,系统默认主题不含这些属性,
    inflate 失败直接崩。现在首选 PopupMenu,失败退回**纯代码构建**的
    `PopupWindow + ListView`(不加载任何 XML)
  - **缓冲裁剪改为批量**:原来每条 `print` 都可能 `table.remove(t, 1)`,
    2000 条时每次都是 O(n) 的整体搬移;改为触顶后一次性裁到 90%,
    用 `table.move` 一次搬完
  - **缓冲按实例创建**:原来 `prints = {}` 写在类表里,是所有实例共享的 ——
    关掉一页再开另一页,新浮窗会继承旧页面的输出
  - **报错态会自动退回常态**:原来 `Erroring` 一直红到会话结束,"红球"失去提示意义
  - 删掉 `readLog`(依赖 `io.popen("logcat")`,普通设备只会返回空串,且从未被调用)
- **新增 `tools/check_lua.py`:随包 Lua 脚本的静态检查**
  - 背景:1.7.0 移除 `UiUtil` / `ThemeUtil` 时连带删掉了 `dp2px` /
    `actionBarSize` / `applyEdgeToEdgePreference`,而助手脚本仍在调用 ——
    连续两次"打开即崩"都是这一类,而 `luac -p` 查不出、单测也覆盖不到
    (测试是 JVM 纯逻辑,不启 Lua VM)
  - 现在一条命令扫出"调用了未定义的全局函数";本项目方言文件
    (`global` 语句等)自动识别并跳过,不误判
  - 配套 `tools/test_lua_assets.lua`:用替身宿主(不需要设备/模拟器)验**行为** ——
    `dumplayout` 序列化往返、属性输出顺序确定、函数值不被写成 `function: 0x…`、
    `loadlayout2` 子控件按下标升序创建
  - 两者都已接入 CI,与 `check_kotlin.py` / `check_docs.py` 一起在编译前跑
- **原生库入口收敛到 `lib/`,`libs/` 不再接受 `.so`**
  - 原因:`libs/` 是平铺目录,同一份 `.so` 装不下多个 ABI;而 Android 只把根级
    `lib/<abi>/` 当原生库目录。两套机制并存只会让人不知道文件该放哪
  - 老项目里残留的 `libs/*.so` 不再静默忽略:加载器打一条警告,
    `list_project_libraries` 也会把它们单独列进 `unsupportedSoInLibs` 并提示迁移
- **「第三方库合并」改为「资源合并」,dex 与 so 一并并入主包**
  - `libs/*.dex` → 根级 `classes*.dex`;`lib/<abi>/*.so` → 根级 `lib/<abi>/`
  - 此前项目 `lib/<abi>/*.so` 只被复制进 `assets/lib/`,**从未进 APK 根级 `lib/`** ——
    系统根本不认那是原生库,只能靠运行时复制到私有目录再 dlopen 绕开。
    提升后由 linker 直接加载,省掉一份磁盘占用与首次加载开销
  - 提升时按目标架构过滤,与「CPU 架构」选择保持一致;项目里遗留的扁平
    `lib/*.so` 会归入首选 ABI 目录并提示按 ABI 分目录
  - 项目属性里的开关补上副标题,说明"合并后库文件最终落在 APK 的哪里"

- **旧兼容接口全部移除**
  - 删除裸全局 `get/post/upload/download` 网络别名（它们抢占极通用的全局名，
    用户自定义同名函数会与之冲突）。现在只用 `Https.get` 等表形式
  - 删除 MCP 元数据里对应的"兼容别名"条目、`@Deprecated` 的 `LOG_FILE_PATH` 常量
  - 内嵌的 AOSP / sora-editor 第三方源码不动
- **补齐 1.7.0 废除协同开发时漏掉的清理**
  - 功能本体(`CollabRepo` / `CollabServer` / `CollabClient` / 协同页 / MCP 相关工具)
    在 1.7.0 已删除,但配置与文案残留了下来:
  - `SettingsManager` 里 8 个 `preferencesKey` 声明 + 8 个 `SettingsData` 字段 +
    加载/保存各 8 行 —— 每次启动都读写一遍 SharedPreferences,却没有任何消费者
  - 54 条 `collab_*` 字符串(中英各一套)
  - 同类残留一并清掉:旧「日志页」的 17 条 `logs_*`、旧「错误日志」的 15 条
    `settings_error_log_*`、`crash_log_*` 9 条、`apk_builder_error_*` 13 条
    (构建错误早已改为直接拼字符串返回),以及 25 个不再被引用的 drawable
  - 共删除 1541 行、130 个字符串键、25 个图标文件;剩余资源经全仓库双向校验,
    零悬空引用、中英键完全对齐
- **settings.json 落盘加密**
  - 格式 `LFSET1:<Base64(IV||AES-256-GCM 密文+tag)>`；选 GCM 是因为它自带完整性校验，
    tag 不匹配即抛错，正好覆盖"配置文件被篡改"这个首要场景
  - 读取宽松（明文/密文都吃）、写入一律加密；所有读写收进 `SettingsFile` 门面，
    避免漏改一处导致"IDE 改了设置但运行时不生效"
  - 运行时 `LuaActivity.initENV` 同步解密后再解析，否则标题、debugmode、
    global_utils 全部失效
  - 先写临时文件再改名：中途被杀不会留下半个 JSON 把项目设置弄坏
- **编辑器预览保留标签栏、消除闪屏**
  - 预览从"在编辑器上盖一层"改为 `FileTabView` 的 `previewContent` 参数，
    只替换编辑区 —— 标签栏因此始终可见，也就随时能换文件
  - 闪屏根因是 `AndroidView.update` 每次重组都重新 `loadFromText`，把整篇文档的 DOM
    重建一遍；现在按（主题 + 正文）做去重，只有真变了才重渲染
- **新增 `devdoc/ENCRYPTION.md`:自研加密开发指南**
  - 先讲威胁模型（能防谁、防不住谁），再讲仓库现有三层机制（字节码保护 /
    `libdecrypt.so` 容器 / settings.json AES-GCM）
  - 七个可落地方案：控制流平坦化、多壳嵌套、符号表情混淆、字符串常量加密、
    指令加花、so 壳、dex 抽离，每个都给出实现位置与坑
  - 强调可插拔：`ProjectEncryptor`（构建期）+ `ScriptLoader`（运行期）两个接口，
    并在 `settings.json` 里声明方案 id 与版本
  - 附完整可运行的 ChaCha20 容器加密示例（含"先验签再解密"的顺序说明）

### 修复

- **编辑器进度条偶发不消失**
  - 根因:`CompletionDataManager.initialize()` 在"正在初始化"时直接返回,
    而完成通知只在加载结束那一刻广播一次;初始化途中才注册的监听器永远收不到回调,
    `isCompletionDataLoading` 就此永久为 `true`
  - 现在初始化进行中不拒绝调用,加载结束时新监听器会一并收到通知
  - 另外补了两道兜底:补全数据加载整体 60s 超时(超时按失败处理);进度条任一路由
    持续 30s 未结束则强制收起并记一条日志,保证界面不会长期挂着转动的进度条
- **布局助手再次崩溃**(`attempt to call a nil value (global 'applyEdgeToEdgePreference')`)
  - 同属 1.7.0 移除 `UiUtil` 的连带影响:`MyBottomSheetDialog.lua` 仍在调用它
  - `luadiv.lua` 增加 `applyEdgeToEdgePreference`:API 30+ 用
    `Window.setDecorFitsSystemWindows`,低版本回退到 layout 系三个 `SYSTEM_UI_FLAG`
    (只改这三位,保留其它状态栏标志)
  - 已按 `UiUtil` / `ThemeUtil` 的完整函数清单复查布局助手全部脚本,无其它残留调用
- **布局助手打开即崩**(`attempt to call a nil value (global 'actionBarSize')`)
  - 根因:1.7.0 移除全局工具 `UiUtil` / `ThemeUtil` 时,连带去掉了它们注册的
    `dp2px` / `actionBarSize`,而布局助手的 `layouthelper.lua`、`method.lua`
    仍在调用这两个全局函数
  - 新增 `layouthelper/luadiv.lua` 自行换算尺寸(dp 用 `density`、sp 用 `scaledDensity`、
    ActionBar 高度解 `?attr/actionBarSize`,解不出时按 Material 规范退回 56dp),
    两处脚本改为 `require "luadiv"` —— 不再依赖任何宿主注入的全局函数
  - `BitmapUtil.md` / `GlideUtil.md` 里以全局 `dp2px` 写法的示例补上局部定义,
    `MCP.md` 中拿 `dp2px` 当 `global_utils` 示例的措辞改掉

### 性能与加密增强

- **修复编辑器内运行明显比构建包卡顿**
  - 根因是 `debugmode` 的差异,不是解释器:编辑器内运行读的是**项目目录**的
    `settings.json`,模板默认 `debugmode: true`;而构建包选 Release 时该字段被
    覆盖成 false,`print` 根本不进这条路径
  - 于是编辑器内运行时每条 `print` 都:重建/刷新一个 3.5 秒的 Toast,
    并对离屏的 `TextView` 与 `ListView` 做插入 + 裁剪
  - 两处都改:Toast 合并刷新(同帧内只更新一次 UI);`recordLogLine` 只在
    面板真正挂载(`isAttachedToWindow`)时才动 `TextView` —— 该面板只在
    `onError` 时显示,平时是离屏的
- **字节码签名可换成项目名**
  - 新增「设置 → 构建 → 使用项目加密标识」,开启后产物里不再出现
    `LuaForge-Studio` 字样
  - 首字节仍固定为 ESC:多处代码用 `c == LUA_SIGNATURE[0]` 判断"是不是字节码",
    改成可打印字符会让以该字符开头的 `.lua` 被送去 undump
  - 新格式为 `ESC + 0xF1 + 长度 + 体`,用一个固定标记而非"试解析再回退"
    （输入流不支持回退）;读端兼容旧格式,新版本能读旧包
  - 签名是契约两端,所以同时写进产物 `settings.json` 的 `bytecode_signature`,
    由 `initENV` 在任何脚本加载前应用
- **自定义加密有了第一个可直接用的方案 `lfc1`**
  - 此前 `ProjectEncryptor` 只有接口与注册表、**没有任何实现** ——
    声明了也不会真的加密。现在在 `settings.json` 写
    `{"encryptor":{"id":"lfc1","version":1}}` 即可
  - 整文件容器格式:`magic "LFC1" + 版本 + 随机 seed + 密文`,
    复用与 native 相同的 ChaCha20,不引入第三套算法
  - 严重区分:加密在 `app`、解密在 `core` —— 构建期加密代码不该随用户 APK
    发布(与既有 `PayloadCrypto` / `PayloadDecryptor` 的分法一致)
  - 已知限制:纯密钥流加密而非 AEAD,篡改不会被检测(靠 Lua 字节码自身的
    格式校验兜底);已是容器的文件跳过不做嵌套
- **修复 `initENV` 的一处 NPE**:`debugmode` 缺失时 `Boolean` 直接拆箱会崩;
  `application` 整段缺失同样会崩。已显式判空并给默认值
- **CI 补跑单元测试**:此前只跑 `assembleRelease`,那 65 个测试从未执行过。
  现在独立成步,失败时能一眼区分"测试挂了"还是"编译挂了"

### 工程质量

- **依赖升级到稳定版**:Compose `1.8.0-alpha08` → `1.8.3`、Material3 `1.4.0-alpha14` → `1.4.0`、
  Material `1.14.0-alpha09` → `1.14.0`;core / activity / collection / browser 等 rc 版一并转正。
  alpha 版每天都在变,一次不兼容的 API 调整就会让 CI 突然红,且很难分清是自己的问题还是上游的
- **新增 65 个单元测试**(此前为 0)
  - `SettingsCipher`:往返一致、同一明文两次密文不同(IV 不复用)、篡改必失败、
    中文/转义/200KB 大内容
  - `ApkIO`:ZIP 往返 CRC 不变、`resources.arsc` 必须 STORED、隐藏文件不打包、
    覆盖已存在输出
  - `EncryptorSpec`:字段缺失是合法的(老项目不能崩)、非法 id 被拒、version 容忍字符串
  - `McpSchema`:工具声明三层结构、required 顺序、各类型 type 字段
  - `PackageMode` / `BuildType` / `PreviewKind`:脏值回退与扩展名判定
- **`SettingsCipher` 不再依赖 `android.util.Base64`**
  它在 JVM 单测里是桩实现(调用即 `Stub!`),导致这条"写坏就打不开设置"的关键路径
  无法测试。新增 `Base64Codec`(40 行,标准字母表),minSdk 24 也能用
  (`java.util.Base64` 要 API 26)。已用 0–19 字节全部长度 + 100/1000/4096 字节
  与标准实现逐字节比对验证
- **拆分 `ApkBuilder`**:抽出 `ApkIO`(读文件/CRC/复制/删除/ZIP 压缩解压等纯函数)
  与 `tools/` 下的检查脚本;`ApkBuilder` 只保留构建编排
- **拆分 `McpTools` 的 schema 构造**:抽出 `McpSchema`,工具声明与参数描述不再
  散在 4400 行里。注意保留同名薄包装而非直接改 3000 行调用点——那是"为重构而重构"
- **`SecurePrefs`:敏感设置加密落盘**
  - `mcpToken`、签名口令此前是 DataStore 明文,root 设备可直接读
  - 复用 `SettingsCipher`(AES-256-GCM),兼容明文历史值,首次写回自动转密文
  - 没有引入 `androidx.security:security-crypto`:它长期处于 alpha/beta,
    为加密几个字符串引入整套 Tink 传递依赖不划算
- **CI 增强**
  - 编译前跑 `tools/check_kotlin.py` + `tools/check_docs.py` + `tools/check_lua.py`(秒级)
  - 开启 `org.gradle.caching`:CI 每次干净 clone,缓存可省约一半时间
  - 输出 APK 体积报告;上传 R8 `mapping.txt`(保留 30 天)——没有它,release
    崩溃栈的类名与行号无法还原
- **崩溃记录一键上报**:详情页新增「上报」,把正文写入缓存文件后调起系统分享面板。
  本项目没有后端,交给用户选择发给谁,数据流向可见
- **加密方案可插拔落地**:`ProjectEncryptor`(构建期)+ `ScriptLoader`(运行期)
  两个接口 + `EncryptorRegistry` 注册表 + `EncryptorSpec`(读 `settings.json`
  的 `encryptor` 声明)。详见 `devdoc/ENCRYPTION.md`
- **密钥拆分**:`SettingsCipher` 的种子由单个常量拆成三段、乱序拼接并叠一层置换。
  不改变"客户端密钥必然可提取"这个事实,只抬高静态扫出完整种子的门槛

### 路径规范化

所有运行期产物统一收进 `LuaForge-Studio/logs/`:

| 用途 | 旧路径 | 新路径 |
| --- | --- | --- |
| 运行日志 | `LuaForge-Studio/luaforge.log` | `LuaForge-Studio/logs/luaforge.log` |
| 构建日志 | `LuaForge-Studio/buildlogs/` | `LuaForge-Studio/logs/build/` |
| 崩溃记录 | `LuaForge-Studio/crash/` | `LuaForge-Studio/logs/crash/` |
| 截图 | `LuaForge-Studio/screenshot/` | `LuaForge-Studio/logs/screenshot/` |

- 新增 `AppPaths`(app)与 `LfPaths`(core)作为路径的**唯一来源**,不再各处硬编码
- 首次启动自动迁移旧布局:文件移动(跨分区退化为复制 + 删除),目标已存在且非空时跳过,
  迁移失败保留原处不动 —— 宁可留一份旧的,也不丢用户的历史现场
- 读取侧兼容旧路径:迁移失败时 `get_editor_logs`、崩溃记录列表仍能看到旧数据
- 随包 Lua 脚本(`loadlayout.lua`、`layouthelper/*.lua`)改为运行时向 `LfPaths` 询问路径,
  不再写死;类不可用时回退默认值,脚本拷到其它运行时也能跑
- 1.7.1 起路径解析与写盘统一收进 `layouthelper/luadiv.lua` 的 `logFile()` / `log()`,
  各脚本不再各持一份实现

## 1.7.0

- **构建产物命名规范化**:`名称_架构_构建类型.apk`
  - 架构:`aut`(通用)/ `arm64-v8a` / `armeabi-v7a`
  - 类型:`aut`(跟随项目)/ `debug` / `release`
  - 同参数重复构建仍追加时间戳,不静默覆盖既有包
- **新增两种打包方式**(与构建类型正交,构建对话框内选择)
  - **普通加密**:脚本编译加密后作为独立文件保留(原有行为)
  - **封装进 dex**:全部脚本合并为加密载荷,由构建期生成的 Java 类以字符串常量
    承载,经 ECJ + D8 编入 `classes*.dex`;产物 `assets/` 中**不再有任何 `.lua`**
  - **封装进 so**:载荷加密后追加到 `libluaforge_payload.so` 尾部(CRC32 校验),
    运行时由该库自身从 ELF 尾部读回;产物中既无 `.lua` 也无独立数据文件
  - 两种封装模式都在启动时把脚本还原到应用私有目录,再走既有的文件加载链,
    因此 `require` / `loadlayout` / `settings.json` 等行为完全不变
- **加密强度升级**
  - 逐字节混淆由「固定 4 字节密钥 + 固定旋转」改为 **ChaCha20 密钥流**(20 轮)
    + 位置相关的旋转量;密钥流按 64 字节块滚动、字符串段与指令段各自独立计数
  - `ldump.c` / `lundump.c` / `decrypt.c` 统一 include 同一份 `lfprotect.h`,
    读写两端由**同一份代码**保证互逆,不再靠人工维护两份实现
  - 主密钥在 native 内二次派生并清零临时块,Java 侧全程接触不到密钥
- **构建精简重构:支持真正裁剪 dex**
  - 新增 `rewriteDexKeeping`:用 R8 重写 `libs/*.dex`,剔除与模板重复的**局部**类
  - R8 产出多个 dex 时保守放弃重写 —— 拆开后 `LuaDexLoader` 只会加载其中一个
  - 载荷类加入 keep 白名单,避免精简把 dex 载荷裁空
- **日志收敛为单一来源:`luaforge.log`**
  - 移除侧边栏「日志」页,以及为它服务的内存缓冲(`LogBuffer`)与 logcat 采集器
    (`LogcatCollector`);日志不再有两份真值
  - MCP 的 `get_editor_logs` 改为**直接解析 `luaforge.log`**:按
    `[时间] [级别] [tag] 正文` 还原级别/tag/异常栈,支持级别阈值、tag 与关键字过滤
  - 好处:进程重启后历史仍在、外部脚本与 MCP 看到的内容完全一致、不会因缓冲
    容量上限丢掉早期现场
- **新增「设置 → 崩溃记录」**
  - 未捕获异常连同**完整堆栈**落盘到 `/storage/emulated/0/LuaForge-Studio/crash/`
    (外部不可写时回退 `filesDir/crash/`),文件名精确到秒并带毫秒尾数,
    同一秒连续崩溃不会互相覆盖
  - 列表每行一条崩溃、时间精确到秒;点击用 MD3 对话框展示完整内容
    (异常类型、线程、设备与应用版本、cause 链、完整堆栈、诊断)
  - 支持单条删除、清空全部、一键复制全文
  - 记录器包在 `CrashManager` 之外一层:**先落盘完整现场,再交给崩溃页展示** ——
    CrashManager 最终会杀进程,顺序反了现场就丢了
- **废除网络代理与文件防火墙**
  - 移除 `NetworkProxy`(进程级 `ProxySelector` 与分站分流规则)及其全部
    `SettingsData` 字段、DataStore 键与设置页残留状态;`OkHttpUtil` 与
    `MavenDownloader` 改为单一 lazy 客户端,不再按"代理版本号"重建
  - 移除 `FirewallGate` / `FirewallHost` / `assets/firewall.lua` 与
    `LuaJavaAPI` 里的 Java 侧写入判定钩子、`SessionHooks` 的防火墙安装、
    `FirewallKind` 与拦截计数
  - 编辑器不再对网络请求与文件写入做任何中间干预
- **MCP 页不再折叠**
  - `SettingsCardGroup` 新增 `collapsible`;MCP 页传 `false` —— 标题行不再可点、
    不再画展开箭头,内容常驻展开(此前那个点了没反应的假箭头已去掉)
  - 设置页的其它分组保持原样,仍可折叠
- **关于页重构**
  - 开发者独立成卡片,与下方 Licenses 同一套「圆角首尾 + 分隔线」结构
  - 每行:圆形头像(GitHub 头像)+ 两列单行文字(第一行开发者名、第二行项目地址),
    点击用系统浏览器打开对应仓库
  - 开发者:`wisyh`、`VerdGard`,各指向其 `LuaForge-Studio` 仓库
- **关于页 Licenses 内容更新**
  - 补全随包内置的原生库与运行时组件:LuaJava、LuaSocket、lua-cjson、zlib、
    LuaFileSystem、libuv/luv、yyjson、µAES、LuaXML、TinyCC、R8
  - 版本号与 `gradle/libs.versions.toml`、`app/build.gradle.kts`、
    `app/src/main/jni/*` 对齐;`Lua` 条目按实际代码基线改为 5.4 系列
  - 条目顺序按「自身来源 → 语言与运行时 → UI 框架 → 其它三方库」固定,
    不再每次改动都整体抖动
- **项目属性新增「自动申请权限」开关**
  - 位于「权限」卡片内,**默认关闭**;开启后应用启动时一次性申请已选权限
  - 落盘为 `settings.json` 顶层字段 `auto_request_permissions`(布尔);
    新建项目即写入 `false`,老项目缺该键时行为不变
  - 运行时由 `LuaActivity.onCreate` 读取:只申请**仍未授予**的**运行时**权限
    (按 `protectionLevel == dangerous` 判定,不硬编码名单),已全授予时不做空调用
  - 申请结果仍走既有的 `onRequestPermissionsResult` 回调,脚本可自行接管
- **文档重写(逐函数级)**
  - `SKILL.md` 由 691 行扩写至 1386 行,补齐"每个 API 怎么用":
    - §1.2 语法扩展改为**逐条源码核对**,修正了原先写错的 `defer`(实为
      调用一个不存在的全局 `defer`,运行即报 nil)、`global`(其实是保留字,
      可用)、`let`(有词法无解析)与 `obj?.m()`(解析器直接 syntaxerror);
      并补上三元、`$`/`@` 缩写、`||`/`&&`/`!` 等此前漏记的项
    - §1.6 全局函数从"签名表"扩成**逐个说明 + 可复制示例**(`dump`/`each`/`enum`/
      `printstack`/`compile`/`task`/`thread`/`timer`/`loadlayout`/`loadbitmap`/`loadmenu`),
      并标明 `getids()` 是死代码
    - §1.7 修正 `luajava.override` 的语义:它返回**已实例化的对象**而非 Class,
      方法表决定拦截范围
    - §1.9 `Http` 补全方法一览、失败回调只有两参、multipart 文件上传、全局默认头
    - §1.10 新增 `cjson`/`lfs`/`zlib`/`regex`/`crypt`/`md5`/`base64`/`time`/`zip`
      的最小可运行示例,并逐条按源码纠正参数形态(如 `zip.add` 需
      `(name, "string", content)`、`time.elapsed(start)` 必须传参、
      `crypt.sha1` 与 `md5.sum` 返回**二进制**而非十六进制)
  - 新增 `doc/LuaDraw.md`:`LuaDrawable` 的 `draw(canvas, paint, self)` 首参语义
    (首次三参 / 返回函数后仅一参)、`getBounds()` 使用条件、原生 `canvas` 模块
    (`require "canvas"`)逐函数参数表与"方法不带 self"陷阱,并明确 `canvas.get`
    会污染共享元表而**不可用**;含 `Paint`/`Path`/`RectF` 配方与完整示例
  - `RuntimeAPI.md` 由 301 行扩至 482 行:补 Activity 跳转/取参/结果/路径/共享数据/
    菜单/服务/广播的完整用法,并标注 `getArg` 下标 0 起及其边界判断缺陷
  - `NETWORK.md` 重写为"网络权限(含自动申请)+ 两条 Lua 网络通道",
    删去已移除的代理与拦截章节
  - `README.md` 的「Lua 扩展语法」章节按 `llex.c`/`lparser.c`/`lcode.c` 重写:
    区分"可用 / 不可用",给出每项的实现行号,并列出明确不支持的写法
  - MCP 的 `read_dev_doc` 清单登记 `LuaDraw.md`,便于外部工具发现

## 1.6.9

- **新增:Lua 原生 Compose(内置桥,单一分发方式)**
  - Lua 可直接书写 Compose 界面:`compose(fn)` / `composeView(fn)` / `composeContent(fn)` 返回挂到 Compose 的 SlotTable,`state(v)` 的读写走快照系统,状态变化**按 group 精确重组**
  - **65 个组件**:布局 `Column`/`Row`/`Box`/`FlowRow`/`FlowColumn`/`ScrollColumn`/`ScrollRow`;容器 `Card`/`ElevatedCard`/`OutlinedCard`/`Surface`/`Scaffold`;懒加载 `LazyColumn`/`LazyRow`/`LazyVerticalGrid`/`LazyHorizontalGrid`;文本图形 `Text`/`Icon`/`Image`/`Spacer`/`Divider`/`VerticalDivider`/`CircularProgressIndicator`/`LinearProgressIndicator`/`Badge`/`BadgedBox`;按钮族 12 种(`Button`/`ElevatedButton`/`FilledTonalButton`/`OutlinedButton`/`TextButton`/`IconButton` 3 种/FAB 4 种);选择输入 `Switch`/`Checkbox`/`RadioButton`/`Slider`/`RangeSlider`/`TextField`/`OutlinedTextField`;Chip 4 种;导航 `TopAppBar` 4 种/`BottomAppBar`/`NavigationBar`/`NavigationRail`/`TabRow`/`ScrollableTabRow`/`Tab`;`AlertDialog`/`Dialog`;`AndroidView`;`LaunchedEffect`
    - 另含 `state(v)`、`rangeState(a,b)`、`remember(fn)` 三个状态函数
    - **`AndroidView` 让现有控件都能用**:`AndroidView({ view = 某个原生View })` 可把任何 Android 控件(`BottomNavigationView`/`TabLayout`/`RecyclerView`/`ExoVideoView`/`MaterialTextField`/`WebView`...)直接嵌进 Compose 树 —— "未封装"不等于"不能用"
  - 属性转换统一:间距 `padding`/`paddingH`/`paddingV`/`gap`/`contentPadding`、尺寸 `width`/`height`/`size`/`fillMax*`/`aspectRatio`、视觉 `background`/`corner`/`borderWidth`+`borderColor`/`shadow`/`alpha`/`offsetX`+`offsetY`、子项弹性 `weight`、颜色 `0xAARRGGBB` 或 `"#RRGGBB"`/`"#AARRGGBB"`、`size`(sp)/`bold`/`maxLines`/`align`/`space`/`overflow`/`scale`
    - Modifier 应用顺序为**尺寸 → 位移 → 圆角/背景/描边/阴影/透明 → 间距 → 点击**,背景与圆角在 `padding` 之前,避免边缘露白
  - **全局名与 `import` 的冲突**:通配 `import "android.widget.*"` 走 `_G.__index`,不会覆盖同名组件;但**显式** `import "android.widget.Button"` 会覆盖。为此额外注册 `Compose` 命名空间表(`Compose.Button` / `Compose.state` ...),与全局名是同一份实现
  - **单一分发方式**:`LuaCompose` 随 `core` 一起编译进 `core.apk`,项目开箱可用,无需任何配置
    - 已移除早期的「方案 C」(项目自带 `libs/compose_bridge.dex`)+ `-PlfComposeBundled=false` 零体积发行版。理由:两套 Compose 运行时不能混用(内置优先只是绕过问题,ART 仍可能随机命中不同版本的同名类,表现为真机上偶发 `NoSuchMethodError`),而维护成本落在每个用户项目上,收益仅是未用 Compose 的项目省约 1.5MB dex
    - 桥源码位于独立源集 `core/src/compose/kotlin`,与 `src/main/kotlin` 分开只为让「这批文件依赖 Compose 编译器插件」这件事更明显
  - 打包侧:`BuildSlimmer.usesCompose` 探测项目是否真用 Compose,只在用到时追加 Compose 的 keep 规则;`ApkBuilder` 如实播报体积来源
  - 新增文档 `assets/doc/Compose.md`(MCP `read_dev_doc` 可读);`SKILL.md` 增 §1.10.1
  - **`size` 属性双语义**:`Spacer`/`Box`/`Image` 上是**尺寸(dp)**,`Text`/`Icon`(回退文字)上是**字号(sp)**。早期版本无条件按 dp 处理,导致 `Text("x", size = 20)` 同时被加 `.size(20.dp)`,文字被挤进 20dp 方块里换行截断 —— 表现为「布局显示不全」
  - **edge-to-edge 适配**:API 35+ 系统强制 edge-to-edge,而 `composeContent` / `setContentView` 会替换掉 `LuaActivity` 自己那个挂了 inset 监听的根布局,导致内容被状态栏压住。桥现在自己在 ComposeView 上装 inset 监听(仅 API≥35 且父容器是 `android.R.id.content` 时生效)
- **协同改为双向同步,并修复"同步把项目文件改坏"** (P0–P3)
  - **P0 根因修复:统一原子写 + 项目级写锁**
    - 新增 `utils/ProjectFileIO`:`writeTextAtomic`/`writeBytesAtomic`(同目录 tmp → `fd.sync()` → rename)、`lockFor`/`lockForProjectFile`(按 `settings.json`/`.luaforge`/`.git` 向上探测项目根)、`md5Of`
    - 编辑器保存(`saveAllModifiedFiles`/`saveAllFilesSilently`/`saveCurrentFileSilently`)、布局助手回写、MCP 写入、`CollabRepo`、`GitStore`(对象/ref/HEAD/config/checkout)**全部改走原子写**,读者不再可能看到半截文件
  - **P0 协议修复:清单与传输**
    - 新增 `GET /collab/files` 返回**工作区全量清单 + MD5**;修掉旧实现用 `changedFiles()`(与 HEAD 的 diff)当清单、共享端工作区干净时**首次同步下 0 个文件**的致命 bug
    - `GET /collab/file` 改 **Base64 + MD5**,修二进制(图片/`libs/*.dex`/加密 lua)经 JSON 字符串往返被替换成 U+FFFD 的内容损坏
    - `.luaforge` 加入忽略名单,修元数据被互相同步污染 rev 的问题
  - **P1 双向同步**
    - 新增 `POST /collab/put`、`POST /collab/delete`,带 `baseMd5` 冲突检测(不一致返 409 + `remoteMd5`,`force` 可强推)
    - 连接端 `CollabManager` 重写为**三方比对**(本地 / 远端 / 上次同步基线):只有本地变了→推,只有远端变了→拉,两边都变且不同→**记冲突、保留本地**,不再"谁新算谁赢"地互相静默覆盖
    - 首次同步同样走三方比对,连一个已有内容的本地目录**不会再把本地代码冲掉**
    - 首个 `runBlocking` 死锁隐患消除:同步函数改为**纯同步只做磁盘 IO**,待刷新路径由 suspend 调用方在主线程统一刷新
  - **P2 自动快照 + 冲突可见**
    - 本轮将覆盖本地时**先自动快照**(工作区干净则跳过,不堆空提交),留一条回档后路
    - 变更日志与 rev 的崩溃补偿:**先写日志、后写 rev**,`currentRev()` 取两者较大值 —— 修掉"rev 已增、日志未写"导致增量同步永久漏文件的断链
    - 协同页新增冲突裁决卡(逐条「用我的」/「用对端」)与「上传本地改动」按钮
  - **P3 编辑器侧冲突与只读保护**
    - `refreshEditorFromDisk` 增 `fromExternal` / `source`:外部写入(MCP、协同)遇到**用户未保存的编辑**不再静默覆盖,登记冲突由用户裁决(MCP 的 `write_file`/批量替换已按外部写入传参)
    - 修复 `>1MB` 文件把 `"文件过大"` **当成文件内容载入**、用户一保存就用这句提示覆盖真实文件的严重 bug;改为**只读占位**(`readOnlyReason` + `isWritable`)并在全部保存路径拒绝写盘
- **网络代理改为进程级接管 + 分站分流**
  - 不再只给两个自建 `OkHttpClient` 设代理,改为安装**进程级 `ProxySelector.setDefault(...)`**:OkHttp 未显式设置 `proxy(...)` 时默认用它,`HttpURLConnection` 同样走它,因此第三方库自建的客户端也被同一套规则约束
  - 新增**代理总开关**:关闭时即使填了地址也一律直连
  - 新增两组分流规则(每行一条):「不走代理的网站」与「只对这些网站走代理」。支持 `example.com`(含子域)、`*.example.com`(仅子域)、`*`(全部);后者留空表示"除直连名单外全部走代理"
  - **回环地址(`localhost` / `127.*` / `::1`)始终直连**:否则 MCP、协同这类本机互连会绕一圈自己的代理,表现为连不上或超时
  - 设置页文案如实写明边界:**WebView 与 Lua `socket` 使用原生网络栈,不受此设置影响**;打包后的 APK 始终直连
- **修复 `try` / `catch` 语法"一上手就报错"**(P0)
  - `catch` 的错误变量括号改为**可选**:`catch e`、`catch(e)`、`catch()`、裸 `catch` 四种写法都接受
  - 裸 `catch` 后紧跟语句时正确区分"错误变量"与"语句开头":`catch print("x")` / `catch t.k = 1` / `catch x = 1` 不会被误当成变量名
  - **修复 `catch` 块局部变量读到错位寄存器**的严重 bug:`trystat` 漏了 `fs->freereg = base + 2`(释放 `pcall` 占用的两个临时寄存器),导致后续 `exp2nextreg` 从过高位置分配 —— `catch(e) local z = 5; a = z` 会把 `a` 赋成错误消息字符串。该行曾被误当成注释性变动删掉,已补回并用宿主解释器实测
  - `try` 体内非法用法改为**编译期明确报错**,不再是静默丢值或晦涩的内部错误:
    - 带值 `return`(值落在闭包里交不回外层)→ 提示改为先赋值给局部变量再出 `try` 返回
    - `break` / `continue` 跳出 `try` → 提示把循环放进 `try` 内
    - `...` → 提示 `try` 体是独立闭包,看不到外层 vararg
  - `try` 内的**裸 `return`** 仍然放行(等价于提前结束 `try` 体,语义正常)
- **稳定性:卡顿与 MCP 掉连**
  - **MCP 客户端线程池 `corePoolSize` 从 0 改为固定大小**:`ThreadPoolExecutor` 在核心线程数为 0 时任务先进队列、队列满(32)才建线程,于是一个慢调用(`build_apk` 要跑几分钟)就把后续请求全堵在队列里,客户端等不到响应便判超时重连 —— 这是"MCP 偶发掉连"的直接原因
  - `stop()` 后线程池已被 `shutdownNow()`,同一实例再次 `start()` 会拒绝一切任务(表现为"服务在跑但每个请求都 503/超时"),现在自动换新池
  - `acceptLoop` 意外失败时把 `isRunning` 置 false 并记日志,不再出现"界面显示运行中、实际再也 accept 不到连接"
  - MCP socket 读取改 `BufferedInputStream`:`readLine` 是逐字节 `read()`,未缓冲时一个带几个 header 的请求就要几十次系统调用
  - **日志落盘改为单线程串行**:`LogCatcher.writeToFile` 原来是"每条日志起一个 `CoroutineScope(Dispatchers.IO).launch` + `File.appendText`",每条都要重开一次文件;构建一个项目会打上百条日志(`ApkBuilder` 就有 133 处调用),同时挂起上百个协程抢同一个文件。现在调用方只做一次 `Handler.post`,开关文件、截断判定集中在一条后台线程,并补上 4MB 上限截断(此前日志会无限增长)
  - **主线程建目录**:`ensureProjectDirectoryExists` 内的 `Runtime.exec` + `Thread.sleep(200)` 由 `LaunchedEffect` 在主线程调用,切换存储路径会卡住首帧。改为 `waitFor` 带超时,并把调用整体挪到 IO 线程
  - `SettingsManager` 的设置持久化改用**进程级 `SupervisorJob` 作用域**:原来每个调用点新建无父、不可取消的 scope,连拨几个开关会并发起多个无序 Datastore 写,落盘的不一定是最后一次改动
  - MCP 常驻通知在 `START_STICKY` 重启(`intent == null`)时沿用上次的地址清单,不再退化成"后台保活中"、让用户以为服务挂了
- **MCP 新增 `capture_screen` 工具**(工具总数 55 → 58)
  - 对前台界面截屏并落盘 PNG,可选 `inline` 直接返回 base64;`maxWidth` 默认 1280,超长边等比缩放,避免大屏设备产生数 MB 的响应
  - 走 `View.draw(Canvas)` 软件渲染,不需要悬浮窗/MediaProjection 权限,也不受"后台不能截屏"限制;拿不到系统叠加层(状态栏、输入法)是明确的取舍
  - 与 `dump_screen` 互补:控件树只能证明"控件在",截屏才能证明"真的画出来了"
- **MCP 常驻通知与地址展示**
  - 通知改为**每个地址一行**,每行配独立的复制按钮(动作栏最多 3 个,回环地址固定排首位);标题行只留地址,不再写"点击按钮可复制"这类说明
  - **本机回环 `127.0.0.1` 永远排在地址清单首位**:它不依赖 Wi-Fi/流量是否有 IP,是同一设备上的 MCP 客户端唯一可用的一条;旧实现在有局域网 IP 时会把它挤掉
  - 设置页的 MCP 地址行增加**「本机」/「局域网」标签**,避免用户拿局域网地址去配本机客户端
- **动态取色默认开启**:Android 12+ 优先用系统动态取色,低版本自动回退到主题色
- **关于页精简**
  - 删除 Community / 加群卡片(含 QQ 群 Surface 卡片)与对应图标、字符串
  - `teamMembers` 重排:两位 Developer(恣桐、W.)相邻
  - `licenses.json` 由 10 条补到 16 条:修正 7 个版本号对齐 `libs.versions.toml`,KToast 的许可证 URL 从不支持的 `licenseContent` 移到 `url`,新增 sora-editor(1.0.0 / LGPL-2.1)、apksigner(1.2.0 / Apache-2.0)、Coil(2.7.0)、ECJ(3.33.0 / EPL-2.0)、Accompanist(0.37.3)、ComposeScrollbars(1.0.4)
- **内存泄漏修复(LuaState 与周边)**
  - 根因链:`LuaStateFactory.states` 是静态 Map 强引用 wrapper → `LuaState.finalize()` 的 `close()` 兜底永不触发 → native `lua_State` 永不释放
  - `LuaActivity` / `LuaService` 新增 `luaAlive()` 守卫(`doFile`/`doAsset`/`doString`/`runFunc`/`setField`/`get`),`onDestroy` 末尾 `gc()` + `close()`
  - `LuaAsyncTask` 增加 `closeLua()` / `runCallbackSafely()`,取消路径也释放;`LuaThread` / `LuaRunnable` 在 `run()` 末尾 close 并置 `L = null`,`get()` 对已关闭实例抛明确异常;`LuaTimerTask` 在 `cancel()` 里 close(周期任务不能等 run 结束)
  - `LuaInvocationHandler` 删掉只写不读的静态 `ArrayList cache`;`LuaStateFactory.removeLuaState` 改用 `states.remove(idx)`,不再留 `null` 空条目
  - 其余资源泄漏:`EditorFunctions.backupProject`、`MarkdownView.loadFromFile`、`PackageUtil` 改 `use {}`
- **修复:项目运行一段时间后自动重启(IDE 与打包产物同样受影响,`native` 崩溃)**
  - 根因在 `core`:**`LuaState.close()` 不幂等**,二次关闭把 `0` 当作 native 指针传给 `_close`
    - `close()` 末尾会把 `luaState` 置 0;再次进入时 `_close(luaState)` 收到的就是 `0`
    - JNI 侧 `Java_com_luajava_LuaState__1close` 直接 `getStateFromCPtr(env, 0)` → `pushJNIEnv(env, NULL)` → 对该指针 `lua_pushstring` → **SIGSEGV**
    - **native 崩溃不受 Java `try/catch` 约束**,进程当场消失,被系统重新拉起 —— 外部看到的就是"跑一会儿自己重启"
  - 这是 1.6.9 修 LuaState 泄漏时引入的回归:原作者版本的显式 `L.close()` 只有 `Console.java` 一处,其余全靠 `finalize()` 兜底;为修泄漏把显式 `close()` 扩到了 6 处(`LuaActivity` / `LuaService` / `LuaThread` / `LuaRunnable` / `LuaTimerTask` / `LuaAsyncTask`),二次关闭的路径就此成立 —— 生命周期终点显式 `close()` 一次后,wrapper 变为不可达,`LuaState.finalize()` 的兜底还会再 `close()` 一次
  - **修复**
    - `LuaState.close()` 加**幂等守卫**(已关闭直接返回),并改为「先置 0、再释放」:释放过程中若回调再次进入也不会重复释放
    - `LuaStateFactory.removeLuaState(long, LuaState)` 增加**归属校验**:`getExistingState` 在指针未知时会新建 wrapper 并登记同一指针,同一 `idx` 可能对应多个 wrapper,关闭 A 时若无条件 `remove(idx)` 会把仍存活的 B 从表里摘掉;随后 Lua 回调再拿到该指针会新建 C,而 A 的 `_close` 已释放了这块内存 —— B/C 后续操作全是 use-after-free
    - JNI 侧 `_1close` 增加 `cptr == 0` 早返回,作为第二道防线(native 越界无法靠 Java 兜底)
  - **已回退上一版基于错误根因的改动**:曾把问题归到「`LuaTimerTask` 每 tick 全量 GC + `LuaObject.finalize()` 抢 `LuaState` 锁导致 `FinalizerWatchdogDaemon` 超时」,并据此改了 GC 策略、给终结器加了无锁解引用队列。对照原作者代码后确认该写法在原版中**完全相同**,并非差异点,故 `LuaTimerTask` 与 `LuaObject` 已还原为原实现,避免留下无依据的改动
- **修复:网络回调与终结器两条路径上的 use-after-close**(`IllegalStateException` 打掉主线程 / `FinalizerDaemon` SIGSEGV)
  - 两份崩溃堆栈对应两个不同缺陷,共用同一条因果链:**判活与实际进入 native 不是原子的,且异常捕获范围过窄**
  - **主线程 `IllegalStateException: LuaState already closed`**(`Http$HttpTask.onPostExecute` → `LuaState.pushGlobalTable` → `getLuaObject`)
    - `onPostExecute` 在主线程执行(`AsyncTaskX.InternalHandler` → `finish`),而发起请求的 Lua 会话可能在网络往返期间就已销毁并 `close()` 掉 `LuaState`
    - 原实现在 `catch (LuaException)` 的**处理体内**调 `mCallback.getLuaState().getLuaObject("print").call(...)`:state 已关闭时 `getLuaObject` 第一步 `pushGlobalTable()` 抛的是 `IllegalStateException`,内层只 `catch (LuaException)` → 异常逃出 `onPostExecute` → 沿 `Handler.dispatchMessage` 终结进程
    - 同类漏点:即使 state 存活,脚本未定义 `print` 时 `getLuaObject` 得到 nil,对 nil 调 `call()` 抛 `LuaException`,同样逃出
    - **修复**:入口判空 + `isClosed()` 提前返回;`catch` 补 `IllegalStateException` 与 `Throwable`;错误上报抽成 `logErrorToLua()`,内部判活、兜 `Throwable`、失败静默
  - **`FinalizerDaemon` 上 SIGSEGV**(`LuaState.finalize` → `close` → `_close` → `pushJNIEnv` → `signal 11`)
    - 走到 `_close()` 说明 wrapper 的 `luaState` 字段**非 0**,即 `luaState == 0` 那道幂等守卫管不到这种情况(它对"字段置 0 后的重复调用"有效,对"字段仍有值但指针已在 native 侧失效"无效)
    - `finalize()` 原有两处问题:日志 `"finalize: " + luaState` 在拿到 monitor **之前**读字段;`catch (Exception)` 不够 —— 任何 `Throwable` 逃出终结器都会被 ART 记为未捕获异常并终结进程
    - **修复**:删掉该行日志,`catch` 收紧到 `Throwable`
    - **根因已在 native 侧消除(JNI 登记表 + 唯一入口设防)**
      - 失效指针之所以还能走到 `lua_close`,是因为 `getStateFromCPtr`(所有 native 调用的唯一入口)**只把 cptr 强转成指针就直接 `pushJNIEnv`** —— 对一个已经 `lua_close` 过的地址做 `lua_pushstring`,必然 SIGSEGV
      - 现在 `luajava.c` 维护一张 `lua_State` 登记表:`_1newstate` / `_1newthread` 登记存活,`_1close` 在真正释放前标记为已释放;`getStateFromCPtr` 命中「已释放且此后未重新登记」时返回 `NULL`,由 124 个 JNI 入口各自按返回类型提前返回(116 处 `lua_State *L = ...` 形式统一插入守卫,另含 `xmove`/`resume` 双指针与 `openLuajava`/`toThread` 等特例)
      - **关键点:不能只记「这个地址关过」。** `lua_State` 内存会被分配器回收,下一个 `luaL_newstate()` 完全可能拿到同一地址 —— 只按地址判断会把新 state 误判为失效,那是把偶发崩溃换成必现逻辑错误(实测旧方案 500 次 open/close 中地址复用 128 次、误判 250 次)。因此判定是「有登记项 **且** 标记为已释放 **且** 此后未被重新登记为存活」,被复用的新 state 会在 `_1newstate` 里把标记复位
      - 也不能用 `G(L)->ud` 作区分:`luaL_newstate()` 走 `luaL_alloc`,其 `ud` 恒为 `NULL`,没有区分能力
      - 协程随主 state 一并失效(`_1newthread` 登记所属主 state,主 state 关闭时一并标记),避免 `newThread()` 产生的 wrapper 绕过设防
      - **真机级行为验证**:抽出 `luajava.c` 中的登记表实现,与仓库自带的 Lua 源码(41 个 `.c`)一起在本机编译运行 —— 2000 次 open/close、2000 次地址复用(复用 1999 次、误判 0 次)、4 线程 × 200 state 并发 close(每个 state 恰好关闭一次、其余 600 次全部拒收)、协程随主 state 失效,全部通过
  - **顺带收紧的同类残留**
    - `LuaObject.call()`:判活与取锁之间 state 被关闭时,`checkedPtr()` 抛的 `IllegalStateException` 统一收敛成 `LuaException` —— `call()` 调用点遍布主线程回调(定时器、监听器、Http 回调、代理 handler),那里通常只 `catch (LuaException)`
    - `LuaObject.call_aux()`:`L.getTop()` 原本被调两次且中间隔着可能抛异常的取值循环,收进局部变量,避免两次读到不同栈深
- **修复:MCP 重复启动 APP、调试浮窗不注入**
  - **运行实例表按对象身份登记**:`LuaActivity` 的 `static HashMap<pageName, LuaActivity>` 改为 `CopyOnWriteArrayList<LuaActivity>`,允许同名页面共存。旧实现里两个项目都跑 `main.lua` 会互相覆盖,且 `onDestroy` 无条件 `remove(pageName)` 会删掉**别人**的登记 —— 表现为"MCP 按 luaDir 找不到运行实例、`stop_project` 停不掉"
  - **`run_project` 不再叠加实例**:项目已在运行时先结束旧实例再启动新的(始终只保留一个运行页面),并让新会话重新走 `onSessionStart`(调试浮窗按本次会话重新注入);`reuse=true` 才复用运行中的实例。等待运行实例出现改为用**启动前快照做差集**,只认本次新注册的那个 —— 旧实现按 luaDir 取"任意一个",常命中旧实例,于是 capture / 断言全部打到旧会话上,看起来就是"重复启动 + 浮窗没注入"
  - **`stop_project` 按对象身份等退出**:原用 `getActivity(pageName)` 判断,同名的另一个实例还在跑时会一直等到超时(误判"没停掉")
  - **会话钩子改为幂等安装**:新增 `session/SessionHooks.ensure(context)`,把 `FirewallHost` / `DebuggerHost` 的安装从「只在 `SplashWelcome.onCreate`」扩到 `MainActivity.onCreate` 与 MCP 启动运行之前。MCP 前台保活服务是 `START_STICKY`,进程被系统回收后重建**不会重走启动页**,旧实现此时从 MCP 触发运行就没有钩子 —— 调试浮窗不注入、防火墙也不生效
- **文档同步**:`assets/devdoc/MCP.md` 与 `assets/devdoc/SKILL.md` 补 `run_project` 的 `reuse` 参数与「重复调用语义」(默认先结束旧实例再启动、`reused`/`restarted` 返回字段、同名页面取最近启动者),并修正 `stop_project` 的 `timeoutMs` 参数与"按对象身份判断退出"的说明


## 1.6.8

- **新增「构建精简」开关**(设置 → 构建与签名,位于自定义签名之上,默认关闭)
  - 开启后只为项目**声明/引用**到的类生成 dex:扫描 `.lua/.aly` 里的 `import "..."`、`luajava.bindClass/newInstance("...")` 收集类名,连同必须类白名单生成 R8 keep 规则做可达性裁剪
  - **自动剔除 APK 内重复类**:项目 jar 中与 `core.apk` 模板重复的类被移除;整个 jar 都被模板覆盖时直接跳过;`libs/*.dex` 只做检测(全量重复才整体丢弃),避免破坏仍被需要的 dex
  - 必须类白名单覆盖 Lua 运行时/JNI 桥、Media3 反射发现的 HLS/DASH/SS/RTSP/RTMP、常用 Material/AndroidX 控件等静态分析不可见的入口
  - **不开启混淆**(`-dontobfuscate`):`luajava.bindClass("com.foo.Bar")` 依赖字符串类名,混淆后运行期即崩
  - R8 失败自动回退 D8 直转,构建不会因精简而失败;关闭开关时行为与旧版一致
  - 顺带修复 Maven 依赖被重复转 dex 的既有问题(此前 Java 编译链会把同一批 Maven JAR 再转一遍,导致同类落进两个 `classes*.dex`)
- **设置项合并**
  - 「通知提示」并入**主题与外观**;「错误日志」并入安全防护分区,该分区更名为**安全、网络与日志**
- **新增「网络代理」**(设置 → 安全、网络与日志,位于网络请求拦截与防火墙之间,**默认空白 = 直连**)
  - 支持 `host:port`、`http://host:port`、`socks5://host:port` 三种写法;端口须在 1..65535,非法输入标红且不改变当前生效值
  - 作用于编辑器自身走 OkHttp 的出口:**Maven 依赖下载**与内置 `OkHttpUtil`;配置变更后按 `NetworkProxy.revision` 自动重建 client,无需重启
  - **不走代理**:局域网协同(直连局域网 IP)、打包后的用户 APK(`:core-apk` 不含设置逻辑)、`Http.*`(裸 `HttpURLConnection`)
  - 实现在 `core` 的 `NetworkProxy`,仅 `:app` 会调用 `configure`,因此打包产物永远直连
- **开发文档随 APK 打包 + 新增 MCP 文档工具**
  - `SKILL.md`、`MCP.md`、`NETWORK.md` 由仓库根/`docs/` 移入 `app/src/main/assets/devdoc/`,构建后可直接在设备内读取
  - 新增 MCP `list_dev_docs`(列出文档与推荐阅读顺序)与 `read_dev_doc`(按名读取、支持按行分段),SKILL.md §0 增加「任何编码任务开始前先查文档」入口;工具总数 53 → 55
- **MCP 新增 `copy_file` 工具**:支持从其他项目/目录复制文件或目录到当前项目内
  - `source` 支持绝对路径、`fromProject/相对路径`,或直接「项目名/子路径」
  - `target` 指定项目内目标路径(缺省用源文件名置于项目根),`overwrite` / `recursive` 可控
  - 目标始终限制在当前项目根目录内,越界写入会被拒绝
- **TV / 大屏兼容性增强**:manifest 声明 `android.software.leanback`(required=false)与触摸屏非必需,新增 TV banner 与 `LEANBACK_LAUNCHER` 入口;项目卡片与设置项加入遥控器(D-pad)焦点高亮
- **新增视频/音频播放组件(Media3 / ExoPlayer)**:内置 `ExoVideoView`(带控制器,支持 HLS/DASH/RTSP/RTMP)与 `ExoAudioPlayer`(纯音频,支持后台音效)
  - 已接入 `BuiltinWidgets`、布局助手 `classes.lua` / `layoutData.lua` 与 `loadlayout2.lua` 白名单,并提供 `assets/doc` 文档
- **MCP 前台保活与通知栏常驻**
  - 新增「前台保活」开关:以前台服务(DataSync)常驻,降低退后台被系统回收的概率
  - 新增「通知栏常驻」:保活期间显示常驻通知,点击通知上的按钮可一键复制 MCP 访问地址
  - 新增「电池优化豁免」入口,一键拉起系统白名单授权
- **自定义签名文件设置**:可在「构建与签名」中指定自己的 `.jks` / `.keystore`(文件、库口令、别名、密钥口令);未配置或文件不可读时自动回退内置默认签名
- **局域网项目协同开发**
  - 内置**极简 Git 实现**(标准松散对象,可被 git 命令行读取):支持快照提交、提交历史与**回档**
  - 共享端:选择项目目录启动协同服务,局域网内其他设备可连接;连接端:把远端项目同步到本地目录
  - 连接端轮询增量变更,文件写入/删除后**实时刷新**编写端与客户端;MCP 的写入/删除会登记为变更广播给连接端
  - 新增「协同开发」页面(侧栏入口),提供角色切换、地址/端口/令牌配置、快照与回档
  - **共享范围收紧**:共享端只能选项目库根目录(`/storage/emulated/0/LuaForge-Studio/project/`)下的**一级项目文件夹**
    - 选择对话框锁根(`rootPath`),面包屑与「上一级」都无法越界;项目库根目录本身也不允许共享
    - 启动时二次校验(canonicalPath 比对),旧配置残留或手工改设置绕过界面也会被拒绝
    - 全量同步与增量同步都会校验远端路径,`../` 之类越界路径直接跳过并记日志
  - **连接端自动下载**:连上共享端即按远端项目名自动下载到本地项目库,不再需要手动挑落地目录
    - 下载过程在协同页显示 `正在下载 N / M` 进度,完成后提示实际落地路径
- **性能优化**
  - 修复**布局助手返回后主线程阻塞写盘**:`replaceCurrentFileContent` 原来在 ActivityResult 回调(主线程)里用 `runBlocking` 同步写文件,现在整体挪到 IO 线程,写盘完成后回主线程重开文件
  - 修复**文件选择器主线程扫盘**:`loadFilesAndDirectories` 改为挂起函数并在 IO 线程执行 `listFiles` + 逐项 `stat`;扩展名过滤的集合预先归一化,不再对每个文件重复 `map`
  - 修复**设置项逐字符落盘**:网络代理输入框原来每敲一个字符就调用一次 `saveSettings`(重写全部设置键),改为停止输入 500ms 后防抖写入一次
  - 修复**协同共享端热路径全库扫描**:`/collab/info` 不再统计 `fileCount`,原先每次请求都会对整个工作区逐文件读内容算 sha1,而连接端每批变更都会拉一次
- **设置项重组**
  - 语法高亮颜色合并进「编辑器配置」,不再单列卡片
  - 「构件设置」(打包架构)从「编辑器配置」移出,与「自定义签名文件」合并为独立的「构建与签名」卡片

## 1.6.7

- **修复日志 "失败 0" 被误记为 ERROR**:`RuntimeLog.logLua` 原按关键词(失败/错误/error...)判级别,把 `[svg] 校验失败 0`、`校验失败总数 = 0`、`23 items, 0 errors` 这类"零失败"的成功播报也记成 `[ERROR]`
  - 现改为:先查强错误信号(`traceback`/`attempt to`/`nil value`/`layout loading error`...),再对**以「关键词...0」或「0...关键词」收尾**的消息抑制为 INFO;关键词与 0 之间只允许分隔符与有限计数标签,`错误: 除数为 0` 这类真错误不受影响
  - 强错误信号优先于零计数抑制,避免真错误被误判为成功
- **Https 表化的向后兼容**:`get`/`post`/`upload`/`download` 仍注册在全局表 `Https` 下,同时把同一实现注册为**裸全局兼容别名**——仅当该全局名当前为空时注册,已被占用则不覆盖(不覆盖用户自定义函数)。旧项目 `get(...)` / `post(...)` 不再 `attempt to call a nil value`
  - `LuaFunctionRegistrar.registerLegacyHttpAlias` 统一处理;`describeFunctions` 同步暴露这四个裸名,保持「查看=运行时」
- **运行期按名加载接入 `lib/<abi>/`**:`LuaActivity.loadLib` / `LuaService.loadLib` 之前只查 `libDir` 与 `luaDir/lib*.so`,现按设备首选 ABI 优先查 `luaDir/lib/<abi>/lib<名>.so`,再回退 `lib/lib<名>.so`(与 `LuaDexLoader.loadArchLibs` 目录约定一致)
- **构件设置 ABI 三模式文案精简**:`同时包含 32 位与 64 位...` 等描述缩短为一行(中英同步),导航栏三块固定等高(标题 1 行 + 说明最多 2 行、超出省略),中英文换行数不同也不参差
- **彻底弃用旧「调试控制台」**，改用内置 `debugger.lua`（浮窗式调试器，来源 Aqora，已适配本项目 Lua 方言）
  - 删除 app 模块 `com.luaforge.studio.console.**`（约 40 文件）、core 侧 `ConsoleBridgeRef` 反射门面、MCP `ConsoleTools.kt` 与 manifest 里的 `ConsoleInitializer` 提供者
  - `core`/`a` 侧移除全部控制台埋点：`LuaActivity` 的 traced require / `onEvent` / 音量键唤回浮球 / `reportConsoleError`，`LuaJavaAPI` 的方法调用拦截与 popup 捕获，`LuaPrint` 回归原始简单实现
  - 适配点：本项目把 `lambda` 作为**解析器保留字**（`lambda(params) -> expr`），`debugger.lua` 原用的 `lambda(t):method(...)` 无法编译 → 改写为普通 `SimpleClass(t)`；不替换 `_G.error`（避免破坏 `pcall`/`assert`），仅接管 `_G.onError`；浮窗 `LayoutParams` 补 `type`（API≥26 用 `TYPE_APPLICATION_OVERLAY` 并查 `Settings.canDrawOverlays`，否则 `TYPE_PHONE`，无权限时回退挂 `decorView`）；颜色优先 `require "Colors"`，失败回退内置色
  - 加载源**内置到 assets**：`app/src/main/assets/debugger.lua`，由 `DebuggerHost`（LuaSessionHook）在会话启动时注入
- **所有 print 与调试信息统一走 debugger**
  - `debugger.lua` 覆盖全局 `print`：写入浮窗缓冲，并 `pcall(context.sendMsg)` 保留 `luaforge.log` 落盘
  - Lua 报错经 `_G.onError` 进入浮窗；`LuaActivity.sendError` 改为 `runFunc("onError", ...)` 未接管时才回退 `sendMsg`
  - `core` 的 `LuaSessionHook` 改为多槽接口并新增 `onSessionEnd(LuaState)`，`onSessionStart` 增加 `boolean toolLaunch` 形参；`LuaActivity` 提供 `addSessionHook`/`removeSessionHook`，工具型启动（布局助手）经 `debugger_disable` extra 抑制注入
- **MCP**：移除 6 个 `console_*` 工具，新增 3 个 debugger 工具
  - `debugger_status`：当前运行页面 / 项目 / 浮窗是否注入 / 缓冲条数
  - `debugger_outputs`：读取浮窗缓冲（print / 报错），支持 `limit`、`keyword` 过滤
  - `debugger_clear`：清空浮窗缓冲
  - 数据源为运行中 LuaState 暴露的只读全局 `__lfDebugger`，与浮窗展示同源
- print/报错只进调试浮窗，不再在屏幕重复弹 Toast
  - 浮窗接管 `print`/`onError` 后调用 `LuaActivity.setDebuggerActive(true)`，`MainHandler` 在该标记期间跳过旧 Toast 回显（仅落盘 `luaforge.log`）
  - 浮窗销毁时复位标记，非调试运行保持原有 Toast 行为
- 浮窗与 PopupMenu 弹窗改用圆角（20dp）：浮窗底色随模式在 `Colors.colorPrimary` / 报错红之间切换，PopupMenu 经 `mPopup` 反射铺圆角背景
- **Jetpack Compose 支持**：Lua 用 table 描述 UI 树，由 Kotlin 桥渲染为 Material3 组件(桥随 core 编译,无外部 dex 方案)
  - 新增全局函数 `compose(tree)`（返回可挂载的 `ComposeView`）/ `composeContent(tree)`（直接设为当前页面内容视图），由 `LuaActivity.initLua` 注册
  - 支持标签：`Column` / `Row` / `Box` / `Card` / `Text` / `Button` / `Spacer` / `Divider`；通用属性 `padding` / `fillMaxWidth` / `width` / `height` / `background` / `corner`；颜色写作 `0xAARRGGBB`
  - 不直接调用 `@Composable`：`@Composable` 函数签名被编译器改写（注入 `Composer`）且必须在 composition 上下文执行，Lua 无法直接调用，故采用「描述树 → 渲染」形态
  - 新增模板 `templates/Compose.zip`（可直接运行的最小示例）与文档 `assets/doc/Compose.md`
- 编辑器新增**符号自动补全**（设置 → 编辑器配置，默认开启）
  - 点击底部符号栏的 `(` `[` `{` `"` `'` 时自动补成对，并把光标移到括号中间；关闭后仅插入单个符号
- 设置新增**打包设置**卡片：选择打包时保留的 CPU 架构
  - 三选一：**通用版**（32 位 + 64 位）/ **arm64-v8a**（64 位）/ **armeabi-v7a**（32 位）
  - 清理阶段按选择裁剪 APK 的 `lib/` 目录，减小产物体积
- **MCP 默认端口由 `8787` 改为 `9123`**
  - 代码 `McpManager.kt` / `SettingsManager.kt` 三处默认值同步；设置页仍可改（1024–65535）
  - 文档 `assets/devdoc/MCP.md`、`assets/devdoc/SKILL.md` 中示例地址一并更新
- 设置 → 编辑器配置：移除「滑动手势」开关及其在编辑器中的上下滑动显隐快捷功能栏逻辑
  - 同步清理 `CodeEditorView` 的触摸监听、`EditorTabs`/`CodeEditScreen` 的透传链路、`SettingsManager` 字段与 `get_settings` 暴露项
- 修复与增强**布局助手**（`assets/layouthelper/main.lua`）
  - 修复：启动诊断误报。无三方库的项目（N 三方库）本应 `dex_loaders=0 scanned=0`，旧实现却把这条无害统计经 `Error()` 记为 `[ERROR]`，且日志出现 `[Layouthelper] [Layouthelper]` 双前缀 → 现统一日志出口（仅本函数补标签），诊断降级为 `INFO`，并追加 `libs_exists` / `lib_files` / `third_party_views` 便于判断
  - 修复：图片属性候选漏配 `.jpeg` / `.webp` / `.bmp` / `.gif`，且未做大写兼容 → `addDir` 补齐并大小写不敏感
  - 增强：项目 `libs/*.dex` 中解析出的三方 View 子类会**注册为全局控件**并加入「添加控件」列表（新增「三方控件」分类，上限 80 个）；点击时若未预注册，经 `_G.__lfThirdParty` 懒解析；仍解析不出时给出明确报错而非静默失败
  - 修复：`libsDir.listFiles()` 为 nil 时不再崩溃（空目录保护）
- **代码补全范围扩大**：新增项目函数与全局函数补全
  - 跨文件扫描项目内 `.lua`/`.aly` 的 `function name(...)` 定义并加入补全（跳过注释、长注释与 `build`/`.git` 等目录）
  - `function M.foo(...)` / `M:foo(...)` 归入「表名 → 成员」，输入 `M.` 时提示成员
  - 同时把 `settings.json` 的 `global_utils` 在运行时会注册的全局函数（经 `LuaFunctionRegistrar.describeFunctions`，与运行时同源）一并补全
  - 接入点 `EditorViewModel.refreshExtraFunctions()`（打开项目时于 IO 线程扫描并注入已打开编辑器）
- **网络请求函数改为全局表 `Https`**：`get`/`post`/`upload`/`download` 由裸全局名改为 `Https.get` / `Https.post` / `Https.upload` / `Https.download`
  - 反射注册路径同步跳过 OkHttpUtil 的这四个方法，确保裸全局名不再注册（`registerUtilClass` / `describeFunctions` / `findUtilMethod` 共用 `skipReflectiveMethod` 规则）
  - `OkHttpUtil.kt` 重构：四处重复逻辑合并为 `applyCommonHeaders` + `execute`，`OkHttpClient` 改双重检查锁，响应体一律 `use{}` 关闭避免连接泄漏
  - 文档 `assets/doc/OkHttpUtil.md` 与 MCP 的 `note` 同步为 `Https.*`
- 编辑器配置调整
  - 移除「智能排序」开关（及 `SettingsManager` / `CodeEditScreen` / `DraggableSymbolPanel` 中整套频率统计逻辑）
  - 新增「长按选中整行」开关（设置 → 编辑器配置，默认开启），关闭后长按不再整行选中
  - 编辑器配置各项统一改为**默认开启**（`enableTabHistory` / `completionCaseSensitive` / `hexColorHighlightEnabled` 等）
- **原生库与三方库动态加载**
  - 新增项目 `lib/<abi>/`（`arm64-v8a` / `armeabi-v7a`）分架构加载原生库，无该 ABI 子目录时回退 `lib/*.so`；`libs/` 继续加载扁平 `.so` 与动态加载 `*.dex` / `*.jar`（`LuaDexLoader.loadArchLibs` / `loadLibs`）
  - 加载后 `require "模块名"`（`libcjson.so` → `require "cjson"`）；`libs/` 的 dex 加载后其类可按裸类名或全限定名直接在 Lua 使用
  - MCP 新增 `list_project_libraries` 工具，列出项目 `lib/<abi>/*.so`、`libs/*.dex|jar`、`libs/*.so` 与设备首选 ABI（工具数 48 → 49）
- **错误日志:记录 / 查看 / 导出 + Lua 错误不再拖崩编辑器**
  - `LuaActivity` 的错误出口统一收敛为 `sendError(String, Throwable)` 并加**重入守卫**:`onError` 回调自身再报错时只落盘、不再递归(此前会 StackOverflow 把整个进程带崩)
  - `runFunc` / `doString` 的 catch 从 `LuaException` 放宽到 `Throwable`;`MainHandler` 的 case 1/2/3 加兜底,主线程 Handler 抛出的异常不再直接终止进程
  - 设置页新增「错误日志」卡片:记录开关(`webide_log_config`,默认开)、查看(只读 `[ERROR]` 行)、导出(FileProvider 分享 `luaforge.log`)、清除
  - 新增 `LogFileAccess`(读/清空日志),开关状态经 `LogConfigRepository.isLogEnabled()` 读取
- **编辑器 ViewModel 泄漏修复**:`EditorViewModel.onCleared()` 原来用 `removeListener { }` 移除设置监听器 —— 传入的是新 lambda,`equals` 不成立,原监听器一直留在 `SettingsManager`(单例)里持有已销毁的 ViewModel。改为保存同一引用后按引用移除
- **构建类型精简**:删除「未加密版」(`BuildType.UNENCRYPTED`),构建对话框只剩 跟随项目设置 / Debug / Release
- **项目属性文案**:「加密项目」→「Lua代码加密」,「合并dex」→「第三方库合并」(中英同步)
- **设置页合并与改造**
  - 「打包设置」与「编辑器配置」合并进同一张卡片,并更名为**构件设置**
  - ABI 选择改为**导航栏样式**:三种模式横排、选中高亮、必选其一(`AbiTargetNavBar` 取代原 `AbiTargetOption` 单选列)
- **关于页**:新增开发者「恣桐」,并将 GitHub 仓库地址统一为 https://github.com/VerdGard/LuaForge-Studio
- **模板统一补齐目录**:`ProjectUtil.extractTemplate()` 解包后为所有模板创建 `libs/`、`lib/arm64-v8a/`、`lib/armeabi-v7a/`
- **core / core-apk 只出 Release 变体**:`androidComponents { beforeVariants(debug) { it.enable = false } }`;`app` 的 `debug` 构建补 `matchingFallbacks += listOf("release")`
- **MCP:运行完成后取信息并退回编辑界面**
  - `run_project` 新增 `waitMs` / `capture`(`debugger`/`errors`/`log`) / `clearLogs` / `captureLines` / `stop` / `returnToEditor`:`stop=true` 时在 `waitMs` 后抓取运行输出、结束运行并回到编辑界面
  - 新增 `stop_project` 工具,用于单独关闭残留运行实例并回编辑界面(工具数 49 → 50)
- **MCP:读文件不转义 + 大文件按行读写与校验**
  - `read_file` 新增 `raw=true`(直接返回文件原文,不包 JSON、不做转义)、`startLine`/`endLine`(1 起算闭区间)、`withMd5`;`read_files` 同步
  - `write_file` 新增 `mode`(`overwrite`/`replaceLines`/`append`) 与 `expectedMd5`/`expectedLines` 写入前校验;返回带 `lines`/`md5` 便于比对
- **文档**:`assets/devdoc/SKILL.md` 工具数同步 50 并补「一次性运行取信息」流程、大文件读写校验、错误日志入口;`assets/devdoc/MCP.md` 同步工具清单与 `run_project`/`stop_project`/`read_file`/`write_file` 说明
- **打包设置文案**：「仅 64 位」改为 `arm64-v8a`、「仅 32 位」改为 `armeabi-v7a`（中英文案同步）
- **废除 Lua 侧 Jetpack Compose 桥与液态玻璃控件**
  - 移除全局函数 `compose(tree)` / `composeContent(tree)` 与 `LuaCompose.kt`（注册处 `LuaActivity.initLua` 一并删除）；Lua 项目改回 `loadlayout` / 原生 View 体系
  - 移除内置控件 `LiquidGlassView`（`core` 的 `widget/glass`、backdrop 依赖 `io.github.kyant0:backdrop-android`）；`BuiltinWidgets`、布局助手 `classes.lua` / `layoutData.lua`、白名单注释同步清理
  - `core` 模块不再需要 Compose：移除 `kotlin.compose` 插件、`buildFeatures.compose` 与 `compose.ui` / `foundation` / `material3` 依赖（IDE 自身 UI 仍在 `app` 模块使用 Compose，不受影响）
  - 删除模板 `Compose.zip` / `LiquidGlass.zip` 与文档 `doc/Compose.md` / `doc/LiquidGlassView.md`；`list_widgets` 示例改回 `MaterialTextField`
- **移除 `MemUtil` 全局工具**
  - 删除 `core` 的 `MemUtil.kt` 与底层 `libmemkit.so`（JNI 源 `app/src/main/jni/memkit/`、构建入口 `CMakeLists.txt` 一并移除）
  - `settings.json` 的 `global_utils` 白名单由 7 项减为 6 项；`LuaFunctionRegistrar.UTIL_CLASS_MAP`、新建项目「全局工具」选项、文档 `doc/MemUtil.md` 同步清理
  - `ApkBuilder.UTIL_NATIVE_LIBS`（用于打包时保留工具类原生库）整体移除
- **修复调试浮窗的两个显示问题**
  - 返回编辑器时浮窗延迟销毁：根因是浮窗走系统级悬浮窗（`TYPE_APPLICATION_OVERLAY`），独立于运行界面生命周期，要等 `LuaActivity.onDestroy` 才移除
  - 浮窗会浮现在其他程序之上：现在浮窗始终挂到运行界面的 `DecorView`，与运行界面同窗口 —— 界面不可见即隐藏、界面销毁即移除，仅在本项目运行界面显示
  
## 1.6.5
- 新增 `MemUtil` 全局工具类与底层 `libmemkit.so`(C 实现,内存**读写 / 搜索**,风格接近 GameGuardian)
  - 在项目 `settings.json` 的 `global_utils` 加入 `MemUtil` 即注册为 Lua 全局函数;也可 `require "memkit"` 直接用原生接口(可选参数语义更完整)
  - 能力:root 检测、进程名→pid、`/proc/<pid>/maps` 区域枚举、原始字节 / 整数(按位宽符号扩展)/ 浮点 / C 字符串的读写,以及 GG 式搜索(首扫 + 续扫原地缩小 + 结果遍历 + 批量修改 + 当前值快照刷新);类型覆盖 `byte` / `word` / `dword` / `qword` / `float` / `double` / `utf8`
  - 权限模型如实反映内核约束:**自身进程**无需 root(走 `process_vm_readv/writev`);跨进程需 `PTRACE_MODE_ATTACH`(root 或同 uid 同签名),Android 10+ SELinux enforcing 下即使 root 也可能被拒 —— 失败时带 errno 抛异常,不静默返回 0
  - 单点读写失败抛 `IllegalStateException`(含 pid / addr / errno),用 `pcall` 包裹;批量搜索不抛(部分区域不可读属常态)
  - 函数名统一加 `mem` 前缀(`memScan` / `memReadInt` / ...),避免污染全局命名空间;详见 [app/src/main/assets/doc/MemUtil.md](app/src/main/assets/doc/MemUtil.md)
- 修复打包时 `global_utils` 工具类的原生库被当「未引用」删除(即 `MemUtil` 打包失效)
  - 根因:`cleanUnusedLibraries` 只按 Lua 侧 `require` / `import` 扫描出的模块判定 `.so` 去留,而工具类是在 **Java 侧** `System.loadLibrary`,脚本里**不会**出现 `require "xxx"` → 该 `.so` 永远匹配不上,打包时被删
  - 症状:IDE 内预览正常(用 `nativeLibraryDir` 里的库),打包出的 APK 里该工具类整体失效、直到调用才报错
  - 现在新增 `UTIL_NATIVE_LIBS`(工具类名 → 其 `loadLibrary` 的原生库)映射,清理阶段显式保留;清理策略仍是「引用才保留」,非工具类项目体积不受影响

## 1.6.4

- 构建项目支持选择构建类型（构建时弹出 MD3 对话框）
  - **跟随项目设置**（默认）：加密与调试模式均取项目属性里的设置
  - **未加密版**：Lua / ALY 源码不做加密处理，以明文脚本打包
  - **Debug 版**：开启调试模式（打包内 `settings.json` 的 `debugmode` 置为 true）
  - **Release 版**：关闭调试模式（`debugmode` 置为 false）
  - 未加密与调试模式是两个独立维度：只有「未加密版」会关掉加密，调试模式默认仍沿用项目自身设置
- 设置 → MCP 服务：每个访问地址独立一行并带**复制按钮**，一键复制到剪贴板
- 设置 → 安全防护 → 网络请求拦截：允许 / 拒绝主机名单支持**单条删除**与**清空全部**，列表行改为卡片式并配删除按钮
  - 名单超过 5 条时自动折叠，可展开查看并逐条清理
- MCP：新增 `global_utils` 工具类的查看与调用能力，工具总数 42 → 44
  - `list_global_utils`：查看项目 `global_utils` 配置，以及这些工具类在**运行时会实际注册**的 Lua 全局函数（参数、返回类型、context 注入、同名覆盖）
    - 注册清单与运行时反射注册共用同一套规则，不会与运行结果漂移
    - 顺带暴露 `unknown`（settings.json 里拼错的名字，运行时只会静默跳过）
    - 同时返回当前正在运行的页面（`runningPages`），便于确认调用目标
  - `call_global_util`：在**运行中**的项目里调用 `global_utils` 注册的 Lua 全局函数（如 `dp2px`、`parseColor`）
    - 与项目自身调用**同一条路径**（运行实例主线程执行），`dp2px`、`statusBarHeight()` 这类需要真实 `Context` 的 UI 函数也生效（首个 `Context` / `Activity` 形参由框架自动注入）
    - 参数支持 JSON 数组或分隔字符串（自动推断 number / boolean / null），并按形参类型做个数与类型校验
    - 需要控件 / Java 对象 / Lua 回调的函数（如 `GlideUtil.loadImage` 需 `ImageView`、网络请求、Recycler 适配器）会明确拒绝并说明原因
- 新增「调试控制台」（浮球 + 非全屏面板，竖屏 BottomSheet / 横屏侧栏两种形态）
  - 浮球：自适应长方形胶囊，支持拖动与点击，未读 Lua 错误以内嵌计数芯片呈现；崩溃时转为 error 色
  - 面板 6 页签：输出 / 结构 / 环境 / Logcat / 调试 / 设置（页签由左侧竖排导航承担）
    - 输出：print / Lua 报错 / Toast / Snackbar，按文件分组，含逐参 Lua 类型与真实类型
    - 结构：当前项目文件树（惰性展开），选中 `.lua` 显示悬浮操作栏
    - 环境：环境信息 / Lua 模块 / 原生库 / Java 类库 四类折叠卡
    - Logcat：按等级（V / D / I / W / E / F / S）过滤，日志分块懒加载、主线程只增量追加
    - 调试：重启项目 / 重建当前文件
    - 设置：输出 / 拦截 / 报错 分组开关（默认全折叠）
  - 面板不占满全屏（内容区固定高度），关闭重开保留上次页签
  - 仅在**调试运行（debugmode 项目）**时激活捕获；从隐藏 / 关闭状态按音量下键可唤回浮球
- MCP：适配调试控制台，新增 6 个只读工具，工具总数 44 → 50
  - `console_status`：控制台状态（会话 / 面板 / 当前文件与布局 / 捕获开关 / 缓冲与错误计数）
  - `console_outputs`：控制台「输出」缓冲（print / 报错 / Toast / Snackbar，含逐参 Lua 类型与真实类型）
  - `console_events`：控制台事件条目（Lua 侧被实际调用的函数及参数摘要）
  - `console_modules`：控制台「环境」信息（require 模块 / bindClass 类 / `libs/*.dex` 方法签名）
  - `console_logcat`：本调试会话 logcat（与控制台「Logcat」页同源）
  - `console_clear`：清空控制台输出缓冲（与 `clear_logs` 清 `luaforge.log` 互补）
  - 与 MCP 既有 `get_logs` / `get_runtime_errors`（读 `luaforge.log` 文本）不同，这批工具读的是控制台的**结构化缓冲**，与浮窗展示同源
  - 仅在**调试运行（debugmode 项目）**时产生数据；详见 [assets/devdoc/MCP.md](app/src/main/assets/devdoc/MCP.md)
- 修复 `global_utils` 注册函数的小数入参调用失败
  - 之前 `LuaState.toJavaObject` 得到的 `Double` 直接传给 `Float` / `Int` 形参会抛 `argument type mismatch`（如 `dp2px(16.5)`）
  - 现在按形参类型做数值收窄，不再依赖 Java 的自动转换
- `LuaActivity` 新增运行实例定位能力（`getPageName` / `getRunningActivities` / `getActivityByLuaDir`），并给 `sLuaActivityMap` 的读写加同步
- 新增 `memory` 库（`core/src/main/resources/lua/memory.lua`），纯 Lua 内存管理，`require "memory"` 即可使用
  - `start(cfg)`：自动模式，内部用 `Handler` + 协程定时巡检，不额外起线程
  - `start_manual(cfg)` + `tick()`：手动模式，由项目自己驱动巡检节奏
  - 自适应 GC：按当前用量与峰值比例动态调 `setpause` / `setstepmul`
  - 泄漏检测：滚动窗口采样（最多 10 次）统计平均增长，持续增长即告警并回收；回落则进入冷却或分步 GC
  - `stop()` / `monitoring()` / `force_gc()` / `get_status()` / `on_destroy()` / `help()`
  - 入参越界（如 `pause`、`stepmul`、`interval`）自动收敛到合法默认值
- 新增**液态玻璃控件** `LiquidGlassView`（基于 [Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass) 的 backdrop 效果）
  - 用 `ComposeView` 把 Compose 侧效果包成普通 Android View，使 `loadlayout` / 布局助手能像普通控件一样使用
  - 属性：`cornerRadius`（圆角 px）、`blurRadius`（背景模糊 px）、`glassColor`（玻璃底色 ARGB）
  - 已同步：布局助手控件清单（`classes.lua` 短名 + `layoutData.lua`「特殊视图」分类）、白名单放行 `com.luaforge.studio.`、文档 `assets/doc/LiquidGlassView.md`
  - MCP 新增 `list_widgets`，列出内置控件及其可写属性
  - 低端 / 旧版本设备由库自行降级（跳过不支持的 RenderEffect / RuntimeShader），不崩溃
- 三方控件支持（设置 → 编辑器配置，默认开启）
  - 使用 `.aly` 布局前预载项目 `libs/*.dex|jar`，并把 `DexClassLoader` 链路打通到裸类名解析
    - 背景：`luajava.bindClass` 走 `Class.forName`，只看宿主 classpath，看不到 `activity.loadDex` 追加的装载器
  - 关闭后仅允许系统与官方控件（布局助手按白名单门控）
- 项目属性新增「图标路径」（`settings.json` 顶层 `iconPath`）
  - 路径框只读 + 文件夹按钮：仅改引用路径，不复制文件，文件选择器锁根在项目内
  - 点击大图更换图片：走内置文件选择器（默认 `/sdcard/DCIM`），选中即复制到项目根并保持原名
  - 路径自检：绝对路径 / 含 `..` / 空值一律回退 `icon.png` 并回写修正
  - 项目卡片缩略图跟随 `iconPath`，保存后即时刷新
- 项目属性新增「构建选项」：`encrypt`（加密项目）与 `mergeDex`（合并 `libs/*.dex`），存于 `settings.json` 的 `application` 层
  - `mergeDex` 开启时把 `libs/*.dex` 移出 `assets`，并按现有 `classes*.dex` 续号重命名到 APK 根
- 新增「防火墙」（设置 → 安全防护，两项默认开启）
  - 越级写入拦截：运行中的项目写入 / 删除 / 重命名其它项目目录时拦截，读取不受影响
  - 自我守护：拦截项目删除或移动 LuaForge-Studio 工作目录的行为
  - Lua 侧改写写入入口：`io.open` / `io.output`、`os.remove` / `os.rename`、`os.execute` / `io.popen`（含危险命令词法判定）、`lfs.remove` / `rmdir` / `rename`
  - Java 侧同步拦截 `File`、`LuaUtil`、`Runtime.exec`、`ProcessBuilder` 与输出流构造
  - 命中时弹 MD3 对话框说明，并按项目累计「已守护 N 次」，计数显示在设置页
  - 仅在编辑器内运行项目时生效（需项目开启调试模式）；打包成 APK 后不含防火墙逻辑
- 设置 → 安全防护：由原「网络请求拦截」卡片扩展而来，内含「网络请求拦截」「防火墙」两个分区标题
- 布局助手（`loadlayout`）：修复 `@id/xxx`、`@+id/xxx` 形式的控件引用
  - 之前引用未在 `views` 表注册的 id 会直接抛 `attempt to index a nil value`
  - 现在先剥离 `@id/` / `@+id/` 前缀再查表，仍找不到时给出可读报错（`deferred attribute references undefined id: xxx`）
  - 核心库 `core/src/main/resources/lua/loadlayout.lua` 与布局助手 `app/src/main/assets/layouthelper/loadlayout2.lua` 双源同步
- 布局助手：控件清单移除 9 个易混淆 / 已废弃控件，并加入容错合并
  - 移除 `AppCompatImageButton`、`AppCompatCheckedTextView`、`AppCompatRatingBar`、`AppCompatToggleButton`、`AbsoluteLayout`、`CheckedTextView`、`ImageButton`、`RatingBar`、`ToggleButton`
  - 类名表与中文名表改为按表长容错合并，两表长度不一致时不再因 `nil` 拼接崩溃
- 文件树：文件/文件夹长按菜单新增「复制相对路径」（相对项目根目录）
- 编辑器：自动换行支持**按项目独立**（设置 → 编辑器配置可开关，默认开启）
  - 关闭时所有项目共用同一个全局换行设置；切换项目 / 文件后立即应用，无需手动再切一次
- 编辑器：长按顶部运行按钮可「运行当前文件」（当前标签为 `.lua` 时展开菜单）
  - 单击运行按钮行为不变，仍运行项目入口 `main.lua`
- 崩溃页：新增崩溃现场诊断 `[Diagnostics]`，分区展示
  - 全线程 dump：标注非 `RUNNABLE` 线程状态，便于交叉定位卡死线程与持锁线程
  - `LuaState Registry`：`LuaStateFactory.snapshotStates()` 列出所有注册过的 native 指针及 wrapper 是否已关闭
    - 只读裸指针字段，不调用 `LuaState` 的同步方法，避免在「LuaState monitor 卡死」现场让采集线程自锁
  - `Running Lua`：列出当前运行中的 Lua 页面及其 `luaDir`
  - 完整诊断同时落盘 `filesDir/crash_report/`，文件名带毫秒时间戳，供 adb pull 挖掘
  - 采集上限 300 KB，超限截断，避免 dump 撑爆 Binder Intent
  
## 1.6.3
- 新增「网络请求拦截」(设置 → 网络请求拦截,默认关闭)
  - 所有网络请求在真正发出前弹出 MD3 对话框展示方法、主机、完整地址、请求头、请求体与来源,用户允许后才放行
  - 覆盖范围:编辑器自身请求 + 用户项目请求
    - `http.*`(HttpURLConnection)、`okhttp.*`(OkHttp 拦截器);图片加载与 WebView 请求不拦截
  - 按主机记忆允许/拒绝,列表可在设置中查看与清空;也可随时关闭整个开关
  - 用户项目打包成 APK 后**不含**拦截逻辑(`:app` 的决策器不进入 `:core-apk`),因此打包后不拦截
  - 详见 [assets/devdoc/NETWORK.md](app/src/main/assets/devdoc/NETWORK.md)
- `http.*` 请求体预览截断到 16KB,避免大请求体额外占用内存

## 1.6.2
- MCP:新增 17 个工具,工具总数 25 → 42
  - 文件:`read_files`、`rename_file`、`make_directory`、`file_info`、`search_in_files`、`replace_in_file`、`replace_in_files`、`clean_compiled`
  - 编辑器:`refresh_editor`、`get_selection`、`goto_line`、`editor_history`(撤销/重做)、`check_syntax`
  - 项目:`list_templates`、`create_project`、`restore_backup`
  - 界面:`wait_for_text`(轮询等待界面就绪)
- 修复 MCP 写入代码后编辑器界面不刷新
  - `write_file` / `create_file` 写入后会同步刷新编辑器中已打开的同名标签
  - `delete_file` 会关闭对应标签,`rename_file` 会同步标签路径
  - 新增 `refresh_editor` 用于外部改动后强制刷新
- 编译验证不再残留产物
  - `compile_file` 默认在验证成功后删除 `.luac` / `.alyc`,需要产物时传 `keepOutput=true`
  - 新增 `clean_compiled` 清理历史残留(支持 `dryRun` 预览)
- 详见 [assets/devdoc/MCP.md](app/src/main/assets/devdoc/MCP.md)

## 1.6.1
- 修复 `loadlayout` 因属性别名导致整棵布局加载失败的问题
  - 支持 `width` / `height` / `weight` / `margin*` 等常见别名,自动归一化为 `layout_*`
  - 未知或无法设置的属性改为记录告警后跳过,不再中断整棵布局
- Lua 运行时错误现在会写入 `luaforge.log`(此前仅输出到 logcat,无法事后排查)
- MCP 新增运行时界面检查能力:`dump_screen` / `check_screen` / `get_runtime_errors` / `clear_logs`
  - 调试运行后可断言屏幕内容是否符合预期,并自动识别错误弹窗
  - 详见 [assets/devdoc/MCP.md](app/src/main/assets/devdoc/MCP.md)

## 1.6.0
- 新增 `libdecrypt.so`，支持 Lua 加密脚本自动解密加载
  - 提供 `decrypt.loadfile()` / `decrypt.dofile()` / `decrypt.load()` 接口
  - 兼容 `.luae` 加密格式及普通 `.lua` / `.luac` 文件
  - 复用 `ldump.c` / `lundump.c` 保护配置，加解密算法一致

## 1.5.0
- 支持 Maven 依赖自动下载与打包（JAR 类型）

## 1.4.0
- 优化补全数据加载机制：检测到版本变更时自动重建补全数据缓存，确保代码补全与新版本一致
- 优化应用启动流程

## 1.3.0
- 增加 `com.luaforge.studio.widget.textfield.MaterialTextField` 组件

## 1.2.1
- 增加 `onActivityReenter` 回调函数

# Lua 扩展语法

> 本章内容逐条对照 `app/src/main/jni/lua/{llex.c,lparser.c,lcode.c}` 核实。
> **解析器支持 ≠ 推荐使用**:仓库内 `.lua` / `.aly` 实际只用了 `try/catch`
> (`assets/layouthelper/main.lua`)。给业务代码写逻辑时优先用标准 Lua 写法
> (`if/elseif`、`pcall`、`local`),扩展语法只在确有收益时才用。

## 1. 运行时基线

`lua.h` 的版本宏**不自洽**:`LUA_VERSION_MAJOR/MINOR/RELEASE` 写着 `5/5/0`,但
`LUA_VERSION_NUM` 是 `504`。代码结构与 API(`lua_newuserdatauv`、`lua_resetthread`)
都是 **Lua 5.4 系列**,在其上做了本仓库的语法扩展。写文档或注释时不要断言"Lua 5.5"。

预编译块签名被改为 `LuaForge-Studio\n`(`lua.h:33`)——**标准 `luac` 的产物与它不兼容**,
不要外部编译后塞进来。

---

## 2. 词法扩展

### 2.1 运算符与符号

下表全部由 `llex.c` 的词法分支实现(`case '!': ...` 一带,约 690–745 行):

| 符号 | 词法结果 | 说明 |
|------|----------|------|
| `!` | `TK_NOT` | 等价 `not` |
| `!=` | `TK_NE` | 等价 `~=` |
| `&&` | `TK_AND` | 等价 `and` |
| `\|\|` | `TK_OR` | 等价 `or` |
| `?` | `TK_QUESTION` | 三元运算符起始(见 §3.1) |
| `?.` | `TK_OPTDOT` | 可选访问(见 §3.2) |
| `??` | `TK_NULLCOAL` | 空值合并(见 §3.3) |
| `\|>` | `TK_PIPE` | 管道(见 §3.4) |
| `$` | `TK_LOCAL` | **`local` 的缩写**,注意不是"声明新变量"而是纯替换 |
| `@` | `TK_DBCOLON` | **`::` 的缩写**(标签) |
| `\` | `TK_LAMBDA` | Lambda 起始符(见 §3.5) |

> `let` 只出现在词法表 `luaX_tokens` 里,**解析器没有任何分支处理 `TK_LET`** ——
> 写了会直接语法错误。不要用。
>
> `global` 是**真正的保留字**(`RESERVED` 枚举成员,不在 `LUA_COMPAT_GLOBAL` 条件内),
> 可用 `global x` / `global <const> y` / `global *` / `global function f() end`
> 显式声明全局(`lparser.c:2582` `globalstat`)。仓库内无使用案例。

### 2.2 复合赋值

12 个,全部在 `lparser.c:1835` 的分支里实现:

| 操作符 | 等价于 |
|--------|--------|
| `+=` | `a = a + b` |
| `-=` | `a = a - b` |
| `*=` | `a = a * b` |
| `/=` | `a = a / b` |
| `//=` | `a = a // b` |
| `%=` | `a = a % b` |
| `^=` | `a = a ^ b` |
| `..=` | `a = a .. b` |
| `&=` | `a = a & b` |
| `\|=` | `a = a \| b` |
| `<<=` | `a = a << b` |
| `>>=` | `a = a >> b` |

**没有** `&&=` 与 `||=`(词法里 `&&` 直接归为 `TK_AND`,没有对应的赋值形态)。

```lua
local counter = 10
counter += 5        -- 15
counter *= 2        -- 30

local message = "Hello"
message ..= " World"    -- "Hello World"

local flags = 0xC
flags &= 0xA        -- 0x8
```

---

## 3. 语法扩展

### 3.1 三元运算符

**语法**:`cond ? a : b`,实现见 `lparser.c:1535`(`subexpr` 尾部,`limit < 1` 时生效)。

```lua
local age = 18
local status = (age >= 18) ? "adult" : "minor"     -- adult

-- 可嵌套:内层会先结合
local score = 85
local grade = score >= 90 ? "A" : score >= 80 ? "B" : "C"   -- B
```

`cond` 为真取 `a`,否则取 `b`。**短路语义**:只有被选中的分支会被求值。

### 3.2 可选链

**语法**:`obj?.field`、`obj?.[key]`,实现见 `lparser.c:1306`。

```lua
local user = { profile = { name = "Alice" } }

print(user?.profile?.name)          -- Alice
print(user?.profile?.address?.city) -- nil,不会报错

local city = user?.profile?.address?.city ?? "unknown"   -- unknown
```

⚠️ **`obj?.method()` 可选调用未实现**:解析器在 `?.` 后遇到 `(` 会直接抛
`optional call not implemented yet`(`lparser.c:1313`)。要安全调用请自己判空:

```lua
if user?.callback then user.callback() end
```

### 3.3 空值合并

**语法**:`a ?? b`。左值为 `nil` 时取右值,否则取左值。

```lua
local name = nil
local display = name ?? "Anonymous"   -- "Anonymous"

local count = 0
local result = count ?? 100           -- 0(0 不是 nil)

local a, b, c = nil, nil, 42
local value = a ?? b ?? c ?? 0        -- 42
```

与 Lua 的 `or` 的区别:**`??` 只对 `nil` 生效**,`false` 与 `0` 不会被跳过。

### 3.4 管道运算符

**语法**:`value |> f`,结果等价于 `f(value)`。实现见 `lcode.c:1942` `luaK_pipe`。

```lua
local double = function(x) return x * 2 end
local add1   = function(x) return x + 1 end
local square = function(x) return x * x end

local result = 5 |> double |> add1 |> square    -- ((5*2)+1)^2 = 121
```

### 3.5 Lambda 表达式

**语法**:`\params -> expr`、`\params -> do ... end`、`\params => expr`、`\params => do ... end`。

参数列表的括号**可省**(`lambda_parlist`,`lparser.c:1104`)。用 `->` 或 `=>` 都行,
两者的区别只在书写偏好 —— 两者都同时支持表达式体与 `do ... end` 块体
(`lambda_body`,`lparser.c:1139`)。

```lua
local add = \x, y -> x + y
print(add(3, 5))          -- 8

local square = \x -> x * x
print(square(4))          -- 16

-- 块体
local complex = \x, y -> do
  local temp = x + y
  return temp * 2
end
print(complex(1, 2))      -- 6

-- 闭包
local factor = 3
local mul = \x -> x * factor
print(mul(5))             -- 15

-- 嵌套
local makeAdder = \n -> \x -> x + n
print(makeAdder(5)(10))   -- 15
```

### 3.6 管道 + Lambda 组合

```lua
local numbers = { 1, 2, 3, 4, 5 }
local total = 0
for _, v in ipairs(numbers) do total += v end
print(total |> \s -> s * 2)     -- 30
```

---

## 4. 语句扩展

### 4.1 Try-Catch-Finally

**语法**(`trystat`,`lparser.c:2735`):

```
try <block> [catch [(] [name] [)] <block>] [finally <block>] end
```

`catch` 的括号与错误变量名**都可省略**:`catch e` / `catch(e)` / `catch()` / 裸 `catch` 四种写法都接受。

```lua
try
  local file = io.open("data.txt", "r")
  print(file:read("*a"))
  file:close()
catch err
  print("读取失败: " .. tostring(err))
finally
  print("清理完成")
end
```

#### 硬限制(编译期直接报错,不是静默出错)

`try` 体被编译成**独立闭包**,因此:

| 写法 | 报错信息 |
|------|----------|
| 带值 `return x` | 提示先把值赋给局部变量,出了 `try` 再返回 |
| `break` / `continue` 跳出 `try` | 提示把整个循环放进 `try` 内 |
| `...` | 提示 `try` 体是独立闭包,看不到外层 vararg |

裸 `return`(无值)可以写,等价于提前结束 `try` 体。

```lua
-- 正确:先存结果,出了 try 再返回
local function load(text)
  local data, ok
  try
    data = text:sub(1, 3)
    ok = true
  catch e
    ok = false
    data = ""
  end
  if ok then return data end
  return ""
end
```

### 4.2 Switch-Case

**语法**(`switchstat`,`lparser.c:2368`):

```
switch <expr> [do|then|:|{] case <v1>[, <v2>...] [do|then|:] <block> ... [default <block>] end
```

分隔符 `do` / `then` / `:` / `{` 都能用。

```lua
local command = "start"

switch command do
  case "start", "run" do
    print("Starting...")
  case "stop", "halt" do
    print("Stopping...")
  case "restart" do
    print("Restarting...")
  default
    print("Unknown command: " .. command)
end
```

### 4.3 When-Case

`when` 是"链式 if-elseif"的写法(`whenstat`,`lparser.c:2264`):

```lua
local score = 85

when score >= 90 then
  print("A")
case score >= 80 then
  print("B")           -- 命中这条
else
  print("C")
end
```

与 `switch` 的区别:`when` 的分支是**布尔条件**,`switch` 的分支是**值匹配**。

### 4.4 Continue

`continue` 是 `break` 的同族关键字,跳过本次循环剩余部分。可用于 `while` / `for` / `repeat`
(`lparser.c:2160`、`2224`、`2335` 都有对应分支)。

```lua
for i = 1, 10 do
  if i % 2 == 0 then continue end
  print(i)          -- 1 3 5 7 9
end
```

### 4.5 Defer(⚠️ 不可用)

`deferstat`(`lparser.c:2905`)的实现是把块编译成闭包,然后生成一条
**立即调用全局函数 `defer(closure)`** 的指令:

```c
singlevaraux(fs, luaS_newliteral(ls->L, "defer"), &defer_func, 1);  /* 取全局 defer */
...
luaK_codeABC(fs, OP_CALL, base, 2, 1);   /* 立即 defer(closure) */
```

但**运行时没有任何地方定义这个全局 `defer`**:`core/src/main/resources/lua/*.lua`
与 `LuaActivity.initLua()` 都没注册它,全仓库也没有一处使用 `defer` 的 `.lua`。

因此:

- 写了 `defer ... end` 能**编译通过**;
- 运行到该语句时抛 `attempt to call a nil value (global 'defer')`;
- 即便补上 `defer` 函数,按当前代码生成方式它也只会**立即执行**,而非"离开作用域时执行"。

**结论:不要用 `defer`。** 需要清理逻辑就显式调用,或用 `try/finally`:

```lua
local function writeFile(path, text)
  local f = assert(io.open(path, "w"))
  try
    f:write(text)
  finally
    f:close()
  end
end
```

---

## 5. 完整特性一览

| 类别 | 特性 | 写法 | 实现处 |
|------|------|------|--------|
| 词法 | 逻辑非 / 不等于 | `!x` / `a != b` | `llex.c:700` |
| 词法 | 逻辑与 / 或 | `a && b` / `a \|\| b` | `llex.c:710,727` |
| 词法 | local 缩写 | `$ x = 1` | `llex.c:804` |
| 词法 | 标签缩写 | `@label@` | `llex.c:808` |
| 表达式 | 三元 | `c ? a : b` | `lparser.c:1535` |
| 表达式 | 可选字段 / 索引 | `o?.f` / `o?.[k]` | `lparser.c:1306` |
| 表达式 | 空值合并 | `a ?? b` | `llex.c:718` |
| 表达式 | 管道 | `v \|> f` | `lcode.c:1942` |
| 表达式 | Lambda | `\x,y -> x+y` | `lparser.c:1139` |
| 赋值 | 复合赋值 12 种 | `+= -= *= /= //= %= ^= ..= &= \|= <<= >>=` | `lparser.c:1835` |
| 语句 | try / catch / finally | 见 §4.1 | `lparser.c:2735` |
| 语句 | defer | **不可用**,见 §4.5 | `lparser.c:2905` |
| 语句 | switch / case / default | 见 §4.2 | `lparser.c:2368` |
| 语句 | when / case / else | 见 §4.3 | `lparser.c:2264` |
| 语句 | continue | 见 §4.4 | `lparser.c:2160` |
| 语句 | global 声明 | `global x` / `global <const> y` / `global *` | `lparser.c:2582` |
| 语句 | const 局部 | `const x = 1`(不可再有 `local`) | `lparser.c:3006` |

### 明确不支持(写了会报错,别用)

| 写法 | 现状 |
|------|------|
| `let x = 1` | 词法表有 `let`,但解析器无 `TK_LET` 分支 → 语法错误 |
| `defer ... end` | 能编译,但运行时调用不存在的全局 `defer` → 报 `attempt to call a nil value` |
| `obj?.method()` | `lparser.c:1313` 直接 `syntaxerror("optional call not implemented yet")` |
| `a &&= b` / `a \|\|= b` | 词法无此 token |
| `\x,y ->` 带 `...` 之外的隐式参数 | 无 `_` 占位参数等约定 |

---

## 6. 事实来源

- 保留字与符号表:`app/src/main/jni/lua/llex.h`(`enum RESERVED`)、`llex.c:44`(`luaX_tokens`)、
  `llex.c:690-745`(符号分支)、`llex.c:800-815`(`$` / `@` / `\`)
- 三元、可选链、`??`、`|>`:`app/src/main/jni/lua/lparser.c`(`subexpr` 1535、`TK_OPTDOT` 1306)、
  `lcode.c:1942`(`luaK_pipe`)
- Lambda:`lparser.c:1104`(`lambda_parlist`)、`lparser.c:1139`(`lambda_body`)
- try / defer / switch / when / continue:`lparser.c` 2735 / 2905 / 2368 / 2264 / 2160
- 复合赋值:`lparser.c:1835`、`2670`
- `global`:`lparser.c:2499`(`getglobalattribute`)、`2582`(`globalstat`)、`2610`(`globalstatfunc`)
- 运行时版本与预编译签名:`app/src/main/jni/lua/lua.h:19-33`
