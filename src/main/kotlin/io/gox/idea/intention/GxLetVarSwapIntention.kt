// GxLetToVarIntention / GxVarToLetIntention：光标在 let/var 声明关键字上时一键互换。
// GoX 里 let 与 var 都声明变量（VAR_DECL / LET_DECL 两种协议节点），切换是纯
// Document 级单 token 替换——零 JNI、零 PSI 结构假设，双树路径通用。
package io.gox.idea.intention

import com.intellij.codeInsight.intention.PsiElementBaseIntentionAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement

/** let → var。 */
class GxLetToVarIntention : GxKeywordSwapIntention("let", "var")

/** var → let。 */
class GxVarToLetIntention : GxKeywordSwapIntention("var", "let")

/** 声明关键字互换基类：光标处必须正是 from 关键字 token（词边界完整匹配）。 */
abstract class GxKeywordSwapIntention(
    private val from: String,
    private val to: String,
) : PsiElementBaseIntentionAction() {

    override fun getText(): String = "Replace '$from' with '$to'"

    override fun getFamilyName(): String = "GoX"

    override fun isAvailable(project: Project, editor: Editor, element: PsiElement): Boolean {
        val file = element?.containingFile ?: return false
        if (file.virtualFile?.extension?.equals("gx", ignoreCase = true) != true) return false
        val text = file.viewProvider.document?.text ?: return false
        val offset = editor.caretModel.offset
        if (offset < 0 || offset >= text.length) return false
        // 光标处的标识符边界必须完整覆盖 from 关键字（停在关键字中间也认）
        var s = offset
        while (s > 0 && (text[s - 1].isLetterOrDigit() || text[s - 1] == '_')) s--
        var e = offset
        while (e < text.length && (text[e].isLetterOrDigit() || text[e] == '_')) e++
        if (text.substring(s, e) != from) return false
        // 必须是声明位置：前一个非空白 token 不能是 '.' 或其他表达式上下文
        var p = s - 1
        while (p >= 0 && text[p].isWhitespace()) p--
        if (p >= 0 && (text[p] == '.' || text[p] == '_')) return false
        return true
    }

    override fun invoke(project: Project, editor: Editor, element: PsiElement) {
        val file = element.containingFile ?: return
        val document = file.viewProvider.document ?: return
        val text = document.text
        val offset = editor.caretModel.offset
        var s = offset
        while (s > 0 && (text[s - 1].isLetterOrDigit() || text[s - 1] == '_')) s--
        var e = offset
        while (e < text.length && (text[e].isLetterOrDigit() || text[e] == '_')) e++
        val dm = PsiDocumentManager.getInstance(project)
        dm.commitDocument(document)
        document.replaceString(s, e, to)
        dm.commitDocument(document)
    }

    override fun startInWriteAction(): Boolean = true
}
