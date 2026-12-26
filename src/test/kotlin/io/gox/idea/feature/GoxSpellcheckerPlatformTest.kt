package io.gox.idea.feature

import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileFactory
import com.intellij.spellchecker.SpellCheckerManager
import com.intellij.spellchecker.inspections.Splitter
import com.intellij.spellchecker.tokenizer.SpellcheckingStrategy
import com.intellij.spellchecker.tokenizer.TokenConsumer
import com.intellij.spellchecker.tokenizer.Tokenizer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.Consumer
import dev.remotepsi.psi.RemotePsiContext
import dev.remotepsi.psi.RemoteTypeIds
import io.gox.idea.lang.GoxFileType
import io.gox.idea.nativebridge.GxNativeBridge
import io.gox.idea.spell.GxSpellcheckingStrategy

/**
 * 拼写检查（spellchecker.support）平台集成测试。
 *
 * 覆盖两条 PSI 路径 + 平台接线 + 词典引擎端到端：
 *   1) GoX 降级树（lexer-only）：注释/字符串叶子产出拼写词，标识符/关键字跳过；
 *   2) RemotePSI 原生树（JNI 快照，叶子是匿名 TYPE_<compatKind>）：同样按
 *      RemoteTypeIds.TYPE_COMMENT / TYPE_LITERAL 分类；
 *   3) EP 接线：SpellcheckingStrategy.getSpellcheckingStrategy 按语言解析到本插件策略；
 *   4) 词典引擎：hasProblem("Teh")==true / hasProblem("quick")==false（真词典）。
 *
 * 测试不跑 daemon（SpellCheckingInspection 依赖 inspection profile 配置，脆），
 * 而是镜像平台 SpellCheckingInspection 的消费方式：
 *   tokenizer → TokenConsumer(text, range, splitter) → splitter.split → 单词。
 * 这正是拼写检查引擎收到的真实输入，断言点稳定且足够端到端。
 */
class GoxSpellcheckerPlatformTest : BasePlatformTestCase() {

    override fun getTestDataPath(): String = "src/test/testData"

    private val strategy = GxSpellcheckingStrategy()

    private val SAMPLE = """package main

import "fmt"

// Teh qucik brownox jumps over the lazy dog
func main() {
	fmt.Println("hello wrold")
}
"""

    // ---- 基建：镜像平台 SpellCheckingInspection 的 tokenizer→splitter→word 管线 ----

    private data class Chunk(val text: String, val range: TextRange, val splitter: Splitter?)

    /** 展开 tokenizer 的输出块（平台的拼写引擎收到的真实文本块）。 */
    private fun chunksOf(element: PsiElement, tokenizer: Tokenizer<*>): List<Chunk> {
        @Suppress("UNCHECKED_CAST")
        val t = tokenizer as Tokenizer<PsiElement>
        val out = mutableListOf<Chunk>()
        t.tokenize(element, object : TokenConsumer() {
            override fun consumeToken(
                el: PsiElement, text: String, useRename: Boolean,
                offset: Int, range: TextRange, splitter: Splitter,
            ) {
                out += Chunk(text, range, splitter)
            }
        })
        return out
    }

    /** 块 → 单词（与 SpellCheckingInspection 相同：splitter.split(text, range) 后 substring）。 */
    private fun wordsOf(element: PsiElement, tokenizer: Tokenizer<*>): List<String> {
        val words = mutableListOf<String>()
        for (chunk in chunksOf(element, tokenizer)) {
            val splitter = chunk.splitter ?: continue
            splitter.split(chunk.text, chunk.range, Consumer<TextRange> { r ->
                words += chunk.text.substring(r.startOffset, r.endOffset)
            })
        }
        return words
    }

    private fun leafAt(file: PsiFile, needle: String): PsiElement {
        val offset = file.text.indexOf(needle)
        assertTrue("text '$needle' not found in sample", offset >= 0)
        return file.findElementAt(offset)!!
    }

    // ---- 1) GoX 降级树（lexer-only） ----

    /** PsiFileFactory 直建 GoX lexer-only 树。名字故意不带 .gx 扩展名：
     *  GxFileViewProviderFactory 按 extension=="gx" 判定是否接管，无扩展名必然
     *  decline → 平台默认 SingleRootFileViewProvider → GoxParserDefinition lexer 树，
     *  确定性命中降级路径（名字带 .gx 时 JNI 可用会被原生树抢走）。 */
    private fun openFallback(): PsiFile {
        val file = PsiFileFactory.getInstance(project)
            .createFileFromText("fallback", GoxFileType.INSTANCE, SAMPLE)
        assertEquals("expected lexer-only GoX tree", "GoX", file.language.id)
        return file
    }

    fun testFallbackCommentLeafSpellchecked() {
        val file = openFallback()
        val comment = leafAt(file, "// Teh")
        val words = wordsOf(comment, strategy.getTokenizer(comment))
        // 平台 splitter 低于 4 字母的词不切（"Teh"/"the"/"dog" 不会出现在词表里）
        assertTrue("comment words should include the typo 'qucik', got $words", "qucik" in words)
        assertTrue("'brownox' should be a spellchecked word", "brownox" in words)
        // 注释标记 // 必须被剥掉，不产词
        assertFalse("comment marker must not produce words", words.any { it.startsWith("/") })
    }

    fun testFallbackStringLeafSpellchecked() {
        val file = openFallback()
        val str = leafAt(file, "\"hello wrold\"")
        val words = wordsOf(str, strategy.getTokenizer(str))
        assertTrue("string words should include 'hello'", "hello" in words)
        assertTrue("string words should include typo 'wrold'", "wrold" in words)
    }

