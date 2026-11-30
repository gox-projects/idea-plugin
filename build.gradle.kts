plugins {
    id("java")
    id("org.jetbrains.kotlin.jvm") version "2.1.20"
    id("org.jetbrains.intellij.platform") version "2.2.1"
}

group = "io.gox"
version = "0.1.0"

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

kotlin {
    jvmToolchain(21)
}

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

dependencies {
    intellijPlatform {
        // 目标 IDE：只支持 2025.1+，用最低版本编译保证向上兼容
        intellijIdeaCommunity("2025.1")
        // LSP 客户端框架，诊断/补全/跳转/Hover 由它映射到 IntelliJ API
        plugin("com.redhat.devtools.lsp4ij:0.30.1")
        testFramework(org.jetbrains.intellij.platform.gradle.TestFrameworkType.Platform)
    }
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
        changeNotes = """
            <ul>
              <li>0.1.0: Initial release — LSP-based diagnostics, completion, navigation and hover for .gx files.</li>
            </ul>
        """.trimIndent()
        ideaVersion {
            sinceBuild = "251"
            untilBuild = provider { null }
        }
    }
    buildSearchableOptions = false
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
}
