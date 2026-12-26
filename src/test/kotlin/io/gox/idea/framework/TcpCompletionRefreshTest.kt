package io.gox.idea.framework

import dev.remotepsi.semantic.TcpRpcChannel
import dev.remotepsi.semantic.TcpSemanticRpcClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/**
 * 补全回源（completeWithRefresh）端到端测试：真实 [TcpSemanticRpcClient] 对
 * 一个内嵌 Python 桩 server（line-JSON 协议）验证两条路径：
 *   1. 版本一致 + 缓存未命中 → 同步查询写缓存 → 候选返回；
 *   2. 版本漂移（文件中间插入后触发）→ OPEN_DOCUMENT 重放最新源文本 → 查询
 *      expectedVersion=新版本（旧版本请求会被真 gxserver 拒绝，桩同样校验）→
 *      候选返回。
 *
 * 桩对版本不匹配的 COMPLETE 返回 "stale request" 错误，镜像 gxserver 行为。
 */
class TcpCompletionRefreshTest {

    private fun writeStub(): String {
        val script = """
            import socket, threading, sys, json

            srv = socket.socket()
            srv.bind(('127.0.0.1', 0))
            srv.listen(1)
            print(f"PORT {srv.getsockname()[1]}", flush=True)

            def handle(conn):
                buf = conn.makefile('r')
                out = conn.makefile('w')
                version = 0
                snapshotId = 0
                for line in buf:
                    req = json.loads(line)
                    cmd = req.get('op', '')
                    if cmd == 'OPEN_DOCUMENT':
                        version = req.get('version', 0)
                        # 客户端把 snapshotId 序列化为十进制字符串（uint64 安全）
                        snapshotId = int(req.get('snapshotId', 0))
                        resp = {'ok': True}
                    elif cmd == 'COMPLETE':
                        # 客户端把 expectedVersion 序列化为十进制字符串（uint64 安全）
                        if int(req.get('expectedVersion', 0)) != version:
                            resp = {'ok': False, 'error': 'stale request'}
                        else:
                            resp = {'ok': True, 'snapshotId': snapshotId, 'version': version,
                                    'completions': [
                                        {'label': 'Alpha', 'kind': 1, 'detail': 'func Alpha()'},
                                        {'label': 'Beta', 'kind': 2, 'detail': 'var Beta int'},
                                    ]}
                    else:
                        resp = {'ok': True}
                    out.write(json.dumps(resp) + '\n')
                    out.flush()

            conn, _ = srv.accept()
            handle(conn)
        """.trimIndent()
        val f = Files.createTempFile("gx-stub-server", ".py")
        Files.writeString(f, script)
        return f.toString()
    }

    private val src = "func main() {\n\tlet x = do<caret>\n}\n"

    @Test
    fun `refresh path queries and caches on cache miss`() {
        val client = TcpSemanticRpcClient(TcpRpcChannel("python3", writeStub()), 42L)
        client.use { c ->
            val uri = "file:///gx/demo.gx"
            val snap = 1L
            val ver = 1L
            c.openGx(uri, src, snap, ver, "")

            // 缓存未命中（未预取过该偏移）→ 回源查询 → 返回候选
            val items = c.completeWithRefresh(snap, ver, 22, uri, src, "")
            assertEquals(2, items.size)
            assertEquals("Alpha", items[0].label)
            assertEquals("Beta", items[1].label)

            // 回源后缓存命中：complete 直接返回（零 RPC）
            val cached = c.complete(snap, ver, 22, uri)
            assertEquals(2, cached.size)
        }
    }

    @Test
    fun `refresh replays document on version drift`() {
        val client = TcpSemanticRpcClient(TcpRpcChannel("python3", writeStub()), 43L)
        client.use { c ->
            val uri = "file:///gx/demo.gx"
            val snap = 1L
            c.openGx(uri, src, snap, 1L, "")

            // 版本漂移（用户在文件中间插入后 documentVersion 升到 2）：
            // 直接以旧版本查询必须为空（版本守卫）；回源重放文档后必须返回候选
            assertTrue("stale version must be rejected by guard", c.complete(snap, 2L, 22, uri).isEmpty())
            val items = c.completeWithRefresh(snap, 2L, 22, uri, src, "")
            assertEquals("refresh must replay document and return candidates", 2, items.size)
        }
    }

    private inline fun TcpSemanticRpcClient.use(block: (TcpSemanticRpcClient) -> Unit) {
        try {
            block(this)
        } finally {
            close()
        }
    }
}
