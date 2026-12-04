package io.gox.idea.lang

import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * 回归：用户输入错误语法（未闭合模板）后 undo，IntelliJ 用缓存的旧 state
 * 从编辑点重扫，不能把后续正常代码吞成 STRING token。
 */
class GoxLexerUndoReproTest {

    data class Tok(val text: String, val type: IElementType)

    private fun lexFrom(src: String, from: Int, state: Int): List<Tok> {
        val lexer = GoxLexer()
        lexer.start(src, from, src.length, state)
        val out = mutableListOf<Tok>()
        var guard = 0
        while (true) {
            val type = lexer.tokenType ?: break
            val text = src.substring(lexer.tokenStart, lexer.tokenEnd)
            if (type != TokenType.WHITE_SPACE) out += Tok(text, type)
            if (lexer.tokenEnd <= lexer.tokenStart || guard++ > 10000) break
            lexer.advance()
        }
        return out
    }

    @Test
    fun `undo restores normal highlight even with stale TEMPLATE state`() {
        // undo 后的干净文档
        val clean = "func main() {\n\tfmt.Println(\"hello\")\n}\n"
        // 用户曾输入未闭合模板 `abc${（错误语法），state 缓存为 TEMPLATE(1)
        val staleTemplateState = 1
        // 定位到 fmt.Println 那一行的行首
        val offset = clean.indexOf('\n') + 1

        // 用污染 state 从编辑点重扫：Lexer 应自愈，正确切分 fmt.Println("hello")
        val tokens = lexFrom(clean, offset, staleTemplateState)

        assertFalse("后续代码不能被吞成模板 STRING",
            tokens.any { it.type == GoxSyntaxHighlighter.STRING && it.text.length > 20 })
        assertEquals("fmt", tokens[0].text)
        assertEquals(GoxSyntaxHighlighter.IDENTIFIER, tokens[0].type)
        assertEquals("Println", tokens.find { it.text == "Println" }?.text)
        val str = tokens.find { it.text == "\"hello\"" }
        assertEquals("字符串 token 必须完整", "\"hello\"", str?.text)
        assertEquals(GoxSyntaxHighlighter.STRING, str?.type)
    }

    @Test
    fun `undo restores normal highlight even with stale INTERP state`() {
        val clean = "func main() {\n\tfmt.Println(\"hello\")\n}\n"
        val staleInterpState = 3 // INTERP + 深度 1
        // 定位到 fmt.Println 那一行的行首
        val offset = clean.indexOf('\n') + 1
        val tokens = lexFrom(clean, offset, staleInterpState)
        assertEquals("fmt", tokens[0].text)
        assertEquals(GoxSyntaxHighlighter.IDENTIFIER, tokens[0].type)
    }

    @Test
    fun `valid template still tokenizes interpolation when state is genuinely TEMPLATE`() {
        // 有闭合反引号时，传入 TEMPLATE state 必须被保留（否则正常模板插值会被破坏）
        val src = "fmt.Println(`hello\${123}`)\n"
        val open = src.indexOf('`')
        val tokens = lexFrom(src, open + 1, 1) // 从反引号后、TEMPLATE 态开始
        val number = tokens.find { it.text == "123" }
        assertEquals("插值里的数字必须保持 NUMBER token", GoxSyntaxHighlighter.NUMBER, number?.type)
    }
}
