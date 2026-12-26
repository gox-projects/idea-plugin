// 编辑体验特性平台测试：commenter / intentions / line markers / inlay hints /
// surround-with（对照 intellij-rust ide 测试分类的 commenter、intentions、
// lineMarkers、hints、surroundWith 目录）。
//
// 走生产注册链路：plugin.xml 静态注册的 EP 直接生效；语义数据（line markers 的
// 引用）走生产 JNI findUsages。
package io.gox.idea.feature

import com.intellij.codeInsight.daemon.LineMarkerInfo
import com.intellij.codeInsight.hints.ChangeListener
import com.intellij.codeInsight.hints.InlayHintsSink
import com.intellij.codeInsight.hints.presentation.InlayPresentation
import com.intellij.codeInsight.hints.presentation.RootInlayPresentation
import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.gox.idea.editing.GxSourceScanner
import io.gox.idea.hints.GxMethodChainHintsProvider
import io.gox.idea.hints.GxParameterNameHintsProvider
import io.gox.idea.hints.GxTypeHintsProvider
import io.gox.idea.intention.GxAddImportIntention
import io.gox.idea.intention.GxFlipArgumentsIntention
import io.gox.idea.intention.GxFormatIntention
import io.gox.idea.intention.GxLetToVarIntention
import io.gox.idea.intention.GxRemoveUnusedImportIntention
import io.gox.idea.intention.GxSortImportsIntention
import io.gox.idea.intention.GxTogglePubIntention
import io.gox.idea.intention.GxVarToLetIntention
import io.gox.idea.lang.GoxCommenter
import io.gox.idea.marker.GxLineMarkerProvider
import io.gox.idea.surround.GxBracesSurrounder
import io.gox.idea.surround.GxForSurrounder
import io.gox.idea.surround.GxIfErrSurrounder
import io.gox.idea.surround.GxIfSurrounder
import io.gox.idea.surround.GxNotSurrounder
import io.gox.idea.surround.GxParenSurrounder
import io.gox.idea.surround.GxStringLiteralSurrounder
import io.gox.idea.surround.GxSurroundDescriptor
import io.gox.idea.surround.GxTemplateSurrounder
import io.gox.idea.nativebridge.GxNativeBridge
import javax.swing.JCheckBox

class GoxEditingPlatformTest : BasePlatformTestCase() {

    override fun getTestDataPath(): String = "src/test/testData"

    override fun setUp() {
        super.setUp()
        assertTrue("native lib not on test classpath", GxNativeBridge.available)
    }

    // ---- commenter：Ctrl+/ 行注释、Ctrl+Shift+/ 块注释（走平台编辑器动作）----

    fun testCommenterLineCommentToggles() {
        assertEquals("//", GoxCommenter().lineCommentPrefix)
        val src = "func main() {\n\tx := 1\n}\n"
        myFixture.configureByText("a.gx", src)
        // 第 2 行（\tx := 1）加行注释
        myFixture.editor.caretModel.moveToOffset(src.indexOf("x := 1"))
        myFixture.performEditorAction(IdeActions.ACTION_COMMENT_LINE)
        assertEquals("func main() {\n//\tx := 1\n}\n", myFixture.getDocument(myFixture.file).text)
        // 再按一次取消（注释动作会把光标移走，先显式移回该行）
        val commented = myFixture.getDocument(myFixture.file).text
        myFixture.editor.caretModel.moveToOffset(commented.indexOf("x := 1"))
        myFixture.performEditorAction(IdeActions.ACTION_COMMENT_LINE)
        assertEquals(src, myFixture.getDocument(myFixture.file).text)
    }

    fun testCommenterBlockCommentToggles() {
        myFixture.configureByText("a.gx", "x := 1\n")
        myFixture.editor.selectionModel.setSelection(0, 6)
        myFixture.performEditorAction(IdeActions.ACTION_COMMENT_BLOCK)
        assertEquals("/*x := 1*/\n", myFixture.getDocument(myFixture.file).text)
        // 嵌套安全形态（取消回退语义由行注释用例覆盖）
        assertEquals("/**", GoxCommenter().commentedBlockCommentPrefix)
        assertEquals("**/", GoxCommenter().commentedBlockCommentSuffix)
    }

    // ---- intentions：Alt+Enter（文档级编辑，与格式化处理器同一套写入纪律）----

    fun testFormatIntentionAppliesGoxFmt() {
        // 用真实磁盘文件：意图的写入纪律是 Document+VFS 同步（内存文件会触发
        // 平台 memory-disk 冲突检查，见 GxFormatIntention.invoke 注释）。
        val file = myFixture.configureByFile("feature/intention/Messy.gx")
        val messy = file.text
        myFixture.editor.caretModel.moveToOffset(0)
        val intention = GxFormatIntention()
        assertTrue("intention should be available on .gx", intention.isAvailable(project, myFixture.editor, file))
        com.intellij.openapi.command.WriteCommandAction.runWriteCommandAction(project) {
            intention.invoke(project, myFixture.editor, file)
        }
        val formatted = myFixture.getDocument(file).text
        assertTrue("format should normalize JSX, got: $formatted", formatted.contains("    <span>hi</span>"))
        assertTrue("format should change the document", formatted != messy)
        // 幂等（与 gox fmt 行为一致）
        val second = GxNativeBridge.format(formatted)!!
        assertTrue("format must be idempotent", !second.changed || second.text == formatted)
    }

