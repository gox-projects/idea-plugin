#!/usr/bin/env bash
# 编译 gox-core 语义层为 c-shared .so（JNI 进程内集成用）。
#
# 产物：native/libgoxnative.so + libgoxnative.h（均由 .gitignore 排除，构建时生成）。
# 要求：Go 1.27.4 工具链（go.mod toolchain 指定），CGO_ENABLED=1，本机有 gcc。
#
# 跨平台：在目标平台各跑一次本脚本，产出对应 .so 放入 native/lib/<os>-<arch>/。
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
GO_DIR="$HERE/go"
OUT="${1:-$HERE/libgoxnative.so}"

# 优先用 go.mod 声明的 toolchain；GOTOOLCHAIN=auto 让 go 自动拉取 1.27.4。
# env -u GOROOT：避免宿主 GOROOT 覆盖工具链自带 GOROOT（std 类型图依赖它）。
cd "$GO_DIR"
env -u GOROOT GOTOOLCHAIN=auto GOSUMDB=sum.golang.org CGO_ENABLED=1 \
    go build -buildmode=c-shared -o "$OUT" ./cmd/goxnative

echo "built: $OUT"
