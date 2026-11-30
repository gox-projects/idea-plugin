package io.gox.idea.lsp

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.openapi.project.Project
import com.redhat.devtools.lsp4ij.server.OSProcessStreamConnectionProvider
import java.io.File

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
        val exe = resolveExecutable()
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

    private fun resolveExecutable(): String? {
        // 1. 显式配置
        val configured = GoxSettings.getInstance().lspExecutablePath.trim()
        if (configured.isNotEmpty()) {
            val f = File(configured)
            if (f.isFile && f.canExecute()) return f.absolutePath
        }

        // 2. PATH
        findOnPath("gox-lsp")?.let { return it }

        // 3. 常见安装位置
        val home = System.getProperty("user.home")
        val candidates = listOf(
            "$home/.gox/bin/gox-lsp",
            "$home/.gox/gox-lsp",
            "$home/.local/bin/gox-lsp",
            "/usr/local/bin/gox-lsp",
            "/usr/bin/gox-lsp"
        )
        return candidates.map(::File).firstOrNull { it.isFile && it.canExecute() }?.absolutePath
    }

    private fun findOnPath(name: String): String? {
        val path = System.getenv("PATH") ?: return null
        return path.split(File.pathSeparator)
            .map { File(it, if (File.separatorChar == '\\') "$name.exe" else name) }
            .firstOrNull { it.isFile && it.canExecute() }
            ?.absolutePath
    }
}
