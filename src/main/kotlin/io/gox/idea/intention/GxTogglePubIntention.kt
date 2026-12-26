// GxTogglePubIntention：光标在 func/type/struct 等声明的 pub 修饰符或声明关键字上，
// Alt+Enter 一键加/移除 pub 访问修饰符（intellij-rust 同型：修饰符切换意图）。
// 判定全部本地词法完成：声明行首为 "pub " 则移除，否则在该行前插入。
package io.gox.idea.intention

import com.intellij.codeInsight.intention.PsiElementBaseIntentionAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement

class GxTogglePubIntention : PsiElementBaseIntentionAction() {

    companion object {
        /** 可加 pub 的声明关键字（与语言关键字集同步的子集：可导出声明）。 */
        val DECL_KEYWORDS: Set<String> = setOf("func", "type", "struct", "interface", "enum", "const", "var", "let")
    }

    /** isAvailable 判定结果；getText 用它出菜单文案。true = 当前将移除 pub。 */
    private var removing: Boolean = false

    override fun getText(): String = if (removing) "Remove 'pub' modifier" else "Add 'pub' modifier"

    override fun getFamilyName(): String = "GoX"

    override fun isAvailable(project: Project, editor: Editor, element: PsiElement): Boolean {
        val file = element?.containingFile ?: return false
        if (file.virtualFile?.extension?.equals("gx", ignoreCase = true) != true) return false
        val text = file.viewProvider.document?.text ?: return false
        val offset = editor.caretModel.offset
        if (offset < 0 || offset > text.length) return false
        val lineStart = text.lastIndexOf('\n', (offset - 1).coerceAtLeast(0)).let { if (it < 0) 0 else it + 1 }
        val line = text.substring(lineStart, text.indexOf('\n', lineStart).let { if (it < 0) text.length else it }).trimStart()
        return when {
            line.startsWith("pub ") && isDeclLine(line.removePrefix("pub ").trimStart()) -> { removing = true; true }
            isDeclLine(line) -> { removing = false; true }
            else -> false
        }
    }

    private fun isDeclLine(line: String): Boolean =
        DECL_KEYWORDS.any { line.startsWith("$it ") || line.startsWith("$it(") || line == it }

    override fun invoke(project: Project, editor: Editor, element: PsiElement) {
        val file = element.containingFile ?: return
        val document = file.viewProvider.document ?: return
        val text = document.text
        val offset = editor.caretModel.offset
        val lineStart = text.lastIndexOf('\n', (offset - 1).coerceAtLeast(0)).let { if (it < 0) 0 else it + 1 }
        // 找声明行（含缩进）的第一个非空白字符位置
        var contentStart = lineStart
        while (contentStart < text.length && text[contentStart].isWhitespace() && text[contentStart] != '\n') contentStart++
        val dm = PsiDocumentManager.getInstance(project)
        dm.commitDocument(document)
        if (removing) {
            document.deleteString(contentStart, contentStart + "pub ".length)
        } else {
            document.insertString(contentStart, "pub ")
        }
        dm.commitDocument(document)
    }

    override fun startInWriteAction(): Boolean = true
}
