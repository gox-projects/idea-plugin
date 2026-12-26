// GoX 源码轻量扫描器：基于 GoxLexer 的纯词法 token 流上做结构识别。
//
// 服务两类编辑特性（均为 IDE 层纯本地行为，不依赖 JNI 语义）：
//  - 参数名 inlay hints：函数声明参数名 → 调用处实参位置提示；
//  - line markers：函数声明 → 引用跳转 gutter（decl 定位）。
//
// 纯函数、零平台依赖：可直接在单测中以纯文本驱动（GoxLexer 本身不触碰平台 API）。
package io.gox.idea.editing

import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import io.gox.idea.lang.GoxLexer
import io.gox.idea.lang.GoxSyntaxHighlighter

object GxSourceScanner {

    data class Tok(val type: IElementType, val start: Int, val end: Int) {
        fun text(s: CharSequence): String = s.substring(start, end).toString()

        /** 空白与注释：结构识别时一律跳过。 */
        fun isIgnorable(): Boolean =
            type == TokenType.WHITE_SPACE || type == GoxSyntaxHighlighter.LINE_COMMENT ||
                type == GoxSyntaxHighlighter.BLOCK_COMMENT

        /** 标识符形态的 token（名字/参数名/实参起点判定用）。 */
        fun isIdentLike(s: CharSequence): Boolean =
            start < end && (s[start].isLetter() || s[start] == '_')
    }

    /** 一个具名函数/方法声明的结构切片。 */
    data class FuncDecl(
        val nameOffset: Int,
        val name: String,
        val parenOpen: Int,
        val parenClose: Int,
        /** 参数名列表；含未命名参数（如变参 ...T）时为空列表（本声明不产生参数提示）。 */
        val params: List<String>,
        /** 方法 receiver 的类型名（func (r T) / func (r *T) → T）；普通函数为 null。 */
        val receiverType: String? = null,
    )

    /** interface 声明里的方法签名（无方法体，纯签名行）。 */
    data class InterfaceMethod(val name: String, val nameOffset: Int)

    /** 一个 interface 声明的结构切片。 */
    data class InterfaceDecl(
        val name: String,
        val nameOffset: Int,
        val methods: List<InterfaceMethod>,
    )

    fun lex(text: CharSequence): List<Tok> {
        val lexer = GoxLexer()
        lexer.start(text, 0, text.length, 0)
        val out = ArrayList<Tok>()
        while (lexer.tokenType != null) {
            out.add(Tok(lexer.tokenType!!, lexer.tokenStart, lexer.tokenEnd))
            lexer.advance()
        }
        return out
    }

    private fun nonWs(tokens: List<Tok>, from: Int): Tok? {
        var i = from
        while (i < tokens.size && tokens[i].isIgnorable()) i++
        return if (i < tokens.size) tokens[i] else null
    }

    /** 左/右括号判定（PAREN token，每个括号一个 token）。 */
    private fun Tok.isOpenParen(s: CharSequence): Boolean =
        type == GoxSyntaxHighlighter.PAREN && text(s) == "("

    private fun Tok.isCloseParen(s: CharSequence): Boolean =
        type == GoxSyntaxHighlighter.PAREN && text(s) == ")"

    /** tokens[from..to) 的括号深度（用于判断逗号是否顶层）。 */
    private fun depth(tokens: List<Tok>, s: CharSequence, from: Int, to: Int): Int {
        var d = 0
        for (k in from until to) {
            if (tokens[k].isOpenParen(s)) d++
            if (tokens[k].isCloseParen(s)) d--
        }
        return d
    }

    /** receiver 括号内 tokens[from, closeIdx) 的类型名：取最后一个标识符 token（兼容 r T / r *T）。 */
    private fun receiverTypeName(text: CharSequence, tokens: List<Tok>, from: Int, closeIdx: Int): String? {
        var last: Tok? = null
        for (k in from until closeIdx) {
            val t = tokens[k]
            if (t.isIgnorable()) continue
            if (t.isIdentLike(text)) last = t
        }
        return last?.text(text)
    }

