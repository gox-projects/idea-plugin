package io.gox.idea.lsp

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.openapi.project.Project
import com.redhat.devtools.lsp4ij.server.OSProcessStreamConnectionProvider

/**
 * 启动 gox-lsp（stdio JSON-RPC）作为语言服务器进程。
 *
 * 可执行文件解析顺序：
 *   1. 插件设置里显式配置的路径
 *   2. PATH 中的 gox-lsp
 *   3. 常见安装位置（~/.gox/bin、~/.local/bin、/usr/local/bin）
 */
class GoxLanguageServer(project: Project) : OSProcessStreamConnectionProvider() {

    init {
        val exe = GoxExecutableResolver.resolve(GoxSettings.getInstance().lspExecutablePath)
            ?: throw IllegalStateException(
                "gox-lsp not found. Install it (see gox-core/cmd/gox-lsp) or set the path in " +
                    "Settings | Languages & Frameworks | GoX."
            )
        val cmd = GeneralCommandLine(exe).apply {
            // gox-lsp 通过 stdin/stdout 通信；把工作目录设为项目根，便于解析模块相对路径
            if (project.basePath != null) {
                withWorkDirectory(project.basePath)
            }
            withCharset(Charsets.UTF_8)
        }
        super.setCommandLine(cmd)
    }
}
