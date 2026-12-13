// Package gx / flat.go —— 面向「Go 解析 + Kotlin PsiBuilder 建原生 PSI」PoC 的扁平 AST 导出。
//
// 与 BuildSnapshotBytes 的区别：
//   - BuildSnapshotBytes 产出 framework 的二进制 Snapshot（Header/NodeTable/StringTable），
//     供 SnapshotReader mmap + NativeAstBuilder 模拟 RemoteAstNode 建树——这正是要废弃的重壳。
//   - FlatParse 直接把 compiler.Parse 指针树（经 astcompat 投影）转成「源码序前序的扁平 NodeRecord 数组」，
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
	"unicode/utf8"

	"github.com/robertpanvip/gox-core/pkg/syntaxapi"
)

// FlatNode 是扁平 AST 的一条记录（紧凑下标索引，字段来自 compatNode）。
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

// FlatToken 是独立词法流里的一条 token（来自 syntaxapi.AllTokens，连续覆盖全文）。
//
// 与 FlatNode（语义结构）分离：语义叶子不连续覆盖全文，不能当 lexer token——
// 否则出现区间拉伸/吞并（PoC 已验证）。Tokens[] 作为 lexer 的唯一 token 源，
// Nodes[] 只负责 START/END 结构，二者按 UTF-16 偏移对齐。
type FlatToken struct {
	Index      int    `json:"index"`
	Kind       int    `json:"kind"`       // syntaxapi.Kind：0=Space 1=Newline 2=Ident ... 10=EOF
	KindName   string `json:"kindName"`   // "space"/"newline"/"ident"/... 供 Kotlin 兜底
	StartUtf16 int    `json:"startUtf16"` // UTF-16 code unit 半开区间
	EndUtf16   int    `json:"endUtf16"`
	StartByte  int    `json:"startByte"`
	EndByte    int    `json:"endByte"`
	Text       string `json:"text"`
}

// FlatResult 是一次扁平解析的完整结果。
type FlatResult struct {
	Source string      `json:"source"`
	Nodes  []FlatNode  `json:"nodes"`
	Tokens []FlatToken `json:"tokens"` // 独立连续词法流（不含 EOF）
	Count  int         `json:"count"`
}

// utf16OffAt 把 UTF-8 字节偏移转成 UTF-16 code unit 偏移。
func utf16OffAt(src string, byteOff int) int {
	if byteOff <= 0 {
		return 0
	}
	if byteOff > len(src) {
		byteOff = len(src)
	}
	units := 0
	for i := 0; i < byteOff; {
		r, size := utf8.DecodeRuneInString(src[i:])
		if r > 0xFFFF {
			units += 2
		} else {
			units++
		}
		i += size
	}
	return units
}

// flatTokens 从 syntaxapi 词法流产出连续覆盖全文的 FlatToken（跳过 EOF）。
func flatTokens(src string) []FlatToken {
	toks := syntaxapi.New(src).AllTokens()
	out := make([]FlatToken, 0, len(toks))
	idx := 0
	for _, t := range toks {
		if t.Kind == syntaxapi.EOF {
			continue
		}
		startByte := t.Pos.Offset
		endByte := startByte + len(t.Text)
		out = append(out, FlatToken{
			Index:      idx,
			Kind:       int(t.Kind),
			KindName:   t.Kind.String(),
			StartUtf16: utf16OffAt(src, startByte),
			EndUtf16:   utf16OffAt(src, endByte),
			StartByte:  startByte,
			EndByte:    endByte,
			Text:       t.Text,
		})
		idx++
	}
	return out
}

// FlatParse 把源码解析成源码序前序的扁平节点数组。
//
// 关键步骤（与 BuildSnapshotBytes 完全同一套不变量，保证 PsiBuilder token 单调）：
//  1. parseCompat(src)：compiler.Parse 指针树 → 源码序前序扁平 compatAST（astcompat.go）。
//     compatAST 的索引已是源码序前序、Parent/Children 均为紧凑索引，无需二次重排；
//  2. 覆盖型 childless 锚点（起点落在前一叶子区间内）降级为非叶子（由 START/END 承载）；
//  3. 直接从 compatNode.Fields 生成 parent/firstChild/nextSibling。
func FlatParse(src string) (*FlatResult, error) {
	toks := flatTokens(src)
	ast := parseCompat(src)
	if ast == nil || ast.Size() == 0 {
		return &FlatResult{Source: src, Nodes: []FlatNode{}, Tokens: toks}, nil
	}

	nodes := make([]FlatNode, 0, ast.Size())
	prevLeafEnd := -1
	for i := range ast.Nodes {
		n := &ast.Nodes[i]
		leaf := false
		if len(n.Children) == 0 {
			// 仅当不与前一叶子区间重叠时才标为叶子 token（覆盖型锚点降级为复合节点）。
			// 与 snapshot.go BUG-5 同因：零长度哨兵叶（[N,N)）若标为 leaf，
			// PsiBuilder 不物化空 token → PSI 比节点表少 1，破坏一一对应。降级为复合节点。
			if n.Start >= prevLeafEnd && n.End > n.Start {
				leaf = true
				prevLeafEnd = n.End
			}
		}

		parent := n.Parent
		firstChild, nextSibling := -1, -1
		if len(n.Children) > 0 {
			firstChild = n.Children[0]
		}
		// nextSibling：在父的 Children 列表里找当前索引的后继。
		if n.Parent >= 0 && n.Parent < len(ast.Nodes) {
			pn := &ast.Nodes[n.Parent]
			for k, ci := range pn.Children {
				if ci == i && k+1 < len(pn.Children) {
					nextSibling = pn.Children[k+1]
					break
				}
			}
		}

		nodes = append(nodes, FlatNode{
			Index:       i,
			Kind:        uint16(n.Kind),
			KindName:    n.Kind.String(),
			Name:        n.Name,
			NodeID:      n.ID,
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
	return &FlatResult{Source: src, Nodes: nodes, Tokens: toks, Count: len(nodes)}, nil
}
