package io.gox.idea.nativebridge

import org.junit.Assert.*
import org.junit.Test

/**
 * JNI 端到端测试：验证 IDEA 进程内直调 .so 的全语义链（无 gxserver / 无 TCP）。
 *
 * .so 由构建流程（native/build.sh → processResources）打包进测试 classpath。
 */
class JniBridgeTest {

    private val src = """package main

import "fmt"

var x = 100
pub func Greet(name string) string { return fmt.Sprintf("Hi %s", name) }
func main() {
    let y = Greet("world")
    fmt.Println(y)
}
""".trimIndent() + "\n"

    private val uri = "file:///jni/test.gx"
    private fun open() {
        GxNativeBridge.open(uri, src, 3L, 9001L, 7001L)
    }

    @Test
    fun `open produces snapshot bytes`() {
        assertTrue("native available", GxNativeBridge.available)
        val bytes = GxNativeBridge.open(uri, src, 3L, 9001L, 7001L)
        assertNotNull("snapshot bytes", bytes)
        assertTrue("snapshot non-empty", bytes!!.isNotEmpty())
        // ABI v2 header: magic(8) + protocolVersion(4) ... 首 8 字节是 MAGIC
        assertEquals("ABI magic low byte", 0x01, bytes[0].toInt() and 0xFF)
    }

    @Test
    fun `semantic tokens contain Greet function`() {
        assertTrue("native available", GxNativeBridge.available)
        open()
        val toks = GxNativeBridge.semanticTokens(uri)
        assertNotNull(toks)
        assertTrue("has Greet token", toks!!.any { it.name == "Greet" && it.role == 1 })
    }

    @Test
    fun `hover returns real std signature for Sprintf`() {
        assertTrue("native available", GxNativeBridge.available)
        open()
        val line = src.lines().indexOfFirst { it.contains("fmt.Sprintf") }
        val col = src.lines()[line].indexOf("Sprintf")
        val h = GxNativeBridge.hover(uri, line, col)
        assertNotNull("hover on Sprintf", h)
        assertTrue("real signature", h!!.typeText?.contains("func(format string") == true)
    }

    @Test
    fun `symbols contain Greet`() {
        assertTrue("native available", GxNativeBridge.available)
        open()
        val syms = GxNativeBridge.symbols(uri)
        assertNotNull(syms)
        assertTrue("Greet symbol present", syms!!.any { it.name == "Greet" })
    }

    @Test
    fun `panic in Go is recovered not crashing JVM`() {
        assertTrue("native available", GxNativeBridge.available)
        // 该测试验证崩溃纪律：即使内部异常，JVM 仍存活（若 SIGABRT 整个测试进程会直接死）。
        open()
        val h = GxNativeBridge.hover(uri, 0, 0) // 非符号位置，应安全返回 null 而非崩
        // 走到这里即证明 JVM 存活
        assertTrue("still alive", GxNativeBridge.available)
    }
}
