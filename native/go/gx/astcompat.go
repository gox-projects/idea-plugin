// Package gx / astcompat.go —— 结构 AST 兼容适配层。
//
// 背景：gox-core 在 bc1b396 把结构 AST 从 gxcore 内部实现整体迁移到 pkg/compiler：
//   - gxcore.Parse / gxcore.AST / gxcore.Node / AST.NodeByID 全部删除；
//   - 权威结构树改为 compiler.Parse(src) *compiler.Node（指针树）；
//   - gxcore 退化为纯语义 facade（Analyze/Query/Diagnostics/Format/Workspace）。
//
// 插件侧（flat.go / snapshot.go / semantic.go / service.go / native_open.go）过去
// 直接消费 gxcore 的「扁平数组 + 整数下标」AST。本文件把 compiler.Node 指针树
// 投影成同构的扁平结构（compatAST / compatNode），让这些消费方几乎零改动：
//
//   - 字段语义对齐旧 gxcore.Node：ID / Kind / Name / Start / End / StartUTF16 /
//     EndUTF16 / Parent(int 索引) / Children([]int) / Named / IsDeclaration。
//   - NodeKind 数值继续用旧 gxcore.NodeKind 表（Kotlin Snapshot TypeID / PSI
//     身份依赖其稳定性；GxNativeElementTypes 按 kindName 字符串池化）。
//   - NodeID 采用新版语义：标识符叶字节偏移 + 1（与 gxcore.Query/Analyze 一致），
//     保证 semantic.Table 的 nodeId 与 query.HoverByID 等 by-id 查询自洽。
//
// 本适配是纯投影：不改 compiler 树、不改 Kotlin 契约、不改任何语义边。
package gx

import (
	"sort"

	"github.com/robertpanvip/gox-core/pkg/compiler"
)

// compatKind 是兼容层的节点类别数值。数值沿用旧 gxcore.NodeKind（iota+1 起），
// 保证 framework Snapshot TypeID / PSI 身份与历史一致。
type compatKind uint16

const (
	ckFile compatKind = iota + 1
	ckPackageClause
	ckImportList
	ckImportSpec
	ckPubModifier
	ckFunctionDecl
	ckMethodDecl
	ckReceiver
	ckSignature
	ckParameterList
	ckParameter
	ckResultList
	ckTypeSpec
	ckTypeDecl
	ckEnumDecl
	ckEnumMember
	ckStructType
	ckInterfaceType
	ckFieldDecl
	ckBlock
	ckVarDecl
	ckConstDecl
	ckSignalDecl
	ckLetDecl
	ckAssignment
	ckShortVarDecl
	ckCallExpr
	ckIdentExpr
	ckSelectorExpr
	ckLambdaExpr
	ckTemplateExpr
	ckInterpolation
	ckJSXElement
	ckJSXAttribute
	ckJSXText
	ckJSXFor
	ckIfStmt
	ckForStmt
	ckTypeGuard
	ckErrorProp
	ckUnionType
	ckExpr
	ckLiteral
	ckOperator
	ckComment
	ckErrorElement
)

var compatKindNames = map[compatKind]string{
	ckFile: "FILE", ckPackageClause: "PACKAGE_CLAUSE", ckImportList: "IMPORT_LIST",
	ckImportSpec: "IMPORT_SPEC", ckPubModifier: "PUB_MODIFIER",
	ckFunctionDecl: "FUNCTION_DECL", ckMethodDecl: "METHOD_DECL", ckReceiver: "RECEIVER",
	ckSignature: "SIGNATURE", ckParameterList: "PARAMETER_LIST", ckParameter: "PARAMETER",
	ckResultList: "RESULT_LIST", ckTypeSpec: "TYPE_SPEC", ckTypeDecl: "TYPE_DECL",
	ckEnumDecl: "ENUM_DECL", ckEnumMember: "ENUM_MEMBER", ckStructType: "STRUCT_TYPE",
	ckInterfaceType: "INTERFACE_TYPE", ckFieldDecl: "FIELD_DECL", ckBlock: "BLOCK",
	ckVarDecl: "VAR_DECL", ckConstDecl: "CONST_DECL", ckSignalDecl: "SIGNAL_DECL",
	ckLetDecl: "LET_DECL", ckAssignment: "ASSIGNMENT", ckShortVarDecl: "SHORT_VAR_DECL",
	ckCallExpr: "CALL_EXPR", ckIdentExpr: "IDENT_EXPR", ckSelectorExpr: "SELECTOR_EXPR",
	ckLambdaExpr: "LAMBDA_EXPR", ckTemplateExpr: "TEMPLATE_EXPR",
	ckInterpolation: "INTERPOLATION", ckJSXElement: "JSX_ELEMENT",
	ckJSXAttribute: "JSX_ATTRIBUTE", ckJSXText: "JSX_TEXT", ckJSXFor: "JSX_FOR",
	ckIfStmt: "IF_STATEMENT", ckForStmt: "FOR_STATEMENT", ckTypeGuard: "TYPE_GUARD",
	ckErrorProp: "ERROR_PROP_EXPR", ckUnionType: "UNION_TYPE", ckExpr: "EXPR",
	ckLiteral: "LITERAL", ckOperator: "OPERATOR", ckComment: "COMMENT",
	ckErrorElement: "ERROR_ELEMENT",
}

