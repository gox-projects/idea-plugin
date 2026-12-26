// GxRemoveUnusedImportIntention：光标停在 import 行上，若该包在文件其余部分
// 没有以「pkg.」限定符形式出现，Alt+Enter 一键移除整行。
// 判定是纯词法启发式（剩余文本搜 "$pkg."）：字符串/注释里的出现会被误判为
// 已使用——保守方向（不误删真正使用的 import），与 IDE 意图的零风险预期一致。
package io.gox.idea.intention

import com.intellij.codeInsight.intention.PsiElementBaseIntentionAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement

class GxRemoveUnusedImportIntention : PsiElementBaseIntentionAction() {

    /** isAvailable 判定时记住的 import 行区间与包名；invoke 用。 */
    private var lineStart: Int = -1
    private var lineEnd: Int = -1
    private var pkg: String = ""

    override fun getText(): String = "Remove unused import '$pkg'"

    override fun getFamilyName(): String = "GoX"

    override fun isAvailable(project: Project, editor: Editor, element: PsiElement): Boolean {
        val file = element?.containingFile ?: return false
        if (file.virtualFile?.extension?.equals("gx", ignoreCase = true) != true) return false
        val text = file.viewProvider.document?.text ?: return false
        val offset = editor.caretModel.offset
        if (offset < 0 || offset > text.length) return false
        val ls = text.lastIndexOf('\n', (offset - 1).coerceAtLeast(0)).let { if (it < 0) 0 else it + 1 }
        val le = text.indexOf('\n', ls).let { if (it < 0) text.length else it }
        val line = text.substring(ls, le).trim()
        val m = Regex("""^import\s+"([A-Za-z_][A-Za-z0-9_/]*)"$""").find(line) ?: return false
        pkg = m.groupValues[1].substringAfterLast('/')
        // 其余文本里找 "$pkg." 限定符使用（简单包含判断，保守不误删）
        val rest = text.removeRange(ls, le)
        if (rest.contains("$pkg.")) return false
        lineStart = ls
        lineEnd = le
        return true
    }

    override fun invoke(project: Project, editor: Editor, element: PsiElement) {
        val file = element.containingFile ?: return
        val document = file.viewProvider.document ?: return
        val dm = PsiDocumentManager.getInstance(project)
        dm.commitDocument(document)
        val end = if (lineEnd < document.textLength) lineEnd + 1 else lineEnd
        document.deleteString(lineStart, end)
        dm.commitDocument(document)
    }

    override fun startInWriteAction(): Boolean = true
}
