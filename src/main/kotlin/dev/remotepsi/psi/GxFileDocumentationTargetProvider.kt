// IDEA 2026.2 新文档框架的通用接入点：DocumentationTargetProvider（EP: documentationTargetProvider）。
//
// 为什么需要这个而非只靠 psiTargetProvider / lang.documentationProvider：
//  1) lang.documentationProvider 按 language 字符串解析，RemotePSI 语言懒注册 → 从不实例化；
//  2) psiTargetProvider 依赖 DocumentationTargetFinder 先找到一个 PSI target 元素，
//     原生 Snapshot 树在该链路上拿不到 target → 收集器返回空，psiTargetProvider 不被调用；
//  3) 通用 DocumentationTargetProvider 直接在 (PsiFile, offset) 层被调用（TargetsKt 第一段无条件遍历），
//     不依赖任何 target 元素查找。本类从文件取 RemotePsiContext，用 offset 直查 JNI hover，
//     为 fmt.Sprintf 等符号提供真实签名（与 Ctrl+B 的 definitionCrossFile 同一份 JNI 语义）。
package dev.remotepsi.psi

import com.intellij.model.Pointer
import com.intellij.openapi.project.Project
import com.intellij.platform.backend.documentation.DocumentationResult
import com.intellij.platform.backend.documentation.DocumentationTarget
import com.intellij.platform.backend.documentation.DocumentationTargetProvider
import com.intellij.platform.backend.presentation.TargetPresentation
import com.intellij.psi.PsiFile
import org.jetbrains.annotations.Nls

class GxFileDocumentationTargetProvider : DocumentationTargetProvider {
    override fun documentationTargets(file: PsiFile, offset: Int): List<DocumentationTarget> {
        val ctx = RemotePsiContext.ofFile(file) ?: return emptyList()
        // 只接管 GX 原生 PSI 文件（有语义上下文即视为 GX 文档）。
        return listOf(GxFileDocTarget(file, offset, ctx))
    }

    private class GxFileDocTarget(
        private val file: PsiFile,
        private val offset: Int,
        private val ctx: RemotePsiContext,
    ) : DocumentationTarget {
        override fun createPointer(): Pointer<out DocumentationTarget> = Ptr(file, offset)

        override fun computePresentation(): TargetPresentation {
            val name = file.findElementAt(offset)?.text?.trim()?.take(40) ?: "GoX"
            return TargetPresentation.builder(name).presentation()
        }

        override fun computeDocumentationHint(): @Nls String? = computeHtml()

        override fun computeDocumentation(): DocumentationResult? {
            val html = computeHtml() ?: return null
            return DocumentationResult.documentation(html)
        }

        private fun computeHtml(): String? {
            val uri = file.virtualFile?.url ?: file.name
            val h = ctx.rpc.hover(ctx.snapshotId, ctx.documentVersion, offset, uri)
            if (h != null && h.contents.isNotBlank()) {
                return "<pre>${h.contents
                    .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")}</pre>"
            }
            return null
        }

        private class Ptr(
            private val file: PsiFile,
            private val offset: Int,
        ) : Pointer<GxFileDocTarget> {
            override fun dereference(): GxFileDocTarget? {
                if (!file.isValid) return null
                val ctx = RemotePsiContext.ofFile(file) ?: return null
                return GxFileDocTarget(file, offset, ctx)
            }
        }
    }
}
