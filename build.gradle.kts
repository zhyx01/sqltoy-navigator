plugins {
    id("java")
    id("org.jetbrains.intellij.platform")
}

group = "com.ax.sqltoy"
version = "1.1.3"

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
            Change version 1.1.3 :
                1. Java sqlId SQL preview tooltip now highlights SqlToy SQL syntax (keywords, :params, @macros, #[]).
                2. Lexer recognizes hyphenated macros such as @secure-loop / @secure-loop-full.


                1. Java sqlId 悬浮 SQL 预览支持语法高亮（关键字、:参数、@宏、#[] 动态片段）
                2. 词法分析支持带连字符的宏名，如 @secure-loop / @secure-loop-full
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
