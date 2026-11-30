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

    private fun tempExe(dir: File, name: String = "gox-lsp"): File {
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
        val found = GoxExecutableResolver.resolve(configured = f.absolutePath, pathEnv = dir.absolutePath)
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
