<div align="center">

# LuaForge Studio

**在手机上，把一句 Lua 写成一只应用。**

Lua 脚本编辑器 · 布局可视化助手 · 一键构建 APK · 可被 AI 直接调用的 MCP 服务端

[![Version](https://img.shields.io/badge/version-1.7.1-2ea44f?style=flat-square)](app/build.gradle.kts)
[![Android](https://img.shields.io/badge/Android-7.0%2B-3ddc84?style=flat-square&logo=android&logoColor=white)](app/build.gradle.kts)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.x-7f52ff?style=flat-square&logo=kotlin&logoColor=white)](app/build.gradle.kts)
[![Lua](https://img.shields.io/badge/Lua-5.4-2c2d72?style=flat-square&logo=lua&logoColor=white)](core/src/main/resources/lua)
[![License](https://img.shields.io/badge/license-Apache--2.0-blue?style=flat-square)](LICENSE)

</div>

---

## 名字里的两半

**Forge** 是打铁——把散的、软的、不成形的东西，一锤一锤敲成能拿在手里的器物。

**Lua** 是那把火。

这个项目从头到尾只相信一件事：写一个 Android 应用，不该需要先安装 4GB 的 SDK、配好 Gradle、再等一次十分钟的编译。你手上有手机，有想法，就够了。

于是 LuaForge Studio 把整条链路压进了一个 APK 里：**写代码 → 调界面 → 打包签名 → 装到自己的机器上**，四步都在同一块屏幕上完成，中途不碰电脑。

---

## 特色

### ⌨️ 为 Lua 打磨的编辑器

不是"把 Lua 当成纯文本"，而是真的懂 Lua。

- **增量语法分析**——大文件不卡，改一个字不会重扫全文
- **七类语法着色**：类名、局部变量、关键字、函数名、字符串、注释、选中行，每一类的颜色都能单独调
- **符号补全**——来自你的项目、Android 框架、以及完整的运行时 API
- **自动缩进与符号配对**——输入 `(` 自己补 `)`，回车自动对齐
- **长按选中整行**、**缩进参考线**、**十六进制颜色实时预览**
- **Markdown / HTML 实时预览**——打开 `.md` 或 `.html`，右上角一键在"编辑 / 预览"之间切换；网页预览会真实加载同目录下的 CSS 和图片

### 🎨 布局助手：改界面不用改代码

`.aly` 是这套生态的布局描述格式。布局助手把它渲染成**真的能点的界面**——你点的每一个按钮都是活的。

点一下任意控件，底部弹出属性面板。每个属性都带一句中文说明：

> `layout_gravity` = 自己在父容器里的对齐方式
> `gravity` = 自己内部内容的对齐方式（与 layout_gravity 相反）

这两个键差在哪儿，不用再翻文档。改完保存，`.aly` 文件原地更新，回到编辑器就是新布局。

### 📦 一键构建

选好架构、选好构建方式，点构建。

- 支持 `armeabi-v7a` / `arm64-v8a`
- 三种构建方式：普通加密 / 封装进 dex / 封装进 so
- 按项目记忆构建类型，上次 Debug 的这次还是 Debug
- 可选「版本自动 +1」，每次构建把版本名写成当天日期、版本代码递增，写回配置——不会出现同号覆盖安装失败
- 内置签名管理，也可以用自己的 `.jks`

### 🔌 MCP：让 AI 直接操作这台设备

这是 1.7 系列最不一样的地方。

LuaForge 内置一个 **MCP（Model Context Protocol）服务端**。开启后，任何支持 MCP 的 AI 客户端都能连上来，直接在你的手机上：

```
创建项目 → 写代码 → 检查界面 → 构建 APK
```

不用复制粘贴，不用来回切换窗口。AI 拿到的不是"你贴给它的代码片段"，而是这台设备上真实的工程。

配置只要一段 JSON（MCP 页里可以直接复制）：

```json
{
  "mcpServers": {
    "luaforge-studio": {
      "type": "streamable-http",
      "url": "http://127.0.0.1:9123/mcp",
      "headers": { "Authorization": "Bearer <token>" }
    }
  }
}
```

服务默认只监听回环地址，令牌可重新生成，也可以选前台保活降低被系统回收的概率。

### 📚 随运行时可查的文档

写业务代码时最耗时的不是写，是查。项目内置了一整套可离线查阅的运行时文档：

| 文档 | 内容 |
| --- | --- |
| `RuntimeAPI.md` | 全局对象、工具函数、可直接复制的 Java 类用法 |
| `WidgetsCatalog.md` | 控件清单与常用 UI 配方 |
| `Compose.md` | Compose 相关封装 |
| `LuaDraw.md` | 自绘 API |
| `FastIOUtil.md` / `OkHttpUtil.md` / `GlideUtil.md` | IO、网络、图片 |
| `RecyclerAdapterUtil.md` / `MaterialTextField.md` | 列表与输入 |

> 原则写在文档第一行：**能找到就直接用，不要用纯 Lua 重造轮子。**

### 🧩 项目模板

空白工程、底部导航、抽屉布局、悬浮窗、TabLayout、FAB——六套模板开箱即用。

---

## 两个刻意的选择

### 布局助手与调试浮窗，用 Lua 写

1.7.1 曾经把它们改写成 Kotlin，后来又改回去了。原因写在提交记录里：

> `.aly` 的语义本来就由 `core` 的 `loadlayout.lua` 定义。两个实现描述同一件事，必然会漂移。而且反射版的 Kotlin 渲染器得手工枚举每一个 `orientation`、`gravity`、`scaleType` 常量映射——那不是抽象，那是抄写。

回到 Lua 之后，布局助手和用户代码跑在**同一个解释器**里，共享同一套控件绑定。`loadlayout` 怎么解释 `.aly`，助手就怎么渲染。不会再有两套真相。

### `textwarrior` 那一万行，留下了

`com.androlua.textwarrior`（约 10,194 行）和 `LuaEditor`、`LuaStringUtil` 看起来是历史包袱。但 `import.lua` 会自动把这些类绑定成 Lua 全局名——**旧项目里可能真的在调用 `LuaEditor(...)`**。

删掉能省一万行，代价是某个用户的工程打开就 `ClassNotFound`。所以留着。

清理的标准不是"看起来旧"，而是"确实没人用"。

---

## 工程结构

```
LuaForge-Studio/
├── app/          Android 应用层：Compose UI、编辑器交互、MCP、构建入口
├── editor/       编辑器内核：增量分析、着色、补全、自动缩进
├── core/         Lua 运行时：JNI 桥、loadlayout、import、资源
├── core-apk/     APK 打包相关
├── signer/       APK 签名
└── tools/        静态检查与 Lua 行为测试
```

**技术栈**：Kotlin + Jetpack Compose（Material 3）· Lua 5.4（JNI 嵌入）· Gradle Kotlin DSL

---

## 质量闸门

这个仓库没有"改完就提交"。每次提交前跑四个检查：

```bash
python3 tools/check_kotlin.py       # 块注释闭合、括号配平
python3 tools/check_docs.py         # R.string 引用存在、中英资源键对齐
python3 tools/check_lua.py          # Lua 语法、未定义全局、方言识别
lua5.4  tools/test_lua_assets.lua   # 15+ 项 Lua 行为测试
```

`check_lua.py` 会识别本项目的 Lua 方言（`try/catch`、`global` 语句），跳过而不会误报。
`check_docs.py` 强制中英 `strings.xml` 键集合一致——新增一个界面文案却忘了译文，会在提交前被拦下。

Lua 侧还有一组**行为测试**，覆盖的是踩过的坑：

- `dumplayout` 输出确定性（属性按名排序，否则每次保存都产生无意义 diff）
- 函数值不会被序列化成 `function: 0x7f...`（那会让 `.aly` 直接损坏）
- 子控件按下标升序创建（`pairs` 顺序不定曾是渲染错位的根因）
- 调试浮窗的日志缓冲按实例隔离（类级共享会让两个页面互相串日志）
- 属性面板的键名映射与中文说明覆盖率

---

## 开发

```bash
git clone git@github.com:VerdGard/LuaForge-Studio.git
cd LuaForge-Studio
./gradlew assembleDebug
```

需要 Android SDK（`compileSdk 36`）、NDK `27.2.12479018`、JDK 17+。

---

## 更新记录

### 1.7.1

**界面**

- MCP 页关闭态改为「调暗 + 禁止编辑」并按功能拆卡；新增可直接复制的客户端配置 JSON，复制按钮在框内右上角
- 侧边栏顺序调整：项目 → MCP → 设置 → 关于
- 设置页重新分区：主题与外观（含应用图标）· 语言与提示 · 编辑器配置 · 语法高亮配色 · 构建与签名 · 崩溃记录
- 崩溃记录默认折叠
- 移除项目卡片的分享功能
- 新建项目支持随机项目名 / 随机包名

**布局助手**

- 属性面板每一项都带中文说明，并把属性名与说明分两行显示——`layout_gravity` 和 `gravity` 的区别不再需要查文档
- 属性面板排序重做：操作项 → 已设属性（`id` 最前）→ 未设属性 → 其他，一次 `setAdapter` 完成；原实现逐条 `remove`/`insert` 会触发几十次列表重排
- 点击回调改为按位置取键名，不再从行文本里解析——说明文字含中文和 `=` 时，旧解析会截错键名

**修复**

- 布局助手返回后卡顿：不再「关闭文件再重开」，改为原地刷新编辑器缓冲区；原路径会销毁编辑器实例、重建语法分析、重算全部行布局，并让 Tab 栏闪一下

**编辑器**

- 支持 Markdown / HTML 实时预览（预览读取编辑器缓冲区，改一半也能看效果）

**MCP**

- 服务状态只读取一次，避免「运行状态」和「客户端配置」两张卡显示不同端口

### 1.7.0

- 重构：布局助手与调试浮窗回到 Lua 实现，删除 Kotlin 版渲染层（净删约 6,000 行）
- 清理死代码与失效资源
- 废除协同开发功能

<details>
<summary>更早的版本</summary>

完整历史见 [git log](https://github.com/VerdGard/LuaForge-Studio/commits/main)。

</details>

---

## 开发者

**VerdGard**

- GitHub · [@VerdGard](https://github.com/VerdGard)
- 项目 · [LuaForge-Studio](https://github.com/VerdGard/LuaForge-Studio)

以及在这个仓库里留下过提交的所有人。

---

## 许可

[Apache License 2.0](LICENSE)

<div align="center">

---

*铁要趁热打。代码也一样。*

</div>
