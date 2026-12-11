// GoX 原生 PSI 元素类型：按 gxcore NodeKind 数值映射到 GoX 语言的 IElementType。
//
// 与 RemoteElementTypes（虚拟 RemotePSI 语言、TYPE_<id> 无语义名）的本质区别：
//   - 这里绑定到 GoX 真实语言（GoxLanguage.INSTANCE），PsiFile.getLanguage()==GoX；
//   - 类型名用 gxcore 的语义名（FUNCTION_DECL/CALL_EXPR/IDENT_EXPR…），
//     Structure View / PsiTreeUtil / 语义高亮可直接识别；
//   - gxcore NodeKind 数值稳定（ast.go），池化保证同 kind 同实例（PsiBuilder 身份要求）。
package io.gox.idea.nativepsi

import com.intellij.lang.ASTNode
import com.intellij.psi.PsiElement
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.IFileElementType
import com.intellij.psi.tree.TokenSet
import io.gox.idea.lang.GoxLanguage

/** GoX 原生复合节点类型（结构节点：FUNCTION_DECL/EXPR/BLOCK…）。 */
class GxCompositeElementType(name: String) : IElementType("GX_$name", GoxLanguage.INSTANCE)

/** GoX 原生叶子 token 类型（语义原子：IDENT_EXPR/PUB_MODIFIER/COMMENT…）。 */
class GxLeafElementType(name: String) : IElementType("GX_TOK_$name", GoxLanguage.INSTANCE)

/** GoX 原生 PsiElement：用 ASTWrapperPsiElement 即可（子树结构全在 ASTNode）。 */
class GxNativePsiElement(node: ASTNode) : com.intellij.extapi.psi.ASTWrapperPsiElement(node)

object GxNativeElementTypes {
    /** 文件根节点类型（GoX 语言，稳定单例）。 */
    val FILE: IFileElementType = IFileElementType(GoxLanguage.INSTANCE)

    private val compositeCache = HashMap<String, IElementType>()
    private val leafCache = HashMap<String, IElementType>()

    /** 复合节点：同 kindName 恒返回同一实例。 */
    @JvmStatic
    @Synchronized
    fun composite(kindName: String): IElementType =
        compositeCache.getOrPut(kindName) { GxCompositeElementType(kindName) }

    /** 叶子 token：同 kindName 恒返回同一实例。 */
    @JvmStatic
    @Synchronized
    fun leaf(kindName: String): IElementType =
        leafCache.getOrPut(kindName) { GxLeafElementType(kindName) }

    /**
     * 词法 token（来自独立 Tokens[]，compiler.Kind）：
     *   - Space/Newline → 平台 WHITE_SPACE（PsiBuilder 自动跳过，不进结构树）
     *   - Comment      → 独立叶子类型
     *   - 其余（Ident/Number/String/Operator/...）→ 按 kindName 的叶子类型
     */
    @JvmStatic
    @Synchronized
    fun lexToken(kind: Int, kindName: String): IElementType = when (kind) {
        0, 1 -> TokenType.WHITE_SPACE   // Space, Newline
        7 -> leaf("COMMENT")
        else -> leaf(kindName)
    }

    /** 叶子 token 集合（供 ParserDefinition.getWhitespaceTokens 之外的引用挂载判断）。 */
    @JvmStatic
    @Synchronized
    fun leafTokenSet(): TokenSet {
        if (leafCache.isEmpty()) return TokenSet.EMPTY
        return TokenSet.create(*leafCache.values.toTypedArray())
    }
}
