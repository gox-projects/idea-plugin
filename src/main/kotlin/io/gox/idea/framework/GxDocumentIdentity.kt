package io.gox.idea.framework

import java.nio.file.Path
import java.nio.file.Paths

/**
 * .gx 文档 → framework/GX 后端的身份映射（纯逻辑，无平台依赖，可独立单测）。
 *
 * 三个 id 的分工：
 *  - [documentId]：文档身份，uri 的 FNV-1a 64 位稳定 hash；gxserver 每文档一个进程。
 *  - [snapshotId]：快照身份；取 documentId，使快照文件路径稳定为
 *    `<outDir>/snapshot-<documentId>.bin`，FileViewProviderFactory 可直接定位。
 *  - [version]：文档版本（编辑器 modificationStamp），换代时 gxserver 与 RPC 客户端
 *    据此丢弃过期结果。
 *
 * FNV-1a 64 与 gxcore/framework 的稳定路径算法同族；这里只做文档级 id，
 * 节点级 id 由 gxcore 在 Snapshot 内物化，两者互不干扰。
 */
object GxDocumentIdentity {
    private const val OFFSET_BASIS = 14695981039346656037UL
    private const val PRIME = 1099511628211UL

    /** uri 的 FNV-1a 64 位 hash；非 0（0 被 gxserver 判为非法）。 */
    @JvmStatic
    fun documentId(uri: String): Long {
        var h = OFFSET_BASIS
        for (b in uri.toByteArray(Charsets.UTF_8)) {
            h = (h xor (b.toULong() and 0xFFu)) * PRIME
        }
        val id = h.toLong()
        return if (id == 0L) 1L else id
    }

    /** snapshotId 与 documentId 共用，保证快照文件路径稳定。 */
    @JvmStatic
    fun snapshotId(documentId: Long): Long = documentId

    /** gxserver 发布/工厂读取的快照路径：<outDir>/snapshot-<id>.bin。 */
    @JvmStatic
    fun snapshotPath(outDir: String, snapshotId: Long): Path =
        Paths.get(outDir, "snapshot-$snapshotId.bin")
}
