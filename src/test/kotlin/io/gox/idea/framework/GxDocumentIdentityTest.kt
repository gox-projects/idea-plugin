package io.gox.idea.framework

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * GX 文档身份映射的纯逻辑测试（不依赖 IDEA 平台运行时）。
 *
 * 验证接线根基：documentId 稳定/非零/区分文档，snapshotId 与路径可预测——
 * gxserver 发布端与 FileViewProviderFactory 读取端必须落在同一路径。
 */
class GxDocumentIdentityTest {
    @Test
    fun `documentId is deterministic`() {
        val uri = "file:///project/a.gx"
        assertEquals(GxDocumentIdentity.documentId(uri), GxDocumentIdentity.documentId(uri))
    }

    @Test
    fun `documentId is non-zero`() {
        // 即便某 uri 恰好 hash 到 0，也必须被抬到 1（gxserver 拒绝 0）。
        assertTrue(GxDocumentIdentity.documentId("file:///x.gx") != 0L)
        assertTrue(GxDocumentIdentity.documentId("") != 0L)
    }

    @Test
    fun `different uris get different ids`() {
        assertNotEquals(
            GxDocumentIdentity.documentId("file:///a.gx"),
            GxDocumentIdentity.documentId("file:///b.gx"),
        )
    }

    @Test
    fun `snapshot path follows gxserver publish convention`() {
        val docId = GxDocumentIdentity.documentId("file:///a.gx")
        val snapId = GxDocumentIdentity.snapshotId(docId)
        assertEquals(docId, snapId)
        val path = GxDocumentIdentity.snapshotPath("/tmp/gx-out", snapId).toString()
        // 跨平台：Windows 上 Paths.toString() 用反斜杠，不能写死正斜杠。
        assertTrue("path=$path", path.endsWith("${java.io.File.separator}snapshot-$snapId.bin"))
    }
}
