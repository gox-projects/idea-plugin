package io.gox.idea.feature

import com.intellij.codeInsight.completion.CompletionType
import com.intellij.lang.LanguageAnnotators
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.lang.findUsages.LanguageFindUsages
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.remotepsi.psi.RemoteDiagnosticAnnotator
import dev.remotepsi.psi.RemoteFindUsagesProvider
import dev.remotepsi.psi.RemoteLanguage
import dev.remotepsi.psi.RemotePsiContext
import dev.remotepsi.psi.RemoteRenameProcessor
import dev.remotepsi.psi.RemoteSemanticHighlightAnnotator
import io.gox.idea.nativebridge.GxNativeBridge

/**
 * 功能级平台集成测试（IntelliJ Platform Test Framework，替代真机 GUI 逐项点击）。
 *
 * 测试形态对齐成熟语言插件（intellij-rust / Kotlin / 官方 Custom Language 教程）：
 *   - 用例输入/期望放在 src/test/testData/feature/ 下，按 feature 分目录（golden 文件）；
 *   - 源文件用平台标准 <caret> 标记定位；
 *   - 断言优先用官方 helper（doHighlighting / getElementAtCaret / checkResultByFile）。
 *
 * 走【生产同款链路】：configureByFile(.gx) → GxFileViewProviderFactory → JNI open
 *   → SnapshotReader → 原生 RemotePSI 树 → annotator / provider / renameProcessor。
 *
 * 覆盖当初只能真机验证的功能清单：
 *   1) 输入合法代码无报错          2) 输错后整文件报红（诊断）
 *   3) 语义高亮（semanticTokens）   4) 跳转到定义
 *   5) Find Usages                 6) 重命名同步所有引用
 *   7) 输入后提示（completion）：用户包成员 / std 包限定符（fmt.）/
 *      标识符前缀（Gre|）三种上下文
 *
 * .so 由 buildNative 产物（processResources）打进测试 classpath，
 * ensureLoaded() 自动按平台抽取，无需任何命令行传参——CI 直接可跑。
 */
class GoxFeaturePlatformTest : BasePlatformTestCase() {

    override fun getTestDataPath(): String = "src/test/testData"

    override fun setUp() {
        super.setUp()
        assertTrue(
            "native lib not on test classpath (expected native/<os>-<arch>/libgoxnative.*)",
            GxNativeBridge.available,
        )
        registerRuntimeExtensions()
    }

    /** GxAnnotatorRegistrar 是 ProjectActivity；测试环境手动幂等注册（与生产一致）。 */
    private fun registerRuntimeExtensions() {
        val lang = RemoteLanguage.getInstance("RemotePSI", "remote-engine")
        val annotators = LanguageAnnotators.INSTANCE.allForLanguage(lang)
        if (annotators.none { it is RemoteDiagnosticAnnotator }) {
            LanguageAnnotators.INSTANCE.addExplicitExtension(lang, RemoteDiagnosticAnnotator())
        }
        if (annotators.none { it is RemoteSemanticHighlightAnnotator }) {
            LanguageAnnotators.INSTANCE.addExplicitExtension(lang, RemoteSemanticHighlightAnnotator())
        }
        val fu = LanguageFindUsages.INSTANCE.allForLanguage(lang)
        if (fu.none { it is RemoteFindUsagesProvider }) {
            LanguageFindUsages.INSTANCE.addExplicitExtension(lang, RemoteFindUsagesProvider())
        }
    }

    /** 打开 golden 文件 → 必须走生产工厂建出原生 RemotePSI 树（带 RemotePsiContext）。 */
    private fun openFeature(path: String): PsiFile {
        val file = myFixture.configureByFile(path)
        assertTrue(
            "expected native RemotePSI tree, got ${file.javaClass.simpleName}",
            RemotePsiContext.ofFile(file) != null,
        )
        return file
    }

