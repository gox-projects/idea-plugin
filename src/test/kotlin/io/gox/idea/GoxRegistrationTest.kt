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

    fun `test no lsp client wiring and diagnostic annotator registered`() {
        // 纯 XML 检查：IDEA 侧的语义全部走 PSI/JNI，不得再外接 gox-lsp（那是 VSCode 前端）。
        val plugin = javaClass.classLoader.getResourceAsStream("META-INF/plugin.xml")
            ?.bufferedReader()?.readText()
            ?: throw AssertionError("plugin.xml not found on test classpath")

        assertFalse("不得依赖官方 LSP 模块", plugin.contains("com.intellij.modules.lsp"))
        assertFalse("不得有 lsp.xml config-file", plugin.contains("config-file=\"lsp.xml\""))
        assertFalse("不得依赖 LSP4IJ", plugin.contains("lsp4ij"))
        assertFalse("不得残留 gox-lsp 客户端接线", plugin.contains("GoxLspServerSupportProvider"))
        assertTrue("必须注册 JNI 诊断 annotator",
            plugin.contains("io.gox.idea.framework.GxAnnotatorRegistrar"))
    }

    fun `test documentation target providers use correct platform namespace`() {
        // 回归：DocumentationTargetProvider EP 定义在 defaultExtensionNs="com.intellij.platform.backend"
        // 下、短名 documentation.targetProvider。此前误写在 com.intellij 块内用完整名作元素名，
        // 描述符加载期无法解析 → provider 从不实例化 → hover/Ctrl+Q 无提示（GUI 实测发现）。
        val plugin = javaClass.classLoader.getResourceAsStream("META-INF/plugin.xml")
            ?.bufferedReader()?.readText()
            ?: throw AssertionError("plugin.xml not found on test classpath")

        assertTrue("必须用 com.intellij.platform.backend 命名空间注册 documentation.targetProvider",
            plugin.contains("<extensions defaultExtensionNs=\"com.intellij.platform.backend\">"))
        assertTrue("必须注册 GxFileDocumentationTargetProvider 为 documentation.targetProvider",
            plugin.contains("documentation.targetProvider implementation=\"dev.remotepsi.psi.GxFileDocumentationTargetProvider\""))
        assertTrue("必须注册 GxDocumentationTargetProvider 为 psiTargetProvider",
            plugin.contains("documentation.psiTargetProvider implementation=\"dev.remotepsi.psi.GxDocumentationTargetProvider\""))
    }

    fun `test gx external format processor registered`() {
        val plugin = javaClass.classLoader.getResourceAsStream("META-INF/plugin.xml")
            ?.bufferedReader()?.readText()
            ?: throw AssertionError("plugin.xml not found on test classpath")
        assertTrue("必须注册 GX 格式化器（externalFormatProcessor，零语言依赖）",
            plugin.contains("externalFormatProcessor implementation=\"io.gox.idea.format.GxExternalFormatProcessor\""))
    }

    fun `test spellchecker support registered for both languages`() {
        val plugin = javaClass.classLoader.getResourceAsStream("META-INF/plugin.xml")
            ?.bufferedReader()?.readText()
            ?: throw AssertionError("plugin.xml not found on test classpath")
        // 拼写检查必须双语言注册：GoX 降级树 + RemotePSI 原生树，两条 PSI 路径都要接住。
        // 注意不断言 "/>" 结尾：intellij 平台插件 patchPluginXml 会规范化自闭合标签。
        assertTrue("必须为 GoX 注册 spellchecker.support",
            plugin.contains("<spellchecker.support language=\"GoX\" implementationClass=\"io.gox.idea.spell.GxSpellcheckingStrategy\""))
        assertTrue("必须为 RemotePSI 注册 spellchecker.support",
            plugin.contains("<spellchecker.support language=\"RemotePSI\" implementationClass=\"io.gox.idea.spell.GxSpellcheckingStrategy\""))
        // 标识符检查的语言专属词兜底词典 + 项目词典生成入口
        assertTrue("必须注册捆绑词典 provider（标识符检查的语言词兜底）",
            plugin.contains("spellchecker.bundledDictionaryProvider implementation=\"io.gox.idea.spell.GxBundledDictionaryProvider\""))
        assertTrue("必须注册词典生成 action",
            plugin.contains("io.gox.generateDictionaries") && plugin.contains("GxSpellCheckerGenerateDictionariesAction"))
    }

    fun `test new ide enhancements registered`() {
        val plugin = javaClass.classLoader.getResourceAsStream("META-INF/plugin.xml")
            ?.bufferedReader()?.readText()
            ?: throw AssertionError("plugin.xml not found on test classpath")
        // 类型 hints（字面量推断）双语言注册
        for (lang in listOf("GoX", "RemotePSI")) {
            assertTrue("必须为 $lang 注册 GxTypeHintsProvider",
                plugin.contains("<codeInsight.inlayHints language=\"$lang\" implementationClass=\"io.gox.idea.hints.GxTypeHintsProvider\""))
            assertTrue("必须为 $lang 注册 GxMethodChainHintsProvider",
                plugin.contains("<codeInsight.inlayHints language=\"$lang\" implementationClass=\"io.gox.idea.hints.GxMethodChainHintsProvider\""))
        }
        // 4 个新意图全部注册（className 是 @Tag 子元素，嵌套注册形态）
        for (cls in listOf(
            "GxTogglePubIntention", "GxLetToVarIntention", "GxVarToLetIntention", "GxRemoveUnusedImportIntention",
            "GxFlipArgumentsIntention", "GxSortImportsIntention",
        )) {
            assertTrue("必须注册意图 $cls", plugin.contains("<className>io.gox.idea.intention.$cls</className>"))
        }
        // 关键字/内置类型补全双语言注册（降级树唯一候选来源 + 原生树补内置类型）
        for (lang in listOf("GoX", "RemotePSI")) {
            assertTrue("必须为 $lang 注册关键字补全 contributor",
                plugin.contains("<completion.contributor language=\"$lang\" implementationClass=\"io.gox.idea.lang.GoxKeywordCompletionContributor\""))
        }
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

        // FindViewProvider 会走 GxFileViewProviderFactory；必须返回非空 Provider，不得抛 NPE。
        // .gx 可能建出 JNI 原生树（RemotePSI）或降级 lexer 树（GoX），故用 provider 自身的
        // 语言取 PSI 根，两种路径都断言非空。
        val provider = PsiManager.getInstance(project).findViewProvider(vfile)
        assertNotNull(".gx 必须有非空 FileViewProvider", provider)
        // .gx 可能建出原生树（RemotePSI）或降级 lexer 树（GoX）；遍历 provider 声明的
        // 所有语言取 PSI 根，任一非空即可，仍断言"必须有 PSI 根"。
        val psiRoot = provider!!.languages.firstNotNullOfOrNull { provider.getPsi(it) }
        assertNotNull("必须能拿到 PSI 根", psiRoot)
    }
}
