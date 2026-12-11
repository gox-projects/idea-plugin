// GX 代码格式化：ExternalFormatProcessor 接入点。
//
// 为什么用 ExternalFormatProcessor 而非 FormattingModelBuilder：
//  1) .gx 原生 PSI 走 RemotePSI 懒注册语言，按 language 字符串注册的 formatter
//     EP 在描述符加载期无法解析、从不实例化（与 hover/annotator 同类陷阱）；
//  2) ExternalFormatProcessor 按 PsiFile 动态判定（activeForFile），零语言依赖；
//  3) gox-core 的 Format 是「全文格式化」（compiler.Format，与 VSCode LSP / gox fmt
//     CLI 同源），本就适合整篇替换而非逐块 FormattingModel 编织。
//
// 为什么写 VFS 而非 document.setText()：
//  自定义 NativeFileViewProvider 的 PSI/AST 来自不可变 Snapshot，不随 Document 增量变更。
//  直接 setText 会让 Document(新文本) 与 PSI/AST(旧 Snapshot) 文本不一致，
//  平台 commit 抛 file text mismatch 并回滚，格式化视觉上失效。
//  改为写回 VirtualFile + refresh：重新走 GxFileViewProviderFactory 用新磁盘文本
//  JNI open → 重建 Snapshot/PSI，Document/PSI/Snapshot 天然一致。
package io.gox.idea.format

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.psi.PsiFile
import com.intellij.psi.codeStyle.ExternalFormatProcessor
import io.gox.idea.nativebridge.GxNativeBridge

/**
 * GX 格式化器：把编辑器当前文档全文交给 gxcore.Format（经 JNI），写回磁盘并刷新，
 * 让原生 PSI 树用新文本完整重建。
 *
 * 格式化语义与 VSCode LSP、gox fmt CLI 完全一致（同一份 compiler.Format）：
 * Go 片段原样保留，JSX 区域按统一规则重排。
 */
class GxExternalFormatProcessor : ExternalFormatProcessor {
    private val log = Logger.getInstance(GxExternalFormatProcessor::class.java)

    override fun getId(): String = "GX"

    override fun activeForFile(file: PsiFile): Boolean =
        file.virtualFile?.extension?.equals("gx", ignoreCase = true) == true &&
            GxNativeBridge.available

    override fun format(
        file: PsiFile,
        range: TextRange,
        canChangeWhiteSpaceOnly: Boolean,
        optimizedFormatting: Boolean,
        verify: Boolean,
        leftMargin: Int,
    ): TextRange {
        val vf = file.virtualFile ?: return range
        val src = file.viewProvider.document?.text ?: return range
        val result = GxNativeBridge.format(src) ?: run {
            log.warn("format returned null for ${file.name}")
            return range
        }
        if (!result.changed || result.text == src) return range

        // EDT + WriteAction：写回磁盘 + refresh，触发 GxFileViewProviderFactory 用新文本重建原生树。
        ApplicationManager.getApplication().invokeAndWait {
            WriteAction.run<RuntimeException> {
                VfsUtil.saveText(vf, result.text)
                vf.refresh(false, false)
            }
        }
        return TextRange(0, result.text.length)
    }

    override fun indent(file: PsiFile, offset: Int): String {
        // 无自定义缩进规则：返回空串交给平台默认处理。
        return ""
    }
}
