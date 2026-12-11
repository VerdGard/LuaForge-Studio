#!/usr/bin/env python3
"""随包 Lua 脚本的静态检查:语法 + 未定义全局引用。

## 为什么需要这个脚本

布局助手(`app/src/main/assets/layouthelper/`)与调试浮窗
(`app/src/main/assets/debugger.lua`)是**随 APK 发布的 Lua 脚本**,
它们跑在 app 自己注入的 Lua 运行时里,编译期检查完全覆盖不到。
历史上这里连续踩过两次同类事故:

1. `1.7.0` 移除全局工具类 `UiUtil` / `ThemeUtil` 时,顺带删掉了注册到 Lua
   全局的 `dp2px` / `actionBarSize`,而布局助手的三处脚本仍在调用 ——
   打开助手直接崩在 `attempt to call a nil value (global 'actionBarSize')`,
   连布局都没加载出来。
2. 同一批脚本里调用 `UiUtil.applyEdgeToEdgePreference`,类被删后同样崩,
   报错内容一模一样。

这两次都不是语法错误,`luac -p` 查不出来,单元测试也覆盖不到(测试是 JVM
纯逻辑,不启 Lua VM),只能靠人眼比对"代码里用的全局函数是否还存在"。
这个脚本把这件事变成一条命令。

## 检查什么

1. **语法**:用 `luac -p` 解析每个脚本。缺少 `luac` 时降级为"跳过",
   但会打印提示 —— CI 镜像里应当装 lua(见 .github/workflows)。
2. **未定义的全局调用**:扫出所有 `名字(...)` 形式的调用,减去脚本自己
   `function 名字` / `名字 = ` 定义的部分(含形参)、Lua 标准库、
   以及**宿主注入的已知全局**;剩下的就是可疑项。
   大驼峰标识符一律跳过 —— `_G` 上有 `__index` 元方法按类名现查现绑
   (`core/src/main/resources/lua/import.lua`),编译期无法枚举。
3. **Kotlin 里内嵌的 Lua 片段**:`DebuggerHost` 的注入脚本、销毁脚本是
   写在 Kotlin 原始字符串(Kotlin 的三引号)里的 Lua,同样随包运行,
   但不在 `.lua` 文件里,语法坏了编译期与文件扫描都发现不了。
   这里一并抽出来过 `luac -p`。

第 2 条刻意做成"白名单 + 报告"而不是"硬失败":Lua 的动态特性
(`_G[name]`、`loadlayout` 注入的控件 id、三方控件类名)决定了静态分析
一定会漏/多报,真正要拦的是"引用了本仓库刚刚删掉的全局函数"这种已知问题。

## 用法

    python3 tools/check_lua.py           # 检查随包脚本
    python3 tools/check_lua.py --strict  # 存在警告也以 1 退出(CI 用)

## 退出码

    0  全部通过
    1  有语法错误(或 --strict 下存在警告)
"""

import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent

# 随 APK 发布的 Lua 脚本。用户项目里的 .lua 不在此列(那是用户代码,
# 允许调用任意宿主函数)。
ASSET_DIRS = [
    ROOT / "app/src/main/assets",
    ROOT / "core/src/main/resources/lua",
]

