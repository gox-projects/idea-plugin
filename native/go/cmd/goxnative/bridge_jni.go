// JNI 导出层：直接暴露给 JVM（System.load libgoxnative.so）。
//
// 设计：C ABI（bridge.go）给 C 宿主回归用；JNI 入口给 IDEA 插件用。
// 两者共用同一个进程级 service 单例。JNI 用通用 query(op,...) 覆盖全部语义查询，
// 只保留 open（返回 Snapshot byte[]）一个专用入口——最小化 C↔Java 边界。
//
// 每个 JNI 函数 defer recover()（PoC 教训：panic 跨 cgo 边界会 SIGABRT 整个 JVM）。
// JNI 返回值用 NewStringUTF/NewByteArray 构造，由 JVM GC 管理，无需手动 free。
package main

/*
#cgo CFLAGS: -I${SRCDIR}/../../.jni/include -I${SRCDIR}/../../.jni/include/linux
#include <stdlib.h>
#include <jni.h>

static const char* gx_jstr_c(JNIEnv* e, jstring s) {
    if (s == NULL) return NULL;
    return (*e)->GetStringUTFChars(e, s, NULL);
}
static void gx_release_jstr(JNIEnv* e, jstring s, const char* c) {
    if (s != NULL && c != NULL) (*e)->ReleaseStringUTFChars(e, s, c);
}
static jstring gx_c_jstr(JNIEnv* e, const char* s) {
    if (s == NULL) return NULL;
    return (*e)->NewStringUTF(e, s);
}
static jstring gx_null_jstr(void) { return NULL; }
static jbyteArray gx_null_jarray(void) { return NULL; }
static jbyteArray gx_bytes_jarray(JNIEnv* e, const void* p, int n) {
    if (p == NULL || n <= 0) return NULL;
    jbyteArray a = (*e)->NewByteArray(e, n);
    if (a != NULL) (*e)->SetByteArrayRegion(e, a, 0, n, (const jbyte*)p);
    return a;
}
*/
import "C"

import (
	"encoding/json"
	"unsafe"

	"remote-psi/runtime-go/gx"
	"remote-psi/runtime-go/semantic"
)

// symbolOut 是 semantic.Symbol 的小写 tag 镜像，供 Java Gson 驼峰映射。
type symbolOut struct {
	Name       string `json:"name"`
	Kind       int    `json:"kind"`
	Role       int    `json:"role"`
	StartUtf16 uint32 `json:"startUtf16"`
	EndUtf16   uint32 `json:"endUtf16"`
}

func jstrGo(e *C.JNIEnv, s C.jstring) string {
	if unsafe.Pointer(s) == nil {
		return ""
	}
	c := C.gx_jstr_c(e, s)
	if c == nil {
		return ""
	}
	defer C.gx_release_jstr(e, s, c)
	return C.GoString(c)
}

//export Java_io_gox_idea_nativebridge_GxNativeBridge_nativeInit
func Java_io_gox_idea_nativebridge_GxNativeBridge_nativeInit(env *C.JNIEnv, cls C.jclass) {
	defer func() { _ = recover() }()
	_ = service
}

//export Java_io_gox_idea_nativebridge_GxNativeBridge_open
func Java_io_gox_idea_nativebridge_GxNativeBridge_open(env *C.JNIEnv, cls C.jclass,
	uri C.jstring, src C.jstring, version C.jlong, snapshotID C.jlong, documentID C.jlong) C.jbyteArray {
	defer func() { _ = recover() }()
	data, err := service.OpenInMemory(jstrGo(env, uri), jstrGo(env, src),
		uint64(version), uint64(snapshotID), uint64(documentID))
	if err != nil || len(data) == 0 {
		return C.gx_null_jarray()
	}
	return C.gx_bytes_jarray(env, unsafe.Pointer(&data[0]), C.int(len(data)))
}

