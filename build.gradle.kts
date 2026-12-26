plugins {
    id("java")
    id("org.jetbrains.kotlin.jvm") version "2.3.0"
    // 2026.2 平台的模块描述需要插件 >=2.18；2.18.1 起 testFramework 写法无需迁移。
    id("org.jetbrains.intellij.platform") version "2.18.1"
}

group = "io.gox"
// 版本来源优先级：-PreleaseVersion=<tag>（CI 打 v* tag 时注入）> 默认版本。
// 这样发版只需打 tag，不必每次改源码；本地构建仍可 ./gradlew buildPlugin 走默认值。
// CI 的工作流会 grep defaultVersion 读取手动触发时的默认版本，改名需同步 release.yml。
val defaultVersion = "0.1.0"
version = (findProperty("releaseVersion") as String?) ?: defaultVersion

// 本地构建开关：-PlocalPlatform=<IDE 安装目录> 直接用本机已装 IDE 当平台，
// 跳过从 JetBrains 仓库下载 ~1GB 的 Ultimate 发行版。CI 不传该属性，走在线下载。
// 注意：平台 2026.x 的 jar 由 Java 25（class 69）/ Kotlin 2.4 元数据编译，
// 因此 toolchain 必须是 JDK 25、Kotlin 编译器 ≥2.3（见 plugins 块），否则 javac 读不了平台类。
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
    jvmToolchain(25)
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
    sourceCompatibility = JavaVersion.VERSION_25
    targetCompatibility = JavaVersion.VERSION_25
}

dependencies {
    intellijPlatform {
        if (localPlatform != null) {
            local(localPlatform)
        } else {
            // 官方内置 LSP API（com.intellij.modules.lsp）仅随商业 IDE 提供。
            // 用它替代 LSP4IJ，彻底去掉第三方插件依赖；最低 2025.2.1 才带该模块。
            // 对齐 2026.2（build 262+）；TestFrameworkType.Platform 写法跨 2026.2/2026.3 不变。
            intellijIdeaUltimate("2026.2")
        }
        if (localPlatform == null) {
            // CI 完整平台带测试框架；本地 WebStorm 只有运行时，解析 testFramework
            // 会因缺少模块描述而失败——本地跑纯 JUnit 测试不需要它。
            testFramework(org.jetbrains.intellij.platform.gradle.TestFrameworkType.Platform)
        }
        // 拼写检查 API 与 2026.2 的 inspection 具体实现（GrazieSpellCheckingInspection，
        // 带 processComments/processLiterals/processCode 开关）都来自 Grazie 插件——
        // 它传递依赖 intellij.spellchecker 平台模块，一个声明两条都拿到。
        bundledPlugin("tanvd.grazi")
    }
    // JNI 进程内集成：framework 的 dev.remotepsi.* 源码已移植进本仓（src/main），
    // 语义由 native/libgoxnative.so 提供。不再依赖 remote-psi-runtime.jar / gxserver 跨进程。
    // Gson 由 IDEA 平台提供（com.google.gson），无需显式依赖。

    // kotlin.test 断言（assertEquals/assertNull 等）
    testImplementation(kotlin("test"))
    testImplementation("junit:junit:4.13.2")
}

// 构建 .so：gox-core 语义层编成 c-shared，打包进插件资源 /native/<os>-<arch>/。
// 跨平台时在目标机跑 native/build.sh 产出对应平台 .so。
fun nativeOs() = System.getProperty("os.name").lowercase().let {
    when { it.contains("win") -> "win"; it.contains("mac") || it.contains("darwin") -> "mac"; else -> "linux" }
}
fun nativeArch() = when (System.getProperty("os.arch").lowercase()) {
    "aarch64", "arm64" -> "arm64"; else -> "x86_64"
}
fun nativeExt() = when (nativeOs()) { "win" -> "dll"; "mac" -> "dylib"; else -> "so" }

val generatedNative = layout.buildDirectory.dir("generated/native-resources")
val nativeRel = "native/${nativeOs()}-${nativeArch()}/libgoxnative.${nativeExt()}"

val buildNative = tasks.register<Exec>("buildNative") {
    workingDir = layout.projectDirectory.dir("native").asFile
    // Windows 上 gradle spawn 的 "bash" 可能解析到 WSL 的 bash.exe（未装发行版会失败），
    // 用 GOX_BASH 显式指向 MSYS2 的 bash；linux/mac 走默认 bash。
    commandLine(System.getenv("GOX_BASH") ?: "bash", "build.sh", generatedNative.get().asFile.path + "/$nativeRel")
    doFirst { generatedNative.get().asFile.resolve("native/${nativeOs()}-${nativeArch()}").mkdirs() }
    inputs.dir(layout.projectDirectory.dir("native/go"))
    outputs.dir(generatedNative)
}

sourceSets.main {
    resources.srcDir(generatedNative)
}

tasks.named("processResources") {
    dependsOn(buildNative)
}

tasks.test {
    useJUnit()
    // 无头 CI 环境没有 X11；IDEA 平台测试需显式 headless，否则 AWT 初始化失败
    systemProperty("java.awt.headless", "true")
    // 原生 PSI 平台测试需要 .so 绝对路径；由命令行 -Dgx.poc.native.so=... 透传给测试 JVM。
    // 未指定时不设置，避免影响不依赖 JNI 的其余测试。
    val pocSo = System.getProperty("gx.poc.native.so")
    if (pocSo != null) {
        systemProperty("gx.poc.native.so", pocSo)
    } else {
        // GxNativePsiPocTest 需要命令行传入可加载的 .so 绝对路径（本地 PoC 验收用）。
        // CI 打包时不传该参数，跳过此测试，避免它阻塞出包；其余测试照常运行。
        exclude("**/GxNativePsiPocTest.class")
    }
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
            // 构建平台对齐 2026.2（build 262.8665+）。产物由 JDK 25 编译（class 69），
            // 需 JBR 25 运行时（2026.1+ 自带）；2025.x 是 JBR 21，加载会抛
            // UnsupportedClassVersionError。故最低版本从 252.25557 提升到 262.8665。
            sinceBuild = "262.8665"
            untilBuild = provider { null }
        }
    }
    buildSearchableOptions = false
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
}
