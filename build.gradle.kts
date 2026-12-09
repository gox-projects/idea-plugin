plugins {
    id("java")
    id("org.jetbrains.kotlin.jvm") version "2.3.0"
    id("org.jetbrains.intellij.platform") version "2.10.5"
}

group = "io.gox"
// 版本来源优先级：-PreleaseVersion=<tag>（CI 打 v* tag 时注入）> 默认版本。
// 这样发版只需打 tag，不必每次改源码；本地构建仍可 ./gradlew buildPlugin 走默认值。
// CI 的工作流会 grep defaultVersion 读取手动触发时的默认版本，改名需同步 release.yml。
val defaultVersion = "0.1.0"
version = (findProperty("releaseVersion") as String?) ?: defaultVersion

// 本地构建开关：-PlocalPlatform=<IDE 安装目录> 直接用本机已装 IDE 当平台，
// 跳过从 JetBrains 仓库下载 ~1GB 的 Ultimate 发行版。CI 不传该属性，走在线下载。
// 注意：平台 2026.x 的 jar 由 Kotlin 2.4 元数据编译，Kotlin 编译器须 ≥2.3（见 plugins 块）。
val localPlatform = providers.gradleProperty("localPlatform").orNull

repositories {
    // 腾讯镜像加速 mavenCentral（Kotlin 插件依赖等）
    maven { url = uri("https://mirrors.tencent.com/nexus/repository/maven-public/") }
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

kotlin {
    jvmToolchain(21)
}

// 本地用 WebStorm 运行时当平台时没有 testFramework 依赖，平台级测试
// （GoxRegistrationTest : BasePlatformTestCase）无法编译。验收套件里的纯 JUnit
// 用例覆盖了同样的接线断言（GoxExtensionPointSpecTest），CI 仍跑全量平台测试。
sourceSets {
    test {
        kotlin {
            if (localPlatform != null) {
                exclude("io/gox/idea/GoxRegistrationTest.kt")
            }
        }
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

dependencies {
    intellijPlatform {
        if (localPlatform != null) {
            local(localPlatform)
        } else {
            // 官方内置 LSP API（com.intellij.modules.lsp）仅随商业 IDE 提供。
            // 用它替代 LSP4IJ，彻底去掉第三方插件依赖；最低 2025.2.1 才带该模块。
            intellijIdeaUltimate("2025.2.1")
        }
        if (localPlatform == null) {
            // CI 完整平台带测试框架；本地 WebStorm 只有运行时，解析 testFramework
            // 会因缺少模块描述而失败——本地跑纯 JUnit 测试不需要它。
            testFramework(org.jetbrains.intellij.platform.gradle.TestFrameworkType.Platform)
        }
    }
    // framework 桥梁产物（dev.remotepsi.*）：byId PSI 管线 + TcpSemanticRpcClient。
    // 由 remote-psi-framework 仓编译打包；.gx 语言语义全在 gox-core/gxserver，
    // 本插件只通过这个 jar 消费 framework 的 byId/RPC 能力（docs/24 §2.2）。
    implementation(files("lib/remote-psi-runtime.jar"))

    // kotlin.test 断言（assertEquals/assertNull 等）
    testImplementation(kotlin("test"))
    testImplementation("junit:junit:4.13.2")
}

tasks.test {
    useJUnit()
    // 无头 CI 环境没有 X11；IDEA 平台测试需显式 headless，否则 AWT 初始化失败
    systemProperty("java.awt.headless", "true")
}

intellijPlatform {
    pluginConfiguration {
        id = "io.gox.idea"
        name = "GoX Language Support"
        version = project.version.toString()
        // description 在 plugin.xml 中以富文本定义，这里不覆盖
        // changeNotes 跟随 version，发版无需改源码；详细变更写在 GitHub Release notes。
        changeNotes = """
            <ul>
              <li>${project.version}: See GitHub Releases for full changelog.</li>
            </ul>
        """.trimIndent()
        ideaVersion {
            // 官方 LSP 模块（com.intellij.modules.lsp）要求 2025.2.1+（build 252.25557）
            sinceBuild = "252.25557"
            untilBuild = provider { null }
        }
    }
    buildSearchableOptions = false
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
}
