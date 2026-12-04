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
 * 原生提供——这里用 GoxLexer 的分类实现着色，与 gox-lsp 的语义能力互补。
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
        val TYPE_NAME = IElementType("GX_TYPE_NAME", GoxLanguage.INSTANCE)
        val ENUM_MEMBER = IElementType("GX_ENUM_MEMBER", GoxLanguage.INSTANCE)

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

        val FUNCTION_DECL_KEY = coloredKey("GX_FUNCTION_DECL", 0x0550AE, 0x79C0FF)  // 蓝
        val FUNCTION_CALL_KEY = coloredKey("GX_FUNCTION_CALL", 0x8250DF, 0xD2A8FF)  // 紫
        val TYPE_NAME_KEY = coloredKey("GX_TYPE_NAME", 0x1A7F37, 0x7EE787)          // 绿
        val ENUM_MEMBER_KEY = coloredKey("GX_ENUM_MEMBER", 0x9A6700, 0xE3B341)      // 橙棕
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
            TYPE_NAME to arrayOf(TYPE_NAME_KEY),
            ENUM_MEMBER to arrayOf(ENUM_MEMBER_KEY),
        )

        val KEYWORDS: Set<String> = setOf(
            "package", "import", "func", "var", "const", "type", "struct", "interface",
            "map", "chan", "go", "defer", "select", "if", "else", "for", "range",
            "return", "switch", "case", "default", "break", "continue", "fallthrough",
            "pub", "enum", "is", "sig", "let",
        )

        val CONSTANTS: Set<String> = setOf("true", "false", "nil")
    }
}

// 引用别名，缩短上文
private typealias DefaultColors = com.intellij.openapi.editor.DefaultLanguageHighlighterColors
