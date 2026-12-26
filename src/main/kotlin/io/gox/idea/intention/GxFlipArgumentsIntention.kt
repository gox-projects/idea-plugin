// GxFlipArgumentsIntention：光标在函数/方法调用的实参列表内时，交换与光标
// 相邻的两个实参（对齐 intellij-rust 的 RsFlipArgumentsIntention / 平台的
// FlipCommaIntention 语义）。
//
// 纯词法实现（GoxLexer token 流，零 PSI/JNI 假设，双树路径通用）：
//  - 找内层包含光标 token 的 '(' ... ')'（字符串/注释是单 token，天然不干扰）；
//  - 顶层逗号切元素段；光标恰在逗号上 → 交换逗号两侧元素（FlipComma 语义）；
//    光标在某元素内 → 优先与下一个元素交换，最后一个元素则与前一个交换；
//  - 交换时保留各元素外围空白结构（多行调用缩进不乱）。
package io.gox.idea.intention

import com.intellij.codeInsight.intention.PsiElementBaseIntentionAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import io.gox.idea.editing.GxSourceScanner
import io.gox.idea.lang.GoxSyntaxHighlighter

class GxFlipArgumentsIntention : PsiElementBaseIntentionAction() {

    /** isAvailable 判定时记录的替换区间与交换后文本；invoke 用。 */
    private var replaceStart: Int = -1
    private var replaceEnd: Int = -1
    private var replacement: String? = null

    override fun getText(): String = "Flip arguments"

    override fun getFamilyName(): String = "GoX"

    override fun isAvailable(project: Project, editor: Editor, element: PsiElement): Boolean {
        val file = element?.containingFile ?: return false
        if (file.virtualFile?.extension?.equals("gx", ignoreCase = true) != true) return false
        val text = file.viewProvider.document?.text ?: return false
        val plan = computeFlip(text, editor.caretModel.offset) ?: return false
        replaceStart = plan.start
        replaceEnd = plan.end
        replacement = plan.text
        return true
    }

    override fun invoke(project: Project, editor: Editor, element: PsiElement) {
        val document = element.containingFile?.viewProvider?.document ?: return
        val newText = replacement ?: return
        if (replaceStart < 0 || replaceEnd > document.textLength) return
        val dm = PsiDocumentManager.getInstance(project)
        dm.commitDocument(document)
        document.replaceString(replaceStart, replaceEnd, newText)
        dm.commitDocument(document)
    }

    override fun startInWriteAction(): Boolean = true

    internal class FlipPlan(val start: Int, val end: Int, val text: String)

    companion object {
        /**
         * 纯函数：返回替换计划，不可用时 null。caret 落在 token 边界/空白上时
         * 归属其后第一个 token（恰落在逗号起点即视为「光标在逗号上」）。
         */
        internal fun computeFlip(text: CharSequence, caretRaw: Int): FlipPlan? {
            if (caretRaw < 0 || caretRaw > text.length || text.isEmpty()) return null
            val tokens = GxSourceScanner.lex(text)
            if (tokens.isEmpty()) return null
            // 焦点 token：包含 caret 的非空白 token；caret 在空白/边界上取其后第一个
            var focus = tokens.indexOfFirst {
                it.start <= caretRaw && caretRaw < it.end && !it.isIgnorable()
            }
            if (focus < 0) {
                focus = tokens.indexOfFirst { it.start >= caretRaw && !it.isIgnorable() }
                if (focus < 0) return null
            }
            // 向左找内层包含焦点 token 的 '('：')' 计深度，'(' 深度 0 即命中；
            // 命中前的语句边界（; = := { } func）说明光标不在任何实参列表内
            var depth = 0
            var lp = -1
            var i = focus - 1
            while (i >= 0) {
                val t = tokens[i]
                if (t.isIgnorable()) { i--; continue }
                val tx = t.text(text)
                val openParen = t.type == GoxSyntaxHighlighter.PAREN && tx == "("
                val closeParen = t.type == GoxSyntaxHighlighter.PAREN && tx == ")"
                when {
                    closeParen -> depth++
                    openParen ->
                        if (depth == 0) { lp = i; break } else depth--
                    t.type == GoxSyntaxHighlighter.BRACE && depth == 0 -> return null
                    t.type == GoxSyntaxHighlighter.OPERATOR && depth == 0 &&
                        (tx == ";" || tx == "=" || tx == ":=") -> return null
                    t.type == GoxSyntaxHighlighter.FUNCTION_KEYWORD -> return null
                }
                i--
            }
            if (lp < 0) return null
            val close = GxSourceScanner.matchingCloseIndex(tokens, text, lp)
            if (close < 0 || focus <= lp || focus > close) return null

            // 顶层逗号（括号深度 0）
            val commas = ArrayList<Int>()
            var k = lp + 1
            while (k < close) {
                val t = tokens[k]
                if (!t.isIgnorable() && t.type == GoxSyntaxHighlighter.OPERATOR &&
                    t.text(text) == "," && GxSourceScanner.parenDepth(tokens, text, lp + 1, k) == 0
                ) commas.add(k)
                k++
            }
            val m = commas.size
            // 元素文本区间（offset）：右边界在逗号/收括号之前，不含外围收尾空白
            fun elemStart(n: Int): Int =
                if (n == 0) tokens[lp].end else tokens[commas[n - 1]].end
            fun elemEnd(n: Int): Int =
                if (n == m) tokens[close].start else tokens[commas[n]].start
            fun coreOf(n: Int): String = text.substring(elemStart(n), elemEnd(n)).trim()

            // 选交换伙伴：优先另一侧相邻元素，其核为空（如尾逗号后的空尾段）则退回本侧相邻元素
            fun partnerOf(idx: Int, preferNext: Boolean): Int? {
                val next = idx + 1
                val prev = idx - 1
                val first = if (preferNext) next else prev
                val second = if (preferNext) prev else next
                for (cand in listOf(first, second)) {
                    if (cand in 0..m && coreOf(cand).isNotEmpty()) return cand
                }
                return null
            }

            // 光标所在元素编号：恰在顶层逗号上 → 逗号两侧元素互换（FlipComma 语义）
            val commaIdx = commas.indexOf(focus)
            val pair: Pair<Int, Int>? = if (commaIdx >= 0) {
                val right = partnerOf(commaIdx, preferNext = true)
                if (right != null && right != commaIdx) commaIdx to right else null
            } else {
                val idx = commas.count { it < focus }
                val right = partnerOf(idx, preferNext = true)
                if (right != null && right != idx) idx to right else null
            }
            if (pair == null) return null
            val left = pair.first
            val right = pair.second

            val lo = minOf(left, right)
            val hi = maxOf(left, right)
            val start = elemStart(lo)
            val end = elemEnd(hi)
            val segLo = text.substring(start, elemEnd(lo))
            val segHi = text.substring(elemStart(hi), end)
            val coreLo = segLo.trim()
            val coreHi = segHi.trim()
            if (coreLo.isEmpty() || coreHi.isEmpty()) return null
            val leadLo = segLo.substring(0, segLo.indexOf(coreLo))
            val trailLo = segLo.substring(leadLo.length + coreLo.length)
            val leadHi = segHi.substring(0, segHi.indexOf(coreHi))
            val trailHi = segHi.substring(leadHi.length + coreHi.length)
            val newText = leadLo + coreHi + trailLo + "," + leadHi + coreLo + trailHi
            return FlipPlan(start, end, newText)
        }
    }
}
