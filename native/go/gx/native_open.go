package gx

// native_open.go —— 进程内（JNI/c-shared）专用的内存 Open。
//
// 与 OpenDocument 的区别：不写快照文件、不发布到 outDir。gx.Service 的全部
// 语义方法只依赖 docState.query/table/ast/text，snapshotPath 仅用于 OpenResult
// 展示，进程内不需要——故这里直接填充 docState 并返回 Snapshot 的 []byte，
// 由 JNI 层把字节交给 Java 侧 SnapshotReader.fromBytes 建原生 PSI 树。
//
// 零语义改动：解析/语义表/Query 全部复用 gxcore 与包内既有 helper。

import (
	"fmt"

	gxcore "github.com/robertpanvip/gox-core/pkg/gxcore"
)

// OpenInMemory 解析源码、构建 Snapshot 字节与语义状态，写入 s.docs，返回 Snapshot []byte。
// 单次调用线性安全；与 Service 其余方法共享同一把 RWMutex。
func (s *Service) OpenInMemory(uri, text string, version, snapshotID, documentID uint64, importPath ...string) ([]byte, error) {
	if uri == "" || snapshotID == 0 || documentID == 0 {
		return nil, fmt.Errorf("gx: uri/snapshotId/documentId required")
	}
	data, err := BuildSnapshotBytes(text, snapshotID, documentID, version)
	if err != nil {
		return nil, err
	}
	table, err := BuildSymbols(text, snapshotID, version)
	if err != nil {
		return nil, err
	}
	ast := gxcore.Parse(text)
	q := gxcore.NewQuery(text)

	ip := ""
	if len(importPath) > 0 {
		ip = importPath[0]
	}
	s.mu.Lock()
	s.docs[uri] = &docState{
		uri: uri, text: text, importPath: ip, version: version, snapshotID: snapshotID,
		documentID: documentID, query: q, table: table, ast: ast,
	}
	s.mu.Unlock()
	return data, nil
}

// NewInMemoryService 创建不依赖 outDir 的进程内 Service。
func NewInMemoryService() *Service {
	return &Service{docs: map[string]*docState{}}
}
