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

    private final String uri;
    private final String source;
    private final long snapshotId;
    private final long version;
    private final long documentId;

    /** Snapshot 字节（由 GxNativeBridge.open 生成，交给 SnapshotReader.fromBytes 建树）。 */
    private final byte[] snapshotBytes;

    public JniSemanticRpcClient(String uri, String source, long snapshotId, long version, long documentId) {
        GxNativeBridge.INSTANCE.ensureLoaded();
        this.uri = uri;
        this.source = source;
        this.snapshotId = snapshotId;
        this.version = version;
        this.documentId = documentId;
        this.snapshotBytes = GxNativeBridge.INSTANCE.open(uri, source, version, snapshotId, documentId);
    }

    public byte[] getSnapshotBytes() { return snapshotBytes; }

    private boolean stale(long snap, long ver) {
        return snap != snapshotId || ver != version;
    }

    // ---- offset(UTF-16) -> (line 0基, byteCol 0基) ----
    private int[] lineCol(int offsetUtf16) {
        // source 以 UTF-16 code unit 计；Java String 的 char 即 UTF-16 code unit。
        int n = Math.min(Math.max(offsetUtf16, 0), source.length());
        int line = 0, col = 0;
        for (int i = 0; i < n; i++) {
            char c = source.charAt(i);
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
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public Diagnostic[] diagnose(long snap, long ver, String u) {
        // GX 诊断走平台 LSP/Annotator 链路，此处不重复提供。
        return new Diagnostic[0];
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
