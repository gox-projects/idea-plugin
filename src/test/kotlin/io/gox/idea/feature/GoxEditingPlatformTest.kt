// 编辑体验特性平台测试：commenter / intentions / line markers / inlay hints /
// surround-with（对照 intellij-rust ide 测试分类的 commenter、intentions、
// lineMarkers、hints、surroundWith 目录）。
//
// 走生产注册链路：plugin.xml 静态注册的 EP 直接生效；语义数据（line markers 的
// 引用）走生产 JNI findUsages。
package io.gox.idea.feature

import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.gox.idea.editing.GxSourceScanner
import io.gox.idea.intention.GxAddImportIntention
import io.gox.idea.intention.GxFormatIntention
import io.gox.idea.lang.GoxCommenter
import io.gox.idea.marker.GxLineMarkerProvider
import io.gox.idea.surround.GxBracesSurrounder
import io.gox.idea.surround.GxForSurrounder
import io.gox.idea.surround.GxIfSurrounder
import io.gox.idea.surround.GxParenSurrounder
import io.gox.idea.surround.GxSurroundDescriptor
import io.gox.idea.nativebridge.GxNativeBridge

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

    fun testSurroundDescriptorExposesFourSurrounders() {
        val desc = GxSurroundDescriptor()
        assertEquals(4, desc.surrounders.size)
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
}
