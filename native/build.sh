#!/usr/bin/env bash
# 编译 gox-core 语义层为 c-shared 库（JNI 进程内集成用）。
#
# 产物：由第一个参数指定输出路径，默认 native/libgoxnative.so。
# 要求：Go 1.27.4 工具链（go.mod toolchain 指定）、CGO_ENABLED=1、gcc、JDK（提供 jni.h）。
#
# 依赖策略：每次编译前强制把 gox-core 同步到远端 main 最新提交（go get @main），
# 保证产物总是带最新的 core 语义。代价：go.mod/go.sum 会被更新到实际拉取的版本，
# 本地构建后工作区可能变脏——这是"每次最新"的预期结果，CI 中是临时 checkout 无影响。
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
GO_DIR="$HERE/go"
OUT="${1:-$HERE/libgoxnative.so}"

# --- 定位 JDK 并准备 JNI include（bridge_jni.go 用相对 ${SRCDIR}/../../.jni）---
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
# MSYS2/MINGW bash 下 JAVA_HOME 是 Windows 反斜杠路径（C:\...），cp/glob 不认，
# 用 cygpath 转成 /c/... POSIX 路径；linux/mac 无需转换。
if command -v cygpath >/dev/null 2>&1; then
  JNI_SRC="$(cygpath -u "$JNI_SRC")"
fi

# jni.h 依赖平台特定的 jni_md.h（include/linux|darwin|win32）。把通用头与
# 目标平台头拷到本地两个固定目录，bridge_jni.go 只需 -I include -I platform，
# 同一份源码即可在 linux/mac/win 三平台编译。
# 用 cp 而非 ln -s：Windows runner 上创建符号链接常需管理员权限，拷贝最稳。
GOOS_T="$(cd "$GO_DIR" && env -u GOROOT GOTOOLCHAIN=auto go env GOOS)"
case "$GOOS_T" in
  windows) MD_DIR=win32 ;;
  darwin)  MD_DIR=darwin ;;
  *)       MD_DIR=linux ;;
esac
if [ ! -d "$JNI_SRC/include/$MD_DIR" ]; then
  echo "build.sh: JDK 缺少 $JNI_SRC/include/$MD_DIR（目标 GOOS=$GOOS_T）" >&2
  exit 1
fi
rm -rf "$GO_DIR/.jni"
mkdir -p "$GO_DIR/.jni/include" "$GO_DIR/.jni/platform"
cp "$JNI_SRC/include"/*.h "$GO_DIR/.jni/include/"
cp "$JNI_SRC/include/$MD_DIR"/*.h "$GO_DIR/.jni/platform/"
echo "build.sh: JNI headers = $JNI_SRC/include (+ $MD_DIR), GOOS=$GOOS_T"

# Go 1.27.4：GOTOOLCHAIN=auto 让 go 自动拉取；env -u GOROOT 避免宿主 GOROOT
# 覆盖工具链自带 GOROOT（std 类型图 / runtime.GOROOT 依赖它）。
# 不显式设 GOSUMDB：继承调用环境（CI 默认 sum.golang.org 开启校验；本地若设 off
# 则沿用，避免 toolchain 模块校验策略冲突）。
cd "$GO_DIR"
GOENV=(env -u GOROOT GOTOOLCHAIN=auto)

# MSYS2/Cygwin bash 下 setup-go 设的 GOPATH/GOMODCACHE 常未透传到 exec 链，
# go get 会报 "neither GOMODCACHE nor GOPATH is set"。此处兜底：若 GOMODCACHE
# 未设，用 HOME 推导并（MSYS2 下）转成 Windows 路径喂给原生 go.exe。
if [ -z "${GOMODCACHE:-}" ] && [ -z "${GOPATH:-}" ]; then
  MODCACHE="$HOME/go/pkg/mod"
  if command -v cygpath >/dev/null 2>&1; then
    MODCACHE="$(cygpath -w "$MODCACHE")"
  fi
  GOENV+=(GOMODCACHE="$MODCACHE" GOPATH="$(dirname "$(dirname "$MODCACHE")")")
  echo "build.sh: GOMODCACHE fallback = $MODCACHE"
fi
# MSYS2 下 %LocalAppData% 未定义，go 无法确定 build cache 目录；显式给 GOCACHE。
if [ -z "${GOCACHE:-}" ]; then
  GOCACHE_DIR="$HOME/.cache/go-build"
  if command -v cygpath >/dev/null 2>&1; then
    GOCACHE_DIR="$(cygpath -w "$GOCACHE_DIR")"
  fi
  GOENV+=("GOCACHE=$GOCACHE_DIR")
  echo "build.sh: GOCACHE fallback = $GOCACHE_DIR"
fi

# 每次编译拉最新 gox-core：把 require 解析到远端 main 的最新提交。
# 强制 GOPROXY=direct 直连 GitHub：部分镜像（如 tencent go proxy）对分支引用
# 有缓存滞后，会把 @main 静默解析到旧提交，导致「每次最新」失效。
echo "build.sh: syncing gox-core to latest main ..."
"${GOENV[@]}" GOPROXY=direct go get github.com/robertpanvip/gox-core@main

"${GOENV[@]}" CGO_ENABLED=1 \
    go build -buildmode=c-shared -o "$OUT" ./cmd/goxnative

echo "built: $OUT"
