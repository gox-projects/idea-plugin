package dev.remotepsi.psi

import com.intellij.lang.findUsages.FindUsagesProvider
import com.intellij.psi.PsiElement
import org.jetbrains.annotations.NotNull
import org.jetbrains.annotations.Nullable

/**
 * 查找引用 EP（硬切后操作原生 PSI 树）。
 *
 * <p>只声明"哪些元素可被查找"与展示文本；真正的引用搜索由平台走 PsiReference
 * 与本地词匹配完成，零 RPC。原生树用 TYPE_&lt;typeId&gt; elementType 判定类型，
 * 经 RemotePsiContext 读取，不再依赖任何影子 PSI 类型。
 */
class RemoteFindUsagesProvider : FindUsagesProvider {
    override fun canFindUsagesFor(@NotNull element: PsiElement): Boolean {
        val text = element.text
        val ctx = RemotePsiContext.of(element)
        com.intellij.openapi.diagnostic.Logger.getInstance("io.gox.FindUsagesProbe").info(
            "canFindUsagesFor: class=${element.javaClass.simpleName} text='$text' " +
            "lang=${element.containingFile?.language?.id} ctx=${if (ctx == null) "null" else "OK"} " +
            "nodeId=${RemotePsiContext.snapshotNodeIdOf(element)}")
        // 只要能拿到语义上下文且是命名/标识符类叶子，就允许查找。
        if (ctx == null) return false
        if (text.isNullOrBlank()) return false
        return true
    }

    override fun getHelpId(@NotNull element: PsiElement): @Nullable String? = null

    override fun getType(@NotNull element: PsiElement): @NotNull String = when (RemotePsiContext.typeIdOf(element)) {
        RemoteTypeIds.TYPE_FUNCTION -> "function"
        RemoteTypeIds.TYPE_PARAM -> "parameter"
        RemoteTypeIds.TYPE_IDENTIFIER -> "identifier"
        else -> "symbol"
    }

    override fun getDescriptiveName(@NotNull element: PsiElement): @NotNull String =
        element.text?.trim()?.takeIf { it.isNotEmpty() } ?: ""

    override fun getNodeText(@NotNull element: PsiElement, useFullName: Boolean): @NotNull String =
        getDescriptiveName(element)
}
