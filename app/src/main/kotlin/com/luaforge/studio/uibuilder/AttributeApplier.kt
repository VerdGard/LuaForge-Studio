package com.luaforge.studio.uibuilder

import android.content.Context
import android.view.View

/**
 * 把**单个**属性就地应用到已渲染的 View。
 *
 * ## 为什么需要这层薄封装
 *
 * 布局助手改一个属性时,原实现会 `loadlayout2` 整棵重建再 `showlayout`。
 * 那意味着几十个 View 全部重新构造、重新测量、重新布局 —— 用户每点一下
 * 属性面板就卡一下。
 *
 * 这里改为:改哪个属性就只设哪个属性。真正的属性解析与反射派发复用
 * [LayoutRenderer] 的既有实现(`applySingle`),不重复造一套规则 ——
 * 否则"预览时的一套规则"和"加载时的一套规则"迟早会漂移。
 */
class AttributeApplier(context: Context) {

    private val renderer = LayoutRenderer(context)

    /**
     * 应用一个属性。
     *
     * @param value 新值;传 null 表示删除该属性
     * @return 是否成功。失败时 [lastWarnings] 里有原因(通常是属性名写错)
     */
    fun apply(view: View, key: String, value: String?): Boolean {
        if (value == null) {
            // 删除属性:没有"unset"这种通用语义,只能先把 View 恢复到默认值。
            // 通用视图无法通用地重置,这里明确声明不支持,避免假装成功。
            lastWarnings = listOf("删除属性 $key 需要重新加载布局")
            return false
        }
        val ok = renderer.applySingle(view, key, value)
        lastWarnings = renderer.takeWarnings()
        return ok
    }

    /** 最近一次应用的告警(未知属性等),供界面提示。 */
    var lastWarnings: List<String> = emptyList()
        private set
}
