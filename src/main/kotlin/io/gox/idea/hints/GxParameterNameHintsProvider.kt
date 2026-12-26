// GoX 参数名内联提示（inlay hints）：调用处每个实参前显示 `<参数名>: `。
//
// 数据来源是同文件的函数/方法声明（GxSourceScanner 纯词法解析）——零 JNI、
// 零猜测：标准库/未声明 callee 无参数名来源，不提示。声明与调用跨行、
// 嵌套调用、多实参都按顶层逗号切分处理。
//
// EP 注册到 GoX 与 RemotePSI 两个语言（与 commenter 同因：文件语言双路径）。
package io.gox.idea.hints

import com.intellij.codeInsight.hints.ChangeListener
import com.intellij.codeInsight.hints.FactoryInlayHintsCollector
import com.intellij.codeInsight.hints.ImmediateConfigurable
import com.intellij.codeInsight.hints.InlayHintsCollector
import com.intellij.codeInsight.hints.InlayHintsProvider
import com.intellij.codeInsight.hints.InlayHintsSink
import com.intellij.codeInsight.hints.NoSettings
import com.intellij.codeInsight.hints.SettingsKey
import com.intellij.openapi.editor.Editor
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import io.gox.idea.editing.GxSourceScanner
import javax.swing.JComponent
import javax.swing.JPanel

class GxParameterNameHintsProvider : InlayHintsProvider<NoSettings> {

    companion object {
        private val KEY = SettingsKey<NoSettings>("gx.param.name.hints")
    }

    override val name: String
        get() = "Parameter name hints (GoX)"

    override val key: SettingsKey<NoSettings>
        get() = KEY

    override fun createSettings(): NoSettings = NoSettings()

    override val previewText: String?
        get() =
            "pub func Greet(name string) string {\n    return name\n}\n\nfunc demo() {\n    Greet(\"world\")\n}"

    override fun createConfigurable(settings: NoSettings): ImmediateConfigurable =
        object : ImmediateConfigurable {
            override fun createComponent(listener: ChangeListener): JComponent = JPanel()
        }

    override fun getCollectorFor(
        file: PsiFile,
        editor: Editor,
        settings: NoSettings,
        sink: InlayHintsSink,
    ): InlayHintsCollector =
        object : FactoryInlayHintsCollector(editor) {
            override fun collect(element: PsiElement, editor: Editor, sink: InlayHintsSink): Boolean {
                // 根节点一次性算完全部提示并停止遍历（返回 true = 停止下钻）。
                if (element !is PsiFile) return false
                if (element.virtualFile?.extension?.equals("gx", ignoreCase = true) != true) return false
                val text = editor.document.text
                for ((offset, label) in GxSourceScanner.parameterHints(text)) {
                    sink.addInlineElement(offset, true, factory.smallText(label))
                }
                return true
            }
        }
}