# 宿主(LuaActivity.initLua / luadiv / loadlayout)注入的全局。
# 新加全局注入时请同步这里,否则会被误报。
HOST_GLOBALS = {
    # LuaActivity.initLua 注入
    "activity", "this", "R", "android", "androidx", "luajava", "print",
    "set", "call", "dump", "L", "App", "app",
    # 语言/标准库
    "_G", "_VERSION", "_ENV",
    "assert", "collectgarbage", "dofile", "error", "getmetatable", "ipairs",
    "load", "loadfile", "loadstring", "next", "pairs", "pcall", "rawequal",
    "rawget", "rawlen", "rawset", "require", "select", "setmetatable",
    "tonumber", "tostring", "type", "unpack", "xpcall",
    "coroutine", "debug", "io", "math", "os", "package", "string", "table",
    "utf8", "bit",
    # 本项目 Lua 方言额外提供的
    "tointeger", "memory", "vm",
    # loadlayout 注入的全局函数
    "loadlayout", "loadmenu", "loadbitmap", "import", "Colors",
    # 框架回调(由 LuaActivity 按名调用,脚本里通常直接 function 定义;
    # 列在这里是因为部分脚本会先把它们存成局部再包装)
    "onCreate", "onStart", "onResume", "onPause", "onStop", "onDestroy",
    "onRestart", "onBackPressed", "onKeyDown", "onKeyUp", "onTouchEvent",
    "onError", "onCreateOptionsMenu", "onOptionsItemSelected",
    "runFunc", "onSaveInstanceState", "onRestoreInstanceState",
    # 布局助手内部约定的全局(main.lua 定义,method.lua / loadlayout2 使用)
    "Error", "Info", "method", "curr", "currView", "chids", "func", "checks",
    "fd_dlg", "fd_list", "fd_title", "cd_dlg", "cd_list", "cd_title",
    "check_dlg", "check_list", "check_title", "add_dlg", "add_title", "el",
    "root", "toolbar", "luadir", "luaproject", "getCurr",
    "ns", "ns2", "wds", "wds2", "fds_grid", "fds_linear", "fds_group",
    "fds_text", "fds_image", "fds_view", "relative",
    "CAN_HAVE_CHILDREN", "TEXTVIEW_COMPAT", "IMAGEVIEW_COMPAT",
    "LINEARLAYOUT_COMPAT", "CARDVIEW_COMPAT",
    # 控件类(classes.lua 逐个 bindClass 后成为全局)
    "View", "ViewGroup", "File", "String", "LinearLayout", "RelativeLayout",
    "AbsoluteLayout", "GridLayout", "FrameLayout", "ScrollView",
    "MotionEvent", "GradientDrawable", "Typeface", "Colors",
    "MaterialAlertDialogBuilder", "AppCompatTextView", "ListView",
    "ExpandableListView", "WebView", "LuaWebView", "ArrayExpandableListAdapter",
    "ArrayListAdapter", "PopupWindow", "PopupMenu", "Toolbar", "TextView",
    "EditText", "Button", "ImageView", "CheckBox", "RadioButton", "Switch",
    "SeekBar", "ProgressBar", "Spinner", "RecyclerView", "CardView",
    # 三方控件预留区:main.lua 会把 libs 里发现的 View 子类注册成全局,
    # 名字在编译期不可知,所以对"未定义全局"的告警必须允许这类漏报。
    "THIRD_PARTY_WIDGET_SUPPORT",
}

# 用户 `.aly` 里可能出现的裸类名不受静态检查约束(那是运行时解析的)。

CALL_RE = re.compile(r"(?<![\w.:])([A-Za-z_]\w*)\s*\(")
DEF_FUNC_RE = re.compile(r"^\s*(?:local\s+)?function\s+([\w.:]+)", re.M)
DEF_ASSIGN_RE = re.compile(r"^\s*(?:local\s+)?([A-Za-z_]\w*)\s*=(?!=)", re.M)
LOCAL_RE = re.compile(r"^\s*local\s+([A-Za-z_][\w, ]*)", re.M)
# 形参:`function (a, b)` / `function name(a, b)` / 匿名函数
PARAM_RE = re.compile(r"function[^(\n]*\(([^)]*)\)")

# 本项目 Lua 方言扩展(见 app/src/main/jni/lua/lparser.c)。
# 用 `luac`(标准 5.4)解析这些文件必然报错 —— 那不是缺陷,是语言差异。
# 命中这些特征时,语法检查降级为"跳过并提示",而不是判失败。
DIALECT_PATTERNS = [
    (re.compile(r"^\s*global\s+[A-Za-z_]", re.M), "global 语句"),
    (re.compile(r"^\s*try\s*$", re.M), "try/catch"),
    (re.compile(r"\blambda\s*\(", re.M), "lambda 表达式"),
    (re.compile(r"^\s*defer\s*$", re.M), "defer"),
    (re.compile(r"^\s*switch\b", re.M), "switch"),
    (re.compile(r"\?\.|\?\?|\|>", re.M), "?. / ?? / |>"),
    (re.compile(r"[+\-*/%^]=|\.\.=|//=", re.M), "复合赋值"),
]


