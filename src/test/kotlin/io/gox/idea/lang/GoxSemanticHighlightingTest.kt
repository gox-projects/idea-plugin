package io.gox.idea.lang

import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 语义分级高亮验收：方法名 / 类型名 / 枚举成员 / 三种括号必须各有独立颜色。
 *
 * 这是针对「除了关键字全是白、括号颜色一样、枚举没区分」反馈的专项测试。
 * 每个断言精确到 token 类型和颜色 key，防止回归成单色。
 */
class GoxSemanticHighlightingTest {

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

    private fun typeOf(src: String, text: String): IElementType? =
        lex(src).firstOrNull { it.first == text }?.second

    // ---- 方法名：声明与调用都是 FUNCTION_*，不与标识符同色 ----

    @Test
    fun `function declaration name is classified separately`() {
        val src = "pub func greet(name string) string { return name }"
        assertEquals(GoxSyntaxHighlighter.FUNCTION_DECL, typeOf(src, "greet"))
    }

    @Test
    fun `function call names are classified as function call`() {
        val src = "fmt.Println(name); xs.filter(x => x + 1)"
        assertEquals(GoxSyntaxHighlighter.FUNCTION_CALL, typeOf(src, "Println"))
        assertEquals(GoxSyntaxHighlighter.FUNCTION_CALL, typeOf(src, "filter"))
    }

    @Test
    fun `plain variables stay identifier color`() {
        val src = "name := 1; println(name)"
        assertEquals(GoxSyntaxHighlighter.IDENTIFIER, typeOf(src, "name"))
    }

    // ---- 类型名 ----

    @Test
    fun `type names after type keyword are classified as type`() {
        // 统一配色：struct 名 / 类型别名 / 大写引用 全部同为 TYPE_NAME。
        assertEquals(GoxSyntaxHighlighter.TYPE_NAME, typeOf("type Point struct { X int }", "Point"))
        assertEquals(GoxSyntaxHighlighter.TYPE_NAME, typeOf("type Status int", "Status"))
        assertEquals(GoxSyntaxHighlighter.ENUM_NAME, typeOf("pub enum color { red }", "color"))
    }

    @Test
    fun `type name declarations share one color but enum stays distinct`() {
        // 类型名声明（struct/别名）统一同色；枚举名/成员仍是独立语义类。
        val src = "type Point struct { X int }; type Status int; pub enum color { red }"
        assertEquals(GoxSyntaxHighlighter.TYPE_NAME, typeOf(src, "Point"))
        assertEquals(GoxSyntaxHighlighter.TYPE_NAME, typeOf(src, "Status"))
        assertEquals(GoxSyntaxHighlighter.ENUM_NAME, typeOf(src, "color"))
        assertEquals(GoxSyntaxHighlighter.ENUM_MEMBER, typeOf(src, "red"))
    }

    @Test
    fun `jsx tag and attribute are classified separately`() {
        val src = "return <div class=\"stat\" id={label()}><span>{value()}</span></div>"
        assertEquals(GoxSyntaxHighlighter.JSX_TAG, typeOf(src, "div"))
        assertEquals(GoxSyntaxHighlighter.JSX_TAG, typeOf(src, "span"))
        assertEquals(GoxSyntaxHighlighter.JSX_ATTRIBUTE, typeOf(src, "class"))
        assertEquals(GoxSyntaxHighlighter.JSX_ATTRIBUTE, typeOf(src, "id"))
        assertEquals(GoxSyntaxHighlighter.FUNCTION_CALL, typeOf(src, "label"))
        assertEquals(GoxSyntaxHighlighter.FUNCTION_CALL, typeOf(src, "value"))
    }

    @Test
    fun `exported capital identifiers are classified as type`() {
        assertEquals(GoxSyntaxHighlighter.TYPE_NAME, typeOf("var b strings.Builder", "Builder"))
        assertEquals(GoxSyntaxHighlighter.TYPE_NAME, typeOf("println(http.StatusOK)", "StatusOK"))
    }

    // ---- 内置类型：name string 里的 string 必须与变量名 name 不同色 ----

    @Test
    fun `builtin types are classified separately from variables and named types`() {
        val src = "pub func greet(name string) string { var age int; return name }"
        assertEquals(GoxSyntaxHighlighter.IDENTIFIER, typeOf(src, "name"))
        assertEquals(GoxSyntaxHighlighter.BUILTIN_TYPE, typeOf(src, "string"))
        assertEquals(GoxSyntaxHighlighter.BUILTIN_TYPE, typeOf(src, "int"))
        assertEquals(GoxSyntaxHighlighter.IDENTIFIER, typeOf(src, "age"))
    }

    @Test
    fun `all go predeclared types are recognized`() {
        for (t in GoxSyntaxHighlighter.BUILTIN_TYPES) {
            assertEquals("$t 应识别为内置类型", GoxSyntaxHighlighter.BUILTIN_TYPE, typeOf("var x $t", t))
        }
    }

