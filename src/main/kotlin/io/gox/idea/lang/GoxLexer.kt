package io.gox.idea.lang

import com.intellij.lexer.LexerBase
import com.intellij.psi.tree.IElementType
import com.intellij.psi.TokenType

/**
 * GX 的手写词法分析器（Go 语法 + GX 语法糖：pub / enum / is 守卫 / JSX / 模板字符串 / `?` 错误传播）。
 *
 * 只做词法分类，供 SyntaxHighlighter 上色；语义完全交给 gox-lsp。
 * 不用 JFlex 生成器，避免构建期代码生成的额外依赖。
 */
class GoxLexer : LexerBase() {

    private var buffer: CharSequence = ""
    private var bufferEnd = 0
    private var tokenStart = 0
    private var tokenEnd = 0
    private var tokenType: IElementType? = null
    private var pos = 0

    override fun start(buffer: CharSequence, startOffset: Int, endOffset: Int, initialState: Int) {
        this.buffer = buffer
        this.bufferEnd = endOffset
        this.pos = startOffset
        this.tokenStart = startOffset
        this.tokenEnd = startOffset
        this.tokenType = null
        advance()
    }

    override fun getState(): Int = 0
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
        val c = buffer[pos]
        tokenType = when {
            c.isWhitespace() -> scanWhitespace()
            buffer.matchAt("//", pos) -> scanLineComment()
            buffer.matchAt("/*", pos) -> scanBlockComment()
            c == '"' -> scanDelimited('"', escapeAware = true)
            c == '\'' -> scanDelimited('\'', escapeAware = true)
            c == '`' -> scanDelimited('`', escapeAware = false) // raw / 模板字符串
            c.isDigit() -> scanNumber()
            c.isLetter() || c == '_' -> scanIdentifier()
            // §8 Lambda / §3 事件 handler：=> 是单个语法 token，不能拆成 '=' + '>'。
            buffer.matchAt("=>", pos) -> { pos += 2; GoxSyntaxHighlighter.OPERATOR }
            c == '(' || c == ')' -> { pos++; GoxSyntaxHighlighter.PAREN }
            c == '{' || c == '}' -> { pos++; GoxSyntaxHighlighter.BRACE }
            c == '[' || c == ']' -> { pos++; GoxSyntaxHighlighter.BRACKET }
            c in "+-*/%=<>!&|^~?@:;,.," -> { pos++; GoxSyntaxHighlighter.OPERATOR }
            else -> { pos++; TokenType.BAD_CHARACTER }
        }
        tokenEnd = pos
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
            else -> GoxSyntaxHighlighter.IDENTIFIER
        }
    }

    private fun CharSequence.matchAt(pattern: String, at: Int): Boolean {
        if (at + pattern.length > bufferEnd) return false
        for (i in pattern.indices) if (this[at + i] != pattern[i]) return false
        return true
    }
}
