package io.gox.idea.lang

import com.intellij.lang.Language

/**
 * GoX (.gx) 语言定义。
 *
 * 词法/语法高亮交给 LSP 的 semanticTokens，因此这里只需要一个轻量的 Language 标识，
 * 供 LSP4IJ 的 languageMapping 把 .gx 文档关联到 gox-lsp。
 */
class GoxLanguage : Language("GoX") {
    companion object {
        val INSTANCE: GoxLanguage = GoxLanguage()
    }

    override fun getDisplayName(): String = "GoX"

    override fun isCaseSensitive(): Boolean = true
}
