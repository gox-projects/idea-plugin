package io.gox.idea.lang

import com.intellij.openapi.diagnostic.Logger
import com.intellij.patterns.PlatformPatterns
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiReference
import com.intellij.psi.PsiReferenceBase
import com.intellij.psi.PsiReferenceContributor
import com.intellij.psi.PsiReferenceProvider
import com.intellij.psi.PsiReferenceRegistrar
import com.intellij.psi.TokenType
import com.intellij.util.ProcessingContext

private val LOG = Logger.getInstance("io.gox.GoxReferenceContributor")

/**
 * GoX 标识符的原生引用：Ctrl+悬停下划线 / Ctrl+Click / F3 同文件符号跳转。
 *
 * 平台内置 LSP 客户端只为「点击」触发 textDocument/definition（实测 trace：
 * 悬停只发 documentHighlight 高亮，从不出下划线）——JetBrains 的 LSP 隐式
 * 引用管线对 lexer-only PSI 不生效。原生 PsiReference 是 TSX 等语言出下划线
 * 的真正机制：resolve 用 GoxLexer 做同文件词法声明扫描，零 LSP 往返、毫秒级。
 * 跨文件/std 符号仍由 LSP definition 兜底（GotoDeclaration 的 LSP 分支）。
 */
class GoxReferenceContributor : PsiReferenceContributor() {

    override fun registerReferenceProviders(registrar: PsiReferenceRegistrar) {
        // 调试期：匹配任意 GoX 元素记录实际 PSI 类，确定叶子类后收窄 pattern。
        registrar.registerReferenceProvider(
            PlatformPatterns.psiElement().withLanguage(GoxLanguage.INSTANCE),
            object : PsiReferenceProvider() {
                override fun getReferencesByElement(
                    element: PsiElement,
                    context: ProcessingContext,
                ): Array<PsiReference> {
                    LOG.info("ref query: class=${element.javaClass.name} type=${element.node.elementType} text=${element.text.take(20)}")
                    return if (GoxParserDefinition.NAME_TOKENS.contains(element.node.elementType)) {
                        arrayOf(GoxReference(element))
                    } else {
                        emptyArray()
                    }
                }
            },
        )
    }
}

/** 单个标识符的引用：resolve 指向同文件中的声明 token。 */
class GoxReference(element: PsiElement) : PsiReferenceBase<PsiElement>(element) {

    override fun resolve(): PsiElement? {
        val file = element.containingFile ?: return null
        val name = element.text
        if (name.isEmpty() || name.first().isDigit()) return null
        val declOffset = GoxDeclarations.findDeclarationOffset(
            file.text, name, element.textRange.startOffset,
        ) ?: run {
            LOG.info("resolve MISS: name=$name at ${element.textRange.startOffset}")
            return null
        }
        val leaf = file.findElementAt(declOffset)
        LOG.info("resolve HIT: name=$name -> $leaf")
        return leaf
    }

    override fun isReferenceTo(element: PsiElement): Boolean {
        val resolved = resolve() ?: return false
        return resolved.textRange == element.textRange ||
            (element.parent?.textRange == resolved.textRange)
    }
}

/**
 * 同文件声明扫描：复用 GoxLexer 的分类结果，识别声明位置的标识符。
 *
 * 声明判定（与 gox-lsp 的 symbolMap 对齐）：
 *  - 语义 token：FUNCTION_DECL / TYPE_NAME / TYPE_DECL / STRUCT_NAME /
 *    ENUM_NAME / ENUM_MEMBER —— 词法器已标注，直接采信；
 *  - IDENTIFIER 且前一个有效 token 是 var/const/sig/let —— 响应式/普通变量声明；
 *  - IDENTIFIER 后紧跟 ':='（lexer 把 := 切成 ':' + '=' 两个 OPERATOR）——
 *    短变量声明（text := ...）。缺了它 JSX 大括号里的 text 永远挂不上引用；
 *  - IDENTIFIER 在函数参数位（FUNCTION_DECL 后 '('/')' 之间，前导 '(' 或 ','）—— 参数声明。
 */
object GoxDeclarations {

    private val VAR_INTRODUCERS = setOf("var", "const", "sig", "let")

    fun findDeclarationOffset(text: CharSequence, name: String, @Suppress("UNUSED_PARAMETER") excludeOffset: Int): Int? {
        val lexer = GoxLexer()
        lexer.start(text, 0, text.length, 0)

        var prevSig = ""            // 上一个有效 token 文本
        var paramDepth = 0          // 函数参数括号深度（-1 = 不在参数区）
        var sawFunc = false
        var pendingShortDecl = -1   // 疑似 ':=' 短声明的标识符起始偏移；-1 无
        var pendingShortName = ""   // 该标识符文本

        if (lexer.tokenType == null) return null
        while (true) {
            val type = lexer.tokenType ?: break
            val start = lexer.tokenStart
            val tokText = text.subSequence(start, lexer.tokenEnd).toString()

            if (type != TokenType.WHITE_SPACE && type != GoxSyntaxHighlighter.LINE_COMMENT &&
                type != GoxSyntaxHighlighter.BLOCK_COMMENT
            ) {
                // 短变量声明判定：IDENTIFIER 后跟 ':' 再 '='（lexer 单字符切分，
                // ':=' 不是单 token）。':' 处保持候选，'=' 收割，其余 token 重置。
                if (pendingShortDecl >= 0) {
                    when {
                        tokText == ":" && type == GoxSyntaxHighlighter.OPERATOR -> {} // 保持候选
                        tokText == "=" && type == GoxSyntaxHighlighter.OPERATOR -> {
                            if (pendingShortName == name) return pendingShortDecl
                            pendingShortDecl = -1
                            pendingShortName = ""
                        }
                        else -> {
                            pendingShortDecl = -1
                            pendingShortName = ""
                        }
                    }
                }

                val isDecl = when {
                    type == GoxSyntaxHighlighter.FUNCTION_DECL ||
                        type == GoxSyntaxHighlighter.TYPE_NAME ||
                        type == GoxSyntaxHighlighter.TYPE_DECL ||
                        type == GoxSyntaxHighlighter.STRUCT_NAME ||
                        type == GoxSyntaxHighlighter.ENUM_NAME ||
                        type == GoxSyntaxHighlighter.ENUM_MEMBER -> true

                    type == GoxSyntaxHighlighter.IDENTIFIER && prevSig in VAR_INTRODUCERS -> true

                    type == GoxSyntaxHighlighter.IDENTIFIER && paramDepth > 0 &&
                        (prevSig == "(" || prevSig == ",") -> true

                    else -> false
                }
                if (isDecl && tokText == name) {
                    return start
                }

                // 状态推进
                if (type == GoxSyntaxHighlighter.KEYWORD && tokText == "func") {
                    sawFunc = true
                } else if (sawFunc && type == GoxSyntaxHighlighter.PAREN && tokText == "(") {
                    paramDepth = 1
                    sawFunc = false
                } else if (paramDepth > 0 && type == GoxSyntaxHighlighter.PAREN) {
                    when (tokText) {
                        "(" -> paramDepth++
                        ")" -> paramDepth = 0
                    }
                }
                if (type == GoxSyntaxHighlighter.IDENTIFIER) {
                    pendingShortDecl = start
                    pendingShortName = tokText
                }
                prevSig = tokText
            }
            lexer.advance()
        }
        return null
    }
}
