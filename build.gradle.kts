plugins {
    id("java")
    id("org.jetbrains.intellij.platform")
}

group = "com.ax.sqltoy"
version = "1.1.1"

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
            Change version 1.1.1 :
                1. When the sqlId referenced in Java code does not exist in XML, it is now highlighted as an error (red wavy underline + red stripe on the right, listed in the Problems view).
                2. When the sqlId referenced by @include in XML does not exist, it is highlighted as an error as well.


                1. Java 代码中引用的 sqlId 在 XML 中不存在时，改为错误提示（红色波浪下划线 + 右侧红条纹，进入 Problems 面板）
                2. XML 中 @include 引用的 sqlId 不存在时，同样报错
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
