// Package main —— gox-core 语义层的 c-shared/JNI 导出桥。
//
// 把 remote-psi/runtime-go/gx.Service（内部统一消费 gox-core）编译进一个 .so，
// 通过 C ABI + JNI 暴露给 IDEA 插件进程内直调，取代 gxserver 跨进程 + TCP。
//
// 纪律（PoC 实测 SIGABRT 教训）：
//   每个导出函数必须 defer recover()——漏一个，Go panic 会 SIGABRT 整个 JVM。
//   fatal error（并发 map 写/栈溢出）/C 段错误/OOM 无法 recover，属已知残留风险。
package main

/*
#include <stdlib.h>
#include <stdint.h>
*/
import "C"

import (
	"encoding/json"
	"unsafe"

	"remote-psi/runtime-go/gx"
)

func main() {}

// service 进程级单例（gx.Service 自身 RWMutex 保护 docs；全局再无状态）。
var service = gx.NewInMemoryService()

// cString 把 Go 字符串复制成 C malloc 内存（调用方用 GxFree 释放）。
func cString(s string) *C.char {
	if s == "" {
		return nil
	}
	return C.CString(s)
}

// cBytes 把 []byte 复制成 C malloc 内存，返回指针；长度经 outLen 回传。
func cBytes(b []byte, outLen *C.int) *C.char {
	if len(b) == 0 {
		*outLen = 0
		return nil
	}
	*outLen = C.int(len(b))
	p := C.malloc(C.size_t(len(b)))
	copy(unsafe.Slice((*byte)(p), len(b)), b)
	return (*C.char)(p)
}

// jsonOrNil 把任意值 marshal 成 JSON；nil/err 返回空指针。
func jsonOrNil(v interface{}) *C.char {
	if v == nil {
		return nil
	}
	b, err := json.Marshal(v)
	if err != nil {
		return nil
	}
	return cString(string(b))
}

//export GxInit
func GxInit() {
	defer func() { _ = recover() }()
	_ = service
}

//export GxOpen
func GxOpen(uri *C.char, src *C.char, version C.uint64_t, snapshotID C.uint64_t, documentID C.uint64_t, outLen *C.int) *C.char {
	defer func() { _ = recover() }()
	data, err := service.OpenInMemory(C.GoString(uri), C.GoString(src), uint64(version), uint64(snapshotID), uint64(documentID))
	if err != nil {
		*outLen = 0
		return nil
	}
	return cBytes(data, outLen)
}

//export GxResolve
func GxResolve(uri *C.char, nodeID C.uint64_t) *C.char {
	defer func() { _ = recover() }()
	d, err := service.ResolveNodeID(C.GoString(uri), uint64(nodeID))
	if err != nil {
		return nil
	}
	return jsonOrNil(d)
}

//export GxFindUsages
func GxFindUsages(uri *C.char, nodeID C.uint64_t) *C.char {
	defer func() { _ = recover() }()
	ids, err := service.FindUsagesNodeID(C.GoString(uri), uint64(nodeID))
	if err != nil {
		return nil
	}
	return jsonOrNil(ids)
}

//export GxRename
func GxRename(uri *C.char, nodeID C.uint64_t, newName *C.char) *C.char {
	defer func() { _ = recover() }()
	edits, err := service.RenameNodeID(C.GoString(uri), uint64(nodeID), C.GoString(newName))
	if err != nil {
		return nil
	}
	return jsonOrNil(edits)
}

//export GxHover
func GxHover(uri *C.char, line C.int, byteCol C.int) *C.char {
	defer func() { _ = recover() }()
	h, err := service.Hover(C.GoString(uri), int(line), int(byteCol))
	if err != nil {
		return nil
	}
	return jsonOrNil(h)
}

//export GxHoverNode
func GxHoverNode(uri *C.char, nodeID C.uint64_t) *C.char {
	defer func() { _ = recover() }()
	h, err := service.HoverNodeID(C.GoString(uri), uint64(nodeID))
	if err != nil {
		return nil
	}
	return jsonOrNil(h)
}

//export GxDefinition
func GxDefinition(uri *C.char, line C.int, byteCol C.int) *C.char {
	defer func() { _ = recover() }()
	d, err := service.Definition(C.GoString(uri), int(line), int(byteCol))
	if err != nil {
		return nil
	}
	return jsonOrNil(d)
}

//export GxReferences
func GxReferences(uri *C.char, line C.int, byteCol C.int) *C.char {
	defer func() { _ = recover() }()
	refs, err := service.References(C.GoString(uri), int(line), int(byteCol))
	if err != nil {
		return nil
	}
	return jsonOrNil(refs)
}

//export GxSemanticTokens
func GxSemanticTokens(uri *C.char) *C.char {
	defer func() { _ = recover() }()
	toks, err := service.SemanticTokens(C.GoString(uri))
	if err != nil {
		return nil
	}
	return jsonOrNil(toks)
}

//export GxSymbols
func GxSymbols(uri *C.char) *C.char {
	defer func() { _ = recover() }()
	syms, err := service.Symbols(C.GoString(uri))
	if err != nil {
		return nil
	}
	return jsonOrNil(syms)
}

//export GxCompletion
func GxCompletion(uri *C.char, line C.int, byteCol C.int) *C.char {
	defer func() { _ = recover() }()
	items, err := service.CompletionAt(C.GoString(uri), int(line), int(byteCol))
	if err != nil {
		return nil
	}
	return jsonOrNil(items)
}

//export GxDiagnostics
func GxDiagnostics(uri *C.char) *C.char {
	defer func() { _ = recover() }()
	diags, err := service.Diagnostics(C.GoString(uri))
	if err != nil {
		return nil
	}
	return jsonOrNil(diags)
}

//export GxDefinitionCrossFile
func GxDefinitionCrossFile(uri *C.char, line C.int, byteCol C.int) *C.char {
	defer func() { _ = recover() }()
	d, err := service.DefinitionCrossFile(C.GoString(uri), int(line), int(byteCol))
	if err != nil {
		return nil
	}
	return jsonOrNil(d)
}

//export GxCloseAll
func GxCloseAll() {
	defer func() { _ = recover() }()
	service = gx.NewInMemoryService()
}

//export GxFree
func GxFree(p unsafe.Pointer) {
	defer func() { _ = recover() }()
	if p != nil {
		C.free(p)
	}
}
