package io.gox.idea.spell

import com.intellij.psi.PsiElement
import com.intellij.spellchecker.inspections.PlainTextSplitter
import com.intellij.spellchecker.tokenizer.EscapeSequenceTokenizer
import com.intellij.spellchecker.tokenizer.TokenConsumer

/**
 * GX 字符串字面量的拼写 tokenizer（对齐 intellij-rust 的 StringLiteralTokenizer：
 * 转义序列感知；在其之上叠加 GX 特有的模板字符串插值剔除）。
 *
 * 1. 转义感知：`\n` / `\u0068` 等解码后再切词，词高亮范围经
 *    EscapeSequenceTokenizer.getHighlightingRange 精确映射回原文偏移
 *    （"W\u006Fdlr" 报的词是 Wodlr，而不是把转义体切碎）。
 * 2. 插值剔除：模板字符串 `${...}` 内是表达式代码，逐词检查会把
 *    userName 这类标识符当自然语言误报——插值段整体不产词。
 * 3. 快速路径：无转义、无插值时与 intellij-rust 相同，整叶子交给 PlainTextSplitter。
 *
 * 平台契约（EscapeSequenceTokenizer.processTextWithOffsets）：
 * offsets[i] = 解码文本第 i 个字符在【元素文本】中的绝对偏移，
 * 词范围 [start,end) 经 getHighlightingRange 映射为原文
 * [offset + offsets[start], offset + offsets[end])。
 */
object GxStringLiteralTokenizer : EscapeSequenceTokenizer<PsiElement>() {

    override fun tokenize(element: PsiElement, consumer: TokenConsumer) {
        val text = element.text
        if ('\\' !in text && "\${" !in text) {
            consumer.consumeToken(element, PlainTextSplitter.getInstance())
            return
        }

        val sb = StringBuilder(text.length)
        // 平台 getHighlightingRange 读 offsets[range.endOffset]，词尾可达 sb.length
        // → 数组必须开到 sb.length+1（intellij-rust 的 parseRustStringCharacters 同款约定）
        val offsets = IntArray(text.length + 1)
        var i = 0
        val end = text.length
        val first = text.firstOrNull()
        val openQuote = if (first == '"' || first == '\'' || first == '`') first else null
        if (openQuote != null) i++

        while (i < end) {
            val c = text[i]
            // 收尾引号：与开引号同种且在最后一位（词法保证引号内不会有裸引号）
            if (i == end - 1 && openQuote != null && c == openQuote) break
            when {
                c == '\\' && i + 1 < end -> {
                    val (decoded, consumed) = decodeEscape(text, i)
                    if (decoded != null) {
                        sb.append(decoded)
                        offsets[sb.length - 1] = i + 2 // 指向转义体内部（\u0068 的 hex 位）
                    }
                    i += consumed
                }
                // 插值段整体剔除（嵌套深度计数；内嵌字符串按引号跳过）
                c == '$' && i + 1 < end && text[i + 1] == '{' -> i = skipInterpolation(text, i + 2)
                else -> {
                    sb.append(c)
                    offsets[sb.length - 1] = i
                    i++
                }
            }
        }

        if (sb.isNotEmpty()) {
            offsets[sb.length] = i // 词尾哨兵：扫描终点（元素相对偏移）
            processTextWithOffsets(element, consumer, sb, offsets.copyOf(sb.length + 1), 0)
        }
    }

    /** 解码 backslash 处的转义序列，返回 (字符, 消耗长度)；未知转义按字面字符处理。 */
    private fun decodeEscape(text: String, backslash: Int): Pair<Char?, Int> {
        if (backslash + 1 >= text.length) return null to 1
        val e = text[backslash + 1]
        SIMPLE_ESCAPES[e]?.let { return it to 2 }
        val hexLen = when (e) {
            'x' -> 2
            'u' -> 4
            else -> 0
        }
        if (hexLen > 0 && backslash + 2 + hexLen <= text.length) {
            val hex = text.substring(backslash + 2, backslash + 2 + hexLen)
            if (hex.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' }) {
                return hex.toInt(16).toChar() to (2 + hexLen)
            }
        }
        return e to 2
    }

    /** 从插值体（"${" 之后）扫到配对 '}'，返回继续扫描的位置。 */
    private fun skipInterpolation(text: String, start: Int): Int {
        var depth = 1
        var i = start
        while (i < text.length && depth > 0) {
            when (text[i]) {
                '"' -> i = skipQuoted(text, i, '"')
                '`' -> i = skipQuoted(text, i, '`')
                '{' -> { depth++; i++ }
                '}' -> { depth--; i++ }
                else -> i++
            }
        }
        return i
    }

    /** 跳过引号包裹段（转义感知），返回引号之后的位置；未闭合则到结尾。 */
    private fun skipQuoted(text: String, open: Int, quote: Char): Int {
        var i = open + 1
        while (i < text.length) {
            if (text[i] == '\\' && i + 1 < text.length) { i += 2; continue }
            if (text[i] == quote) return i + 1
            i++
        }
        return i
    }

    private val SIMPLE_ESCAPES: Map<Char, Char> = mapOf(
        'n' to '\n', 't' to '\t', 'r' to '\r', 'b' to ' ', '0' to ' ', 'a' to ' ',
        '\\' to '\\', '\'' to '\'', '"' to '"', '`' to '`', '$' to '$',
    )
}
