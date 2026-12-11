# GoX IntelliJ Plugin

GoX（`.gx`）语言的 IntelliJ 插件。语言语义由 [`gox-core`](https://github.com/robertpanvip/gox-core)
统一核心提供，通过 **JNI 进程内集成**（内嵌 `libgoxnative`），用 `ParserDefinition +
PsiBuilder` 构建 IntelliJ 原生 PSI。**不依赖任何外部语言服务器或辅助进程。**

> `gox-core` 仓里的 `gox-lsp`（`cmd/gox-lsp`、`internal/lsp`、`pkg/goxlsp`）是给 **VSCode**
> 用的 LSP 前端，与本插件无关、不受本插件影响。IDEA 与 VSCode 两个前端共用同一份 `gox-core`
> 语义（含诊断、补全、导航），保证行为同源。

## 能力

| 能力 | 实现路径 |
| --- | --- |
| 词法语法高亮 | `GoxSyntaxHighlighter` + `GoxLexer`（原生） |
| 实时诊断（报错波浪线） | JNI `diagnostics` → gxcore `Diagnostics` 门面 → `RemoteDiagnosticAnnotator` |
| 跳转定义 / 查找引用 / 重命名 | 原生 PSI + JNI 精确语义边（`RemotePSI` providers） |
| 代码补全 / Hover / 签名提示 / 语义高亮 | JNI 语义查询 + `RemotePSI` providers |

> 插件不包含语言语义实现——诊断/补全/导航全部来自 `gox-core`，经 JNI 直调，与 `gox` CLI /
> Web Playground / VSCode LSP 同源。

## 兼容性

- **IntelliJ IDEA Ultimate 2026.2 及以上**（build 262.8665+）。
  - 插件由 JDK 25 编译（class 文件版本 69），需 IDE 自带 JBR 25 运行时；2026.1+ 起自带 JBR 25，**2025.x（JBR 21）无法加载**。
  - 升级 IDE 无需改动测试框架写法：`testFramework(TestFrameworkType.Platform)` 在 2026.2 / 2026.3 一致适用。
- **无需任何第三方插件**，也无需安装/配置 gox-lsp。
- 内嵌原生库按平台打包（`native/<os>-<arch>/libgoxnative.<ext>`）；当前预置 Linux x86_64，
  其他平台在该平台运行 `native/build.sh` 生成并放入对应目录。

## 安装

### 从磁盘安装

到 [Releases](https://github.com/gox-projects/idea-plugin/releases) 下载最新的 `gox-idea-plugin-*.zip`，
然后在 IntelliJ IDEA 中 `Settings` → `Plugins` → 齿轮图标 → `Install Plugin from Disk...` 选择该 zip，重启即可。

### 从源码构建

```bash
./gradlew buildPlugin
# 产物在 build/distributions/gox-idea-plugin-<version>.zip
# 指定版本：./gradlew buildPlugin -PreleaseVersion=0.2.0
# 构建会自动运行 native/build.sh 重编内嵌 .so（需 JDK 的 jni.h、gcc）。
```

### 发布 Release

推送 `v*` tag（如 `git tag v0.2.0 && git push origin v0.2.0`）会触发
[`.github/workflows/release.yml`](.github/workflows/release.yml)：跑测试 → 构建插件 →
发布到 [GitHub Releases](https://github.com/gox-projects/idea-plugin/releases)。

### 自动化测试

```bash
./gradlew test
```

覆盖：扩展点接线（含"IDEA 侧不得外接 gox-lsp"的反向断言）、JNI 端到端语义
（open/snapshot/语义 token/hover/symbols/**诊断**）以及原生 PSI PoC。

## 项目结构

```
native/                              # JNI 导出层（Go）
├── build.sh                         # 编译 c-shared libgoxnative.so
├── go/
│   ├── cmd/goxnative/bridge_jni.go  # JNI query(op,...) 分派（含 diagnostics）
│   └── gx/service.go                # 语义服务：调用 gxcore 门面（Diagnostics/Completion/...）
src/main/kotlin/io/gox/idea/
├── lang/                            # 文件类型/语言/词法高亮
├── framework/GxFileViewProviderFactory.kt  # 打开 .gx：JNI open → 建原生 PSI
├── nativebridge/GxNativeBridge.kt   # JNI 桥（含 diagnostics DTO）
└── nativepsi/GxFlatPlan.kt          # 扁平 Nodes/Tokens → PsiBuilder 事件
src/main/java/dev/remotepsi/
├── semantic/JniSemanticRpcClient.java  # SemanticRpcClient 的 JNI 实现（diagnose 走 JNI）
└── psi/RemoteDiagnosticAnnotator.java  # 实时诊断报红 annotator
src/main/resources/META-INF/plugin.xml  # 扩展点注册（无 LSP 依赖）
```

## 架构

```
.gx 文件 ──(FileViewProviderFactory)──> JNI open ──> gx-core (gxcore.Parse/Query/Diagnostics)
                                              │
                                              ├──> Snapshot 字节 ──> PsiBuilder ──> 原生 PSI 树
                                              └──> JNI query ──> RemotePSI providers
                                                                  ├─ 诊断 Annotator
                                                                  ├─ 跳转/引用/重命名
                                                                  └─ 补全/Hover/签名/语义高亮
```

VSCode 侧另走 `gox-core` 的 `gox-lsp`（stdio JSON-RPC），与本插件并行、互不干扰。
