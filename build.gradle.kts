import org.jetbrains.intellij.platform.gradle.TestFrameworkType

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
            Change version 1.1.3 :
                1. Added one-click full SQL copy icon at the end of the `/*对应sqlId:` / `/*|对应sqlId:` line in IDEA Run/Debug/Test console SqlToy execution reports, with multi-version (3.x-6.x) & multi-dialect extraction, findPage main SQL selection, thread-aware concurrent isolation, and light/dark theme support.
                2. Added SQL syntax highlighting to the Java sqlId hover preview tooltip (keywords, :param, @loop/@secure-loop macros, #[...] directives).
                3. Added MapKit parameter generation via Alt+Enter and a tooltip header icon button, with interactive parameter selection, <cache-arg> alias-name -> param mapping, JDK 8+ compatible Map<String, Object> declaration, and safe second-argument wiring.
                4. Added Ctrl+Space sqlId completion (including empty strings) and Alt+Enter searchable sqlId picker on DAO first arguments and variables/parameters named with SqlId.


                1. 新增 IDEA 控制台（Run/Debug/Test）SqlToy SQL 执行报告一键复制功能：在 `/*对应sqlId:` / `/*|对应sqlId:` 行尾显示原生小型复制图标，精准提取当次执行完整 SQL（排除过程提示、参数与耗时，分页场景优先主查询 SQL），兼容 SqlToy 3.x-6.x、多方言、多线程并发隔离与明暗主题
                2. Java sqlId 悬浮 SQL 预览新增语法高亮（支持关键字、:param、@loop/@secure-loop 宏、#[...] 动态片段）
                3. 新增 MapKit 参数生成功能（支持 Alt+Enter 与悬浮预览右上角图标入口），支持弹窗选参、cache-arg 别名替换、JDK 8+ 兼容的 Map<String, Object> 声明及安全接入方法第二参
                4. DAO 首参及变量/形参名含 SqlId 的字符串字面量支持 Ctrl+Space 补全（含空串）与 Alt+Enter「选择 SqlToy sqlId…」可搜索弹窗选取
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
