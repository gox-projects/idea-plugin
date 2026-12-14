// 原生 PSI 文件的语义上下文（硬切后替代旧 RemotePsiFactory 的上下文载体）。
//
// 旧影子树把 SnapshotReader/rpc/snapshotId 存在 RemotePsiFactory 里，扩展点靠
// instanceof RemotePsiFile → getFactory() 取。原生树没有 factory，改用 IDEA 标准的
// PsiElement userData 挂载同一份上下文，扩展点统一通过 RemotePsiContext.of(file) 读取。
//
// 这样所有扩展点不再依赖任何影子 PSI 类型，Kotlin 侧仍零语言语义——上下文只是
// (reader, rpc, documentId) 三元组，由建树入口注入。
package dev.remotepsi.psi

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.openapi.util.Key
import dev.remotepsi.reader.SnapshotReader

class RemotePsiContext(
    val reader: SnapshotReader,
    val rpc: SemanticRpcClient,
    val documentId: Long
) {
    val snapshotId: Long = reader.snapshotId
    val documentVersion: Long = reader.documentVersion

    companion object {
        private val KEY: Key<RemotePsiContext> = Key.create("remotepsi.native.context")

        /** 注入上下文到原生 PsiFile（建树入口调用）。 */
        @JvmStatic
        fun attach(file: PsiFile, ctx: RemotePsiContext) {
            file.putUserData(KEY, ctx)
        }

        /** 从任意 PsiElement 取上下文：先查自身，再沿 containingFile 找。 */
        @JvmStatic
        fun of(element: PsiElement?): RemotePsiContext? {
            if (element == null) return null
            var e: PsiElement? = element
            while (e != null) {
                val ctx = e.getUserData(KEY)
                if (ctx != null) return ctx
                if (e is PsiFile) break
                e = e.parent
            }
            val file = element.containingFile ?: return null
            file.getUserData(KEY)?.let { return it }
            // 兜底：元素可能来自平台生成的副本 PSI（parent 链上的 PsiFile 不是建树入口挂
            // KEY 的那一个）。此时经 VirtualFile → RemotePsiBridge 绑定拿到同一份
            // (reader, rpc)，重建等价上下文。补全/跳转走 offset 不受影响，但
            // Rename/FindUsages 依赖此处拿到上下文，缺它即整项失效。
            return ofFile(file)
        }

        /** 从 PsiFile 取上下文：先查 userData，再回退到 VFS 绑定。 */
        @JvmStatic
        fun ofFile(file: PsiFile?): RemotePsiContext? {
            if (file == null) return null
            file.getUserData(KEY)?.let { return it }
            val vf = file.virtualFile ?: return null
            val binding = try {
                RemotePsiBridge.get(file.project).binding(vf)
            } catch (t: Throwable) { null } ?: return null
            val ctx = RemotePsiContext(binding.reader(), binding.rpc(), binding.reader().documentId)
            file.putUserData(KEY, ctx) // 缓存，避免每次重建
            return ctx
        }

        /**
         * 取元素对应的 Snapshot nodeId（供语义 RPC：resolve/rename/findUsages）。
         *
         * 主路径是建树时 [dev.remotepsi.nativeast.NativeTreeIndexer] 前序挂载的 userData。
         * 但该挂载依赖 Snapshot/PSI 节点数严格相等，编辑触发 self-heal 时偶发失配会让整树
         * 放弃挂载（见 issue: snapshotNodes=225 psiNodes=218）。兜底按元素起点 offset 从
         * Snapshot 的叶子索引反查 nodeId——实测该 nodeId 与 gx-core 语义层 nodeId 同一套
         * （distance 定义=187、引用=330、point=70），可直接喂给 findUsages/rename/resolve。
         */
        @JvmStatic
        fun snapshotNodeIdOf(element: PsiElement?): Long {
            val direct = dev.remotepsi.nativeast.NativeTreeIndexer.nodeIdOf(element)
            if (direct != dev.remotepsi.reader.SnapshotReader.INVALID_INDEX) return direct
            if (element == null) return dev.remotepsi.reader.SnapshotReader.INVALID_INDEX
            val ctx = of(element) ?: return dev.remotepsi.reader.SnapshotReader.INVALID_INDEX
            val start = element.textRange?.startOffset ?: return dev.remotepsi.reader.SnapshotReader.INVALID_INDEX
            val node = ctx.reader.findElementAt(start) ?: return dev.remotepsi.reader.SnapshotReader.INVALID_INDEX
            return node.nodeId()
        }

        /**
         * 取元素的协议 typeId（原生树 elementType 名为 "TYPE_<id>"）。
         * 非该格式返回 -1。零语言语义：只是数字解析。
         */
        @JvmStatic
        fun typeIdOf(element: PsiElement?): Int {
            val name = element?.node?.elementType?.toString() ?: return -1
            // 文件根用 IFileElementType（toString 含 "FILE"），对应协议 TYPE_FILE=1。
            if (!name.startsWith("TYPE_")) {
                if (name.contains("FILE", ignoreCase = true)) return RemoteTypeIds.TYPE_FILE
                return -1
            }
            return try { name.substring(5).toInt() } catch (e: NumberFormatException) { -1 }
        }

        /** 经语义 RPC 解析元素到目标原生元素；无目标/过期返回 null。 */
        @JvmStatic
        fun resolveElement(element: PsiElement?): PsiElement? {
            val ctx = of(element) ?: return null
            val nodeId = snapshotNodeIdOf(element)
            if (nodeId == SnapshotReader.INVALID_INDEX) return null
            val target = ctx.rpc.resolve(ctx.snapshotId, ctx.documentVersion, nodeId) ?: return null
            // 按 (documentId, snapshotId) 反查，避免跨文档/跨代 nodeId 覆盖（评审 P1-2）。
            return dev.remotepsi.nativeast.NativeTreeIndexer.elementOfNodeId(
                ctx.documentId, ctx.snapshotId, target)
        }
    }
}
