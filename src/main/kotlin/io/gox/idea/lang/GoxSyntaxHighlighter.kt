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
 * 函数声明、函数调用、类型名、枚举名、枚举成员各自独立配色。
 *
 * 配色对齐 IntelliJ 里 TypeScript 的观感（来源：intellij-community 的
 * expUI_darkScheme.xml / expUI_lightScheme.xml，即 New Dark / New Light 的
 * DEFAULT_* 与 JS.* 权威值）：关键字橙、字符串绿、数字青、注释灰、函数蓝、
 * 字段/常量粉紫、类型名与括号跟随正文色。实现上全部委托平台标准
 * DefaultLanguageHighlighterColors（主题切换自动适配），仅 JSX 标签因平台
 * 无对应标准 key 而沿用 JS.JSX_CLIENT_COMPONENT 的明暗双值。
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
         * TS 对齐配色（见类注释）：除 JSX 标签外全部委托平台标准 key——
         * 平台的 DEFAULT_* 值本身就是 JetBrains TS 的 New Dark/New Light 权威
         * 配色，用户仍可在 Settings | Editor | Color Scheme | GoX 中覆盖。
         */
        private fun coloredKey(name: String, light: Int, dark: Int): TextAttributesKey =
            TextAttributesKey.createTextAttributesKey(
                name,
                TextAttributes(JBColor(Color(light), Color(dark)), null, null, null, Font.PLAIN)
            )

        val FUNCTION_DECL_KEY = key("GX_FUNCTION_DECL", DefaultColors.FUNCTION_DECLARATION)      // 蓝：函数/方法声明名
        val FUNCTION_CALL_KEY = key("GX_FUNCTION_CALL", DefaultColors.FUNCTION_CALL)             // 蓝：函数/方法调用
        // func / type/struct/interface/map/chan / 内置类型：TS 里 function、type、
        // interface、string、number 等全部按关键字（橙）着色，与流程关键字同类同色。
        val FUNCTION_KEYWORD_KEY = KEYWORD_KEY
        val TYPE_KEYWORD_KEY = KEYWORD_KEY
        val BUILTIN_TYPE_KEY = KEYWORD_KEY
        // 类型名统一色：TS 类名/枚举名是正文色（CLASS_REFERENCE），声明处与引用处同色。
        // 三者共用同一个 key 值，颜色一致；保留三个名字仅为兼容已有 token 常量。
        val TYPE_NAME_KEY = key("GX_TYPE_NAME", DefaultColors.CLASS_REFERENCE)
        val STRUCT_NAME_KEY = TYPE_NAME_KEY                                          // 结构体名 → 统一类型名色
        val TYPE_DECL_KEY = TYPE_NAME_KEY                                            // 类型声明别名 → 统一类型名色
        val ENUM_NAME_KEY = TYPE_NAME_KEY                                            // 枚举名 → TS 类名观感（正文色）
        val ENUM_MEMBER_KEY = key("GX_ENUM_MEMBER", DefaultColors.INSTANCE_FIELD)    // 粉紫：枚举成员（TS 字段观感）
        // JSX 标签：平台无对应标准 key，沿用 JS.JSX_CLIENT_COMPONENT 的权威值。
        val JSX_TAG_KEY = coloredKey("GX_JSX_TAG", 0xAD6339, 0x9C9CFF)
        val JSX_ATTRIBUTE_KEY = key("GX_JSX_ATTRIBUTE", DefaultColors.INSTANCE_FIELD) // TS JSX 属性偏字段色
        // 括号/运算符：TS 观感是正文色，不再单独着色。
        val PAREN_KEY = key("GX_PAREN", DefaultColors.PARENTHESES)
        val BRACE_KEY = key("GX_BRACE", DefaultColors.BRACES)
        val BRACKET_KEY = key("GX_BRACKET", DefaultColors.BRACKETS)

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
