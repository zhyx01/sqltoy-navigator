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
                1. Added SQL syntax highlighting to the Java sqlId hover preview tooltip (keywords, :param, @loop/@secure-loop macros, #[...] directives).
                2. Added MapKit parameter generation via Alt+Enter and a tooltip header icon button, with interactive parameter selection, <cache-arg> alias-name -> param mapping, JDK 8+ compatible Map<String, Object> declaration, and safe second-argument wiring.
                3. Added Ctrl+Space sqlId completion (including empty strings) and Alt+Enter searchable sqlId picker on DAO first arguments and variables/parameters named with SqlId.


                1. Java sqlId 悬浮 SQL 预览新增语法高亮（支持关键字、:param、@loop/@secure-loop 宏、#[...] 动态片段）
                2. 新增 MapKit 参数生成功能（支持 Alt+Enter 与悬浮预览右上角图标入口），支持弹窗选参、cache-arg 别名替换、JDK 8+ 兼容的 Map<String, Object> 声明及安全接入方法第二参
                3. DAO 首参及变量/形参名含 SqlId 的字符串字面量支持 Ctrl+Space 补全（含空串）与 Alt+Enter「选择 SqlToy sqlId…」可搜索弹窗选取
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
