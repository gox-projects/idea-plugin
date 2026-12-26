// GoX 行间标记（line markers）：函数/方法声明行加 gutter 图标，
// 点击弹出全部引用并跳转（对齐 Go 插件「在声明处看引用」的习惯）。
//
// 语义数据走生产 JNI 链路（GxNativeBridge.findUsages），只在 slow pass
// （后台线程）执行——getLineMarkerInfo 快速路径恒空，不在 EDT 碰 JNI。
//
// 实现注意：不用 NavigationGutterIconBuilder——它会在渲染期为每个 target
// 元素建 SmartPsiElementPointer，而 PsiAnchor 在单测模式下会做「立即恢复
// 校验」，原生树自适应重建会让 target 元素身份失配（本地 .gx 树每次提交
// 全量重建）。因此 target 解析延迟到点击时刻（handler 内重新走 JNI），
// LineMarkerInfo 只持有声明名叶子这一个锚点指针。
package io.gox.idea.marker

import com.intellij.codeInsight.daemon.GutterIconNavigationHandler
import com.intellij.codeInsight.daemon.LineMarkerInfo
import com.intellij.codeInsight.daemon.LineMarkerProvider
import com.intellij.codeInsight.daemon.impl.PsiElementListNavigator
import com.intellij.icons.AllIcons
import com.intellij.openapi.editor.markup.GutterIconRenderer
import com.intellij.openapi.util.TextRange
import com.intellij.psi.NavigatablePsiElement
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import dev.remotepsi.nativeast.NativeTreeIndexer
import dev.remotepsi.psi.RemotePsiContext
import dev.remotepsi.reader.SnapshotReader
import io.gox.idea.editing.GxSourceScanner
import io.gox.idea.nativebridge.GxNativeBridge

class GxLineMarkerProvider : LineMarkerProvider {

    /** 快速路径不碰 JNI：返回 null（慢速路径统一在后台补）。 */
    override fun getLineMarkerInfo(element: PsiElement): LineMarkerInfo<PsiElement>? = null

    override fun collectSlowLineMarkers(
        elements: MutableList<out PsiElement>,
        result: MutableCollection<in LineMarkerInfo<*>>,
    ) {
        for (el in elements) {
            buildMarkerForLine(el)?.let { result.add(it) }
        }
    }

    /** 每行取一个候选元素：该行有函数/方法声明名时产出「去引用」标记（测试亦直接调用）。 */
    fun buildMarkerForLine(el: PsiElement?): LineMarkerInfo<*>? {
        if (el == null) return null
        val file = el.containingFile ?: return null
        if (file.virtualFile?.extension?.equals("gx", ignoreCase = true) != true) return null
        if (!GxNativeBridge.available) return null
        val text = file.viewProvider.document?.text ?: file.text
        if (el.textRange == null) return null
        val anchorLine = lineOf(text, el.textRange.startOffset)
        val decl = GxSourceScanner.funcDeclarations(text)
            .firstOrNull { lineOf(text, it.nameOffset) == anchorLine } ?: return null
        // 锚点必须是叶子节点（平台 LineMarkerProvider 约定）：声明名叶子，
        // 而非 daemon 传入的行首元素（原生树里可能是复合节点）。
        val nameLeaf = file.findElementAt(decl.nameOffset) ?: return null
        return buildMarker(file, nameLeaf, decl)
    }

    /** 组装单个声明行的 gutter 标记；引用解析失败（无上下文/无引用）返回 null。 */
    fun buildMarker(file: PsiFile, anchor: PsiElement, decl: GxSourceScanner.FuncDecl): LineMarkerInfo<*>? {
        val uri = file.virtualFile?.url ?: return null
        val ctx = RemotePsiContext.ofFile(file) ?: return null
        val nodeId = RemotePsiContext.snapshotNodeIdOf(anchor)
        if (nodeId == SnapshotReader.INVALID_INDEX) return null
        // 有无引用在这里判定（后台线程，JNI 安全）；target 元素不在创建期持有。
        val ids = GxNativeBridge.findUsages(uri, nodeId).orEmpty()
        if (ids.isEmpty()) return null
        val tooltip = "Go to references of ${decl.name}"
        return LineMarkerInfo(
            anchor,
            TextRange(decl.nameOffset, decl.nameOffset + decl.name.length),
            AllIcons.Gutter.ImplementedMethod,
            { tooltip }, // tooltip（SAM Function<T,String>）
            { e, elt -> navigateToReferences(e, elt, decl.name) }, // GutterIconNavigationHandler
            GutterIconRenderer.Alignment.RIGHT,
        )
    }

    /** 点击时刻实时解析引用并弹出导航（不再依赖建标记期的 PSI 元素快照）。 */
    private fun navigateToReferences(e: java.awt.event.MouseEvent, anchor: PsiElement, name: String) {
        val file = anchor.containingFile ?: return
        val uri = file.virtualFile?.url ?: return
        val ctx = RemotePsiContext.ofFile(file) ?: return
        val nodeId = RemotePsiContext.snapshotNodeIdOf(anchor)
        if (nodeId == SnapshotReader.INVALID_INDEX) return
        val ids = GxNativeBridge.findUsages(uri, nodeId).orEmpty()
        val targets = ids.mapNotNull {
            NativeTreeIndexer.elementOfNodeId(ctx.documentId, ctx.snapshotId, it)
        }.filterIsInstance<NavigatablePsiElement>().filter { it.textRange != null }
        if (targets.isEmpty()) return
        PsiElementListNavigator.openTargets(
            e,
            targets.toTypedArray(),
            "References to $name",
            "No references found",
            null,
        )
    }

    private fun lineOf(text: String, offset: Int): Int {
        var line = 0
        val upto = offset.coerceAtMost(text.length)
        for (i in 0 until upto) { if (text[i] == '\n') line++ }
        return line
    }
}
