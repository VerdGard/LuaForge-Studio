package com.luaforge.studio.uibuilder

import android.content.Context
import android.util.Log
import android.view.View
import dalvik.system.DexClassLoader
import dalvik.system.PathClassLoader
import java.io.File

/**
 * 控件类解析:把布局里写的类名(短名或全限定名)变成真实 [Class]。
 *
 * ## 它解决什么问题
 *
 * 原实现靠 `classes.lua` 里**手写 123 个类名** + `importClass` 逐个绑定。
 * 这份清单必须与 APK 里实际存在的类一一对应,可它不会自动更新:
 *
 * - 依赖升级把某个控件改了包名或删掉 → 布局助手一用就崩;
 * - 新增控件忘了同步 → 列表里根本没有;
 * - 清单里有、运行时没有的类,`bindClass` 直接抛异常,整个助手起不来。
 *
 * 这就是"已删除的控件或不支持的控件"的来源。本类把它换成**按需解析 +
 * 可用性校验**:
 *
 * 1. 短名通过常见包前缀表查找(命中率高,不依赖清单);
 * 2. 全限定名直接 `Class.forName`;
 * 3. 解析失败**不再抛异常**,而是返回 null 并记录 —— 调用方跳过该控件,
 *    并可以在界面上说明原因。
 *
 * ## 为什么不维护一份完整清单
 *
 * 清单必然滞后于依赖。前缀表 + 反射查找把"有哪些控件"变成运行时事实,
 * 而不是编译期的臆测。
 */
class WidgetClassResolver(private val context: Context) {

    /** 解析结果缓存:同一个类名在一次会话里会被反复请求。 */
    private val cache = HashMap<String, Class<*>?>()

    /** 短名查找时依次尝试的包前缀。 */
    private val prefixes = listOf(
        "android.widget.",
        "android.view.",
        "android.webkit.",
        "androidx.appcompat.widget.",
        "androidx.recyclerview.widget.",
        "androidx.coordinatorlayout.widget.",
        "androidx.viewpager.widget.",
        "androidx.viewpager2.widget.",
        "androidx.cardview.widget.",
        "androidx.constraintlayout.widget.",
        "androidx.drawerlayout.widget.",
        "androidx.swiperefreshlayout.widget.",
        "androidx.core.widget.",
        "androidx.fragment.app.",
        "androidx.preference.",
        "com.google.android.material.button.",
        "com.google.android.material.card.",
        "com.google.android.material.textfield.",
        "com.google.android.material.textview.",
        "com.google.android.material.chip.",
        "com.google.android.material.bottomnavigation.",
        "com.google.android.material.navigation.",
        "com.google.android.material.tabs.",
        "com.google.android.material.progressindicator.",
        "com.google.android.material.switchmaterial.",
        "com.google.android.material.materialswitch.",
        "com.google.android.material.slider.",
        "com.google.android.material.floatingactionbutton.",
        "com.google.android.material.appbar.",
        "com.google.android.material.dialog.",
        "com.google.android.material.",
        "com.androlua.",
        "com.luaforge.studio.widget.",
        "com.luaforge.studio.widget.textfield.",
        "com.luaforge.studio.ui.components."
    )

    /**
     * 解析控件类。
     *
     * @return 可用的 [View] 子类;解析不到或不是 View 时返回 null
     */
    fun resolve(className: String): Class<*>? {
        val key = className.trim()
        if (key.isEmpty()) return null
        if (cache.containsKey(key)) return cache[key]

        val resolved = doResolve(key)
        cache[key] = resolved
        return resolved
    }

    private fun doResolve(name: String): Class<*>? {
        // 全限定名:直接找
        val direct = tryLoad(name)
        if (direct != null) return ensureView(direct, name)

        // 短名:遍历前缀
        for (prefix in prefixes) {
            val c = tryLoad(prefix + name) ?: continue
            return ensureView(c, prefix + name)
        }

        // 项目自带的三方 dex(用户 libs/ 目录)
        val fromDex = tryLoadFromProjectDex(name)
        if (fromDex != null) return ensureView(fromDex, name)

        Log.w(TAG, "无法解析控件类: $name")
        return null
    }

    private fun tryLoad(fqcn: String): Class<*>? = try {
        Class.forName(fqcn, false, context.classLoader)
    } catch (e: Throwable) {
        null
    }

    /**
     * 从项目 `libs/` 下的 dex/jar 里找控件类。
     *
     * 用户自定义控件常以 dex 形式随项目分发;布局助手要能预览它们。
     */
    private fun tryLoadFromProjectDex(name: String): Class<*>? {
        val libsDir = File(context.filesDir, "libs")
        if (!libsDir.isDirectory) return null

        val files = libsDir.listFiles { f ->
            f.isFile && (f.name.endsWith(".dex", true) || f.name.endsWith(".jar", true))
        } ?: return null

        for (f in files) {
            try {
                val loader = DexClassLoader(
                    f.absolutePath,
                    context.codeCacheDir.absolutePath,
                    null,
                    context.classLoader
                )
                return Class.forName(name, false, loader)
            } catch (e: Throwable) {
                // 这个 dex 里没有,继续下一个
            }
        }
        return null
    }

    private fun ensureView(cls: Class<*>, label: String): Class<*>? {
        if (!View::class.java.isAssignableFrom(cls)) {
            Log.w(TAG, "$label 不是 View 子类,已跳过")
            return null
        }
        return cls
    }

    /**
     * 判断某个类名当前是否可用(供"添加控件"列表过滤)。
     *
     * 布局助手的控件清单应该只列**真实存在且能实例化**的控件 ——
     * 这正是原硬编码清单做不到的事。
     */
    fun isAvailable(className: String): Boolean = resolve(className) != null

    private companion object {
        const val TAG = "WidgetClassResolver"
    }
}
