// Go 扁平 AST 的 JNI 桥 + DTO。
//
// 数据源：libgoxnative.so 的 GxFlatNative.parseFlatJni(src) —— 直接调 gxcore.Parse，
// 把扁平节点数组以 JSON 返回，不经过 Snapshot 文件格式 / mmap / gxserver（用户 PoC 方案）。
//
// JNI 符号：Java_io_gox_idea_nativepsi_GxFlatNative_parseFlatJni
// 与 native/go/cmd/goxnative/bridge_jni.go 的 //export 一一对应。
package io.gox.idea.nativepsi

import com.google.gson.Gson
import com.google.gson.annotations.SerializedName

/** 扁平 AST 桥。加载同一个 .so（GxNativeBridge 已 load，JNI 符号全局可见）。 */
object GxFlatNative {
    private val gson = Gson()

    /** 该 native 方法的宿主类；由 GxNativeBridge.ensureLoaded() 加载 .so。 */
    interface Loader { fun ensureLoaded() }

    @Volatile
    private var loader: Loader? = null

    /** 由插件启动路径注入加载器（避免重复实现 .so 抽取逻辑）。 */
    @JvmStatic
    fun bindLoader(l: Loader) { loader = l }

    private fun ensureLoaded() {
        val l = loader ?: throw UnsatisfiedLinkError("GxFlatNative loader not bound")
        l.ensureLoaded()
    }

    external fun parseFlatJni(src: String): String?

    /** 解析源码为扁平节点结果；失败返回 null（调用方降级）。 */
    @JvmStatic
    fun parse(src: String): FlatResult? {
        return try {
            ensureLoaded()
            val json = parseFlatJni(src) ?: return null
            if (json == "null" || json.isEmpty()) return null
            gson.fromJson(json, FlatResult::class.java)
        } catch (t: Throwable) {
            null
        }
    }

    // ---- DTO（字段与 Go FlatNode/FlatResult 的 json tag 对齐）----
    data class FlatResult(
        @SerializedName("source") val source: String,
        @SerializedName("nodes") val nodes: List<FlatNode>,
        @SerializedName("tokens") val tokens: List<FlatToken>,
        @SerializedName("count") val count: Int,
    )

    /** 独立词法流 token（compiler.AllTokens），连续覆盖全文，lexer 唯一 token 源。 */
    data class FlatToken(
        @SerializedName("index") val index: Int,
        @SerializedName("kind") val kind: Int,
        @SerializedName("kindName") val kindName: String,
        @SerializedName("startUtf16") val startUtf16: Int,
        @SerializedName("endUtf16") val endUtf16: Int,
        @SerializedName("startByte") val startByte: Int,
        @SerializedName("endByte") val endByte: Int,
        @SerializedName("text") val text: String,
    )

    data class FlatNode(
        @SerializedName("index") val index: Int,
        @SerializedName("kind") val kind: Int,
        @SerializedName("kindName") val kindName: String,
        @SerializedName("name") val name: String?,
        @SerializedName("nodeId") val nodeId: String?, // uint64 超 Java Long，Go 侧以字符串发射
        @SerializedName("parent") val parent: Int,
        @SerializedName("firstChild") val firstChild: Int,
        @SerializedName("nextSibling") val nextSibling: Int,
        @SerializedName("startUtf16") val startUtf16: Int,
        @SerializedName("endUtf16") val endUtf16: Int,
        @SerializedName("leaf") val leaf: Boolean,
        @SerializedName("named") val named: Boolean,
        @SerializedName("declaration") val declaration: Boolean,
    )
}
