package io.gox.idea.lang

import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
        // 流程/声明关键字仍是通用 KEYWORD。
        val words = listOf(
            "package", "import", "var", "const",
            "go", "defer", "select", "if", "else", "for", "range",
            "return", "switch", "case", "default", "break", "continue", "fallthrough",
        )
        for (w in words) {
            val toks = lex(w)
            assertEquals("$w 应识别为单个 KEYWORD", 1, toks.size)
            assertEquals("$w 应为 KEYWORD", GoxSyntaxHighlighter.KEYWORD, toks[0].second)
        }
        // func 是独立的函数关键字类。
        assertEquals("func 应为 FUNCTION_KEYWORD", GoxSyntaxHighlighter.FUNCTION_KEYWORD, lex("func").single().second)
        // type/struct/interface/map/chan 是独立的类型关键字类。
        for (w in listOf("type", "struct", "interface", "map", "chan")) {
            assertEquals("$w 应为 TYPE_KEYWORD", GoxSyntaxHighlighter.TYPE_KEYWORD, lex(w).single().second)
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
        for (w in listOf("fmt", "println", "hello", "computed")) {
            assertEquals("$w 应为 IDENTIFIER", GoxSyntaxHighlighter.IDENTIFIER, lex(w).single().second)
        }
        // 单独出现的大写标识符按类型名着色（语义分级）；后跟 '(' 时才算函数调用。
        assertEquals("Println 单独出现应为 TYPE_NAME", GoxSyntaxHighlighter.TYPE_NAME, lex("Println").single().second)
        // sig/let 是规范 §11 的声明语法糖，必须与 Go 关键字一样高亮。
        for (w in listOf("sig", "let")) {
            assertEquals("$w 应为 KEYWORD", GoxSyntaxHighlighter.KEYWORD, lex(w).single().second)
        }
    }

    // ---- 规范 §6 模板字符串 / Go raw string / 转义 ----

    @Test
    fun `plain string literals are single STRING tokens`() {
        val cases = listOf(
            "\"hello, gox!\"",
            "\"a\\\"b\"",              // 转义引号不能提前结束字符串
            "\'x\'",                    // rune literal
            "`hello`",                  // 无插值的 raw string 仍是一个整体
        )
        for (src in cases) {
            val toks = lex(src)
            assertEquals("$src 应识别为单个 STRING: $toks", 1, toks.size)
            assertEquals("$src 应为 STRING", GoxSyntaxHighlighter.STRING, toks[0].second)
        }
    }

    @Test
    fun `template interpolation is tokenized inside backticks`() {
        val toks = lex("`hello\${123}`")
        // 反引号整体要覆盖，但 ${...} 内部必须单独分类，123 才能按数字上色。
        assertEquals("`hello\${123}` token 序列: $toks", 6, toks.size)
        assertEquals(GoxSyntaxHighlighter.STRING, toks[0].second)   // 开引号
        assertEquals("hello", toks[1].first)
        assertEquals(GoxSyntaxHighlighter.STRING, toks[1].second)
        assertEquals("\${", toks[2].first)
        assertEquals(GoxSyntaxHighlighter.OPERATOR, toks[2].second)
        assertEquals("123", toks[3].first)
        assertEquals(GoxSyntaxHighlighter.NUMBER, toks[3].second)
        assertEquals("}", toks[4].first)
        assertEquals(GoxSyntaxHighlighter.OPERATOR, toks[4].second)
        assertEquals(GoxSyntaxHighlighter.STRING, toks[5].second)   // 闭引号
        assertTrue("模板串全文不得出现 BAD_CHARACTER: $toks", toks.none { it.second == TokenType.BAD_CHARACTER })
    }

    @Test
    fun `template interpolation expression keeps identifier and call tokens`() {
        val toks = lex("`hi \${name}, \${fmt.Sprint(x)}`")
        assertTrue("name 应为 IDENTIFIER: $toks", toks.any { it.first == "name" && it.second == GoxSyntaxHighlighter.IDENTIFIER })
        assertTrue("fmt 应为 IDENTIFIER: $toks", toks.any { it.first == "fmt" && it.second == GoxSyntaxHighlighter.IDENTIFIER })
        assertTrue("Sprint 后跟 '(' 应为 FUNCTION_CALL: $toks", toks.any { it.first == "Sprint" && it.second == GoxSyntaxHighlighter.FUNCTION_CALL })
        assertEquals("插值为 \${ / } 定界符，均应为 OPERATOR", 4, toks.count { it.second == GoxSyntaxHighlighter.OPERATOR && (it.first == "\${" || it.first == "}") })
        assertTrue("模板串全文不得出现 BAD_CHARACTER: $toks", toks.none { it.second == TokenType.BAD_CHARACTER })
    }

    @Test
    fun `template lexer state restores after interpolation for incremental lexing`() {
        val src = "`a\${x}b`"
        val lexer = GoxLexer()
        lexer.start(src, 0, src.length, 0)
        val first = mutableListOf<Pair<String, IElementType>>()
        while (lexer.tokenType != null) {
            val text = src.substring(lexer.tokenStart, lexer.tokenEnd)
            first += text to lexer.tokenType!!
            if (text == "x") break // 停在插值内部，带着插值 state 交给下一个 lexer
            lexer.advance()
        }
        val state = lexer.state
        assertTrue("插值内 state 应为插值状态，实际 $state", state >= 2)
        val lexer2 = GoxLexer()
        lexer2.start(src, lexer.tokenEnd, src.length, state)
        val rest = mutableListOf<Pair<String, IElementType>>()
        while (lexer2.tokenType != null) {
            rest += src.substring(lexer2.tokenStart, lexer2.tokenEnd) to lexer2.tokenType!!
            lexer2.advance()
        }
        assertTrue("增量重词法不得出现 BAD_CHARACTER: $rest", rest.none { it.second == TokenType.BAD_CHARACTER })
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

    // ---- 结构体函数类型字段：名字应按函数声明色（用户实测反馈）----

    @Test
    fun `struct function field name is highlighted as function decl`() {
        val src = "pub type Runner struct {\n\tonOutput func(string)\n\tname string\n}\n"
        val toks = lex(src)
        val onOutput = toks.firstOrNull { it.first == "onOutput" }
        assertNotNull("onOutput token present", onOutput)
        assertEquals("函数字段名应按 FUNCTION_DECL 着色", GoxSyntaxHighlighter.FUNCTION_DECL, onOutput!!.second)
        // 普通字段仍是普通标识符色。
        val name = toks.firstOrNull { it.first == "name" }
        assertEquals("普通字段仍为 IDENTIFIER", GoxSyntaxHighlighter.IDENTIFIER, name!!.second)
        // func 关键字本身是独立的 FUNCTION_KEYWORD。
        val kw = toks.firstOrNull { it.first == "func" }
        assertEquals("func 应为 FUNCTION_KEYWORD", GoxSyntaxHighlighter.FUNCTION_KEYWORD, kw!!.second)
    }

    @Test
    fun `sig and pub function fields highlighted but local func var not affected`() {
        val src = """pub type P struct {
	sig onPick func([]string)
	pub onCancel func()
}
func f() {
	cb := func() {}
}
""".trimIndent()
        val toks = lex(src)
        assertEquals("sig 函数字段 FUNCTION_DECL", GoxSyntaxHighlighter.FUNCTION_DECL,
            toks.first { it.first == "onPick" }.second)
        assertEquals("pub 函数字段 FUNCTION_DECL", GoxSyntaxHighlighter.FUNCTION_DECL,
            toks.first { it.first == "onCancel" }.second)
        // 局部函数变量 cb 赋值为 func 字面量，语义上是函数，按函数声明色。
        assertEquals("局部函数变量应为 FUNCTION_DECL", GoxSyntaxHighlighter.FUNCTION_DECL,
            toks.first { it.first == "cb" }.second)
    }

    // ---- 语义分类统一配色：同类同色，跨位置一致（用户要求）----

    @Test
    fun `func keyword is always FUNCTION_KEYWORD everywhere`() {
        // func 在三种上下文都应是同一个 token：函数声明、匿名函数、函数类型字段。
        val src = """func demo() { cb := func() {} }
pub type R struct { onOut func(string) }
""".trimIndent()
        val funcs = lex(src).filter { it.first == "func" }
        assertEquals("共 3 个 func 关键字", 3, funcs.size)
        assertTrue("func 跨位置恒为 FUNCTION_KEYWORD",
            funcs.all { it.second == GoxSyntaxHighlighter.FUNCTION_KEYWORD })
    }

    @Test
    fun `type keywords are always TYPE_KEYWORD everywhere`() {
        val src = "pub type Runner struct {}\nvar m map[string]int\nvar c chan int\n"
        val kw = lex(src).filter { it.first in setOf("type", "struct", "map", "chan") }
        assertTrue("type/struct/map/chan 恒为 TYPE_KEYWORD: $kw",
            kw.isNotEmpty() && kw.all { it.second == GoxSyntaxHighlighter.TYPE_KEYWORD })
    }

    @Test
    fun `type name is same token in declaration and reference`() {
        // 结构体名 Runner 在声明处（type Runner struct）与引用处（var r Runner）
        // 必须是同一个 token、同一种颜色——消除"声明青、引用绿"的不一致。
        val src = "pub type Runner struct {\n\tname string\n}\nfunc f() {\n\tvar r Runner\n}\n"
        val toks = lex(src)
        val runners = toks.filter { it.first == "Runner" }
        assertEquals("Runner 出现两次（声明+引用）", 2, runners.size)
        assertTrue("类型名声明与引用应同为 TYPE_NAME: $runners",
            runners.all { it.second == GoxSyntaxHighlighter.TYPE_NAME })
    }

    // ---- 函数变量：赋值号右侧是 func 字面量的变量按函数声明色（用户实测反馈）----

    @Test
    fun `variable assigned a func literal is function decl color`() {
        val src = """func demo() {
	cb := func() {}
	handler = func(int) string { return "" }
}
""".trimIndent()
        val toks = lex(src)
        assertEquals("cb := func 的 cb 应为 FUNCTION_DECL", GoxSyntaxHighlighter.FUNCTION_DECL,
            toks.first { it.first == "cb" }.second)
        assertEquals("handler = func 的 handler 应为 FUNCTION_DECL", GoxSyntaxHighlighter.FUNCTION_DECL,
            toks.first { it.first == "handler" }.second)
    }

    @Test
    fun `non func assignments are not mistaken for function vars`() {
        val src = """func demo() {
	x := 42
	y := someFunc()
	sig w = 5
	z := "text"
}
""".trimIndent()
        val toks = lex(src)
        for (name in listOf("x", "y", "w", "z")) {
            assertEquals("$name 非 func 赋值，应为 IDENTIFIER", GoxSyntaxHighlighter.IDENTIFIER,
                toks.first { it.first == name }.second)
        }
    }
}
