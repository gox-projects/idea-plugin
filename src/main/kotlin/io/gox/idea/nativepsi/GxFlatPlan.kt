// 扁平节点 → 构建计划（token 流 + 事件流），供原生 Lexer/Parser 共享。
//
// gxcore 的扁平节点数组已按源码序前序排列（sourcePreorder），且叶子区间单调不重叠。
// 一次前序遍历即可同时产出：
//   - tokens：叶子 token（IElementType + UTF16 区间）——Lexer 消费；
//   - events：START/ADV/END 事件——PsiParser 用 PsiBuilder mark/done 回放。
//
// 按源码文本缓存（有界 LRU）：PsiBuilder 构造时 createLexer() 与 parse() 各自取 plan，
// 二者对同一文本拿到同一份，保证 token/事件对齐；编辑后文本变化 → 新 plan → IntelliJ
// 原生触发重新解析，天然满足“Document 修改 → 重新调用 Go Parser → 新 AST”。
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
        val nodes = flat.nodes
        val byIndex = HashMap<Int, GxFlatNative.FlatNode>(nodes.size * 2)
        for (n in nodes) byIndex[n.index] = n

        val tokType = ArrayList<IElementType>()
        val tokStart = ArrayList<Int>()
        val tokEnd = ArrayList<Int>()
        val events = ArrayList<GxEvent>()

        // 显式栈前序遍历（等价递归，不吃 JVM 栈），直接走 firstChild/nextSibling 结构——
        // 与已验证的 SnapshotTreeBuilder.toCompact 同一算法，只是数据源从 Snapshot 换成 JNI 扁平节点。
        // 环/重复防御用 visited set（按紧凑下标）。
        val visited = HashSet<Int>()
        var cur = 0 // 根节点紧凑下标恒为 0
        val stack = ArrayDeque<Int>() // 待发 END 的复合节点紧凑下标
        while (cur != -1) {
            val n = byIndex[cur] ?: break
            if (!visited.add(cur)) { cur = n.nextSibling; continue }
            if (n.leaf) {
                val t = GxNativeElementTypes.leaf(n.kindName)
                tokType.add(t); tokStart.add(n.startUtf16); tokEnd.add(n.endUtf16)
                events.add(GxEvent(GxEventKind.ADV, t))
                cur = n.nextSibling
            } else {
                val t = GxNativeElementTypes.composite(n.kindName)
                events.add(GxEvent(GxEventKind.START, t))
                stack.addLast(cur)
                cur = n.firstChild
            }
            // 当前分支走到头：弹栈发 END，转下一个兄弟
            while (cur == -1 && stack.isNotEmpty()) {
                val done = stack.removeLast()
                val dn = byIndex[done]!!
                events.add(GxEvent(GxEventKind.END, GxNativeElementTypes.composite(dn.kindName)))
                cur = dn.nextSibling
            }
        }

        return GxFlatPlan(
            flat.source,
            tokType.toTypedArray(),
            tokStart.toIntArray(), tokEnd.toIntArray(),
            events.toTypedArray(),
            nodes.size, tokType.size,
        )
    }
}
