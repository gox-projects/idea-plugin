// 原生树命名元素：实现 PsiNamedElement，满足 IDEA 重构框架（Rename / Find Usages）
// 对"可重命名/可查找"元素的基本要求。
//
// 背景（真机诊断）：原生树此前对所有节点用通用 ASTWrapperPsiElement，既非 PsiNamedElement
// 也无 getReference()。GotoDeclaration 是"处理器式"扩展点（直接返回目标元素）故不受影响，
// 但 Rename / Find Usages 走"声明式"框架：PsiElementRenameHandler.getRenameErrorMessage 与
// FindUsagesManager 在调用 processor/provider 之前先按元素类型判定，非 PsiNamedElement 且无
// reference 的元素会被直接拒绝——表现为 Rename 菜单灰、Find Usages 报 "Cannot search for
// usages from this location"，且我们注册的 processor/provider 从不被调用。
//
// 让原生元素实现 PsiNamedElement 后，getName() 返回节点文本（非空），平台判定通过，
// 才会调用 RemoteRenameProcessor / RemoteFindUsagesProvider。真正的语义仍走 JNI RPC。
package dev.remotepsi.nativeast

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiNamedElement
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.util.IncorrectOperationException

class RemoteAstNamedElement(node: ASTNode) : ASTWrapperPsiElement(node), PsiNameIdentifierOwner {
    /** 名字取节点文本（去空白）。标识符/声明节点文本即其名字，非空即视为可命名。 */
    override fun getName(): String? = text?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * 不原地改名：重命名由 RemoteRenameProcessor 走 JNI 生成的 Document TextEdit 应用，
     * PSI 自身不可原地 setName（架构约束，与旧影子 PSI RemotePsiElement 一致）。
     */
    override fun setName(name: String): PsiElement = throw IncorrectOperationException(
        "Rename must be applied via Document TextEdit from remote engine")

    /** 名称标识即本元素本身。 */
    override fun getNameIdentifier(): PsiElement? = this

    /**
     * 原生树元素挂在真实 VirtualFile 的物理 provider 上，可写。
     * IDEA 重构框架（Rename/FindUsages）在调用 processor/provider 之前会检查
     * isWritable()/isPhysical()；显式返回 true，避免 Light/AST 元素默认实现导致的误判。
     */
    override fun isWritable(): Boolean = true

    override fun isPhysical(): Boolean = containingFile?.isPhysical ?: true
}
