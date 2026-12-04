package io.gox.idea.lsp

import java.io.File

/**
 * gox-lsp 可执行文件发现逻辑，参数可注入以便独立测试。
 *
 * 解析顺序：
 *   1. 显式配置的路径（settings 传入）
 *   2. PATH 中的 gox-lsp
 *   3. 常见安装位置（~/.gox/bin、~/.local/bin、/usr/local/bin）
 */
object GoxExecutableResolver {

    fun resolve(
        configured: String,
        pathEnv: String? = System.getenv("PATH"),
        home: String = System.getProperty("user.home")
    ): String? {
        // 1. 显式配置
        if (configured.isNotEmpty()) {
            val f = File(configured.trim())
            if (f.isFile && f.canExecute()) return f.absolutePath
        }

        // 2. PATH
        findOnPath("gox-lsp", pathEnv)?.let { return it }

        // 3. 常见安装位置（Windows 上可执行文件带 .exe，与 PATH 查找保持一致）
        val exeName = if (File.separatorChar == '\\') "gox-lsp.exe" else "gox-lsp"
        val candidates = listOf(
            "$home/.gox/bin/$exeName",
            "$home/.gox/$exeName",
            "$home/.local/bin/$exeName",
            "/usr/local/bin/$exeName",
            "/usr/bin/$exeName"
        )
        return candidates.map(::File).firstOrNull { it.isFile && it.canExecute() }?.absolutePath
    }

    fun findOnPath(name: String, pathEnv: String?): String? {
        if (pathEnv.isNullOrEmpty()) return null
        val exeName = if (File.separatorChar == '\\') "$name.exe" else name
        return pathEnv.split(File.pathSeparator)
            .map { File(it, exeName) }
            .firstOrNull { it.isFile && it.canExecute() }
            ?.absolutePath
    }
}
