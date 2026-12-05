plugins {
    id("java")
    id("org.jetbrains.intellij.platform")
}

group = "com.ax.sqltoy"
version = "1.1.5"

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
            Change version 1.1.5 :
                1. DAO first-arg sqlId supports Ctrl+Space completion even for empty strings.
                2. Alt+Enter "选择 SqlToy sqlId…" opens a searchable picker to replace the literal.


                1. DAO 首参 sqlId 支持 Ctrl+Space 补全（含空串）
                2. Alt+Enter「选择 SqlToy sqlId…」可搜索弹窗选取并替换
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
