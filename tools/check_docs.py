#!/usr/bin/env python3
"""文档与代码一致性检查。

## 检查什么

1. **`R.string` 引用是否都存在** —— 引用一个不存在的键会在编译期失败,
   但人工改动 strings.xml 时很容易漏;
2. **中英文键是否对齐** —— 缺翻译不会崩溃,但会让英文界面出现中文;
3. **文档里提到的 MCP 工具是否真实存在** —— 反复遇到过"文档说有个工具、
   代码里根本没有"的情况,这比缺文档更有害:调用方会照着写然后失败;
4. **文档里引用的源码路径是否存在** —— 同上。

## 用法

    python3 tools/check_docs.py

## 退出码

    0  全部通过
    1  发现问题(逐条打印)
"""

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent

STRINGS_ZH = ROOT / "app/src/main/res/values/strings.xml"
STRINGS_EN = ROOT / "app/src/main/res/values-en/strings.xml"
MCP_TOOLS = ROOT / "app/src/main/kotlin/com/luaforge/studio/mcp/McpTools.kt"
DOC_DIRS = [
    ROOT / "app/src/main/assets/devdoc",
    ROOT / "app/src/main/assets/doc",
]
KOTLIN_DIRS = [
    ROOT / "app/src/main/kotlin",
    ROOT / "core/src/main/kotlin",
]


def string_keys(path: Path):
    if not path.is_file():
        return None
    src = path.read_text(encoding="utf-8")
    return set(re.findall(r'<string name="([^"]+)"', src))


def check_xml_wellformed():
    """strings.xml 必须是合法 XML。

    ## 为什么要查这一条

    Android 的资源打包器对非法 XML 只在 `mergeReleaseResources` 阶段报错,
    那时已经编译了六七分钟。而错误往往只是**字符串值里写了裸 `<`**
    —— 例如描述目录结构时写 `lib/<abi>/` 或 `foo<bar`,XML 会把 `<abi>`
    当成标签解析,报 "must be terminated by the matching end-tag"。

    这类错误本地看不出来(IDE 只做高亮),CI 又只在最后才炸。
    """
    import xml.etree.ElementTree as ET

    problems = []
    for path in (STRINGS_ZH, STRINGS_EN):
        if not path.is_file():
            continue
        try:
            ET.parse(path)
        except Exception as e:
            problems.append((f"{path.name} 不是合法 XML", str(e)))
    return problems


def check_strings():
    problems = []

    zh = string_keys(STRINGS_ZH)
    en = string_keys(STRINGS_EN)
    if zh is None or en is None:
        return [("strings.xml 缺失", None)]

    only_zh = sorted(zh - en)
    only_en = sorted(en - zh)
    for k in only_zh:
        problems.append((f"strings: 英文缺该键(中文有)", k))
    for k in only_en:
        problems.append((f"strings: 中文缺该键(英文有)", k))

    # 代码里引用的键必须存在
    for base in KOTLIN_DIRS:
        if not base.is_dir():
            continue
        for f in base.rglob("*.kt"):
            src = f.read_text(encoding="utf-8")
            for m in set(re.findall(r"R\.string\.(\w+)", src)):
                if m not in zh:
                    problems.append((f"代码引用了不存在的字符串键({f.relative_to(ROOT)})", m))

    return problems


def check_mcp_tools():
    """文档里以 `工具名` 形式提到的 MCP 工具,必须真的在 McpTools 里注册过。"""
    if not MCP_TOOLS.is_file():
        return []

    impl = set(re.findall(r'tool\(\s*\n?\s*"([a-z_0-9]+)"', MCP_TOOLS.read_text(encoding="utf-8")))

    problems = []
    for d in DOC_DIRS:
        if not d.is_dir():
            continue
        for f in d.rglob("*.md"):
            if f.name not in ("MCP.md", "SKILL.md"):
                continue
            text = f.read_text(encoding="utf-8")

            # 只检查**工具清单小节**里的表格。
            #
            # 不加这个限定会把文档里所有"首列写反引号标识符"的表格都当成工具表
            # —— SKILL.md 里有大量库名(cjson/yyjson)、属性名(items/background)、
            # 字段名(user_permission)的表格,全是误报。
            section = extract_tool_section(text)
            if section is None:
                continue

            for m in set(re.findall(r"^\|\s*`([a-z_][a-z_0-9]{3,})`\s*\|", section, re.M)):
                if m not in impl:
                    problems.append((f"{f.name}: 文档列了不存在的 MCP 工具", m))
    return problems


