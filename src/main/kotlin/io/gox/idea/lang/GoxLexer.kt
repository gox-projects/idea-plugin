package io.gox.idea.lang

import com.intellij.lexer.LexerBase
import com.intellij.psi.tree.IElementType
import com.intellij.psi.TokenType

/**
 * GX 的手写词法分析器（Go 语法 + GX 语法糖：pub / enum / is 守卫 / JSX / 模板字符串 / `?` 错误传播）。
 *
 * 只做词法分类，供 SyntaxHighlighter 上色；语义完全交给 gox-lsp。
 * 不用 JFlex 生成器，避免构建期代码生成的额外依赖。
 *
 * 模板字符串（规范 §6）必须是「有状态」词法：反引号静态段是 STRING，
 * `${` / `}` 是插值定界符（OPERATOR），插值内部是完整表达式，按普通 token
 * 分类（标识符 / 数字 / 括号 / 运算符）。这样 `hello${123}` 里的 123 才会
 * 以数字色显示，而不是和静态文本糊成一整块 STRING。
 */
class GoxLexer : LexerBase() {

    companion object {
        private const val STATE_NORMAL = 0
        private const val STATE_TEMPLATE = 1
        // state >= STATE_INTERP 表示在插值表达式内，括号深度 = state - STATE_INTERP
        private const val STATE_INTERP = 2

        val TYPE_INTRODUCERS = setOf("type", "struct", "interface", "enum")
    }

    private var buffer: CharSequence = ""
    private var bufferEnd = 0
    private var tokenStart = 0
    private var tokenEnd = 0
    private var tokenType: IElementType? = null
    private var pos = 0
    private var lexState = STATE_NORMAL

    override fun start(buffer: CharSequence, startOffset: Int, endOffset: Int, initialState: Int) {
        this.buffer = buffer
        this.bufferEnd = endOffset
        this.pos = startOffset
        this.tokenStart = startOffset
        this.tokenEnd = startOffset
        this.tokenType = null
        // undo 自愈：用户输入未闭合模板（`abc${）时 lexState 会停留在 TEMPLATE/INTERP，
        // IntelliJ 把这个 state 缓存起来；用户 undo 后文档已恢复干净，但增量重词法
        // 仍从编辑点用旧 state 重扫，导致后续整段代码被吞成一个 STRING token（高亮错乱）。
        // 区分真实模板态 vs 污染态：看 startOffset 之前的反引号个数。奇数 = 确实在
        // 未闭合模板内部（正在输入中，state 真实）；偶数 = 当前不在模板里，state 是残留。
        this.lexState = if (initialState != STATE_NORMAL && !insideTemplateAt(buffer, startOffset)) {
            STATE_NORMAL
        } else {
            initialState
        }
        advance()
    }

    /** startOffset 之前是否有未闭合的反引号（奇数个 = 在模板内部）。 */
    private fun insideTemplateAt(buf: CharSequence, offset: Int): Boolean {
        var count = 0
        var p = 0
        while (p < offset) {
            if (buf[p] == '`') count++
            p++
        }
        return count % 2 == 1
    }

    /** 把插值深度编码进 state，供 IntelliJ 增量重词法时恢复。 */
    override fun getState(): Int = lexState

    override fun getTokenType(): IElementType? = tokenType
    override fun getTokenStart(): Int = tokenStart
    override fun getTokenEnd(): Int = tokenEnd
    override fun getBufferSequence(): CharSequence = buffer
    override fun getBufferEnd(): Int = bufferEnd

    override fun advance() {
        if (pos >= bufferEnd) {
            tokenType = null
            tokenStart = bufferEnd
            tokenEnd = bufferEnd
            return
        }
        tokenStart = pos
        tokenType = when {
            lexState == STATE_TEMPLATE -> scanTemplateStatic()
            lexState >= STATE_INTERP -> scanInterpolation()
            else -> scanNormal()
        }
        tokenEnd = pos
    }

    // ---------------------------------------------------------------- 普通 Go/GX 代码

