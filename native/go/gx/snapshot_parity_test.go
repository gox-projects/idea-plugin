package gx

import (
	"os"
	"path/filepath"
	"testing"

	"remote-psi/runtime-go/snapshot"
)

func decodeSnapshot(data []byte) (*snapshot.SnapshotHeader, []snapshot.NodeRecord) {
	h, err := snapshot.DecodeHeader(data)
	if err != nil {
		panic(err)
	}
	recs := make([]snapshot.NodeRecord, 0, h.NodeTableCount)
	for i := uint64(0); i < h.NodeTableCount; i++ {
		off := h.NodeTableOffset + i*uint64(snapshot.NodeRecordSize)
		r, err := snapshot.DecodeNode(data[off : off+uint64(snapshot.NodeRecordSize)])
		if err != nil {
			panic(err)
		}
		recs = append(recs, *r)
	}
	return h, recs
}

// psiNodeCount 模拟 Kotlin SnapshotTreeBuilder.toCompact + EventDrivenPsiParser 建树：
//   - FLAG_LEAF(1) 节点 → 一条 ADV 事件 → PsiBuilder 物化 1 个叶子 ASTNode；
//     但【零长度】叶子 advanceLexer 不物化节点（BUG-5），此处不计。
//   - 复合节点 → START/END 事件 → mark().done() 物化 1 个复合 ASTNode。
// 前序从 root 沿 firstChild/nextSibling 遍历，统计物化的 ASTNode 数。
func psiNodeCount(recs []snapshot.NodeRecord, root uint64) int {
	const flagLeaf = uint32(1)
	count := 0
	seen := make([]bool, len(recs))
	var walk func(uint64)
	walk = func(idx uint64) {
		if idx == ^uint64(0) || idx >= uint64(len(recs)) || seen[idx] {
			return
		}
		seen[idx] = true
		r := recs[idx]
		if r.Flags&flagLeaf != 0 {
			// 零长度叶子不会被 PsiBuilder.advanceLexer 物化。
			if r.EndUTF16 > r.StartUTF16 {
				count++
			}
		} else {
			count++ // 复合节点（含零长度降级而来的空复合）由 mark/done 物化
		}
		walk(r.FirstChildIndex)
		walk(r.NextSiblingIndex)
	}
	walk(root)
	return count
}

// TestSnapshotPsiNodeCountParity 锁死 BUG-5：Snapshot 节点表必须与 Kotlin PsiBuilder
// 实际建出的 PSI 节点数严格相等，否则 RealPsiByIdExecutor 抛 mismatch，原生树降级，
// 补全/跳转/hover 全部失效。compiler.Parse 末尾的零长度哨兵叶必须降级为复合节点。
func TestSnapshotPsiNodeCountParity(t *testing.T) {
	files := []string{
		"astcompat-complete.gx", // 末尾 r. 场景（补全回归）
		"astcompat-regression.gx",
		"fieldfn.gx",
		"deep-typing.gx",
	}
	base := "/workspace/gx-ide-test/gui-project/"
	checked := 0
	for _, name := range files {
		srcB, err := os.ReadFile(filepath.Join(base, name))
		if err != nil {
			t.Logf("skip %s: %v", name, err)
			continue
		}
		data, err := BuildSnapshotBytes(string(srcB), 1, 1, 1)
		if err != nil {
			t.Errorf("%s: BuildSnapshotBytes: %v", name, err)
			continue
		}
		h, recs := decodeSnapshot(data)
		psi := psiNodeCount(recs, h.RootNodeIndex)
		if int(h.NodeTableCount) != psi {
			t.Errorf("%s: Snapshot/PSI node count mismatch: snapshot=%d psi=%d",
				name, h.NodeTableCount, psi)
		} else {
			t.Logf("%s: parity OK snapshot=%d psi=%d", name, h.NodeTableCount, psi)
		}
		checked++
	}
	if checked == 0 {
		t.Skip("no fixture files available")
	}
}
