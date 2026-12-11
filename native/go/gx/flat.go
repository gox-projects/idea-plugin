// Package gx / flat.go —— 面向「Go 解析 + Kotlin PsiBuilder 建原生 PSI」PoC 的扁平 AST 导出。
//
// 与 BuildSnapshotBytes 的区别：
//   - BuildSnapshotBytes 产出 framework 的二进制 Snapshot（Header/NodeTable/StringTable），
//     供 SnapshotReader mmap + NativeAstBuilder 模拟 RemoteAstNode 建树——这正是要废弃的重壳。
//   - FlatParse 直接把 gxcore.Parse 的扁平 ast.Nodes 投影成「源码序前序的扁平 NodeRecord 数组」，
//     JSON 返回给 Kotlin；Kotlin 侧用 PsiBuilder 的 mark/advanceLexer/done 构建 IntelliJ 原生 AST，
//     语言为 GoX 真实语言（非虚拟 RemotePSI），生命周期交还 IntelliJ Document。
//
// 数据契约（对齐用户 NodeRecord 设想 + 复用 gxcore 已解决的难点）：
//   - kind:        NodeKind 数值（1=NFile …），Kotlin 按此映射到 GoX IElementType
//   - kindName:    "FUNCTION_DECL" 等可读名（Kotlin 兜底类型名）
//   - parent:      父紧凑下标，根为 -1
//   - firstChild / nextSibling: 紧凑下标，-1 表示无
//   - startUtf16 / endUtf16: UTF-16 code unit 半开区间（PsiBuilder 用）
//   - leaf:        是否叶子 token（PsiBuilder 的 advanceLexer 单元）
//   - named / declaration: 语义锚点标记（Kotlin 侧 PsiNamedElement/引用挂载用）
//   - nodeId:      gxcore 稳定身份，Kotlin 语义查询（resolve/rename）通过 JNI 回查用
//
// 复用 snapshot.go 的 sourcePreorder：它已解决「前序单调」「覆盖型锚点降级」两大 PsiBuilder 对齐难题。
package gx

import (
	gxcore "github.com/robertpanvip/gox-core/pkg/gxcore"
)

// FlatNode 是扁平 AST 的一条记录（紧凑下标索引，字段来自 gxcore.Node）。
type FlatNode struct {
	Index        int    `json:"index"`
	Kind         uint16 `json:"kind"`
	KindName     string `json:"kindName"`
	Name         string `json:"name,omitempty"`
	NodeID       uint64 `json:"nodeId,string"` // uint64 可能超 Java Long.MAX，JSON 用字符串承载
	Parent       int    `json:"parent"`
	FirstChild   int    `json:"firstChild"`
	NextSibling  int    `json:"nextSibling"`
	StartUtf16   int    `json:"startUtf16"`
	EndUtf16     int    `json:"endUtf16"`
	Leaf         bool   `json:"leaf"`
	Named        bool   `json:"named,omitempty"`
	Declaration  bool   `json:"declaration,omitempty"`
}

// FlatResult 是一次扁平解析的完整结果。
type FlatResult struct {
	Source string     `json:"source"`
	Nodes  []FlatNode `json:"nodes"`
	Count  int        `json:"count"`
}

// FlatParse 把源码解析成源码序前序的扁平节点数组。
//
// 关键步骤（与 BuildSnapshotBytes 完全同一套不变量，保证 PsiBuilder token 单调）：
//  1. sourcePreorder(ast)：根 DFS、子节点按子树最小叶子偏移排序 → 前序 == 源码序；
//  2. 覆盖型 childless 锚点（起点落在前一叶子区间内）降级为非叶子（由 START/END 承载）；
//  3. 紧凑下标重映射：原 ast 索引 → 前序紧凑下标，重建 parent/firstChild/nextSibling。
func FlatParse(src string) (*FlatResult, error) {
	ast := gxcore.Parse(src)
	if ast == nil || ast.Size() == 0 {
		return &FlatResult{Source: src, Nodes: []FlatNode{}}, nil
	}
	order := sourcePreorder(ast) // 原索引 -> 前序位置：order[compact] = original

	// original -> compact 反查表
	compactOf := make([]int, ast.Size())
	for compact, original := range order {
		compactOf[original] = compact
	}

	nodes := make([]FlatNode, 0, len(order))
	prevLeafEnd := -1
	for compact, original := range order {
		n := &ast.Nodes[original]
		leaf := false
		if len(n.Children) == 0 {
			// 仅当不与前一叶子区间重叠时才标为叶子 token（覆盖型锚点降级为复合节点）。
			if n.Start >= prevLeafEnd {
				leaf = true
				prevLeafEnd = n.End
			}
		}

		parent := -1
		if n.Parent >= 0 {
			if p, ok := safeCompact(compactOf, n.Parent); ok {
				parent = p
			}
		}
		firstChild, nextSibling := -1, -1
		if len(n.Children) > 0 {
			if c, ok := safeCompact(compactOf, n.Children[0]); ok {
				firstChild = c
			}
		}
		// nextSibling：在父的 Children 列表里找当前 original 的后继。
		if n.Parent >= 0 {
			pn := &ast.Nodes[n.Parent]
			for i, ci := range pn.Children {
				if ci == original && i+1 < len(pn.Children) {
					if s, ok := safeCompact(compactOf, pn.Children[i+1]); ok {
						nextSibling = s
					}
					break
				}
			}
		}

		nodes = append(nodes, FlatNode{
			Index:       compact,
			Kind:        uint16(n.Kind),
			KindName:    n.Kind.String(),
			Name:        n.Name,
			NodeID:      uint64(n.ID),
			Parent:      parent,
			FirstChild:  firstChild,
			NextSibling: nextSibling,
			StartUtf16:  n.StartUTF16,
			EndUtf16:    n.EndUTF16,
			Leaf:        leaf,
			Named:       n.Named,
			Declaration: n.IsDeclaration,
		})
	}
	return &FlatResult{Source: src, Nodes: nodes, Count: len(nodes)}, nil
}

func safeCompact(m []int, original int) (int, bool) {
	if original < 0 || original >= len(m) {
		return 0, false
	}
	return m[original], true
}
