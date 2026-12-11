# feat/jni-inprocess —— 彻底废弃 framework、JNI 进程内集成 gox-core

## 目标
去掉 gxserver 跨进程 + framework jar（`lib/remote-psi-runtime.jar`），idea-plugin 直接把
gox-core 语义层编成 `.so`，通过 JNI 在 IDEA 进程内调用。Snapshot 由 .so 在内存生成，
经 JNI `byte[]` 传给 Java，不再落盘、不再 mmap。

## 现状链路（改造前）
```
.gx 文档 → GxFileViewProviderFactory → 启动 gxserver 子进程 → gxserver 发布 Snapshot 文件
        → SnapshotReader.open(Path) [mmap] → NativeAstBuilder 建原生 PSI 树
        → ByidTreeService.bind → 11 个 dev.remotepsi.psi.* provider 经 RemotePsiContext
          读 TcpSemanticRpcClient（wire over TCP）提供跳转/hover/引用/补全/高亮/折叠/结构视图
```

## 目标链路（改造后）
```
.gx 文档 → GxFileViewProviderFactory → GxNative.ensureOpen(uri, src, version)
        → JNI 调 .so：gx.Service 语义层在进程内运行，产出 Snapshot byte[]
        → SnapshotReader.fromBytes(byte[]) → NativeAstBuilder 建原生 PSI 树（源码移植进本仓）
        → ByidTreeService.bind → 11 个 provider（源码移植进本仓）经 RemotePsiContext
          读 JniSemanticRpcClient（JNI 直调 .so）提供全部语义
```
无子进程、无 TCP、无快照文件、无 framework jar。

## 依赖面映射（19 个 dev.remotepsi.* 类）

| 类 | 来源 | 改造方式 |
|---|---|---|
| `TcpSemanticRpcClient` | runtime-kotlin | **替换**为 `JniSemanticRpcClient`（实现同一 `SemanticRpcClient` 接口，JNI 直调） |
| `TcpRpcChannel` | runtime-kotlin | **删除**（无 TCP） |
| `SnapshotReader` | runtime-kotlin | **改造**：新增 `fromBytes(byte[])`（ByteBuffer.wrap），保留全部读取 API；移除 mmap/FileChannel 依赖 |
| `NativeAstBuilder` | intellij-adapter | **移植**，数据源从 `open(path)` 改 `fromBytes` |
| `NativeTreeIndexer` | intellij-adapter | 直接移植（依赖 SnapshotReader 接口不变） |
| `ByidTreeService` | intellij-adapter | 直接移植 |
| `NativeFileViewProvider` | intellij-adapter | 移植（持有 reader + rpc） |
| `RemoteBraceMatcher` | intellij-adapter | 直接移植 |
| `RemoteCompletionContributor` | intellij-adapter | 直接移植（rpc 换 Jni 实现） |
| `RemoteDocumentationProvider` | intellij-adapter | 直接移植 |
| `RemoteFileType` | intellij-adapter | 直接移植（注意 displayName 与 GoX 不撞名） |
| `RemoteFindUsagesProvider` | intellij-adapter | 直接移植 |
| `RemoteFoldingBuilder` | intellij-adapter | 直接移植 |
| `RemoteGotoDeclarationHandler` | intellij-adapter | 移植（外部 std 跳转仍走 JNI definition） |
| `RemotePsiBridge` | intellij-adapter | 移植（projectService） |
| `RemotePsiContext` | intellij-adapter | 直接移植 |
| `RemoteRenameProcessor` | intellij-adapter | 直接移植 |
| `RemoteSemanticHighlightAnnotator` | intellij-adapter | 直接移植 |
| `RemoteStructureViewFactory` | intellij-adapter | 直接移植 |
| `org.intellij.sdk.language.semantic.RealPsiByIdExecutor` + `PsiHandleRegistry` | intellij-adapter | 移植（NativeTreeIndexer 依赖，之前 jar 打包曾漏此类） |

## Go 侧 .so 能力（cgo //export）

语义方法（对齐 `SemanticRpcClient` 全部方法，逻辑复用 gx.Service，零重写）：
- `GxOpen(uri, src, version) → snapshot byte[]`
- `GxResolve / GxFindUsages / GxRename / GxDiagnose / GxComplete / GxSemanticTokens / GxHover / GxDefinition`
- `GxProjectIndex`（跨文档索引）
- `GxFree`（释放 C 字符串/字节）

每个导出函数强制 `defer recover()`（PoC 证明：漏一个即 JVM SIGABRT）。

## 已知风险（PoC 实测）
1. **崩溃隔离丧失**：Go panic 无 recover → JVM SIGABRT。缓解：逐函数 recover 模板 + code review 清单；fatal/segfault/OOM 无法兜住。
2. **GOROOT 分发**：std 符号语义依赖用户机 GOROOT 可达（实测无 Go 则 hover/def 返回 null）。缓解：随插件打包所需 std 数据或显式配置 GOROOT 路径。
3. **跨平台 .so**：Linux/macOS(x86+arm)/Windows 各一份 + 签名公证。
4. **发版耦合**：改 Go 逻辑必须发新版 IDE 插件重启。

## 阶段
- [x] idea-plugin 接入 git，切 `feat/jni-inprocess` 分支并推送
- [x] 阶段 A：内嵌 Go 模块 + cgo 导出层，编译 `libgoxnative.so`，验证符号（commit 0b8fb1a）
- [x] 阶段 B：移植 19 类 + SnapshotReader.fromBytes + JniSemanticRpcClient + GxNativeBridge（全量 55 Kotlin 源编译通过）
- [x] 阶段 C：build.gradle 打包 .so（processResources 产出 native/<os>-<arch>/）、去 framework jar
- [x] 阶段 D 单测：JniBridgeTest 5/5 全绿（open/semanticTokens/hover 真实签名/symbols/panic 安全）
- [x] 阶段 D 上机：IDEA 2026.2 实测——Ctrl+B 跨 std 跳转 `fmt.Sprintf` → `/usr/local/go/src/fmt/print.go` 成功；语法高亮正常；`.so` 进程内加载无错误；无 gxserver 进程、无 framework jar
- [ ] 遗留 · hover tooltip：本沙箱 IDEA 2026.2 上 hover/Quick Documentation 浮层未显示。已排除后端（JniBridgeTest hover 返回真实签名）与坐标/PSI 树（Ctrl+B 用同一上下文成功）。反编译平台源码后修复了文档 EP 接线（commit 80c1122：完整限定名注册 + documentationTargets 复数方法 + 新增通用 targetProvider），但文档 EP 仍未被本环境平台触发。判定为 IDEA 文档框架对本自定义 FileViewProvider 原生树的集成限制，需在真实用户机进一步验证。

## JNI 上机验证证据

- 截图：`/workspace/gx-ide-test/evidence/jni_idea_21_ctrlb.png`、`jni_idea_37_final_ctrlb.png`——标题栏 `doc-6101.gx — /usr/local/go/src/fmt/print.go`，面包屑 `usr > local > go > src > fmt > print.go`
- 插件 jar：`native/linux-x86_64/libgoxnative.so` + JNI 桥 class 打包正确，IDEA 日志无 `UnsatisfiedLinkError`
- 语义链路：`JniSemanticRpcClient.hover/definitionCrossFile` → `GxNativeBridge.query` → `.so` → gox-core，Ctrl+B 验证走通