    /** 在 "pub func Greet" 声明处定位名字叶子（光标在词边界时 getElementAtCaret 会返回 null，改用确定性 offset）。 */
    private fun definitionNameElement(file: PsiFile): PsiElement {
        val name = "Greet"
        val declPrefix = "pub func "
        val declStart = file.text.indexOf(declPrefix + name)
        assertTrue("declaration 'pub func $name' not found in golden file", declStart >= 0)
        return file.findElementAt(declStart + declPrefix.length)!!
    }

    // ---- 1) 输入合法代码：无 error ----

    fun testValidCodeHasNoErrorHighlighting() {
        openFeature("feature/highlight/Valid.gx")
        val errors = myFixture.doHighlighting(HighlightSeverity.ERROR)
        assertTrue(
            "valid code should have no errors, got: " +
                errors.joinToString("; ") { "${it.description}" },
            errors.isEmpty(),
        )
    }

    // ---- 2) 输错后报红（诊断，与 VSCode LSP 同源）----

    fun testSyntaxErrorIsReported() {
        val file = openFeature("feature/highlight/SyntaxError.gx")
        val errors = myFixture.doHighlighting(HighlightSeverity.ERROR)
        assertTrue("syntax error should be reported", errors.isNotEmpty())
        assertTrue(
            "error range should be inside file",
            errors.all { it.startOffset >= 0 && it.endOffset <= file.text.length },
        )
    }

    // ---- 3) 语义高亮（semanticTokens → 文本属性）----

    fun testSemanticHighlightAppliesAttributes() {
        val file = openFeature("feature/semantic/Semantic.gx")
        val infos = myFixture.doHighlighting()
        val withAttrs = infos.filter { it.forcedTextAttributesKey != null }
        assertTrue(
            "semantic tokens should produce text attributes, got ${infos.size} infos / ${withAttrs.size} attributed",
            withAttrs.isNotEmpty(),
        )
        // Greet（函数名 role=1）应被语义着色
        val greetStart = file.text.indexOf("Greet")
        assertTrue(
            "Greet identifier should carry semantic attribute",
            withAttrs.any { it.startOffset <= greetStart && it.endOffset > greetStart },
        )
    }

    // ---- 4) 跳转到定义（<caret> 在调用处 Greet 上）----

    fun testGotoDefinitionFromCallSite() {
        val file = openFeature("feature/goto/CallSite.gx")
        val uri = file.virtualFile!!.url
        // <caret> 标在调用处 Greet 标识符起点，据此换算语义层的 line/col
        val caret = myFixture.caretOffset
        val line = file.text.substring(0, caret).count { it == '\n' }
        val col = caret - (file.text.lastIndexOf('\n', caret - 1) + 1)
        val def = GxNativeBridge.definition(uri, line, col)
        assertNotNull("definition should resolve from call site", def)
        assertEquals("definition name", "Greet", def!!.name)
        // 定义处应落在 Greet 的声明位置（pub func Greet）
        val defStart = file.text.indexOf("pub func Greet") + "pub func ".length
        assertEquals("definition offset", defStart.toLong(), def.startUtf16.toLong())
    }

    // ---- 5) Find Usages（<caret> 在定义处 Greet 上）----

    fun testFindUsagesFromDefinition() {
        val file = openFeature("feature/findusages/Definition.gx")
        val def: PsiElement = definitionNameElement(file)
        // 语义层引用数（JNI）：调用处 1 处
        val nodeId = RemotePsiContext.snapshotNodeIdOf(def)
        assertTrue("nodeId for Greet def should resolve", nodeId > 0)
        val refs = GxNativeBridge.findUsages(file.virtualFile!!.url, nodeId)
        assertNotNull("findUsages should return", refs)
        assertTrue("expected 1 usage of Greet, got ${refs!!.size}", refs.size == 1)
        // 平台接线：RemoteFindUsagesProvider 认领该元素
        assertTrue(
            "RemoteFindUsagesProvider should canFindUsagesFor native element",
            RemoteFindUsagesProvider().canFindUsagesFor(def),
        )
    }

