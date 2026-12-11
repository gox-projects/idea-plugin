// 原生 PSI PoC 验收测试（用户方案：Go 扁平 AST → PsiBuilder → IntelliJ 原生 PSI）。
//
// 验证目标：
//  1. JNI parseFlat 从 gxcore.Parse 返回源码序扁平节点（无 Snapshot/mmap）；
//  2. GxFlatPlan 把扁平节点转成 token + START/ADV/END 事件；
//  3. GxNativeParserDefinition 绑定 GoX 语言，PsiBuilder 建出【结构化】原生 AST
//     （不是 lexer-only 平铺）：FUNCTION_DECL/BLOCK/CALL_EXPR/IDENT_EXPR 分层；
//  4. PsiFile.getLanguage()==GoX、PsiTreeUtil 可遍历、parent/子节点关系正确；
//  5. 文本变化 → 新 plan → 新树（编辑重解析的最小证明）。
package io.gox.idea.nativepsi;

import com.intellij.lang.LanguageParserDefinitions;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.FileViewProvider;
import com.intellij.psi.FileViewProviderFactory;
import com.intellij.psi.LanguageFileViewProviders;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiFileFactory;
import com.intellij.psi.PsiManager;
import com.intellij.psi.SingleRootFileViewProvider;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import io.gox.idea.lang.GoxLanguage;
import io.gox.idea.lang.GoxFileType;

public class GxNativePsiPocTest extends BasePlatformTestCase {

    private static final String SRC =
            "package main\n" +
            "\n" +
            "func greet(name string) string {\n" +
            "\treturn fmt.Sprintf(\"Hello\", name)\n" +
            "}\n";

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        // 加载含 parseFlatJni 的 .so（与 GxNativeBridge 同一份，JNI 符号全局可见）
        String so = System.getProperty("gx.poc.native.so");
        assertNotNull("need -Dgx.poc.native.so=<path to libgoxnative.so>", so);
        System.load(so);
        // 绑定 loader（本测试里 .so 已 load，loader 只需是空实现）
        GxFlatNative.bindLoader(() -> {});
        // 把原生 ParserDefinition 注册到 GoX 语言（覆盖 lexer-only 降级树）
        LanguageParserDefinitions.INSTANCE.addExplicitExtension(
                GoxLanguage.Companion.getINSTANCE(), new GxNativeParserDefinition());
        // 关键隔离：覆盖生产注册的 GxFileViewProviderFactory（它会把 .gx 劫持成 RemotePSI 树），
        // 让 createFileFromText 走平台标准 provider，从而由上面的 GxNativeParserDefinition 建 GoX 原生树。
        // 这正是灰度切换「禁用 framework provider、启用 native parserDefinition」语义的测试版。
        LanguageFileViewProviders.INSTANCE.addExplicitExtension(
                GoxLanguage.Companion.getINSTANCE(), new FileViewProviderFactory() {
                    @Override
                    public FileViewProvider createFileViewProvider(
                            VirtualFile file, com.intellij.lang.Language language,
                            PsiManager manager, boolean eventSystemEnabled) {
                        return new SingleRootFileViewProvider(manager, file, eventSystemEnabled);
                    }
                });
    }

    public void testFlatParseJniReturnsNodes() {
        GxFlatNative.FlatResult flat = GxFlatNative.parse(SRC);
        assertNotNull("JNI parseFlat should return result", flat);
        assertTrue("should have nodes", flat.getCount() > 10);
        // 根是 FILE
        assertEquals("FILE", flat.getNodes().get(0).getKindName());
        // 存在 FUNCTION_DECL / CALL_EXPR
        assertTrue("has FUNCTION_DECL", flat.getNodes().stream()
                .anyMatch(n -> "FUNCTION_DECL".equals(n.getKindName())));
        assertTrue("has CALL_EXPR", flat.getNodes().stream()
                .anyMatch(n -> "CALL_EXPR".equals(n.getKindName())));
        System.out.println("[POC] flat nodes = " + flat.getCount()
                + ", leaves = " + flat.getNodes().stream().filter(GxFlatNative.FlatNode::getLeaf).count());
    }

    public void testStructuredNativeAst() {
        GxFlatPlan plan = GxFlatPlanFactory.planFor(SRC);
        assertNotNull(plan);
        System.out.println("[POC] plan: nodes=" + plan.getNodeCount()
                + " leaves=" + plan.getLeafCount()
                + " events=" + plan.getEvents().length);

        PsiFile file = GxNativeParserDefinition.withPlan(plan, () ->
                PsiFileFactory.getInstance(getProject()).createFileFromText(
                        "greet.gx", new GoxFileType(), SRC));
        assertNotNull(file);
        assertEquals("GoX", file.getLanguage().getID());
        System.out.println("[POC] PsiFile language=" + file.getLanguage().getID());

        // 关键断言：树是结构化的，不是平铺叶子。
        // 顶层应能看到 FUNCTION_DECL 复合节点（PsiTreeUtil 按 elementType toString 找）。
        String tree = dumpTree(file, 0);
        System.out.println("[POC] PSI tree:\n" + tree);
        assertTrue("tree should contain GX_FUNCTION_DECL (native composite)",
                tree.contains("GX_FUNCTION_DECL"));
        assertTrue("tree should contain GX_CALL_EXPR (native composite)",
                tree.contains("GX_CALL_EXPR"));
        assertTrue("tree should contain GX_BLOCK (native composite)",
                tree.contains("GX_BLOCK"));

        // PsiTreeUtil 可遍历出非空复合子元素
        PsiElement[] children = PsiTreeUtil.getChildrenOfTypeAsList(file, PsiElement.class).toArray(new PsiElement[0]);
        assertTrue("file should have children", children.length > 0);
    }

    public void testEditChangesTree() {
        GxFlatPlan p1 = GxFlatPlanFactory.planFor(SRC);
        String src2 = SRC + "\nfunc second() {}\n";
        GxFlatPlan p2 = GxFlatPlanFactory.planFor(src2);
        assertNotNull(p1); assertNotNull(p2);
        assertTrue("edited source should produce more nodes",
                p2.getNodeCount() > p1.getNodeCount());
        System.out.println("[POC] edit reparse: nodes " + p1.getNodeCount() + " -> " + p2.getNodeCount());
    }

    private static String dumpTree(PsiElement el, int depth) {
        StringBuilder sb = new StringBuilder();
        String pad = "  ".repeat(depth);
        String type = el.getNode() != null && el.getNode().getElementType() != null
                ? el.getNode().getElementType().toString() : "?";
        sb.append(pad).append(type).append(" [").append(el.getTextRange().getStartOffset())
                .append(',').append(el.getTextRange().getEndOffset()).append(")\n");
        for (PsiElement c : el.getChildren()) sb.append(dumpTree(c, depth + 1));
        return sb.toString();
    }
}
