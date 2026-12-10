package io.gox.idea.framework

import com.intellij.lang.Language
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.FileViewProvider
import com.intellij.psi.FileViewProviderFactory
import com.intellij.psi.PsiManager
import com.intellij.psi.SingleRootFileViewProvider
import dev.remotepsi.nativeast.NativeAstBuilder
import dev.remotepsi.nativeast.NativeTreeIndexer
import dev.remotepsi.psi.ByidTreeService
import dev.remotepsi.psi.NativeFileViewProvider
import dev.remotepsi.psi.RemoteFileType
import dev.remotepsi.psi.RemotePsiBridge
import dev.remotepsi.psi.RemotePsiContext
import dev.remotepsi.reader.SnapshotReader
import dev.remotepsi.semantic.TcpSemanticRpcClient
import java.nio.file.Files

private val LOG = Logger.getInstance("io.gox.GxFileViewProviderFactory")

/**
 * .gx 的 FileViewProvider 工厂（P4：.gx 走 framework 轨 B 原生树）。
 *
 * 打开 .gx 时：
 *  1. 由 uri 算稳定 documentId/snapshotId（[GxDocumentIdentity]）；
 *  2. 首次访问同步 open gxserver（OPEN_DOCUMENT 发布 Snapshot 到 outDir）；
 *  3. 读 Snapshot → [NativeAstBuilder.buildFromSnapshot] 建真实原生 PSI 树；
 *  4. [ByidTreeService] 绑定 byId + [RemotePsiContext] 注入语义上下文；
 *  5. 返回 [NativeFileViewProvider]——framework 的 11 个 RemotePSI provider
 *     自动获得跳转/hover/引用/重命名/语义高亮，Kotlin 侧零语言语义。
 *
 * 未配置 gxserver（[GxSemanticService.enabled]=false）或 Snapshot 缺失时返回 null，
 * 交平台默认 Provider，行为可降级——不会因后端缺失让 IDE 报错。
 */
class GxFileViewProviderFactory : FileViewProviderFactory {
    override fun createFileViewProvider(
        file: VirtualFile,
        language: Language,
        manager: PsiManager,
        eventSystemEnabled: Boolean,
    ): FileViewProvider {
        // 内部建树重入：framework NativeAstBuilder.createFileFromText 会再次触发本工厂，
        // 用 BUILDING 标志断开递归（与 framework RemoteFileViewProviderFactory 同款）。
        if (NativeAstBuilder.isBuilding()) return decline(manager, file, eventSystemEnabled)
        if (file.extension != "gx") return decline(manager, file, eventSystemEnabled)

        val svc = GxSemanticService.getInstance()
        if (!svc.enabled || svc.snapshotDir == null) return decline(manager, file, eventSystemEnabled)

        val project: Project = manager.project
        val uri = file.url
        val documentId = GxDocumentIdentity.documentId(uri)
        val snapshotId = GxDocumentIdentity.snapshotId(documentId)
        val version = if (file.modificationStamp > 0) file.modificationStamp else 1L

        // 首次访问：同步 open（OPEN_DOCUMENT 会先发布 Snapshot，之后才能读到树）。
        val rpc: TcpSemanticRpcClient? = svc.rpc(documentId)
        if (!svc.isOpen(documentId, uri, version)) {
            val source = try {
                VfsUtilCore.loadText(file)
            } catch (t: Throwable) {
                LOG.warn("load .gx source failed: ${file.path}", t)
                return decline(manager, file, eventSystemEnabled)
            }
            svc.ensureOpenAndPrefetch(documentId, uri, source, snapshotId, version, openSync = true)
        }
        if (rpc == null) return decline(manager, file, eventSystemEnabled)

        val snapPath = GxDocumentIdentity.snapshotPath(svc.snapshotDir!!.toString(), snapshotId)
        if (!Files.isRegularFile(snapPath)) {
            LOG.warn("gx snapshot missing: $snapPath")
            return decline(manager, file, eventSystemEnabled)
        }

        val reader = try {
            SnapshotReader.open(snapPath)
        } catch (t: Throwable) {
            LOG.warn("open gx snapshot failed: $snapPath", t)
            return decline(manager, file, eventSystemEnabled)
        }
        // 身份校验：快照的 documentId 必须与计算值一致，否则不接管。
        if (reader.documentId != documentId) {
            try { reader.close() } catch (ignored: Throwable) { }
            LOG.warn("gx snapshot documentId mismatch: ${reader.documentId} != $documentId")
            return decline(manager, file, eventSystemEnabled)
        }

        return try {
            val built = NativeAstBuilder.getInstance().buildFromSnapshot(
                project, documentId, reader, ByidTreeService.getInstance(), file.name)
            val nativeFile = built.psiFile
            NativeTreeIndexer.attach(nativeFile, reader)
            RemotePsiContext.attach(nativeFile, RemotePsiContext(reader, rpc, documentId))
            RemotePsiBridge.get(project).bind(file, reader, rpc)
            NativeFileViewProvider(
                manager, nativeFile, RemoteFileType.INSTANCE.language,
                reader, RemoteFileType.INSTANCE, file, eventSystemEnabled,
            )
        } catch (t: Throwable) {
            LOG.warn("build native GX PSI failed: ${file.path}", t)
            try { reader.close() } catch (ignored: Throwable) { }
            decline(manager, file, eventSystemEnabled)
        }
    }

    /**
     * 不接管时返回平台默认的 lexer-only Provider，走 GoxParserDefinition 建叶子树，
     * 词法高亮与 LSP 诊断照常工作；后端缺失不会让 IDE 报错或让 .gx 文件从项目树消失。
     *
     * 注意：FileViewProviderFactory.createFileViewProvider 的返回被标注 @NotNull，
     * 绝不能返回 null（Kotlin `null as FileViewProvider` 会抛 NPE，导致所有 .gx
     * 文件建树失败）。平台只在「没有注册 factory」时才自建默认 Provider；既然本
     * 扩展点已注册，就必须显式构造默认实现作降级。
     */
    private fun decline(manager: PsiManager, file: VirtualFile, eventSystemEnabled: Boolean): FileViewProvider =
        SingleRootFileViewProvider(manager, file, eventSystemEnabled)
}
