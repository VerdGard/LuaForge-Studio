package com.luaforge.studio.uibuilder

import android.view.View

/**
 * 布局编辑会话:保存布局树、渲染结果与当前选中项。
 *
 * ## 为什么要单独一层
 *
 * 原 Lua 实现把这三样东西分散在全局变量里(`layout_main`、`curr`、`currView`、
 * `chids`),任何一处改动都要**整棵重新渲染**再重新绑定选中态。这带来两个问题:
 *
 * 1. 卡顿:每次改一个属性都重建全部 View,并重新测量布局;
 * 2. 状态丢失:展开/滚动位置在重建后回到原点。
 *
 * 这里把状态收进一个对象,渲染与选中态解耦之后:
 * - 属性改动可以只重新应用该属性(见 [applyToSelected]);
 * - 结构改动(增删控件)才重建,而且只在必要时;
 * - 选中态跟随节点而不是 View 实例,重建后仍能对应上。
 */
class LayoutSession(initial: LayoutNode) {

    /** 当前布局树。结构改动会替换它。 */
    var root: LayoutNode = initial
        private set

    /** 渲染出的 View 树根节点。 */
    var rootView: View? = null
        private set

    /** 节点 → 对应 View 的映射(用于选中高亮与定位)。 */
    private val nodeViews = LinkedHashMap<LayoutNode, View>()

    /** 布局里通过 `id = "xxx"` 声明的控件。 */
    val namedViews = LinkedHashMap<String, View>()

    /** 当前选中的节点;null 表示未选中(选中根容器)。 */
    var selected: LayoutNode? = null
        private set

    /// ---- 结构操作 ----

    /** 用新的根节点替换整棵树(渲染后调用 [attachViews])。 */
    fun replaceRoot(newRoot: LayoutNode) {
        root = newRoot
        selected = null
    }

    /** 渲染完成后登记 节点↔View 映射。 */
    fun attachViews(rootView: View?, mapping: Map<LayoutNode, View>, named: Map<String, View>) {
        this.rootView = rootView
        nodeViews.clear()
        nodeViews.putAll(mapping)
        namedViews.clear()
        namedViews.putAll(named)
    }

    fun viewOf(node: LayoutNode): View? = nodeViews[node]

    /**
     * 反向查找:View → 节点。
     *
     * 命中测试拿到的是 View,而编辑操作要的是节点(树是不可变的,View 会随
     * 重建失效,节点才是稳定的身份)。这里线性扫描 —— 布局只有几十个节点,
     * 每次点击一次查找,代价可以忽略。
     */
    fun nodeViewsReverse(view: View): LayoutNode? {
        for ((node, v) in nodeViews) {
            if (v === view) return node
        }
        return null
    }

    fun select(node: LayoutNode?) {
        selected = node
    }

    /**
     * 找到节点的父节点。
     *
     * 布局树是不可变的,所以"父控件"要靠遍历查找 —— 原实现用
     * `currView.Parent.Tag` 反查,依赖 View 树,重建后就失效了。
     */
    fun parentOf(target: LayoutNode, from: LayoutNode = root): Pair<LayoutNode, List<LayoutNode>>? {
        for (child in from.children) {
            if (child === target) return from to from.children
            parentOf(target, child)?.let { return it }
        }
        return null
    }

    /**
     * 删除节点。
     *
     * @return 是否删除成功(根节点不可删)
     */
    fun remove(target: LayoutNode): Boolean {
        val (parent, siblings) = parentOf(target) ?: return false
        val newChildren = siblings.filter { it !== target }
        root = replaceChildren(root, parent, newChildren)
        if (selected === target) selected = null
        return true
    }

    /** 在父节点的子列表末尾追加一个节点。 */
    fun addChild(parent: LayoutNode, child: LayoutNode): LayoutNode {
        val newChildren = parent.children + child
        root = replaceChildren(root, parent, newChildren)
        return root
    }

    /**
     * 修改某个节点的某个属性。
     *
     * 树是不可变的,所以要重建从根到该节点的一条路径。属性数量有限、
     * 树也只有几十个节点,这个开销远小于重建 View。
     */
    fun setAttribute(target: LayoutNode, key: String, value: Any?) {
        val newAttrs = LinkedHashMap(target.attributes)
        if (value == null) newAttrs.remove(key) else newAttrs[key] = value
        root = replaceNode(root, target, target.copy(attributes = newAttrs))
        if (selected === target) {
            selected = findNode(root, key, value) ?: selected
        }
    }

    /** 读取被选中节点的属性。 */
    fun attributeOf(node: LayoutNode, key: String): Any? = node.attributes[key]

    /// ---- 不可变树辅助 ----

    private fun replaceChildren(
        node: LayoutNode,
        target: LayoutNode,
        newChildren: List<LayoutNode>
    ): LayoutNode {
        if (node === target) return node.copy(children = newChildren)
        val newKids = node.children.map { replaceChildren(it, target, newChildren) }
        return if (newKids == node.children) node else node.copy(children = newKids)
    }

    private fun replaceNode(node: LayoutNode, target: LayoutNode, replacement: LayoutNode): LayoutNode {
        if (node === target) return replacement
        val newKids = node.children.map { replaceNode(it, target, replacement) }
        return if (newKids == node.children) node else node.copy(children = newKids)
    }

    /** 属性改动后重新定位节点(树重建导致引用失效)。 */
    private fun findNode(node: LayoutNode, key: String, value: Any?): LayoutNode? {
        if (node.attributes[key] == value) return node
        for (c in node.children) findNode(c, key, value)?.let { return it }
        return null
    }
}
