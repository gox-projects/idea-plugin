package io.gox.idea.spell

import com.intellij.psi.PsiComment
import com.intellij.psi.PsiElement
import com.intellij.spellchecker.inspections.CommentSplitter
import com.intellij.spellchecker.inspections.PlainTextSplitter
import com.intellij.spellchecker.tokenizer.SpellcheckingStrategy
import com.intellij.spellchecker.tokenizer.Tokenizer
import com.intellij.spellchecker.tokenizer.TokenizerBase
import dev.remotepsi.psi.RemotePsiContext
import dev.remotepsi.psi.RemoteTypeIds
import io.gox.idea.lang.GoxParserDefinition
import io.gox.idea.lang.GoxSyntaxHighlighter
import io.gox.idea.nativepsi.GxNativeElementTypes

/**
 * GoX/RemotePSI 的拼写检查策略（形态对齐 intellij-rust 的 RsSpellcheckingStrategy）：
 *
 * - 注释：CommentSplitter 按自然语言切词（// 与块注释标记不含字母，天然不产词）；
 * - 字符串：[GxStringLiteralTokenizer] 转义 + 插值感知（"W\u006Fdlr" 报 Wodlr、
 *   "helo ${userrName}" 只报 helo 不报插值里的代码词）；
 * - 标识符：[GxIdentifierTokenizer] 按 camelCase/snake_case 拆词检查（getUserrName
 *   报 Userr）——语言词（关键字/内置类型/常量）由词表过滤，语言专属词由
 *   [GxBundledDictionaryProvider] 的 gx.dic 兜底；
 * - JSX 文本：原生树 TYPE_JSX_TEXT 是自然语言，按纯文本检查。
 *
 * 双 PSI 路径：GoX 降级树（GoxLexer token）+ RemotePSI 原生树（匿名
 * TYPE_<compatKind> 叶子按 RemoteTypeIds 判定）。
 * 复合节点一律 EMPTY——绝不能把整个函数体当自然语言检查。
 */
class GxSpellcheckingStrategy : SpellcheckingStrategy() {

    companion object {
        /** 注释叶子：CommentSplitter 在平台注释词法（滤 HTML 标签）上切词。 */
        private val COMMENT_TOKENIZER: Tokenizer<PsiElement> =
            TokenizerBase.create<PsiElement>(CommentSplitter.getInstance())

        /** JSX 文本等自然语言叶子：纯文本切词。 */
        private val TEXT_TOKENIZER: Tokenizer<PsiElement> =
            TokenizerBase.create<PsiElement>(PlainTextSplitter.getInstance())

        /** 语言词表：关键字 + 常量 + 内置类型。这些词不是用户标识符，跳过检查。 */
        private val LANGUAGE_WORDS: Set<String> =
            GoxSyntaxHighlighter.KEYWORDS +
                GoxSyntaxHighlighter.CONSTANTS +
                GoxSyntaxHighlighter.BUILTIN_TYPES

        private fun isQuote(c: Char): Boolean = c == '"' || c == '\'' || c == '`'
    }

    /** 字符串叶子分型：引号包裹 → 字符串；数字 → 非；模板静态段（无引号非 ident）→ 字符串。 */
    private fun isGxLiteral(element: PsiElement): Boolean {
        val text = element.text
        if (text.isEmpty()) return false
        return when {
            isQuote(text[0]) -> true
            text[0].isDigit() || GxIdentifierTokenizer.isIdentShape(text) -> false
            else -> true
        }
    }

    /**
     * 平台 scope 分类的语言钩子：Grazie 的 processComments / processLiterals 开关
     * 按 isComment / isLiteral 分域。不能靠 ParserDefinition 声明实现（在
     * RemoteAstParserDefinition 上声明 comment/string token 会改变 PsiBuilder
     * 建树行为，折叠/查找引用/重命名的 byId 映射全断，2026.2 实测），只能在
     * 策略层覆写。
     */
    override fun isComment(element: PsiElement): Boolean {
        val type = element.node?.elementType
        if (type === GoxSyntaxHighlighter.LINE_COMMENT ||
            type === GoxSyntaxHighlighter.BLOCK_COMMENT ||
            type === GxNativeElementTypes.leaf("COMMENT") ||
            element is PsiComment
        ) return true
        return RemotePsiContext.typeIdOf(element) == RemoteTypeIds.TYPE_COMMENT || super.isComment(element)
    }

    override fun isLiteral(element: PsiElement): Boolean {
        if (element.node?.elementType === GoxSyntaxHighlighter.STRING) return true
        if (RemotePsiContext.typeIdOf(element) == RemoteTypeIds.TYPE_LITERAL && isGxLiteral(element)) return true
        return super.isLiteral(element)
    }

    override fun getTokenizer(element: PsiElement): Tokenizer<*> {
        // 平台默认形态兜底：真 PsiComment（注入语言树等）按平台注释管线走。
        if (element is PsiComment) return COMMENT_TOKENIZER

        val node = element.node ?: return EMPTY_TOKENIZER
        // 复合节点守卫：拼写检查只发生在叶子（防整块复合节点文本被当自然语言）
        if (node.firstChildNode != null) return EMPTY_TOKENIZER
        val type = node.elementType

        // ---- 路径 1：GoX 降级树（GoxLexer）+ GX_TOK_* 原生树（GxNativeElementTypes） ----
        if (type === GoxSyntaxHighlighter.LINE_COMMENT ||
            type === GoxSyntaxHighlighter.BLOCK_COMMENT ||
            type === GxNativeElementTypes.leaf("COMMENT")
        ) return COMMENT_TOKENIZER
        if (type === GoxSyntaxHighlighter.STRING) return GxStringLiteralTokenizer
        if (type in GoxParserDefinition.NAME_TOKENS) {
            if (element.text !in LANGUAGE_WORDS) return GxIdentifierTokenizer
            return EMPTY_TOKENIZER
        }

        // ---- 路径 2：RemotePSI 原生树——快照叶子是匿名 TYPE_<compatKind> ----
        val typeId = RemotePsiContext.typeIdOf(element)
        when (typeId) {
            RemoteTypeIds.TYPE_COMMENT -> return COMMENT_TOKENIZER
            RemoteTypeIds.TYPE_JSX_TEXT -> return TEXT_TOKENIZER
            RemoteTypeIds.TYPE_LITERAL -> return literalTokenizer(element.text)
            else -> Unit
        }

        // 其余匿名叶子：文本是标识符形状且不是语言词 → 用户标识符（intellij-rust 同款检查）
        val text = element.text
        if (typeId > 0 && GxIdentifierTokenizer.isIdentShape(text) && text !in LANGUAGE_WORDS) {
            return GxIdentifierTokenizer
        }
        return EMPTY_TOKENIZER
    }

    /** TYPE_LITERAL 叶子分型：引号/模板静态段 → 字符串；数字 → 跳过；标识符形状 → 标识符。 */
    private fun literalTokenizer(text: String): Tokenizer<*> {
        if (text.isEmpty()) return EMPTY_TOKENIZER
        return when {
            isQuote(text[0]) -> GxStringLiteralTokenizer
            text[0].isDigit() -> EMPTY_TOKENIZER
            GxIdentifierTokenizer.isIdentShape(text) ->
                if (text in LANGUAGE_WORDS) EMPTY_TOKENIZER else GxIdentifierTokenizer
            // 模板字符串静态段（无引号包裹的自然文本）
            else -> GxStringLiteralTokenizer
        }
    }
}
