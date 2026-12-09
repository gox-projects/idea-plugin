# framework 桥梁产物

`remote-psi-runtime.jar` 是 [remote-psi-framework](https://github.com/robertpanvip/remote-psi-framework)
`intellij-adapter` 的编译产物，提供 `.gx` 走 byId PSI + 语义 RPC 所需的全部类：

- `dev.remotepsi.nativeast.NativeAstBuilder` —— Snapshot → 原生 PSI 树（轨 B）
- `dev.remotepsi.psi.ByidTreeService` / `RemotePsiContext` / `NativeFileViewProvider` —— byId 绑定与语义上下文
- `dev.remotepsi.semantic.TcpSemanticRpcClient` —— 连 gxserver 的 JSON-line RPC 客户端

GX 语言语义本身**不在这个 jar 里**：它在 `gox-core/pkg/gxcore`（经 `gxserver` 进程消费）。
本插件只通过此 jar 消费 framework 的桥梁能力（docs/24 §2.2）。

## 重新生成

在 remote-psi-framework 仓、已备好 IDEA 2026.2 SDK / JDK21 / Kotlin 编译器的环境里：

```bash
cd remote-psi/intellij-adapter
OUT_MAIN=<out/main> ./build_main_kotlin.sh
jar cf <idea-plugin>/lib/remote-psi-runtime.jar -C <out/main> .
```

wire 契约由 `gxserver` 与 `TcpSemanticRpcClient` 双向锁定；升级 framework jar 时须同步
确认 `runtime-go/cmd/gxserver` 的 `TestClientWireContract` 仍绿。