    /**
     * 扫描 interface 声明：`type X interface { ... }` 体内的顶层方法签名
     * （`Name(...)`，无方法体）。嵌套类型字面量不追踪——签名行是纯声明。
     */
    fun interfaceDeclarations(text: CharSequence): List<InterfaceDecl> {
        val tokens = lex(text)
        val out = ArrayList<InterfaceDecl>()
        var i = 0
        while (i < tokens.size) {
            val t = tokens[i]
            if (t.type != GoxSyntaxHighlighter.TYPE_KEYWORD || t.text(text) != "type") { i++; continue }
            val name = nonWs(tokens, i + 1) ?: break
            if (!name.isIdentLike(text)) { i++; continue }
            val kw = nonWs(tokens, tokens.indexOf(name) + 1) ?: break
            if (kw.type != GoxSyntaxHighlighter.TYPE_KEYWORD || kw.text(text) != "interface") { i = tokens.indexOf(name); continue }
            val brace = nonWs(tokens, tokens.indexOf(kw) + 1) ?: break
            if (brace.type != GoxSyntaxHighlighter.BRACE || brace.text(text) != "{") { i = tokens.indexOf(name); continue }
            val openIdx = tokens.indexOf(brace)
            // 配对 '}'（忽略字符串/注释，是单 token；嵌套只会来自方法签名内的类型括号）
            var d = 0
            var closeIdx = -1
            var k = openIdx
            while (k < tokens.size) {
                val tk = tokens[k]
                if (tk.type == GoxSyntaxHighlighter.BRACE) {
                    if (tk.text(text) == "{") d++ else { d--; if (d == 0) { closeIdx = k; break } }
                }
                k++
            }
            if (closeIdx < 0) { i = openIdx; continue }
            // 体内顶层方法签名：标识符形态 token（签名行带 '(' 会被 lexer 归为
            // FUNCTION_CALL，与 IDENTIFIER 都认）紧跟 '('，配对后无方法体
            val methods = ArrayList<InterfaceMethod>()
            var j = openIdx + 1
            while (j < closeIdx) {
                val sig = tokens[j]
                if (sig.type != GoxSyntaxHighlighter.IDENTIFIER && sig.type != GoxSyntaxHighlighter.FUNCTION_CALL) { j++; continue }
                val sigOpen = nonWs(tokens, j + 1)
                if (sigOpen == null || !sigOpen.isOpenParen(text)) { j++; continue }
                val sigOpenIdx = tokens.indexOf(sigOpen)
                val sigClose = matchingClose(tokens, text, sigOpenIdx)
                if (sigClose < 0 || sigClose >= closeIdx) break
                methods.add(InterfaceMethod(sig.text(text), sig.start))
                j = sigClose + 1
            }
            out.add(InterfaceDecl(name.text(text), name.start, methods))
            i = closeIdx
        }
        return out
    }

    /** depth 的公开形态：flip 意图等外部纯词法分析复用。 */
    fun parenDepth(tokens: List<Tok>, s: CharSequence, from: Int, to: Int): Int =
        depth(tokens, s, from, to)

    /** matchingClose 的公开形态：flip 意图等外部纯词法分析复用。 */
    fun matchingCloseIndex(tokens: List<Tok>, s: CharSequence, at: Int): Int =
        matchingClose(tokens, s, at)

    /** 从 index at（含）开始匹配与 at 处 '(' 配对的 ')' 的 token 下标；找不到返回 -1。 */
    private fun matchingClose(tokens: List<Tok>, s: CharSequence, at: Int): Int {
        var d = 0
        var k = at
        while (k < tokens.size) {
            if (tokens[k].isOpenParen(s)) d++
            if (tokens[k].isCloseParen(s)) {
                d--
                if (d == 0) return k
            }
            k++
        }
        return -1
    }

