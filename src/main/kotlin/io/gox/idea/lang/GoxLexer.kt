package io.gox.idea.lang

import com.intellij.lexer.LexerBase
import com.intellij.psi.tree.IElementType
import com.intellij.psi.TokenType

/**
 * GX 的手写词法分析器（Go 语法 + GX 语法糖：pub / enum / is 守卫 / JSX / 模板字符串 / `?` 错误传播）。
 *
 * 只做词法分类，供 SyntaxHighlighter 上色；语义由 gxcore → JNI 原生 PSI 提供。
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
    // start() 时一次性预扫描得到的 enum 体区间；避免每个标识符都回溯到文件头（O(n²) 卡顿）。
    private var enumBodies: List<IntRange> = emptyList()
    // struct 体内「函数类型字段」名字 token 的起始偏移集合（如 `onOutput func(string)` 的 onOutput）。
    // 词法扫描到该名字时按 FUNCTION_DECL(蓝) 着色，而不是普通 IDENTIFIER——否则函数字段看起来
    // 像普通变量，与方法/函数声明不同色（用户实测反馈）。start() 时预扫描一次，O(字段数) 查询。
    private var funcFieldStarts: Set<Int> = emptySet()
    // 局部函数变量：赋值号右侧是 func 字面量的变量名（如 `cb := func(){}` 的 cb）起点集合。
    // 与 struct 函数字段同理，这类变量语义上是函数，按 FUNCTION_DECL(蓝) 着色。
    // start() 时预扫描一次，只匹配 `X := func` / `X = func`，不误伤 `x := someFunc()` / `x := 42`。
    private var funcVarStarts: Set<Int> = emptySet()

    override fun start(buffer: CharSequence, startOffset: Int, endOffset: Int, initialState: Int) {
        this.buffer = buffer
        this.bufferEnd = endOffset
        this.pos = startOffset
        this.tokenStart = startOffset
        this.tokenEnd = startOffset
        this.tokenType = null
        this.enumBodies = computeEnumBodies(buffer, endOffset)
        this.funcFieldStarts = computeFuncFieldStarts(buffer, endOffset)
        this.funcVarStarts = computeFuncVarStarts(buffer, endOffset)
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
        val prev = previousWord(tokenStart)
        return when {
            // 语义分类关键字优先于通用 KEYWORD：func / type·struct·interface·map·chan
            // 各自独立成类，保证同类同色、跨位置一致（用户要求统一配色）。
            word in GoxSyntaxHighlighter.FUNCTION_KEYWORDS -> GoxSyntaxHighlighter.FUNCTION_KEYWORD
            word in GoxSyntaxHighlighter.TYPE_KEYWORDS -> GoxSyntaxHighlighter.TYPE_KEYWORD
            word in GoxSyntaxHighlighter.KEYWORDS -> GoxSyntaxHighlighter.KEYWORD
            word in GoxSyntaxHighlighter.CONSTANTS -> GoxSyntaxHighlighter.CONSTANT
            prev == "func" -> GoxSyntaxHighlighter.FUNCTION_DECL
            // 结构体函数类型字段：`onOutput func(string)` 的 onOutput 按函数声明色（蓝）。
            // 预扫描保证只在 struct 体内、且名字后紧跟 func 关键字的名字才命中。
            tokenStart in funcFieldStarts -> GoxSyntaxHighlighter.FUNCTION_DECL
            // 局部函数变量：`cb := func(){}` / `cb = func(){}` 的 cb 按函数声明色（蓝）。
            // 语义上 cb 持有函数，与函数字段同类；只匹配赋值号右侧是 func 字面量的名字。
            tokenStart in funcVarStarts -> GoxSyntaxHighlighter.FUNCTION_DECL
            // type X ... -> 类型名（声明处）；与引用处统一为同一 token / 同一颜色。
            prev == "type" -> GoxSyntaxHighlighter.TYPE_NAME
            prev == "enum" -> GoxSyntaxHighlighter.ENUM_NAME
            isEnumMember(tokenStart) -> GoxSyntaxHighlighter.ENUM_MEMBER
            isJsxContext(tokenStart) -> GoxSyntaxHighlighter.JSX_TAG
            isJsxAttribute(pos) -> GoxSyntaxHighlighter.JSX_ATTRIBUTE
            // 内置类型（string/int/bool…）：与变量名、自定义类型名都不同色。
            // 放在声明/枚举/JSX 判定之后，避免 `type string …` / `enum` 成员等同名冲突。
            // 后跟 '(' 时是类型转换（string(x)），按调用色更符合直觉，故排在 FUNCTION_CALL 之后。
            nextNonWhitespace(pos) == '(' -> GoxSyntaxHighlighter.FUNCTION_CALL
            word in GoxSyntaxHighlighter.BUILTIN_TYPES -> GoxSyntaxHighlighter.BUILTIN_TYPE
            word[0].isUpperCase() -> GoxSyntaxHighlighter.TYPE_NAME
            else -> GoxSyntaxHighlighter.IDENTIFIER
        }
    }

    /** pos 之后跳过空白的第一个完整单词（用于判断 type X 后跟 struct / interface / 别名）。 */
    private fun nextWord(from: Int): String? {
        var p = from
        while (p < bufferEnd && buffer[p].isWhitespace()) p++
        val start = p
        while (p < bufferEnd && (buffer[p].isLetterOrDigit() || buffer[p] == '_')) p++
        return if (p > start) buffer.subSequence(start, p).toString() else null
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
     * 一次性预扫描整个 buffer，收集所有 `enum Name [type] { ... }` 的花括号区间。
     * 替代旧的「每个标识符向后回溯到文件头」做法（那在大文件上是 O(n²) 卡顿源）。
     * start() 时算一次，后续 isEnumMember 只做区间包含判断，O(区间数)。
     */
    private fun computeEnumBodies(buf: CharSequence, end: Int): List<IntRange> {
        val out = mutableListOf<IntRange>()
        var i = 0
        while (i < end) {
            if (buf[i] == 'e' && i + 4 <= end && buf.subSequence(i, i + 4).toString() == "enum") {
                var j = i + 4
                while (j < end && buf[j] != '{' && buf[j] != '\n') j++
                if (j < end && buf[j] == '{') {
                    var depth = 0
                    var k = j
                    while (k < end) {
                        when (buf[k]) {
                            '{' -> depth++
                            '}' -> {
                                depth--
                                if (depth == 0) { out.add(j..k); k++; break }
                            }
                        }
                        k++
                    }
                    i = k
                    continue
                }
            }
            i++
        }
        return out
    }

    /**
     * 一次性预扫描，收集所有 struct 体内「函数类型字段」名字 token 的起始偏移：
     *   `onOutput func(string)` / `sig onPick func([]string)` / `pub onX func(int)`
     * 即 struct 体内「标识符 + 空白 + func 关键字」中标识符的起点。这些名字按函数声明色着色。
     * 不做「标识符」严格词法切分，靠边界（前一字符非标识符字符、后跳空白恰好 func）足够精确：
     * struct 体内不存在 `x := func(){}` 这类局部赋值，故不会误伤。
     */
    private fun computeFuncFieldStarts(buf: CharSequence, end: Int): Set<Int> {
        val out = HashSet<Int>()
        var i = 0
        while (i < end) {
            if (isWordAt(buf, i, end, "struct")) {
                var j = i + 6
                while (j < end && buf[j] != '{' && buf[j] != '\n') j++
                if (j < end && buf[j] == '{') {
                    var depth = 0
                    var k = j
                    while (k < end) {
                        when (buf[k]) {
                            '{' -> depth++
                            '}' -> {
                                depth--
                                if (depth == 0) break
                            }
                        }
                        // 标识符起点：前一字符不是标识符字符。
                        if (isIdentStartChar(buf[k]) && (k == j + 1 || !isIdentPartChar(buf[k - 1]))) {
                            var e = k + 1
                            while (e < end && isIdentPartChar(buf[e])) e++
                            // 后跳空白恰好是 func 关键字 → 函数类型字段名。
                            var a = e
                            while (a < end && buf[a] == ' ') a++
                            if (isWordAt(buf, a, end, "func")) out.add(k)
                            k = e - 1
                        }
                        k++
                    }
                    i = k
                    continue
                }
            }
            i++
        }
        return out
    }

    /**
     * 一次性预扫描，收集所有「标识符 + 赋值号 + func 字面量」中标识符的起点：
     *   `cb := func(){}` / `cb = func(int) string {...}`
     * 即赋值号(:= 或 =)右侧紧跟 func 关键字的变量名。语义上该变量持有函数，
     * 按 FUNCTION_DECL(蓝) 着色，与结构体函数字段同类。
     * 只匹配右侧紧跟 func 的模式，不误伤 `x := someFunc()` / `x := 42` / `sig w = 5`。
     */
    private fun computeFuncVarStarts(buf: CharSequence, end: Int): Set<Int> {
        val out = HashSet<Int>()
        var k = 0
        while (k < end) {
            // 标识符起点：前一字符不是标识符字符。
            if (isIdentStartChar(buf[k]) && (k == 0 || !isIdentPartChar(buf[k - 1]))) {
                var e = k + 1
                while (e < end && isIdentPartChar(buf[e])) e++
                // 标识符后跳空白，找赋值号 := 或 =。
                var a = e
                while (a < end && buf[a] == ' ') a++
                val assignEnd: Int = when {
                    a + 1 < end && buf[a] == ':' && buf[a + 1] == '=' -> a + 2
                    a < end && buf[a] == '=' && (a + 1 >= end || buf[a + 1] != '=') -> a + 1
                    else -> -1
                }
                if (assignEnd >= 0) {
                    // 赋值号后跳空白，若紧跟 func 关键字 → 该标识符是函数变量。
                    var b = assignEnd
                    while (b < end && buf[b] == ' ') b++
                    if (isWordAt(buf, b, end, "func")) out.add(k)
                }
                k = e - 1
            }
            k++
        }
        return out
    }

    private fun isWordAt(buf: CharSequence, at: Int, end: Int, word: String): Boolean {
        if (at < 0 || at + word.length > end) return false
        if (buf.subSequence(at, at + word.length).toString() != word) return false
        // 词边界：前/后都不是标识符字符。
        if (at > 0 && isIdentPartChar(buf[at - 1])) return false
        val after = at + word.length
        if (after < end && isIdentPartChar(buf[after])) return false
        return true
    }

    private fun isIdentStartChar(c: Char): Boolean = c.isLetter() || c == '_'
    private fun isIdentPartChar(c: Char): Boolean = c.isLetterOrDigit() || c == '_'

    /** 当前 token 是否落在任一 enum 体的花括号区间内。 */
    private fun isEnumMember(at: Int): Boolean = enumBodies.any { at in it }

    /** JSX 标签名：前面紧邻 `<` 或 `</`（跳过空白）。 */
    private fun isJsxContext(at: Int): Boolean {
        var p = at - 1
        while (p >= 0 && buffer[p].isWhitespace()) p--
        if (p >= 0 && buffer[p] == '<') return true
        if (p >= 0 && buffer[p] == '/') {
            var q = p - 1
            while (q >= 0 && buffer[q].isWhitespace()) q--
            if (q >= 0 && buffer[q] == '<') return true
        }
        return false
    }

    /** JSX 属性名：后跟 `=` 或 `?=`（可选属性），且向后 2000 字符内最近的尖括号是未闭合的 `<`（开标签内）。 */
    private fun isJsxAttribute(pos: Int): Boolean {
        var after = pos
        while (after < bufferEnd && buffer[after].isWhitespace()) after++
        if (after >= bufferEnd) return false
        if (buffer[after] == '?') { // 可选属性 attr?={expr}
            after++
            while (after < bufferEnd && buffer[after].isWhitespace()) after++
        }
        if (after >= bufferEnd || buffer[after] != '=') return false
        var p = pos - 1
        val limit = maxOf(0, pos - 2000)
        while (p >= limit) {
            val c = buffer[p]
            if (c == '>') return false
            if (c == '<') {
                var q = p - 1
                while (q >= 0 && buffer[q].isWhitespace()) q--
                return q < 0 || buffer[q] != '/'
            }
            p--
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
