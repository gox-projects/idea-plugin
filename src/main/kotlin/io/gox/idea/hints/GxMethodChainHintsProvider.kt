// GoX 方法链类型 hints（inlay hints，第三类，对齐 intellij-rust 的
// method chain hints）：方法链（≥ 2 个 `.name(...)` 链环）的每个调用点
// 在收括号后提示该步结果的类型。
//
//   b.DoWork()<- : int>.bitSize()
//
// 类型来源走生产 JNI hover（gx-core 语义层）：hover 方法名起点 → typeText；
// hover 落空（方法未解析）或返回 func 签名且无返回类型时不提示——零猜测纪律
// 与字面量类型 hints 一致。链检测是纯词法（GxSourceScanner.methodChainCalls）。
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
import io.gox.idea.nativebridge.GxNativeBridge
import javax.swing.JCheckBox
import javax.swing.JComponent

class GxMethodChainHintsProvider : InlayHintsProvider<GxMethodChainHintsProvider.Settings> {

    class Settings {
        var showMethodChainTypes: Boolean = true
    }

    companion object {
        private val KEY = SettingsKey<Settings>("gx.method.chain.hints")
    }

    override val name: String
        get() = "Method chain hints (GoX)"

    override val key: SettingsKey<Settings>
        get() = KEY

    override fun createSettings(): Settings = Settings()

    override val previewText: String?
        get() = "func demo() {\n    var b Thing\n    b.DoWork().bitSize()\n}"

    override fun createConfigurable(settings: Settings): ImmediateConfigurable =
        object : ImmediateConfigurable {
            override fun createComponent(listener: ChangeListener): JComponent {
                val cb = JCheckBox("Show types for method chain calls", settings.showMethodChainTypes)
                cb.addActionListener {
                    settings.showMethodChainTypes = cb.isSelected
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
                // 根节点一次性算完全部提示并停止遍历。
                if (element !is PsiFile) return false
                if (element.virtualFile?.extension?.equals("gx", ignoreCase = true) != true) return false
                if (!settings.showMethodChainTypes) return true
                val text = editor.document.text
                val calls = GxSourceScanner.methodChainCalls(text)
                if (calls.isEmpty()) return true
                for (call in calls) {
                    val typeText = chainTypeOf(element, call.nameOffset) ?: continue
                    sink.addInlineElement(call.hintOffset, true, factory.smallText(": $typeText"))
                }
                return true
            }
        }

    /**
     * 查询 [offset]（方法名起点）处的类型文本（GxNativeBridge.hover.typeText）：
     * 先按真实 uri 查（生产文档已由框架 open）；拿不到再按合成 uri 独立 open
     * 兜底（与 SelfHealContext 同款纪律，不触碰生产文档状态）。
     */
    private fun chainTypeOf(file: PsiFile, offset: Int): String? {
        val uri = file.virtualFile?.url ?: return null
        if (!GxNativeBridge.available) return null
        val typeText = tryHover(uri, file.text, offset)
            ?: directHoverType(uri, file.text, offset)
        return extractChainType(typeText)
    }

    /** 真实 uri 直查：文档已 open 时返回 typeText，未 open/越界返回 null。 */
    private fun tryHover(uri: String, text: CharSequence, offset: Int): String? {
        if (offset < 0 || offset >= text.length) return null
        return try {
            val (line, colBytes) = lineColBytes(text, offset)
            GxNativeBridge.hover(uri, line, colBytes)?.typeText
        } catch (t: Throwable) { null }
    }

    /** 降级路径：合成 uri 独立 open 后 hover（不污染生产文档快照状态）。 */
    private fun directHoverType(uri: String, text: CharSequence, offset: Int): String? {
        return try {
            val synthetic = "gx-chain://$uri"
            GxNativeBridge.open(synthetic, text.toString(), 1L, 9_921_001L, 9_921_002L)
            tryHover(synthetic, text, offset)
        } catch (t: Throwable) {
            null
        }
    }

    /** offset → (0 基行, UTF-8 字节列)：gx-core 解析层按字节列定位。 */
    private fun lineColBytes(text: CharSequence, offset: Int): Pair<Int, Int> {
        val before = text.subSequence(0, offset).toString()
        val line = before.count { it == '\n' }
        val lineStart = before.lastIndexOf('\n') + 1
        val colBytes = before.substring(lineStart).toByteArray(Charsets.UTF_8).size
        return line to colBytes
    }

    /** func 签名 → 返回类型段（最后一个 ')' 之后）；普通类型原样；空/无返回 → null。 */
    private fun extractChainType(typeText: String?): String? {
        val t = typeText?.trim() ?: return null
        if (t.isEmpty()) return null
        if (t.startsWith("func")) {
            val close = t.lastIndexOf(')')
            val ret = if (close >= 0 && close < t.length - 1) t.substring(close + 1).trim() else ""
            return ret.ifEmpty { null }
        }
        return t
    }
}
