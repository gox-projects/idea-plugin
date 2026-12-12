package io.gox.idea.lang

import com.intellij.lexer.Lexer
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.editor.markup.TextAttributes
import com.intellij.openapi.fileTypes.SyntaxHighlighter
import com.intellij.psi.tree.IElementType
import com.intellij.ui.JBColor
import java.awt.Color
import java.awt.Font

/**
 * GX 的语法高亮器（词法级 + 轻量上下文语义）。
 *
 * IntelliJ 平台内置 LSP 不消费 semanticTokens 做语法着色，语法高亮必须由插件
 * 原生提供——这里用 GoxLexer 的分类实现着色，与 JNI 语义高亮 annotator 互补。
 *
 * 除基础 token（关键字/字符串/注释/数字/常量/运算符）外，还提供语义分级：
 * 函数声明、函数调用、类型名、枚举名、枚举成员各自独立配色；三种括号
 * （小/中/大）也用主题感知的独立颜色，避免"除了关键字全是白"的观感。
 */
class GoxSyntaxHighlighter : SyntaxHighlighter {

    override fun getHighlightingLexer(): Lexer = GoxLexer()

    override fun getTokenHighlights(tokenType: IElementType?): Array<TextAttributesKey> =
        ATTRS[tokenType] ?: EMPTY

