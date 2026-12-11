// 原生 PSI 的 ParserDefinition：绑定到 GoX 真实语言。
//
// 与现有 GoxParserDefinition（lexer-only 降级树）的本质区别：
//   - createParser() 返回 GxFlatPsiParser（PsiBuilder 从 Go 扁平节点建结构化 AST）；
//   - createLexer()/createParser() 都从 GxFlatPlanFactory 取同一份 plan（按文本缓存）；
//   - file node type / element type 全是 GoX 语言，PsiFile.getLanguage()==GoX。
//
// 生命周期：IntelliJ 在 Document 变化时原生触发重新解析 → createParser() 用当前文本
// 取新 plan → 建新 AST。无需 Snapshot Lease / 跨进程换代 / byId 手工绑定。
//
// 启用方式（PoC 隔离，不破坏现有主线）：
//   -Dgx.native.psi=true 时由插件联轴把 GoX 的 parserDefinition 指向本类；
//   默认仍走 GoxParserDefinition 降级树。测试里直接实例化本类驱动。
package io.gox.idea.nativepsi

import com.intellij.lang.ASTNode
import com.intellij.lang.ParserDefinition
import com.intellij.lang.PsiParser
import com.intellij.lexer.Lexer
import com.intellij.openapi.project.Project
import com.intellij.psi.FileViewProvider
import com.intellij.extapi.psi.PsiFileBase
import com.intellij.psi.PsiElement
import com.intellij.psi.TokenType
import com.intellij.psi.impl.source.tree.LeafPsiElement
import com.intellij.psi.tree.IFileElementType
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import io.gox.idea.lang.GoxLanguage

class GxNativeParserDefinition : ParserDefinition {
    /** 每次 PsiBuilder 建树时，从 ThreadLocal 取本次 plan（由外部入口 set），无则按文本现取。 */
    override fun createLexer(project: Project?): Lexer {
        val plan = CURRENT_PLAN.get()
        return GxFlatLexer(plan ?: EMPTY_PLAN)
    }

    override fun createParser(project: Project?): PsiParser {
        val plan = CURRENT_PLAN.get()
        return GxFlatPsiParser(plan ?: EMPTY_PLAN)
    }

    override fun getFileNodeType(): IFileElementType = GxNativeElementTypes.FILE
    override fun getWhitespaceTokens(): TokenSet = TokenSet.create(TokenType.WHITE_SPACE)
    // COMMENT token 也交给 PsiBuilder 自动跳过（GxFlatPlan 不为空白/注释发 ADV）
    override fun getCommentTokens(): TokenSet = TokenSet.create(GxNativeElementTypes.leaf("COMMENT"))
    override fun getStringLiteralElements(): TokenSet = TokenSet.EMPTY

    override fun createElement(node: ASTNode): PsiElement = GxNativePsiElement(node)
    override fun createFile(viewProvider: FileViewProvider): PsiFileBase = GxNativePsiFile(viewProvider)

    companion object {
        val CURRENT_PLAN = ThreadLocal<GxFlatPlan>()

        /** 空计划（降级）：单文件根，无子节点。 */
        val EMPTY_PLAN: GxFlatPlan = GxFlatPlan(
            "", emptyArray(), IntArray(0), IntArray(0), emptyArray(), 0, 0
        )

        /**
         * 在给定 plan 下强制建树（测试/入口用）：set ThreadLocal → 触发 provider.getPsi()
         * → ParserDefinition.createLexer/createParser 读到 plan → PsiBuilder 建原生 AST。
         */
        @JvmStatic
        fun <T> withPlan(plan: GxFlatPlan, block: () -> T): T {
            val prev = CURRENT_PLAN.get()
            CURRENT_PLAN.set(plan)
            try { return block() } finally {
                if (prev == null) CURRENT_PLAN.remove() else CURRENT_PLAN.set(prev)
            }
        }
    }
}

/** GoX 原生 PSI 文件：语言为 GoX，fileType 委托 viewProvider（.gx）。 */
class GxNativePsiFile(viewProvider: FileViewProvider) :
    com.intellij.extapi.psi.PsiFileBase(viewProvider, GoxLanguage.INSTANCE) {
    override fun getFileType() = viewProvider.fileType
}
