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
)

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
		out, err = service.Symbols(u)
	case "completion":
		out, err = service.CompletionAt(u, ln, bc)
	case "definitionCrossFile":
		out, err = service.DefinitionCrossFile(u, ln, bc)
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
