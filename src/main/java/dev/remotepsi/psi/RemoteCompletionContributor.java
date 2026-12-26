package dev.remotepsi.psi;

import com.intellij.codeInsight.completion.CompletionContributor;
import com.intellij.codeInsight.completion.CompletionParameters;
import com.intellij.codeInsight.completion.CompletionResultSet;
import com.intellij.codeInsight.lookup.LookupElementBuilder;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.psi.PsiFile;
import org.jetbrains.annotations.NotNull;

/**
 * 远程 PSI 补全 Contributor。
 *
 * <p>三级策略（对齐成熟插件的「打字即提示」体验）：
 * <ol>
 *   <li>缓存命中（多数键入）：零 RPC、零阻塞，弹窗即时；</li>
 *   <li>缓存未命中（首次弹出/版本漂移——如文件中间插入后再触发）：后台线程
 *       同步回源一次（completeWithRefresh：必要时按最新源文本重放文档→查询→
 *       写缓存），本进程内 RPC 典型 &lt;50ms；</li>
 *   <li>回源后异步预热相邻偏移（offset±1），连续打字/退格回到纯缓存路径。</li>
 * </ol>
 *
 * <p>约束：fillCompletionVariants 由平台在后台线程执行，允许阻塞一次 RPC；
 * 绝不在 EDT 发同步查询。候选由 Go 后端（gxserver/tsgo）计算，本类不猜测。
 */
public final class RemoteCompletionContributor extends CompletionContributor {
    private static final Logger LOG = Logger.getInstance(RemoteCompletionContributor.class);

    @Override
    public void fillCompletionVariants(@NotNull CompletionParameters parameters,
                                       @NotNull CompletionResultSet result) {
        PsiFile file = parameters.getOriginalFile();
        RemotePsiContext ctx = RemotePsiContext.ofFile(file);
        if (ctx == null) return;
        SemanticRpcClient rpc = ctx.getRpc();
        if (rpc == null) return;
        String uri = file.getVirtualFile() == null ? file.getName() : file.getVirtualFile().getUrl();
        int offset = parameters.getOffset();

        SemanticRpcClient.CompletionItem[] items = rpc.complete(
                ctx.getSnapshotId(), ctx.getDocumentVersion(), offset, uri);
        if (items.length == 0) {
            // 缓存未命中：后台线程同步回源（版本漂移 → 重放文档 → 查询 → 写缓存）。
            long t0 = System.nanoTime();
            items = rpc.completeWithRefresh(
                    ctx.getSnapshotId(), ctx.getDocumentVersion(), offset, uri,
                    file.getText(), RemoteFileViewProviderFactory.importPathOf(file.getVirtualFile()));
            // 相邻偏移预热：连续打字/退格命中缓存，不再触发回源。
            rpc.prefetchCompletion(uri, offset + 1);
            if (offset > 0) rpc.prefetchCompletion(uri, offset - 1);
            long ms = (System.nanoTime() - t0) / 1_000_000L;
            LOG.debug("GoX completion refreshed at offset " + offset + " in " + ms + "ms (" + items.length + " items)");
        }
        for (SemanticRpcClient.CompletionItem item : items) {
            if (!result.getPrefixMatcher().prefixMatches(item.label)) {
                continue;
            }
            result.addElement(LookupElementBuilder.create(item.label)
                    .withPresentableText(item.label)
                    .withTypeText(item.detail, true));
        }
    }
}
