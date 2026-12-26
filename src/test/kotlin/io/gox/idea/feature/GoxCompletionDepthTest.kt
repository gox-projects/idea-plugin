// 补全基础能力深度测试：对齐成熟插件的「打字即提示」体验。
//
// 端到端（原生树 fixture）：前缀过滤 + 内置类型提示（后端关键字表不含
// string/int 等，本插件的 GoxKeywordCompletionContributor 补齐）。
// 低噪声守卫（字符串/注释/点号）与降级树行为走纯函数单元测试（PsiFileFactory
// 强制 lexer-only GoX 树，避开 JNI 原生树接管——同 spellchecker 测试技巧）。
package io.gox.idea.feature

import com.intellij.codeInsight.completion.CompletionType
import com.intellij.psi.PsiFileFactory
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.gox.idea.lang.GoxFileType
import io.gox.idea.lang.GoxKeywordCompletionContributor

class GoxCompletionDepthTest : BasePlatformTestCase() {

    private fun completeAt(text: String, caretAfter: String): List<String> {
        myFixture.configureByText(GoxFileType.INSTANCE, text)
        val offset = text.indexOf(caretAfter) + caretAfter.length
        myFixture.editor.caretModel.moveToOffset(offset)
        myFixture.complete(CompletionType.BASIC)
        return myFixture.lookupElements?.mapNotNull { it.lookupString } ?: emptyList()
    }

    fun testTypingCompletionSuggestsBuiltinTypes() {
        // 打字即提示：st → string/struct（内置类型带 typeText）；func 前缀不符不出现
        val names = completeAt("func demo() {\n\tst\n}\n", "st")
        assertTrue("prefix st must suggest string, got: $names", names.contains("string"))
        assertTrue("prefix st must suggest struct, got: $names", names.contains("struct"))
        assertTrue("prefix st must not suggest func, got: $names", !names.contains("func"))
    }

    fun testTypingCompletionSuggestsIntAndBool() {
        val names = completeAt("func demo() {\n\tlet ok = tr\n}\n", "tr")
        assertTrue("prefix tr must suggest true constant, got: $names", names.contains("true"))
        val intNames = completeAt("func demo() {\n\tlet n = in\n}\n", "in")
        assertTrue("prefix in must suggest int builtin, got: $intNames", intNames.contains("int"))
    }

    // ---- 低噪声守卫：纯函数单元测试（降级树，无编辑器）----

    private fun suppressAt(text: String, caretAfter: String): Boolean {
        val file = PsiFileFactory.getInstance(project)
            .createFileFromText("fallback", GoxFileType.INSTANCE, text)
        val offset = text.indexOf(caretAfter) + caretAfter.length
        return GoxKeywordCompletionContributor().suppressContext(file, offset)
    }

    fun testGuardSuppressesInsideString() {
        assertTrue("string content must suppress keyword completion",
            suppressAt("func demo() {\n\tlet s = \"st\"\n}\n", "let s = \"st"))
    }

    fun testGuardSuppressesInsideComment() {
        assertTrue("comment content must suppress keyword completion",
            suppressAt("func demo() {\n\t// st\n}\n", "// st"))
        assertTrue("block comment must suppress keyword completion",
            suppressAt("/* st */\nfunc demo() {}\n", "/* st"))
    }

    fun testGuardSuppressesAtDotMemberPosition() {
        assertTrue("dot member position must suppress keyword completion",
            suppressAt("func demo() {\n\tfmt.Print\n}\n", "fmt."))
    }

    fun testGuardAllowsNormalIdentifierPosition() {
        assertFalse("normal identifier position must not be suppressed",
            suppressAt("func demo() {\n\tst\n}\n", "st"))
    }
}