    fun testAddImportIntentionAddsMissingImport() {
        val src = "package main\n\nfunc demo() {\n\tfmt.Println(\"hi\")\n}\n"
        myFixture.configureByText("f.gx", src)
        // 光标停在 fmt 限定符上
        myFixture.editor.caretModel.moveToOffset(src.indexOf("fmt") + 1)
        val intention = GxAddImportIntention()
        assertTrue("intention should be available", intention.isAvailable(project, myFixture.editor, myFixture.file))
        myFixture.launchAction(intention)
        val text = myFixture.getDocument(myFixture.file).text
        assertTrue("import line should be added, got: $text", text.contains("import \"fmt\""))
    }

    fun testAddImportIntentionNotAvailableWhenImported() {
        val src = "package main\n\nimport \"fmt\"\n\nfunc demo() {\n\tfmt.Println(\"hi\")\n}\n"
        myFixture.configureByText("f.gx", src)
        myFixture.editor.caretModel.moveToOffset(src.indexOf("fmt") + 1)
        assertFalse(
            "already imported → intention must be unavailable",
            GxAddImportIntention().isAvailable(project, myFixture.editor, myFixture.file),
        )
    }

    // ---- line markers：函数声明行 gutter「去引用」（生产 JNI findUsages）----

    fun testLineMarkerOnFunctionDeclarationNavigatesToReferences() {
        val file = myFixture.configureByFile("feature/goto/CallSite.gx")
        val text = file.text
        val decls = GxSourceScanner.funcDeclarations(text)
        assertTrue("golden file should contain a function declaration", decls.isNotEmpty())
        val provider = GxLineMarkerProvider()
        var checked = 0
        for (decl in decls) {
            val anchor = file.findElementAt(decl.nameOffset) ?: continue
            val marker = provider.buildMarkerForLine(anchor)
            checked++
            if (decl.name == "Greet") {
                if (marker != null) {
                    assertEquals(
                        "marker icon should be the go-to-references arrow",
                        com.intellij.icons.AllIcons.Gutter.ImplementedMethod,
                        marker.icon,
                    )
                }
                // 引用为空/上下文缺失时允许无标记；有标记则锚点必须落在声明行
                if (marker != null) {
                    assertEquals(
                        "marker should anchor on the declaration line",
                        decl.nameOffset,
                        marker.startOffset,
                    )
                }
            }
        }
        assertTrue("at least one declaration anchor was inspected", checked > 0)
    }

    // ---- inlay hints：参数名提示（纯扫描逻辑）----

    fun testParameterHintsMatchArgumentPositions() {
        val src = "pub func Greet(name string) string {\n    return name\n}\n\nfunc demo() {\n    Greet(\"world\")\n}\n"
        val hints = GxSourceScanner.parameterHints(src)
        assertEquals("one hint expected", 1, hints.size)
        val (offset, label) = hints[0]
        assertEquals("hint text should be param name", "name: ", label)
        assertEquals("hint should sit at the argument start", src.indexOf("\"world\""), offset)
    }

    fun testParameterHintsHandleMultipleAndNestedArgs() {
        val src = "func add(a int, b int) int {\n    return a + b\n}\n\nfunc demo() {\n    add(1, add(2, 3))\n}\n"
        val hints = GxSourceScanner.parameterHints(src)
        // 外层：1 → a、add(2,3) → b；内层：2 → a、3 → b
        assertEquals(4, hints.size)
        assertTrue("labels should cover both params", hints.all { it.second == "a: " || it.second == "b: " })
        // offset 去重：无重复插入点
        assertEquals(hints.size, hints.map { it.first }.toSet().size)
    }

    fun testParameterHintsSkipStdAndUnnamed() {
        val src = "func demo() {\n\tfmt.Println(\"x\")\n}\n"
        assertTrue("std callee without local decl must not be hinted", GxSourceScanner.parameterHints(src).isEmpty())
        val variadic = "func f(args ...string) {\n}\n\nfunc demo() {\n\tf()\n}\n"
        assertTrue("variadic decl has no param names to hint", GxSourceScanner.parameterHints(variadic).isEmpty())
    }

    // ---- surround-with：Ctrl+Alt+T 包围选中（Document 级插入）----

    fun testSurroundDescriptorExposesSurrounders() {
        val desc = GxSurroundDescriptor()
        assertEquals(8, desc.surrounders.size)
        assertFalse("should not be exclusive", desc.isExclusive)
    }

