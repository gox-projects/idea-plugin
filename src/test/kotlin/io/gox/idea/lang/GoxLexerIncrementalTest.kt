package io.gox.idea.lang

import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 增量重词法自洽性：IntelliJ 在编辑/undo 后，会从某个 token 边界用缓存的
 * initialState 重新 start()。若 Lexer 的 state 编码正确，那么「从边界 i 用
 * 当时 state 重扫到结尾」的结果，必须与「从头扫一遍后取 i 之后的 token」一致。
 *
 * 不一致 = state 恢复有 bug = 用户输入错误语法再 undo 后高亮错乱的根因。
 */
class GoxLexerIncrementalTest {

    data class Tok(val text: String, val type: IElementType)

    private fun lex(src: String, from: Int, state: Int): List<Pair<Tok, Int>> {
        val lexer = GoxLexer()
        lexer.start(src, from, src.length, state)
        val out = mutableListOf<Pair<Tok, Int>>()
        while (true) {
            val type = lexer.tokenType ?: break
            val start = lexer.tokenStart
            val end = lexer.tokenEnd
            val text = src.substring(start, end)
            val nextState = lexer.getState()
            if (type != TokenType.WHITE_SPACE) out += Tok(text, type) to nextState
            if (end <= start) break
            lexer.advance()
        }
        return out
    }

    private fun check(src: String) {
        val full = lex(src, 0, 0)
        // 每个 token 的起始 offset 与其之前的 state
        data class CP(val offset: Int, val stateBefore: Int)
        val cps = mutableListOf<CP>()
        var off = 0
        var stateBefore = 0
        val scan = GoxLexer()
        scan.start(src, 0, src.length, 0)
        while (true) {
            val type = scan.tokenType ?: break
            val end = scan.tokenEnd
            cps += CP(off, stateBefore)
            stateBefore = scan.getState()
            off = end
            if (end >= src.length) break
            scan.advance()
        }

        for (cp in cps) {
            val expected = full.filter { (tok, _) ->
                // 从头扫的结果里，起始 >= cp.offset 的 token
                tok.text.isNotEmpty()
            }
            // 直接比较：从头扫时 cp.offset 之后的 token 序列
            val expectedTail = tailFrom(full, src, cp.offset)
            val actual = lex(src, cp.offset, cp.stateBefore).map { it.first }
            assertEquals(
                "state 恢复不一致 @offset=${cp.offset} state=${cp.stateBefore}\nsrc=$src",
                expectedTail, actual
            )
        }
    }

    /** 返回从头扫的结果中，起点 >= offset 的 token 文本序列。 */
    private fun tailFrom(full: List<Pair<Tok, Int>>, src: String, offset: Int): List<Tok> {
        // 重新从头扫并记录每个 token 的起止
        val lexer = GoxLexer()
        lexer.start(src, 0, src.length, 0)
        val out = mutableListOf<Tok>()
        while (true) {
            val type = lexer.tokenType ?: break
            val start = lexer.tokenStart
            val end = lexer.tokenEnd
            if (start >= offset && type != TokenType.WHITE_SPACE) {
                out += Tok(src.substring(start, end), type)
            }
            if (end <= start || end >= src.length) break
            lexer.advance()
        }
        return out
    }

    private val samples = listOf(
        "fmt.Println(\"hello\")",
        "`hello`",
        "`hello \${name}`",
        "fmt.Println(`a\${b + c}d`)",
        "func f() { return `x\${ { y: 1 } }z` }",
        "\"incomplete",
        "/* unterminated",
        "`incomplete \${name",
        "func main() { sig n = 0; n = 1 }",
    )

    @Test
    fun `lexer state encoding is self-consistent at every token boundary`() {
        samples.forEach { check(it) }
    }
}
