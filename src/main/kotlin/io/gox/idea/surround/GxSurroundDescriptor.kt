// GoX surround-with（Ctrl+Alt+T 包围选中）：
//   {} 块 / if 块 / for 块 / () 括号。
//
// 实现 Document 级插入（WriteCommandAction 保证 undo 分组），插入后 PSI 由平台
// reparse 重建——不构造 AST 节点，规避原生树的不可变性。if/for 的条件用
// `cond` 占位并在插入后把光标移过去，模板（TemplateManager）不适合本场景
// （原生树没有模板语境的 PSI 工厂）。
//
// 注册到 GoX 与 RemotePSI 两个语言（与 commenter 同因：文件语言双路径）。
package io.gox.idea.surround

import com.intellij.lang.surroundWith.SurroundDescriptor
import com.intellij.lang.surroundWith.Surrounder
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile

class GxSurroundDescriptor : SurroundDescriptor {

    override fun getElementsToSurround(file: PsiFile, startOffset: Int, endOffset: Int): Array<PsiElement> {
        val el = file.findElementAt(startOffset) ?: return PsiElement.EMPTY_ARRAY
        return arrayOf(el)
    }

    override fun getSurrounders(): Array<Surrounder> =
        arrayOf(
            GxBracesSurrounder(), GxIfSurrounder(), GxForSurrounder(), GxParenSurrounder(),
            GxNotSurrounder(), GxStringLiteralSurrounder(), GxTemplateSurrounder(), GxIfErrSurrounder(),
        )

    /** 非 exclusive：与其它语言的 descriptor 共存，平台合并候选。 */
    override fun isExclusive(): Boolean = false
}

/** Document 级包围基类：选中区间前后插入前缀/后缀，返回包围后选中区间。 */
abstract class GxDocumentSurrounder(
    private val description: String,
    private val prefix: String,
    private val suffix: String,
) : Surrounder {

    override fun getTemplateDescription(): String = description

    override fun isApplicable(elements: Array<out PsiElement>): Boolean = elements.isNotEmpty()

    override fun startInWriteAction(): Boolean = true

    override fun surroundElements(project: Project, editor: Editor, elements: Array<out PsiElement>): TextRange {
        val document = editor.document
        val selection = editor.selectionModel
        val start = selection.selectionStart
        val end = selection.selectionEnd
        WriteCommandAction.runWriteCommandAction(project) {
            document.insertString(end, suffix)
            document.insertString(start, prefix)
        }
        // 光标交给子类放置（if/for 移到条件占位处），缺省留在包围内容尾部。
        placeCaret(editor, start, end, prefix.length, suffix.length)
        return TextRange(start + prefix.length, end + prefix.length)
    }

    protected open fun placeCaret(editor: Editor, start: Int, end: Int, prefixLen: Int, suffixLen: Int) {
        editor.caretModel.moveToOffset(end + prefixLen)
    }
}

class GxBracesSurrounder : GxDocumentSurrounder(
    "Surround with {} block",
    "{\n", "\n}",
)

/** if 包围：`if cond {` / `}`，光标落在 cond 占位处（用户直接输入条件）。 */
class GxIfSurrounder : GxDocumentSurrounder(
    "Surround with if { ... }",
    "if cond {\n", "\n}",
) {
    override fun placeCaret(editor: Editor, start: Int, end: Int, prefixLen: Int, suffixLen: Int) {
        editor.caretModel.moveToOffset(start + "if ".length)
    }
}

/** for 包围：`for cond {` / `}`，光标落在 cond 占位处。 */
class GxForSurrounder : GxDocumentSurrounder(
    "Surround with for { ... }",
    "for cond {\n", "\n}",
) {
    override fun placeCaret(editor: Editor, start: Int, end: Int, prefixLen: Int, suffixLen: Int) {
        editor.caretModel.moveToOffset(start + "for ".length)
    }
}

class GxParenSurrounder : GxDocumentSurrounder(
    "Surround with ( )",
    "(", ")",
)

/** 取反包围：`!(...)`——先括号再感叹号，光标落在内容上。 */
class GxNotSurrounder : GxDocumentSurrounder(
    "Surround with !(...)",
    "!(", ")",
)

/** 双引号字符串包围：选中内容变成字符串字面量（不转义内部引号——交给格式化/人工）。 */
class GxStringLiteralSurrounder : GxDocumentSurrounder(
    "Surround with \" \"",
    "\"", "\"",
)

/** 反引号模板串包围：选中内容变成模板串（可含 ${} 插值）。 */
class GxTemplateSurrounder : GxDocumentSurrounder(
    "Surround with ` ` (template)",
    "`", "`",
)

/**
 * Go 错误检查惯用法包围：`if err != nil {` / `}`，光标落在 err 占位处。
 * 对齐 intellij-rust 的惯用法 surrounder 形态（如 match/loop）。
 */
class GxIfErrSurrounder : GxDocumentSurrounder(
    "Surround with if err != nil { ... }",
    "if err != nil {\n", "\n}",
) {
    override fun placeCaret(editor: Editor, start: Int, end: Int, prefixLen: Int, suffixLen: Int) {
        editor.caretModel.moveToOffset(start + "if ".length)
    }
}
