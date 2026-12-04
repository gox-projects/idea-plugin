package io.gox.idea.lang

import com.intellij.lexer.Lexer
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.fileTypes.SyntaxHighlighter
import com.intellij.psi.tree.IElementType

/**
 * GX 的语法高亮器（词法级：关键字 / 字符串 / 注释 / 数字 / 常量 / 括号 / 运算符）。
 *
 * IntelliJ 平台内置 LSP 不消费 semanticTokens 做语法着色，语法高亮必须由插件
 * 原生提供——这里用 GoxLexer 的词法分类实现基础着色，与 gox-lsp 的语义能力互补。
 */
class GoxSyntaxHighlighter : SyntaxHighlighter {

    override fun getHighlightingLexer(): Lexer = GoxLexer()

    override fun getTokenHighlights(tokenType: IElementType?): Array<TextAttributesKey> =
        ATTRS[tokenType] ?: EMPTY

    companion object {
        // ---- token 类型 ----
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

        // ---- 属性 key（继承默认主题配色，自动适配明暗主题）----
        private fun key(name: String, fallback: TextAttributesKey) =
            TextAttributesKey.createTextAttributesKey(name, fallback)

        val LINE_COMMENT_KEY = key("GX_LINE_COMMENT", DefaultColors.LINE_COMMENT)
        val BLOCK_COMMENT_KEY = key("GX_BLOCK_COMMENT", DefaultColors.BLOCK_COMMENT)
        val STRING_KEY = key("GX_STRING", DefaultColors.STRING)
        val NUMBER_KEY = key("GX_NUMBER", DefaultColors.NUMBER)
        val KEYWORD_KEY = key("GX_KEYWORD", DefaultColors.KEYWORD)
        val CONSTANT_KEY = key("GX_CONSTANT", DefaultColors.CONSTANT)
        val PAREN_KEY = key("GX_PAREN", DefaultColors.PARENTHESES)
        val BRACE_KEY = key("GX_BRACE", DefaultColors.BRACES)
        val BRACKET_KEY = key("GX_BRACKET", DefaultColors.BRACKETS)
        val OPERATOR_KEY = key("GX_OPERATION", DefaultColors.OPERATION_SIGN)

        private val EMPTY: Array<TextAttributesKey> = TextAttributesKey.EMPTY_ARRAY

        private val ATTRS: Map<IElementType, Array<TextAttributesKey>> = mapOf(
            LINE_COMMENT to arrayOf(LINE_COMMENT_KEY),
            BLOCK_COMMENT to arrayOf(BLOCK_COMMENT_KEY),
            STRING to arrayOf(STRING_KEY),
            NUMBER to arrayOf(NUMBER_KEY),
            KEYWORD to arrayOf(KEYWORD_KEY),
            CONSTANT to arrayOf(CONSTANT_KEY),
            PAREN to arrayOf(PAREN_KEY),
            BRACE to arrayOf(BRACE_KEY),
            BRACKET to arrayOf(BRACKET_KEY),
            OPERATOR to arrayOf(OPERATOR_KEY),
        )

        // GX = Go 语法 + pub / enum / is 守卫 等语法糖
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
