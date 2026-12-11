#!/usr/bin/env bash
# 编译 gox-core 语义层为 c-shared .so（JNI 进程内集成用）。
#
# 产物：由第一个参数指定输出路径，默认 native/libgoxnative.so。
# 要求：Go 1.27.4 工具链（go.mod toolchain 指定）、CGO_ENABLED=1、gcc、JDK（提供 jni.h）。
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
GO_DIR="$HERE/go"
OUT="${1:-$HERE/libgoxnative.so}"

# --- 定位 JDK 并准备稳定的 JNI include 路径（bridge_jni.go 用相对 ${SRCDIR}/../../.jni）---
JNI_SRC=""
if [ -n "${JAVA_HOME:-}" ] && [ -f "$JAVA_HOME/include/jni.h" ]; then
  JNI_SRC="$JAVA_HOME"
fi
if [ -z "$JNI_SRC" ]; then
  # 从 java 命令反查 JAVA_HOME
  if command -v java >/dev/null 2>&1; then
    JAVABIN="$(readlink -f "$(command -v java)")"
    CANDIDATE="$(dirname "$(dirname "$JAVABIN")")"
    [ -f "$CANDIDATE/include/jni.h" ] && JNI_SRC="$CANDIDATE"
  fi
fi
if [ -z "$JNI_SRC" ]; then
  echo "build.sh: 找不到 JDK 的 jni.h，请设置 JAVA_HOME" >&2
  exit 1
fi
rm -rf "$GO_DIR/.jni"
mkdir -p "$GO_DIR/.jni"
ln -s "$JNI_SRC/include" "$GO_DIR/.jni/include"
echo "build.sh: JNI include = $JNI_SRC/include"

# Go 1.27.4：GOTOOLCHAIN=auto 让 go 自动拉取；env -u GOROOT 避免宿主 GOROOT
# 覆盖工具链自带 GOROOT（std 类型图 / runtime.GOROOT 依赖它）。
cd "$GO_DIR"
env -u GOROOT GOTOOLCHAIN=auto GOSUMDB=sum.golang.org CGO_ENABLED=1 \
    go build -buildmode=c-shared -o "$OUT" ./cmd/goxnative

echo "built: $OUT"
