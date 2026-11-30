# SqlToy Navigator

SqlToy Navigator（当前版本 `1.1.2`）是一款面向 SqlToy ORM 项目的 IntelliJ IDEA 插件，用于在 Java 代码里的 SqlToy `sqlId`、XML 中的 `<sql id="...">` 定义以及 `@include("sqlId")` 引用之间快速跳转与校验，并增强 XML 中 SQL 片段的编辑与预览体验。

## 核心功能

### 1. 双向导航与多目标选择
- **Java -> XML 跳转**：在 Java `sqlId` 字符串字面量上使用 `Ctrl + Click`（macOS 为 `Command + Click`）或点击左侧 Gutter 行标记图标，跳转到 XML 中对应的 `<sql id="...">` 定义。
- **Java 常量 `sqlId` 跳转**：在 `find`、`findOne`、`findByMap`、`getSingleValue` 方法的首参位置传入 `static final String` 常量时，支持通过 Gutter 行标记跳转至对应 XML 定义。
- **XML -> Java 反向跳转**：在 XML `<sql id="...">` 的 `id` 属性旁显示 Gutter 行标记，支持跳转回 Java 中所有引用该 `sqlId` 的位置。
- **多目标候选弹窗**：当存在多个匹配目标（如同名定义、多数据源方言变体或多处调用）时，弹出候选列表并按「当前文件优先、文件名字母序、行号升序」排序展示，同文件不同分组间带分隔线。

### 2. `@include("sqlId")` 跳转与引用提示
- **include 正向跳转**：支持在 XML SQL 正文中的 `@include("sqlId")` / `@include('sqlId')` 上使用 `Ctrl + Click`（macOS 为 `Command + Click`）或点击 Gutter 行标记跳转到目标 `<sql id="...">` 定义，并提供可用 `sqlId` 自动补全。
- **被 include 反向跳转**：被其他 XML SQL 通过 `@include` 引用的 `<sql id="...">` 会展示 Gutter 跳转图标，可反向跳回所有 `@include` 使用处。

### 3. 多数据源方言等价匹配
- 支持在无前缀（Oracle）与 `gaussdb_`、`postgresql_`、`vastbase_` 前缀之间进行方言等价匹配（例如 Java 中引用 `"view_user_list"` 时，可匹配 XML 中的 `view_user_list`、`gaussdb_view_user_list`、`postgresql_view_user_list`、`vastbase_view_user_list`，反之亦然）。

### 4. SQL 悬浮预览与一键复制
- **悬浮 SQL 预览**：鼠标悬停在已解析的 Java `sqlId` 字符串上时，弹窗展示对应的 XML SQL 文本（自动剥离外层空白、`<![CDATA[...]]>` 包裹及公共缩进）。
- **一键复制原始 SQL**：悬浮提示右上角提供复制图标按钮（适配 IDE 明暗主题），点击可将原始纯文本 SQL 一键写入系统剪贴板。

### 5. 静态检查与高亮置灰
- **Java 未定义 `sqlId` 检查（`SqlToyUnresolvedSqlId`）**：在 `find`、`findOne`、`findByMap`、`getSingleValue` 方法首参的字面量位置，若解析不到 XML 定义，默认标为 `ERROR` 级别错误（可在 `Settings -> Editor -> Inspections -> SqlToy Navigator` 中调整或关闭）。
- **XML 未定义 `@include` 检查（`SqlToyUnresolvedInclude`）**：当 `@include("sqlId")` 引用了不存在的定义时，默认标为 `ERROR` 级别错误。
- **未解析 / 未使用置灰**：Java 其他位置的候选 `sqlId` 字符串若解析不到 XML 定义，会被置灰提示；XML 中既未被 Java 引用也未被 `@include` 引用的 `<sql id="...">` 同样置灰。
- **同文件重复 `sqlId` 报错**：同一 XML 文件内出现大小写不敏感的重复 `<sql id="...">` 定义时，直接标注错误提示。
- **已解析下划线标识**：能解析到 XML 定义的 Java `sqlId` 以及已解析的 `@include("sqlId")` 会显示绿色下划线提示。

### 6. XML SQL 语言注入与编辑器增强
- **SQL 语言注入**：IDEA 安装并启用 Database Tools 插件时，自动向 `<sql id="...">` 正文注入 IDEA 原生 `SQL` 语言；不可用时自动回退至插件内置轻量级 `SqlToySQL` 语言。
- **轻量词法高亮与括号匹配**：内置词法分析器支持关键字、表名、表别名、列别名、函数、`#[]` / `:param` 命名参数高亮以及括号配对。
- **SQL 块内单词高亮**：在当前 SqlToy SQL 块内双击或选中单词时，自动忽略大小写高亮整词出现位置。

## 使用示例

Java 代码中：

```java
lightDao.find("view_user_list", queryParam, User.class);
lightDao.findByMap(SqlIds.VIEW_USER_LIST, params);
```

对应 XML 中：

```xml
<sqls>
    <sql id="view_user_list">
        SELECT t.*
        FROM TEST_TABLE t
        WHERE 1 = 1
        @include("common_filter")
    </sql>

    <sql id="common_filter">
        AND t.STATUS = :status
    </sql>
</sqls>
```

