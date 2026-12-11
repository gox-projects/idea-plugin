package io.gox.idea.lang

import com.intellij.openapi.fileTypes.LanguageFileType
import com.intellij.openapi.util.IconLoader
import javax.swing.Icon

/**
 * GoX 源文件类型（*.gx）。
 *
 * 图标为矢量 SVG（明暗两套主题自动切换）；语法高亮由 GoxSyntaxHighlighter 提供，
 * 语义（诊断/补全/导航）由 gxcore → JNI 原生 PSI 提供，无外部语言服务器。
 */
class GoxFileType : LanguageFileType(GoxLanguage.INSTANCE) {
    companion object {
        val INSTANCE = GoxFileType()
        const val DEFAULT_EXTENSION = "gx"
    }

    override fun getName(): String = "GoX"

    override fun getDescription(): String = "GoX source file"

    override fun getDefaultExtension(): String = DEFAULT_EXTENSION

    override fun getIcon(): Icon = IconLoader.getIcon("/icons/gx.svg", GoxFileType::class.java)
}
