package com.luaforge.studio.uibuilder

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import androidx.activity.ComponentActivity
import com.luaforge.studio.utils.LogCatcher

/**
 * 布局助手(替代 `assets/layouthelper/main.lua`)。
 *
 * ## 为什么换成 Activity
 *
 * 原实现是在 `LuaActivity` 里跑一段 Lua 脚本,由脚本自己 `loadlayout` 出界面。
 * 那意味着:每次打开预览都要启动一整个 Lua VM、编译并执行数千行脚本,
 * 而且"已删除的控件"会让 `classes.lua` 的 `bindClass` 直接抛异常,
 * 整个助手起不来。
 *
 * 换成原生 Activity 之后:
 * - 打开预览不再需要 Lua VM;
 * - 控件解析失败只影响那一个控件(见 [WidgetClassResolver]),不再整体崩溃;
 * - 改一个属性只重设该属性,不重建整棵树(原实现每次改动都全量重建)。
 *
 * ## 与外部契约保持不变
 *
 * - 输入:`intent` 的 `layout_content`(.aly 文本)、`luapath`(所在路径);
 * - 输出:`RESULT_OK` + `layout_result`(编辑后的 .aly 文本)。
 *
 * 输入输出刻意不改,因为调用方(`CodeEditScreen`)已经按这个契约实现,
 * 改了要同时动两边,没有收益。
 */
class LayoutHelperActivity : ComponentActivity() {

    private lateinit var screen: LayoutHelperScreen
    private lateinit var session: LayoutSession
    private lateinit var editor: LayoutEditor

    /** 当前布局文本的来源路径,用于解析相对资源与保存。 */
    private var layoutPath: String? = null

    /** 是否允许使用项目自带的三方控件。 */
    private var thirdPartyEnabled = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val content = intent.getStringExtra(EXTRA_LAYOUT_CONTENT)
        layoutPath = intent.getStringExtra(EXTRA_LUA_PATH)
        thirdPartyEnabled = intent.getBooleanExtra(EXTRA_THIRD_PARTY, true)

        if (content.isNullOrBlank()) {
            // 没有内容就没什么可编辑的,直接回退并说明原因
            LogCatcher.w(TAG, "未收到 layout_content,无法预览")
            finish()
            return
        }

        val rootNode = try {
            AlyParser.parse(stripLuaWrapper(content))
        } catch (e: AlyParser.ParseException) {
            showParseError(e)
            return
        }

        session = LayoutSession(rootNode)
        screen = LayoutHelperScreen(this)
        editor = LayoutEditor(this, session)

        setContentView(screen.contentView())
        // 让内容避开状态栏/导航栏 —— 与原 Lua 版的 applyEdgeToEdgePreference 对应
        LayoutHelperScreen.applyEdgeToEdge(screen.contentView())
        // 返回箭头用代码画,不引用 appcompat 的内部 drawable
        // (abc_ic_ab_back_material 属于库内部资源,依赖升级可能消失)。
        screen.toolbar.navigationIcon = makeBackArrow()
        screen.toolbar.setNavigationOnClickListener { finish() }
        setupToolbarActions()