def lua_files():
    out = []
    for d in ASSET_DIRS:
        if d.is_dir():
            out.extend(sorted(d.rglob("*.lua")))
    return out


# Kotlin 里以 `"""..."""` 内嵌的 Lua 片段(如 DebuggerHost 的注入脚本)。
# 这些片段同样随包运行,但 `luac -p` 不会看到它们 —— 曾经写坏过一次,
# 表现为"浮窗不出现且 MCP 报未注入",查了很久才发现是内嵌脚本的语法问题。
EMBEDDED_RE = re.compile(
    r'=\s*"""(?P<body>.*?)"""',
    re.S,
)
EMBEDDED_SCAN = [
    ROOT / "app/src/main/kotlin/com/luaforge/studio/debugger/DebuggerHost.kt",
]


def embedded_snippets():
    """返回 [(来源描述, lua 源码)]。只认"整段看起来像 Lua"的字面量。"""
    out = []
    for path in EMBEDDED_SCAN:
        if not path.is_file():
            continue
        src = path.read_text(encoding="utf-8")
        for i, m in enumerate(EMBEDDED_RE.finditer(src), start=1):
            body = m.group("body")
            # 只挑真正含 Lua 关键字的片段:免得把普通说明文字当脚本解析
            if not re.search(r"\b(function|local|end|if)\b", body):
                continue
            line = src.count("\n", 0, m.start()) + 1
            out.append((f"{path.relative_to(ROOT)}:{line} (第 {i} 段内嵌 Lua)", body))
    return out


def strip_comments_and_strings(src: str) -> str:
    """去掉注释与字符串字面量,避免把注释里的函数名当成调用。"""
    out = []
    i, n = 0, len(src)
    while i < n:
        c = src[i]
        # 长括号 [[ ]] / [==[ ]==]
        if c == "[":
            m = re.match(r"\[(=*)\[", src[i:])
            if m:
                close = "]" + m.group(1) + "]"
                j = src.find(close, i + len(m.group(0)))
                i = n if j < 0 else j + len(close)
                out.append(" ")
                continue
        if src.startswith("--", i):
            m = re.match(r"--\[(=*)\[", src[i:])
            if m:
                close = "]" + m.group(1) + "]"
                j = src.find(close, i + len(m.group(0)))
                i = n if j < 0 else j + len(close)
            else:
                j = src.find("\n", i)
                i = n if j < 0 else j
            out.append(" ")
            continue
        if c in "\"'":
            j = i + 1
            while j < n and src[j] != c:
                j += 2 if src[j] == "\\" else 1
            i = j + 1
            out.append('""')
            continue
        out.append(c)
        i += 1
    return "".join(out)


def defined_names(code: str) -> set:
    names = set()
    for m in DEF_FUNC_RE.finditer(code):
        names.add(m.group(1).split(".")[0].split(":")[0])
    for m in DEF_ASSIGN_RE.finditer(code):
        names.add(m.group(1))
    for m in LOCAL_RE.finditer(code):
        for part in m.group(1).split(","):
            part = part.strip()
            if part:
                names.add(part)
    # for k, v in / for i = 形式
    for m in re.finditer(r"\bfor\s+([\w, ]+)\s+(?:in|=)", code):
        for part in m.group(1).split(","):
            part = part.strip()
            if part:
                names.add(part)
    # 函数形参:裸写的 `onPick(position)` 之类,是调用方传进来的回调,
    # 不是缺失的全局 —— 不把形参算进"已定义"会大量误报。
    for m in PARAM_RE.finditer(code):
        for part in m.group(1).split(","):
            part = part.strip()
            if re.fullmatch(r"[A-Za-z_]\w*", part):
                names.add(part)
    return names


def dialect_hits(src: str):
    """返回该文件用到的本项目方言特性名列表(空 = 标准 Lua)。"""
    return [label for rx, label in DIALECT_PATTERNS if rx.search(src)]


