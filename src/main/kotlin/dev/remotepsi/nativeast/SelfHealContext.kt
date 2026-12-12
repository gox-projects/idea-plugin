// PSI 文本一致性自适应层（消除 commit 阶段 doc.text!=file.text / "PSI is broken beyond repair"）。
//
// 背景（IDEA 2026.2 DocumentCommitThread.assertAfterCommit）：
//   commit 时平台强制 AST.getTextLength() == document.getTextLength()；不等时用
//   BlockSupport.reparseRange 以【当前 document 文本】重建 AST，走 ParserDefinition。
//   生产路径的 BuildContext（TokenSource/EventSource）由 Factory 在首次 JNI open 时注入
//   ThreadLocal；reparse 时该 ctx 仍残留，但内容是【旧文本】的 token/事件 → AST 停留在旧长度 →
//   SEVERE，且自修复也用同一份旧 ctx → "broken beyond repair"（真机日志实测 ctx=true）。
//
// 修复：lexer/parser 在真正拿到待解析文本时（lexer.start(buffer) / parser.parse(builder)），
//   比对文本与 ctx.src。一致 → 用 ctx 预生成数据（零开销，生产首次建树路径不变）；
//   不一致（document 已变更）→ 现场按新文本 JNI open + toCompact 生成同源协议
//   （RemoteLang 元素类型，与生产树完全一致），AST 长度恒等于 document，SEVERE 根除。
//   手动编辑与格式化都走这条自适应路径，语义查询/高亮不受影响（不碰 docState）。
package dev.remotepsi.nativeast

import com.intellij.lang.ASTNode
import com.intellij.lang.PsiBuilder
import com.intellij.lang.PsiParser
import com.intellij.lexer.Lexer
import com.intellij.lexer.LexerPosition
import com.intellij.psi.tree.IElementType
import dev.remotepsi.reader.SnapshotReader
import io.gox.idea.nativebridge.GxNativeBridge
import org.jetbrains.annotations.NotNull

/**
 * 按当前文本现场 JNI open + toCompact，生成与生产同源的构建协议。失败返回 null（调用方降级）。
 * OpenInMemory 要求 uri/snapshotId/documentId 非零：用专用占位 uri + 固定 id，
 * 只取 Snapshot 字节建 AST，不依赖语义状态；专用 uri 避免覆盖生产文档 docState。
 */
private const val SELF_HEAL_URI = "gx://self-heal"
internal fun compactForText(text: String): CompactBuildProtocol? = try {
    if (!GxNativeBridge.available) null
    else {
        val bytes = GxNativeBridge.open(SELF_HEAL_URI, text, 1L, 991_001L, 991_002L)
        if (bytes == null) null
        else SnapshotTreeBuilder.toCompact(SnapshotReader.fromBytes(bytes))
    }
} catch (t: Throwable) {
    null
}

/**
 * 兜底事件流：只造一个根复合节点。
 *
 * 后台线程（Find Action 的 intention 收集、inlay、查找元素等）会在 BuildContext
 * ThreadLocal 已失效时懒解析 RemotePSI 文件；此时 ctxEvents 是 EMPTY_EVENTS。
 * 原实现直接回放空事件 → PsiBuilderImpl "Parser produced no markers" SEVERE
 * （用户敲出 `r.` 这类尚未写完的代码时必现）。根复合节点保证 PsiBuilder 至少有
 * 一个 marker，文本由 Lexer 侧照常呈现，语法不完整不再崩。
 */
private val ROOT_ONLY_EVENTS: EventSource = ListEventSource(
    listOf(
        BuildEvent(EventKind.START, "SIMPLE_FILE", 0, 0),
        BuildEvent(EventKind.END, "SIMPLE_FILE", 0, 0),
    )
)

/**
 * 自适应 Lexer：持有 ctx 的 src 与 token 源。start(buffer) 时若 buffer 文本 == ctx.src，
 * 用 ctx 预生成 token（快路径）；否则现场 JNI open 按新文本生成 token。
 */
internal class AdaptingLexer(private val ctxSrc: String?, private val ctxTokens: TokenSource) : Lexer() {
    private var source: TokenSource = ctxTokens
    private var buffer: CharSequence = ""
    private var index = -1

    override fun start(buffer: CharSequence, startOffset: Int, endOffset: Int, initialState: Int) {
        this.buffer = buffer
        val text = buffer.subSequence(startOffset, endOffset).toString()
        // ctxSrc==null 表示懒解析/副本没有 BuildContext：必须现场按当前文本建 token，
        // 否则 EMPTY_TOKENS 会让后面的 parser 无 token 可消费（配合 ROOT_ONLY_EVENTS 才完整）。
        source = if (ctxSrc != null && ctxSrc == text) ctxTokens
                 else compactForText(text)?.let { CompactTokenSource(it) } ?: ctxTokens
        index = -1
        advance()
    }

    private fun inBounds(): Boolean = index >= 0 && index < source.size
    private fun eofOffset(): Int = buffer.length

    override fun getState(): Int = 0
    override fun getTokenType(): IElementType? = if (inBounds()) source.typeAt(index) else null
    override fun getTokenStart(): Int = if (inBounds()) source.startAt(index) else eofOffset()
    override fun getTokenEnd(): Int = if (inBounds()) source.endAt(index) else eofOffset()
    override fun advance() { index++ }
    override fun getBufferSequence(): CharSequence = buffer
    override fun getBufferEnd(): Int = buffer.length

    override fun getCurrentPosition(): LexerPosition {
        val off = if (inBounds()) source.startAt(index) else eofOffset()
        return object : LexerPosition {
            override fun getOffset(): Int = off
            override fun getState(): Int = 0
        }
    }

    override fun restore(@NotNull position: LexerPosition) {
        val n = source.size
        if (n == 0) { index = 0; return }
        var found = -1
        for (i in 0 until n) {
            if (source.startAt(i) == position.offset) { found = i; break }
        }
        index = if (found >= 0) found else n
    }
}

/**
 * 自适应 Parser：parse(builder) 时若 builder 文本 == ctx.src，用 ctx 预生成事件（快路径）；
 * 否则现场 JNI open 按新文本生成事件。mismatchCount 由内部 parser 累积后回写。
 */
internal class AdaptingParser(
    private val ctxSrc: String?,
    private val ctxEvents: EventSource,
    private val onParser: (EventDrivenPsiParser) -> Unit = {},
) : PsiParser {
    override fun parse(root: IElementType, builder: PsiBuilder): ASTNode {
        val text = builder.originalText?.toString() ?: ""
        val events = when {
            ctxSrc != null && ctxSrc == text && ctxEvents.size > 0 -> ctxEvents
            else -> compactForText(text)?.let { CompactEventSource(it) }
                // compact 失败且有 ctx：退回同一份 ctx token/事件，保持 token 与事件一致
                // （否则 Lexer 发 48 个 token、Parser 只造 1 个根 → "tokens were not inserted" SEVERE）。
                // 仅无 ctx（懒解析/副本）时用 ROOT_ONLY，此时 Lexer 同样是空 token 源。
                ?: if (ctxSrc == null) ROOT_ONLY_EVENTS else ctxEvents
        }
        val parser = EventDrivenPsiParser(events)
        onParser(parser)
        return parser.parse(root, builder)
    }
}