def extract_tool_section(text: str):
    """截取"工具清单"标题之后、下一个同级或更高级标题之前的内容。"""
    lines = text.split("\n")
    start = None
    level = 0
    for i, line in enumerate(lines):
        if re.match(r"^#{1,6}\s", line) and "工具清单" in line:
            start = i + 1
            level = len(line) - len(line.lstrip("#"))
            break
    if start is None:
        return None

    out = []
    for line in lines[start:]:
        m = re.match(r"^(#{1,6})\s", line)
        if m and len(m.group(1)) <= level:
            break
        out.append(line)
    return "\n".join(out)


def check_doc_source_paths():
    """文档里以反引号写的源码路径,若看起来像真实路径,就检查它是否存在。"""
    problems = []
    pattern = re.compile(r"`((?:app|core|editor|signer|core-apk)/src/[^`\s]+\.(?:kt|java|c|h|lua))`")

    for d in DOC_DIRS:
        if not d.is_dir():
            continue
        for f in d.rglob("*.md"):
            text = f.read_text(encoding="utf-8")
            for p in set(pattern.findall(text)):
                # 跳过两种"不是单一路径"的写法:
                #   {A,B}.kt  —— 简写多个同名文件
                #   *.lua     —— 通配
                # 它们无法直接 exists() 判断,误报会淹没真正的问题。
                if "{" in p or "*" in p:
                    continue
                if not (ROOT / p).exists():
                    problems.append((f"{f.name}: 引用了不存在的源码路径", p))
    return problems


def check_java_kotlin_interop():
    """Java 源码里直接读 Kotlin 属性会编译失败(要写 getXxx())。

    Kotlin 的 `val foo` 在字节码里是 private 字段 + getFoo()。Java 里写
    `obj.foo` 会被解析成访问私有字段,报 "foo has private access" —— 而这个
    错误只有编译到该模块时才暴露(CI 里就是这轮构建失败的原因)。

    这里只做一个粗筛:Java 里出现 `.id`/`.version` 这类紧跟已知 Kotlin
    对象名的访问,提示人工确认。
    """
    problems = []
    # 已知会被 Java 访问的 Kotlin 类型与它们的属性名
    targets = {
        "spec": ["id", "version", "options"],
    }
    for base in [ROOT / "core/src/main/java", ROOT / "app/src/main/java"]:
        if not base.is_dir():
            continue
        for f in base.rglob("*.java"):
            src = f.read_text(encoding="utf-8")
            # 去掉行注释与块注释:说明文字里提到 `spec.id` 是正常的,
            # 真正要查的是代码里直接点属性
            code = re.sub(r"//[^\n]*", "", src)
            code = re.sub(r"/\*.*?\*/", "", code, flags=re.S)
            for var, props in targets.items():
                for prop in props:
                    pat = rf"\b{re.escape(var)}\.{re.escape(prop)}\b"
                    if re.search(pat, code):
                        problems.append(
                            (f"{f.relative_to(ROOT)}: Java 直接访问 Kotlin 属性 "
                             f"`{var}.{prop}`,应改为 `{var}.get{prop.capitalize()}()`", "")
                        )
    return problems


def main() -> int:
    all_problems = []
    all_problems += check_xml_wellformed()
    all_problems += [("strings",) + p for p in check_strings()]
    all_problems += check_mcp_tools()
    all_problems += check_doc_source_paths()
    all_problems += check_java_kotlin_interop()

    if not all_problems:
        print("文档与代码一致性检查通过")
        return 0

    for kind, detail in all_problems:
        print(f"{kind}: {detail}" if detail else kind)
    print(f"\n共 {len(all_problems)} 处不一致")
    return 1


if __name__ == "__main__":
    sys.exit(main())