func (k compatKind) String() string {
	if s, ok := compatKindNames[k]; ok {
		return s
	}
	return "NODE_" + compatKindString(uint16(k))
}

// compatKindString 是 strconv.Itoa 的轻量替代（避免额外 import）。
func compatKindString(n uint16) string {
	if n == 0 {
		return "0"
	}
	var b [8]byte
	i := len(b)
	for n > 0 {
		i--
		b[i] = byte('0' + n%10)
		n /= 10
	}
	return string(b[i:])
}

// compatNode 是扁平结构节点（对齐旧 gxcore.Node 的消费字段）。
type compatNode struct {
	ID            uint64
	Kind          compatKind
	Name          string
	Start         int // UTF-8 字节偏移（半开）
	End           int
	StartUTF16    int
	EndUTF16      int
	Parent        int // 父紧凑索引，-1 为根
	Children      []int
	Named         bool
	IsDeclaration bool
}

// compatAST 是扁平存储的层级树（Nodes[0] 恒为根）。
type compatAST struct {
	Nodes []compatNode
	Src   string
	byID  map[uint64]int
}

func (a *compatAST) Size() int { return len(a.Nodes) }

func (a *compatAST) NodeByID(id uint64) *compatNode {
	if a == nil {
		return nil
	}
	i, ok := a.byID[id]
	if !ok {
		return nil
	}
	return &a.Nodes[i]
}

// mapCompilerKind 把 compiler.NodeKind 映射到兼容层的旧 gxcore.NodeKind 数值。
// 映射目标是「保持稳定、语义尽量贴近」，Kotlin 侧不依赖具体数值做判断，
// 只要同类别同数值、跨会话稳定即可。
func mapCompilerKind(k compiler.NodeKind, n *compiler.Node) compatKind {
	switch k {
	case compiler.NFile:
		return ckFile
	case compiler.NPackage:
		return ckPackageClause
	case compiler.NImport:
		return ckImportSpec
	case compiler.NFunc:
		if n != nil && n.View != nil {
			if fv, ok := n.View.(*compiler.FuncView); ok && fv.Recv != nil {
				return ckMethodDecl
			}
		}
		return ckFunctionDecl
	case compiler.NVar:
		if n != nil && n.IsSig {
			return ckSignalDecl
		}
		if n != nil && n.IsLet {
			return ckLetDecl
		}
		return ckVarDecl
	case compiler.NConst:
		return ckConstDecl
	case compiler.NType:
		return ckTypeDecl
	case compiler.NField:
		return ckFieldDecl
	case compiler.NMethod:
		return ckMethodDecl
	case compiler.NBlock:
		return ckBlock
	case compiler.NAssign:
		return ckAssignment
	case compiler.NCall:
		return ckCallExpr
	case compiler.NSelector:
		return ckSelectorExpr
	case compiler.NLambda, compiler.NFuncLit:
		return ckLambdaExpr
	case compiler.NUnion:
		return ckUnionType
	case compiler.NIf:
		return ckIfStmt
	case compiler.NFor:
		return ckForStmt
	case compiler.NTypeGuard:
		return ckTypeGuard
	case compiler.NQuestion:
		return ckErrorProp
	case compiler.NEnum:
		return ckEnumDecl
	case compiler.NEnumMember:
		return ckEnumMember
	case compiler.NTrivia: // trivia 叶含空白/换行/注释
		// 注释 trivia 单列，空白/换行归 NOTE；Kotlin 词法层本就按文本处理，
		// 这里只求稳定：注释 trivia 用 ckComment，其余也归 ckComment（同池即可）。
		return ckComment
	case compiler.NIdent:
		return ckIdentExpr
	case compiler.NLit: // 含字符串/模板/rune/数字字面量
		return ckLiteral
	case compiler.NPunct, compiler.NKeyword:
		return ckOperator
	case compiler.NReturn, compiler.NCompositeLit, compiler.NCompositeType,
		compiler.NSliceType, compiler.NPtrType, compiler.NChanType, compiler.NArrayType,
		compiler.NStructType, compiler.NInterfaceType, compiler.NFuncType,
		compiler.NResultList, compiler.NTypeParams, compiler.NBinary, compiler.NUnary,
		compiler.NParen, compiler.NIndex, compiler.NSliceExpr, compiler.NTypeAssert,
		compiler.NSwitch, compiler.NCase, compiler.NSelect, compiler.NDefer, compiler.NGo,
		compiler.NLabel, compiler.NBranch, compiler.NEmptyStmt, compiler.NExprStmt,
		compiler.NForHeader, compiler.NDestructure, compiler.NJsx:
		return ckExpr
	default:
		return ckExpr
	}
}

