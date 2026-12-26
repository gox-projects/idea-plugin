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
            result.addAll(buildMarkersForLine(el))
        }
    }

    /** 每行取一个候选元素：函数/方法声明行产出「去引用」「递归」，接口方法行产出「去实现」（测试亦直接调用）。 */
    fun buildMarkersForLine(el: PsiElement?): List<LineMarkerInfo<*>> {
        if (el == null) return emptyList()
        val file = el.containingFile ?: return emptyList()
        if (file.virtualFile?.extension?.equals("gx", ignoreCase = true) != true) return emptyList()
        val text = file.viewProvider.document?.text ?: file.text
        if (el.textRange == null) return emptyList()
        val anchorLine = lineOf(text, el.textRange.startOffset)
        val out = ArrayList<LineMarkerInfo<*>>()
        // 接口方法 → 实现标记（对齐 intellij-rust 的 trait method「implemented by」gutter）
        val ifaceMethod = GxSourceScanner.interfaceDeclarations(text)
            .flatMap { it.methods }
            .firstOrNull { lineOf(text, it.nameOffset) == anchorLine }
        if (ifaceMethod != null) {
            val ifaceLeaf = file.findElementAt(ifaceMethod.nameOffset)
            if (ifaceLeaf != null) buildImplMarker(file, ifaceLeaf, ifaceMethod)?.let { out.add(it) }
            return out
        }
        val decl = GxSourceScanner.funcDeclarations(text)
            .firstOrNull { lineOf(text, it.nameOffset) == anchorLine } ?: return emptyList()
        // 锚点必须是叶子节点（平台 LineMarkerProvider 约定）：声明名叶子，
        // 而非 daemon 传入的行首元素（原生树里可能是复合节点）。
        val nameLeaf = file.findElementAt(decl.nameOffset) ?: return emptyList()
        // 递归标记：纯词法检测，无 JNI 依赖（GxNativeBridge 不可用也产出）。
        buildRecursionMarker(file, nameLeaf, decl)?.let { out.add(it) }
        // 去引用标记：语义数据走生产 JNI 链路。
        if (GxNativeBridge.available) {
            buildMarker(file, nameLeaf, decl)?.let { out.add(it) }
        }
        return out
    }

    /** 兼容旧签名：单标记形态（首个）。 */
    fun buildMarkerForLine(el: PsiElement?): LineMarkerInfo<*>? = buildMarkersForLine(el).firstOrNull()

    /**
     * 递归函数标记（对齐 intellij-rust 的递归 gutter 图标）：函数体内存在
     * 自调用时在声明行放绿色箭头，点击跳到递归调用处（点击时刻实时解析）。
     */
    fun buildRecursionMarker(file: PsiFile, anchor: PsiElement, decl: GxSourceScanner.FuncDecl): LineMarkerInfo<*>? {
        val calls = GxSourceScanner.recursiveCalls(file.text, decl)
        if (calls.isEmpty()) return null
        val tooltip = "Recursive call in ${decl.name}"
        return LineMarkerInfo(
            anchor,
            TextRange(decl.nameOffset, decl.nameOffset + decl.name.length),
            AllIcons.Gutter.RecursiveMethod,
            { tooltip },
            { e, _ -> navigateToOffsets(e, file, calls, "Recursive calls in ${decl.name}") },
            GutterIconRenderer.Alignment.RIGHT,
        )
    }

    /**
     * 接口方法 → 实现标记（对齐 intellij-rust：trait 方法声明行显示
     * 「implemented by」图标，点击跳到全部实现方法）。实现判定是纯词法：
     * 文件内存在同名且带 receiver 的方法声明（receiver 类型是否真的满足
     * 该接口不追踪——多标一个图标无害，方向保守）。
     */
    fun buildImplMarker(
        file: PsiFile,
        anchor: PsiElement,
        method: GxSourceScanner.InterfaceMethod,
    ): LineMarkerInfo<*>? {
        val text = file.text
        val impls = GxSourceScanner.funcDeclarations(text)
            .filter { it.receiverType != null && it.name == method.name }
        if (impls.isEmpty()) return null
        val offsets = impls.map { it.nameOffset }
        val tooltip = "Go to implementations of ${method.name}()"
        return LineMarkerInfo(
            anchor,
            TextRange(method.nameOffset, method.nameOffset + method.name.length),
            AllIcons.Gutter.ImplementingFunctionalInterface,
            { tooltip },
            { e, _ -> navigateToOffsets(e, file, offsets, "Implementations of ${method.name}()") },
            GutterIconRenderer.Alignment.RIGHT,
        )
    }

    /** 点击时刻按 offset 实时解析 PSI 元素并弹出导航。 */
    private fun navigateToOffsets(e: java.awt.event.MouseEvent, file: PsiFile, offsets: List<Int>, title: String) {
        val targets = offsets.mapNotNull { off ->
            // 归一到标识符起点叶子（off 可能落在名字中间）
            val text = file.text
            var s = off
            while (s > 0 && (text[s - 1].isLetterOrDigit() || text[s - 1] == '_')) s--
            file.findElementAt(s)
        }.filterIsInstance<NavigatablePsiElement>().filter { it.textRange != null }
        if (targets.isEmpty()) return
        PsiElementListNavigator.openTargets(
            e,
            targets.distinctBy { it.textRange.startOffset }.toTypedArray(),
            title,
            "No recursive calls found",
            null,
        )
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