    private fun scanNormal(): IElementType {
        val c = buffer[pos]
        return when {
            c.isWhitespace() -> scanWhitespace()
            buffer.matchAt("//", pos) -> scanLineComment()
            buffer.matchAt("/*", pos) -> scanBlockComment()
            c == '"' -> scanDelimited('"', escapeAware = true)
            c == '\'' -> scanDelimited('\'', escapeAware = true)
            c == '`' -> {
                // 无插值的 raw string 保持整体一个 STRING token（Go raw string 语义）。
                // 只有确实含 ${...} 时才进入模板状态做插值拆分。
                if (!hasInterpolation(pos)) {
                    return scanDelimited('`', escapeAware = false)
                }
                pos++
                lexState = STATE_TEMPLATE
                GoxSyntaxHighlighter.STRING
            }
            c.isDigit() -> scanNumber()
            c.isLetter() || c == '_' -> scanIdentifier()
            // §8 Lambda / §3 事件 handler：=> 是单个语法 token，不能拆成 '=' + '>'。
            buffer.matchAt("=>", pos) -> { pos += 2; GoxSyntaxHighlighter.OPERATOR }
            c == '(' || c == ')' -> { pos++; GoxSyntaxHighlighter.PAREN }
            c == '{' || c == '}' -> { pos++; GoxSyntaxHighlighter.BRACE }
            c == '[' || c == ']' -> { pos++; GoxSyntaxHighlighter.BRACKET }
            c in "+-*/%=<>!&|^~?@:;,." -> { pos++; GoxSyntaxHighlighter.OPERATOR }
            else -> { pos++; TokenType.BAD_CHARACTER }
        }
    }

    private fun scanWhitespace(): IElementType {
        while (pos < bufferEnd && buffer[pos].isWhitespace()) pos++
        return TokenType.WHITE_SPACE
    }

    private fun scanLineComment(): IElementType {
        while (pos < bufferEnd && buffer[pos] != '\n') pos++
        return GoxSyntaxHighlighter.LINE_COMMENT
    }

    private fun scanBlockComment(): IElementType {
        pos += 2
        while (pos < bufferEnd) {
            if (buffer.matchAt("*/", pos)) { pos += 2; break }
            pos++
        }
        return GoxSyntaxHighlighter.BLOCK_COMMENT
    }

    private fun scanDelimited(quote: Char, escapeAware: Boolean): IElementType {
        pos++
        while (pos < bufferEnd) {
            val ch = buffer[pos]
            if (escapeAware && ch == '\\' && pos + 1 < bufferEnd) { pos += 2; continue }
            pos++
            if (ch == quote) break
        }
        return GoxSyntaxHighlighter.STRING
    }

    private fun scanNumber(): IElementType {
        while (pos < bufferEnd) {
            val ch = buffer[pos]
            if (ch.isLetterOrDigit() || ch == '_' || ch == '.' ||
                ((ch == '+' || ch == '-') && pos > tokenStart &&
                        (buffer[pos - 1] == 'e' || buffer[pos - 1] == 'E'))
            ) pos++ else break
        }
        return GoxSyntaxHighlighter.NUMBER
    }

    private fun scanIdentifier(): IElementType {
        while (pos < bufferEnd && (buffer[pos].isLetterOrDigit() || buffer[pos] == '_')) pos++
        val word = buffer.subSequence(tokenStart, pos).toString()
        return when {
            word in GoxSyntaxHighlighter.KEYWORDS -> GoxSyntaxHighlighter.KEYWORD
            word in GoxSyntaxHighlighter.CONSTANTS -> GoxSyntaxHighlighter.CONSTANT
            previousWord(tokenStart) == "func" -> GoxSyntaxHighlighter.FUNCTION_DECL
            previousWord(tokenStart) in TYPE_INTRODUCERS -> GoxSyntaxHighlighter.TYPE_NAME
            insideEnumBody(tokenStart) -> GoxSyntaxHighlighter.ENUM_MEMBER
            nextNonWhitespace(pos) == '(' -> GoxSyntaxHighlighter.FUNCTION_CALL
            word[0].isUpperCase() -> GoxSyntaxHighlighter.TYPE_NAME
            else -> GoxSyntaxHighlighter.IDENTIFIER
        }
    }

    /** 标识符后（跳过空白）的第一个字符；用于识别函数调用 `name(`。 */
    private fun nextNonWhitespace(from: Int): Char? {
        var p = from
        while (p < bufferEnd && buffer[p].isWhitespace()) p++
        return if (p < bufferEnd) buffer[p] else null
    }

