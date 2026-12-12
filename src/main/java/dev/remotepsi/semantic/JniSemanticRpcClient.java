package dev.remotepsi.semantic;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.remotepsi.psi.SemanticRpcClient;
import io.gox.idea.nativebridge.GxNativeBridge;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * JNI 语义客户端：实现 SemanticRpcClient 契约，但所有查询走进程内 .so（GxNativeBridge），
 * 无 gxserver 子进程、无 TCP、无快照文件。
 *
 * 坐标：接口用 UTF-16 offset；gx.Service 用 line/byteCol。本类持有 source，
 * 在查询前把 offsetUtf16 转成 (line, byteCol)（UTF-16 code unit 计数，0 基行）。
 *
 * 缓存：JNI 是进程内直调（微秒级），不做异步预取缓存——读方法直接查，版本不符返回空，
 * 保持接口"零阻塞/版本丢弃"语义的同时大幅简化（prefetch* 均为 no-op CompletableFuture）。
 */
public final class JniSemanticRpcClient implements SemanticRpcClient {
    private static final Gson GSON = new Gson();

    /**
     * 同一 documentId 在 IDE 里可能有两个 provider/client 实例（物理文件 + 非物理副本）。
     * 编辑钩子只会命中其中一个，若 source 存在实例字段里，另一个实例的
     * offset→行列换算仍用打开时的旧文本 → 补全/诊断坐标错位。按 documentId 共享最新文本。
     */
    private static final ConcurrentHashMap<Long, String> LIVE_SOURCE = new ConcurrentHashMap<>();

    private final String uri;
    private final long snapshotId;
    private final long version;
    private final long documentId;

    /** Snapshot 字节（由 GxNativeBridge.open 生成，交给 SnapshotReader.fromBytes 建树）。 */
    private final byte[] snapshotBytes;

    public JniSemanticRpcClient(String uri, String source, long snapshotId, long version, long documentId) {
        GxNativeBridge.INSTANCE.ensureLoaded();
        this.uri = uri;
        this.snapshotId = snapshotId;
        this.version = version;
        this.documentId = documentId;
        LIVE_SOURCE.put(documentId, source);
        this.snapshotBytes = GxNativeBridge.INSTANCE.open(uri, source, version, snapshotId, documentId);
    }

    public byte[] getSnapshotBytes() { return snapshotBytes; }

    /**
     * Document 已编辑：用【同一身份/版本】刷新 gx.Service 的 docState，并同步本客户端的
     * 文本副本。身份不变 → RemotePsiContext 的 snapshotId/version 不会判 stale；文本更新
     * → 补全/诊断/hover/跳转查询的 offset→行列换算与最新文档一致。
     */
    public void refresh(String text) {
        LIVE_SOURCE.put(documentId, text);
        GxNativeBridge.INSTANCE.open(uri, text, version, snapshotId, documentId);
    }

    private String liveSource() {
        return LIVE_SOURCE.getOrDefault(documentId, "");
    }

    private boolean stale(long snap, long ver) {
        return snap != snapshotId || ver != version;
    }

    // ---- offset(UTF-16) -> (line 0基, byteCol 0基) ----
    private int[] lineCol(int offsetUtf16) {
        // source 以 UTF-16 code unit 计；Java String 的 char 即 UTF-16 code unit。
        String cur = liveSource();
        int n = Math.min(Math.max(offsetUtf16, 0), cur.length());
        int line = 0, col = 0;
        for (int i = 0; i < n; i++) {
            char c = cur.charAt(i);
            if (c == '\n') { line++; col = 0; } else { col++; }
        }
        return new int[]{line, col};
    }

    private String q(String op, int line, int col, long nodeId, String extra) {
        return GxNativeBridge.INSTANCE.query(op, uri, line, col, nodeId, extra == null ? "" : extra);
    }

    // ================= SemanticRpcClient =================

    @Override
    public Long resolve(long snapshotId, long version, long nodeId) {
        if (stale(snapshotId, version)) return null;
        JsonObject o = obj(q("resolve", 0, 0, nodeId, ""));
        if (o == null) return null;
        JsonElement id = o.get("nodeId");
        return (id == null || id.isJsonNull()) ? 0 : id.getAsLong();
    }

    @Override
    public long[] findUsages(long snapshotId, long version, long nodeId) {
        if (stale(snapshotId, version)) return new long[0];
        JsonArray a = arr(q("findUsages", 0, 0, nodeId, ""));
        if (a == null) return new long[0];
        long[] out = new long[a.size()];
        for (int i = 0; i < a.size(); i++) out[i] = a.get(i).getAsLong();
        return out;
    }

    @Override
    public TextEdit[] rename(long snapshotId, long version, long nodeId, String newName) {
        if (stale(snapshotId, version)) return new TextEdit[0];
        JsonArray a = arr(q("rename", 0, 0, nodeId, newName));
        if (a == null) return new TextEdit[0];
        List<TextEdit> out = new ArrayList<>();
        for (JsonElement e : a) {
            JsonObject o = e.getAsJsonObject();
            out.add(new TextEdit(asInt(o, "startUtf16"), asInt(o, "endUtf16"),
                    asStr(o, "replacement")));
        }
        return out.toArray(new TextEdit[0]);
    }

