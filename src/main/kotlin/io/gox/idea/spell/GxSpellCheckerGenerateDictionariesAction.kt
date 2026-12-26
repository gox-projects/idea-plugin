package io.gox.idea.spell

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem

/**
 * 「Generate GoX Spellchecker Dictionaries」（对齐 intellij-rust 的
 * RsSpellCheckerGenerateDictionariesAction）：扫描项目内容根下的 .gx 源码，
 * 生成项目专属词典到 <项目根>/dicts/gx.dic，供拼写检查一次性放行项目词。
 */
class GxSpellCheckerGenerateDictionariesAction : AnAction() {

    override fun actionPerformed(e: AnActionEvent) {
        val project: Project = e.project ?: return
        val basePath = project.basePath ?: return
        val root = LocalFileSystem.getInstance().findFileByPath(basePath) ?: return
        val generator = GxSpellCheckerDictionaryGenerator(project, "$basePath/dicts")
        generator.addFolder("gx", root)
        generator.generate()
    }

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = e.project != null
    }
}