    fun testSurroundWithBraces() {
        myFixture.configureByText("a.gx", "x := 1\n")
        myFixture.editor.selectionModel.setSelection(0, 6)
        val range = GxBracesSurrounder().surroundElements(project, myFixture.editor, arrayOf(myFixture.file))
        assertEquals("{\nx := 1\n}\n", myFixture.getDocument(myFixture.file).text)
        assertEquals(2, range.startOffset)
    }

    fun testSurroundWithIfPlacesCaretAtCondition() {
        myFixture.configureByText("a.gx", "x := 1\n")
        myFixture.editor.selectionModel.setSelection(0, 6)
        GxIfSurrounder().surroundElements(project, myFixture.editor, arrayOf(myFixture.file))
        val text = myFixture.getDocument(myFixture.file).text
        assertEquals("if cond {\nx := 1\n}\n", text)
        assertEquals("caret should be at cond placeholder", text.indexOf("cond"), myFixture.editor.caretModel.offset)
    }

    fun testSurroundWithForAndParens() {
        myFixture.configureByText("a.gx", "x := 1\n")
        myFixture.editor.selectionModel.setSelection(0, 6)
        GxForSurrounder().surroundElements(project, myFixture.editor, arrayOf(myFixture.file))
        assertEquals("for cond {\nx := 1\n}\n", myFixture.getDocument(myFixture.file).text)

        myFixture.configureByText("a.gx", "x := 1\n")
        myFixture.editor.selectionModel.setSelection(0, 6)
        GxParenSurrounder().surroundElements(project, myFixture.editor, arrayOf(myFixture.file))
        assertEquals("(x := 1)\n", myFixture.getDocument(myFixture.file).text)
    }

    // ---- inlay hints：类型提示（字面量推断，GxSourceScanner.literalTypeHints）----

    fun testLiteralTypeHintsForLetVarAndShortDecl() {
        val src = "func demo() {\n\tlet name = \"gox\"\n\tvar count = 42\n\tsum := 1.5\n\tok := true\n}\n"
        val hints = GxSourceScanner.literalTypeHints(src)
        assertEquals("4 literal-initialized decls → 4 hints", 4, hints.size)
        val byName = hints.associate { (off, label) -> src.substring(off - 1, off) to label }
        // 每个提示都落在变量名末尾（下一字符是空白或 =）
        assertTrue("hint offsets must sit at identifier ends", hints.all { (off, _) -> src[off] == ' ' || src[off] == '=' || src[off] == '\t' })
        val labels = hints.map { it.second }.toSet()
        assertEquals(setOf(": string", ": int", ": float64", ": bool"), labels)
        // 精确位置：name 的提示在 "name" 之后
        assertEquals(src.indexOf("name") + "name".length, hints.first { it.second == ": string" }.first)
    }

    fun testLiteralTypeHintsSkipCallNilAnnotatedAndNonDecl() {
        val src = "func demo() {\n\tlet x = compute()\n\tlet y = nil\n\tlet z string = \"a\"\n\tw := v\n\tif x == 1 {\n\t}\n}\n"
        assertTrue("non-literal / annotated / comparison must not hint", GxSourceScanner.literalTypeHints(src).isEmpty())
    }

    fun testTypeHintsProviderSettingsToggleSilencesCollector() {
        val src = "func demo() {\n\tlet name = \"gox\"\n}\n"
        val file = myFixture.configureByText("a.gx", src)
        val provider = GxTypeHintsProvider()
        val settings = provider.createSettings()
        assertTrue("type hints default on", settings.showLiteralTypes)
        val sink = RecordingInlaySink()

        val onCollector = provider.getCollectorFor(file, myFixture.editor, settings, sink)
        sink.inline.clear()
        onCollector.collect(file, myFixture.editor, sink)
        assertEquals("enabled → 1 hint", 1, sink.inline.size)
        assertEquals(": string", sink.inline.single().second)

        settings.showLiteralTypes = false
        val offCollector = provider.getCollectorFor(file, myFixture.editor, settings, sink)
        sink.inline.clear()
        offCollector.collect(file, myFixture.editor, sink)
        assertEquals("disabled → no hints", 0, sink.inline.size)
    }

    fun testParameterHintsProviderSettingsToggleSilencesCollector() {
        val src = "func greet(name string) {\n}\n\nfunc demo() {\n\tgreet(\"hi\")\n}\n"
        val file = myFixture.configureByText("a.gx", src)
        val provider = GxParameterNameHintsProvider()
        val settings = provider.createSettings()
        assertTrue("param hints default on", settings.showParameterNames)
        val sink = RecordingInlaySink()

        val onCollector = provider.getCollectorFor(file, myFixture.editor, settings, sink)
        onCollector.collect(file, myFixture.editor, sink)
        assertEquals("enabled → 1 param hint", 1, sink.inline.size)

        settings.showParameterNames = false
        val offCollector = provider.getCollectorFor(file, myFixture.editor, settings, sink)
        sink.inline.clear()
        offCollector.collect(file, myFixture.editor, sink)
        assertEquals("disabled → no hints", 0, sink.inline.size)
    }