    @Override
    public CompletableFuture<Void> prefetchSemanticTokens(String u) {
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public SemanticToken[] semanticTokens(long snap, long ver, String u) {
        if (stale(snap, ver)) return new SemanticToken[0];
        JsonArray a = arr(q("semanticTokens", 0, 0, 0, ""));
        if (a == null) return new SemanticToken[0];
        List<SemanticToken> out = new ArrayList<>();
        for (JsonElement e : a) {
            JsonObject o = e.getAsJsonObject();
            out.add(new SemanticToken(asInt(o, "startUtf16"), asInt(o, "endUtf16"),
                    asInt(o, "role"), asStr(o, "name")));
        }
        return out.toArray(new SemanticToken[0]);
    }

    @Override
    public CompletableFuture<Void> prefetchHover(String u, int offsetUtf16) {
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public Hover hover(long snap, long ver, int offsetUtf16, String u) {
        if (stale(snap, ver)) return null;
        int[] lc = lineCol(offsetUtf16);
        JsonObject o = obj(q("hover", lc[0], lc[1], 0, ""));
        if (o == null) return null;
        String contents = asStr(o, "typeText");
        if (contents == null || contents.isEmpty()) contents = asStr(o, "doc");
        if (contents == null || contents.isEmpty()) return null;
        return new Hover(contents, asInt(o, "startUtf16"), asInt(o, "endUtf16"));
    }

    @Override
    public CompletableFuture<Void> prefetchDefinition(String u, int offsetUtf16) {
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public FileDefinition definition(long snap, long ver, int offsetUtf16, String u) {
        if (stale(snap, ver)) return null;
        int[] lc = lineCol(offsetUtf16);
        JsonObject o = obj(q("definitionCrossFile", lc[0], lc[1], 0, ""));
        if (o == null) return null;
        String fileUri = asStr(o, "uri");
        if (fileUri == null) return null;
        return new FileDefinition(fileUri, asInt(o, "line"), asInt(o, "col"),
                asInt(o, "startUtf16"), asInt(o, "endUtf16"), asStr(o, "name"));
    }

    @Override
    public CompletableFuture<Void> prefetchCompletion(String u, int offsetUtf16) {
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public CompletionItem[] complete(long snap, long ver, int offsetUtf16, String u) {
        if (stale(snap, ver)) return new CompletionItem[0];
        int[] lc = lineCol(offsetUtf16);
        JsonArray a = arr(q("completion", lc[0], lc[1], 0, ""));
        if (a == null) return new CompletionItem[0];
        List<CompletionItem> out = new ArrayList<>();
        for (JsonElement e : a) {
            JsonObject o = e.getAsJsonObject();
            out.add(new CompletionItem(asStr(o, "name"), asInt(o, "kind"), asStr(o, "detail"), ""));
        }
        return out.toArray(new CompletionItem[0]);
    }

    @Override
    public CompletableFuture<Void> prefetchDiagnostics(String u) {
        // JNI 是进程内直调（微秒级），诊断在 annotate 时同步查即可，无需预取。
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public Diagnostic[] diagnose(long snap, long ver, String u) {
        if (stale(snap, ver)) return new Diagnostic[0];
        // 走 gxcore 协议无关诊断门面（与 gox-lsp/VSCode 同源同规则）。
        // Go 侧返回 0 基行 + 行内 UTF-16 列；此处换成整篇 UTF-16 offset 供 annotator 报红。
        String json = GxNativeBridge.INSTANCE.query("diagnostics", uri, 0, 0, 0, "");
        JsonArray a = arr(json);
        if (a == null) return new Diagnostic[0];
        List<Diagnostic> out = new ArrayList<>();
        for (JsonElement e : a) {
            JsonObject o = e.getAsJsonObject();
            int line = asInt(o, "line");
            int col = asInt(o, "utf16Col");
            int endCol = asInt(o, "endUtf16Col");
            int start = lineColOffset(line, col);
            int end = lineColOffset(line, Math.max(endCol, col + 1));
            out.add(new Diagnostic(start, end, asInt(o, "severity"),
                    asStr(o, "message"), asStr(o, "code"), "gox-core"));
        }
        return out.toArray(new Diagnostic[0]);
    }

    /** (0 基行, 行内 UTF-16 code unit 列) → 整篇 UTF-16 offset；越界夹到文本末尾。 */
    private int lineColOffset(int line, int col) {
        String cur = liveSource();
        int lineStart = 0; // 第 0 行首
        int curLine = 0;
        while (curLine < line && lineStart < cur.length()) {
            int nl = cur.indexOf('\n', lineStart);
            if (nl < 0) return cur.length(); // 行号超出
            lineStart = nl + 1;
            curLine++;
        }
        return Math.min(lineStart + Math.max(col, 0), cur.length());
    }

    // ---- JSON helpers ----
    private static JsonObject obj(String json) {
        if (json == null || json.isEmpty() || json.equals("null")) return null;
        try {
            JsonElement e = JsonParser.parseString(json);
            return e.isJsonObject() ? e.getAsJsonObject() : null;
        } catch (Throwable t) { return null; }
    }

    private static JsonArray arr(String json) {
        if (json == null || json.isEmpty() || json.equals("null")) return null;
        try {
            JsonElement e = JsonParser.parseString(json);
            return e.isJsonArray() ? e.getAsJsonArray() : null;
        } catch (Throwable t) { return null; }
    }

    private static int asInt(JsonObject o, String k) {
        JsonElement e = o.get(k);
        return (e == null || e.isJsonNull()) ? 0 : e.getAsInt();
    }

    private static String asStr(JsonObject o, String k) {
        JsonElement e = o.get(k);
        return (e == null || e.isJsonNull()) ? null : e.getAsString();
    }
}