    /**
     * 扫描全部具名函数/方法声明：
     *   func Name(...)           —— 顶层/局部函数
     *   pub func Name(...)
     *   func (r T) Name(...)     —— 方法（receiver 括号跳过）
     * 匿名函数 func(){} 不产出。参数名逐段解析：每段（顶层逗号分隔）首个
     * 标识符 token 为参数名；任一段无名（变参/纯类型）则 params 为空。
     */
    fun funcDeclarations(text: CharSequence): List<FuncDecl> {
        val tokens = lex(text)
        val out = ArrayList<FuncDecl>()
        var i = 0
        while (i < tokens.size) {
            if (tokens[i].type != GoxSyntaxHighlighter.FUNCTION_KEYWORD) { i++; continue }
            val afterFunc = nonWs(tokens, i + 1) ?: break
            var nameTok: Tok? = null
            var openTok: Tok? = null
            var receiverType: String? = null
            if (afterFunc.isOpenParen(text)) {
                // 方法 receiver：func (r T) Name(...) —— 跳过 receiver 括号后取名字
                val close = matchingClose(tokens, text, i + 1)
                if (close < 0) { i++; continue }
                receiverType = receiverTypeName(text, tokens, i + 1, close)
                val name = nonWs(tokens, close + 1) ?: break
                if (!name.isIdentLike(text)) { i++; continue }
                nameTok = name
                openTok = nonWs(tokens, tokens.indexOf(name) + 1)
            } else {
                if (!afterFunc.isIdentLike(text)) { i++; continue }
                nameTok = afterFunc
                openTok = nonWs(tokens, tokens.indexOf(afterFunc) + 1)
            }
            val open = openTok ?: break
            if (!open.isOpenParen(text)) { i++; continue }
            val closeIdx = matchingClose(tokens, text, tokens.indexOf(open))
            if (closeIdx < 0) { i++; continue }
            out.add(
                FuncDecl(
                    nameOffset = nameTok!!.start,
                    name = nameTok.text(text),
                    parenOpen = open.start,
                    parenClose = tokens[closeIdx].start,
                    params = paramNames(text, tokens, tokens.indexOf(open) + 1, closeIdx),
                    receiverType = receiverType,
                )
            )
            i = closeIdx
        }
        return out
    }

    /** tokens[from, closeIdx) 区间按顶层逗号切段；每段首个标识符为参数名。 */
    private fun paramNames(text: CharSequence, tokens: List<Tok>, from: Int, closeIdx: Int): List<String> {
        val names = ArrayList<String>()
        var segStart = from
        var ok = true
        var i = from
        fun flush(end: Int) {
            if (!ok) { segStart = end + 1; return }
            var p = segStart
            while (p < end && tokens[p].isIgnorable()) p++
            if (p < end && tokens[p].isIdentLike(text)) names.add(tokens[p].text(text)) else ok = false
            segStart = end + 1
        }
        while (i < closeIdx) {
            val tk = tokens[i]
            if (tk.type == GoxSyntaxHighlighter.OPERATOR && tk.text(text) == "," && depth(tokens, text, from, i) == 0) {
                flush(i)
            }
            i++
        }
        flush(closeIdx - 1)
        return if (ok) names else emptyList()
    }