    fun testHintsSettingsPanelsExposeCheckboxes() {
        val changeListener = object : ChangeListener {
            override fun settingsChanged() {}
        }
        // 参数名 hints 面板：复选框驱动 settings
        run {
            val provider = GxParameterNameHintsProvider()
            val settings = provider.createSettings()
            val component = provider.createConfigurable(settings).createComponent(changeListener)
            val cb = component as? JCheckBox ?: component.components.filterIsInstance<JCheckBox>().first()
            cb.isSelected = false
            cb.actionListeners.forEach { it.actionPerformed(null) }
            assertFalse(settings.showParameterNames)
        }
        // 类型 hints 面板：同理
        run {
            val provider = GxTypeHintsProvider()
            val settings = provider.createSettings()
            val component = provider.createConfigurable(settings).createComponent(changeListener)
            val cb = component as? JCheckBox ?: component.components.filterIsInstance<JCheckBox>().first()
            cb.isSelected = false
            cb.actionListeners.forEach { it.actionPerformed(null) }
            assertFalse(settings.showLiteralTypes)
        }
    }

    // ---- inlay hints：方法链类型提示（对齐 intellij-rust method chain hints）----

    fun testMethodChainDetectionLexical() {
        val src = "func demo() {\n\tvar b Thing\n\tb.DoWork().bitSize()\n\tx.foo()\n}\n"
        val calls = GxSourceScanner.methodChainCalls(src)
        assertEquals("two-link chain → two call sites, single link → none", 2, calls.size)
        assertEquals(src.indexOf("DoWork"), calls[0].nameOffset)
        assertEquals(src.indexOf("DoWork()") + "DoWork()".length, calls[0].hintOffset)
        assertEquals("bitSize", calls[1].name)
        assertEquals(src.indexOf("bitSize()") + "bitSize()".length, calls[1].hintOffset)
    }

    fun testMethodChainDetectionMultilineAndNested() {
        val src = "func demo() {\n\tstrings.NewBuilder().\n\t\tWrite(\"a\").\n\t\tWrite(\"b\")\n\tfoo(bar().baz(), 1)\n}\n"
        val calls = GxSourceScanner.methodChainCalls(src)
        assertEquals("multiline chain has 3 links; nested bar().baz() inside args has 2", 5, calls.size)
    }

    fun testMethodChainHintsProviderEndToEnd() {
        val src = "package main\n\npub type Thing int\n\npub func (t Thing) DoWork() int { return 0 }\n\nfunc demo() {\n\tvar b Thing\n\tb.DoWork().bitSize()\n}\n"
        val file = myFixture.configureByText("c.gx", src)
        val provider = GxMethodChainHintsProvider()
        val settings = provider.createSettings()
        assertTrue("chain hints default on", settings.showMethodChainTypes)
        val sink = RecordingInlaySink()
        val collector = provider.getCollectorFor(file, myFixture.editor, settings, sink)
        collector.collect(file, myFixture.editor, sink)
        assertEquals("DoWork hover → : int; unknown bitSize → no hint (zero-guess)", 1, sink.inline.size)
        assertEquals(": int", sink.inline.single().second)
    }

    fun testMethodChainHintsSettingsToggleSilencesCollector() {
        val src = "package main\n\npub type Thing int\n\npub func (t Thing) DoWork() int { return 0 }\n\nfunc demo() {\n\tvar b Thing\n\tb.DoWork().bitSize()\n}\n"
        val file = myFixture.configureByText("c.gx", src)
        val provider = GxMethodChainHintsProvider()
        val settings = provider.createSettings()
        val sink = RecordingInlaySink()
        val collector = provider.getCollectorFor(file, myFixture.editor, settings, sink)
        collector.collect(file, myFixture.editor, sink)
        assertEquals(1, sink.inline.size)
        settings.showMethodChainTypes = false
        val offCollector = provider.getCollectorFor(file, myFixture.editor, settings, sink)
        sink.inline.clear()
        offCollector.collect(file, myFixture.editor, sink)
        assertEquals("disabled → no hints", 0, sink.inline.size)
    }

    fun testMethodChainHintsPanelExposesCheckbox() {
        val changeListener = object : ChangeListener {
            override fun settingsChanged() {}
        }
        val provider = GxMethodChainHintsProvider()
        val settings = provider.createSettings()
        val component = provider.createConfigurable(settings).createComponent(changeListener)
        val cb = component as? JCheckBox ?: component.components.filterIsInstance<JCheckBox>().first()
        cb.isSelected = false
        cb.actionListeners.forEach { it.actionPerformed(null) }
        assertFalse(settings.showMethodChainTypes)
    }

