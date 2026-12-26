package io.gox.idea.lang

import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 语法高亮的“接线”验收：GoxLexerSpecTest 验证 token 分类，
 * 这里验证每个 token 真的映射到独立的 IDE 主题属性 key，且高亮器使用 GX Lexer。
 *
 * 纯 JUnit，不依赖 IDE 运行时，可在本地与 CI 无头运行。
 */
class GoxHighlightingSpecTest {

    private val highlighter = GoxSyntaxHighlighter()

    @Test
    fun `highlighter uses gx lexer`() {
        assertTrue(
            "高亮器必须返回 GoxLexer，否则 .gx 仍按纯文本着色",
            highlighter.highlightingLexer is GoxLexer
        )
    }

    @Test
    fun `every gx token maps to its own theme key`() {
        val expected: List<Pair<IElementType, TextAttributesKey>> = listOf(
            GoxSyntaxHighlighter.KEYWORD to GoxSyntaxHighlighter.KEYWORD_KEY,
            GoxSyntaxHighlighter.CONSTANT to GoxSyntaxHighlighter.CONSTANT_KEY,
            GoxSyntaxHighlighter.IDENTIFIER to GoxSyntaxHighlighter.IDENTIFIER_KEY,
            GoxSyntaxHighlighter.FUNCTION_DECL to GoxSyntaxHighlighter.FUNCTION_DECL_KEY,
            GoxSyntaxHighlighter.FUNCTION_CALL to GoxSyntaxHighlighter.FUNCTION_CALL_KEY,
            GoxSyntaxHighlighter.TYPE_NAME to GoxSyntaxHighlighter.TYPE_NAME_KEY,
            GoxSyntaxHighlighter.BUILTIN_TYPE to GoxSyntaxHighlighter.BUILTIN_TYPE_KEY,
            GoxSyntaxHighlighter.ENUM_MEMBER to GoxSyntaxHighlighter.ENUM_MEMBER_KEY,
            GoxSyntaxHighlighter.STRING to GoxSyntaxHighlighter.STRING_KEY,
            GoxSyntaxHighlighter.NUMBER to GoxSyntaxHighlighter.NUMBER_KEY,
            GoxSyntaxHighlighter.LINE_COMMENT to GoxSyntaxHighlighter.LINE_COMMENT_KEY,
            GoxSyntaxHighlighter.BLOCK_COMMENT to GoxSyntaxHighlighter.BLOCK_COMMENT_KEY,
            GoxSyntaxHighlighter.PAREN to GoxSyntaxHighlighter.PAREN_KEY,
            GoxSyntaxHighlighter.BRACE to GoxSyntaxHighlighter.BRACE_KEY,
            GoxSyntaxHighlighter.BRACKET to GoxSyntaxHighlighter.BRACKET_KEY,
            GoxSyntaxHighlighter.OPERATOR to GoxSyntaxHighlighter.OPERATOR_KEY,
        )
        for ((token, key) in expected) {
            val keys = highlighter.getTokenHighlights(token)
            assertEquals("$token 应恰好映射 1 个主题属性: $keys", 1, keys.size)
            assertEquals("$token 主题属性错误", key, keys.single())
        }
        // TS 对齐分组：同组 token 共用 key（关键字组 KEYWORD/BUILTIN_TYPE 等），
        // 跨组不得共用（否则关键字/字符串会同色）。每组取一个代表断言互异。
        val representatives = listOf(
            GoxSyntaxHighlighter.KEYWORD,
            GoxSyntaxHighlighter.CONSTANT,
            GoxSyntaxHighlighter.IDENTIFIER,
            GoxSyntaxHighlighter.FUNCTION_DECL,
            GoxSyntaxHighlighter.FUNCTION_CALL,
            GoxSyntaxHighlighter.TYPE_NAME,
            GoxSyntaxHighlighter.ENUM_MEMBER,
            GoxSyntaxHighlighter.STRING,
            GoxSyntaxHighlighter.NUMBER,
            GoxSyntaxHighlighter.LINE_COMMENT,
            GoxSyntaxHighlighter.BLOCK_COMMENT,
            GoxSyntaxHighlighter.PAREN,
            GoxSyntaxHighlighter.BRACE,
            GoxSyntaxHighlighter.BRACKET,
            GoxSyntaxHighlighter.OPERATOR,
        ).map { highlighter.getTokenHighlights(it).single() }
        assertEquals("跨组 token 不得共用 key", representatives.size, representatives.toSet().size)
    }

    @Test
    fun `whitespace and unknown tokens carry no highlight`() {
        assertEquals(0, highlighter.getTokenHighlights(TokenType.WHITE_SPACE).size)
        assertEquals(0, highlighter.getTokenHighlights(TokenType.BAD_CHARACTER).size)
        assertEquals(0, highlighter.getTokenHighlights(null).size)
    }

    @Test
    fun `official gox-site logo is bundled for both themes`() {
        val light = readResource("/icons/gx.svg")
        val dark = readResource("/icons/gx_dark.svg")
        // gox-site/docs/public/gox-logo.svg 的青→靛渐变，禁止再换成自制图标
        assertTrue("图标应为 gox-site 官方渐变 logo", light.contains("#22D3EE") && light.contains("#6366F1"))
        assertEquals("明暗主题应共用同一份官方 logo", light, dark)
    }

    private fun readResource(path: String): String =
        javaClass.getResourceAsStream(path)?.bufferedReader()?.readText()
            ?: throw AssertionError("缺少资源: $path")
}
