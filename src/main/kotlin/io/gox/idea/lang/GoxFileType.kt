package io.gox.idea.lang

import com.intellij.openapi.fileTypes.LanguageFileType
import javax.swing.Icon

/**
 * GoX 源文件类型（*.gx）。
 *
 * 图标用 IDEA 内置图标占位，避免引入二进制资源；语义高亮由 LSP semanticTokens 提供。
 */
class GoxFileType : LanguageFileType(GoxLanguage.INSTANCE) {
    companion object {
        val INSTANCE = GoxFileType()
        const val DEFAULT_EXTENSION = "gx"
    }

    override fun getName(): String = "GoX"

    override fun getDescription(): String = "GoX source file"

    override fun getDefaultExtension(): String = DEFAULT_EXTENSION

    override fun getIcon(): Icon? = null
}
