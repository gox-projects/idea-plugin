// 文本所有权回归测试（消除手动编辑触发的 PSI SEVERE）。
//
// 平台硬约束（IDEA 2026.2 BlockSupportImpl.makeFullParse:292，javap 实测）：
//   commit 副本后强制 lastCommittedText.length() == oldFileNode.getTextLength()，
//   否则抛 IncorrectOperationException → "PSI is broken beyond repair" / "file text mismatch"。
// 根因：NativeFileViewProvider.getContents() 曾固定返回静态 snapshot.sourceText()，
//   键盘编辑后 Document 变了、快照没变 → oldFileNode 长度停在旧值 → 校验失败。
// 修复：getContents()/getModificationStamp() 委托 Document；reparse 用当前文本全量重建。
package dev.remotepsi.nativeast

import com.intellij.lang.Language
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.LightPlatformTestCase
import dev.remotepsi.psi.NativeFileViewProvider
import dev.remotepsi.psi.RemoteFileType
import dev.remotepsi.psi.SemanticRpcClient
import dev.remotepsi.reader.SnapshotReader
import io.gox.idea.nativebridge.GxNativeBridge

class DocumentOwnershipTest : LightPlatformTestCase() {

    private val baseSrc = "package main\nfunc main() {\n}\n"

    private fun openSnapshot(src: String): SnapshotReader {
        assertTrue("native bridge available", GxNativeBridge.available)
        val bytes = GxNativeBridge.open("file:///doc-owner.gx", src, 1L, 8001L, 8002L)
        assertNotNull("snapshot bytes", bytes)
        return SnapshotReader.fromBytes(bytes!!)
    }

    /** 核心契约：getContents() 必须反映 Document 文本，而非静态快照。 */
    fun testGetContentsFollowsDocumentAfterEdit() {
        val reader = openSnapshot(baseSrc)
        val vf = object : com.intellij.testFramework.LightVirtualFile(
            "doc-owner.gx", RemoteFileType.INSTANCE, baseSrc
        ) {}
        val provider = NativeFileViewProvider(
            psiManager, vf, true, RemoteLang.INSTANCE, reader, SemanticRpcClient.NOOP
        )

        // 首次：快照文本 == Document 文本，一致。
        val doc = provider.document
        assertNotNull("document present", doc)
        assertEquals("initial contents == document", doc!!.text, provider.contents.toString())

        // 模拟键盘编辑：Document 追加内容（长度变化，正是触发 makeFullParse 校验的场景）。
        val edited = baseSrc + "\nvar added = 1\n"
        WriteCommandAction.runWriteCommandAction(project) { doc.setText(edited) }

        // 修复后：getContents() 跟随 Document 新文本；旧快照仍是 baseSrc。
        assertEquals("contents follow edited document", edited, provider.contents.toString())
        assertFalse("snapshot did NOT change", reader.sourceText() == edited)
        assertEquals("document length", edited.length, provider.contents.length)

        // 全量重建：以新文本现场 JNI open + toCompact，生成同源协议（reparse 走这条路）。
        // 注：末位 token 通常不含尾随换行，故不断言 tokenEnd == 文本长度；
        // makeFullParse 的校验依赖 getContents() 与 Document 一致（上面已断言）。
        val compact = compactForText(edited)
        assertNotNull("rebuild protocol from edited text", compact)
        assertTrue("has tokens", compact!!.tokenCount > 0)
        assertTrue("has events", compact.eventCount > 0)
        val lastTokEnd = (0 until compact.tokenCount).maxOf { compact.tokenEnds[it] }
        assertTrue("rebuilt tokens stay within edited text", lastTokEnd <= edited.length)
    }
}
