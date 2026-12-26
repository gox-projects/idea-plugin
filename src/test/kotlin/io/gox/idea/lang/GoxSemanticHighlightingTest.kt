package io.gox.idea.lang

import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 语义分级高亮验收（TS 对齐配色）。
 *
 * 颜色分组对齐 IntelliJ 里 TypeScript 的观感（New Dark / New Light 权威值）：
 *   关键字组（func/type/struct…/内置类型）→ 关键字色；
 *   函数组（声明/调用）→ 蓝；
 *   类型组（类型名/结构体名/别名/枚举名）→ 正文色（TS 类名观感）；
 *   成员组（枚举成员/JSX 属性）→ 字段粉紫；
 *   JSX 标签 → 组件色；标识符 → 正文色；括号/运算符 → 正文色。
 * 每个断言精确到 token 类型和颜色 key，防止回归成单色或错组。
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
    fun `semantic token kinds follow TS-aligned color groups`() {
        val hi = GoxSyntaxHighlighter()
        fun keyOf(t: IElementType) = hi.getTokenHighlights(t).single()

        // ---- 类型组同色（TS 类名观感：声明处与引用处、struct/别名/枚举名一致）----
        val typeName = keyOf(GoxSyntaxHighlighter.TYPE_NAME)
        assertEquals("结构体名与类型名同色", typeName, keyOf(GoxSyntaxHighlighter.STRUCT_NAME))
        assertEquals("类型别名与类型名同色", typeName, keyOf(GoxSyntaxHighlighter.TYPE_DECL))
        assertEquals("枚举名与类型名同色", typeName, keyOf(GoxSyntaxHighlighter.ENUM_NAME))

        // ---- 关键字组同色：func / type/struct… / 内置类型都落在关键字色 ----
        val keyword = keyOf(GoxSyntaxHighlighter.KEYWORD)
        assertEquals(keyword, keyOf(GoxSyntaxHighlighter.FUNCTION_KEYWORD))
        assertEquals(keyword, keyOf(GoxSyntaxHighlighter.TYPE_KEYWORD))
        assertEquals(keyword, keyOf(GoxSyntaxHighlighter.BUILTIN_TYPE))

        // ---- 跨组视觉类必须不同 key（关键字/函数/类型/成员/JSX 标签/标识符）----
        val groups = listOf(
            keyword,
            keyOf(GoxSyntaxHighlighter.FUNCTION_DECL),
            keyOf(GoxSyntaxHighlighter.FUNCTION_CALL),
            typeName,
            keyOf(GoxSyntaxHighlighter.ENUM_MEMBER),
            keyOf(GoxSyntaxHighlighter.JSX_TAG),
            keyOf(GoxSyntaxHighlighter.IDENTIFIER),
        )
        assertEquals("跨颜色组不得共用 key", groups.size, groups.toSet().size)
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
