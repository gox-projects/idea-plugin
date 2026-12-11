package io.gox.idea.framework

import com.intellij.lang.LanguageAnnotators
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import dev.remotepsi.nativeast.RemoteLang
import dev.remotepsi.psi.RemoteDiagnosticAnnotator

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
        // 多个 project 相继打开时本 activity 会再次执行；幂等避免重复注册。
        val already = LanguageAnnotators.INSTANCE.allForLanguage(RemoteLang.INSTANCE)
            .any { it is RemoteDiagnosticAnnotator }
        if (!already) {
            LanguageAnnotators.INSTANCE.addExplicitExtension(RemoteLang.INSTANCE, RemoteDiagnosticAnnotator())
        }
    }
}
