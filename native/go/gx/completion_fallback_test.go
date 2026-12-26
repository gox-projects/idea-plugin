package gx

// CompletionAt 三级兜底的行为测试：
//  1) 用户包点号成员（Workspace.Completion 精确语义图）；
//  2) std 包限定符（gxcore.StdCompletion 类型层兜底）；
//  3) 标识符前缀/裸光标（符号表 + 关键字）。
// GOROOT 不可达时 std 用例跳过（零行为回归安全阀）。

import (
	"runtime"
	"testing"
)

func newCompletionTestService(t *testing.T, src string) *Service {
	t.Helper()
	s := NewService("")
	if _, err := s.OpenInMemory("file:///t.gx", src, 1, 1, 1); err != nil {
		t.Fatalf("open: %v", err)
	}
	return s
}

func hasCompletionName(items []CompletionOut, name string) bool {
	for _, it := range items {
		if it.Name == name {
			return true
		}
	}
	return false
}

// 用户包点号成员补全不回归：b.DoWork 仍由精确语义图给出。
// 语法形态对齐 src/test/testData/feature/completion/Completion.gx。
func TestCompletionAtUserMember(t *testing.T) {
	src := "package app\n\npub type Thing int\n\npub func (t Thing) DoWork() {}\n\nfunc run() {\n\tvar b Thing\n\tb.DoWork()\n}\n"
	s := newCompletionTestService(t, src)
	// 光标在 `b.DoWork` 的 DoWork 之后：line=8（0 基），byteCol=9（`\tb.DoWork`）
	items, err := s.CompletionAt("file:///t.gx", 8, 9)
	if err != nil {
		t.Fatal(err)
	}
	if !hasCompletionName(items, "DoWork") {
		t.Fatalf("user member completion should include DoWork, got %d items", len(items))
	}
}

// `fmt.`：std 包限定符走 gxcore.StdCompletion 兜底。
func TestCompletionAtStdPackageDot(t *testing.T) {
	if runtime.GOROOT() == "" {
		t.Skip("无 GOROOT")
	}
	src := "package main\n\nimport \"fmt\"\n\nfunc demo() {\n\tfmt.\n}\n"
	s := newCompletionTestService(t, src)
	items, err := s.CompletionAt("file:///t.gx", 5, 5)
	if err != nil {
		t.Fatal(err)
	}
	if !hasCompletionName(items, "Println") {
		t.Fatalf("fmt. completion should include Println, got %d items", len(items))
	}
	if !hasCompletionName(items, "println") {
		t.Fatal("fmt. completion should include GX lowercase println")
	}
}

// `fmt.P|`：已敲前缀仍可补全。
func TestCompletionAtStdTypedPrefix(t *testing.T) {
	if runtime.GOROOT() == "" {
		t.Skip("无 GOROOT")
	}
	src := "package main\n\nimport \"fmt\"\n\nfunc demo() {\n\tfmt.P\n}\n"
	s := newCompletionTestService(t, src)
	items, err := s.CompletionAt("file:///t.gx", 5, 6)
	if err != nil {
		t.Fatal(err)
	}
	if !hasCompletionName(items, "Println") {
		t.Fatalf("fmt.P completion should include Println, got %d items", len(items))
	}
}

// `Gre|`：非点号上下文回退符号表 + 关键字（前缀过滤由 IDE 完成）。
func TestCompletionAtIdentifierPrefixFallback(t *testing.T) {
	src := "pub func Greet() int { return 1 }\n\nfunc demo() {\n\tGre\n}\n"
	s := newCompletionTestService(t, src)
	items, err := s.CompletionAt("file:///t.gx", 3, 4)
	if err != nil {
		t.Fatal(err)
	}
	if !hasCompletionName(items, "Greet") {
		t.Fatalf("prefix fallback should include document symbol Greet, got %d items", len(items))
	}
	if !hasCompletionName(items, "func") {
		t.Fatal("prefix fallback should include keywords")
	}
	if len(items) == 0 {
		t.Fatal("prefix fallback should be non-empty")
	}
}

// 兜底路径不破坏已有语义：字符串切片去重无重复项。
func TestCompletionAtFallbackNoDuplicates(t *testing.T) {
	src := "pub func Greet() int { return 1 }\n\nfunc demo() {\n\tGreet()\n\tGre\n}\n"
	s := newCompletionTestService(t, src)
	items, err := s.CompletionAt("file:///t.gx", 4, 4)
	if err != nil {
		t.Fatal(err)
	}
	seen := map[string]int{}
	for _, it := range items {
		seen[it.Name]++
	}
	for name, n := range seen {
		if n > 1 {
			t.Fatalf("duplicate completion item %q appeared %d times", name, n)
		}
	}
}