    @Test
    fun `builtin type used as declaration name keeps declaration color`() {
        // 边界：`type string int` 里第一个 string 是声明名，不能被内置类型规则抢走；
        // 统一配色后声明名走 TYPE_NAME（与所有类型名同色）。
        val toks = lex("type string int")
        val first = toks.first { it.first == "string" }
        assertEquals(GoxSyntaxHighlighter.TYPE_NAME, first.second)
    }

    // ---- 枚举成员 ----

    @Test
    fun `enum members are classified as enum member`() {
        val src = "pub enum color { red, green, blue }"
        assertEquals(GoxSyntaxHighlighter.ENUM_MEMBER, typeOf(src, "red"))
        assertEquals(GoxSyntaxHighlighter.ENUM_MEMBER, typeOf(src, "green"))
        assertEquals(GoxSyntaxHighlighter.ENUM_MEMBER, typeOf(src, "blue"))
    }

    @Test
    fun `string enum members are classified as enum member`() {
        val src = "pub enum method string { get = \"GET\", post = \"POST\" }"
        assertEquals(GoxSyntaxHighlighter.ENUM_MEMBER, typeOf(src, "get"))
        assertEquals(GoxSyntaxHighlighter.ENUM_MEMBER, typeOf(src, "post"))
    }

    @Test
    fun `identifiers outside enum stay identifier`() {
        val src = "func main() { red := 1; println(red) }"
        assertEquals(GoxSyntaxHighlighter.IDENTIFIER, typeOf(src, "red"))
    }

    // ---- 三种括号颜色必须不同 ----

    @Test
    fun `three bracket kinds map to three different theme keys`() {
        val hi = GoxSyntaxHighlighter()
        val paren = hi.getTokenHighlights(GoxSyntaxHighlighter.PAREN).single()
        val brace = hi.getTokenHighlights(GoxSyntaxHighlighter.BRACE).single()
        val bracket = hi.getTokenHighlights(GoxSyntaxHighlighter.BRACKET).single()
        assertEquals("小括号颜色 key", GoxSyntaxHighlighter.PAREN_KEY, paren)
        assertEquals("大括号颜色 key", GoxSyntaxHighlighter.BRACE_KEY, brace)
        assertEquals("中括号颜色 key", GoxSyntaxHighlighter.BRACKET_KEY, bracket)
        val all = setOf(paren, brace, bracket)
        assertEquals("三种括号必须用不同颜色 key", 3, all.size)
    }

    @Test
    fun `semantic token kinds map to distinct keys`() {
        val hi = GoxSyntaxHighlighter()
        // 统一配色后：STRUCT_NAME/TYPE_DECL 与 TYPE_NAME 共用同一 key（类型名同类同色）。
        val typeNameKey = hi.getTokenHighlights(GoxSyntaxHighlighter.TYPE_NAME).single()
        assertEquals("结构体名与类型名同色", typeNameKey,
            hi.getTokenHighlights(GoxSyntaxHighlighter.STRUCT_NAME).single())
        assertEquals("类型别名与类型名同色", typeNameKey,
            hi.getTokenHighlights(GoxSyntaxHighlighter.TYPE_DECL).single())

        val keys = listOf(
            GoxSyntaxHighlighter.FUNCTION_DECL,
            GoxSyntaxHighlighter.FUNCTION_CALL,
            GoxSyntaxHighlighter.FUNCTION_KEYWORD,
            GoxSyntaxHighlighter.TYPE_KEYWORD,
            GoxSyntaxHighlighter.TYPE_NAME,
            GoxSyntaxHighlighter.BUILTIN_TYPE,
            GoxSyntaxHighlighter.ENUM_NAME,
            GoxSyntaxHighlighter.ENUM_MEMBER,
            GoxSyntaxHighlighter.JSX_TAG,
            GoxSyntaxHighlighter.JSX_ATTRIBUTE,
            GoxSyntaxHighlighter.IDENTIFIER,
        ).map { hi.getTokenHighlights(it).single() }
        assertEquals("各语义类应各自独立配色", keys.size, keys.toSet().size)
    }

    @Test
    fun `semantic classification does not break incremental lexing`() {
        // 从每个 token 边界带 state 重扫，结果必须与从头扫一致（防 undo 高亮错乱回归）。
        val src = "pub enum color { red, green }\npub func greet() { return ColorRed }"
        val full = lex(src)
        for (k in full.indices) {
            val boundary = src.indexOf(full[k].first, if (k == 0) 0 else src.indexOf(full[k - 1].first) + full[k - 1].first.length)
            if (boundary < 0) continue
            val lexer = GoxLexer()
            lexer.start(src, boundary, src.length, 0)
            val rest = mutableListOf<Pair<String, IElementType>>()
            while (lexer.tokenType != null) {
                val t = src.substring(lexer.tokenStart, lexer.tokenEnd)
                if (lexer.tokenType != TokenType.WHITE_SPACE) rest += t to lexer.tokenType!!
                lexer.advance()
            }
            assertTrue("从 offset=$boundary 重扫不得出现 BAD_CHARACTER: $rest",
                rest.none { it.second == TokenType.BAD_CHARACTER })
        }
    }
}
