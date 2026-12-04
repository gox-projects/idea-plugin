package io.gox.idea.lsp

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.platform.lsp.api.LspServerSupportProvider
import com.intellij.platform.lsp.api.ProjectWideLspServerDescriptor

/**
 * 用 IntelliJ 平台内置的 LSP 客户端（com.intellij.modules.lsp）接入 gox-lsp，
 * 取代旧的 LSP4IJ 第三方依赖。
 *
 * 打开 .gx 文件时按需启动 gox-lsp（stdio JSON-RPC），诊断/补全/导航/Hover 等
 * 由平台 LSP 实现自动映射到 IntelliJ API。
 */
internal class GoxLspServerSupportProvider : LspServerSupportProvider {

    override fun fileOpened(
        project: Project,
        file: VirtualFile,
        serverStarter: LspServerSupportProvider.LspServerStarter
    ) {
        if (file.extension == "gx") {
            serverStarter.ensureServerStarted(GoxLspServerDescriptor(project))
        }
    }

    private class GoxLspServerDescriptor(project: Project) :
        ProjectWideLspServerDescriptor(project, "GoX Language Server") {

        override fun isSupportedFile(file: VirtualFile): Boolean = file.extension == "gx"

        override fun createCommandLine(): GeneralCommandLine {
            val exe = GoxExecutableResolver.resolve(GoxSettings.getInstance().lspExecutablePath)
                ?: throw IllegalStateException(
                    "gox-lsp not found. Install it (see gox-core/cmd/gox-lsp) or set the path in " +
                        "Settings | Languages & Frameworks | GoX."
                )
            return GeneralCommandLine(exe).apply {
                // gox-lsp 通过 stdin/stdout 通信；工作目录设为项目根，便于解析模块相对路径
                project.basePath?.let { withWorkDirectory(it) }
                withCharset(Charsets.UTF_8)
            }
        }
    }
}
