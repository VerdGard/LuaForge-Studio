<div align="center">

# LuaForge Studio

在 Android 设备上编写、调试并构建 Lua 应用。

[![Version](https://img.shields.io/badge/version-1.7.1-2ea44f?style=flat-square)](app/build.gradle.kts)
[![Android](https://img.shields.io/badge/Android-7.0%2B-3ddc84?style=flat-square&logo=android&logoColor=white)](app/build.gradle.kts)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.x-7f52ff?style=flat-square&logo=kotlin&logoColor=white)](app/build.gradle.kts)
[![Lua](https://img.shields.io/badge/Lua-5.4-2c2d72?style=flat-square&logo=lua&logoColor=white)](core/src/main/resources/lua)
[![License](https://img.shields.io/badge/license-Apache--2.0-blue?style=flat-square)](LICENSE)

</div>

---

## 概述

LuaForge Studio 是一套运行在 Android 上的 Lua 集成开发环境。编辑器、布局设计、构建签名、以及一个可被 AI 客户端调用的 MCP 服务端，全部包含在一个 APK 内。

从写第一行代码到装出可运行的 APK，整个过程不需要电脑。

## 能力

**编辑器**

- 增量语法分析，大文件编辑不卡顿
- 七类语法着色，颜色可逐项配置
- 符号补全，数据源涵盖项目、Android 框架与运行时 API
- 自动缩进、符号配对、缩进参考线、长按选中整行
- 十六进制颜色实时预览
- Markdown 与 HTML 实时预览，网页预览按相对路径加载同目录资源

**布局助手**

以 `.aly` 描述的界面会渲染为可直接交互的真实控件。点击任意控件打开属性面板，修改后写回原文件。

面板覆盖 163 个属性，每一项附中文说明，例如：

| 属性 | 说明 |
| --- | --- |
| `layout_gravity` | 自己在父容器里的对齐方式 |
| `gravity` | 自己内部内容的对齐方式 |

**构建**

- `armeabi-v7a` / `arm64-v8a`
- 三种构建方式：普通加密、封装进 dex、封装进 so
- 构建类型按项目记忆
- 可选的版本自增，写回配置，避免同号覆盖导致安装失败
- 内置签名管理，支持导入自有 `.jks`

**MCP**

内置 Model Context Protocol 服务端。开启后，支持 MCP 的客户端可直接操作设备上的工程：创建项目、写代码、检查界面、构建 APK。

配置由 MCP 页面生成，一键复制：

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

服务默认仅监听回环地址，令牌可重新生成，可选前台保活。

**文档与模板**

随运行时提供可离线查阅的 API 文档，涵盖全局对象、工具函数、Java 类用法、控件清单、自绘、IO、网络与图片处理。

项目模板六套：空白、底部导航、抽屉布局、悬浮窗、TabLayout、FloatingActionButton。

## 两项设计取舍

**布局助手与调试浮窗以 Lua 实现，而非 Kotlin**

`.aly` 的语义由 `core` 的 `loadlayout.lua` 定义。若另写一套 Kotlin 渲染器，两个实现描述同一件事，必然逐渐偏离；且基于反射的实现需要手工枚举 `orientation`、`gravity`、`scaleType` 的每个常量映射。

回到 Lua 后，助手与用户代码运行在同一解释器内，共享同一套控件绑定，不再存在两份真相。

**保留 `com.androlua.textwarrior`**

这部分代码约一万行，看似历史遗留。但 `import.lua` 会将其类绑定为 Lua 全局名，现有工程可能正在调用 `LuaEditor(...)`。移除可减少一万行，代价是部分用户工程启动即 `ClassNotFound`。

清理的标准是确认无人使用，而非看起来陈旧。

## 工程结构

```
LuaForge-Studio/
├── app/       Compose 界面、编辑器交互、MCP、构建入口
├── editor/    编辑器内核：增量分析、着色、补全、自动缩进
├── core/      Lua 运行时：JNI 桥、loadlayout、import、资源
├── core-apk/  APK 打包
├── signer/    APK 签名
└── tools/     静态检查与 Lua 行为测试
```

Kotlin 与 Jetpack Compose（Material 3），Lua 5.4 经 JNI 嵌入，Gradle Kotlin DSL。

## 质量闸门

每次提交前运行：

```bash
python3 tools/check_kotlin.py       # 块注释闭合、括号配平
python3 tools/check_docs.py         # R.string 引用有效性、中英文案键对齐
python3 tools/check_lua.py          # Lua 语法、未定义全局、方言识别
lua5.4  tools/test_lua_assets.lua   # Lua 行为测试
```

`check_lua.py` 能识别本项目的 Lua 方言（`try/catch`、`global` 语句）并跳过，不会误报。
`check_docs.py` 强制 `values/` 与 `values-en/` 的键集合一致，新增文案遗漏译文会在提交前被拦下。

行为测试覆盖的都是曾经出过问题的地方：

- `dumplayout` 输出顺序确定，属性按名排序，避免每次保存产生无意义 diff
- 函数值不会被序列化为 `function: 0x7f…`，否则 `.aly` 文件直接损坏
- 子控件按数字下标升序创建，`pairs` 顺序不定曾是渲染错位的根因
- 调试浮窗的日志缓冲按实例隔离，类级共享会导致页面间串日志
- 属性面板的键名映射与说明覆盖率

## 构建

```bash
git clone git@github.com:VerdGard/LuaForge-Studio.git
cd LuaForge-Studio
./gradlew assembleDebug
```

需要 Android SDK（`compileSdk 36`）、NDK `27.2.12479018`、JDK 17 或更高。

## 更新记录

### 1.7.1

界面

- MCP 页关闭态改为调暗并禁止交互，按功能拆分卡片；新增客户端配置 JSON 与复制按钮
- 侧边栏顺序调整为：项目、MCP、设置、关于
- 设置页重新分区：主题与外观（含应用图标）、语言与提示、编辑器配置、语法高亮配色、构建与签名、崩溃记录
- 崩溃记录默认折叠
- 移除项目卡片的分享入口
- 新建项目支持随机生成项目名与包名

布局助手

- 属性面板每项附中文说明，键名与说明分两行呈现
- 面板排序重做：操作项、已设属性、未设属性、其余属性；改用单次 `setAdapter`，替换原先逐条 `remove`/`insert` 引发的数十次列表重排
- 点击回调改为按位置取键名，不再从行文本解析

修复

- 布局助手返回后的卡顿。原实现关闭并重新打开文件，会销毁编辑器实例、重建语法分析、重算行布局并重建标签栏；现改为原地刷新缓冲区

编辑器

- 支持 Markdown 与 HTML 实时预览，预览内容取自编辑器缓冲区

MCP

- 服务状态只读取一次，避免各卡片显示不同端口

### 1.7.0

- 布局助手与调试浮窗回到 Lua 实现，移除 Kotlin 渲染层
- 清理死代码与失效资源
- 移除协同开发功能

更早的版本见 [提交记录](https://github.com/VerdGard/LuaForge-Studio/commits/main)。

## 开发者

**原作者**

wisyh · [@wisyh](https://github.com/wisyh) · [原始仓库](https://github.com/wisyh/LuaForge-Studio)

**当前维护**

VerdGard · [@VerdGard](https://github.com/VerdGard)

此外还有 CYQawa、贝瑟尔·雷纳 等贡献者。完整名单见 [提交记录](https://github.com/VerdGard/LuaForge-Studio/graphs/contributors)。

## 许可

[Apache License 2.0](LICENSE)
