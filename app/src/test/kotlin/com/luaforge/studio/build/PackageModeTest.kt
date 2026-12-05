package com.luaforge.studio.build

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [PackageMode] 与 [BuildType] 的解析与不变式。
 *
 * ## 测这两个枚举的理由
 *
 * 它们决定"产物里脚本长什么样"和"包是调试还是发布",而且都从
 * `settings.json` / SharedPreferences 的**字符串**反解:
 * `fromName()` 遇到脏值必须安全回退,否则一个手改过的配置就能让构建
 * 落到意外的模式上(最坏情况:以为加密了,实际打出了明文包)。
 */
class PackageModeTest {

    @Test
    fun `fromName 正常解析`() {
        assertEquals(PackageMode.PLAIN_ENC, PackageMode.fromName("PLAIN_ENC"))
        assertEquals(PackageMode.DEX, PackageMode.fromName("DEX"))
        assertEquals(PackageMode.SO, PackageMode.fromName("SO"))
    }

    @Test
    fun `fromName 对脏值回退到明文加密`() {
        // 回退目标是 PLAIN_ENC 而不是 null:它是"脚本仍是独立文件"的
        // 传统形态,行为最可预测。
        assertEquals(PackageMode.PLAIN_ENC, PackageMode.fromName(null))
        assertEquals(PackageMode.PLAIN_ENC, PackageMode.fromName(""))
        assertEquals(PackageMode.PLAIN_ENC, PackageMode.fromName("dex"))   // 大小写敏感
        assertEquals(PackageMode.PLAIN_ENC, PackageMode.fromName("nonsense"))
    }

    @Test
    fun `selectable 覆盖全部模式且顺序稳定`() {
        // 构建对话框按这个顺序渲染;顺序变了会让"上次选中的是第几个"错位
        assertEquals(PackageMode.entries.toList(), PackageMode.selectable)
    }

    @Test
    fun `artifactTag 非空且互不相同`() {
        // artifactTag 会进产物文件名,空或重复会导致文件互相覆盖
        val tags = PackageMode.entries.map { it.artifactTag }
        assertTrue(tags.all { it.isNotBlank() })
        assertEquals(tags.size, tags.toSet().size)
    }
}

/**
 * [BuildType] 的解析与加密/调试语义。
 */
class BuildTypeTest {

    @Test
    fun `fromName 正常解析`() {
        assertEquals(BuildType.PROJECT_DEFAULT, BuildType.fromName("PROJECT_DEFAULT"))
        assertEquals(BuildType.DEBUG, BuildType.fromName("DEBUG"))
        assertEquals(BuildType.RELEASE, BuildType.fromName("RELEASE"))
    }

    @Test
    fun `fromName 对脏值回退到跟随项目`() {
        assertEquals(BuildType.PROJECT_DEFAULT, BuildType.fromName(null))
        assertEquals(BuildType.PROJECT_DEFAULT, BuildType.fromName(""))
        assertEquals(BuildType.PROJECT_DEFAULT, BuildType.fromName("unknown"))
    }

    @Test
    fun `PROJECT_DEFAULT 不覆盖 debugmode`() {
        // null 表示"沿用 settings.json 的 debugmode";若为 true/false
        // 就会强行改写项目配置,这是跟随语义的关键区分。
        assertEquals(null, BuildType.PROJECT_DEFAULT.debugOverride)
        assertEquals(true, BuildType.DEBUG.debugOverride)
        assertEquals(false, BuildType.RELEASE.debugOverride)
    }

    @Test
    fun `Debug 与 Release 互斥`() {
        assertEquals(true, BuildType.DEBUG.debugOverride)
        assertEquals(false, BuildType.RELEASE.debugOverride)
    }

    @Test
    fun `artifactTag 非空且互不相同`() {
        val tags = BuildType.entries.map { it.artifactTag }
        assertTrue(tags.all { it.isNotBlank() })
        assertEquals(tags.size, tags.toSet().size)
    }

    @Test
    fun `selectable 覆盖全部类型`() {
        assertEquals(BuildType.entries.toList(), BuildType.selectable)
    }
}
