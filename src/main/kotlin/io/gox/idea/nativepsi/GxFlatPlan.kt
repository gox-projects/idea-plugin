// 扁平数据 → 构建计划（token 流 + 事件流），供原生 Lexer/Parser 共享。
//
// 两套独立数据（Go 侧 FlatParse 一次返回）：
//   - Tokens[]：独立词法流（compiler.AllTokens），连续覆盖全文 → Lexer 的唯一 token 源；
//   - Nodes[]：语义结构树（前序、parent/firstChild/nextSibling）→ START/END 结构事件。
//
// 关键：语义叶子不连续覆盖全文，不能当 lexer token（PoC 已验证会导致区间拉伸/吞并）。
// 现在 token 全部来自 Tokens[]，Nodes[] 只按 UTF-16 偏移映射到 token 边界发结构事件，
// 非空白/注释 token 发 ADV（空白由 PsiBuilder 依 whitespaceTokenSet 自动处理）。
//
// 按源码文本缓存（有界 LRU）：createLexer() 与 parse() 对同一文本拿到同一份 plan，
// 保证 token/事件对齐；编辑后文本变化 → 新 plan → 原生重新解析。
package io.gox.idea.nativepsi

import com.intellij.psi.tree.IElementType

enum class GxEventKind { START, ADV, END }

class GxEvent(val kind: GxEventKind, val type: IElementType)

class GxFlatPlan(
    val source: String,
    val tokenType: Array<IElementType>,
    val tokenStart: IntArray,
    val tokenEnd: IntArray,
    val events: Array<GxEvent>,
    val nodeCount: Int,
    val leafCount: Int,
)

object GxFlatPlanFactory {
    // 有界缓存（PoC：64 份；避免编辑历史无限增长）。键为源码文本。
    private const val MAX = 64
    private val lock = Any()
    private val cache = object : LinkedHashMap<String, GxFlatPlan>(MAX, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, GxFlatPlan>?): Boolean =
            size > MAX
    }

    /** 取（或构建）源码对应的构建计划。 */
    @JvmStatic
    fun planFor(src: String): GxFlatPlan? {
        synchronized(lock) {
            cache[src]?.let { return it }
        }
        val flat = GxFlatNative.parse(src) ?: return null
        val plan = build(flat)
        synchronized(lock) { cache[src] = plan }
        return plan
    }

    private fun build(flat: GxFlatNative.FlatResult): GxFlatPlan {
        val tokens = flat.tokens
        val nodes = flat.nodes

        // ① Lexer token 流：完全来自独立词法 Tokens[]（连续覆盖全文）。
        //    空白/注释也在流里，映射为 WHITE_SPACE / COMMENT，由 PsiBuilder 依
        //    getWhitespaceTokens()/getCommentTokens() 自动跳过（不显式发 ADV）。
        val tokType = Array(tokens.size) { GxNativeElementTypes.lexToken(tokens[it].kind, tokens[it].kindName) }
        val tokStart = IntArray(tokens.size) { tokens[it].startUtf16 }
        val tokEnd = IntArray(tokens.size) { tokens[it].endUtf16 }

        // ② 事件流：ADV 由 Tokens[] 按 offset 序驱动。
        //    关键（平台测试实测）：PsiBuilder 要求 lexer 吐出的【每个】token 都被
        //    advanceLexer() 消费，否则 prepareLightTree 报 "Tokens [...] were not
        //    inserted into the tree"。空白/注释 token 也必须有 ADV——PsiBuilder 在
        //    advance 到 WHITE_SPACE/COMMENT 类型时会自动把它们作为叶子插入当前 marker
        //    （由 getWhitespaceTokens()/getCommentTokens() 声明），无需显式建结构节点。
        //    START/END 由 Nodes[] 结构树的 DFS 生成——嵌套严格合法（区间排序会因
        //    共享区间/覆盖型锚点错乱，已实测）。DFS 中按 offset 把 ADV 补到最深的
        //    合适节点内，保证每个 token 归属正确且 PsiBuilder 栈式 mark/done 配对。
        val byIndex = HashMap<Int, GxFlatNative.FlatNode>(nodes.size * 2)
        for (n in nodes) byIndex[n.index] = n

        // 全部 token 的 (offset, type)，按源码序（Tokens[] 本身已有序）
        val advOff = ArrayList<Int>()
        val advType = ArrayList<IElementType>()
        for (t in tokens) {
            advOff.add(t.startUtf16)
            advType.add(tokType[t.index])
        }
        var advNext = 0
        val events = ArrayList<GxEvent>(nodes.size * 2 + advOff.size)

        // 先把 offset < bound 的未发 token 全部 ADV
        fun flushBefore(bound: Int) {
            while (advNext < advOff.size && advOff[advNext] < bound) {
                events.add(GxEvent(GxEventKind.ADV, advType[advNext]))
                advNext++
            }
        }

        // 显式栈 DFS（不吃 JVM 栈），按 firstChild/nextSibling 前序遍历，visited 防环。
        // 与成熟的 NativeAstBuilder.toCompact 同构，数据源换成 JNI 扁平节点。
        val visited = HashSet<Int>()
        var cur = 0 // 根节点紧凑下标恒为 0
        val pendingEnd = ArrayDeque<Int>() // 待发 END 的复合节点
        while (cur != -1) {
            val n = byIndex[cur] ?: break
            if (!visited.add(cur)) { cur = n.nextSibling; continue }
            events.add(GxEvent(GxEventKind.START, GxNativeElementTypes.composite(n.kindName)))
            pendingEnd.addLast(cur)
            // 进入第一个子节点前，补发落在 [start, firstChild.start) 的 token
            val fc = if (n.firstChild >= 0) byIndex[n.firstChild]?.startUtf16 else null
            flushBefore(fc ?: (n.endUtf16 + 1))
            cur = n.firstChild
            // 当前分支走到头：把落在该节点区间内的剩余 token 补发，再发 END，转下一兄弟
            while (cur == -1 && pendingEnd.isNotEmpty()) {
                val done = pendingEnd.removeLast()
                val dn = byIndex[done] ?: continue
                flushBefore(dn.endUtf16 + 1)
                events.add(GxEvent(GxEventKind.END, GxNativeElementTypes.composite(dn.kindName)))
                cur = dn.nextSibling
                if (cur != -1) {
                    val cn = byIndex[cur]
                    if (cn != null) flushBefore(cn.startUtf16)
                }
            }
        }
        // 尾部补发（防御）
        flushBefore(Int.MAX_VALUE)

        return GxFlatPlan(
            flat.source,
            tokType, tokStart, tokEnd,
            events.toTypedArray(),
            nodes.size, tokens.size,
        )
    }
}