    /**
     * 参数名提示：每个具名声明（params 非空）的调用处，按实参位置给出 `<param>: ` 提示。
     * 返回 (提示插入 offset —— 实参首个非空白字符, 提示文本)；同 offset 去重。
     * 标准库/未声明 callee 不提示（无参数名来源，避免猜测）。
     */
    fun parameterHints(text: CharSequence): List<Pair<Int, String>> {
        val tokens = lex(text)
        val decls = funcDeclarations(text).associateBy { it.name }
        if (decls.isEmpty()) return emptyList()
        val out = LinkedHashMap<Int, String>()
        var i = 0
        while (i < tokens.size) {
            val t = tokens[i]
            val isNameToken = t.type == GoxSyntaxHighlighter.IDENTIFIER || t.type == GoxSyntaxHighlighter.FUNCTION_CALL
            if (!isNameToken) { i++; continue }
            val open = nonWs(tokens, i + 1) ?: break
            if (!open.isOpenParen(text)) { i++; continue }
            val decl = decls[t.text(text)]
            if (decl == null || decl.params.isEmpty()) { i++; continue }
            val closeIdx = matchingClose(tokens, text, tokens.indexOf(open))
            if (closeIdx < 0) { i++; continue }
            // 实参切段：跳过空实参（调用未写完时 args 少于 params 属正常，只提示已出现的）
            var argIdx = 0
            var segStart = tokens.indexOf(open) + 1
            var j = segStart
            var hasArg = false
            while (j < closeIdx) {
                val tk = tokens[j]
                if (tk.isIgnorable()) { j++; continue }
                val topLevelComma = tk.type == GoxSyntaxHighlighter.OPERATOR &&
                    tk.text(text) == "," && depth(tokens, text, tokens.indexOf(open) + 1, j) == 0
                if (topLevelComma) {
                    emitArg(out, tokens, text, segStart, j, decl, argIdx)
                    argIdx++
                    segStart = j + 1
                    hasArg = false
                } else {
                    hasArg = true
                }
                j++
            }
            if (hasArg) emitArg(out, tokens, text, segStart, closeIdx, decl, argIdx)
            i++ // 继续扫：实参内可能嵌套更多调用（add(1, add(2, 3)) 两层都要提示）
        }
        return out.map { (off, label) -> off to label }
    }

    private fun emitArg(
        out: LinkedHashMap<Int, String>,
        tokens: List<Tok>,
        text: CharSequence,
        segStart: Int,
        segEnd: Int,
        decl: FuncDecl,
        argIdx: Int,
    ) {
        if (argIdx >= decl.params.size) return
        var p = segStart
        while (p < segEnd && tokens[p].isIgnorable()) p++
        if (p >= segEnd) return // 空实参（调用未写完）
        val label = decl.params[argIdx] + ": "
        out.putIfAbsent(tokens[p].start, label)
    }

    /**
     * 类型 hints：`let x = <字面量>` / `var x = <字面量>` / `x := <字面量>`
     * 在变量名后提示推断类型（`x: string`）。
     * 只对【字面量初始化】提示——纯词法可零猜测推断；调用/标识符初始化不提示。
     * 已有显式类型注解（let x string = ...）不提示。
     */
    fun literalTypeHints(text: CharSequence): List<Pair<Int, String>> {
        val tokens = lex(text)
        val out = LinkedHashMap<Int, String>()
        var i = 0
        while (i < tokens.size) {
            val t = tokens[i]
            if (t.type != GoxSyntaxHighlighter.IDENTIFIER) { i++; continue }
            val prev = nonWsBefore(tokens, i) ?: run { i++; continue }
            val declKw = prev.type == GoxSyntaxHighlighter.KEYWORD &&
                (prev.text(text) == "let" || prev.text(text) == "var")
            // 短声明 `x := v`：名字之后的第一个 token 是 ':'
            val next = nonWs(tokens, i + 1)
            val shortDecl = next != null && next.type == GoxSyntaxHighlighter.OPERATOR && next.text(text) == ":"
            if (!declKw && !shortDecl) { i++; continue }

            // 名字之后找 '='：途中 ':'（短声明 :=）跳过；显式类型注解则放弃
            var j = i + 1
            var annotated = false
            while (j < tokens.size) {
                val tk = tokens[j]
                if (tk.isIgnorable()) { j++; continue }
                if (tk.type == GoxSyntaxHighlighter.OPERATOR && tk.text(text) == "=") break
                if (tk.type == GoxSyntaxHighlighter.OPERATOR && tk.text(text) == ":") { j++; continue }
                if (tk.type in EXPLICIT_TYPE_TOKENS) { annotated = true; break }
                break // 其他 token（非 =）：不是声明初始化形态
            }
            if (annotated || j >= tokens.size) { i++; continue }

            // '=' 之后跳过空白取初始值 token
            var v = j + 1
            while (v < tokens.size && tokens[v].isIgnorable()) v++
            val ty = inferLiteral(tokens, text, v)
            if (ty != null) out.putIfAbsent(t.end, ": $ty")
            i++
        }
        return out.map { (off, label) -> off to label }
    }