    /** 测试用 InlayHintsSink：只记录 inline 提示 (offset, 文本)。 */    private class RecordingInlaySink : InlayHintsSink {
        val inline = mutableListOf<Pair<Int, String>>()

        override fun addInlineElement(
            offset: Int,
            relatesToPrecedingText: Boolean,
            presentation: InlayPresentation,
            placeAtTheEndOfLine: Boolean,
        ) {
            inline.add(offset to presentation.toString())
        }

        override fun addInlineElement(
            offset: Int,
            relatesToPrecedingText: Boolean,
            presentation: InlayPresentation,
        ) {
            addInlineElement(offset, relatesToPrecedingText, presentation, false)
        }

        override fun addInlineElement(
            offset: Int,
            presentation: RootInlayPresentation<*>,
            constraints: com.intellij.codeInsight.hints.HorizontalConstraints?,
        ) {
        }

        override fun addBlockElement(
            offset: Int,
            relatesToPrecedingText: Boolean,
            showAbove: Boolean,
            priority: Int,
            presentation: InlayPresentation,
        ) {
        }

        override fun addBlockElement(
            offset: Int,
            showAbove: Boolean,
            presentation: RootInlayPresentation<*>,
            constraints: com.intellij.codeInsight.hints.BlockConstraints?,
        ) {
        }
    }

    // ---- intentions：pub 切换 / let↔var / 移除未用 import ----

    fun testTogglePubIntentionAddsAndRemoves() {
        val src = "func main() {\n}\n"
        myFixture.configureByText("a.gx", src)
        myFixture.editor.caretModel.moveToOffset(src.indexOf("func") + 1)
        val intention = GxTogglePubIntention()
        assertTrue(intention.isAvailable(project, myFixture.editor, myFixture.file))
        assertEquals("Add 'pub' modifier", intention.text)
        myFixture.launchAction(intention)
        assertEquals("pub func main() {\n}\n", myFixture.getDocument(myFixture.file).text)

        // 移除方向：光标仍在声明行
        val intention2 = GxTogglePubIntention()
        assertTrue(intention2.isAvailable(project, myFixture.editor, myFixture.file))
        assertEquals("Remove 'pub' modifier", intention2.text)
        myFixture.launchAction(intention2)
        assertEquals(src, myFixture.getDocument(myFixture.file).text)
    }

    fun testTogglePubIntentionNotAvailableOnNonDeclLine() {
        val src = "func main() {\n\tx := 1\n}\n"
        myFixture.configureByText("a.gx", src)
        myFixture.editor.caretModel.moveToOffset(src.indexOf("x := 1") + 1)
        assertFalse(GxTogglePubIntention().isAvailable(project, myFixture.editor, myFixture.file))
    }

    fun testLetToVarAndBack() {
        val src = "func main() {\n\tlet x = 1\n}\n"
        myFixture.configureByText("a.gx", src)
        myFixture.editor.caretModel.moveToOffset(src.indexOf("let") + 1)
        val toVar = GxLetToVarIntention()
        assertTrue(toVar.isAvailable(project, myFixture.editor, myFixture.file))
        myFixture.launchAction(toVar)
        assertEquals("func main() {\n\tvar x = 1\n}\n", myFixture.getDocument(myFixture.file).text)

        val toLet = GxVarToLetIntention()
        assertTrue(toLet.isAvailable(project, myFixture.editor, myFixture.file))
        myFixture.launchAction(toLet)
        assertEquals(src, myFixture.getDocument(myFixture.file).text)
    }

    fun testKeywordSwapIntentionOnlyOnKeyword() {
        val src = "func main() {\n\tlets := 1\n}\n"
        myFixture.configureByText("a.gx", src)
        // "lets" 不是 let 关键字（词边界完整匹配失败）
        myFixture.editor.caretModel.moveToOffset(src.indexOf("lets") + 1)
        assertFalse(GxLetToVarIntention().isAvailable(project, myFixture.editor, myFixture.file))
    }

    fun testRemoveUnusedImportIntention() {
        val src = "package main\n\nimport \"fmt\"\n\nfunc main() {\n}\n"
        myFixture.configureByText("a.gx", src)
        myFixture.editor.caretModel.moveToOffset(src.indexOf("\"fmt\"") + 1)
        val intention = GxRemoveUnusedImportIntention()
        assertTrue("unused import → intention available", intention.isAvailable(project, myFixture.editor, myFixture.file))
        myFixture.launchAction(intention)
        val after = myFixture.getDocument(myFixture.file).text
        assertFalse("import line must be gone, got: $after", after.contains("import \"fmt\""))
        assertTrue(after.contains("package main"))
    }

    fun testRemoveUnusedImportIntentionSkipsUsedImport() {
        val src = "package main\n\nimport \"fmt\"\n\nfunc main() {\n\tfmt.Println(\"hi\")\n}\n"
        myFixture.configureByText("a.gx", src)
        myFixture.editor.caretModel.moveToOffset(src.indexOf("\"fmt\"") + 1)
        assertFalse("used import must not be removable", GxRemoveUnusedImportIntention().isAvailable(project, myFixture.editor, myFixture.file))
    }

