package com.luaforge.studio.ui.editor

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [PreviewKind.forFile] 的判定规则。
 *
 * ## 为什么这个测试值得写
 *
 * "编辑器右上角要不要显示预览胶囊"和"点了之后怎么渲染"都依赖这一个函数。
 * 判定写错的表现是"显示了胶囊但点了没反应",或者"支持预览的文件却没入口" ——
 * 都属于功能静默缺失,不会崩溃,很难在人工点测里被发现。
 */
class PreviewKindTest {

    @Test
    fun `markdown 扩展名走 MARKDOWN`() {
        assertEquals(PreviewKind.MARKDOWN, PreviewKind.forFile("/a/b/readme.md"))
        assertEquals(PreviewKind.MARKDOWN, PreviewKind.forFile("/a/b/README.MD"))
        assertEquals(PreviewKind.MARKDOWN, PreviewKind.forFile("x.markdown"))
    }

    @Test
    fun `网页类扩展名走 WEB`() {
        assertEquals(PreviewKind.WEB, PreviewKind.forFile("index.html"))
        assertEquals(PreviewKind.WEB, PreviewKind.forFile("page.htm"))
        assertEquals(PreviewKind.WEB, PreviewKind.forFile("api.php"))
        assertEquals(PreviewKind.WEB, PreviewKind.forFile("INDEX.HTML"))
    }

    @Test
    fun `其它扩展名不支持预览`() {
        assertEquals(PreviewKind.NONE, PreviewKind.forFile("main.lua"))
        assertEquals(PreviewKind.NONE, PreviewKind.forFile("layout.aly"))
        assertEquals(PreviewKind.NONE, PreviewKind.forFile("a.json"))
        assertEquals(PreviewKind.NONE, PreviewKind.forFile("noext"))
    }

    @Test
    fun `空路径与 null 不崩且返回 NONE`() {
        // 编辑器刚启动、还没打开文件时 activeFileState 为 null,
        // 这条路径必须安全 —— 否则一进编辑器就崩。
        assertEquals(PreviewKind.NONE, PreviewKind.forFile(null))
        assertEquals(PreviewKind.NONE, PreviewKind.forFile(""))
    }

    @Test
    fun `只有扩展名没有文件名时也能判定`() {
        // substringAfterLast 对 ".md" 会得到 "md",这是期望行为
        assertEquals(PreviewKind.MARKDOWN, PreviewKind.forFile(".md"))
    }

    @Test
    fun `路径里的点不应干扰扩展名判定`() {
        // 目录名带点是最容易踩的:不能把 "v1.2" 当成扩展名
        assertEquals(PreviewKind.MARKDOWN, PreviewKind.forFile("/proj/v1.2/notes.md"))
        assertEquals(PreviewKind.NONE, PreviewKind.forFile("/proj/v1.2/main"))
    }

    @Test
    fun `未知扩展名不误判为网页`() {
        // .php7 / .html5 这类"像但不是"的扩展名不能被放行,
        // 否则会用 WebView 渲染一堆非 HTML 内容
        assertEquals(PreviewKind.NONE, PreviewKind.forFile("a.html5"))
        assertEquals(PreviewKind.NONE, PreviewKind.forFile("a.php7"))
    }
}
