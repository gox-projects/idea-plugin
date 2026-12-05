package io.gox.idea.lang

import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.fileTypes.SyntaxHighlighter
import com.intellij.openapi.options.colors.AttributesDescriptor
import com.intellij.openapi.options.colors.ColorDescriptor
import com.intellij.openapi.options.colors.ColorSettingsPage
import com.intellij.openapi.util.IconLoader
import javax.swing.Icon

/**
 * 让 GoX 的语义高亮分类出现在
 * Settings | Editor | Color Scheme | GoX，用户可按需调整每种颜色。
 */
class GoxColorSettingsPage : ColorSettingsPage {

    override fun getDisplayName(): String = "GoX"

    override fun getIcon(): Icon = IconLoader.getIcon("/icons/gx.svg", GoxColorSettingsPage::class.java)

    override fun getHighlighter(): SyntaxHighlighter = GoxSyntaxHighlighter()

    override fun getDemoText(): String = listOf(
        "package main",
        "",
        "pub enum color { red, green, blue }",
        "type Status int",
        "",
        "type Point struct { X int; Y int }",
        "",
        "pub func greet(name string) string {",
        "    println(\"hi \" + name)",
        "    return <div class=\"stat\">{name}</div>",
        "}",
        "",
        "func main() {",
        "    p := Point{X: 1, Y: 2}",
        "    greet(\"gox\")",
        "}",
    ).joinToString("\n")

    override fun getAttributeDescriptors(): Array<AttributesDescriptor> = arrayOf(
        AttributesDescriptor("Keyword//关键字", GoxSyntaxHighlighter.KEYWORD_KEY),
        AttributesDescriptor("Constant//常量", GoxSyntaxHighlighter.CONSTANT_KEY),
        AttributesDescriptor("Identifier//标识符", GoxSyntaxHighlighter.IDENTIFIER_KEY),
        AttributesDescriptor("Function declaration//方法声明", GoxSyntaxHighlighter.FUNCTION_DECL_KEY),
        AttributesDescriptor("Function call//方法调用", GoxSyntaxHighlighter.FUNCTION_CALL_KEY),
        AttributesDescriptor("Type name//类型引用", GoxSyntaxHighlighter.TYPE_NAME_KEY),
        AttributesDescriptor("Built-in type//内置类型", GoxSyntaxHighlighter.BUILTIN_TYPE_KEY),
        AttributesDescriptor("Struct name//结构体名", GoxSyntaxHighlighter.STRUCT_NAME_KEY),
        AttributesDescriptor("Type declaration//类型声明", GoxSyntaxHighlighter.TYPE_DECL_KEY),
        AttributesDescriptor("Enum name//枚举名", GoxSyntaxHighlighter.ENUM_NAME_KEY),
        AttributesDescriptor("Enum member//枚举成员", GoxSyntaxHighlighter.ENUM_MEMBER_KEY),
        AttributesDescriptor("JSX tag//JSX 标签", GoxSyntaxHighlighter.JSX_TAG_KEY),
        AttributesDescriptor("JSX attribute//JSX 属性", GoxSyntaxHighlighter.JSX_ATTRIBUTE_KEY),
        AttributesDescriptor("String//字符串", GoxSyntaxHighlighter.STRING_KEY),
        AttributesDescriptor("Number//数字", GoxSyntaxHighlighter.NUMBER_KEY),
        AttributesDescriptor("Parentheses//小括号", GoxSyntaxHighlighter.PAREN_KEY),
        AttributesDescriptor("Brackets//中括号", GoxSyntaxHighlighter.BRACKET_KEY),
        AttributesDescriptor("Braces//大括号", GoxSyntaxHighlighter.BRACE_KEY),
        AttributesDescriptor("Operator//运算符", GoxSyntaxHighlighter.OPERATOR_KEY),
        AttributesDescriptor("Line comment//行注释", GoxSyntaxHighlighter.LINE_COMMENT_KEY),
        AttributesDescriptor("Block comment//块注释", GoxSyntaxHighlighter.BLOCK_COMMENT_KEY),
    )

    override fun getAdditionalHighlightingTagToDescriptorMap(): MutableMap<String, TextAttributesKey>? = null

    override fun getColorDescriptors(): Array<ColorDescriptor> = ColorDescriptor.EMPTY_ARRAY
}
