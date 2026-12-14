package dev.remotepsi.psi;

import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.actionSystem.PlatformDataKeys;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.openapi.editor.Document;
import dev.remotepsi.reader.SnapshotReader;
import org.jetbrains.annotations.NotNull;

import java.util.Arrays;

/**
 * GoX 原生 PSI 重命名动作（Ctrl+Alt+Shift+R / 编辑器右键菜单）。
 *
 * <p>提供这条独立入口的原因：IDEA 2026.2 的 RenameElementAction 走
 * RenamerFactory → findRefactoringTargetInEditor/findTargetElement 的前置链，
 * 原生 RemotePSI 树在该链上解析不到 caret 元素，导致标准 Rename 菜单恒灰、
 * 我们注册的 renamePsiElementProcessor 从不触发（真机日志证实多轮）。
 * 本动作完全自控：从 editor caret 直接 findElementAt 取元素，弹输入框，
 * 调 JNI rename 生成 TextEdit 并应用到 Document，绕开平台所有脆弱的前置判定。
 *
 * <p>语义仍复用 RemoteRenameProcessor 的同一条 RPC：rename(snapshotId, version, nodeId, newName)，
 * 光标落在引用节点时先 resolve 到定义节点。
 */
public final class GxRenameAction extends AnAction {
    private static final Logger LOG = Logger.getInstance("io.gox.GxRenameAction");

    public GxRenameAction() {
        super("Rename Symbol (GoX)");
    }

    @Override
    public void update(@NotNull AnActionEvent e) {
        PsiFile file = e.getData(CommonDataKeys.PSI_FILE);
        String lang = file == null ? "" : file.getLanguage().getID();
        e.getPresentation().setEnabledAndVisible("RemotePSI".equals(lang) || "GoX".equals(lang));
    }

    @Override
    public void actionPerformed(@NotNull AnActionEvent e) {
        Project project = e.getProject();
        Editor editor = e.getData(CommonDataKeys.EDITOR);
        PsiFile file = e.getData(CommonDataKeys.PSI_FILE);
        if (project == null || editor == null || file == null) return;

        int offset = editor.getCaretModel().getOffset();
        PsiElement at = file.findElementAt(offset);
        RemotePsiContext ctx = RemotePsiContext.of(at);
        long nodeId = RemotePsiContext.snapshotNodeIdOf(at);
        String oldName = at == null ? "" : at.getText();
        LOG.info("actionPerformed: offset=" + offset + " el=" + (at == null ? "null" : at.getClass().getSimpleName())
                + " text='" + oldName + "' ctx=" + (ctx != null ? "OK" : "null") + " nodeId=" + nodeId);
        if (ctx == null || ctx.getRpc() == null || nodeId == SnapshotReader.INVALID_INDEX) {
            Messages.showErrorDialog(project, "No GoX semantic context at caret.", "Rename Symbol (GoX)");
            return;
        }

        String suggested = oldName == null ? "" : oldName.trim();
        String newName = Messages.showInputDialog(project,
                "Rename symbol (all references will be updated):",
                "Rename Symbol (GoX)", null, suggested, null);
        if (newName == null || newName.isEmpty() || newName.equals(suggested)) return;

        SemanticRpcClient rpc = ctx.getRpc();
        SemanticRpcClient.TextEdit[] edits = rpc.rename(
                ctx.getSnapshotId(), ctx.getDocumentVersion(), nodeId, newName);
        if (edits == null || edits.length == 0) {
            Long def = rpc.resolve(ctx.getSnapshotId(), ctx.getDocumentVersion(), nodeId);
            if (def != null && def != 0L && def != nodeId) {
                edits = rpc.rename(ctx.getSnapshotId(), ctx.getDocumentVersion(), def, newName);
            }
        }
        LOG.info("rename RPC edits=" + (edits == null ? 0 : edits.length));
        if (edits == null || edits.length == 0) {
            Messages.showErrorDialog(project, "Rename engine returned no edits.", "Rename Symbol (GoX)");
            return;
        }
        final SemanticRpcClient.TextEdit[] finalEdits = edits;

        VirtualFile vf = file.getVirtualFile();
        Document doc = vf == null ? PsiDocumentManager.getInstance(project).getDocument(file)
                : FileDocumentManager.getInstance().getDocument(vf);
        if (doc == null) return;
        Runnable apply = () -> {
            SemanticRpcClient.TextEdit[] sorted = finalEdits.clone();
            Arrays.sort(sorted, (a, b) -> Integer.compare(b.startUtf16, a.startUtf16));
            for (SemanticRpcClient.TextEdit t : sorted) {
                int start = Math.max(0, Math.min(t.startUtf16, doc.getTextLength()));
                int end = Math.max(start, Math.min(t.endUtf16, doc.getTextLength()));
                doc.replaceString(start, end, t.replacement);
            }
        };
        if (ApplicationManager.getApplication().isWriteAccessAllowed()) apply.run();
        else WriteCommandAction.runWriteCommandAction(project, apply);
    }
}
