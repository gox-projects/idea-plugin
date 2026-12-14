package io.gox.idea.framework

import com.intellij.lang.LanguageAnnotators
import com.intellij.lang.findUsages.LanguageFindUsages
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import dev.remotepsi.nativeast.RemoteLang
import dev.remotepsi.psi.RemoteDiagnosticAnnotator
import dev.remotepsi.psi.RemoteFindUsagesProvider

/**
 * 运行期注册 GoX 诊断 Annotator 到原生树语言。
 *
 * 为什么不在 plugin.xml 用 <annotator language="RemotePSI">：
 * RemotePSI 语言由 [RemoteLang.INSTANCE] 首次访问时懒创建（RemoteLanguage.getInstance），
 * 插件描述符加载期该语言实例尚不存在，按 language 字符串注册的扩展点无法解析、annotator
 * 永不实例化（与 hover 的 documentationProvider 失效同源，见报告 §7.7）。
 * 这里在 PSI 活动启动后拿到真实语言单例，显式注册，确保原生树文件触发诊断。
 */
class GxAnnotatorRegistrar : ProjectActivity {
    override suspend fun execute(project: Project) {
        com.intellij.openapi.diagnostic.Logger.getInstance("io.gox.RegistrarProbe").info(
            "execute START project=${project.name}")
        // 多个 project 相继打开时本 activity 会再次执行；幂等避免重复注册。
        val already = LanguageAnnotators.INSTANCE.allForLanguage(RemoteLang.INSTANCE)
            .any { it is RemoteDiagnosticAnnotator }
        if (!already) {
            LanguageAnnotators.INSTANCE.addExplicitExtension(RemoteLang.INSTANCE, RemoteDiagnosticAnnotator())
        }
        // 同因修复：lang.findUsagesProvider 在 plugin.xml 用 language="RemotePSI"
        // 静态注册，RemotePSI 是懒创建语言，描述符加载期无法按字符串解析 → provider
        // 从不实例化 → Alt+F7 报 "Cannot search for usages from this location"。
        // 这里在拿到真实语言单例后显式注册，确保 Find Usages 生效。
        val fuRegistered = LanguageFindUsages.INSTANCE.allForLanguage(RemoteLang.INSTANCE)
            .any { it is RemoteFindUsagesProvider }
        if (!fuRegistered) {
            LanguageFindUsages.INSTANCE.addExplicitExtension(RemoteLang.INSTANCE, RemoteFindUsagesProvider())
        }
        // Rename 独立入口：plugin.xml 的 <actions> 静态注册在本环境未被 IDEA 识别
        // （新增 action 描述符元素不生效），改为运行期注册。GxRenameAction 从 editor caret
        // 直接取元素、弹框、调 JNI rename 应用 TextEdit，绕开 2026.2 标准 Rename 的
        // findTargetElement 前置链（原生 RemotePSI 树在该链上拿不到元素）。
        val actionId = "io.gox.renameSymbol"
        val am = com.intellij.openapi.actionSystem.ActionManager.getInstance()
        if (am.getAction(actionId) == null) {
            am.registerAction(actionId, dev.remotepsi.psi.GxRenameAction())
            com.intellij.openapi.diagnostic.Logger.getInstance("io.gox.RegistrarProbe").info(
                "GxRenameAction registered at runtime")
        }

        com.intellij.openapi.diagnostic.Logger.getInstance("io.gox.RegistrarProbe").info(
            "execute DONE fuRegistered=$fuRegistered fuNow=" +
            LanguageFindUsages.INSTANCE.allForLanguage(RemoteLang.INSTANCE).size)
    }
}
