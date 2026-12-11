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
    fun `diagnostics report syntax errors with utf16 columns`() {
        assertTrue("native available", GxNativeBridge.available)
        val badUri = "file:///jni/bad.gx"
        val badSrc = "package main\nfunc demo() {\n  var x =\n}\n"
        GxNativeBridge.open(badUri, badSrc, 3L, 9002L, 7002L)
        val diags = GxNativeBridge.diagnostics(badUri)
        assertNotNull("diagnostics non-null", diags)
        assertTrue("syntax error reported", diags!!.isNotEmpty())
        assertTrue("has parse code", diags.any { it.code == "parse" })
        assertTrue("severity error", diags.all { it.severity == 1 })
        assertTrue("utf16 range valid", diags.all { it.utf16Col >= 0 && it.endUtf16Col > it.utf16Col })
        // 干净源码无诊断
        val cleanUri = "file:///jni/clean.gx"
        GxNativeBridge.open(cleanUri, src, 3L, 9003L, 7003L)
        assertTrue("clean source no diagnostics", GxNativeBridge.diagnostics(cleanUri)!!.isEmpty())
    }

    @Test
    fun `format reformats jsx and keeps go unchanged`() {
        assertTrue("native available", GxNativeBridge.available)
        // 含 JSX 的乱格式源码：子元素应与 return 同层逐行缩进
        val jsx = "package ui\nfunc view() any {\nreturn <div><span>hi</span></div>\n}\n"
        val r = GxNativeBridge.format(jsx)
        assertNotNull("format result non-null", r)
        assertTrue("jsx changed", r!!.changed)
        assertTrue("children indented", r.text.contains("    <span>hi</span>"))
        // 幂等：二次格式化不再变化
        val r2 = GxNativeBridge.format(r.text)
        assertNotNull(r2)
        assertTrue("format idempotent", !r2!!.changed)
        // 纯 Go 源码原样保留（gox-core 设计：Go 片段交开发者书写）
        val go = "package main\nfunc main() {}\n"
        val rg = GxNativeBridge.format(go)
        assertNotNull(rg)
        assertTrue("go unchanged", !rg!!.changed && rg.text == go)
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
