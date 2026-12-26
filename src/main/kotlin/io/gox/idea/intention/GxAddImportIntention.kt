// GxAddImportIntention：光标停在未导入的 std 包限定符上（fmt.Println 的 fmt），
// Alt+Enter 一键补 import 行。只在「光标是已知 std 包名 + 紧跟点号 + 确实未导入」
// 时可用——零猜测，判定全部本地完成，无 JNI/语义依赖。
package io.gox.idea.intention

import com.intellij.codeInsight.intention.PsiElementBaseIntentionAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement

class GxAddImportIntention : PsiElementBaseIntentionAction() {

    companion object {
        /** 常用 std 包白名单（不含点号子包；跨包语义归 gox-core 语义层职责）。 */
        val STD_PACKAGES: Set<String> = setOf(
            "fmt", "strings", "time", "errors", "os", "sort", "strconv", "math",
            "unicode", "io", "bufio", "bytes", "sync", "regexp", "path", "context",
            "runtime", "reflect", "net", "crypto", "hash", "log",
        )
    }

    /** isAvailable 判定时记住的包名；getText 用它出菜单文案。 */
    private var rememberedPackage: String? = null

    override fun getText(): String =
        rememberedPackage?.let { "Import '$it'" } ?: "Add import"

    override fun getFamilyName(): String = "GoX"

    override fun isAvailable(project: Project, editor: Editor, element: PsiElement): Boolean {
        val file = element?.containingFile ?: return false
        if (file.virtualFile?.extension?.equals("gx", ignoreCase = true) != true) return false
        val document = file.viewProvider.document ?: return false
        val text = document.text
        val offset = editor.caretModel.offset
        if (offset < 0 || offset > text.length) return false
        // 光标处的标识符边界（不依赖 PSI 叶子类型：原生树/降级树都适用）。
        var s = offset
        while (s > 0 && text[s - 1].isLetterOrDigit()) s--
        var e = offset
        while (e < text.length && text[e].isLetterOrDigit()) e++
        if (s == e) return false
        val pkg = text.substring(s, e)
        if (pkg !in STD_PACKAGES) return false
        // 必须是「限定符」位置：后面跳过空白紧跟点号。
        var q = e
        while (q < text.length && text[q] == ' ') q++
        if (q >= text.length || text[q] != '.') return false
        // 确实未导入。
        if (text.contains("\"$pkg\"")) return false
        rememberedPackage = pkg
        return true
    }

    override fun invoke(project: Project, editor: Editor, element: PsiElement) {
        val file = element.containingFile ?: return
        val document = file.viewProvider.document ?: return
        val pkg = rememberedPackage ?: return
        val text = document.text
        val insertAt = findInsertOffset(text)
        val dm = PsiDocumentManager.getInstance(project)
        dm.commitDocument(document)
        document.insertString(insertAt, "import \"$pkg\"\n")
        dm.commitDocument(document)
        rememberedPackage = null
    }

    /** import 行插入点：已有单行 import 区尾行之后；否则 package 行之后。 */
    private fun findInsertOffset(text: String): Int {
        val lines = text.split("\n")
        var lastImport = -1
        var pkgLine = -1
        for ((i, l) in lines.withIndex()) {
            val t = l.trim()
            if (t.startsWith("import \"") || t.startsWith("import (")) lastImport = i
            if (t.startsWith("package ")) pkgLine = i
        }
        val anchorLine = if (lastImport >= 0) lastImport else pkgLine
        if (anchorLine < 0) return 0
        return lines.subList(0, anchorLine + 1).sumOf { it.length + 1 }
    }

    override fun startInWriteAction(): Boolean = true
}