        renderCurrent()
    }

    /// ---- 渲染 ----

    /** 重新渲染整棵树(结构改动后调用)。 */
    private fun renderCurrent() {
        val renderer = LayoutRenderer(this, classResolver = resolver())
        val rendered = renderer.render(session.root)
        renderer.takeWarnings().forEach { LogCatcher.w(TAG, it) }

        if (rendered == null) {
            screen.setRenderedLayout(null)
            return
        }
        session.attachViews(rendered.root, rendered.nodeViews, rendered.namedViews)
        screen.setRenderedLayout(rendered.root)
        installTapHandlers(rendered.root)
    }

    /**
     * 给渲染出的每个 View 装上"按下高亮 / 抬起选中"的监听。
     *
     * ## 为什么给每个 View 都装,而不是只在根上装一个
     *
     * 触摸事件从最深处的子 View 开始派发,子 View 一旦消费(滚动、
     * 它自己的 onClick),根就收不到了。只在根上装监听的话,点在按钮、
     * 输入框这类会消费事件的控件上就选不中 —— 这正是"无法操作布局"的表现。
     *
     * 原 Lua 实现也是给每个 View 单独 `setOnTouchListener` 的。
     *
     * ## 与原实现一致的语义
     *
     * - ACTION_DOWN:高亮该控件;
     * - ACTION_UP:若位移很小视为点击 → 选中并弹菜单(原版用
     *   `(rx-lastX)^2 < 100` 判定,这里用同样的阈值思路);
     * - 返回 true 消费事件,避免触发用户布局自身的 onClick ——
     *   在预览界面里点一下按钮不应该真的执行它的逻辑。
     */
    private fun installTapHandlers(root: View) {
        walkViews(root) { view ->
            val node = session.nodeViewsReverse(view) ?: return@walkViews
            view.setOnTouchListener(object : View.OnTouchListener {
                private var downRawX = 0f
                private var downRawY = 0f

                override fun onTouch(v: View, event: MotionEvent): Boolean {
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            downRawX = event.rawX
                            downRawY = event.rawY
                            editor.select(node)
                            return true
                        }
                        MotionEvent.ACTION_UP -> {
                            val dx = event.rawX - downRawX
                            val dy = event.rawY - downRawY
                            // 位移平方和 < 100 视为点击(原版同判据)
                            if (dx * dx + dy * dy < 100f) {
                                editor.select(node)
                                showNodeMenu(node)
                            }
                            return true
                        }
                    }
                    return false
                }
            })
        }
    }

    /** 深度遍历所有子 View。 */
    private fun walkViews(view: View, action: (View) -> Unit) {
        action(view)
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) {
                walkViews(view.getChildAt(i), action)
            }
        }
    }

    /// ---- 交互 ----

    /** 点击控件后弹出的操作面板。 */
    private fun showNodeMenu(node: LayoutNode) {
        val items = ArrayList<String>()
        items.add("添加子控件")
        items.add("编辑属性")
        items.add("父控件")
        if (node.children.isNotEmpty()) items.add("子控件(${node.children.size})")
        items.add("删除")

        screen.showListSheet(node.className, items) { index ->
            when (items[index]) {
                "添加子控件" -> showAddWidget(node)
                "编辑属性" -> showAttributeList(node)
                "父控件" -> {
                    val parent = editor.parentOf(node)
                    if (parent == null) {
                        toast("已经是顶层控件")
                    } else {
                        editor.select(parent)
                        showNodeMenu(parent)
                    }
                }
                "删除" -> {
                    if (editor.deleteNode(node)) {
                        renderCurrent()
                    } else {
                        toast("顶层控件不能删除")
                    }
                }
                else -> showChildList(node)
            }
        }
    }

    /** 添加控件:列出当前**真实可用**的控件。 */
    private fun showAddWidget(parent: LayoutNode) {
        val available = WidgetPalette.availableWidgets(resolver(), thirdPartyEnabled)
        if (available.isEmpty()) {
            toast("没有可用控件")
            return
        }
        screen.showListSheet("添加控件到 ${parent.className}", available.map { it.label }) { index ->
            editor.addChild(parent, available[index].className)
            renderCurrent()
        }
    }

    /** 编辑属性:列出该控件已设置的属性 + 常用属性。 */
    private fun showAttributeList(node: LayoutNode) {
        val keys = LinkedHashSet<String>()
        // 已设置的属性优先
        keys.addAll(node.attributes.keys.filter { it != "id" })
        // 再补常用属性
        keys.addAll(WidgetPalette.commonAttributesFor(node.className))

        val list = keys.toList()
        screen.showListSheet("属性 · ${node.className}", list) { index ->
            editAttributeValue(node, list[index])
        }
    }

    /** 编辑单个属性的值。 */
    private fun editAttributeValue(node: LayoutNode, key: String) {
        val current = editor.getAttribute(node, key)
        val suggestions = WidgetPalette.suggestionsFor(key)
        if (suggestions.isEmpty()) {
            // 没有预设选项:提示当前值,交给用户改 .aly 原文
            toast("$key = ${current ?: "(未设置)"}")
            return
        }
        val labels = suggestions.map { if (it == current) "✓ $it" else it }
        screen.showListSheet("$key (当前 ${current ?: "未设置"})", labels) { index ->
            val value = suggestions[index]
            if (editor.setAttribute(node, key, value)) {
                toast("$key = $value")
            } else {
                toast("$key 不支持就地修改,请改 .aly 后重新预览")
            }
        }
    }

    /** 子控件列表。 */
    private fun showChildList(node: LayoutNode) {
        val kids = editor.childrenOf(node)
        screen.showListSheet("子控件", kids.map { it.describe() }) { index ->
            editor.select(kids[index])
            showNodeMenu(kids[index])
        }
    }

    /// ---- 工具 ----

    private fun setupToolbarActions() {
        screen.showToolbarAction("保存") { finishWithResult() }
    }

    /** 把当前布局树序列化回 .aly 文本并返回。 */
    private fun finishWithResult() {
        val text = AlyWriter.write(session.root)
        setResult(
            Activity.RESULT_OK,
            Intent().putExtra(EXTRA_LAYOUT_RESULT, text)
        )
        finish()
    }

    private fun resolver(): WidgetClassResolver = WidgetClassResolver(this)

    /** `.aly` 里可能包了一层 `return ...`,先剥掉。 */
    private fun stripLuaWrapper(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.startsWith("return")) {
            trimmed.removePrefix("return").trim()
        } else {
            trimmed
        }
    }

    private fun showParseError(e: AlyParser.ParseException) {
        LogCatcher.e(TAG, "布局解析失败: ${e.message}", e)
        toast(e.message ?: "布局解析失败")
        finish()
    }

    /**
     * 生成一个简单的返回箭头图标。
     *
     * 用矢量路径而不是位图:任何密度下都清晰,也不必新增资源文件。
     * 不引用 appcompat 的 `abc_ic_ab_back_material` —— 那是库内部资源,
     * 依赖升级可能消失。
     */
    private fun makeBackArrow(): android.graphics.drawable.Drawable {
        val size = dp(24f).toInt()
        val path = android.graphics.Path().apply {
            moveTo(dp(15f), dp(4f))
            lineTo(dp(7f), dp(12f))
            lineTo(dp(15f), dp(20f))
        }
        val stroke = android.graphics.Paint().apply {
            isAntiAlias = true
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = dp(2f)
            strokeCap = android.graphics.Paint.Cap.ROUND
            strokeJoin = android.graphics.Paint.Join.ROUND
            color = 0xFF333333.toInt()
        }
        return object : android.graphics.drawable.Drawable() {
            override fun draw(canvas: android.graphics.Canvas) {
                canvas.save()
                canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
                canvas.drawPath(path, stroke)
                canvas.restore()
            }

            override fun setAlpha(alpha: Int) {
                stroke.alpha = alpha
            }

            override fun setColorFilter(cf: android.graphics.ColorFilter?) {
                stroke.colorFilter = cf
            }

            @Suppress("OVERRIDE_DEPRECATION")
            override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
        }.apply { setBounds(0, 0, size, size) }
    }

    private fun dp(v: Float): Float = v * resources.displayMetrics.density

    private fun toast(msg: String) {
        android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val TAG = "LayoutHelper"

        /** 输入:布局文本。与旧 Lua 实现保持同名,调用方无需改。 */
        const val EXTRA_LAYOUT_CONTENT = "layout_content"

        /** 输入:当前文件路径(用于解析相对资源)。 */
        const val EXTRA_LUA_PATH = "luapath"

        /** 输入:是否允许三方控件。 */
        const val EXTRA_THIRD_PARTY = "third_party_widget_support"

        /** 输出:编辑后的布局文本。 */
        const val EXTRA_LAYOUT_RESULT = "layout_result"
    }
}
