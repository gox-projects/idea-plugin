package dev.remotepsi.psi;

import com.intellij.codeInsight.navigation.actions.GotoDeclarationHandler;
import com.intellij.openapi.editor.Editor;
import com.intellij.psi.PsiElement;
import org.jetbrains.annotations.Nullable;

/**
 * 通过平台 goto-declaration EP 暴露远程语义导航（硬切后操作原生 PSI 树）。
 *
 * <p>只从语义 RPC 的已缓存解析结果取目标；不发起同步 Go RPC，不在 EDT 等待。
 * 两类目标：
 * <ul>
 *   <li>同文档符号：目标 nodeId 由 {@link NativeTreeIndexer} 反查到原生元素；</li>
 *   <li>跨包/std 符号（如 fmt.Sprintf）：无同文档定义边，回退到预取的跨文件定义
 *       缓存，跳到 GOROOT 真实声明文件。</li>
 * </ul>
 */
public final class RemoteGotoDeclarationHandler implements GotoDeclarationHandler {
    @Override
    public PsiElement @Nullable [] getGotoDeclarationTargets(PsiElement source,
                                                             int offset,
                                                             Editor editor) {
        if (source == null) return null;
        RemotePsiContext ctx = RemotePsiContext.of(source);
        if (ctx == null) return null;

        // 语义定义统一走 JNI (uri,line,col) → gx-core Definition：
        // resolve(nodeId) 在多 provider/懒解析场景下可能返回另一个 PSI 树的失效元素，
        // 平台拿到后无法导航（"Cannot find declaration to go to"）。JNI 路径直接返回
        // 目标 startUtf16，在当前文件或外部文件里定位，始终拿到活动 PSI 元素。
        //    缓存 key 是语义 token 起点 startUtf16；优先用元素起点（与 hover 命中规则
        //    一致），光标 offset 兜底（光标落在标识符中间时元素起点更准）。
        String uri = source.getContainingFile() != null
                && source.getContainingFile().getVirtualFile() != null
                ? source.getContainingFile().getVirtualFile().getUrl() : null;
        int elementStart = source.getTextRange() == null ? offset : source.getTextRange().getStartOffset();
        SemanticRpcClient.FileDefinition def =
                ctx.getRpc().definition(ctx.getSnapshotId(), ctx.getDocumentVersion(), elementStart, uri);
        if (def == null && elementStart != offset) {
            def = ctx.getRpc().definition(ctx.getSnapshotId(), ctx.getDocumentVersion(), offset, uri);
        }
        if (def == null) return null;
        if (def.isExternal()) {
            PsiElement ext = ExternalDefinitionTarget.resolve(source.getProject(), def);
            return ext == null ? null : new PsiElement[]{ext};
        }
        // 同文档定义：nodeId 反查偶尔因懒解析/副本 PSI 失配而拿不到目标元素，
        // 用 gx-core 返回的 startUtf16 在当前文件里兜底定位声明（与 hover 同源）。
        if (source.getContainingFile() != null) {
            PsiElement local = source.getContainingFile().findElementAt(def.startUtf16);
            if (local != null) return new PsiElement[]{local};
        }
        return null;
    }
}
