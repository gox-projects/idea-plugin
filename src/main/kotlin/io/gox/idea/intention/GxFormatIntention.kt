// GoX 意图（ intentions / Alt+Enter）。
//
// 两个意图都是 Document 级编辑（与 GxExternalFormatProcessor 同一套纪律：
// 只写 Document 触发平台 reparse，原生 PSI 树自适应重建）：
//  1) GxFormatIntention：全文交给 gox-core Format（与 VSCode LSP / gox fmt 同源）；
//  2) GxAddImportIntention：光标停在未导入的 std 包限定符（fmt.Println 的 fmt）上
//     时补 import 行——不猜测、不跨文件，只在「确实缺 import 且是已知 std 包」时可用。
package io.gox.idea.intention

import com.intellij.codeInsight.intention.PsiElementBaseIntentionAction
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.psi.PsiElement
import io.gox.idea.nativebridge.GxNativeBridge

class GxFormatIntention : PsiElementBaseIntentionAction() {

    override fun getText(): String = "Reformat with gox fmt"
    override fun getFamilyName(): String = "GoX"

    override fun isAvailable(project: Project, editor: Editor, element: PsiElement): Boolean {
        val file = element?.containingFile ?: return false
        if (file.virtualFile?.extension?.equals("gx", ignoreCase = true) != true) return false
        // 保持 isAvailable 便宜：不跑 JNI（真实 changed 由 invoke 判断）。
        return GxNativeBridge.available && file.viewProvider.document != null
    }

    override fun invoke(project: Project, editor: Editor, element: PsiElement) {
        val file = element.containingFile ?: return
        val vf = file.virtualFile ?: return
        val document = file.viewProvider.document ?: return
        val src = document.text
        val result = GxNativeBridge.format(src) ?: return
        if (!result.changed || result.text == src) return
        // 写入纪律：Document.setText 触发平台 reparse（AST 与文本一致）；
        // 真实磁盘文件再经 FileDocumentManager.saveDocument 走规范通道落盘
        //（VfsUtil.saveText 绕过 DocumentManager 会在测试/刷新场景报
        // memory-disk conflict）。内存文件（LightVirtualFile）不落盘。
        val apply = {
            document.setText(result.text)
            if (vf.isInLocalFileSystem) {
                com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().saveDocument(document)
            }
        }
        if (ApplicationManager.getApplication().isWriteAccessAllowed) {
            apply()
        } else {
            ApplicationManager.getApplication().invokeAndWait { WriteAction.run<RuntimeException> { apply() } }
        }
    }

    override fun startInWriteAction(): Boolean = true
}
