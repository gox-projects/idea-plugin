// 消费 GxFlatPlan token 流的 Lexer（PsiBuilder 用）。
//
// 与 ProtocolTokenLexer 同源：token 由 Go 扁平节点提供，Kotlin 侧零词法逻辑。
// token 之间的间隙（空白/标点）——gxcore 叶子区间可能不连续——由 PsiBuilderImpl
// 按 token 起点单调推进处理（见现有 framework 同款 ProtocolTokenLexer 已验证行为）。
package io.gox.idea.nativepsi

import com.intellij.lexer.Lexer
import com.intellij.lexer.LexerPosition
import com.intellij.psi.tree.IElementType
import org.jetbrains.annotations.NotNull

class GxFlatLexer(private var plan: GxFlatPlan) : Lexer() {
    private var buffer: CharSequence = ""
    private var index = -1

    /** 编辑后复用同一 Lexer 实例时刷新 plan。 */
    fun setPlan(p: GxFlatPlan) { plan = p }

    private fun eofOffset(): Int = buffer.length
    private fun inBounds(): Boolean = index >= 0 && index < plan.tokenType.size

    override fun start(buffer: CharSequence, startOffset: Int, endOffset: Int, initialState: Int) {
        this.buffer = buffer
        this.index = -1
        advance()
    }

    override fun getState(): Int = 0
    override fun getTokenType(): IElementType? = if (inBounds()) plan.tokenType[index] else null
    override fun getTokenStart(): Int = if (inBounds()) plan.tokenStart[index] else eofOffset()
    override fun getTokenEnd(): Int = if (inBounds()) plan.tokenEnd[index] else eofOffset()
    override fun advance() { index++ }
    override fun getBufferSequence(): CharSequence = buffer
    override fun getBufferEnd(): Int = buffer.length

    override fun getCurrentPosition(): LexerPosition {
        val off = if (inBounds()) plan.tokenStart[index] else eofOffset()
        return object : LexerPosition {
            override fun getOffset(): Int = off
            override fun getState(): Int = 0
        }
    }

    override fun restore(@NotNull position: LexerPosition) {
        val n = plan.tokenType.size
        if (n == 0) { index = 0; return }
        var found = -1
        for (i in 0 until n) {
            if (plan.tokenStart[i] == position.offset) { found = i; break }
        }
        index = if (found >= 0) found else n
    }
}
