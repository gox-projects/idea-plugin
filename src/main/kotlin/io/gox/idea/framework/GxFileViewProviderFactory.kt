package io.gox.idea.framework

import com.intellij.lang.Language
import com.intellij.openapi.diagnostic.ControlFlowException
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.FileViewProvider
import com.intellij.psi.FileViewProviderFactory
import com.intellij.psi.PsiManager
import com.intellij.psi.SingleRootFileViewProvider
import dev.remotepsi.nativeast.NativeAstBuilder
import dev.remotepsi.nativeast.NativeTreeIndexer
import dev.remotepsi.psi.ByidTreeService
import dev.remotepsi.psi.RemoteDocumentSync
import dev.remotepsi.psi.RemotePsiBridge
import dev.remotepsi.psi.RemotePsiContext
import dev.remotepsi.reader.SnapshotReader
import dev.remotepsi.semantic.JniSemanticRpcClient
import io.gox.idea.nativebridge.GxNativeBridge

private val LOG = Logger.getInstance("io.gox.GxFileViewProviderFactory")

/**
 * .gx 的 FileViewProvider 工厂 —— JNI 进程内版（无 gxserver / 无 TCP / 无快照文件）。
 *
 * 打开 .gx 时：
 *  1. 由 uri 算稳定 documentId/snapshotId（[GxDocumentIdentity]）；
 *  2. [JniSemanticRpcClient] 构造即 JNI open：gx.Service 在进程内解析源码、生成 Snapshot 字节；
 *  3. [SnapshotReader.fromBytes] 读字节 → [NativeAstBuilder.buildFromSnapshot] 建原生 PSI 树；
 *  4. [ByidTreeService] 绑定 byId + [RemotePsiContext] 注入语义上下文；
 *  5. 返回 built.provider——11 个 RemotePSI provider 经 JNI 客户端提供全部语义。
 *
 * .so 不可用或建树失败时返回平台默认 lexer-only Provider，行为可降级。
 */
class GxFileViewProviderFactory : FileViewProviderFactory {
    override fun createFileViewProvider(
        file: VirtualFile,
        language: Language,
        manager: PsiManager,
        eventSystemEnabled: Boolean,
    ): FileViewProvider {
        if (NativeAstBuilder.isBuilding()) return decline(manager, file, eventSystemEnabled)
        if (file.extension != "gx") return decline(manager, file, eventSystemEnabled)
        if (!GxNativeBridge.available) return decline(manager, file, eventSystemEnabled)

        val uri = file.url
        val documentId = GxDocumentIdentity.documentId(uri)
        val snapshotId = GxDocumentIdentity.snapshotId(documentId)
        val version = if (file.modificationStamp > 0) file.modificationStamp else 1L

        val source = try {
            VfsUtilCore.loadText(file)
        } catch (t: Throwable) {
            // IDEA 契约（与下方主 catch 一致）：控制流异常（CannotReadException /
            // ProcessCanceledException 等）绝不能 catch 后记日志再降级——平台在 validity
            // check / 重新animating provider 时会用这类异常表达"此刻不该读"，吞掉它并
            // decline 会把健康原生树永久降级为 lexer-only，导致 RemotePsiContext 缺失、
            // Rename/FindUsages/补全全部失效。必须原样抛回平台。
            if (t is ControlFlowException) throw t
            LOG.warn("load .gx source failed: ${file.path}", t)
            return decline(manager, file, eventSystemEnabled)
        }

        return try {
            // JNI open：进程内解析 + Snapshot 字节（替代 gxserver OPEN_DOCUMENT + 快照文件）。
            val rpc = JniSemanticRpcClient(uri, source, snapshotId, version, documentId)
            val bytes = rpc.snapshotBytes
                ?: return decline(manager, file, eventSystemEnabled).also {
                    LOG.warn("gx jni open returned no snapshot: ${file.path}")
                }
            val reader = SnapshotReader.fromBytes(bytes)
            val built = NativeAstBuilder.getInstance().buildFromSnapshot(
                manager.project, documentId, reader, ByidTreeService.getInstance(), file.name,
                file, rpc,
            )
            val attached = NativeTreeIndexer.attach(built.psiFile, reader)
            RemotePsiContext.attach(built.psiFile, RemotePsiContext(reader, rpc, documentId))
            RemotePsiBridge.get(manager.project).bind(file, reader, rpc)
            LOG.info("native GX PSI built OK: ${file.path} nodes=$attached lang=${built.psiFile.language.id}")

            // 【编辑实时语义】gx.Service 的 docState 只在首次 open 时写入；不挂这个钩子，
            // 键盘编辑后 PSI 文本跟 Document 走（§19 已修），但补全/诊断/hover/跳转仍查
            // 打开时的旧 docState —— 用户新敲的 `r.` 无候选、新输入的错误不报红。
            // 每次编辑用【同一 uri/身份/版本】重开：只替换 docState 的 query/table/ast/text，
            // 不改变 RemotePsiContext 的 snapshotId/version（避免语义查询被判 stale）。
            // PSI 自愈路径用专用 gx://self-heal uri，不会覆盖生产 docState。
            RemoteDocumentSync.ensureDocument(manager.project, file, reader)
            RemoteDocumentSync.setEditHook(documentId) { _, text ->
                try {
                    rpc.refresh(text)
                } catch (t: Throwable) {
                    LOG.warn("sync edited text to JNI service failed: ${file.path}", t)
                }
            }

            built.provider ?: decline(manager, file, eventSystemEnabled)
        } catch (t: Throwable) {
            // IDEA 契约：控制流异常（CannotReadException / ProcessCanceledException 等）
            // 绝不能 catch 后记日志，必须原样抛回平台，由其调度到正确锁上下文重试。
            // 否则会降级为 lexer-only 树，JNI 原生语义树永远建不起来（见报告 §12）。
            if (t is ControlFlowException) throw t
            LOG.warn("build native GX PSI (JNI) failed: ${file.path}", t)
            decline(manager, file, eventSystemEnabled)
        }
    }

    /** 不接管时返回平台默认 lexer-only Provider（@NotNull 契约，绝不能返回 null）。 */
    private fun decline(manager: PsiManager, file: VirtualFile, eventSystemEnabled: Boolean): FileViewProvider =
        SingleRootFileViewProvider(manager, file, eventSystemEnabled)
}
