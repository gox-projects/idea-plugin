package io.gox.idea.nativebridge

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * gox-core 语义层的 JNI 桥（进程内直调 .so，无 gxserver、无 TCP、无快照文件）。
 *
 * .so 内嵌 gx.Service + gox-core 统一核心，导出 JNI 函数：
 *  - open()：解析源码、生成 Snapshot 字节（交给 SnapshotReader.fromBytes 建原生 PSI 树）；
 *  - query(op,...)：全部语义查询（hover/definition/references/findUsages/rename/
 *    semanticTokens/symbols/completion/resolve），JSON 返回。
 *
 * 崩溃纪律（PoC 实测）：每个 JNI 导出函数在 Go 侧强制 defer recover——panic 被兜住，
 * 不会 SIGABRT 整个 IDEA。fatal/segfault 属已知残留风险。
 *
 * 平台：native/lib/<os>-<arch>/libgoxnative.<ext> 由 build.gradle 打包进插件 jar；
 * 运行时按平台抽取到 temp 后 System.load（要求绝对路径）。
 */
object GxNativeBridge {
    private val gson = Gson()
    private var loaded = false

    @Synchronized
    fun ensureLoaded() {
        if (loaded) return
        val res = resourcePath()
        val stream = GxNativeBridge::class.java.getResourceAsStream(res)
            ?: throw UnsatisfiedLinkError("native lib not found in plugin resources: $res")
        val tmp = File.createTempFile("goxnative-", suffixForPlatform())
        tmp.deleteOnExit()
        stream.use { Files.copy(it, tmp.toPath(), StandardCopyOption.REPLACE_EXISTING) }
        tmp.setReadable(true, false)
        tmp.setExecutable(true, false)
        System.load(tmp.absolutePath)
        nativeInit()
        loaded = true
    }

    val available: Boolean
        get() = try { ensureLoaded(); true } catch (t: Throwable) { false }

    // ---- native 声明（JNI 符号与 Go 导出一一对应；object 方法编译为实例方法，符号名相同）----
    private external fun nativeInit()
    external fun open(uri: String, src: String, version: Long, snapshotId: Long, documentId: Long): ByteArray?
    external fun query(op: String, uri: String, line: Int, byteCol: Int, nodeId: Long, extra: String): String?
    external fun closeAll()

    // ---- 语义方法（typed）----
    fun hover(uri: String, line: Int, byteCol: Int): Hover? = parse(query("hover", uri, line, byteCol, 0, ""))
    fun hoverNode(uri: String, nodeId: Long): Hover? = parse(query("hoverNode", uri, 0, 0, nodeId, ""))
    fun definition(uri: String, line: Int, byteCol: Int): Def? = parse(query("definition", uri, line, byteCol, 0, ""))
    fun references(uri: String, line: Int, byteCol: Int): List<Ref>? = parseList(query("references", uri, line, byteCol, 0, ""))
    fun resolve(uri: String, nodeId: Long): Def? = parse(query("resolve", uri, 0, 0, nodeId, ""))
    fun findUsages(uri: String, nodeId: Long): List<Long>? = parseList(query("findUsages", uri, 0, 0, nodeId, ""))
    fun rename(uri: String, nodeId: Long, newName: String): List<TextEdit>? = parseList(query("rename", uri, 0, 0, nodeId, newName))
    fun semanticTokens(uri: String): List<Token>? = parseList(query("semanticTokens", uri, 0, 0, 0, ""))
    fun symbols(uri: String): List<Symbol>? = parseList(query("symbols", uri, 0, 0, 0, ""))
    fun completion(uri: String, line: Int, byteCol: Int): List<CompletionItem>? = parseList(query("completion", uri, line, byteCol, 0, ""))
    fun definitionCrossFile(uri: String, line: Int, byteCol: Int): FileDef? = parse(query("definitionCrossFile", uri, line, byteCol, 0, ""))
    /** 实时诊断：走 gxcore 门面（与 VSCode LSP 同源），返回行/UTF-16 列区间供 annotator 报红。 */
    fun diagnostics(uri: String): List<Diagnostic>? = parseList(query("diagnostics", uri, 0, 0, 0, ""))
    /** 格式化 .gx 全文：JSX 重排 + Go 片段缩进/空白规范化（与 VSCode LSP / gox fmt CLI 同源）。 */
    fun format(src: String): FormatResult? = parse(query("format", "", 0, 0, 0, src))

    /** 格式化纯 .go 全文：走 gxcore.FormatGo（标准 gofmt 语义）。 */
    fun formatGo(src: String): FormatResult? = parse(query("formatGo", "", 0, 0, 0, src))

    private inline fun <reified T> parse(json: String?): T? {
        if (json == null || json == "null") return null
        return try { gson.fromJson(json, T::class.java) } catch (t: Throwable) { null }
    }

    private inline fun <reified T> parseList(json: String?): List<T>? {
        if (json == null || json == "null") return null
        return try {
            val type = object : TypeToken<List<T>>() {}.type
            gson.fromJson<List<T>>(json, type)
        } catch (t: Throwable) { null }
    }

    // ---- DTO（对应 gx.Service 的 JSON 字段）----
    data class Hover(val name: String, val typeText: String?, val doc: String?, val role: Int,
                     val startUtf16: Int, val endUtf16: Int)
    data class Def(val nodeId: Long?, val startUtf16: Int, val endUtf16: Int,
                   val name: String?, val role: Int?)
    data class Ref(val nodeId: Long, val startUtf16: Int, val endUtf16: Int)
    data class TextEdit(val startUtf16: Int, val endUtf16: Int, val replacement: String)
    data class Token(val startUtf16: Int, val endUtf16: Int, val role: Int, val name: String?)
    data class Symbol(val name: String, val kind: Int, val startUtf16: Int, val endUtf16: Int)
    data class CompletionItem(val name: String, val kind: Int, val detail: String?)
    data class FileDef(val uri: String, val line: Int, val col: Int, val name: String?,
                       val startUtf16: Int, val endUtf16: Int)
    /** 诊断：Line 0 基；Utf16Col/EndUtf16Col 为行内 0 基 UTF-16 code unit 列。 */
    data class Diagnostic(val line: Int, val utf16Col: Int, val endUtf16Col: Int,
                          val code: String, val message: String, val severity: Int)
    /** 格式化结果：text 为排版后全文，changed 表示是否发生变化。 */
    data class FormatResult(val text: String, val changed: Boolean)

    // ---- 平台资源路径 ----
    private fun osPart(): String {
        val os = System.getProperty("os.name").lowercase()
        return when {
            os.contains("win") -> "win"
            os.contains("mac") || os.contains("darwin") -> "mac"
            else -> "linux"
        }
    }

    private fun archPart(): String =
        when (System.getProperty("os.arch").lowercase()) {
            "aarch64", "arm64" -> "arm64"
            else -> "x86_64"
        }

    private fun suffixForPlatform(): String =
        when (osPart()) { "win" -> ".dll"; "mac" -> ".dylib"; else -> ".so" }

    private fun resourcePath(): String {
        val ext = when (osPart()) { "win" -> "dll"; "mac" -> "dylib"; else -> "so" }
        return "/native/${osPart()}-${archPart()}/libgoxnative.$ext"
    }
}
