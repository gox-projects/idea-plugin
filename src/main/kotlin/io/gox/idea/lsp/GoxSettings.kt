package io.gox.idea.lsp

import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.util.xmlb.XmlSerializerUtil

/**
 * 插件级设置：gox-lsp 可执行文件路径。
 *
 * 留空时由 [GoxLanguageServer] 自动发现（PATH / 常见安装位置）。
 */
@Service(Service.Level.APP)
@State(name = "GoxLspSettings", storages = [Storage("gox-lsp.xml")])
class GoxSettings : PersistentStateComponent<GoxSettings.State> {
    var lspExecutablePath: String = ""

    override fun getState(): State = State().apply { lspExecutablePath = this@GoxSettings.lspExecutablePath }

    override fun loadState(state: State) {
        XmlSerializerUtil.copyBean(state, this)
    }

    class State {
        var lspExecutablePath: String = ""
    }

    companion object {
        fun getInstance(): GoxSettings =
            com.intellij.openapi.application.ApplicationManager.getApplication().getService(GoxSettings::class.java)
    }
}
