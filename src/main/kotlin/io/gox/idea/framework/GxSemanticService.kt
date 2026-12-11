package io.gox.idea.framework

import io.gox.idea.nativebridge.GxNativeBridge

/**
 * GX 语义后端可用性（JNI 进程内版）。
 *
 * 历史：本类原先负责启动 gxserver 子进程 + TcpSemanticRpcClient + 快照目录。
 * 迁移到 JNI 后，全部语义由 [GxNativeBridge] 在 IDEA 进程内直调 .so 完成：
 *  - .gx 的 PSI 建树与语义上下文由 GxFileViewProviderFactory 经 JniSemanticRpcClient 装配；
 *  - 本类仅保留 enabled 查询，供 framework 遗留的 RemoteFileViewProviderFactory 判定是否降级。
 *
 * [rpc] 恒返回 null：遗留 framework 路径拿不到 RPC 就走 NOOP，不干扰新的 JNI 路径。
 */
class GxSemanticService {
    val enabled: Boolean get() = GxNativeBridge.available

    /** 兼容旧调用点的占位；JNI 路径不使用本方法（语义走 JniSemanticRpcClient）。 */
    fun rpc(documentId: Long): dev.remotepsi.semantic.TcpSemanticRpcClient? = null
    val serverBin: String? get() = null
    val outDir: String? get() = null
    val snapshotDir: java.nio.file.Path? get() = null
    fun isOpen(documentId: Long, uri: String, version: Long): Boolean = false
    fun ensureOpenAndPrefetch(
        documentId: Long, uri: String, source: String, snapshotId: Long, version: Long,
        openSync: Boolean = false, importPath: String? = null,
    ) { /* no-op：JNI 路径在 JniSemanticRpcClient 构造时即 open */ }
    fun close() { }

    companion object {
        const val SERVER_PROP = "gx.semantic.server"
        const val OUT_PROP = "gx.semantic.out"

        @JvmStatic
        fun getInstance(): GxSemanticService = try {
            com.intellij.openapi.application.ApplicationManager.getApplication()
                .getService(GxSemanticService::class.java) ?: INSTANCE
        } catch (t: Throwable) {
            INSTANCE
        }

        private val INSTANCE = GxSemanticService()
    }
}
