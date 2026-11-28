plugins {
    id("java")
    id("org.jetbrains.intellij.platform")
}

group = "com.ax.sqltoy"
version = "1.1.2"

dependencies {
    intellijPlatform {
        intellijIdea("2024.1.1")
        bundledPlugin("com.intellij.java")
    }
}

intellijPlatform {
    pluginConfiguration {
        ideaVersion {
            sinceBuild = "241.15989.150"
        }

        changeNotes = """
            Change version 1.1.2 :
                1. Added a copy icon button to the top-right corner of the Java sqlId SQL preview tooltip to copy raw SQL text with one click.
                2. Fixed garbled/NBSP characters when manually selecting and copying SQL from the tooltip into DataGrip.


                1. Java sqlId 悬浮 SQL 预览弹窗右上角新增复制图标按钮，支持一键复制原始 SQL 文本
                2. 修复从悬浮提示全选复制 SQL 粘贴到 DataGrip 时出现乱码/不换行空格（NBSP）的问题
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
