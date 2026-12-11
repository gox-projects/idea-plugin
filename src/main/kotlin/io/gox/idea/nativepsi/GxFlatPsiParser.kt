// 原生 PsiParser：把 GxFlatPlan 的事件流回放为 PsiBuilder 的 mark/advanceLexer/done。
//
// 这是用户方案的核心落点：Kotlin 不实现任何语言语义，只按 Go 返回的扁平节点
// （START/ADV/END）机械构建 IntelliJ 原生 AST。PsiBuilder 保证生成的 ASTNode 是
// 平台原生树，可直接使用 PsiTreeUtil / Structure View / 引用 / 索引等基础设施。
//
// 与 EventDrivenPsiParser 同构，但：
//   - 数据源是 GxFlatPlan（来自 JNI parseFlat，非 Snapshot mmap）；
//   - 元素类型是 GoX 语言（GxNativeElementTypes），非虚拟 RemotePSI。
package io.gox.idea.nativepsi

import com.intellij.lang.ASTNode
import com.intellij.lang.PsiBuilder
import com.intellij.lang.PsiParser
import com.intellij.psi.tree.IElementType

class GxFlatPsiParser(private val plan: GxFlatPlan) : PsiParser {
    /** token 失配数（0 表示 Go token 流与 Lexer 完全对齐；对拍/诊断用）。 */
    @Volatile
    var mismatchCount: Int = 0
        private set

    override fun parse(root: IElementType, builder: PsiBuilder): ASTNode {
        val stack = ArrayDeque<PsiBuilder.Marker>()
        mismatchCount = 0
        for (ev in plan.events) {
            when (ev.kind) {
                GxEventKind.START -> stack.addLast(builder.mark())
                GxEventKind.ADV -> {
                    // 校验 Lexer 当前 token 与 Go 事件类型对齐（同 EventDrivenPsiParser）
                    val actual = builder.tokenType
                    if (actual != null && actual !== ev.type) mismatchCount++
                    builder.advanceLexer()
                }
                GxEventKind.END -> {
                    if (stack.isNotEmpty()) stack.removeLast().done(ev.type)
                }
            }
        }
        // 兜底：未闭合 marker 全部按 root 收口，绝不抛异常破坏编辑中间态
        while (stack.isNotEmpty()) stack.removeLast().done(root)
        return builder.treeBuilt
    }
}
