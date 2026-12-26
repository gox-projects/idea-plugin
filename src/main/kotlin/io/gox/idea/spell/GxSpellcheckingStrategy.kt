package io.gox.idea.spell

import com.intellij.psi.PsiComment
import com.intellij.psi.PsiElement
import com.intellij.spellchecker.inspections.CommentSplitter
import com.intellij.spellchecker.inspections.TextSplitter
import com.intellij.spellchecker.tokenizer.SpellcheckingStrategy
import com.intellij.spellchecker.tokenizer.Tokenizer
import com.intellij.spellchecker.tokenizer.TokenizerBase
import dev.remotepsi.psi.RemotePsiContext
import dev.remotepsi.psi.RemoteTypeIds
import io.gox.idea.lang.GoxSyntaxHighlighter
import io.gox.idea.nativepsi.GxNativeElementTypes

/**
 * GoX/RemotePSI 的拼写检查策略（对齐 intellij-rust 的低噪声形态）。
 *
 * 只对【自然语言内容】做拼写检查：
 *   - 注释（行注释与块注释）：CommentTokenizer 剥掉注释标记后按自然语言切词；
 *   - 字符串字面量（含引号整体交给 TextSplitter，引号/转义本身不产词）。
 *
 * 标识符、关键字、操作符一概【跳过】：代码词（fmt / println / pub / gx 等）
 * 不是英文词典词，逐个标红是持续噪音；成熟语言插件同样默认不检查标识符。
 *
 * 两条 PSI 路径都要接住：
 *   - GoX 降级树（GoxLexer token：LINE_COMMENT/BLOCK_COMMENT/STRING）；
 *   - RemotePSI 原生树（快照叶子是匿名 TYPE_<compatKind>，按 RemoteTypeIds 判
 *     TYPE_COMMENT / TYPE_LITERAL；LITERAL 还须文本以引号开头，排除数字字面量）。
 */
class GxSpellcheckingStrategy : SpellcheckingStrategy() {

    companion object {
        /** 字符串叶子：整叶子交给平台 TextSplitter（词法切词、按词典过滤由引擎负责）。 */
        private val STRING_TOKENIZER: Tokenizer<PsiElement> =
            TokenizerBase.create<PsiElement>(TextSplitter.getInstance())

        /** 注释叶子：CommentSplitter 在平台注释词法（滤 HTML 标签）上切词；// 与块注释标记不含字母，天然不产词。 */
        private val COMMENT_TOKENIZER: Tokenizer<PsiElement> =
            TokenizerBase.create<PsiElement>(CommentSplitter.getInstance())

        private fun isQuote(c: Char): Boolean = c == '"' || c == '\'' || c == '`'
    }

    override fun getTokenizer(element: PsiElement): Tokenizer<*> {
        // 平台默认形态兜底：真 PsiComment（比如注入语言树里冒出来的）按平台注释管线走。
        if (element is PsiComment) return COMMENT_TOKENIZER

        val nodeType = element.node?.elementType ?: return EMPTY_TOKENIZER

        // 路径 1：GoX 降级树（GoxLexer）+ GX_TOK_* 原生树（GxNativeElementTypes）。
        if (nodeType === GoxSyntaxHighlighter.LINE_COMMENT ||
            nodeType === GoxSyntaxHighlighter.BLOCK_COMMENT ||
            nodeType === GxNativeElementTypes.leaf("COMMENT")
        ) return COMMENT_TOKENIZER
        if (nodeType === GoxSyntaxHighlighter.STRING) return STRING_TOKENIZER

        // 路径 2：RemotePSI 原生树——快照叶子是匿名 TYPE_<compatKind>。
        val typeId = RemotePsiContext.typeIdOf(element)
        if (typeId == RemoteTypeIds.TYPE_COMMENT) return COMMENT_TOKENIZER
        if (typeId == RemoteTypeIds.TYPE_LITERAL && element.text.isNotEmpty() && isQuote(element.text[0])) {
            return STRING_TOKENIZER
        }

        return EMPTY_TOKENIZER
    }
}
