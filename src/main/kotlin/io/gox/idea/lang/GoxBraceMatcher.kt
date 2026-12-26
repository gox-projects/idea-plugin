package io.gox.idea.lang

import com.intellij.lang.BracePair
import com.intellij.lang.PairedBraceMatcher
import com.intellij.psi.PsiFile
import com.intellij.psi.tree.IElementType

/**
 * GoX 语言（词法层）括号匹配。
 *
 * 编辑器括号匹配按【token 的语言】解析配对器（BraceMatchingUtil.getBraceMatcher
 * → tokenType.getLanguage()）：.gx 编辑器高亮 token 是 GX_*（GoX 语言），因此
 * RemotePSI 的 RemoteBraceMatcher（RPSI_* token）不会被用到。此实现复用同一
 * 配对语义，但 pairs 用 GoxSyntaxHighlighter 的 GX_* token 类型。
 */
class GoxBraceMatcher : PairedBraceMatcher {
    override fun getPairs(): Array<BracePair> = PAIRS

    override fun isPairedBracesAllowedBeforeType(lbraceType: IElementType, contextType: IElementType?): Boolean = true

    override fun getCodeConstructStart(file: PsiFile, openingBraceOffset: Int): Int = openingBraceOffset

    companion object {
        private val PAIRS = arrayOf(
            BracePair(GoxSyntaxHighlighter.BRACE, GoxSyntaxHighlighter.BRACE, true),
            BracePair(GoxSyntaxHighlighter.PAREN, GoxSyntaxHighlighter.PAREN, true),
            BracePair(GoxSyntaxHighlighter.BRACKET, GoxSyntaxHighlighter.BRACKET, true),
        )
    }
}
