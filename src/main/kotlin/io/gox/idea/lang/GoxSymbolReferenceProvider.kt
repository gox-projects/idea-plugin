package io.gox.idea.lang

import com.intellij.model.Symbol
import com.intellij.model.psi.PsiExternalReferenceHost
import com.intellij.model.psi.PsiSymbolReference
import com.intellij.model.psi.PsiSymbolReferenceHints
import com.intellij.model.psi.PsiSymbolReferenceProvider
import com.intellij.model.psi.PsiSymbolService
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement

private val LOG = Logger.getInstance("io.gox.GoxSymbolReferenceProvider")

/**
 * GoX 的 model API 引用提供者——Ctrl+悬停下划线的真正管线。
 *
 * 平台 CtrlMouse/DocumentationTargets 只消费 model API（PsiSymbolReference），
 * 旧版 PsiReferenceContributor 在 LSP 托管文件上从不被查询（实测日志为证）。
 * 提供者按 GoxDeclarations 的同文件词法声明扫描解析，零 LSP 往返；跨文件/std
 * 符号解析失败时返回 null，IDE 自动落到 LSP definition 分支。
 */
class GoxSymbolReferenceProvider : PsiSymbolReferenceProvider {

    override fun getReferences(
        hostElement: PsiExternalReferenceHost,
        hints: PsiSymbolReferenceHints,
    ): Collection<PsiSymbolReference> {
        val psi = hostElement as? PsiElement ?: return emptyList()
        val type = psi.node?.elementType ?: return emptyList()
        if (!GoxParserDefinition.NAME_TOKENS.contains(type)) {
            LOG.info("provider hit but skipped: type=$type")
            return emptyList()
        }
        val text = psi.text
        if (text.isEmpty() || text[0].isDigit()) return emptyList()
        LOG.info("provider attached: type=$type text=$text")
        return listOf(GoxPsiSymbolReference(psi))
    }

    override fun getSearchRequests(project: Project, symbol: Symbol): Collection<com.intellij.model.search.SearchRequest> =
        emptyList()
}

/** 单个名字 token 的引用，resolve 指向同文件声明。 */
class GoxPsiSymbolReference(private val host: PsiElement) : PsiSymbolReference {

    override fun getElement(): PsiElement = host

    override fun getRangeInElement(): TextRange = TextRange(0, host.textLength)

    override fun resolveReference(): Collection<Symbol> {
        val file = host.containingFile ?: return emptyList()
        val name = host.text
        if (name.isEmpty() || name.first().isDigit()) return emptyList()
        val offset = GoxDeclarations.findDeclarationOffset(
            file.text, name, host.textRange.startOffset,
        ) ?: run {
            LOG.info("resolve MISS: name=$name")
            return emptyList()
        }
        val leaf = file.findElementAt(offset) ?: return emptyList()
        val symbol = PsiSymbolService.getInstance().asSymbol(leaf)
        LOG.info("resolve HIT: name=$name -> $symbol")
        return listOf(symbol)
    }
}
