// 协议级 typeId 常量（硬切后扩展点使用的中立常量类）。
//
// 权威来源：idea-plugin/native/go/gx/astcompat.go 的 compatKind 枚举
//（沿用旧 gxcore.NodeKind，iota+1 起）——快照树 elementType 名为
// "TYPE_<compatKind>"，RemotePsiContext.typeIdOf() 可解析。
//
// 历史教训：本类曾按 runtime-go/tree/nodeid.go 的旧编号（FUNCTION=2/
// PARAM_LIST=3/BLOCK=5…）书写，与真实快照编号不符，导致 folding、
// structure view、find usages 分类的判定全部落空。IDE 行为类测试
//（GoxFeaturePlatformTest 的 folding/structure/docs 分节）是防回归的
// 关键护栏。
package dev.remotepsi.psi

object RemoteTypeIds {
    const val TYPE_FILE: Int = 1
    const val TYPE_PACKAGE_CLAUSE: Int = 2
    const val TYPE_IMPORT_LIST: Int = 3
    const val TYPE_IMPORT_SPEC: Int = 4
    const val TYPE_PUB_MODIFIER: Int = 5
    const val TYPE_FUNCTION: Int = 6
    const val TYPE_METHOD: Int = 7
    const val TYPE_RECEIVER: Int = 8
    const val TYPE_SIGNATURE: Int = 9
    const val TYPE_PARAM_LIST: Int = 10
    const val TYPE_PARAM: Int = 11
    const val TYPE_RESULT_LIST: Int = 12
    const val TYPE_TYPE_SPEC: Int = 13
    const val TYPE_TYPE_DECL: Int = 14
    const val TYPE_ENUM_DECL: Int = 15
    const val TYPE_ENUM_MEMBER: Int = 16
    const val TYPE_STRUCT: Int = 17
    const val TYPE_INTERFACE: Int = 18
    const val TYPE_FIELD: Int = 19
    const val TYPE_BLOCK: Int = 20
    const val TYPE_VAR_DECL: Int = 21
    const val TYPE_CONST_DECL: Int = 22
    const val TYPE_SIGNAL_DECL: Int = 23
    const val TYPE_LET_DECL: Int = 24
    const val TYPE_ASSIGNMENT: Int = 25
    const val TYPE_SHORT_VAR_DECL: Int = 26
    const val TYPE_CALL_EXPR: Int = 27
    const val TYPE_IDENTIFIER: Int = 28 // IDENT_EXPR：标识符引用/名字叶子
    const val TYPE_SELECTOR_EXPR: Int = 29
    const val TYPE_LAMBDA: Int = 30
    const val TYPE_TEMPLATE: Int = 31
    const val TYPE_INTERPOLATION: Int = 32
    const val TYPE_JSX_ELEMENT: Int = 33
    const val TYPE_JSX_ATTRIBUTE: Int = 34
    const val TYPE_JSX_TEXT: Int = 35
    const val TYPE_JSX_FOR: Int = 36
    const val TYPE_IF: Int = 37
    const val TYPE_FOR: Int = 38
    const val TYPE_TYPE_GUARD: Int = 39
    const val TYPE_ERROR_PROP: Int = 40
    const val TYPE_UNION: Int = 41
    const val TYPE_EXPR: Int = 42
    const val TYPE_LITERAL: Int = 43
    const val TYPE_OPERATOR: Int = 44
    const val TYPE_COMMENT: Int = 45
    const val TYPE_ERROR_ELEMENT: Int = 46
}
