// GoX 关键字/内置类型/常量补全：打字即有基础提示（对齐成熟插件形态）。
//
// 双路径注册（GoX 降级树 + RemotePSI 原生树）：
//   - 降级树（JNI/gxserver 不可用）：这是唯一候选来源；
//   - 原生树：语义补全（gxserver 计算成员/符号）为主，本类补充内置类型
//     （string/int/bool…）——后端关键字表不含它们，前缀过滤去重。
//
// 低噪声守卫（suppressContext）：字符串/注释内、点号成员位不提示关键字。
package io.gox.idea.lang

import com.intellij.codeInsight.completion.CompletionContributor
import com.intellij.codeInsight.completion.CompletionParameters
import com.intellij.codeInsight.completion.CompletionResultSet
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.psi.PsiFile
import com.intellij.psi.TokenType

class GoxKeywordCompletionContributor : CompletionContributor() {

    override fun fillCompletionVariants(parameters: CompletionParameters, result: CompletionResultSet) {
        val file = parameters.originalFile
        if (file.language.id != GoxLanguage.INSTANCE.id && file.language.id != REMOTE_PSI_ID) return
        if (suppressContext(file, parameters.offset)) return
        val matcher = result.prefixMatcher
        val builtin = GoxSyntaxHighlighter.BUILTIN_TYPES
        for (word in GoxSyntaxHighlighter.KEYWORDS + builtin + GoxSyntaxHighlighter.CONSTANTS) {
            if (!matcher.prefixMatches(word)) continue
            val el = if (word in builtin) {
                LookupElementBuilder.create(word).withTypeText("builtin type", true)
            } else {
                LookupElementBuilder.create(word)
            }
            result.addElement(el)
        }
    }

    /**
     * 低噪声守卫：以下位置不提示关键字（纯 PSI 位置判定，双树通用）：
     *   - 字符串/注释/坏字符叶子内；
     *   - 点号成员位（x.）——成员补全是语义层职责，关键字在这里是噪音。
     */
    internal fun suppressContext(file: PsiFile, offset: Int): Boolean {
        val text = file.text
        if (offset > 0 && offset <= text.length && text[offset - 1] == '.') return true
        val leaf = file.findElementAt((offset - 1).coerceAtLeast(0)) ?: return false
        return when (leaf.node?.elementType) {
            GoxSyntaxHighlighter.STRING, GoxSyntaxHighlighter.LINE_COMMENT,
            GoxSyntaxHighlighter.BLOCK_COMMENT, TokenType.BAD_CHARACTER -> true
            else -> false
        }
    }

    companion object {
        private const val REMOTE_PSI_ID = "RemotePSI"
    }
}
