package dev.remotepsi.psi;

import com.intellij.lang.annotation.AnnotationHolder;
import com.intellij.lang.annotation.Annotator;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import dev.remotepsi.reader.SnapshotReader;
import org.jetbrains.annotations.NotNull;

/**
 * GoX 实时诊断 Annotator（操作原生 PSI 树）。
 *
 * <p>诊断经 JNI 走 gxcore 门面（与 gox-lsp/VSCode 同源同规则），本地在 annotate 时
 * 同步读取：{@link SemanticRpcClient#diagnose} 在 JNI 实现里是进程内直调（微秒级），
 * 无外部 RPC。上下文（snapshotId/version/rpc）经 {@link RemotePsiContext} 从原生 PsiFile
 * 读取，不依赖任何影子 PSI 类型。
 *
 * <p>注册方式：由 {@code GxAnnotatorRegistrar} 运行期显式注册到 RemotePSI 语言单例
 * （该语言懒创建，plugin.xml 按 language 字符串注册会在描述符加载期解析失败）。
 */
public final class RemoteDiagnosticAnnotator implements Annotator {
    @Override
    public void annotate(@NotNull PsiElement element, @NotNull AnnotationHolder holder) {
        if (!(element instanceof PsiFile file)) return;
        RemotePsiContext ctx = RemotePsiContext.ofFile(file);
        if (ctx == null) return;
        SemanticRpcClient rpc = ctx.getRpc();
        if (rpc == null) return;
        SnapshotReader snapshot = ctx.getReader();
        String uri = file.getVirtualFile() != null ? file.getVirtualFile().getUrl() : file.getName();

        SemanticRpcClient.Diagnostic[] items = rpc.diagnose(ctx.getSnapshotId(), ctx.getDocumentVersion(), uri);
        // JNI docState 会随每次键盘编辑刷新，可能比本轮 annotator 看到的 PSI 树更新；
        // 越界的诊断必须跳过，否则 AnnotationHolder 抛 "Range must be inside element" SEVERE。
        int fileEnd = element.getTextRange().getEndOffset();
        for (SemanticRpcClient.Diagnostic d : items) {
            int end = Math.max(d.endUtf16, d.startUtf16);
            if (d.startUtf16 < 0 || d.startUtf16 > fileEnd || end > fileEnd) continue;
            HighlightSeverity severity = d.severity <= 1
                    ? HighlightSeverity.ERROR : HighlightSeverity.WARNING;
            holder.newAnnotation(severity, d.message)
                    .range(new TextRange(d.startUtf16, end))
                    .create();
        }
    }
}