在 Java 字符串 `"view_user_list"` 或 XML `@include("common_filter")` 上使用 `Ctrl + Click`（macOS 为 `Command + Click`），或点击代码左侧边栏（Gutter）图标即可跳转。

## 源码结构

```text
src/main/java/com/ax/sqltoy/
  图标与基础类型
    SqlToyIcons.java
    SqlToySqlLanguage.java
    SqlToySqlFileType.java
    SqlToySqlFile.java

  Java 与 XML sqlId 导航及弹窗
    SqlToyJavaSqlIdResolver.java
    SqlToySqlIdXmlResolver.java
    SqlToySqlIdReference.java
    SqlToySqlIdReferenceContributor.java
    SqlToySqlIdLineMarkerProvider.java
    SqlToyNavigationTarget.java
    SqlToyNavigationPopupItem.java
    SqlToyNavigationAction.java
    SqlToyNavigationGutterIconRenderer.java

  XML @include 解析与跳转
    SqlToySqlInclude.java
    SqlToySqlIncludeParser.java
    SqlToySqlIncludeResolver.java
    SqlToySqlIncludeReference.java
    SqlToySqlIncludeReferenceContributor.java

  标注、悬浮预览与静态检查
    SqlToySqlIdAnnotator.java
    SqlToyCopySqlTooltipLinkHandler.java
    SqlToyXmlSqlAnnotator.java
    SqlToyUnresolvedSqlIdInspection.java
    SqlToyUnresolvedIncludeInspection.java

  嵌入式 SQL 语言与编辑器增强
    SqlToySqlTokenTypes.java
    SqlToySqlLexer.java
    SqlToySqlParserDefinition.java
    SqlToySqlSyntaxHighlighter.java
    SqlToySqlSyntaxHighlighterFactory.java
    SqlToySqlBraceMatcher.java
    SqlToyXmlSqlLanguageInjector.java
    SqlToyXmlSqlTextRanges.java
    SqlToySqlWordOccurrenceHighlighter.java

src/main/resources/
  META-INF/
    plugin.xml
    pluginIcon.svg
  icons/
    sqlToyMarker.svg
    javaMarker.svg
    jump.svg
  inspectionDescriptions/
    SqlToyUnresolvedSqlId.html
    SqlToyUnresolvedInclude.html
```

## 类职责说明

### 图标与基础类型
- `SqlToyIcons`：集中加载插件边栏与文件类型图标（`sqlToyMarker.svg`、`javaMarker.svg`、`jump.svg`）。
- `SqlToySqlLanguage`：定义插件内置的轻量嵌入式语言 `SqlToySQL`。
- `SqlToySqlFileType`：定义 `SqlToySQL` 合成文件类型、扩展名与图标。
- `SqlToySqlFile`：定义嵌入式 SQL 片段的 PSI 文件包装。

### Java 与 XML sqlId 导航及弹窗
- `SqlToyJavaSqlIdResolver`：从 Java 字符串字面量及特定方法首参 `static final` 常量中识别 `sqlId`，并支持按方言等价规则反向检索 Java 使用处。
- `SqlToySqlIdXmlResolver`：扫描并按文件缓存 XML `<sql id="...">` 定义，提供精确查询、多数据源方言等价查询、同文件重复 `id` 检测及纯文本 SQL 提取（剥离 CDATA 与公共缩进）。
- `SqlToySqlIdReferenceContributor`：为符合 `sqlId` 规则的 Java 字符串字面量注册引用入口。
- `SqlToySqlIdReference`：实现 Java `sqlId` 到 XML 定义的多目标解析跳转，并提供项目内已有 XML `sqlId` 的补全候选。
- `SqlToySqlIdLineMarkerProvider`：为 Java 字符串字面量、Java 常量首参以及 XML `<sql id="...">` 属性提供双向 Gutter 跳转图标。
- `SqlToyNavigationTarget`：封装精确导航偏移量、行号显示与 `OpenFileDescriptor` 跳转能力。
- `SqlToyNavigationPopupItem`：封装多目标弹窗条目及其所属文件比较逻辑。
- `SqlToyNavigationAction`：执行单目标直跳或多目标弹窗展示与排序。
- `SqlToyNavigationGutterIconRenderer`：承载 `@include` 及自定义导航关系的 Gutter 图标渲染器。

### XML `@include` 解析与跳转
- `SqlToySqlInclude`：记录 `@include("sqlId")` 中的 `sqlId` 及在 XML 文本节点中的相对范围。
- `SqlToySqlIncludeParser`：使用正则从 XML `<sql>` 文本有效范围内提取 `@include("sqlId")` / `@include('sqlId')`。
- `SqlToySqlIncludeResolver`：扫描并按文件缓存 XML 中的 `@include` 引用位置，支持被 include 时的反向导航。
- `SqlToySqlIncludeReferenceContributor`：为 XML SQL 文本中的 `@include` 参数叶子节点注册引用提供器。
- `SqlToySqlIncludeReference`：实现 `@include("sqlId")` 到目标 XML `<sql id="...">` 的跳转解析与补全候选。

