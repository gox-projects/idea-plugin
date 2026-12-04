package io.gox.idea

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 插件扩展点接线的纯 JUnit 验收（不需要启动 IDE）：
 * “插件装上了但没高亮/没图标”几乎都是 plugin.xml 漏注册。
 * GoxRegistrationTest 是平台级版本（CI 跑），这里保证本地也能一键验。
 */
class GoxExtensionPointSpecTest {

    @Test
    fun `file type and syntax highlighter are registered`() {
        val plugin = readXml("META-INF/plugin.xml")
        assertTrue("必须注册 .gx 文件类型", plugin.contains("extensions=\"gx\""))
        assertTrue("必须注册 GoxFileType", plugin.contains("io.gox.idea.lang.GoxFileType"))
        assertTrue("必须注册 syntaxHighlighterFactory", plugin.contains("lang.syntaxHighlighterFactory"))
        assertTrue(
            "必须注册 GoxSyntaxHighlighterFactory",
            plugin.contains("io.gox.idea.lang.GoxSyntaxHighlighterFactory")
        )
    }

    @Test
    fun `built-in lsp module wiring is intact`() {
        val plugin = readXml("META-INF/plugin.xml")
        val lsp = readXml("META-INF/lsp.xml")
        assertTrue("必须 optional 依赖官方 LSP 模块", plugin.contains("com.intellij.modules.lsp"))
        assertTrue("必须提供 lsp.xml", plugin.contains("config-file=\"lsp.xml\""))
        assertFalse("不得回退到 LSP4IJ", plugin.contains("lsp4ij"))
        assertTrue("必须注册 serverSupportProvider", lsp.contains("platform.lsp.serverSupportProvider"))
        assertTrue("必须注册 GoxLspServerSupportProvider", lsp.contains("io.gox.idea.lsp.GoxLspServerSupportProvider"))
    }

    private fun readXml(name: String): String =
        javaClass.classLoader.getResourceAsStream(name)?.bufferedReader()?.readText()
            ?: throw AssertionError("缺少资源: $name")
}
