# GoX IntelliJ Plugin

GoX（`.gx`）语言的 IntelliJ 插件。基于 **IntelliJ 平台内置 LSP API**（`com.intellij.modules.lsp`）接入 [`gox-lsp`](https://github.com/gox-projects/core)，为 `.gx` 文件提供 IDE 编辑体验，无需任何第三方 LSP 插件。

## 能力

语言服务器 `gox-lsp` 已实现的能力，插件通过 LSP 自动获得：

| 能力 | LSP 方法 |
| --- | --- |
| 实时诊断（报错波浪线） | `textDocument/publishDiagnostics` |
| 代码补全 | `textDocument/completion` + `completionItem/resolve` |
| 跳转定义 / 类型定义 / 实现 / 查找引用 | `definition` / `typeDefinition` / `implementation` / `references` |
| Hover 文档 | `textDocument/hover` |
| 签名提示 | `textDocument/signatureHelp` |
| Inlay Hints | `textDocument/inlayHints` |
| 重命名 / 格式化 / Organize Imports | `rename` / `formatting` / `codeAction` |
| 文档符号 / 工作区符号 | `documentSymbol` / `workspace/symbol` |

> 插件本身不包含语言语义实现——所有诊断、补全、导航都来自 `gox-lsp`，与 `gox` CLI / Web Playground 同源。插件只负责把 `.gx` 文件映射到语言服务器。

## 兼容性

- **IntelliJ IDEA Ultimate 2026.2 及以上**（build 262.8665+）。
  - 插件由 JDK 25 编译（class 文件版本 69），需 IDE 自带 JBR 25 运行时；2026.1+ 起自带 JBR 25，**2025.x（JBR 21）无法加载**。
  - 升级 IDE 无需改动测试框架写法：`testFramework(TestFrameworkType.Platform)` 在 2026.2 / 2026.3 一致适用。
- 使用平台内置的 `com.intellij.modules.lsp`，**无需安装 LSP4IJ 等任何第三方插件**。
- 不使用 Community 版：官方 LSP 模块仅随商业 IDE 提供。

## 安装

### 从磁盘安装

到 [Releases](https://github.com/gox-projects/idea-plugin/releases) 下载最新的 `gox-idea-plugin-*.zip`，
然后在 IntelliJ IDEA 中 `Settings` → `Plugins` → 齿轮图标 → `Install Plugin from Disk...` 选择该 zip，重启即可。
**无需预先安装任何 LSP 插件。**

### 从源码构建
```bash
./gradlew buildPlugin
# 产物在 build/distributions/gox-idea-plugin-<version>.zip
# 指定版本：./gradlew buildPlugin -PreleaseVersion=0.2.0
```

### 发布 Release

推送 `v*` tag（如 `git tag v0.2.0 && git push origin v0.2.0`）会触发
[`.github/workflows/release.yml`](.github/workflows/release.yml)：跑测试 → 构建插件 →
发布到 [GitHub Releases](https://github.com/gox-projects/idea-plugin/releases)，
产物为 `gox-idea-plugin-<version>.zip` + `checksums.txt`。版本号取自 tag（去掉 `v`），
注入 `-PreleaseVersion`，无需手改 `build.gradle.kts`。

也可在 Actions 页面手动触发 workflow（`workflow_dispatch`）：可留空用源码默认版本，
或指定版本号；产物会发布到对应 `v<version>` Release。

> `build.gradle.kts` 的 `defaultVersion` 是本地默认版本；CI 用 tag 覆盖。改默认版本时
> 无需同步 workflow（手动触发留空时 workflow 会 grep 该字段）。


### 自动化测试
```bash
./gradlew test       # 客户端接线测试（见下）
```
覆盖：`.gx` 文件类型/语言注册、官方 LSP 模块的 optional 依赖与 `serverSupportProvider`
接线校验，以及 gox-lsp 可执行文件发现的全部路径（显式配置/PATH/常见位置/
无效路径回退/不可执行文件/找不到）。

> 语言服务器本身的能力测试（诊断/补全/跳转/Hover/签名/rename 的真实进程往返）在
> `gox-core` 仓：一条命令 `make lsp-test` 跑完全部单元测试 + 10 项端到端断言。
> 建议改动任一仓后都跑一遍，问题在测试里暴露而不是装到 IDE 里才发现。

## 配置 gox-lsp

插件需要 `gox-lsp` 可执行文件。构建方式（在 `gox-core` 仓）：

```bash
make build            # 生成 cmd/gox-lsp
go build -o gox-lsp ./cmd/gox-lsp
```

解析顺序（找到即停）：

1. `Settings | Languages & Frameworks | GoX` 中显式配置的路径；
2. `PATH` 中的 `gox-lsp`；
3. 常见安装位置：`~/.gox/bin/gox-lsp`、`~/.local/bin/gox-lsp`、`/usr/local/bin/gox-lsp`。

如果没找到，诊断等功能不会工作；可在 IDE 底部 `Language Services` 状态栏组件查看服务器状态与日志。

## 项目结构

```
src/main/kotlin/io/gox/idea/
├── lang/
│   ├── GoxLanguage.kt          # GoX 语言标识
│   └── GoxFileType.kt          # .gx 文件类型
└── lsp/
    ├── GoxLspServerSupportProvider.kt  # 官方 LSP 接入：按 .gx 启动 gox-lsp
    ├── GoxExecutableResolver.kt        # 解析 gox-lsp 可执行文件路径
    ├── GoxSettings.kt                  # 持久化设置
    └── GoxSettingsConfigurable.kt      # 设置页
src/main/resources/META-INF/
├── plugin.xml  # 文件类型/设置 + 官方 LSP 模块 optional 依赖
└── lsp.xml     # serverSupportProvider 扩展点（仅带 LSP 模块时加载）
```

## 架构

```
.gx 文件 ──(serverSupportProvider)──> IntelliJ 内置 LSP 客户端 ──(stdio JSON-RPC)──> gox-lsp ──> GX compiler / typecheck
                                          │
                                          └──> IntelliJ API：诊断 Annotator、补全、导航、Hover、InlayHints …
```

`gox-lsp` 是 `gox-core` 仓里的独立 LSP server（`cmd/gox-lsp`），协议实现在 `internal/lsp`，对外会话 API 在 `pkg/goxlsp`。语义与 `gox build` / `gox check` / Web Playground 完全同源。
