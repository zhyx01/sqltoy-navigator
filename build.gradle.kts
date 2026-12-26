import org.jetbrains.intellij.platform.gradle.TestFrameworkType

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
        testFramework(TestFrameworkType.Platform)
    }

    testImplementation("junit:junit:4.13.2")
}

intellijPlatform {
    // 本项目不使用 IntelliJ GUI Designer (.form)，关闭 instrumentCode 以规避
    // Ant Javac2 在 Microsoft Build of OpenJDK 下错误扫描 $JAVA_HOME/Packages 的问题。
    instrumentCode = false

    // 插件包含自定义 Language 等不支持动态卸载的扩展，关闭 runIde 自动热重载，
    // 避免沙箱启动刷新 VFS 时误触发卸载导致整个插件失效。
    autoReload = false

    pluginConfiguration {
        ideaVersion {
            sinceBuild = "241.15989.150"
        }

        changeNotes = """
            <b>1.1.4</b>
            <ul>
                <li>支持 MySQL（<code>mysql_</code> 前缀）方言。</li>
                <li>控制台分离 sqlId 与完整 SQL 一键复制。</li>
                <li>替换过时的 IntelliJ Platform API。</li>
                <li>Added MySQL (<code>mysql_</code> prefix) dialect.</li>
                <li>Split console copy actions into two icons.</li>
                <li>Replaced deprecated IntelliJ Platform APIs.</li>
            </ul>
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
