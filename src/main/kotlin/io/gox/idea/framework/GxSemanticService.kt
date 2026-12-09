package io.gox.idea.framework

import com.intellij.openapi.application.ApplicationManager
import dev.remotepsi.semantic.TcpRpcChannel
import dev.remotepsi.semantic.TcpSemanticRpcClient
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.ConcurrentHashMap

/**
 * GX 语义后端装配（IDEA applicationService 的纯逻辑核心）。
 *
 * 每个 .gx 文档对应一个 gxserver 子进程 + [TcpSemanticRpcClient] + 独立 TCP 通道，
 * 与 framework 的 TsgoSemanticService 同构，区别只在后端：
 *  - tsgo 拉外部 tsc/tsgo LSP；
 *  - GX 直接消费 gox-core 统一核心（gxserver 内部 Parse/Analyze/Query，无外部 LSP）。
 *
 * 语义 RPC 的 wire 契约由 gxserver 与 [TcpSemanticRpcClient] 双向锁定（见
 * runtime-go/cmd/gxserver 的 TestClientWireContract）。
 *
 * 系统属性（未配置 gxserver 时 [enabled]=false，零副作用）：
 *  -Dgx.semantic.server=<gxserver 二进制>      必需
 *  -Dgx.semantic.out=<snapshot 输出目录>        必需
 *
 * 线程契约：跨进程 I/O 全部在 executeOnPooledThread 后台执行；IDE 扩展点只读本地缓存。
 */
class GxSemanticService {
    private data class Conn(val channel: TcpRpcChannel, val client: TcpSemanticRpcClient)
    private data class OpenKey(val uri: String, val version: Long)

    private val conns = ConcurrentHashMap<Long, Conn>()
    private val failedDocs = ConcurrentHashMap.newKeySet<Long>()
    private val opened = ConcurrentHashMap<Long, OpenKey>()

    val serverBin: String? = System.getProperty(SERVER_PROP)
    val outDir: String? = System.getProperty(OUT_PROP)

    val enabled: Boolean get() =
        serverBin != null && outDir != null &&
            Files.isExecutable(Paths.get(serverBin)) && Files.isDirectory(Paths.get(outDir))

    /** snapshot 发布目录（供 FileViewProviderFactory 读取）。 */
    val snapshotDir: Path? get() = outDir?.let { Paths.get(it) }

    /**
     * 返回该文档的真实语义客户端；未启用/启动失败返回 null（framework 侧降级为 NOOP）。
     * 懒启动、幂等、线程安全。
     */
    fun rpc(documentId: Long): TcpSemanticRpcClient? {
        if (!enabled || failedDocs.contains(documentId)) return null
        conns[documentId]?.let { return it.client }
        return synchronized(this) {
            conns[documentId]?.let { return it.client }
            try {
                val ch = TcpRpcChannel(serverBin!!, "-out", outDir!!)
                val c = TcpSemanticRpcClient(ch, documentId)
                conns[documentId] = Conn(ch, c)
                c
            } catch (t: Throwable) {
                System.err.println("GxSemanticService: spawn gxserver failed: $t")
                failedDocs.add(documentId)
                null
            }
        }
    }

    /**
     * 打开文档并后台预取语义。立即返回，不阻塞 EDT。
     * OPEN_DOCUMENT 会先让 gxserver 发布 Snapshot，随后读 Snapshot 建 PSI 的
     * FileViewProviderFactory 才能拿到树——故 [open] 必须在建树前同步完成。
     *
     * @param openSync=true 时同步执行 openTsgo（建 PSI 前必须）；默认走后台仅预取。
     */
    fun ensureOpenAndPrefetch(
        documentId: Long, uri: String, source: String, snapshotId: Long, version: Long,
        openSync: Boolean = false,
    ) {
        val c = rpc(documentId) ?: return
        val key = OpenKey(uri, version)
        if (key == opened[documentId]) return
        opened[documentId] = key
        if (openSync) {
            try {
                c.openTsgo(uri, source, snapshotId, version)
            } catch (t: Throwable) {
                System.err.println("GxSemanticService open failed: $t")
                failedDocs.add(documentId)
                return
            }
        }
        ApplicationManager.getApplication().executeOnPooledThread {
            try {
                if (!openSync) c.openTsgo(uri, source, snapshotId, version)
                c.prefetchSemanticTokens(uri).get()
                val tokens = c.semanticTokens(snapshotId, version, uri)
                for (off in tokens.map { it.startUtf16 }.distinct()) {
                    c.prefetchHover(uri, off).get()
                }
            } catch (t: Throwable) {
                System.err.println("GxSemanticService prefetch failed: $t")
            }
        }
    }

    /** 是否已为 (documentId,uri,version) 打开过（供工厂判定是否需同步 open）。 */
    fun isOpen(documentId: Long, uri: String, version: Long): Boolean =
        opened[documentId] == OpenKey(uri, version)

    fun close() {
        for (conn in conns.values) {
            try { conn.client.close() } catch (ignored: Throwable) { }
        }
        conns.clear()
        failedDocs.clear()
        opened.clear()
    }

    companion object {
        const val SERVER_PROP = "gx.semantic.server"
        const val OUT_PROP = "gx.semantic.out"

        @JvmStatic
        fun getInstance(): GxSemanticService = try {
            ApplicationManager.getApplication()
                .getService(GxSemanticService::class.java) ?: INSTANCE
        } catch (t: Throwable) {
            INSTANCE
        }

        private val INSTANCE = GxSemanticService()
    }
}
