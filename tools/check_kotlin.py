#!/usr/bin/env python3
"""Kotlin 源码静态检查:块注释闭合 + 大括号配平。

## 为什么需要这个脚本

Kotlin 的块注释**可以嵌套**,注释正文里出现 `/*` 就会开启新一层。于是
"写一句 `见 lib/<abi>/*.so`"这种很自然的文档写法,会让文件末尾的 `*/`
只关掉内层,编译期报 `Syntax error: Unclosed comment` —— 而错误位置
指向文件**末尾**,与实际肇事行相距几百行,极难排查。

本项目已经踩过 4 次(1.7.0 的 CrashLogSection、1.7.1 的 LfPaths、
NewProjectScreen、ApkBuilder)。CI 编译能拦住,但一轮构建要 8 分钟;
这个脚本 1 秒内给出准确行号。

## 用法

    python3 tools/check_kotlin.py            # 检查 app/ 与 core/
    python3 tools/check_kotlin.py --all      # 连同 editor/ signer/

## 退出码

    0  全部通过
    1  发现问题(逐条打印 文件:行:说明)
"""

import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent

DEFAULT_ROOTS = ["app/src/main/kotlin", "core/src/main/kotlin"]
EXTRA_ROOTS = ["editor/src", "signer/src"]


def scan(path: Path):
    """返回 (问题列表, 提示列表)。问题 = 必须修;提示 = 值得看一眼。"""
    try:
        src = path.read_text(encoding="utf-8")
    except Exception as e:
        return [(0, f"读取失败: {e}")], []

    problems = []
    warnings = []

    i = 0
    n = len(src)
    line = 1
    depth = 0
    open_lines = []
    brace = 0

    while i < n:
        ch = src[i]

        if ch == "\n":
            line += 1
            i += 1
            continue

        # 行注释:整行跳过
        if src.startswith("//", i):
            j = src.find("\n", i)
            i = n if j < 0 else j
            continue

        # 原始字符串 """...""" 可跨行。
        # 同字符字面量:只在非注释区识别。注释里写 `"` 这类文档很常见
        # (CharCode.kt 就在 KDoc 里逐个解释字符),当成字符串开头会吞掉后续 */。
        if depth == 0 and src.startswith('"""', i):
            j = src.find('"""', i + 3)
            if j < 0:
                problems.append((line, "原始字符串未闭合"))
                break
            line += src[i:j].count("\n")
            i = j + 3
            continue

        # 普通字符串(同样只在非注释区)
        if ch == '"' and depth == 0:
            j = i + 1
            while j < n:
                if src[j] == "\\":
                    j += 2
                    continue
                if src[j] == '"':
                    j += 1
                    break
                if src[j] == "\n":
                    line += 1
                j += 1
            i = j
            continue

        # 字符字面量:只在**非注释**区域识别。
        # Kotlin 注释里出现单引号是常态(如 "That's"),把它当字面量会一路吞到
        # 下一个引号,导致后面的 */ 被跳过 —— 全是误报。
        if ch == "'" and depth == 0:
            j = i + 1
            while j < n:
                if src[j] == "\\":
                    j += 2
                    continue
                if src[j] == "'":
                    j += 1
                    break
                if src[j] == "\n":
                    line += 1
                j += 1
            i = j
            continue

        if src.startswith("/*", i):
            depth += 1
            open_lines.append(line)
            i += 2
            continue

        if src.startswith("*/", i):
            depth -= 1
            if depth < 0:
                problems.append((line, "多余的 */"))
                depth = 0
            elif open_lines:
                open_lines.pop()
            i += 2
            continue

        if ch == "{":
            brace += 1
        elif ch == "}":
            brace -= 1

        i += 1

    if depth != 0:
        where = open_lines[0] if open_lines else 0
        problems.append(
            (where, f"块注释未闭合(嵌套深度 {depth});常见原因是正文里写了 `/*`")
        )

    if brace != 0:
        warnings.append(f"大括号差 {brace}(可能只是注释/字符串里的括号,需人工确认)")

    return problems, warnings


def main() -> int:
    roots = DEFAULT_ROOTS + (EXTRA_ROOTS if "--all" in sys.argv else [])

    files = []
    for r in roots:
        base = ROOT / r
        if not base.is_dir():
            continue
        files.extend(sorted(base.rglob("*.kt")))

    if not files:
        print("未找到 .kt 文件,检查脚本所在目录是否正确")
        return 1

    failed = 0
    for f in files:
        problems, warnings = scan(f)
        rel = f.relative_to(ROOT)
        for ln, msg in problems:
            print(f"{rel}:{ln}: {msg}")
            failed += 1
        for msg in warnings:
            print(f"{rel}: {msg}(警告)")

    if failed:
        print(f"\n{failed} 处问题,需修复")
        return 1

    print(f"已检查 {len(files)} 个 .kt 文件,块注释全部闭合")
    return 0


if __name__ == "__main__":
    sys.exit(main())
