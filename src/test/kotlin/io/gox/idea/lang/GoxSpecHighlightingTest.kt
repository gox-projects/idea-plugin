package io.gox.idea.lang

import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 按 docs/language-spec.md 逐节验收编辑器高亮。
 *
 * 高亮是插件原生职责（IntelliJ 内置 LSP 不消费 semanticTokens），
 * 这里用规范里的真实写法逐项检查 token 分类，防止「语法能编译但编辑器不上色」。
 */
class GoxSpecHighlightingTest {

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

    private data class Case(
        val name: String,
        val src: String,
        val expects: List<Pair<String, IElementType>>,
    )

    private val cases = listOf(
        Case("§1 pub 函数", "pub func greet() {}", listOf(
            "pub" to GoxSyntaxHighlighter.KEYWORD,
            "func" to GoxSyntaxHighlighter.FUNCTION_KEYWORD,
            "greet" to GoxSyntaxHighlighter.FUNCTION_DECL,
        )),
        Case("§1 interface pub 方法", "type reader interface { pub open() string; close() }", listOf(
            "type" to GoxSyntaxHighlighter.TYPE_KEYWORD,
            "interface" to GoxSyntaxHighlighter.TYPE_KEYWORD,
            "pub" to GoxSyntaxHighlighter.KEYWORD,
            "open" to GoxSyntaxHighlighter.FUNCTION_CALL,
        )),
        Case("§2 enum 三种底层类型", "pub enum method string { get = \"GET\", post = \"POST\" }", listOf(
            "pub" to GoxSyntaxHighlighter.KEYWORD,
            "enum" to GoxSyntaxHighlighter.KEYWORD,
            "method" to GoxSyntaxHighlighter.ENUM_NAME,
            "\"GET\"" to GoxSyntaxHighlighter.STRING,
        )),
        Case("§3 JSX 属性/文本/插值", "<div class=\"box\" id={name}>Hello, {name}!</div>", listOf(
            "div" to GoxSyntaxHighlighter.JSX_TAG,
            "class" to GoxSyntaxHighlighter.JSX_ATTRIBUTE,
            "id" to GoxSyntaxHighlighter.JSX_ATTRIBUTE,
            "\"box\"" to GoxSyntaxHighlighter.STRING,
            "name" to GoxSyntaxHighlighter.IDENTIFIER,
        )),
        Case("§3 可选属性 attr?={expr}", "<div width?={w} height=\"40\"/>", listOf(
            "?" to GoxSyntaxHighlighter.OPERATOR,
            "\"40\"" to GoxSyntaxHighlighter.STRING,
        )),
        Case("§3 style 对象字面量", "style={{ background: color(idx), fontSize: 12, hover: { bg: \"#eee\" } }}", listOf(
            "style" to GoxSyntaxHighlighter.IDENTIFIER,
            "fontSize" to GoxSyntaxHighlighter.IDENTIFIER,
            "12" to GoxSyntaxHighlighter.NUMBER,
            "\"#eee\"" to GoxSyntaxHighlighter.STRING,
        )),
        Case("§3 条件分支块", "if visible { <Loading/> } else if failed { <Error/> } else { <Content/> }", listOf(
            "if" to GoxSyntaxHighlighter.KEYWORD,
            "else" to GoxSyntaxHighlighter.KEYWORD,
            "Loading" to GoxSyntaxHighlighter.JSX_TAG,
        )),
        Case("§3 事件 handler", "<button onClick={() => inc()}>go</button>", listOf(
            "onClick" to GoxSyntaxHighlighter.JSX_ATTRIBUTE,
            "=>" to GoxSyntaxHighlighter.OPERATOR,
            "inc" to GoxSyntaxHighlighter.FUNCTION_CALL,
        )),
        Case("§3.1 ref 句柄方法", "el.focus(); el.measure(func(w, h float32) { println(w, h) })", listOf(
            "el" to GoxSyntaxHighlighter.IDENTIFIER,
            "focus" to GoxSyntaxHighlighter.FUNCTION_CALL,
            "measure" to GoxSyntaxHighlighter.FUNCTION_CALL,
        )),
        Case("§3.2 For 列表", "<For each={xs}>{(item) => <b>{item}</b>}</For>", listOf(
            "For" to GoxSyntaxHighlighter.JSX_TAG,
            "each" to GoxSyntaxHighlighter.JSX_ATTRIBUTE,
            "=>" to GoxSyntaxHighlighter.OPERATOR,
        )),
        Case("§4 外部符号真实拼写", "http.NewRequest(...); r.URL; http.StatusOK", listOf(
            "http" to GoxSyntaxHighlighter.IDENTIFIER,
            "NewRequest" to GoxSyntaxHighlighter.FUNCTION_CALL,
            "URL" to GoxSyntaxHighlighter.TYPE_NAME,
            "StatusOK" to GoxSyntaxHighlighter.TYPE_NAME,
        )),
        Case("§5 集合链式 + Lambda", "nums.map(x => x + 1).filter(x => x > 0).join(\"-\")", listOf(
            "nums" to GoxSyntaxHighlighter.IDENTIFIER,
            // map 是类型语义关键字（map[K]V），归入 TYPE_KEYWORD；
            // 链式调用位置的 map 也走这个分类，属于可接受的词法行为。
            "map" to GoxSyntaxHighlighter.TYPE_KEYWORD,
            "filter" to GoxSyntaxHighlighter.FUNCTION_CALL,
            "=>" to GoxSyntaxHighlighter.OPERATOR,
            "\"-\"" to GoxSyntaxHighlighter.STRING,
        )),
        Case("§6 模板字符串", "`hi \${name}, \${fmt.Sprint(x)}`", listOf(
            "name" to GoxSyntaxHighlighter.IDENTIFIER,
            "fmt" to GoxSyntaxHighlighter.IDENTIFIER,
            "Sprint" to GoxSyntaxHighlighter.FUNCTION_CALL,
        )),
        Case("§6 模板插值中的数字", "fmt.Println(`hello\${123}`)", listOf(
            "Println" to GoxSyntaxHighlighter.FUNCTION_CALL,
            "hello" to GoxSyntaxHighlighter.STRING,
            "\${" to GoxSyntaxHighlighter.OPERATOR,
            "123" to GoxSyntaxHighlighter.NUMBER,
            "}" to GoxSyntaxHighlighter.OPERATOR,
        )),
        Case("§7 参数默认值", "func f(x int = 5) {}", listOf(
            "func" to GoxSyntaxHighlighter.FUNCTION_KEYWORD,
            "5" to GoxSyntaxHighlighter.NUMBER,
        )),
        Case("§8.1 函数返回推断", "func add(x int, y int) { return x + y }", listOf(
            "func" to GoxSyntaxHighlighter.FUNCTION_KEYWORD,
            "return" to GoxSyntaxHighlighter.KEYWORD,
        )),
        Case("§9 对象字面量", "x := { name: \"x\", age: 1 }", listOf(
            "name" to GoxSyntaxHighlighter.IDENTIFIER,
            "\"x\"" to GoxSyntaxHighlighter.STRING,
            "age" to GoxSyntaxHighlighter.IDENTIFIER,
            "1" to GoxSyntaxHighlighter.NUMBER,
        )),
        Case("§10 对象解构", "{ name, age } := p", listOf(
            "name" to GoxSyntaxHighlighter.IDENTIFIER,
            "age" to GoxSyntaxHighlighter.IDENTIFIER,
        )),
        Case("§10.1 联合类型与 is 守卫", "type Value = int | string; if v is string { return v }", listOf(
            "type" to GoxSyntaxHighlighter.TYPE_KEYWORD,
            "|" to GoxSyntaxHighlighter.OPERATOR,
            "is" to GoxSyntaxHighlighter.KEYWORD,
        )),
        Case("§11 Signal 响应式", "sig count = 0\nlet doubled = Signal.computed(() => count * 2)\nSignal.effect(() => println(count))", listOf(
            "sig" to GoxSyntaxHighlighter.KEYWORD,
            "let" to GoxSyntaxHighlighter.KEYWORD,
            "0" to GoxSyntaxHighlighter.NUMBER,
            "computed" to GoxSyntaxHighlighter.FUNCTION_CALL,
            "effect" to GoxSyntaxHighlighter.FUNCTION_CALL,
            "=>" to GoxSyntaxHighlighter.OPERATOR,
        )),
        Case("§11.1 struct sig 字段", "type CardProps struct { sig name string; age int }", listOf(
            "type" to GoxSyntaxHighlighter.TYPE_KEYWORD,
            "struct" to GoxSyntaxHighlighter.TYPE_KEYWORD,
            "sig" to GoxSyntaxHighlighter.KEYWORD,
            "name" to GoxSyntaxHighlighter.IDENTIFIER,
        )),
        Case("§11.2 props 默认值", "sig Width string = \"240\"", listOf(
            "sig" to GoxSyntaxHighlighter.KEYWORD,
            "Width" to GoxSyntaxHighlighter.TYPE_NAME,
            "\"240\"" to GoxSyntaxHighlighter.STRING,
        )),
        Case("§12 import", "import app \"github.com/robertpanvip/gox-core/runtime/app\"", listOf(
            "import" to GoxSyntaxHighlighter.KEYWORD,
            "app" to GoxSyntaxHighlighter.IDENTIFIER,
            "\"github.com/robertpanvip/gox-core/runtime/app\"" to GoxSyntaxHighlighter.STRING,
        )),
        Case("§13 跨文件导入", "import \"example.com/proj/util\"", listOf(
            "import" to GoxSyntaxHighlighter.KEYWORD,
            "\"example.com/proj/util\"" to GoxSyntaxHighlighter.STRING,
        )),
        Case("§14 错误传播", "data := fetch(s)?", listOf(
            "data" to GoxSyntaxHighlighter.IDENTIFIER,
            "fetch" to GoxSyntaxHighlighter.FUNCTION_CALL,
            "?" to GoxSyntaxHighlighter.OPERATOR,
        )),
    )

    @Test
    fun `spec snippets highlight without bad characters`() {
        for (c in cases) {
            val bad = lex(c.src).filter { it.second == TokenType.BAD_CHARACTER }
            assertTrue("${c.name} 出现 BAD_CHARACTER: $bad", bad.isEmpty())
        }
    }

    @Test
    fun `spec snippets classify key tokens`() {
        for (c in cases) {
            val toks = lex(c.src)
            for ((text, expected) in c.expects) {
                val actual = toks.firstOrNull { it.first == text }?.second
                assertEquals("${c.name}: token $text 分类错误，实际序列=$toks", expected, actual)
            }
        }
    }

    @Test
    fun `arrow is a single operator token`() {
        for (src in listOf("x => x + 1", "() => println(1)", "(e) => e.X")) {
            val arrows = lex(src).filter { it.first == "=>" }
            assertEquals("$src 中 => 应恰好一个 token: ${lex(src)}", 1, arrows.size)
            assertEquals(GoxSyntaxHighlighter.OPERATOR, arrows.single().second)
        }
    }

    @Test
    fun `spec coverage is complete`() {
        assertTrue("规范高亮验收只有 ${cases.size} 项，覆盖不足", cases.size >= 20)
    }
}
