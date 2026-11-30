package io.gox.idea.lsp

import com.intellij.openapi.project.Project
import com.redhat.devtools.lsp4ij.LanguageServerFactory
import com.redhat.devtools.lsp4ij.client.LanguageClientImpl
import com.redhat.devtools.lsp4ij.server.StreamConnectionProvider
import org.jetbrains.annotations.NotNull

/**
 * 供 LSP4IJ 的 <server> 扩展点使用，创建 gox-lsp 连接。
 */
class GoxLanguageServerFactory : LanguageServerFactory {

    @NotNull
    override fun createConnectionProvider(@NotNull project: Project): StreamConnectionProvider =
        GoxLanguageServer(project)

    // 使用 LSP4IJ 默认 LanguageClientImpl；gox-lsp 为标准 LSP，无需自定义客户端能力。
    @NotNull
    override fun createLanguageClient(@NotNull project: Project): LanguageClientImpl =
        LanguageClientImpl(project)
}