    /** 当前 token 之前最近的一个单词（跳过空白与标点符号），用于识别 `func name` / `type Name`。 */
    private fun previousWord(at: Int): String? {
        var p = at - 1
        while (p >= 0 && buffer[p].isWhitespace()) p--
        val end = p + 1
        while (p >= 0 && (buffer[p].isLetterOrDigit() || buffer[p] == '_')) p--
        return if (p + 1 < end) buffer.subSequence(p + 1, end).toString() else null
    }

    /**
     * 当前位置是否处于 `enum Name [type] { ... }` 的花括号内。
     * 基于完整 buffer 向后回溯：跳过空白与标识符找到最近的 `{`，
     * 再在该 `{` 前的一小段内倒序找 `enum` 关键字（不跨行/分号/花括号）。
     * 不依赖缓存 state，增量重词法安全。
     */
    private fun insideEnumBody(at: Int): Boolean {
        var i = at - 1
        var braceDepth = 0
        while (i >= 0) {
            when (buffer[i]) {
                '}' -> braceDepth++
                '{' -> {
                    if (braceDepth > 0) {
                        braceDepth--
                    } else {
                        var j = i - 1
                        var word = StringBuilder()
                        var words = 0
                        while (j >= 0 && words < 3) {
                            val c = buffer[j]
                            if (c == '\n' || c == ';' || c == '{' || c == '}') break
                            if (c.isLetterOrDigit() || c == '_') {
                                word.insert(0, c)
                            } else if (word.isNotEmpty()) {
                                if (word.toString() == "enum") return true
                                word.setLength(0)
                                words++
                            }
                            j--
                        }
                        return word.toString() == "enum"
                    }
                }
            }
            i--
        }
        return false
    }

    // ---------------------------------------------------------------- 模板字符串（§6）

    /** 从开引号位置向前看，闭合反引号前是否真的出现 `${`（跨行同样有效）。 */
    private fun hasInterpolation(open: Int): Boolean {
        var p = open + 1
        while (p < bufferEnd) {
            if (buffer.matchAt("\${", p)) return true
            if (buffer[p] == '`') return false
            p++
        }
        return false
    }

    private fun scanTemplateStatic(): IElementType {
        if (buffer.matchAt("\${", pos)) {
            pos += 2
            lexState = STATE_INTERP // 深度 0
            return GoxSyntaxHighlighter.OPERATOR
        }
        if (buffer[pos] == '`') {
            pos++
            lexState = STATE_NORMAL
            return GoxSyntaxHighlighter.STRING
        }
        // 静态段：吞到下一个 `${` 或闭合反引号。
        while (pos < bufferEnd && !buffer.matchAt("\${", pos) && buffer[pos] != '`') pos++
        return GoxSyntaxHighlighter.STRING
    }

    private fun scanInterpolation(): IElementType {
        val depth = lexState - STATE_INTERP
        val c = buffer[pos]
        return when {
            c.isWhitespace() -> scanWhitespace()
            // 深度 0 的 '}' 关闭本次插值，回到模板静态段。
            c == '}' && depth == 0 -> {
                pos++
                lexState = STATE_TEMPLATE
                GoxSyntaxHighlighter.OPERATOR
            }
            c == '{' -> {
                pos++
                lexState = STATE_INTERP + depth + 1
                GoxSyntaxHighlighter.BRACE
            }
            c == '}' -> {
                pos++
                lexState = STATE_INTERP + depth - 1
                GoxSyntaxHighlighter.BRACE
            }
            c == '"' || c == '\'' -> scanDelimited(c, escapeAware = true)
            // 嵌套 raw string：保持插值深度不变，避免 `${` 在其中的括号干扰。
            c == '`' -> scanDelimited('`', escapeAware = false)
            c.isDigit() -> scanNumber()
            c.isLetter() || c == '_' -> scanIdentifier()
            buffer.matchAt("=>", pos) -> { pos += 2; GoxSyntaxHighlighter.OPERATOR }
            c == '(' || c == ')' -> { pos++; GoxSyntaxHighlighter.PAREN }
            c == '[' || c == ']' -> { pos++; GoxSyntaxHighlighter.BRACKET }
            c in "+-*/%=<>!&|^~?@:;,.$" -> { pos++; GoxSyntaxHighlighter.OPERATOR }
            else -> { pos++; TokenType.BAD_CHARACTER }
        }
    }

    private fun CharSequence.matchAt(pattern: String, at: Int): Boolean {
        if (at + pattern.length > bufferEnd) return false
        for (i in pattern.indices) if (this[at + i] != pattern[i]) return false
        return true
    }
}