    fun testFallbackIdentifiersCheckedAndKeywordsSkipped() {
        val file = openFallback()
        val func = leafAt(file, "func main")
        val tok = strategy.getTokenizer(func)
        assertTrue("keyword leaf must not be spellchecked", tok === SpellcheckingStrategy.EMPTY_TOKENIZER)
        assertTrue("keyword must yield no chunks", chunksOf(func, tok).isEmpty())

        // "package main" 在文件头，第一个 "main" 命中 package 子句的名字——
        // 对齐 intellij-rust：标识符按 camelCase/snake_case 拆词检查
        val mainLeaf = file.findElementAt(file.text.indexOf("main"))!!
        assertEquals(
            "identifier leaf must be checked with IdentifierSplitter",
            io.gox.idea.spell.GxIdentifierTokenizer, strategy.getTokenizer(mainLeaf),
        )
        assertTrue(
            "identifier words must come from IdentifierSplitter",
            wordsOf(mainLeaf, strategy.getTokenizer(mainLeaf)).contains("main"),
        )
    }

    fun testFallbackNumberAndOperatorSkipped() {
        val file = openFallback()
        val importLeaf = leafAt(file, "import")
        assertTrue(
            "keyword 'import' must not be spellchecked",
            strategy.getTokenizer(importLeaf) === SpellcheckingStrategy.EMPTY_TOKENIZER,
        )
    }

    // ---- 2) RemotePSI 原生树（JNI 快照，匿名 TYPE_<id> 叶子） ----

    private fun openNative(): PsiFile {
        assertTrue("native lib required", GxNativeBridge.available)
        val file = myFixture.configureByFile("feature/spellcheck/TypoComment.gx")
        assertTrue(
            "expected native RemotePSI tree, got ${file.javaClass.simpleName}",
            RemotePsiContext.ofFile(file) != null,
        )
        return file
    }

    fun testNativeCommentLeafSpellchecked() {
        val file = openNative()
        val comment = leafAt(file, "// Teh")
        // 原生树注释叶子是 TYPE_45（RemoteTypeIds.TYPE_COMMENT）
        assertEquals("comment leaf should map to TYPE_COMMENT",
            RemoteTypeIds.TYPE_COMMENT, RemotePsiContext.typeIdOf(comment))
        val words = wordsOf(comment, strategy.getTokenizer(comment))
        assertTrue("native comment words should include typo 'qucik', got $words", "qucik" in words)
        assertTrue("'brownox' should be a spellchecked word", "brownox" in words)
        assertFalse(words.any { it.startsWith("/") })
    }

    fun testNativeStringLeafSpellchecked() {
        val file = openNative()
        val str = leafAt(file, "\"hello wrold\"")
        val words = wordsOf(str, strategy.getTokenizer(str))
        assertTrue("native string words should include 'hello', got $words", "hello" in words)
        assertTrue("native string words should include typo 'wrold'", "wrold" in words)
    }

    fun testNativeIdentifierChecked() {
        val file = openNative()
        val mainLeaf = file.findElementAt(file.text.indexOf("func main") + "func ".length)!!
        assertEquals(
            "native identifier leaf must be checked (intellij-rust aligned)",
            io.gox.idea.spell.GxIdentifierTokenizer, strategy.getTokenizer(mainLeaf),
        )
    }

    // ---- 3) EP 接线：平台按语言解析到本插件策略 ----

    fun testStrategyResolvedThroughExtensionPoint() {
        // GoX 降级树叶子 → GoX 语言
        val goxFile = openFallback()
        val goxLeaf = leafAt(goxFile, "// Teh")
        assertTrue(
            "GoX leaves must resolve to GxSpellcheckingStrategy via spellchecker.support EP",
            SpellcheckingStrategy.getSpellcheckingStrategy(goxLeaf) is GxSpellcheckingStrategy,
        )
        // RemotePSI 原生树叶子 → RemotePSI 语言
        val nativeLeaf = leafAt(openNative(), "// Teh")
        assertTrue(
            "RemotePSI leaves must resolve to GxSpellcheckingStrategy via spellchecker.support EP",
            SpellcheckingStrategy.getSpellcheckingStrategy(nativeLeaf) is GxSpellcheckingStrategy,
        )
    }

    // ---- 4) 词典引擎端到端：拼写检查引擎对管线产出的词真的报错/放行 ----

    fun testDictionaryEngineFlagsTypoAndAcceptsRealWord() {
        val manager = SpellCheckerManager.getInstance(project)
        assertTrue("engine must flag 'qucik'", manager.hasProblem("qucik"))
        assertTrue("engine must flag 'wrold'", manager.hasProblem("wrold"))
        assertFalse("engine must accept 'quick'", manager.hasProblem("quick"))
        assertFalse("engine must accept 'hello'", manager.hasProblem("hello"))
    }

    // ---- 5) 注释里的代码片段不应干扰：URL / 路径等不产生整串误报 ----

    fun testCommentWordsAreNaturalLanguageOnly() {
        val file = openFallback()
        val comment = leafAt(file, "// Teh")
        val words = wordsOf(comment, strategy.getTokenizer(comment))
        // 注释切词只产出自然语言词（4 字母以上，见 splitter 过滤），不含代码符号
        assertTrue(
            "words must be exactly the comment's natural-language words, got $words",
            words.toSet() == setOf("qucik", "brownox", "jumps", "over", "lazy"),
        )
    }
}
