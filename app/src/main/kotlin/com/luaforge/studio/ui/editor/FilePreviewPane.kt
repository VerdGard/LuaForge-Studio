package com.luaforge.studio.ui.editor

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.luaforge.studio.ui.components.MarkdownView
import java.io.File

/**
 * 编辑区的两种显示模式。
 *
 * 与 [PreviewKind] 分开:`PreviewKind` 说"这个文件能不能预览",本枚举说
 * "现在正在看编辑还是预览"。混成一个枚举会让"不支持预览"与"当前在编辑"
 * 落到同一个值上,判断会变得很绕。
 */
enum class EditorViewMode {
    /** 正在编辑(默认)。 */
    EDIT,

    /** 正在预览。 */
    PREVIEW;

    fun toggled(): EditorViewMode = if (this == EDIT) PREVIEW else EDIT
}

/**
 * 当前打开的文件能用哪种预览方式。
 *
 * ## 为什么单独抽成枚举
 *
 * "编辑器右上角要不要显示预览胶囊"、"点了之后怎么渲染"这两件事必须基于**同一个**
 * 判断,否则会出现"显示了胶囊但点了没反应"。把判断收在 [forFile] 里,
 * UI 与渲染侧都只认它。
 */
enum class PreviewKind {
    /** 不支持预览(Lua / 纯文本等)。 */
    NONE,

    /** Markdown:用项目内已有的 [MarkdownView] 渲染。 */
    MARKDOWN,

    /** 网页(html / htm / php):用 WebView 加载。 */
    WEB;

    companion object {
        /**
         * 按扩展名判定预览方式。
         *
         * - `md` / `markdown`:Markdown 文档;
         * - `html` / `htm`:当作可访问本地资源的网页;
         * - `php`:仅当**没有** PHP 解释器时也只能按静态 HTML 看 —— 但很多项目里
         *   的 php 文件本身内嵌 HTML 片段,直接渲染比"不支持"更有用,所以一并放行。
         */
        fun forFile(path: String?): PreviewKind {
            val ext = path?.substringAfterLast('.', "")?.lowercase() ?: return NONE
            return when (ext) {
                "md", "markdown" -> MARKDOWN
                "html", "htm", "php" -> WEB
                else -> NONE
            }
        }
    }
}

/**
 * 编辑区的预览层。
 *
 * ## Markdown
 *
 * 复用文档对话框同款的 [MarkdownView]:它会按当前 `MaterialTheme` 注入调色板,
 * 因此深色模式下不会出现"白底文档盖在深色编辑器上"。内容取自**编辑器缓冲区**
 * (`text`)而不是磁盘 —— 用户可能改了一半就想看效果,读磁盘会看到旧内容。
 *
 * ## 网页
 *
 * 用 `WebView` + `loadDataWithBaseURL`:
 *
 * - baseURL 取文件所在目录的 `file://` 地址,**相对路径**引用的 css/js/图片
 *   才会被正确解析(这正是"网页直接加载资源的预览"的含义);
 * - 允许 `file` 访问(`setAllowFileAccess`)与跨源(`setAllowFileAccessFromFileURLs`),
 *   否则本地 HTML 加载同目录脚本会被拦;
 * - 只读预览,不接管页面内的跳转 —— 点击外链交给系统浏览器,避免把编辑区
 *   变成一个失控的浏览器。
 */
@Composable
fun FilePreviewPane(
    kind: PreviewKind,
    filePath: String,
    text: String,
    modifier: Modifier = Modifier
) {
    when (kind) {
        PreviewKind.NONE -> Unit
        PreviewKind.MARKDOWN -> MarkdownPreview(text = text, modifier = modifier)
        PreviewKind.WEB -> WebPreview(filePath = filePath, html = text, modifier = modifier)
    }
}

