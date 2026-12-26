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
                <li>支持 MySQL（<code>mysql_</code> 前缀）方言等价双向导航、悬浮预览、一键复制与 MapKit 参数生成，并按 MySQL 语法识别反引号标识符、反斜杠转义、<code>#</code> 行注释、<code>#[...]</code> 动态片段及常见语句关键字。</li>
                <li>控制台分离 sqlId 与完整 SQL 一键复制：点击 <code>对应sqlId</code> 行尾图标复制纯 ID，点击 SQL 正文前图标复制去掉开头 ID 注释的完整 SQL（保留 SQL 提示与换行，分页优先复制主查询）。</li>
                <li>替换过时的 IntelliJ Platform API，修复悬浮预览触发 MapKit 生成时的线程与写入异常，并按控制台生命周期释放文档监听器。</li>
                <li>Added MySQL (<code>mysql_</code> prefix) dialect-equivalent bidirectional navigation, hover preview, one-click SQL copy, and MapKit parameter generation, with MySQL-aware lexing for backtick identifiers, backslash escapes, <code>#</code> line comments, <code>#[...]</code> dynamic blocks, and common MySQL clauses.</li>
                <li>Split console copy actions into two icons: copy the plain sqlId at the end of the <code>对应sqlId</code> line, and copy the executed SQL from the icon before the SQL body (stripping the leading ID comment while preserving SQL hints, line breaks, and main-query preference for paged queries).</li>
                <li>Replaced deprecated IntelliJ Platform APIs, fixed threading and write-action issues when generating MapKit from hover tooltips, and scoped console document listeners to editor lifecycle.</li>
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
