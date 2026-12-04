package io.gox.idea.lsp

import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * gox-lsp 可执行文件发现逻辑的纯单元测试（不依赖 IDE 运行时）。
 *
 * 覆盖用户最可能踩的坑：配了路径但路径无效、PATH 里找不到、常见安装位置命中。
 */
class GoxExecutableResolverTest {

    // Windows 下 gox-lsp 构建产物是 gox-lsp.exe，PATH/常见位置查找都带后缀；
    // 测试夹具必须与实际平台一致，否则断言的是不存在的场景。
    private fun exeName(): String =
        if (File.separatorChar == '\\') "gox-lsp.exe" else "gox-lsp"

    private fun tempExe(dir: File, name: String = exeName()): File {
        dir.mkdirs()
        val f = File(dir, name)
        f.writeText("#!/bin/sh\nexit 0\n")
        f.setExecutable(true)
        return f
    }

    @Test
    fun `configured path wins when valid`() {
        val dir = createTempDir()
        val exe = tempExe(dir)
        val found = GoxExecutableResolver.resolve(exe.absolutePath, pathEnv = null)
        assertEquals(exe.absolutePath, found)
    }

    @Test
    fun `invalid configured path falls back to PATH`() {
        val dir = createTempDir()
        val exe = tempExe(dir)
        val found = GoxExecutableResolver.resolve(
            configured = "/nonexistent/gox-lsp",
            pathEnv = dir.absolutePath
        )
        assertEquals(exe.absolutePath, found)
    }

    @Test
    fun `empty config discovers from PATH`() {
        val dir = createTempDir()
        val exe = tempExe(dir)
        val found = GoxExecutableResolver.resolve(configured = "", pathEnv = dir.absolutePath)
        assertEquals(exe.absolutePath, found)
    }

    @Test
    fun `common install location is discovered`() {
        val home = createTempDir()
        val exe = tempExe(File(home, ".gox/bin"))
        val found = GoxExecutableResolver.resolve(configured = "", pathEnv = null, home = home.absolutePath)
        assertEquals(exe.absolutePath, found)
    }

    @Test
    fun `non-executable file is ignored`() {
        val dir = createTempDir()
        val f = File(dir, "gox-lsp")
        f.writeText("not executable")
        f.setExecutable(false)
        // Windows 的 File.canExecute() 对任意普通文件都返回 true，
        // 用「目录不是文件」验证同一个「非可执行文件被忽略」分支。
        val configured = if (File.separatorChar == '\\') dir.absolutePath else f.absolutePath
        val found = GoxExecutableResolver.resolve(
            configured = configured,
            pathEnv = createTempDir().absolutePath,
            home = createTempDir().absolutePath
        )
        assertNull(found)
    }

    @Test
    fun `nothing found returns null`() {
        val found = GoxExecutableResolver.resolve(
            configured = "",
            pathEnv = createTempDir().absolutePath,
            home = createTempDir().absolutePath
        )
        assertNull(found)
    }

    private fun createTempDir(): File =
        File(System.getProperty("java.io.tmpdir"), "gox-resolver-${System.nanoTime()}-${Math.random().toLong()}").apply { mkdirs() }
}