    companion object {
        // ---- 基础 token 类型 ----
        val LINE_COMMENT = IElementType("GX_LINE_COMMENT", GoxLanguage.INSTANCE)
        val BLOCK_COMMENT = IElementType("GX_BLOCK_COMMENT", GoxLanguage.INSTANCE)
        val STRING = IElementType("GX_STRING", GoxLanguage.INSTANCE)
        val NUMBER = IElementType("GX_NUMBER", GoxLanguage.INSTANCE)
        val KEYWORD = IElementType("GX_KEYWORD", GoxLanguage.INSTANCE)
        val CONSTANT = IElementType("GX_CONSTANT", GoxLanguage.INSTANCE)
        val IDENTIFIER = IElementType("GX_IDENTIFIER", GoxLanguage.INSTANCE)
        val PAREN = IElementType("GX_PAREN", GoxLanguage.INSTANCE)
        val BRACE = IElementType("GX_BRACE", GoxLanguage.INSTANCE)
        val BRACKET = IElementType("GX_BRACKET", GoxLanguage.INSTANCE)
        val OPERATOR = IElementType("GX_OPERATOR", GoxLanguage.INSTANCE)

        // ---- 语义分级 token 类型 ----
        val FUNCTION_DECL = IElementType("GX_FUNCTION_DECL", GoxLanguage.INSTANCE)
        val FUNCTION_CALL = IElementType("GX_FUNCTION_CALL", GoxLanguage.INSTANCE)
        // 语义分类关键字：func / type·struct·interface·map·chan 各自独立成类，
        // 不再与 package·if·return 等流程关键字共用 KEYWORD——同类同色，跨位置一致。
        val FUNCTION_KEYWORD = IElementType("GX_FUNCTION_KEYWORD", GoxLanguage.INSTANCE)
        val TYPE_KEYWORD = IElementType("GX_TYPE_KEYWORD", GoxLanguage.INSTANCE)
        val TYPE_NAME = IElementType("GX_TYPE_NAME", GoxLanguage.INSTANCE)
        // Go/GX 预声明内置类型（string/int/bool/error/any…）：与自定义类型名、变量名都区分开
        val BUILTIN_TYPE = IElementType("GX_BUILTIN_TYPE", GoxLanguage.INSTANCE)
        val STRUCT_NAME = IElementType("GX_STRUCT_NAME", GoxLanguage.INSTANCE)
        val TYPE_DECL = IElementType("GX_TYPE_DECL", GoxLanguage.INSTANCE)
        val ENUM_NAME = IElementType("GX_ENUM_NAME", GoxLanguage.INSTANCE)
        val ENUM_MEMBER = IElementType("GX_ENUM_MEMBER", GoxLanguage.INSTANCE)
        val JSX_TAG = IElementType("GX_JSX_TAG", GoxLanguage.INSTANCE)
        val JSX_ATTRIBUTE = IElementType("GX_JSX_ATTRIBUTE", GoxLanguage.INSTANCE)

        // ---- 属性 key：基础类型跟随主题默认配色 ----
        private fun key(name: String, fallback: TextAttributesKey) =
            TextAttributesKey.createTextAttributesKey(name, fallback)

        val LINE_COMMENT_KEY = key("GX_LINE_COMMENT", DefaultColors.LINE_COMMENT)
        val BLOCK_COMMENT_KEY = key("GX_BLOCK_COMMENT", DefaultColors.BLOCK_COMMENT)
        val STRING_KEY = key("GX_STRING", DefaultColors.STRING)
        val NUMBER_KEY = key("GX_NUMBER", DefaultColors.NUMBER)
        val KEYWORD_KEY = key("GX_KEYWORD", DefaultColors.KEYWORD)
        val CONSTANT_KEY = key("GX_CONSTANT", DefaultColors.CONSTANT)
        val IDENTIFIER_KEY = key("GX_IDENTIFIER", DefaultColors.IDENTIFIER)
        val OPERATOR_KEY = key("GX_OPERATION", DefaultColors.OPERATION_SIGN)

        /**
         * 语义 key 用主题感知的显式默认色（JBColor 明暗各一套），
         * 保证在不同主题下三类名字、三种括号都能一眼区分；
         * 用户仍可在 Settings | Editor | Color Scheme | GoX 中覆盖。
         */
        private fun coloredKey(name: String, light: Int, dark: Int): TextAttributesKey =
            TextAttributesKey.createTextAttributesKey(
                name,
                TextAttributes(JBColor(Color(light), Color(dark)), null, null, null, Font.PLAIN)
            )

        val FUNCTION_DECL_KEY = coloredKey("GX_FUNCTION_DECL", 0x0550AE, 0x79C0FF)  // 蓝：函数/方法声明（名字）
        val FUNCTION_CALL_KEY = coloredKey("GX_FUNCTION_CALL", 0x8250DF, 0xD2A8FF)  // 紫：函数/方法调用
        // 函数关键字 func：独立语义类，蓝系但比函数声明名更亮，跨所有位置同色。
        val FUNCTION_KEYWORD_KEY = coloredKey("GX_FUNCTION_KEYWORD", 0x0550AE, 0x79C0FF)
        // 类型关键字 type/struct/interface/map/chan：独立语义类，青系，跨所有位置同色。
        val TYPE_KEYWORD_KEY = coloredKey("GX_TYPE_KEYWORD", 0x0F766E, 0x2DD4BF)
        // 类型名统一色：声明处与引用处、结构体名与别名，全部同色（同类同色）。
        // 三者共用同一个 key 值，颜色一致；保留三个名字仅为兼容已有 token 常量。
        val TYPE_NAME_KEY = coloredKey("GX_TYPE_NAME", 0x1A7F37, 0x7EE787)          // 绿：所有类型名（声明+引用）
        val BUILTIN_TYPE_KEY = coloredKey("GX_BUILTIN_TYPE", 0x0086B3, 0x56B6C2)    // 蓝青：内置类型(string/int…)
        val STRUCT_NAME_KEY = TYPE_NAME_KEY                                          // 结构体名 → 统一类型名色
        val TYPE_DECL_KEY = TYPE_NAME_KEY                                            // 类型声明别名 → 统一类型名色
        val ENUM_NAME_KEY = coloredKey("GX_ENUM_NAME", 0x7E30A1, 0xDDB0F5)          // 紫粉：枚举名
        val ENUM_MEMBER_KEY = coloredKey("GX_ENUM_MEMBER", 0x9A6700, 0xE3B341)      // 橙棕：枚举成员
        val JSX_TAG_KEY = coloredKey("GX_JSX_TAG", 0xB91C1C, 0xFCA5A5)              // 红：JSX 标签
        val JSX_ATTRIBUTE_KEY = coloredKey("GX_JSX_ATTRIBUTE", 0x1D4ED8, 0x93C5FD)  // 蓝：JSX 属性
        // 三种括号保留独立色（纯词法判定，零成本；用户说卡可去掉，但这里不产生卡顿）
        val PAREN_KEY = coloredKey("GX_PAREN", 0x0F766E, 0x5EEAD4)                  // 青
        val BRACE_KEY = coloredKey("GX_BRACE", 0xB45309, 0xFBBF24)                  // 琥珀
        val BRACKET_KEY = coloredKey("GX_BRACKET", 0xBE185D, 0xF9A8D4)              // 粉

        private val EMPTY: Array<TextAttributesKey> = TextAttributesKey.EMPTY_ARRAY

        private val ATTRS: Map<IElementType, Array<TextAttributesKey>> = mapOf(
            LINE_COMMENT to arrayOf(LINE_COMMENT_KEY),
            BLOCK_COMMENT to arrayOf(BLOCK_COMMENT_KEY),
            STRING to arrayOf(STRING_KEY),
            NUMBER to arrayOf(NUMBER_KEY),
            KEYWORD to arrayOf(KEYWORD_KEY),
            CONSTANT to arrayOf(CONSTANT_KEY),
            IDENTIFIER to arrayOf(IDENTIFIER_KEY),
            PAREN to arrayOf(PAREN_KEY),
            BRACE to arrayOf(BRACE_KEY),
            BRACKET to arrayOf(BRACKET_KEY),
            OPERATOR to arrayOf(OPERATOR_KEY),
            FUNCTION_DECL to arrayOf(FUNCTION_DECL_KEY),
            FUNCTION_CALL to arrayOf(FUNCTION_CALL_KEY),
            FUNCTION_KEYWORD to arrayOf(FUNCTION_KEYWORD_KEY),
            TYPE_KEYWORD to arrayOf(TYPE_KEYWORD_KEY),
            TYPE_NAME to arrayOf(TYPE_NAME_KEY),
            BUILTIN_TYPE to arrayOf(BUILTIN_TYPE_KEY),
            STRUCT_NAME to arrayOf(STRUCT_NAME_KEY),
            TYPE_DECL to arrayOf(TYPE_DECL_KEY),
            ENUM_NAME to arrayOf(ENUM_NAME_KEY),
            ENUM_MEMBER to arrayOf(ENUM_MEMBER_KEY),
            JSX_TAG to arrayOf(JSX_TAG_KEY),
            JSX_ATTRIBUTE to arrayOf(JSX_ATTRIBUTE_KEY),
        )

        val KEYWORDS: Set<String> = setOf(
            "package", "import", "func", "var", "const", "type", "struct", "interface",
            "map", "chan", "go", "defer", "select", "if", "else", "for", "range",
            "return", "switch", "case", "default", "break", "continue", "fallthrough",
            "pub", "enum", "is", "sig", "let",
        )

        val CONSTANTS: Set<String> = setOf("true", "false", "nil")

        /** 函数语义关键字：func 单独成类，跨所有位置同色。 */
        val FUNCTION_KEYWORDS: Set<String> = setOf("func")

        /** 类型语义关键字：type/struct/interface/map/chan 单独成类，跨所有位置同色。 */
        val TYPE_KEYWORDS: Set<String> = setOf("type", "struct", "interface", "map", "chan")

        /** Go/GX 预声明类型：作为类型位（参数/字段/返回值）出现时用独立颜色。 */
        val BUILTIN_TYPES: Set<String> = setOf(
            "string", "bool", "byte", "rune", "error", "any", "comparable",
            "int", "int8", "int16", "int32", "int64",
            "uint", "uint8", "uint16", "uint32", "uint64", "uintptr",
            "float32", "float64", "complex64", "complex128",
        )
    }
}

// 引用别名，缩短上文
private typealias DefaultColors = com.intellij.openapi.editor.DefaultLanguageHighlighterColors
