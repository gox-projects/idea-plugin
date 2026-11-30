package io.gox.idea

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.gox.idea.lang.GoxFileType
import io.gox.idea.lang.GoxLanguage

/**
 * 验证插件的扩展点接线正确——这是"装上去没反应"类问题最容易发生的地方。
 *
 * 覆盖：
 *  - .gx 文件类型注册（FileTypeManager 能识别 .gx → GoX）
 *  - GoX 语言标识已注册到 IntelliJ
 *  - LSP4IJ 的 server / languageMapping 扩展点在 plugin.xml 中声明
 */
class GoxRegistrationTest : BasePlatformTestCase() {

    fun `test gx file type registered`() {
        val ft = GoxFileType.INSTANCE
        assertEquals("GoX", ft.name)
        assertEquals("gx", ft.defaultExtension)
        assertEquals("GoX source file", ft.description)
    }

    fun `test language registered with display name`() {
        val lang = GoxLanguage.INSTANCE
        assertEquals("GoX", lang.displayName)
        assertTrue("LSP languageId 大小写敏感", lang.isCaseSensitive)
    }

    fun `test file type manager recognizes gx extension`() {
        val ft = com.intellij.openapi.fileTypes.FileTypeManager.getInstance()
            .getFileTypeByFileName("main.gx")
        assertEquals(GoxFileType.INSTANCE, ft)
    }

    fun `test lsp4ij server and language mapping declared`() {
        // 从 classpath 读 plugin.xml，验证 LSP4IJ 扩展点声明（纯 XML 检查，无需启动 LSP）
        val xml: String = javaClass.classLoader.getResourceAsStream("META-INF/plugin.xml")
            ?.bufferedReader()?.readText()
            ?: throw AssertionError("plugin.xml not found on test classpath")

        assertTrue("plugin.xml 必须依赖 LSP4IJ",
            xml.contains("com.redhat.devtools.lsp4ij"))
        assertTrue("必须声明 gox-lsp server 扩展点",
            xml.contains("<server") && xml.contains("gox-lsp") && xml.contains("GoxLanguageServerFactory"))
        assertTrue("必须把 GoX 语言映射到 gox-lsp",
            xml.contains("languageMapping") && xml.contains("language=\"GoX\"") && xml.contains("serverId=\"gox-lsp\""))
        assertTrue("languageId 必须为 gx（与 gox-lsp 协议一致）",
            xml.contains("languageId=\"gx\""))
        assertTrue("sinceBuild 必须为 251（只支持 2025.1+）",
            xml.contains("since-build=\"251\""))
    }
}
