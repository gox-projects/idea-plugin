package io.gox.idea.lang

import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 按 GoX 语言规范验收插件的词法高亮（docs/language-spec.md）。
 *
 * 高亮是插件原生职责（IntelliJ 内置 LSP 不消费 semanticTokens），
 * 这里逐项验证规范里的关键字 / 语法糖 / 字面量 / 运算符都被正确分类，
 * 避免「装了插件但代码不上色」这类回归。
 */
class GoxLexerSpecTest {

    /** 把源码切成 (文本, token 类型) 序列，跳过空白。 */
    private fun lex(src: String): List<Pair<String, IElementType>> {
        val lexer = GoxLexer()
        lexer.start(src, 0, src.length, 0)
        val out = mutableListOf<Pair<String, IElementType>>()
        while (true) {
            val type = lexer.tokenType ?: break
            if (type != TokenType.WHITE_SPACE) {
                out += src.substring(lexer.tokenStart, lexer.tokenEnd) to type
            }
            lexer.advance()
        }
        return out
    }

    private fun assertNoBadCharacters(src: String, label: String) {
        val bad = lex(src).filter { it.second == TokenType.BAD_CHARACTER }
        assertTrue("$label 出现 BAD_CHARACTER: $bad", bad.isEmpty())
    }

    // ---- 规范 §书写约定 + Go 基础关键字 ----

    @Test
    fun `go keywords are highlighted`() {
        val words = listOf(
            "package", "import", "func", "var", "const", "type", "struct", "interface",
            "map", "chan", "go", "defer", "select", "if", "else", "for", "range",
            "return", "switch", "case", "default", "break", "continue", "fallthrough",
        )
        for (w in words) {
            val toks = lex(w)
            assertEquals("$w 应识别为单个 KEYWORD", 1, toks.size)
            assertEquals("$w 应为 KEYWORD", GoxSyntaxHighlighter.KEYWORD, toks[0].second)
        }
    }

    // ---- 规范 §1 pub / §2 enum ----

    @Test
    fun `gx sugar keywords pub enum are highlighted as keywords`() {
        for (w in listOf("pub", "enum")) {
            assertEquals("$w 应为 KEYWORD", GoxSyntaxHighlighter.KEYWORD, lex(w).single().second)
        }
    }

    // ---- 规范 §10.1 is 守卫 ----

    @Test
    fun `is guard keyword is highlighted`() {
        val src = "if v is int { return }"
        val kw = lex(src).filter { it.second == GoxSyntaxHighlighter.KEYWORD }.map { it.first }
        assertTrue("is 应高亮为关键字: $kw", "is" in kw)
        assertTrue("if 应高亮为关键字: $kw", "if" in kw)
        assertTrue("return 应高亮为关键字: $kw", "return" in kw)
    }

    // ---- 常量 vs 标识符：大小写还原后的符号不能被误判为关键字 ----

    @Test
    fun `constants and identifiers are distinguished`() {
        for (w in listOf("true", "false", "nil")) {
            assertEquals("$w 应为 CONSTANT", GoxSyntaxHighlighter.CONSTANT, lex(w).single().second)
        }
        for (w in listOf("fmt", "Println", "println", "hello", "computed")) {
            assertEquals("$w 应为 IDENTIFIER", GoxSyntaxHighlighter.IDENTIFIER, lex(w).single().second)
        }
        // sig/let 是规范 §11 的声明语法糖，必须与 Go 关键字一样高亮。
        for (w in listOf("sig", "let")) {
            assertEquals("$w 应为 KEYWORD", GoxSyntaxHighlighter.KEYWORD, lex(w).single().second)
        }
    }

    // ---- 规范 §6 模板字符串 / Go raw string / 转义 ----

    @Test
    fun `string literals including raw and template strings`() {
        val cases = listOf(
            "\"hello, gox!\"",
            "\"a\\\"b\"",              // 转义引号不能提前结束字符串
            "\'x\'",                    // rune literal
            "`hello`",                  // raw string
            "`hi \${name}, \${fmt.Sprint(x)}`", // 模板字符串
        )
        for (src in cases) {
            val toks = lex(src)
            assertEquals("$src 应识别为单个 STRING: $toks", 1, toks.size)
            assertEquals("$src 应为 STRING", GoxSyntaxHighlighter.STRING, toks[0].second)
        }
    }

    // ---- 注释：行注释吞到行尾、块注释跨行 ----

    @Test
    fun `comments are highlighted`() {
        val line = lex("package main // 这是注释\nfunc main() {}")
        assertTrue("行注释应高亮", line.any { it.second == GoxSyntaxHighlighter.LINE_COMMENT })
        assertTrue("行注释应含中文内容", line.any { it.first.contains("这是注释") })

        val block = lex("/* 跨\n行注释 */\npackage main")
        val commentTokens = block.filter {
            it.second == GoxSyntaxHighlighter.BLOCK_COMMENT || it.second == GoxSyntaxHighlighter.LINE_COMMENT
        }
        assertEquals("块注释应整体为一个 token", 1, commentTokens.size)
        assertTrue("块注释应跨行", commentTokens[0].first.contains("\n"))
    }

    // ---- 数字（含浮点、指数、十六进制）----

    @Test
    fun `numbers are highlighted`() {
        for (n in listOf("42", "3.14", "1e9", "0xFF", "1_000")) {
            assertEquals("$n 应为 NUMBER", GoxSyntaxHighlighter.NUMBER, lex(n).single().second)
        }
    }

    // ---- 括号 / 运算符（含 §14 错误传播 ? 与 §8 Lambda =>）----

    @Test
    fun `brackets and operators are highlighted`() {
        fun check(src: String, expected: IElementType) {
            val toks = lex(src)
            assertTrue("$src 应全部识别为 $expected: $toks", toks.all { it.second == expected })
        }
        check("()", GoxSyntaxHighlighter.PAREN)
        check("{}", GoxSyntaxHighlighter.BRACE)
        check("[]", GoxSyntaxHighlighter.BRACKET)
        val ops = lex("+ - * / = < > & | ^ ! ? : , . =>")
        assertTrue("运算符应高亮: $ops", ops.all { it.second == GoxSyntaxHighlighter.OPERATOR })
    }

    // ---- 官方 examples 全文扫描：不得出现 BAD_CHARACTER ----

    @Test
    fun `no bad characters in spec style snippets`() {
        // 覆盖规范各节的最小片段：pub / enum / JSX / 集合链式 / 模板串 /
        // 默认值 / Lambda / 对象字面量 / 解构 / is 守卫 / Signal / 错误传播
        val snippets = listOf(
            "pub func Add(a, b int) int { return a + b }",
            "pub enum method string { get = \"GET\", post = \"POST\" }",
            "view := <div class=\"box\">hello</div>",
            "names.join(\", \")",
            "`hi \${name}`",
            "func f(x int = 42) {}",
            "Signal.effect(() => println(count))",
            "sig count = 0",
            "x := {name: \"gox\", width: 42}",
            "{name, age} = user",
            "if v is int { println(v + 1) }",
            "result := fetch(url)?",
        )
        snippets.forEachIndexed { i, src -> assertNoBadCharacters(src, "规范片段#$i") }
    }
}
