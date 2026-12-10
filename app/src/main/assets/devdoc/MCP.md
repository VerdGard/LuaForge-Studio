# MCP 服务(LuaForge-Studio 1.7.1)

把编辑器的能力(读写代码、调试运行、构建 APK、界面检查)通过 [Model Context Protocol](https://modelcontextprotocol.io) 暴露给外部 AI 客户端。

## 1. 启用

侧边栏 **MCP** 页 → 打开「启用 MCP 服务」。该页按功能分成**多张卡片**(每张都不可折叠,
内容直接展开):

| 卡片 | 内容 |
| --- | --- |
| 服务 | 总开关(服务关闭时,这是页面上**唯一**可操作的控件) |
| 连接参数 | 监听端口、访问令牌 |
| 后台保活 | 前台服务保活、通知权限状态 |
| 通知 | 常驻通知开关、电池优化豁免(仅保活开启时出现) |
| 运行状态 | 当前监听状态、可用地址清单、错误信息 |

| 项 | 说明 |
| --- | --- |
| 监听端口 | 1024–65535,默认 `9123`;修改后服务自动重启 |
| 需要访问令牌 | 开启后请求须携带 `Authorization: Bearer <令牌>`;开启时若令牌为空会自动生成 |

> 服务**关闭**时,除总开关外的卡片内容会整体调暗并禁止点击,但页面仍可正常上下滑动
> —— 这样既能看出"开启后有哪些可配项",也不会被一堆可点的控件误导。

启用后会显示全部可用地址,每个地址各占一行、等宽字体展示,行尾按钮可**一键复制**。

地址清单**回环地址 `http://127.0.0.1:<端口>` 永远排第一**,其后是局域网地址。该页给每条地址加了
**「本机」/「局域网」**标签:前者给**同一台设备**上的 MCP 客户端用(不依赖 Wi-Fi 是否有 IP,
最可靠),后者给同一网络下的其他设备用 —— 拿局域网地址去配本机客户端是最常见的连不上的原因。

MCP 常驻通知同样是**每个地址一行**,每行配独立的复制按钮(动作栏最多 3 个,回环地址固定首位)。

## 2. 协议

- 传输:HTTP/1.1,`POST /` 承载 JSON-RPC 2.0(`Content-Type: application/json`)
- `GET /` 返回服务状态(运行状态、端口、工具数量、地址)
- `OPTIONS` 返回 204,带 CORS 头,可直接被浏览器侧客户端调用
- 协议版本:`2024-11-05`
- 支持方法:`initialize`、`ping`、`tools/list`、`tools/call`、`resources/list`、`prompts/list`
- JSON-RPC 通知(无 `id`)返回 HTTP 202,无响应体

自检:

```bash
curl http://127.0.0.1:9123/
curl -X POST http://127.0.0.1:9123/ -H 'Content-Type: application/json' \
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/list"}'
```

## 3. 客户端配置

```json
{
  "mcpServers": {
    "luaforge": {
      "type": "http",
      "url": "http://192.168.1.5:9123"
    }
  }
}
```

若开启了令牌,追加请求头:

```json
{ "headers": { "Authorization": "Bearer <你的令牌>" } }
```

## 4. 工具清单(59 个)

参数均为可选,除非标 **必填**。带 `array` 的参数可传 JSON 数组,也可传换行/逗号分隔的字符串。

### 项目与文件

| 工具 | 说明 | 参数 |
| --- | --- | --- |
| `list_projects` | 列出所有项目(名称与路径) | — |
| `list_files` | 列出项目或指定目录的文件树 | `path`、`recursive`(默认 true)、`maxEntries`(默认 500) |
| `read_file` | 读取文本文件内容。默认返回 JSON(含 `size`/`totalLines`/`md5`/`content`);`raw=true` 直接返回文件原文(**不转义**,换行保持原样);`startLine`/`endLine` 按行读取(1 起算、闭区间),大文件不必整读 | `path` **必填**、`startLine`、`endLine`、`raw`、`withMd5` |
| `read_files` | 一次读取多个文本文件,支持按行读取与 MD5 | `paths` **必填**(数组)、`startLine`、`endLine`、`withMd5` |
| `write_file` | 写入文本文件(自动创建父目录),并刷新编辑器中已打开的同名标签。`mode=overwrite`(默认)整体覆盖 / `replaceLines` 按 `startLine`/`endLine` 闭区间替换 / `append` 追加;`expectedMd5`、`expectedLines` 做写入前完整性校验,不符则拒绝写入 | `path` **必填**、`content` **必填**、`mode`、`startLine`、`endLine`、`expectedMd5`、`expectedLines` |
| `create_file` | 新建文件,已存在时默认不覆盖 | `path` **必填**、`content`、`overwrite` |
| `delete_file` | 删除文件或**空**目录,并关闭对应编辑器标签 | `path` **必填** |
| `copy_file` | 复制文件/目录**到当前项目内**(支持跨项目取源);`target` 缺省取源文件名 | `source` **必填**、`fromProject`、`target`、`overwrite`、`recursive`(默认 true) |
| `rename_file` | 重命名/移动文件或目录,并同步编辑器标签 | `from` **必填**、`to` **必填**、`overwrite` |
| `make_directory` | 递归创建目录 | `path` **必填** |
| `file_info` | 文件/目录信息(大小、修改时间、行数、MD5) | `path` **必填** |
| `search_in_files` | 在项目内按文本或正则搜索,返回命中文件与行号 | `path`、`query` **必填**、`regex`、`ignoreCase`、`maxResults` |
| `replace_in_file` | 单个文件内替换(支持正则与出现次数断言) | `path` **必填**、`find` **必填**、`replace` **必填**、`regex`、`ignoreCase`、`expectCount` |
| `replace_in_files` | 项目内批量替换,支持 `dryRun` 预览 | `path`、`find` **必填**、`replace` **必填**、`regex`、`ignoreCase`、`dryRun` |
| `get_project_info` | 项目信息(settings.json、文件数、图标等) | `path` |
| `backup_project` | 备份项目到 `LuaForge-Studio/backup` | `path` |
| `restore_backup` | 把备份 zip 还原为项目 | `backupPath` **必填**、`projectName`、`overwrite` |
| `list_templates` | 列出可用于新建项目的模板 | — |
| `create_project` | 按模板新建项目 | `name`、`packageName`、`template`、`debugMode`、`globalUtils`、`overwrite` |
| `analyze_imports` | 分析代码用到的类,生成 import 列表 | `content`(缺省用当前活动文件) |
| `list_widgets` | 列出随 IDE 发布的内置控件(如 `MaterialTextField`),含短名、分类与可写属性 | — |
| `list_project_libraries` | 列出项目的原生库与三方库:`lib/<abi>/*.so`(按 ABI 分组 + 设备匹配)与 `libs/*.dex\|jar`(`libs/` 下不再支持 `.so`),并返回设备首选 ABI | `path` |
| `list_lib_classes` | 列出用户导入 `libs/*.dex\|jar` **内含的类**(解析 dex/jar 字符串池,离线可用;`filter` 子串过滤,`className` 时额外返回该类的构造器/方法/字段) | `path`、`lib`、`filter`、`className`、`page`、`maxResults` |
| `invoke_lib_method` | 反射调用项目 `libs/` 库内类的**静态方法**或**构造器**(仅标量参数) | `className` **必填**、`method`、`args`、`constructor`、`page`、`path`、`timeoutMs`(默认 5000) |
| `list_dev_docs` | 列出随 IDE 打包的开发文档(核心文档 `assets/devdoc/` + 控件参考 `assets/doc/`),含优先级与推荐阅读顺序,并附 `filesOnDisk` 便于发现新增文档 | — |
| `read_dev_doc` | **读取开发文档,写代码前应优先调用**。省略 `name` 时等价于 `list_dev_docs`;`name` 只取 basename,先查 `devdoc/` 再查 `doc/` | `name`、`startLine`、`endLine`、`maxChars`(默认 40000,上限 200000) |

> `delete_file` 只能删空目录,递归删除请由客户端先列目录再逐个删除。

### 编辑器

| 工具 | 说明 | 参数 |
| --- | --- | --- |
| `get_editor_state` | 已打开标签、活动文件、未保存改动 | — |
| `open_file` | 在编辑器中打开文件 | `path` **必填**、`line` |
| `set_editor_content` | 替换当前活动文件全部内容并落盘 | `content` **必填** |
| `insert_text` | 在光标处插入文本 | `text` **必填** |
| `get_selection` | 读取当前选中的文本与光标位置 | — |
| `goto_line` | 把光标移动到指定行(1 起算) | `line` **必填**、`column` |
| `refresh_editor` | 用磁盘最新内容重载编辑器(外部改动后强制刷新界面);缺省刷新全部已打开文件 | `path` |
| `editor_history` | 撤销/重做当前活动文件的编辑 | `action` **必填**(`undo` / `redo`) |
| `save_files` | 保存所有已修改文件 | — |
| `format_code` | 格式化当前活动文件 | — |
| `check_syntax` | 对 Lua/ALY 代码做语法检查,返回是否通过及错误行 | `path`、`content`(缺省用当前活动文件) |
| `get_settings` | 读取应用设置(主题、编辑器等) | — |

### 构建与运行

| 工具 | 说明 | 参数 |
| --- | --- | --- |
| `compile_file` | 编译单个 `.lua`/`.aly`;默认在验证成功后**删除** `.luac`/`.alyc` 产物 | `path`(缺省用活动文件)、`keepOutput`(true 时保留产物) |
| `clean_compiled` | 清理项目内的编译产物(历史残留) | `path`、`dryRun` |
| `build_apk` | 构建并签名 APK,返回输出路径(等价于编辑器「构建项目」的**默认构建类型**:加密打包) | `path`、`packageMode`(enc/dex/so,省略则用设置里的构建方式) |
| `run_project` | 调试运行项目(启动 `LuaActivity` 加载 `main.lua`)。默认只启动;传 `stop=true` 则在 `waitMs` 后抓取 `capture` 指定内容、结束运行并退回编辑界面,一次性拿到本次运行信息。**项目已在运行时先结束旧实例再启动新的**,始终只保留一个运行页面,并让调试浮窗按本次会话重新注入;`reuse=true` 才复用运行中的实例(不重启) | `path`、`waitMs`、`capture`(`debugger`/`errors`/`log`)、`clearLogs`、`captureLines`、`stop`、`returnToEditor`、`reuse` |
| `stop_project` | 结束运行中的项目并回到编辑界面(可 `page`/`path` 指定实例) | `page`、`path`、`returnToEditor`、`timeoutMs` |
| `install_apk` | 唤起系统安装器安装 APK | `path` **必填** |

> `compile_file` 的产物命名规则:`main.lua` → `main.luac`,`main.aly` → `main.alyc`。
> 需求是“只验证能否编译”时保持默认即可;需要产物时显式传 `keepOutput=true`。

#### `run_project` 重复调用的语义

对**已在运行**的项目,`run_project` 默认「先结束旧实例、再启动新实例」,始终只保留一个运行页面:

- 新实例会重新走会话启动钩子,**调试浮窗按本次会话重新注入** —— `capture=debugger` / `debugger_outputs` 拿到的才是这次运行的数据
- 改了 `main.lua` 后直接再调一次 `run_project` 即可,不必先 `stop_project`
- 只想像征性贴近已跑着的实例、**不**重跑脚本时传 `reuse=true`;此时返回 `reused=true`,脚本不会重新执行(改了代码也看不到效果)
- 返回字段:`reused`(是否复用运行中的实例)、`restarted`(是否结束了旧实例后重启)

等待运行实例出现用的是**启动前快照的差集**,只认本次新注册的那个,不会命中同项目的旧实例。
运行实例表按**对象身份**登记,因此两个项目各自跑 `main.lua`(`pageName` 同为 `main`)可以同时存在;
`page` 参数命中同名页面时取**最近启动**的那个,需要精确指定请改用 `path`。

编辑器里「构建项目」会先弹出构建对话框,可选择**构建类型**(跟随项目设置 / Debug 版 /
Release 版)与**打包方式**(普通加密 / 封装进 dex / 封装进 so)。
`build_apk` 走的是 `BuildType.PROJECT_DEFAULT` + **设置里当前选中的构建方式**,即加密打包且调试模式沿用项目设置;
需要指定构建类型或打包方式时请在编辑器界面构建。

它同样沿用设置里的全局开关(如「使用项目加密标识」「构建精简」等),因为这些属于
IDE 级配置,不作为工具参数暴露 —— 若需要临时改变行为,先改设置再调用。

### 运行时界面检查

| 工具 | 说明 | 参数 |
| --- | --- | --- |
| `dump_screen` | 导出前台界面控件树 | `includeInvisible`、`maxDepth`(默认 40) |
| `capture_screen` | **对前台界面截屏并落盘 PNG**。控件树只能证明"控件在",截屏才能证明"真的画出来了"(自绘 View、图片、颜色、遮挡只有像素能反映)。走 `View.draw(Canvas)` 软件渲染,不需要悬浮窗/MediaProjection 权限,也不受"后台不能截屏"限制;拿不到系统叠加层(状态栏、输入法)是明确取舍 | `maxWidth`(最长边上限,默认 1280)、`inline`(true 时直接返回 base64)、`path`(自定义输出路径) |
| `check_screen` | 按预期校验界面,返回是否通过及差异 | `expectTexts`、`expectAnyOf`、`absentTexts`、`minViews`、`includeInvisible` |
| `wait_for_text` | 轮询等待界面出现(或消失)指定文本,用于运行后确认界面就绪 | `text` **必填**、`absent`、`timeoutMs`(默认 10000)、`intervalMs`(默认 300) |
| `get_runtime_errors` | 读取日志中的运行时错误 | `lines`(默认 50) |
| `clear_logs` | 清空 `luaforge.log` | — |
| `get_logs` | 读取应用日志末尾内容(磁盘文本) | `lines`(默认 200) |
| `get_editor_logs` | 把 `luaforge.log` 解析成**结构化条目**:级别 / tag / 正文 / 异常栈,可按级别阈值、tag 与关键字过滤 | `level`(VERBOSE/DEBUG/INFO/WARN/ERROR)、`tag`、`query`、`limit`(默认 200) |
| `list_build_logs` | 列出每次构建的**独立过程日志**(按秒命名,最新在前) | `limit`(默认 20) |
| `read_build_log` | 读取一次构建的完整过程日志:**逐步耗时 + 失败处堆栈**;不传 `path` 读最近一次 | `path`、`maxChars`(默认 200000) |

`read_build_log` 是排查"构建失败"的首选工具:每次构建都会在
`/storage/emulated/0/LuaForge-Studio/logs/build/`(不可写时回退到
`files/logs/build/`)写一个 `build_yyyy-MM-dd_HH-mm-ss.log`,内含构建入参、
环境、每一步的开始/结束/耗时,以及失败处的**调用位置与完整 Caused by 链**。
典型用法:

```text
build_apk packageMode=dex
read_build_log              # 失败后立刻读最近一次,直接看到卡在哪一步、堆栈在哪
```

`get_editor_logs` 与 `get_logs` 的区别:

- `get_logs` 读 `luaforge.log` 的**原始文本尾部**,原样返回,调用方自行切分;
- `get_editor_logs` 把同一个文件解析成**结构化条目**,级别是枚举而非字符串,
  可按 `>= level` 精确过滤(不会把正文里提到 ERROR 的 INFO 行误判为错误),
  异常栈也已从续行归并到对应条目上。

两者读的是**同一个文件** `luaforge.log`,因此内容永远一致;进程重启后历史也还在。
写入方有两个:IDE 埋点(`LogCatcher`)与 core 运行时(`RuntimeLog`)。

### 调试浮窗

调试运行(**debugmode 项目**)时,`DebuggerHost` 会向每个页面注入一段**最小 Lua 桥接**
(接管全局 `print` / `onError`),浮窗界面与输出缓冲由 Kotlin 实现
(`DebugFloatingView` / `DebugWindow`)。

> 1.7.1 起浮窗不再是 413 行的 `debugger.lua`:原来建视图、拖动、菜单、缓冲
> 全由 Lua + luajava 反射拼出,每处样式都要 `pcall` 兜底。现在 Lua 只负责
> 接管 `print` —— 这件事只有 Lua 能做,其余都在 Kotlin。

这里以只读 + 清空工具暴露给 MCP:读到的是运行中 LuaState 上由桥接脚本维护的
只读全局 `__lfDebugger.prints`(表),它是"给 MCP 看的镜像",与浮窗展示同源。

| 工具 | 说明 | 参数 |
| --- | --- | --- |
| `debugger_status` | 调试浮窗状态:当前运行页面、项目路径、浮窗是否注入(`debuggerActive`)、缓冲条数 | `page`、`path` |
| `debugger_outputs` | 读取浮窗缓冲条目(print / Lua 报错,按发生顺序) | `limit`(默认 200)、`keyword`(子串过滤)、`page`、`path` |
| `debugger_clear` | 清空浮窗缓冲 | `page`、`path` |

与既有工具的**分工**区别于数据来源:

- `get_logs` / `get_runtime_errors` 读 `luaforge.log` 的**文本尾部**(print 经 `context.sendMsg` 同步落盘)
- `debugger_outputs` 读浮窗的**内存缓冲**,反映当前运行实例尚未落盘的最新现场

注意事项:

- 仅在**调试运行(debugmode 项目)**时注入:非 debugmode 项目、或用 `debugger_disable` 抑制的
  工具型启动(布局助手)不注入浮窗,`debugger_outputs` 会返回明确错误
- 多页面项目会在每个 debug 页面各注入一个浮窗;`debugger_*` 通过 `page`(pageName)或
  `path`(项目路径)定位目标实例,未指定时回退当前运行实例
- `debugger_*` 为只读 + 清空,不驱动浮窗 UI
- 无会话 / 未注入时返回明确空态或错误,不抛异常

### 全局工具类(global_utils)

| 工具 | 说明 | 参数 |
| --- | --- | --- |
| `list_global_utils` | 查看项目的 `global_utils`,以及这些工具类在运行时**实际会注册**的 Lua 全局函数(参数、返回类型、是否自动注入 context、同名覆盖) | `path` |
| `call_global_util` | 在**运行中**的项目里调用 `global_utils` 注册的 Lua 全局函数 | `name` **必填**、`args`、`page`、`path`、`timeoutMs`(默认 5000) |

`global_utils` 里的工具类会按规则把 `public static` 方法注册成 **Lua 全局函数**,
因此 Lua 代码里可以直接调用(如 `BitmapUtil` 的 `loadImage`、`GlideUtil` 的 `loadRoundedImage`)。`list_global_utils` 的 `registeredFunctions` 与运行时注册共用同一套规则推导,
不会与运行结果漂移;`overrides` 字段标出被后注册者覆盖的同名函数。OkHttpUtil 的网络方法注册在**全局表 `Https`** 下(`Https.get` / `Https.post` / `Https.upload` / `Https.download`),不再占用裸全局名。

`call_global_util` 的调用方式与项目自身调用**完全同一条路径**(在运行实例主线程上执行),
所以 `statusBarHeight()` 这类需要真实 `Context` 的 UI 函数也能正常生效
(首个 `Context` / `Activity` 形参由框架自动注入,无需传入)。使用时注意:

- 需要先 `run_project` 把项目跑起来;页面未运行时返回明确错误
- 参数可用 JSON 数组(`"args": [16]`)保留类型,也可用换行/逗号分隔的字符串(自动推断 `number` / `boolean` / `null`)
- 需要控件或 Java 对象作参数的函数(如 `GlideUtil.loadImage` 需要 `ImageView`)经 MCP 无法传参,调用会明确拒绝并给出提示
- 网络请求函数(`Https.get` / `Https.post` / `Https.upload` / `Https.download`)与 Recycler 适配器函数需要 Lua 回调,不支持经 MCP 调用
- 调用在运行实例主线程排队执行,脚本繁忙时可能超时;超时会如实返回"尚未完成"而非静默成功

## 5. 运行时界面检查工作流

这是本版本新增的核心能力:**不再只看进程是否起来,而是断言屏幕是否真的符合预期**。

```text
clear_logs                      # 1. 清空日志,取得干净的现场
run_project                     # 2. 启动调试运行
wait_for_text text="Hello"      # 3. 等待界面就绪(避免固定 sleep)
dump_screen                     # 4. 查看界面树(可选)
capture_screen                  #    截图确认真的画出来了(可选)
check_screen expectTexts=["Hello"] minViews=3
                                # 5. 断言;未通过时 isError=true
get_runtime_errors              # 6. 若失败,读取 Lua 报错 / 布局加载失败
```

编辑-验证闭环同样建议串起来:

```text
write_file path=".../main.lua" content="..."
refresh_editor                  # 让编辑器界面立刻反映磁盘内容
check_syntax                    # 语法自检
compile_file keepOutput=false   # 编译验证,成功后自动清理产物
```

`check_screen` 返回:

```json
{
  "passed": false,
  "failures": ["缺少文本: Hello"],
  "passedChecks": ["未出现文本: Runtime error"],
  "detectedErrorMarkers": ["is not a field"],
  "textCount": 4,
  "texts": ["..."]
}
```

- 文本匹配为**子串**匹配,`expectTexts` 需全部出现,`expectAnyOf` 命中其一即可,`absentTexts` 必须都不出现
- 参数可传 JSON 数组,也可传换行/逗号分隔的字符串
- `detectedErrorMarkers` 自动识别 `runtime error`、`is not a field`、`layout loading error`、`traceback` 等错误弹窗特征
- 未通过时同时返回 `"isError": true`,客户端可直接据此判定

## 6. 路径与安全

- 读写删除仅允许应用项目根目录(默认 `LuaForge-Studio/projects`,可在设置中改)及其下的 `build`、`backup`
- 路径统一做 `canonicalPath` 归一化后前缀匹配,已过滤空值与文件系统根
- 监听 `0.0.0.0`(所有网卡),因此回环地址与局域网地址都可访问;服务随应用进程存活,退出应用即停止
- 回环地址始终可用;局域网地址仅在设备有非回环 IPv4 时出现
- 勾选“需要访问令牌”后可限制访问来源
- 日志文件:`/storage/emulated/0/LuaForge-Studio/logs/luaforge.log`;
  该外部路径不可写时(未授予文件权限)自动回退到应用私有目录
  `files/logs/luaforge.log`,读取方会自动在两者间取有内容的那个

## 7. 已知限制

- 服务为进程内实现,**未做前台 Service**:应用被系统杀掉后服务随之停止
- 编辑器相关操作必须在主线程执行,`open_file` 依赖 API 34+ 的编辑器实现
- `check_screen` 只读取当前前台 Activity;界面未启动时会返回“没有前台 Activity”
- 单次 `dump_screen` 最多 3000 个节点,超出部分被截断并置 `truncated=true`
- `capture_screen` 默认输出到 `/storage/emulated/0/LuaForge-Studio/logs/screenshot/`,`inline=true` 时
  额外返回 base64(大屏设备建议保持 `maxWidth` 缩小,否则单次响应可达数 MB)
- 日志读取上限 512KB / `read_file` 上限 2MB
- `call_global_util` 只支持可 JSON 表达的标量参数;需要控件 / Java 对象的函数请直接在项目代码里调用
- `call_global_util` 执行于运行实例主线程,项目脚本长时间占用主线程时可能超时
