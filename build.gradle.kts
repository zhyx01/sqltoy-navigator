plugins {
    id("java")
    id("org.jetbrains.intellij.platform")
}

group = "com.ax.sqltoy"
version = "1.1.4"

dependencies {
    intellijPlatform {
        // 2024.1 属于 Community/Ultimate 分叉时代；统一的 intellijIdea() 仅适用于 2025.3+。
        // useInstaller = false：走 Maven 多平台归档，避免依赖 download.jetbrains.com 安装包 CDN。
        intellijIdeaCommunity("2024.1.1") {
            useInstaller = false
        }
        bundledPlugin("com.intellij.java")
    }
}

intellijPlatform {
    pluginConfiguration {
        ideaVersion {
            sinceBuild = "241.15989.150"
        }

        changeNotes = """
            Change version 1.1.4 :
                1. Alt+Enter on Java sqlId opens a parameter picker and generates MapKit.keys/values for selected SQL named params.
                2. SQL preview tooltip adds a "生成 MapKit" action next to the copy button.


                1. Java sqlId 上 Alt+Enter 可弹窗勾选 SQL 命名参数，并生成 MapKit.keys/values
                2. SQL 预览悬浮窗右上角新增「生成 MapKit」入口（位于复制按钮左侧）
        """.trimIndent()
    }
}

tasks {
    withType<JavaCompile> {
        sourceCompatibility = "17"
        targetCompatibility = "17"
        options.encoding = "UTF-8"
    }
}
