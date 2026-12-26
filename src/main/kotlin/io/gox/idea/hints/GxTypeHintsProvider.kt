// GoX 类型内联提示（inlay hints）：字面量初始化的变量声明在名字后提示推断类型。
//
//   let  name = "gox"      →  name<: string> =
//   var  count = 42        →  count<: int>    =
//   sum := 1.5             →  sum<: float64>  =
//
// 只对【纯词法可零猜测推断】的字面量初始化提示：字符串/数字/bool；调用、
// 标识符、nil 初始化一律不提示。已有显式类型注解（let x string = ...）不提示。
// 数据来源与参数名 hints 同源：GxSourceScanner 纯词法扫描，零 JNI。
package io.gox.idea.hints

import com.intellij.codeInsight.hints.ChangeListener
import com.intellij.codeInsight.hints.FactoryInlayHintsCollector
import com.intellij.codeInsight.hints.ImmediateConfigurable
import com.intellij.codeInsight.hints.InlayHintsCollector
import com.intellij.codeInsight.hints.InlayHintsProvider
import com.intellij.codeInsight.hints.InlayHintsSink
import com.intellij.codeInsight.hints.SettingsKey
import com.intellij.openapi.editor.Editor
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import io.gox.idea.editing.GxSourceScanner
import javax.swing.JCheckBox
import javax.swing.JComponent

class GxTypeHintsProvider : InlayHintsProvider<GxTypeHintsProvider.Settings> {

    /** 设置面板状态：intellij-rust 每个 provider 独立设置，此处对齐形态。 */
    class Settings {
        var showLiteralTypes: Boolean = true
    }

    companion object {
        private val KEY = SettingsKey<Settings>("gx.type.hints")
    }

    override val name: String
        get() = "Type hints (GoX)"

    override val key: SettingsKey<Settings>
        get() = KEY

    override fun createSettings(): Settings = Settings()

    override val previewText: String?
        get() = "func demo() {\n    let name = \"gox\"\n    var count = 42\n    sum := 1.5\n    ok := true\n}"

    override fun createConfigurable(settings: Settings): ImmediateConfigurable =
        object : ImmediateConfigurable {
            override fun createComponent(listener: ChangeListener): JComponent {
                val cb = JCheckBox("Show inferred type for literal-initialized declarations", settings.showLiteralTypes)
                cb.addActionListener {
                    settings.showLiteralTypes = cb.isSelected
                    listener.settingsChanged()
                }
                return cb
            }
        }

    override fun getCollectorFor(
        file: PsiFile,
        editor: Editor,
        settings: Settings,
        sink: InlayHintsSink,
    ): InlayHintsCollector =
        object : FactoryInlayHintsCollector(editor) {
            override fun collect(element: PsiElement, editor: Editor, sink: InlayHintsSink): Boolean {
                // 根节点一次性算完全部提示并停止遍历（返回 true = 停止下钻）。
                if (element !is PsiFile) return false
                if (element.virtualFile?.extension?.equals("gx", ignoreCase = true) != true) return false
                if (settings.showLiteralTypes) {
                    val text = editor.document.text
                    for ((offset, label) in GxSourceScanner.literalTypeHints(text)) {
                        sink.addInlineElement(offset, true, factory.smallText(label))
                    }
                }
                return true
            }
        }
}
