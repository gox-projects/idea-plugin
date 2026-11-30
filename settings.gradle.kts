pluginManagement {
    repositories {
        // 腾讯镜像代理 Gradle Plugin Portal（plugins.gradle.org 当前 502）
        maven { url = uri("https://mirrors.tencent.com/nexus/repository/gradle-plugins/") }
        maven { url = uri("https://www.jetbrains.com/intellij-repository/releases/") }
        gradlePluginPortal()
    }
}

rootProject.name = "gox-idea-plugin"