def syntax_ok(path, src: str):
    """用标准 luac 做语法检查。

    返回 (状态, 说明),状态为 True/False/None(None = 跳过)。
    跳过有两种原因:没有 luac,或文件用了本项目方言扩展 —— 后者要用
    项目自己的运行时才解析得了,标准 luac 报的"语法错误"没有意义。
    """
    dialect = dialect_hits(src)
    try:
        if path is None:
            # 内存里的片段(内嵌 Lua):luac 用 "-" 从 stdin 读
            r = subprocess.run(
                ["luac", "-p", "-"],
                input=src, capture_output=True, text=True, timeout=30,
            )
        else:
            r = subprocess.run(
                ["luac", "-p", str(path)],
                capture_output=True, text=True, timeout=30,
            )
    except FileNotFoundError:
        return None, "未安装 luac"
    except subprocess.TimeoutExpired:
        return False, "luac 超时"
    if r.returncode != 0:
        if dialect:
            return None, "使用了项目方言(" + " / ".join(dialect) + "),标准 luac 无法解析"
        return False, (r.stderr or r.stdout).strip()
    return True, ""


def main():
    strict = "--strict" in sys.argv
    files = lua_files()
    if not files:
        print("check_lua: 没找到随包 Lua 脚本")
        return 1

    errors = []
    warnings = []
    luac_missing = False
    skipped = []

    for path in files:
        rel = path.relative_to(ROOT)
        src = path.read_text(encoding="utf-8")
        ok, msg = syntax_ok(path, src)
        if ok is None:
            if msg == "未安装 luac":
                luac_missing = True
            else:
                skipped.append((rel, msg))
        elif ok is False:
            errors.append((rel, "语法错误", msg))
            continue

        code = strip_comments_and_strings(src)
        defined = defined_names(code) | HOST_GLOBALS

        for m in CALL_RE.finditer(code):
            name = m.group(1)
            if name in defined:
                continue
            # 关键字不是函数名
            if name in {"if", "while", "for", "return", "function", "end",
                        "then", "do", "else", "elseif", "repeat", "until",
                        "and", "or", "not", "in", "local", "break", "goto"}:
                continue
            # 大驼峰标识符当作"Java 类名":_G 上有 __index 元方法
            # (core/src/main/resources/lua/import.lua),会按类名去
            # java.lang / java.util / com.androlua 等包里现查现绑。
            # 这类名字编译期无法枚举,报出来全是误报。
            if name[0].isupper():
                continue
            line = code.count("\n", 0, m.start()) + 1
            warnings.append((rel, line, f"调用了未定义的全局函数 `{name}`"))

    for rel, kind, msg in errors:
        print(f"{rel}: {kind}: {msg}")
    for rel, line, msg in warnings:
        print(f"{rel}:{line}: 警告: {msg}")

    if luac_missing:
        print("提示: 未找到 luac,已跳过语法检查(安装 lua5.4 后可启用)")
    for rel, why in skipped:
        print(f"跳过语法检查 {rel}: {why}")

    if errors:
        print(f"\ncheck_lua: {len(errors)} 个语法错误")
        return 1

    if warnings:
        print(f"\ncheck_lua: {len(warnings)} 条警告(可能是动态特性导致的误报)")
        return 1 if strict else 0

    # 内嵌在 Kotlin 里的 Lua 片段:同样随包运行,但不在 ASSET_DIRS 里,
    # luac 也看不到。只做语法检查(它们依赖注入点决定的宿主全局,
    # 做"未定义全局"分析只会误报)。
    embedded = embedded_snippets()
    emb_errors = []
    for desc, body in embedded:
        ok, msg = syntax_ok(None, body)
        if ok is False:
            emb_errors.append((desc, msg))

    for desc, msg in emb_errors:
        print(f"{desc}: 内嵌 Lua 语法错误: {msg}")

    if emb_errors:
        print(f"\ncheck_lua: {len(emb_errors)} 段内嵌 Lua 有语法错误")
        return 1

    print(f"check_lua: 通过({len(files)} 个文件, {len(embedded)} 段内嵌 Lua)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
