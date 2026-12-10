package io.gox.idea

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.psi.PsiManager
import io.gox.idea.lang.GoxFileType
import io.gox.idea.lang.GoxLanguage

/**
 * 验证插件的扩展点接线正确——这是"装上去没反应"类问题最容易发生的地方。
 *
 * 覆盖：
 *  - .gx 文件类型注册（FileTypeManager 能识别 .gx → GoX）
 *  - GoX 语言标识已注册到 IntelliJ
 *  - 官方内置 LSP 模块（com.intellij.modules.lsp）的 optional 依赖与 serverSupportProvider 接线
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

    fun `test built-in lsp module dependency and provider declared`() {
        // 纯 XML 检查：验证官方 LSP 模块的接线，无需启动 IDE 或 LSP
        fun read(name: String): String =
            javaClass.classLoader.getResourceAsStream("META-INF/$name")
                ?.bufferedReader()?.readText()
                ?: throw AssertionError("$name not found on test classpath")

        val plugin = read("plugin.xml")
        val lsp = read("lsp.xml")

        assertTrue("plugin.xml 必须以 optional 方式依赖官方 LSP 模块",
            plugin.contains("optional=\"true\"") && plugin.contains("com.intellij.modules.lsp"))
        assertTrue("必须提供 config-file 指向 lsp.xml",
            plugin.contains("config-file=\"lsp.xml\""))
        assertTrue("不得再依赖 LSP4IJ",
            !plugin.contains("com.redhat.devtools.lsp4ij"))
        assertTrue("lsp.xml 必须注册 serverSupportProvider 扩展点",
            lsp.contains("platform.lsp.serverSupportProvider"))
        assertTrue("必须注册 GoxLspServerSupportProvider 实现",
            lsp.contains("io.gox.idea.lsp.GoxLspServerSupportProvider"))
    }

    /**
     * 回归：未配置 gxserver（默认）时，.gx 文件必须仍能建出 PSI 视图。
     *
     * 曾经的 bug：GxFileViewProviderFactory.decline() 用 `null as FileViewProvider`
     * 返回 null，而该扩展点是 @NotNull——Kotlin 转型抛 NPE，导致每个 .gx 文件建树
     * 失败、从项目树消失、LSP 服务器永不启动。修复后 decline 返回平台默认
     * SingleRootFileViewProvider（lexer-only 降级树），此处断言建树成功且非空。
     */
    fun `test gx file gets view provider without gxserver`() {
        val vfile = myFixture.addFileToProject("decline.gx", "package main\n").virtualFile
        assertNotNull(vfile)

        // FindViewProvider 会走 GxFileViewProviderFactory；gxserver 未配置时必须
        // 返回非空默认 Provider，不得抛 NPE。
        val provider = PsiManager.getInstance(project).findViewProvider(vfile)
        assertNotNull("未配置 gxserver 时 .gx 必须有非空 FileViewProvider", provider)
        assertNotNull("必须能拿到 PSI 根", provider!!.getPsi(io.gox.idea.lang.GoxLanguage.INSTANCE))
    }
}