    private val EXPLICIT_TYPE_TOKENS: Set<IElementType> = setOf(
        GoxSyntaxHighlighter.BUILTIN_TYPE, GoxSyntaxHighlighter.TYPE_NAME,
        GoxSyntaxHighlighter.TYPE_KEYWORD, GoxSyntaxHighlighter.IDENTIFIER,
    )

    private fun nonWsBefore(tokens: List<Tok>, index: Int): Tok? {
        var i = index - 1
        while (i >= 0 && tokens[i].isIgnorable()) i--
        return if (i >= 0) tokens[i] else null
    }

    /** 从 valueIdx 起的字面量类型推断：STRING/NUMBER/CONSTANT(true|false)，带符号也认。 */
    private fun inferLiteral(tokens: List<Tok>, text: CharSequence, fromIdx: Int): String? {
        var idx = fromIdx
        while (idx < tokens.size && tokens[idx].isIgnorable()) idx++
        if (idx >= tokens.size) return null
        var t = tokens[idx]
        if (t.type == GoxSyntaxHighlighter.OPERATOR && (t.text(text) == "-" || t.text(text) == "+")) {
            idx++
            while (idx < tokens.size && tokens[idx].isIgnorable()) idx++
            t = tokens.getOrNull(idx) ?: return null
        }
        return when {
            t.type == GoxSyntaxHighlighter.STRING -> "string"
            t.type == GoxSyntaxHighlighter.NUMBER -> {
                val s = t.text(text)
                if (s.any { it == '.' || it == 'e' || it == 'E' }) "float64" else "int"
            }
            t.type == GoxSyntaxHighlighter.CONSTANT -> if (t.text(text) == "nil") null else "bool"
            else -> null
        }
    }

    /**
     * 递归调用检测：返回 [decl] 函数体内对自身名字的调用（`name(`）的 offset 列表。
     * 纯词法启发式：体内与参数同名的标识符可能被误判（保守方向——多标一个
     * 递归图标无害），跨文件/闭包重绑定不追踪。
     */    fun recursiveCalls(text: CharSequence, decl: FuncDecl): List<Int> {
        val tokens = lex(text)
        val openIdx = tokens.indexOfFirst { it.start == decl.parenOpen }
        if (openIdx < 0) return emptyList()
        val closeIdx = matchingClose(tokens, text, openIdx)
        if (closeIdx < 0) return emptyList()
        // 函数体：parenClose 之后（可能隔着返回类型）第一个 '{' 到配对 '}'
        var bodyOpen = -1
        var i = closeIdx + 1
        while (i < tokens.size) {
            val t = tokens[i]
            if (t.isIgnorable()) { i++; continue }
            if (t.type == GoxSyntaxHighlighter.BRACE && t.text(text) == "{") { bodyOpen = i; break }
            // 下一个声明开始仍未找到体（非法/畸形代码）——放弃
            if (t.type == GoxSyntaxHighlighter.FUNCTION_KEYWORD) break
            i++
        }
        if (bodyOpen < 0) return emptyList()
        var d = 0
        var bodyClose = -1
        var k = bodyOpen
        while (k < tokens.size) {
            val t = tokens[k]
            if (t.type == GoxSyntaxHighlighter.BRACE) {
                if (t.text(text) == "{") d++
                else { d--; if (d == 0) { bodyClose = k; break } }
            }
            k++
        }
        if (bodyClose < 0) return emptyList()

        val out = ArrayList<Int>()
        var j = bodyOpen + 1
        while (j < bodyClose) {
            val t = tokens[j]
            val isNameToken = t.type == GoxSyntaxHighlighter.IDENTIFIER || t.type == GoxSyntaxHighlighter.FUNCTION_CALL
            if (isNameToken && t.text(text) == decl.name) {
                val next = nonWs(tokens, j + 1)
                if (next != null && next.isOpenParen(text)) out.add(t.start)
            }
            j++
        }
        return out
    }

