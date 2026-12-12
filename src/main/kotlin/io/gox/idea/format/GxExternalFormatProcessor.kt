// GX 代码格式化：ExternalFormatProcessor 接入点。
//
// 为什么用 ExternalFormatProcessor 而非 FormattingModelBuilder：
//  1) .gx 原生 PSI 走 RemotePSI 懒注册语言，按 language 字符串注册的 formatter
//     EP 在描述符加载期无法解析、从不实例化（与 hover/annotator 同类陷阱）；
//  2) ExternalFormatProcessor 按 PsiFile 动态判定（activeForFile），零语言依赖；
//  3) gox-core 的 Format 是「全文格式化」（compiler.Format，与 VSCode LSP / gox fmt
//     CLI 同源），本就适合整篇替换而非逐块 FormattingModel 编织。
//
// 为什么同时写 Document 与 VFS：
//  平台在 commit 阶段强制 AST 文本长度 == Document 文本长度（DocumentCommitThread.
//  assertAfterCommit）。只写 VFS + refresh 会让 Document(reload 到新文本) 与停留在旧
//  Snapshot 的 AST 不一致，报 "doc.text!=file.text" / "PSI is broken beyond repair"。
//  改为 document.setText(新文本) 触发平台 reparse —— RemoteAstParserDefinition 的
//  自适应 lexer/parser 检测文本变化后现场 JNI open 按新文本重建 AST；同时 saveText
//  写回磁盘。Document / AST / VFS 三者一致，SEVERE 根除（见报告 §18）。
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
 * GX 格式化器：把编辑器当前文档全文交给 gox-core（经 JNI），写回 Document 与磁盘，
 * 触发原生 PSI 树用新文本完整重建（自适应 lexer/parser 现场 JNI open，保持文本一致）。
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

        // EDT + WriteAction：同时更新 Document 与 VFS（真机验证的唯一一致组合，见报告 §18）。
        //  - document.setText：触发平台 reparse，自适应 lexer/parser 检测文本变化后现场
        //    JNI open 按新文本重建 AST，令 AST 长度恒等于 Document；
        //  - VfsUtil.saveText：落盘（单独 setText 会被平台回滚，§16.2）。
        // 二者配套消除 "doc.text!=file.text" / "PSI is broken beyond repair" SEVERE。
        // 不要再对 Document 做 saveDocument/saveDocumentAsIs 等额外写操作——真机会重新
        // 触发 commit 不一致；代价是平台偶发 "changes in memory and on disk" 提示
        //（选 Keep Memory Changes 即可，无功能影响）。
        val document = file.viewProvider.document ?: return range
        ApplicationManager.getApplication().invokeAndWait {
            WriteAction.run<RuntimeException> {
                document.setText(result.text)
                VfsUtil.saveText(vf, result.text)
            }
        }
        return TextRange(0, result.text.length)
    }

    override fun indent(file: PsiFile, offset: Int): String {
        // 无自定义缩进规则：返回空串交给平台默认处理。
        return ""
    }
}
