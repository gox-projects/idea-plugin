// GxSortImportsIntention：光标在 import 块（`import (` ... `)`）或连续单行
// import 上时，把导入行按包路径字母序排序（对齐 intellij-rust 的
// RsSortIntention「Sort import paths alphabetically」）。
//
// 纯文本行级实现：
//  - 块模式：向上找 `import (` 开行（途中只能是空行/注释/导入行），向下找 `)` 收行；
//  - 单行模式：当前行是 `import "path"`，向上下扩展连续导入行（注释打断即止）；
//  - 只在导入行位置之间重排整行内容（别名/注释随路径一起移动），非导入行
//    （空行/注释）保持原位；已有序时意图不可用（与 FlipComma 一致不显示无操作）。
package io.gox.idea.intention

import com.intellij.codeInsight.intention.PsiElementBaseIntentionAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement

class GxSortImportsIntention : PsiElementBaseIntentionAction() {

    /** isAvailable 判定时记录的替换区间与排序后文本；invoke 用。 */
    private var replaceStart: Int = -1
    private var replaceEnd: Int = -1
    private var replacement: String? = null

    override fun getText(): String = "Sort import paths alphabetically"

    override fun getFamilyName(): String = "GoX"

    override fun isAvailable(project: Project, editor: Editor, element: PsiElement): Boolean {
        val file = element?.containingFile ?: return false
        if (file.virtualFile?.extension?.equals("gx", ignoreCase = true) != true) return false
        val text = file.viewProvider.document?.text ?: return false
        val plan = computeSort(text, editor.caretModel.offset) ?: return false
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

    internal class SortPlan(val start: Int, val end: Int, val text: String)

    companion object {
        /** 导入行：可选 import 前缀、可选别名、必需引号路径、可选行尾注释。 */
        private val IMPORT_LINE = Regex("""^(\s*)(?:import\s+)?(?:(\w+)\s+)?"([^"]*)"\s*(//.*)?$""")
        private val BLOCK_OPEN = Regex("""^\s*import\s*\(\s*$""")
        private val BLOCK_CLOSE = Regex("""^\s*\)\s*$""")
        private val COMMENT_LINE = Regex("""^\s*(//|/\*|\*).*$""")

        internal fun computeSort(text: CharSequence, caret: Int): SortPlan? {
            if (caret < 0 || caret > text.length) return null
            val lines = text.toString().split('\n')
            val lineStarts = ArrayList<Int>(lines.size)
            var acc = 0
            for (l in lines) { lineStarts.add(acc); acc += l.length + 1 }
            var caretLine = lines.indices.lastOrNull { lineStarts[it] <= caret } ?: return null

            // 定位排序范围 [first, last]（闭区间行号）
            val range = locate(lines, caretLine) ?: return null

            // 收集范围内的导入行；块内的别名行/裸路径行都认
            val importLines = ArrayList<Int>()
            for (l in range.first..range.last) {
                if (IMPORT_LINE.matches(lines[l])) importLines.add(l)
            }
            if (importLines.size < 2) return null
            val paths = importLines.map { IMPORT_LINE.matchEntire(lines[it])!!.groupValues[3] }
            val sorted = importLines.zip(paths).sortedBy { it.second }.map { it.first }
            if (sorted == importLines) return null // 已有序：不显示无操作意图

            // 只在导入行位置之间重排整行内容；缩进取目标位置原行的缩进
            val out = ArrayList<String>(range.last - range.first + 1)
            var sortedCursor = 0
            for (l in range.first..range.last) {
                val original = lines[l]
                val isImport = IMPORT_LINE.matches(original)
                if (!isImport) { out.add(original); continue }
                val sourceLine = lines[sorted[sortedCursor++]]
                val indent = IMPORT_LINE.matchEntire(original)!!.groupValues[1]
                out.add(indent + sourceLine.trim())
            }
            val start = lineStarts[range.first]
            val end = lineStarts[range.last] + lines[range.last].length
            return SortPlan(start, end, out.joinToString("\n"))
        }

        /** 定位排序范围；光标既不在 import 块内也不在连续导入行上 → null。 */
        private fun locate(lines: List<String>, caretLine: Int): IntRange? {
            // 块模式：向上找 `import (`，途中只允许空行/注释/导入行；
            // 撞到其他语句则断开（可能只是独立导入行，落到单行模式）
            var open = -1
            var l = caretLine
            while (l >= 0) {
                val line = lines[l]
                if (BLOCK_OPEN.matches(line)) { open = l; break }
                val isContent = line.isBlank() || COMMENT_LINE.matches(line) || IMPORT_LINE.matches(line)
                if (l != caretLine && !isContent) break
                l--
            }
            if (open >= 0) {
                var close = -1
                var d = open + 1
                while (d < lines.size) {
                    if (BLOCK_CLOSE.matches(lines[d])) { close = d; break }
                    val isInner = lines[d].isBlank() || COMMENT_LINE.matches(lines[d]) || IMPORT_LINE.matches(lines[d])
                    if (!isInner) return null
                    d++
                }
                if (close >= open + 2 && caretLine in open..close) return open + 1..close - 1
                return null
            }
            // 单行模式：当前行必须是导入行，向上下扩展连续导入行
            if (!IMPORT_LINE.matches(lines[caretLine])) return null
            var first = caretLine
            while (first - 1 >= 0 && IMPORT_LINE.matches(lines[first - 1])) first--
            var last = caretLine
            while (last + 1 < lines.size && IMPORT_LINE.matches(lines[last + 1])) last++
            return first..last
        }
    }
}