### 标注、悬浮预览与静态检查
- `SqlToySqlIdAnnotator`：为已解析的 Java `sqlId` 添加绿色下划线与 SQL 悬浮预览 HTML（带右上角复制按钮），对未解析的候选字面量置灰。
- `SqlToyCopySqlTooltipLinkHandler`：处理悬浮预览中的 `#sqltoy-copy/` 链接点击，缓存纯文本 SQL 并将其写入系统剪贴板，弹出复制成功提示。
- `SqlToyXmlSqlAnnotator`：为 XML `<sql>` 正文应用 SQL 词法高亮，标注 `@include` 绿色下划线与跳转图标，标记同文件重复 `sqlId` 错误，并置灰未被 Java 或 `@include` 使用的 `sqlId`。
- `SqlToyUnresolvedSqlIdInspection`：检查 Java DAO 方法（`find`、`findOne`、`findByMap`、`getSingleValue`）首参中未定义 XML 的 `sqlId` 并标为错误。
- `SqlToyUnresolvedIncludeInspection`：检查 XML 中 `@include("sqlId")` 引用了不存在的定义并标为错误。

### 嵌入式 SQL 语言与编辑器增强
- `SqlToySqlTokenTypes`：定义轻量 SQL 词法分析输出的 token 类型（关键字、表名、别名、函数、参数、字面量、括号等）。
- `SqlToySqlLexer`：对 SqlToy SQL 片段进行词法分析，结合上下文识别表名、表别名、列别名和命名参数。
- `SqlToySqlParserDefinition`：提供 `SqlToySQL` 的最小解析定义（只消费 token，不构建完整 SQL AST）。
- `SqlToySqlSyntaxHighlighter` / `SqlToySqlSyntaxHighlighterFactory`：将 SQL token 映射到编辑器颜色属性。
- `SqlToySqlBraceMatcher`：提供圆括号、方括号和大括号的配对支持。
- `SqlToyXmlSqlLanguageInjector`：向 XML `<sql id="...">` 正文注入 IDEA 原生 `SQL` 语言或回退至 `SqlToySQL`。
- `SqlToyXmlSqlTextRanges`：计算 XML `<sql>` 节点的 SQL 正文范围（排除外围空白及 `<![CDATA[...]]>` 包裹）。
- `SqlToySqlWordOccurrenceHighlighter`：监听编辑器选区与光标变化，在当前 SQL 块内忽略大小写高亮选中词的整词出现位置。

## 匹配规则与可自定义入口

- **XML 标签匹配**：默认只匹配 `<sql id="...">` 标签。如需扩展到其他标签名，可调整 `SqlToySqlIdXmlResolver#isSqlToySqlTag`：
  ```java
  static boolean isSqlToySqlTag(@NotNull XmlTag tag) {
      return "sql".equals(tag.getName()) && tag.getAttribute("id") != null;
  }
  ```
- **高置信 DAO 方法首参集合**：`SqlToyJavaSqlIdResolver#SQL_ID_FIRST_ARGUMENT_METHOD_NAMES` 当前包含 `find`、`findOne`、`findByMap`、`getSingleValue`（同时决定常量首参跳转与 `SqlToyUnresolvedSqlId` 报错范围）。
- **多数据源方言前缀**：`SqlToySqlIdXmlResolver#DIALECT_SQL_ID_PREFIXES` 当前包含 `gaussdb_`、`postgresql_`、`vastbase_`（与无前缀 Oracle 写法互为等价）。

## 本地运行与构建

环境要求（以 `build.gradle.kts` 为准）：
- **Java**：JDK 17+（编译目标 `sourceCompatibility = "17"`、`targetCompatibility = "17"`）
- **IntelliJ Platform**：`2024.1.1`（`sinceBuild = "241.15989.150"`）
- **构建工具**：仓库已内置 Gradle Wrapper（`gradlew` / `gradlew.bat`）

运行开发调试 IDE：

```bash
./gradlew runIde
```

构建插件安装包（Windows 可使用 `gradlew.bat buildPlugin`）：

```bash
./gradlew buildPlugin
```

构建产物位于 `build/distributions/sqltoy-navigator-<version>.zip`。在 IDEA 中通过以下路径安装：

```text
Settings -> Plugins -> Gear Icon -> Install Plugin from Disk...
```

仓库根目录还提供发布脚本 `release.sh`（macOS/Linux）与 `release.bat`（Windows），用于在工作区干净时将 `origin/develop` 合并至 `master`、创建 `v<版本号>` Tag 及 `release/v<版本号>` 分支。

## 后续扩展

1. 支持 Kotlin 字符串及多行模板中的 `sqlId` 识别与跳转。
2. 进一步完善 SqlToy DAO 接口类型识别，减少同名非 DAO 方法首参的误匹配。
3. 将 `sqlId`、`@include` 引用接入 IDEA 原生 `Find Usages` 与重构重命名（Rename）流程。
4. 增强 XML 中嵌入式 SQL 的关键字与表字段智能补全提示。