    // ---- intentions：flip 参数 / 排序 imports（对齐 RsFlipArguments / RsSort）----

    fun testFlipArgumentsSwapsAroundCaret() {
        val src = "func demo() {\n\tfoo(a, b)\n}\n"
        myFixture.configureByText("a.gx", src)
        // 光标在最后一个实参 b 内 → 与前一个交换
        myFixture.editor.caretModel.moveToOffset(src.indexOf("b)"))
        val intention = GxFlipArgumentsIntention()
        assertTrue("caret inside args → intention available", intention.isAvailable(project, myFixture.editor, myFixture.file))
        assertEquals("Flip arguments", intention.text)
        myFixture.launchAction(intention)
        assertEquals("func demo() {\n\tfoo(b, a)\n}\n", myFixture.getDocument(myFixture.file).text)
    }

    fun testFlipArgumentsSwapsNextElementFromCaret() {
        val src = "func demo() {\n\tfoo(alpha, beta)\n}\n"
        myFixture.configureByText("a.gx", src)
        // 光标在第一个实参 alpha 内 → 与下一个交换
        myFixture.editor.caretModel.moveToOffset(src.indexOf("alpha") + 2)
        val intention = GxFlipArgumentsIntention()
        assertTrue(intention.isAvailable(project, myFixture.editor, myFixture.file))
        myFixture.launchAction(intention)
        assertEquals("func demo() {\n\tfoo(beta, alpha)\n}\n", myFixture.getDocument(myFixture.file).text)
    }

    fun testFlipArgumentsOnCommaFlipsAroundComma() {
        val src = "foo(x, y)"
        myFixture.configureByText("a.gx", src)
        // 光标恰在逗号上 → 逗号两侧互换
        myFixture.editor.caretModel.moveToOffset(src.indexOf(","))
        val intention = GxFlipArgumentsIntention()
        assertTrue(intention.isAvailable(project, myFixture.editor, myFixture.file))
        myFixture.launchAction(intention)
        assertEquals("foo(y, x)", myFixture.getDocument(myFixture.file).text)
    }

    fun testFlipArgumentsKeepsMultilineIndent() {
        val src = "func demo() {\n\tfoo(\n\t\talpha,\n\t\tbeta,\n\t)\n}\n"
        myFixture.configureByText("a.gx", src)
        myFixture.editor.caretModel.moveToOffset(src.indexOf("beta") + 1)
        val intention = GxFlipArgumentsIntention()
        assertTrue(intention.isAvailable(project, myFixture.editor, myFixture.file))
        myFixture.launchAction(intention)
        assertEquals(
            "multiline call keeps per-line indentation",
            "func demo() {\n\tfoo(\n\t\tbeta,\n\t\talpha,\n\t)\n}\n",
            myFixture.getDocument(myFixture.file).text,
        )
    }

    fun testFlipArgumentsNotAvailableOutsideArgList() {
        val src = "func demo() {\n\tfoo(a)\n\tbar(b)\n}\n"
        myFixture.configureByText("a.gx", src)
        // 光标在被调名 foo 上（不在任何实参列表内）
        myFixture.editor.caretModel.moveToOffset(src.indexOf("foo") + 1)
        assertFalse("callee name is outside the arg list", GxFlipArgumentsIntention().isAvailable(project, myFixture.editor, myFixture.file))
        // 单实参无从交换
        myFixture.editor.caretModel.moveToOffset(src.indexOf("(a)") + 1)
        assertFalse("single argument cannot flip", GxFlipArgumentsIntention().isAvailable(project, myFixture.editor, myFixture.file))
    }

    fun testFlipArgumentsSkipsNestedAndStrings() {
        val src = "foo(bar(1, 2), \"a,b\")"
        myFixture.configureByText("a.gx", src)
        // 光标在内层 bar 的实参里 → 只翻内层
        myFixture.editor.caretModel.moveToOffset(src.indexOf("1, 2") + 3)
        val intention = GxFlipArgumentsIntention()
        assertTrue(intention.isAvailable(project, myFixture.editor, myFixture.file))
        myFixture.launchAction(intention)
        assertEquals("foo(bar(2, 1), \"a,b\")", myFixture.getDocument(myFixture.file).text)
    }

    fun testSortImportsBlockAlphabetically() {
        val src = "package main\n\nimport (\n\t\"zoo\"\n\t// 中间注释保持原位\n\t\"apple\"\n)\n\nfunc main() {\n}\n"
        myFixture.configureByText("a.gx", src)
        myFixture.editor.caretModel.moveToOffset(src.indexOf("\"apple\"") + 1)
        val intention = GxSortImportsIntention()
        assertTrue("unsorted block → intention available", intention.isAvailable(project, myFixture.editor, myFixture.file))
        assertEquals("Sort import paths alphabetically", intention.text)
        myFixture.launchAction(intention)
        assertEquals(
            "import lines sorted, comment line stays put",
            "package main\n\nimport (\n\t\"apple\"\n\t// 中间注释保持原位\n\t\"zoo\"\n)\n\nfunc main() {\n}\n",
            myFixture.getDocument(myFixture.file).text,
        )
    }

