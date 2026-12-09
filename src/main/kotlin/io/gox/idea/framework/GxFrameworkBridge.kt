package io.gox.idea.framework

import dev.remotepsi.nativeast.NativeAstBuilder
import dev.remotepsi.psi.ByidTreeService
import dev.remotepsi.psi.RemotePsiContext
import dev.remotepsi.semantic.TcpSemanticRpcClient

/**
 * GX ↔ framework 桥梁（编译期验证接入）。
 *
 * 本类证明 idea-plugin 能消费 framework 产物的四类核心能力：
 *  - [NativeAstBuilder]：Snapshot → 原生 PSI 树（轨 B）；
 *  - [ByidTreeService]：documentId → 真实 PSI 树的 byId 绑定；
 *  - [RemotePsiContext]：PSI ↔ (reader, rpc, documentId) 上下文；
 *  - [TcpSemanticRpcClient]：连 gxserver 的语义 RPC 客户端（wire 已对齐）。
 *
 * 具体装配在 GxSemanticService 中完成；这里先固化依赖可解析、API 签名可用。
 */
internal object GxFrameworkBridge {
    @JvmStatic
    fun treeService(): ByidTreeService = ByidTreeService.getInstance()

    @JvmStatic
    fun astBuilder(): NativeAstBuilder = NativeAstBuilder.getInstance()

    @JvmStatic
    fun contextOf(element: com.intellij.psi.PsiElement?): RemotePsiContext? =
        RemotePsiContext.of(element)

    @JvmStatic
    fun newRpcClient(channel: dev.remotepsi.semantic.TcpRpcChannel, documentId: Long): TcpSemanticRpcClient =
        TcpSemanticRpcClient(channel, documentId)
}
