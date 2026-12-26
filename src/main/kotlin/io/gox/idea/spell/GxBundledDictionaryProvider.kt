package io.gox.idea.spell

import com.intellij.spellchecker.BundledDictionaryProvider

/**
 * GX 捆绑词典（对齐 intellij-rust 的 RsBundledDictionaryProvider）：
 *
 * 标识符拼写检查开启后，语言专属词（fmt / println / gxui 等）不是英文词典词，
 * 必须由捆绑词典兜底，否则全是持续误报。intellij-rust 的回归测试正是这样
 * 防护（"do not highlight word from rust bundled dictionary"）。
 *
 * 路径相对本类的包目录（平台按 provider 类的 package 解析）：io/gox/idea/spell/gx.dic。
 */
class GxBundledDictionaryProvider : BundledDictionaryProvider {
    override fun getBundledDictionaries(): Array<String> = arrayOf("gx.dic")
}
