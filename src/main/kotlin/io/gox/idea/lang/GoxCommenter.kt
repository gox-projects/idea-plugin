// GoX 注释切换：Ctrl+/（行注释）与 Ctrl+Shift+/（块注释）。
//
// 注册到 GoX（lexer-only 降级树）与 RemotePSI（原生语义树）两个语言：
// 注释动作按 PsiFile 的语言解析 Commenter，两条路径都要能命中。
package io.gox.idea.lang

import com.intellij.lang.Commenter

class GoxCommenter : Commenter {
    override fun getLineCommentPrefix(): String = "//"
    override fun getBlockCommentPrefix(): String = "/*"
    override fun getBlockCommentSuffix(): String = "*/"

    /** 嵌套注释安全的「已注释形态」：与 Java 相同约定（/** ... **/）。 */
    override fun getCommentedBlockCommentPrefix(): String = "/**"
    override fun getCommentedBlockCommentSuffix(): String = "**/"
}
