package io.gox.idea.spell

import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.spellchecker.inspections.IdentifierSplitter
import com.intellij.spellchecker.tokenizer.TokenConsumer
import com.intellij.spellchecker.tokenizer.Tokenizer

/**
 * 标识符拼写 tokenizer（对齐 intellij-rust 的 RsNameIdentifierOwnerTokenizer）：
 *
 * - 整个标识符叶子交给 IdentifierSplitter 按 camelCase / snake_case 拆词
 *   （getUserrName → get / Userr / Name，Userr 报错）；
 * - useRename=true：与 intellij-rust 相同，拼写检查 quick fix 里带
 *   「Rename to…」重命名辅助；
 * - 关键字/内置类型由 Strategy 侧的词表过滤（原生树叶子匿名，
 *   只能靠 GoxSyntaxHighlighter 的语言词表判定），这里不重复判断。
 */
object GxIdentifierTokenizer : Tokenizer<PsiElement>() {

    private val IDENT = Regex("[A-Za-z_][A-Za-z0-9_]*")

    fun isIdentShape(text: String): Boolean = IDENT.matches(text)

    override fun tokenize(element: PsiElement, consumer: TokenConsumer) {
        val text = element.text
        if (!IDENT.matches(text)) return
        consumer.consumeToken(element, text, true, 0, TextRange.allOf(text), IdentifierSplitter.getInstance())
    }
}