    /** 方法链中的调用点：hint 放在调用收括号之后，hover 查询用方法名起点。 */
    data class ChainCall(val hintOffset: Int, val nameOffset: Int, val name: String)

    /**
     * 方法链调用点检测（总链环 ≥ 2 才产出，单环无中间类型可提示）：
     *   b.DoWork().bitSize()       →  两个调用点（b 是普通 receiver）
     *   strings.New().W("a").W(2)  →  三个调用点
     *   bar().baz()                →  两个调用点（链头自身是调用也计入）
     *   x.foo() / foo(a)           →  单环不产出（普通调用不误报）
     * 链头无环时不消费（i++ 继续），实参里的嵌套链作为独立链头照常检出。
     * 字符串/注释是单 token 天然不干扰；多行链（. 前换行）同源支持。
     */
    fun methodChainCalls(text: CharSequence): List<ChainCall> {
        val tokens = lex(text)
        val out = ArrayList<ChainCall>()
        var i = 0
        while (i < tokens.size) {
            val t = tokens[i]
            // 链头：receiver（标识符/调用/字符串/数字），且前一个非空白 token 不是 '.'（外层链的环）
            val isReceiver = t.type == GoxSyntaxHighlighter.IDENTIFIER ||
                t.type == GoxSyntaxHighlighter.FUNCTION_CALL ||
                t.type == GoxSyntaxHighlighter.STRING || t.type == GoxSyntaxHighlighter.NUMBER
            if (!isReceiver) { i++; continue }
            val prev = nonWsBefore(tokens, i)
            if (prev != null && prev.type == GoxSyntaxHighlighter.OPERATOR && prev.text(text) == ".") { i++; continue }

            // 链头自身是调用（name(...)）→ 计入第 1 环
            val calls = ArrayList<ChainCall>()
            var j = i + 1
            val headNext = nonWs(tokens, i + 1)
            if (headNext != null && headNext.isOpenParen(text)) {
                val openIdx = tokens.indexOf(headNext)
                val closeIdx = matchingClose(tokens, text, openIdx)
                if (closeIdx >= 0) {
                    calls.add(ChainCall(tokens[closeIdx].end, t.start, t.text(text)))
                    j = closeIdx + 1
                }
            }
            // 后续 .name(...) 环
            while (true) {
                val dot = nonWs(tokens, j) ?: break
                if (dot.type != GoxSyntaxHighlighter.OPERATOR || dot.text(text) != ".") break
                val name = nonWs(tokens, tokens.indexOf(dot) + 1) ?: break
                if (name.type != GoxSyntaxHighlighter.FUNCTION_CALL && name.type != GoxSyntaxHighlighter.IDENTIFIER) break
                val open = nonWs(tokens, tokens.indexOf(name) + 1) ?: break
                if (!open.isOpenParen(text)) break
                val openIdx = tokens.indexOf(open)
                val closeIdx = matchingClose(tokens, text, openIdx)
                if (closeIdx < 0) break
                calls.add(ChainCall(tokens[closeIdx].end, name.start, name.text(text)))
                j = closeIdx + 1
            }
            if (calls.size >= 2) {
                out.addAll(calls)
                i = maxOf(j, i + 1) // 整链消费（链环内部不再作为链头重复检出）
            } else {
                i++ // 无环/单环：只前进一步，实参里的嵌套链照常检出
            }
        }
        return out
    }
}