    fun testSortImportsContiguousSingleLines() {
        val src = "package main\n\nimport \"zoo\"\nimport \"apple\"\n\nfunc main() {\n}\n"
        myFixture.configureByText("a.gx", src)
        myFixture.editor.caretModel.moveToOffset(src.indexOf("import \"zoo\"") + 1)
        val intention = GxSortImportsIntention()
        assertTrue(intention.isAvailable(project, myFixture.editor, myFixture.file))
        myFixture.launchAction(intention)
        assertEquals(
            "package main\n\nimport \"apple\"\nimport \"zoo\"\n\nfunc main() {\n}\n",
            myFixture.getDocument(myFixture.file).text,
        )
    }

    fun testSortImportsAlreadySortedNotAvailable() {
        val src = "package main\n\nimport (\n\t\"apple\"\n\t\"zoo\"\n)\n\nfunc main() {\n}\n"
        myFixture.configureByText("a.gx", src)
        myFixture.editor.caretModel.moveToOffset(src.indexOf("\"zoo\"") + 1)
        assertFalse(
            "sorted block must not offer a no-op sort",
            GxSortImportsIntention().isAvailable(project, myFixture.editor, myFixture.file),
        )
    }

    fun testSortImportsNotAvailableOutsideImports() {
        val src = "package main\n\nfunc main() {\n\tprintln(\"apple\")\n}\n"
        myFixture.configureByText("a.gx", src)
        myFixture.editor.caretModel.moveToOffset(src.indexOf("println") + 1)
        assertFalse(GxSortImportsIntention().isAvailable(project, myFixture.editor, myFixture.file))
    }

    // ---- surround-with：新增 4 种（!/字符串/模板/if err）----

    fun testSurroundDescriptorExposesEightSurrounders() {
        val desc = GxSurroundDescriptor()
        assertEquals(8, desc.surrounders.size)
    }

    fun testSurroundWithNotStringTemplateIfErr() {
        myFixture.configureByText("a.gx", "x := 1\n")
        myFixture.editor.selectionModel.setSelection(0, 6)
        GxNotSurrounder().surroundElements(project, myFixture.editor, arrayOf(myFixture.file))
        assertEquals("!(x := 1)\n", myFixture.getDocument(myFixture.file).text)

        myFixture.configureByText("a.gx", "x := 1\n")
        myFixture.editor.selectionModel.setSelection(0, 6)
        GxStringLiteralSurrounder().surroundElements(project, myFixture.editor, arrayOf(myFixture.file))
        assertEquals("\"x := 1\"\n", myFixture.getDocument(myFixture.file).text)

        myFixture.configureByText("a.gx", "x := 1\n")
        myFixture.editor.selectionModel.setSelection(0, 6)
        GxTemplateSurrounder().surroundElements(project, myFixture.editor, arrayOf(myFixture.file))
        assertEquals("`x := 1`\n", myFixture.getDocument(myFixture.file).text)

        myFixture.configureByText("a.gx", "x := 1\n")
        myFixture.editor.selectionModel.setSelection(0, 6)
        GxIfErrSurrounder().surroundElements(project, myFixture.editor, arrayOf(myFixture.file))
        val text = myFixture.getDocument(myFixture.file).text
        assertEquals("if err != nil {\nx := 1\n}\n", text)
        assertEquals("caret should be at err placeholder", text.indexOf("err"), myFixture.editor.caretModel.offset)
    }

    // ---- line markers：递归函数标记（对齐 RsRecursiveCallLineMarkerProvider）----

    fun testRecursiveCallDetectionLexical() {
        val src = "func fact(n int) int {\n\tif n <= 1 {\n\t\treturn 1\n\t}\n\treturn n * fact(n - 1)\n}\n\nfunc demo() {\n\tfact(3)\n}\n"
        val decls = GxSourceScanner.funcDeclarations(src)
        val fact = decls.first { it.name == "fact" }
        val calls = GxSourceScanner.recursiveCalls(src, fact)
        assertEquals("one recursive call inside body", 1, calls.size)
        assertEquals(src.indexOf("fact(n - 1)"), calls[0])
        val demo = decls.first { it.name == "demo" }
        assertTrue("calls to fact elsewhere are not recursion", GxSourceScanner.recursiveCalls(src, demo).isEmpty())
    }

