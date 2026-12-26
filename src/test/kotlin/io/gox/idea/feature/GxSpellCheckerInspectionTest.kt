package io.gox.idea.feature

import com.intellij.codeInsight.daemon.impl.HighlightInfo
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.psi.PsiFile
import com.intellij.spellchecker.inspections.SpellCheckingInspection
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.gox.idea.lang.GoxFileType

/**
 * 拼写检查 inspection 级测试（对齐 intellij-rust 的 RsSpellCheckerTest 形态）：
 * 跑真实的拼写 inspection（2026.2 的具体实现是 GrazieSpellCheckingInspection，
 * 继承平台的 SpellCheckingInspection），按 weak warning 高亮对拍——
 * 每个误报/放行都是「词典 + 策略 + tokenizer + splitter」全管线的端到端断言。
 *
 * 对齐 intellij-rust 的 9 个用例形态：注释/字符串/抑制开关/转义序列/标识符
 * camelCase 拆词/语言词不报/捆绑词典词不报/蛇形命名；另加 GX 特有的
 * 模板插值剔除与转义偏移精确映射。
 */
class GxSpellCheckerInspectionTest : BasePlatformTestCase() {

    private fun configure(text: String): PsiFile = myFixture.configureByText(GoxFileType.INSTANCE, text)

    private fun enableInspection(
        processComments: Boolean = true,
        processLiterals: Boolean = true,
        processCode: Boolean = true,
    ) {
        val inspection = com.intellij.grazie.spellcheck.GrazieSpellCheckingInspection()
        inspection.processComments = processComments
        inspection.processLiterals = processLiterals
        inspection.processCode = processCode
        myFixture.enableInspections(inspection)
    }

    /** 拼写误报的原文片段（severity 是平台专门的 TYPO，非 WEAK_WARNING）。 */
    private fun typos(): List<String> {
        val file = myFixture.file
        val typo = com.intellij.spellchecker.SpellCheckerSeveritiesProvider.TYPO
        return myFixture.doHighlighting()
            .filter { it.severity == typo }
            .map { file.text.substring(it.startOffset, it.endOffset) }
    }

    private fun assertTypos(vararg expected: String) {
        val actual = typos()
        assertEquals(
            "expected typos ${expected.toList()}, got $actual",
            expected.toList(), actual,
        )
    }

    // ---- 1) 注释与字符串 ----

    fun testCommentTypoFlagged() {
        configure("package main\n// Hello, Wodrl!\nfunc main() {}\n")
        enableInspection()
        assertTypos("Wodrl")
    }

    fun testStringLiteralTypoFlagged() {
        configure("package main\nfunc main() {\n\tlet s = \"Hello, Wodlr!\"\n}\n")
        enableInspection()
        assertTypos("Wodlr")
    }

    // ---- 2) 抑制开关（intellij-rust: processComments / processLiterals） ----

    fun testCommentsSuppressed() {
        configure("package main\n// Hello, Wodrl!\nfunc main() {}\n")
        enableInspection(processComments = false)
        assertTypos()
    }

    fun testStringLiteralsSuppressed() {
        configure("package main\nfunc main() {\n\tlet s = \"Hello, Wodlr!\"\n}\n")
        enableInspection(processLiterals = false)
        assertTypos()
    }

    fun testIdentifiersSuppressedViaProcessCode() {
        configure("package main\nfunc main() {\n\tlet getUserrName = 1\n}\n")
        enableInspection(processCode = false)
        assertTypos()
    }

    // ---- 3) 转义序列感知（intellij-rust: test string literals with escapes） ----

    fun testStringWithUnescapeAwareWord() {
        // \u006F = 'o'：报的词应是解码后的 Wodlr，而不是把转义体切碎
        configure("package main\nfunc main() {\n\tlet s = \"W\\u006Fdlr\"\n}\n")
        enableInspection()
        assertTypos("W\\u006Fdlr")
    }

    fun testEscapeDoesNotBreakFollowingWords() {
        // 转义之后的词不因偏移错位而漏报/错报
        configure("package main\nfunc main() {\n\tlet s = \"\\nHello Wodlr\"\n}\n")
        enableInspection()
        assertTypos("Wodlr")
    }

    // ---- 4) 模板插值剔除（GX 特有，Rust 没有此问题） ----

    fun testInterpolationCodeWordsNotFlagged() {
        // "qucik ${userrName}"：helo 是真 typo；userrName 在插值里是代码，必须不报
        configure("package main\nfunc main() {\n\tlet s = \"qucik ${'$'}{userrName}\"\n}\n")
        enableInspection()
        assertTypos("qucik")
    }

    fun testInterpolationStaticTypoFlagged() {
        // 插值前的静态段照常检查
        configure("package main\nfunc main() {\n\tlet s = \"qucik ${'$'}{userName}\"\n}\n")
        enableInspection()
        assertTypos("qucik")
    }

    // ---- 5) 标识符检查（对齐 intellij-rust 检查标识符） ----

    fun testIdentifierCamelCaseTypoFlagged() {
        // getUserrName → get / Userr / Name：只标 Userr
        configure("package main\nfunc main() {\n\tlet getUserrName = 1\n}\n")
        enableInspection()
        assertTypos("Userr")
    }

    fun testIdentifierSnakeCaseTypoFlagged() {
        // userr_name → userr / name：只标 userr
        configure("package main\nfunc main() {\n\tlet userr_name = 1\n}\n")
        enableInspection()
        assertTypos("userr")
    }

    fun testKeywordsAndBuiltinTypesNotFlagged() {
        configure("package main\npub func main() {\n\tlet m = map[string]int{}\n\tfor i := range m {}\n}\n")
        enableInspection()
        assertTypos()
    }

    // ---- 6) 捆绑词典（intellij-rust: do not highlight word from rust bundled dictionary） ----

    fun testWordsFromBundledDictionaryNotFlagged() {
        // fmt / sprintf / gxui 只在 gx.dic 里，不在英文词典——词典没接上必报
        configure("package main\nfunc main() {\n\tlet s = fmt.sprintf(\"gxui\")\n}\n")
        enableInspection()
        assertTypos()
    }

    fun testBundledDictionaryInsideIdentifiers() {
        // 拆词后的片段命中捆绑词典（gx / ui）也不报
        configure("package main\nfunc main() {\n\tlet gxUiWidget = 1\n}\n")
        enableInspection()
        assertTypos()
    }

    // ---- 7) 回归：词典 miss 时字符串里的生态词会被标——防词典静默失效 ----

    fun testUnknownWordStillFlagged() {
        configure("package main\nfunc main() {\n\tlet s = \"definitivelynotaword\"\n}\n")
        enableInspection()
        assertTypos("definitivelynotaword")
    }
}