// parseCompat 把 compiler.Parse 的指针树投影成扁平 compatAST（源码序前序）。
//
// 投影步骤：
//  1. DFS 收集所有节点，分配紧凑索引（前序，且子节点按源码偏移排序，保证 PsiBuilder 单调）；
//  2. 建立 *compiler.Node → 索引 的映射，回填 Parent / Children；
//  3. 位置用 Node.Start()/End() 取字节区间，UTF-16 用 utf16OffAt 换算；
//  4. NodeID = 标识符叶字节偏移 + 1（与 gxcore 新版一致）；非标识符叶复用其字节偏移+1，
//     同一偏移的多个节点共享 ID——语义查询只锚定标识符叶，故不影响 resolve/hover。
func parseCompat(src string) *compatAST {
	root := compiler.Parse(src)
	if root == nil {
		return &compatAST{Nodes: []compatNode{}, Src: src, byID: map[uint64]int{}}
	}

	// ① 收集节点指针，按「子树最小叶子字节偏移」递归排序，得到源码序前序。
	var collect func(*compiler.Node)
	all := make([]*compiler.Node, 0, 64)
	collect = func(n *compiler.Node) {
		if n == nil {
			return
		}
		all = append(all, n)
		for _, c := range n.Children {
			collect(c)
		}
	}
	collect(root)

	// minLeaf[n] = 子树内最小叶子字节偏移（用于子节点排序，保证前序单调）。
	idxOf := make(map[*compiler.Node]int, len(all))
	for i, n := range all {
		idxOf[n] = i
	}
	minLeaf := make([]int, len(all))
	for i := len(all) - 1; i >= 0; i-- {
		n := all[i]
		if len(n.Children) == 0 {
			minLeaf[i] = n.Tok.Pos.Offset
			continue
		}
		m := int(^uint(0) >> 1)
		for _, c := range n.Children {
			if ci, ok := idxOf[c]; ok && minLeaf[ci] < m {
				m = minLeaf[ci]
			}
		}
		minLeaf[i] = m
	}

	// ② 前序遍历（子节点按 minLeaf 升序），分配紧凑索引。
	//    同时记录 parentOf（以遍历者为准）——compiler 的部分叶（如 pub 关键字、
	//    紧跟的空 trivia）Parent 指针可能为 nil，但其确在父的 Children 里；
	//    用遍历路径得到的父索引作为权威，避免这些节点成为孤儿。
	order := make([]*compiler.Node, 0, len(all))
	seen := make([]bool, len(all))
	parentOf := make(map[*compiler.Node]*compiler.Node, len(all))
	var walk func(int, *compiler.Node)
	walk = func(i int, parent *compiler.Node) {
		if i < 0 || i >= len(all) || seen[i] {
			return
		}
		seen[i] = true
		n := all[i]
		order = append(order, n)
		parentOf[n] = parent
		kids := append([]*compiler.Node(nil), n.Children...)
		sort.SliceStable(kids, func(a, b int) bool {
			ia, ja := idxOf[kids[a]], idxOf[kids[b]]
			if minLeaf[ia] != minLeaf[ja] {
				return minLeaf[ia] < minLeaf[ja]
			}
			return ia < ja
		})
		for _, c := range kids {
			walk(idxOf[c], n)
		}
	}
	walk(idxOf[root], nil)
	// 游离节点兜底（防御）。
	for i, n := range all {
		if !seen[i] {
			order = append(order, n)
			parentOf[n] = nil
		}
	}

	// ③ 紧凑索引映射（编译器树节点 → 前序紧凑下标）。
	compactOf := make(map[*compiler.Node]int, len(order))
	for ci, n := range order {
		compactOf[n] = ci
	}

	nodes := make([]compatNode, 0, len(order))
	byID := make(map[uint64]int, len(order))
	// nodeId 分配（两类互不冲突）：
	//   - 语义锚点（有 Bind 的标识符叶）：字节偏移 + 1 —— 与 gxcore.Analyze 的
	//     Symbol.NodeID 完全一致，IDE 才能按 nodeId 把语义结果定位到 PSI 元素。
	//   - 其余节点：高位段 base + 紧凑索引，保证 Snapshot 的 nodeId 全局唯一。
	const nonAnchorBase uint64 = 1 << 48
	for ci, n := range order {
		st := n.Start().Offset
		// End() 返回最右叶的 Tok.Pos（起点），半开终点 = 该叶起点 + 其文本字节长。
		en := n.End().Offset + len(rightmostLeafText(n))
		if en < st {
			en = st
		}
		kn := mapCompilerKind(n.Kind, n)
		var id uint64
		if n.Bind != nil && n.Kind == compiler.NIdent {
			id = uint64(st) + 1 // 语义锚点：与新版 gxcore NodeID 语义一致
		} else {
			id = nonAnchorBase + uint64(ci) // 非锚点：独立高位段，唯一且不冲突
		}
		parent := -1
		// 优先用遍历路径记录的父（compiler 部分叶的 Parent 指针缺失）。
		if p := parentOf[n]; p != nil {
			if pi, ok := compactOf[p]; ok {
				parent = pi
			}
		} else if n.Parent != nil {
			if pi, ok := compactOf[n.Parent]; ok {
				parent = pi
			}
		}
		children := make([]int, 0, len(n.Children))
		for _, c := range n.Children {
			if cidx, ok := compactOf[c]; ok {
				children = append(children, cidx)
			}
		}
		// Children 必须按紧凑索引升序：order 是前序（子树连续），紧凑索引即源码序。
		// nextSibling 链按此顺序串联，保证从根的 firstChild/nextSibling DFS 覆盖全部节点。
		sort.Ints(children)
		// Named/IsDeclaration：名字解析锚点（Bind!=nil）。声明名叶由 resolver 判别。
		named := n.Bind != nil
		isDecl := named && isCompatDeclLeaf(n, root)
		cn := compatNode{
			ID: id, Kind: kn, Name: n.Name,
			Start: st, End: en,
			StartUTF16: utf16OffAt(src, st), EndUTF16: utf16OffAt(src, en),
			Parent: parent, Children: children,
			Named: named, IsDeclaration: isDecl,
		}
		nodes = append(nodes, cn)
		if _, exists := byID[id]; !exists {
			byID[id] = ci
		}
	}
	return &compatAST{Nodes: nodes, Src: src, byID: byID}
}