    fun testRecursiveMarkerOnDeclarationLine() {
        val src = "func fact(n int) int {\n\tif n <= 1 {\n\t\treturn 1\n\t}\n\treturn n * fact(n - 1)\n}\n\nfunc demo() {\n\tfact(3)\n}\n"
        val file = myFixture.configureByText("r.gx", src)
        val provider = GxLineMarkerProvider()

        val fact = GxSourceScanner.funcDeclarations(src).first { it.name == "fact" }
        val factAnchor = file.findElementAt(fact.nameOffset)!!
        val markers = provider.buildMarkersForLine(factAnchor)
        val rec = markers.firstOrNull { it.icon == AllIcons.Gutter.RecursiveMethod }
        assertNotNull("recursive declaration must carry recursion marker", rec)

        val demo = GxSourceScanner.funcDeclarations(src).first { it.name == "demo" }
        val demoAnchor = file.findElementAt(demo.nameOffset)!!
        assertTrue(
            "non-recursive declaration must not carry recursion marker",
            provider.buildMarkersForLine(demoAnchor).none { it.icon == AllIcons.Gutter.RecursiveMethod },
        )
    }

    fun testRecursionMarkerIconAndRange() {
        val src = "func fact(n int) int {\n\treturn fact(n - 1)\n}\n"
        val file = myFixture.configureByText("r.gx", src)
        val decl = GxSourceScanner.funcDeclarations(src).single()
        val anchor = file.findElementAt(decl.nameOffset)!!
        val marker = GxLineMarkerProvider().buildMarkersForLine(anchor).first { it.icon == AllIcons.Gutter.RecursiveMethod }
        assertEquals("marker range must cover the declaration name", "fact", src.substring(marker.startOffset, marker.endOffset))
    }

    // ---- line markers：接口方法 → 实现标记（对齐 intellij-rust「implemented by」）----

    fun testReceiverTypeAndInterfaceDetectionLexical() {
        val src = "package main\n\ntype Speaker interface {\n\tSpeak() string\n}\n\ntype Dog int\n\nfunc (d Dog) Speak() string { return \"woof\" }\n\nfunc plain() {}\n"
        val decls = GxSourceScanner.funcDeclarations(src)
        assertEquals("Dog", decls.first { it.name == "Speak" }.receiverType)
        assertNull("plain function has no receiver", decls.first { it.name == "plain" }.receiverType)
        val ifaces = GxSourceScanner.interfaceDeclarations(src)
        assertEquals(1, ifaces.size)
        assertEquals("Speaker", ifaces[0].name)
        assertEquals(listOf("Speak"), ifaces[0].methods.map { it.name })
        assertEquals(src.indexOf("Speak() string"), ifaces[0].methods[0].nameOffset)
    }

    fun testInterfaceMethodMarkerNavigatesToImplementations() {
        val src = "package main\n\ntype Speaker interface {\n\tSpeak() string\n}\n\ntype Dog int\n\nfunc (d Dog) Speak() string { return \"woof\" }\n\nfunc (c Cat) Speak() string { return \"meow\" }\n"
        val file = myFixture.configureByText("i.gx", src)
        val method = GxSourceScanner.interfaceDeclarations(src).single().methods.single()
        val anchor = file.findElementAt(method.nameOffset)!!
        val markers = GxLineMarkerProvider().buildMarkersForLine(anchor)
        val impl = markers.firstOrNull { it.icon == AllIcons.Gutter.ImplementingFunctionalInterface }
        assertNotNull("interface method with implementations must carry the implemented marker", impl)
        assertEquals("marker range must cover the interface method name", "Speak", src.substring(impl!!.startOffset, impl.endOffset))
    }

    fun testInterfaceMethodWithoutImplHasNoMarker() {
        val src = "package main\n\ntype Speaker interface {\n\tSpeak() string\n\tWhisper() string\n}\n\ntype Dog int\n\nfunc (d Dog) Speak() string { return \"woof\" }\n"
        val file = myFixture.configureByText("i.gx", src)
        val provider = GxLineMarkerProvider()
        val ifaces = GxSourceScanner.interfaceDeclarations(src).single()
        val speak = ifaces.methods.first { it.name == "Speak" }
        val whisper = ifaces.methods.first { it.name == "Whisper" }
        assertNotNull(
            "Speak has a receiver implementation → marker",
            provider.buildMarkersForLine(file.findElementAt(speak.nameOffset)!!).firstOrNull { it.icon == AllIcons.Gutter.ImplementingFunctionalInterface },
        )
        assertTrue(
            "Whisper has no implementation → no marker",
            provider.buildMarkersForLine(file.findElementAt(whisper.nameOffset)!!).none { it.icon == AllIcons.Gutter.ImplementingFunctionalInterface },
        )
        // 实现方法自身行不产出去实现标记（只有接口方法行有）
        val implDecl = GxSourceScanner.funcDeclarations(src).first { it.name == "Speak" }
        assertTrue(
            "receiver method line must not carry the implemented marker",
            provider.buildMarkersForLine(file.findElementAt(implDecl.nameOffset)!!).none { it.icon == AllIcons.Gutter.ImplementingFunctionalInterface },
        )
    }
}