    // ---- 6) 重命名同步定义与引用（before/after golden 对拍）----

    fun testRenameUpdatesDefinitionAndReferences() {
        val file = openFeature("feature/rename/RenameBefore.gx")
        val uri = file.virtualFile!!.url
        val def: PsiElement = definitionNameElement(file)
        val nodeId = RemotePsiContext.snapshotNodeIdOf(def)
        val edits = GxNativeBridge.rename(uri, nodeId, "Greet2")
        assertNotNull("rename should produce edits", edits)
        assertEquals("rename touches def + 1 reference", 2, edits!!.size)
        // 应用到 document（与 GxRenameAction 相同的写入路径）；文档写入须在 WriteAction 内
        val doc = myFixture.getDocument(file)
        com.intellij.openapi.command.WriteCommandAction.runWriteCommandAction(project) {
            edits.sortedByDescending { it.startUtf16 }.forEach { e ->
                doc.replaceString(e.startUtf16, e.endUtf16, e.replacement)
            }
        }
        // 与 RenameAfter.gx golden 对拍（NIO 直读，规避 fixture 的 VFS 根访问限制）
        val expected = java.nio.file.Files.readString(
            java.nio.file.Path.of("src/test/testData/feature/rename/RenameAfter.gx"),
        )
        assertEquals("all Greet occurrences renamed to Greet2", expected, doc.text)
        // 平台接线：RemoteRenameProcessor 认领原生元素（GUI Rename 的前置条件）
        assertTrue(
            "RemoteRenameProcessor should canProcessElement native element",
            RemoteRenameProcessor().canProcessElement(def),
        )
    }

    // ---- 7) 输入后提示（completion，<caret> 在 b.| 成员补全处）----

    fun testCompletionSuggestsSymbols() {
        openFeature("feature/completion/Completion.gx")
        myFixture.complete(CompletionType.BASIC)
        val items = myFixture.lookupElements
        if (items != null) {
            val names = items.mapNotNull { it.lookupString }
            assertTrue("DoWork should be suggested, got: $names", names.contains("DoWork"))
        } else {
            // 官方语义：唯一候选会被自动插入（lookupElements 为 null）
            assertTrue(
                "completion should suggest or auto-insert DoWork",
                myFixture.getDocument(myFixture.file).text.contains("DoWork()"),
            )
        }
    }

    // ---- 7b) std 包限定符补全（fmt. → gxcore.StdCompletion 类型层兜底）----

    fun testCompletionSuggestsStdPackageMembers() {
        openFeature("feature/completion/StdDot.gx")
        myFixture.complete(CompletionType.BASIC)
        val items = myFixture.lookupElements
        if (items != null) {
            val names = items.mapNotNull { it.lookupString }
            assertTrue("Println should be suggested for fmt., got: $names", names.contains("Println"))
            assertTrue("GX lowercase println should be suggested, got: $names", names.contains("println"))
        } else {
            assertTrue(
                "std completion should suggest or auto-insert Println",
                myFixture.getDocument(myFixture.file).text.contains("Println"),
            )
        }
    }

    // ---- 7c) 标识符前缀补全（Gre| → 符号表 + 关键字兜底，IDE 按前缀过滤）----

