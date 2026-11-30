package io.gox.idea.lsp

import com.intellij.openapi.options.Configurable
import com.intellij.openapi.options.ConfigurationException
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.FormBuilder
import javax.swing.JComponent
import javax.swing.JFileChooser

/**
 * Settings | Languages & Frameworks | GoX 的配置页：设置 gox-lsp 可执行文件路径。
 */
class GoxSettingsConfigurable : Configurable {
    private val pathField = JBTextField(40)
    private val panel by lazy {
        FormBuilder.createFormBuilder()
            .addLabeledComponent(JBLabel("gox-lsp executable:"), pathField, 1, false)
            .addTooltip("Leave empty to auto-detect from PATH or common install locations.")
            .addComponentFillVertically(JBLabel(""), 0)
            .panel
    }

    override fun getDisplayName(): String = "GoX"

    override fun createComponent(): JComponent = panel

    override fun isModified(): Boolean =
        pathField.text.trim() != GoxSettings.getInstance().lspExecutablePath.trim()

    @Throws(ConfigurationException::class)
    override fun apply() {
        val p = pathField.text.trim()
        if (p.isNotEmpty()) {
            val f = java.io.File(p)
            if (!f.isFile || !f.canExecute()) {
                throw ConfigurationException("Not an executable file: $p")
            }
        }
        GoxSettings.getInstance().lspExecutablePath = p
    }

    override fun reset() {
        pathField.text = GoxSettings.getInstance().lspExecutablePath
    }
}
