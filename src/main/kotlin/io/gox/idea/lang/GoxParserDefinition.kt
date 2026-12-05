package io.gox.idea.lang

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.extapi.psi.PsiFileBase
import com.intellij.lang.ASTFactory
import com.intellij.lang.ASTNode
import com.intellij.lang.ParserDefinition
import com.intellij.lang.PsiBuilder
import com.intellij.lang.PsiParser
import com.intellij.lexer.Lexer
import com.intellij.openapi.fileTypes.FileType
import com.intellij.openapi.project.Project
import com.intellij.psi.FileViewProvider
import com.intellij.psi.PsiElement
import com.intellij.psi.TokenType
import com.intellij.psi.impl.source.tree.LeafPsiElement
import com.intellij.psi.impl.source.tree.LeafElement
import com.intellij.model.psi.PsiExternalReferenceHost
import com.intellij.psi.tree.IFileElementType
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet

/**
 * GoX 的最小 ParserDefinition：无语法树，只把 GoxLexer 的 token 变成 PSI 叶子。
 *
 * 引入它的目的不是构建 AST，而是让每个标识符成为独立 PSI 元素——引用才能挂到
 * 标识符上，Ctrl+悬停才有超链接下划线（平台内置 LSP 客户端只为点击触发
 * definition，悬停下划线依赖 PSI 引用，整块纯文本 PSI 上无法实现）。
 * 语义导航仍由 LSP definition 兜底。
 *
 * 本类同时实现 [ASTFactory]：PsiBuilderImpl 做 light tree → AST 转换时取叶子的
 * 唯一途径是「ParserDefinition instanceof ASTFactory」（平台源码
 * PsiBuilderImpl.getASTFactory()，lang.astFactory 扩展点在此路径不生效）。
 * 必须从这里把叶子建为 GoxLeafElement（PsiExternalReferenceHost），否则 model
 * API 引用管线（psi.symbolReferenceProvider 按 hostElementClass 精确匹配）查不到
 * 挂载点，悬停下划线永远不出现。
 */
class GoxParserDefinition : ParserDefinition, ASTFactory() {

    companion object {
        val GX_FILE = IFileElementType(GoxLanguage.INSTANCE)

        /** 可挂引用的"名字类" token（声明名/引用名）。 */
        val NAME_TOKENS: TokenSet = TokenSet.create(
            GoxSyntaxHighlighter.IDENTIFIER,
            GoxSyntaxHighlighter.FUNCTION_DECL,
            GoxSyntaxHighlighter.FUNCTION_CALL,
            GoxSyntaxHighlighter.TYPE_NAME,
            GoxSyntaxHighlighter.TYPE_DECL,
            GoxSyntaxHighlighter.STRUCT_NAME,
            GoxSyntaxHighlighter.ENUM_NAME,
            GoxSyntaxHighlighter.ENUM_MEMBER,
        )

        private val WHITE_SPACES: TokenSet = TokenSet.create(TokenType.WHITE_SPACE)
        private val COMMENTS: TokenSet = TokenSet.create(
            GoxSyntaxHighlighter.LINE_COMMENT,
            GoxSyntaxHighlighter.BLOCK_COMMENT,
        )
    }

    override fun createLexer(project: Project?): Lexer = GoxLexer()

    override fun createParser(project: Project?): PsiParser = object : PsiParser {
        // 无语法树解析：整条 token 流铺成根下的叶子序列。容错天然完美
        // （不存在解析错误路径），未闭合模板/JSX 等编辑中间态都能出树。
        override fun parse(root: IElementType, builder: PsiBuilder): ASTNode {
            com.intellij.openapi.diagnostic.Logger.getInstance("io.gox.GoxParser")
                .info("parse called: root=$root len=${builder.originalText.length}")
            val rootMarker = builder.mark()
            while (!builder.eof()) builder.advanceLexer()
            rootMarker.done(root)
            return builder.treeBuilt
        }
    }

    override fun getFileNodeType(): IFileElementType = GX_FILE

    override fun getWhitespaceTokens(): TokenSet = WHITE_SPACES

    override fun getCommentTokens(): TokenSet = COMMENTS

    override fun getStringLiteralElements(): TokenSet =
        TokenSet.create(GoxSyntaxHighlighter.STRING)

    override fun createElement(node: ASTNode): PsiElement = GoxTokenElement(node)

    override fun createFile(viewProvider: FileViewProvider): PsiFileBase =
        GoxPsiFile(viewProvider)

    /** 所有非空白叶子（含标识符）统一建为 GoxLeafElement：引用挂载点。 */
    override fun createLeaf(type: IElementType, text: CharSequence): LeafElement =
        GoxLeafElement(type, text)
}

/** PSI 根文件。 */
class GoxPsiFile(viewProvider: FileViewProvider) : PsiFileBase(viewProvider, GoxLanguage.INSTANCE) {
    override fun getFileType(): FileType = GoxFileType.INSTANCE
}

/** 通用 token PSI 元素（复合节点用；叶子由本类的 createLeaf 建为 GoxLeafElement）。 */
class GoxTokenElement(node: ASTNode) : ASTWrapperPsiElement(node)

/** GoX 的叶子 PSI 元素：所有引用管线（新旧 API）的挂载点。 */
class GoxLeafElement(type: IElementType, text: CharSequence) :
    LeafPsiElement(type, text), PsiExternalReferenceHost