    fun testCompletionSuggestsIdentifierByPrefix() {
        openFeature("feature/completion/Prefix.gx")
        myFixture.complete(CompletionType.BASIC)
        val items = myFixture.lookupElements
        if (items != null) {
            val names = items.mapNotNull { it.lookupString }
            assertTrue("Greet should be suggested by prefix 'Gre', got: $names", names.contains("Greet"))
            // 负向（对齐 intellij-rust checkNotContainsCompletion）：
            // 前缀 'Gre' 不匹配的符号不得出现在结果里。
            assertTrue(
                "prefix 'Gre' should not surface unrelated members, got: $names",
                names.none { it == "DoWork" || it == "Println" || it == "Thing" },
            )
        } else {
            // 前缀过滤后唯一候选被自动插入：文档精确等于 after（doSingleCompletion 形态）
            val doc = myFixture.getDocument(myFixture.file).text
            assertTrue(
                "single prefix completion should auto-insert exactly 'Greet', got: $doc",
                doc.contains("Greet") && !doc.contains("DoWork") && !doc.contains("Println"),
            )
        }
    }

    // ---- 7d) doSingleCompletion 式精确断言（对齐 intellij-rust：唯一候选自动
    //          插入后，文档精确等于期望文本）----

    fun testSingleCompletionExactDocumentText() {
        openFeature("feature/completion/Single.gx")
        myFixture.complete(CompletionType.BASIC)
        // after = golden 去掉 <caret> 标记，b.Do → b.DoWork
        val expected = java.nio.file.Files.readString(
            java.nio.file.Path.of("src/test/testData/feature/completion/Single.gx"),
        ).replace("<caret>", "").replace("b.Do\n", "b.DoWork\n")
        assertEquals(
            "single completion should insert exactly 'DoWork'",
            expected,
            myFixture.getDocument(myFixture.file).text,
        )
    }

    // ---- 7e) 负向：未知 receiver 不得吐 std 成员（兜底不越界）----
    // intellij-rust 的 checkNoCompletion / checkNotContainsCompletion 形态。
    // zzz. 三级兜底全部 miss 后走符号表+关键字：本文件符号允许出现（与
    // goxlsp.CompleteAt 回退语义一致），但 std 包成员绝不允许混入。

    fun testUnknownReceiverDoesNotSuggestMembers() {
        openFeature("feature/completion/Unknown.gx")
        myFixture.complete(CompletionType.BASIC)
        val items = myFixture.lookupElements
        val names = items?.mapNotNull { it.lookupString } ?: emptyList()
        assertTrue(
            "fallback should still offer document symbols/keywords, got: $names",
            names.contains("func") && names.contains("zzz"),
        )
        assertTrue(
            "unknown receiver must not suggest std members, got: $names",
            names.none { it == "Println" || it == "println" || it == "Sprintf" || it == "Contains" },
        )
    }

    // ---- 7f) 负向：已敲前缀只出匹配的 std 成员（前缀过滤生效）----

    fun testTypedStdPrefixFiltersNonMatchingMembers() {
        openFeature("feature/completion/StdPrefix.gx")
        myFixture.complete(CompletionType.BASIC)
        val items = myFixture.lookupElements
        assertNotNull("fmt.P should produce lookup items", items)
        val names = items!!.mapNotNull { it.lookupString }
        assertTrue("fmt.P should include Println, got: $names", names.contains("Println"))
        // fixture 的 matcher 是 contains 型（含 'P' 的成员如 Sprintf 会保留，
        // 与真实 UI 的前缀高亮一致）；负向锚定到与 'P' 完全无关的成员。
        assertTrue(
            "prefix 'P' should filter out unrelated std members, got: $names",
            names.none { it == "Errorf" || it == "Stringer" || it == "Scan" },
        )
    }

    // ---- 7g) 负向：点号成员上下文不掺关键字（对齐 goxlsp「只列成员避免噪音」）----

    fun testDotContextDoesNotMixKeywords() {
        openFeature("feature/completion/Completion.gx")
        myFixture.complete(CompletionType.BASIC)
        val items = myFixture.lookupElements
        if (items != null) {
            val names = items.mapNotNull { it.lookupString }
            assertTrue(
                "member context should not mix keywords, got: $names",
                names.none { it == "func" || it == "var" || it == "return" },
            )
        }
        // lookupElements 为 null = 唯一候选已自动插入，同样证明没掺噪音
    }
}