// parseFlatJNI 是原生 PSI PoC 的入口：直接把源码解析成扁平 NodeRecord 数组 JSON，
// 不经 Snapshot 文件格式/mmap。Kotlin 侧用 PsiBuilder 消费它构建 GoX 原生 PSI。
//
//export Java_io_gox_idea_nativepsi_GxFlatNative_parseFlatJni
func Java_io_gox_idea_nativepsi_GxFlatNative_parseFlatJni(env *C.JNIEnv, cls C.jclass, src C.jstring) C.jstring {
	defer func() { _ = recover() }()
	res, err := gx.FlatParse(jstrGo(env, src))
	if err != nil {
		return C.gx_null_jstr()
	}
	return jsonOrNilJNI(env, res)
}

//export Java_io_gox_idea_nativebridge_GxNativeBridge_query
func Java_io_gox_idea_nativebridge_GxNativeBridge_query(env *C.JNIEnv, cls C.jclass,
	op C.jstring, uri C.jstring, line C.jint, byteCol C.jint, nodeID C.jlong, extra C.jstring) C.jstring {
	defer func() { _ = recover() }()
	opS := jstrGo(env, op)
	u := jstrGo(env, uri)
	ln, bc := int(line), int(byteCol)
	nid := uint64(nodeID)
	x := jstrGo(env, extra)

	var out interface{}
	var err error
	switch opS {
	case "resolve":
		out, err = service.ResolveNodeID(u, nid)
	case "findUsages":
		out, err = service.FindUsagesNodeID(u, nid)
	case "rename":
		out, err = service.RenameNodeID(u, nid, x)
	case "hover":
		out, err = service.Hover(u, ln, bc)
	case "hoverNode":
		out, err = service.HoverNodeID(u, nid)
	case "definition":
		out, err = service.Definition(u, ln, bc)
	case "references":
		out, err = service.References(u, ln, bc)
	case "semanticTokens":
		out, err = service.SemanticTokens(u)
	case "symbols":
		// semantic.Symbol 的 JSON 字段是大写（无 json tag）；转成小写 tag 的 DTO
		// 以匹配 Java 侧 Gson 的驼峰字段名。
		var syms []semantic.Symbol
		syms, err = service.Symbols(u)
		if err == nil {
			conv := make([]symbolOut, 0, len(syms))
			for _, s := range syms {
				conv = append(conv, symbolOut{
					Name: s.Name, Kind: s.Kind, Role: s.Role,
					StartUtf16: s.StartUtf16, EndUtf16: s.EndUtf16,
				})
			}
			out = conv
		}
	case "completion":
		out, err = service.CompletionAt(u, ln, bc)
	case "definitionCrossFile":
		out, err = service.DefinitionCrossFile(u, ln, bc)
	case "diagnostics":
		// 实时诊断：走 gxcore 门面（与 goxlsp 同源），返回行/UTF-16 列区间供 IDE 报红。
		out, err = service.Diagnostics(u)
	case "format":
		// 格式化 .gx 全文：extra 携带编辑器当前文档源码（非 open 快照），
		// 走 gxcore.Format（JSX 重排 + Go 片段缩进/空白规范化，与 VSCode LSP / CLI 同源）。
		out, err = service.Format(x)
	case "formatGo":
		// 格式化纯 .go 全文：走 gxcore.FormatGo（标准 gofmt 语义）。
		out, err = service.FormatGo(x)
	default:
		return C.gx_null_jstr()
	}
	if err != nil {
		return C.gx_null_jstr()
	}
	return jsonOrNilJNI(env, out)
}

func jsonOrNilJNI(env *C.JNIEnv, v interface{}) C.jstring {
	if v == nil {
		return C.gx_null_jstr()
	}
	b, err := json.Marshal(v)
	if err != nil {
		return C.gx_null_jstr()
	}
	return C.gx_c_jstr(env, cString(string(b)))
}

//export Java_io_gox_idea_nativebridge_GxNativeBridge_closeAll
func Java_io_gox_idea_nativebridge_GxNativeBridge_closeAll(env *C.JNIEnv, cls C.jclass) {
	defer func() { _ = recover() }()
	service = gx.NewInMemoryService()
}