@Composable
private fun MarkdownPreview(text: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val colorScheme = MaterialTheme.colorScheme
    val palette = remember(colorScheme) {
        MarkdownView.DocPalette(
            background = colorScheme.surfaceContainer.toArgb(),
            foreground = colorScheme.onSurface.toArgb(),
            muted = colorScheme.onSurfaceVariant.toArgb(),
            border = colorScheme.outlineVariant.toArgb(),
            hr = colorScheme.outlineVariant.copy(alpha = 0.6f).toArgb(),
            inlineCodeBg = colorScheme.secondaryContainer.toArgb(),
            inlineCodeFg = colorScheme.onSecondaryContainer.toArgb(),
            preBorder = colorScheme.outlineVariant.toArgb(),
            tableHeadBorder = colorScheme.outline.toArgb()
        )
    }
    val isDark = colorScheme.surface.luminance() < 0.5f

    AndroidView(
        factory = {
            MarkdownView(context).apply {
                layoutParams = android.view.ViewGroup.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT
                )
                isOpenUrlInBrowser = true
                setBackgroundColor(colorScheme.surfaceContainer.toArgb())
                applyTheme(isDark, palette)
            }
        },
        modifier = modifier.fillMaxSize(),
        update = { view ->
            // 与 WebPreview 同样的去重:update 每次重组都会跑,而 loadFromText
            // 会重建整篇文档的 DOM —— 每帧重灌就是"预览闪一下"的直接原因。
            // 只有主题变了、或正文真的变了才重新渲染。
            view.applyTheme(isDark, palette)
            val key = (if (isDark) "d" else "l") + palette.hashCode() + '\u0000' + text
            if (view.tag != key) {
                view.tag = key
                view.loadFromText(text)
            }
        }
    )
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun WebPreview(
    filePath: String,
    html: String,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var loadError by remember { mutableStateOf<String?>(null) }
    // 在 Composable 作用域内取色:WebView 的 factory lambda 不是 @Composable,
    // 在里面读 MaterialTheme 会取不到 CompositionLocal(运行时报错/取到默认值)
    val containerColor = MaterialTheme.colorScheme.surfaceContainer.toArgb()

    // 文件所在目录的 file:// 前缀。用它作 baseURL,页面里 `./style.css`、
    // `img/logo.png` 这类相对引用才会命中磁盘上的真实文件。
    val baseUrl = remember(filePath) {
        val dir = File(filePath).parentFile?.absolutePath ?: "/"
        "file://$dir/"
    }

    val rawError = loadError
    if (rawError != null) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = rawError,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(24.dp)
            )
        }
        return
    }

    AndroidView(
        factory = {
            WebView(context).apply {
                layoutParams = android.view.ViewGroup.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT
                )
                settings.apply {
                    javaScriptEnabled = true
                    // 本地资源预览的关键三项:允许访问 file://、允许 file 页面之间的
                    // 跨源请求(同目录的 js/css 属于不同"源")、允许加载外部图片。
                    allowFileAccess = true
                    allowContentAccess = true
                    @Suppress("DEPRECATION")
                    allowFileAccessFromFileURLs = true
                    @Suppress("DEPRECATION")
                    allowUniversalAccessFromFileURLs = true
                    blockNetworkImage = false
                    domStorageEnabled = true
                    // 预览不缩放:按设备密度自适应,避免手机上内容小到看不清
                    useWideViewPort = true
                    loadWithOverviewMode = true
                }
                setBackgroundColor(containerColor)
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): Boolean {
                        val url = request?.url?.toString() ?: return false
                        // 站内相对跳转继续在预览里走;外部 http(s) 交给系统浏览器
                        return if (url.startsWith("file://")) {
                            false
                        } else {
                            runCatching {
                                context.startActivity(
                                    android.content.Intent(
                                        android.content.Intent.ACTION_VIEW,
                                        android.net.Uri.parse(url)
                                    )
                                )
                            }
                            true
                        }
                    }

                    override fun onReceivedError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        error: android.webkit.WebResourceError?
                    ) {
                        // 只有主文档失败才当成错误展示;子资源(图片/字体)失败不该
                        // 把整页换成一个红字提示
                        if (request?.isForMainFrame == true) {
                            loadError = "加载失败:${error?.description ?: "未知错误"}"
                        }
                    }
                }
            }
        },
        modifier = modifier.fillMaxSize(),
        update = { view ->
            // 内容或文件变了就重新灌。用 (baseUrl, html) 组合做去重:
            // AndroidView.update 会在每次重组时被调用,若每次都重新 load,
            // 用户滚动到一半的页面会被不断重置到顶部。
            val key = baseUrl + "\u0000" + html
            if (view.tag != key) {
                view.tag = key
                // 重新加载前清掉旧错误,否则一次子资源失败会永久卡在错误页
                loadError = null
                view.loadDataWithBaseURL(baseUrl, html, "text/html", "UTF-8", null)
            }
        }
    )
}