// rightmostLeafText 返回节点子树最右叶的输出文本。
// compiler.Node.End() 给出最右叶的起点 Pos，需叠加其文本长度才是半开终点。
func rightmostLeafText(n *compiler.Node) string {
	if n == nil {
		return ""
	}
	if len(n.Children) == 0 {
		return n.Text()
	}
	return rightmostLeafText(n.Children[len(n.Children)-1])
}

// isCompatDeclLeaf 判断标识符叶是否为「声明名」（而非引用）。
// compiler 的 Binding.Decl 指向声明实体；声明名叶的 Bind.Decl 即自身。
// 这里用轻量启发：Identifier 且 Bind!=nil 且其文字与所属声明节点 Name 相同的最内层叶，
// 由调用方（语义侧）已有精确边为准，此处仅供 PSI 结构标记，保守判断即可。
func isCompatDeclLeaf(n *compiler.Node, root *compiler.Node) bool {
	if n == nil || n.Bind == nil || n.Kind != compiler.NIdent {
		return false
	}
	// 声明名叶：Bind.Decl 指向自身或同一声明实体，且父节点是声明族节点。
	d := n.Bind.Decl
	if d == nil {
		return false
	}
	return d == n || (d.Kind == compiler.NIdent && d.Name == n.Name && d.Tok.Pos.Offset == n.Tok.Pos.Offset)
}
