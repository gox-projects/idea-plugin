package io.gox.idea.spell

import com.intellij.openapi.project.Project
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiRecursiveElementWalkingVisitor
import com.intellij.psi.tree.TokenSet
import com.intellij.spellchecker.generator.SpellCheckerDictionaryGenerator
import io.gox.idea.lang.GoxFileType
import io.gox.idea.lang.GoxSyntaxHighlighter
import io.gox.idea.lang.GoxLanguage

/**
 * 项目词典生成器（对齐 intellij-rust 的 RsSpellCheckerDictionaryGenerator）：
 * 扫描项目 .gx 源码收集标识符词，生成词典文件，供用户把项目专属词
 * 一次性加入拼写检查白名单，替代逐个 "Save to dictionary"。
 *
 * 平台基类 SpellCheckerDictionaryGenerator 已实现 generate()/processFolder()
 * 与词频统计；这里只负责 processFile 的语言侧采集。
 */
class GxSpellCheckerDictionaryGenerator(project: Project, outputFolder: String) :
    SpellCheckerDictionaryGenerator(project, outputFolder, "gx") {

    override fun processFile(file: PsiFile, seenNames: HashSet<String>) {
        if (file.fileType != GoxFileType.INSTANCE || file.language !is GoxLanguage) return
        file.accept(object : PsiRecursiveElementWalkingVisitor() {
            override fun visitElement(element: PsiElement) {
                val node = element.node
                // 只收叶子；ident 形状且不是语言词的文本才算项目词
                if (node != null && node.firstChildNode == null &&
                    node.elementType !in SKIP_TOKENS &&
                    GxIdentifierTokenizer.isIdentShape(element.text) &&
                    element.text !in LANGUAGE_WORDS
                ) {
                    addSeenWord(seenNames, element.text, file.language)
                }
                super.visitElement(element)
            }
        })
    }

    companion object {
        /** 不采集的叶子：注释/字符串里的自然语言与运算符等非标识符 token。 */
        private val SKIP_TOKENS: TokenSet = TokenSet.create(
            GoxSyntaxHighlighter.LINE_COMMENT,
            GoxSyntaxHighlighter.BLOCK_COMMENT,
            GoxSyntaxHighlighter.STRING,
            GoxSyntaxHighlighter.NUMBER,
            GoxSyntaxHighlighter.OPERATOR,
            GoxSyntaxHighlighter.PAREN,
            GoxSyntaxHighlighter.BRACE,
            GoxSyntaxHighlighter.BRACKET,
        )

        private val LANGUAGE_WORDS: Set<String> =
            GoxSyntaxHighlighter.KEYWORDS +
                GoxSyntaxHighlighter.CONSTANTS +
                GoxSyntaxHighlighter.BUILTIN_TYPES
    }
}
