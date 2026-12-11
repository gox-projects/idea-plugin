// GX 代码格式化：ExternalFormatProcessor 接入点。
//
// 为什么用 ExternalFormatProcessor 而非 FormattingModelBuilder：
//  1) .gx 原生 PSI 走 RemotePSI 懒注册语言，按 language 字符串注册的 formatter
//     EP 在描述符加载期无法解析、从不实例化（与 hover/annotator 同类陷阱）；
//  2) ExternalFormatProcessor 按 PsiFile 动态判定（activeForFile），零语言依赖；
//  3) gox-core 的 Format 是「全文格式化」（compiler.Format，与 VSCode LSP / gox fmt
//     CLI 同源），本就适合整篇替换而非逐块 FormattingModel 编织。
//
// 为什么写 VFS + refresh 而非 document.setText()：
//  自定义 NativeFileViewProvider 的 PSI/AST 来自不可变 Snapshot，不随 Document 增量变更。
//  直接 setText 会让 Document(新文本) 与 PSI/AST(旧 Snapshot) 不一致，平台 commit 时报
//  mismatch 并回滚，格式化视觉上失效（§16 真机实测）。写回 VirtualFile + refresh 让
//  GxFileViewProviderFactory 用新磁盘文本 JNI open → 重建 Snapshot/PSI，显示正确。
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
 * GX 格式化器：把编辑器当前文档全文交给 gox-core（经 JNI），写回磁盘并刷新，
 * 让原生 PSI 树用新文本完整重建。
 *
 * 按文件扩展名分流格式化语义：
 *  - .gx：gxcore.Format —— JSX 区域重排 + Go 片段缩进/空白规范化；
 *  - .go：gxcore.FormatGo —— 标准 gofmt（含 import 排序、tab 缩进、对齐）。
 * 两者与 VSCode LSP、gox fmt CLI 同源，只改排版不改语义。
 */
class GxExternalFormatProcessor : ExternalFormatProcessor {
    private val log = Logger.getInstance(GxExternalFormatProcessor::class.java)

    override fun getId(): String = "GX"

    override fun activeForFile(file: PsiFile): Boolean {
        if (!GxNativeBridge.available) return false
        val ext = file.virtualFile?.extension ?: return false
        return ext.equals("gx", ignoreCase = true) || ext.equals("go", ignoreCase = true)
    }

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
        val isGo = vf.extension?.equals("go", ignoreCase = true) == true
        val result = (if (isGo) GxNativeBridge.formatGo(src) else GxNativeBridge.format(src)) ?: run {
            log.warn("format returned null for ${file.name}")
            return range
        }
        if (!result.changed || result.text == src) return range

        // EDT + WriteAction：写回磁盘 + refresh，触发 GxFileViewProviderFactory 用新文本
        // JNI open → 重建原生 PSI Snapshot，编辑器随之显示格式化结果（§16 已真机验证）。
        //
        // 边界：原生 PSI 来自不可变 Snapshot 且 supportsIncrementalReparse=false，
        // commit 阶段可能日志报 "doc.text!=file.text"（PSI 仍持旧 Snapshot）——这是所有
        // document 变更共有的既有架构边界（手动编辑同样触发，需独立 edit hook 重建 Snapshot），
        // 非格式化引入；格式化结果（磁盘 + 编辑器显示）正确，不影响用户可见功能。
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
