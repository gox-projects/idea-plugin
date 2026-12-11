package io.gox.idea.lang

import com.intellij.lang.Language

/**
 * GoX (.gx) 语言定义。
 *
 * 词法/语法高亮交给 LSP 的 semanticTokens，因此这里只需要一个轻量的 Language 标识，
 * .gx 文档的语言标识；语义由 JNI 原生 PSI 提供，不依赖外部语言服务器。
 */
class GoxLanguage : Language("GoX") {
    companion object {
        val INSTANCE: GoxLanguage = GoxLanguage()
    }

    override fun getDisplayName(): String = "GoX"

    override fun isCaseSensitive(): Boolean = true
}
