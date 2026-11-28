# 计划：sqlId 悬浮提示（Tooltip）增加复制按钮

- 状态：进行中（代码与类目录已落地并通过编译测试，待 runIde 冒烟）
- 创建日期：2026-11-28
- 完成日期：
- 目标：在 Java `sqlId` 的原生悬浮提示（tooltip）弹窗里增加「复制」按钮，点击一次即可把弹窗内展示的原始 SQL 纯文本（无 `&nbsp;` 占位符）复制到系统剪贴板。

## 背景与现状

以下均为本次只读调研与 IDEA 2024.1.1 本地平台字节码反编译核实过的事实：

1. **当前分支的 tooltip 来源**：
   - 当前工作分支为 `harness-bootstrap`（源码与 `develop` 基准 `ec09069` 一致：29 个类、`plugin.xml` 10 条注册；另 `feat-v20261015-unresolved-sqlid-error` 提交 `d9009c7` 新增 2 个 inspection 后为 31 个类 / 12 条注册，但已解析 `sqlId` 的 tooltip 代码完全相同）。
   - 弹出类：`src/main/java/com/ax/sqltoy/SqlToySqlIdAnnotator.java`（行 62–66、99–125），通过 `holder.newSilentAnnotation(HighlightSeverity.INFORMATION)...tooltip(createSqlTooltip(targets.get(0).sqlText()))` 输出 HTML。
   - 扩展点：`src/main/resources/META-INF/plugin.xml`（行 66–68）注册的 `<annotator language="JAVA" implementationClass="com.ax.sqltoy.SqlToySqlIdAnnotator"/>`。
   - 平台渲染链（IDEA 2024.1.1 字节码实测）：`EditorMouseHoverPopupManager` → `HighlightHoverInfo.highlightHoverInfo` → `DaemonTooltipRendererProvider.calcTooltipRenderer` → `DaemonTooltipWithActionRenderer` → `LineTooltipRenderer.createHint`。原生窗口自带主题配色、圆角边框、滚动容器与 `MouseMovementTracker` 悬停移入保活机制。
   - 仓库其余仅有一处 `tooltip`（`SqlToyNavigationGutterIconRenderer`），属于左侧 gutter 行标记的纯文字提示，与本次需求无关。
2. **分支 `v20260831-optimization`（提交 `9d004ce`）的现状与问题**：
   - 该提交删除了 `SqlToySqlIdAnnotator` 的 `.tooltip(...)`，另起炉灶在 `<editorFactoryListener>` 上新增 399 行的 `SqlToySqlIdHoverHintProvider`，用 `JBPopupFactory.createComponentPopupBuilder` 自绘弹窗。
   - **为什么复制按钮实际用不了**：`handleMouseMoved`（行 142–150）一旦鼠标移出 `sqlId` 字面量范围就立即 `hideHint`，没有宽限期也没有弹窗内鼠标保活；鼠标刚向右上角按钮移动，弹窗立刻消失，按钮根本点不到。此外 `showHint` 缺少 `DumbService.isDumb` 防护。
   - **为什么样式丑**：`BorderLayout.NORTH` 整行放一个 `FlowLayout` 工具条，右上角孤零零挂原生 `ActionToolbar`，顶部撑出大块空白条带；中间 `JBScrollPane(JBLabel(html))` 套默认边框且入树前调 `getPreferredSize()` 导致尺寸和滚动条失常；自绘 `JBPopup` 脱离原生 `EditorMouseHoverPopupManager`，与 IDE 主题和原生提示观感割裂。
   - 该提交还夹带了「把未解析 `sqlId` 在 `SqlToySqlIdAnnotator` 中标红」的旧实现（已被 `feat-v20261015-unresolved-sqlid-error` 的两条 `localInspection` 取代），**不应直接合并 `9d004ce`**。
3. **历史踩坑复盘（`docs/plans/completed/2026-08-31-悬浮提示三处问题修复-hover-hint-fix.md`）**：
   - 自绘 `JBPopup` 路线连续踩了三类坑：窗口过窄、入树前 `getPreferredSize()` 导致滚动条失效、鼠标移入保活极易出错（父面板 `MouseListener` 被子组件 `mouseExited` 干扰；全局 `Toolkit.addAWTEventListener` 调 `getLocationOnScreen()` 在未布局时抛 `IllegalComponentStateException` 直接打断弹出）。
   - 该次修复的代码未提交并在切分支时丢失，且当年只验证了 `compileJava` 未做 `runIde` 冒烟记录。
4. **平台原生能力核实（IDEA 2024.1.1 字节码实测）**：
   - `LineTooltipRenderer.createHint` 会给 tooltip 内的 `JEditorPane` 安装 `LineTooltipRenderer$3`（`HyperlinkListener`）。
   - 点击 `<a href="#sqltoy-copy/...">` 时，`HyperlinkEvent.getURL()` 为 `null`，`getDescription()` 返回 `"#sqltoy-copy/..."`，触发 `LineTooltipRenderer.handle` → `TooltipLinkHandlerEP.handleLink`（扩展点 `com.intellij.codeInsight.linkHandler`，XML 属性为 `prefix` 与 **`handlerClass`**）。
   - `TooltipLinkHandler.handleLink(refSuffix, editor)` 返回 `true` 后，`LineTooltipRenderer$3` 调用 `hint.hide()`，并通过 `HighlightHoverInfo.bindHintHiding` 联动取消外层 `AbstractPopup`，弹窗干净关闭。

## 推荐方案

采用**方案 A：复用原生 `Annotator` Tooltip + 注册 `codeInsight.linkHandler`（`TooltipLinkHandler`）**：

- 保留 `SqlToySqlIdAnnotator` 原生 tooltip 渲染链路，100% 沿用 IDEA 原生弹窗观感、深浅色主题、滚动与悬停保活，**彻底绕开 `hover-hint-fix.md` 中自绘 `JBPopup` 的全部三类交互坑**。
- 在 `SqlToySqlIdAnnotator.createSqlTooltip` 中，为 SQL 预览 HTML 顶部增加一行紧凑的操作栏（Swing HTML 3.2 兼容写法，不使用 Flexbox），右侧放置 `<a href="#sqltoy-copy/<urlEncodedSqlId>">复制</a>`，并保留必要的最小宽度兜底避免短 SQL 把链接折行。
- 新增 `SqlToyCopySqlTooltipLinkHandler extends TooltipLinkHandler`（注册在 `plugin.xml` 的 `<codeInsight.linkHandler prefix="#sqltoy-copy/" handlerClass="com.ax.sqltoy.SqlToyCopySqlTooltipLinkHandler"/>`）：
  - `SqlToySqlIdAnnotator` 在后台线程解析得到 `targets.get(0).sqlText()` 时，把纯文本 `sqlId -> sqlText` 写入挂在 `Project` 的有界 LRU 缓存（容量 64，通过 `UserData` `Key` 存放，仅存纯 `String`，不持有任何 PSI 对象，不引入 `static Map` 泄漏）。
  - 点击「复制」在 EDT 触发 `handleLink` 时，先 O(1) 读取缓存中的原始 SQL 纯文本（零 `&nbsp;` 占位符、避免在 EDT 直接全项目 PSI 扫描触发 IDEA 2024.1 `SlowOperations`）；缓存未命中时再在 `DumbService.isDumb(project)` 守卫下回退解析。
  - 通过 `CopyPasteManager.getInstance().setContents(new StringSelection(sqlText))` 写入剪贴板，并在 `SwingUtilities.invokeLater` 中给出轻量提示（如 `HintManager.getInstance().showInformationHint(editor, "已复制 SQL")` 或状态栏提示，避免与 `hint.hide()` 冲突），最后返回 `true` 关闭 tooltip。

## 范围

### 要做

- 修改 `src/main/java/com/ax/sqltoy/SqlToySqlIdAnnotator.java`：向 `createSqlTooltip` 传入 `sqlId`、更新 `Project` 级有界 SQL 纯文本缓存、在 tooltip HTML 中加入紧凑简洁的「复制」链接（Swing HTML 3.2 兼容）及最小宽度兜底。
- 新增 `src/main/java/com/ax/sqltoy/SqlToyCopySqlTooltipLinkHandler.java`：继承 `TooltipLinkHandler`，实现点击链接解码 `sqlId`、取原始 SQL 纯文本、写入剪贴板与轻量已复制反馈。
- 修改 `src/main/resources/META-INF/plugin.xml`：在 `<extensions defaultExtensionNs="com.intellij">` 中新增 1 条 `<codeInsight.linkHandler prefix="#sqltoy-copy/" handlerClass="com.ax.sqltoy.SqlToyCopySqlTooltipLinkHandler"/>`（不重排已有条目）。
- 同步 `docs/reference/class-catalog.md`：按硬约束第 3 条，将新增的 `SqlToyCopySqlTooltipLinkHandler` 登记到 B 节与附录 1（并同步统计计数）。

### 不做（边界）

- **不合并或复活 `v20260831-optimization`（`9d004ce`）的 `SqlToySqlIdHoverHintProvider` 自绘 `JBPopup`**。
- **不改动 `SqlToySqlIdAnnotator` 中未解析 `sqlId` 的置灰/报错判定逻辑**（不引入 `9d004ce` 的红波浪线，不干扰 `feat-v20261015-unresolved-sqlid-error` 分支的 inspection 退让逻辑）。
- **不改动 XML 侧 `SqlToyXmlSqlAnnotator`、gutter 图标 `SqlToyNavigationGutterIconRenderer`、`@include` 链路和词法高亮**。
- **不做复杂自定义 UI 皮肤/多方言切换按钮/快捷键绑定**，保持单按钮最小改动。
- **不改 `build.gradle.kts` 版本号与依赖**（零运行时第三方依赖）。
- **不自动 `git commit` / `git push` / 切分支**，代码分支归属由用户确认后按 `docs/conventions.md` 第 12 节执行。

## 影响面与文件清单

| 文件路径 | 操作 | 职责与原因 |
|---------|------|-----------|
| `src/main/java/com/ax/sqltoy/SqlToySqlIdAnnotator.java` | 修改 | 已解析 `sqlId` 的 tooltip HTML 增加紧凑「复制」超链接，并刷新 `Project` 级有界 `sqlId -> sqlText` 缓存；不动未解析分支与下划线逻辑 |
| `src/main/java/com/ax/sqltoy/SqlToyCopySqlTooltipLinkHandler.java` | 新增 | `public final class`，继承 `TooltipLinkHandler`，处理 `#sqltoy-copy/` 点击事件，复制原始 SQL 纯文本至剪贴板并给出轻量反馈 |
| `src/main/resources/META-INF/plugin.xml` | 修改（**必须**） | 新增 1 条 `<codeInsight.linkHandler prefix="#sqltoy-copy/" handlerClass="com.ax.sqltoy.SqlToyCopySqlTooltipLinkHandler"/>`；不重排、不改名既有扩展点 |
| `docs/reference/class-catalog.md` | 修改（**必须**） | 仓库硬约束第 3 条要求所有扩展点实现类必须同时登记在 `plugin.xml` 与类目录（B 节 + 附录 1 + 统计数；注意结合目标落码分支核对基线类数） |

> 注：如果功能代码最终落在从 `develop` 切出的独立功能分支（参考 `PLANS.md` 的「计划 → 分支 / 提交」惯例：功能分支只带功能代码，harness 文档留在 `harness-bootstrap`），则功能分支只改前 3 个文件，类目录同步落在文档分支；实施前向用户确认落码分支。

## 禁碰区（Do Not Touch）

1. `src/main/java/com/ax/sqltoy/SqlToySqlIdXmlResolver.java`、`SqlToyJavaSqlIdResolver.java`（含 `SQL_ID_FIRST_ARGUMENT_METHOD_NAMES` 与既有小写 `todo`）与 `SqlToyXmlSqlTextRanges.java`（不得往既有循环依赖环上挂新边）。
2. `SqlToySqlIdAnnotator` 中的未解析分支（置灰逻辑 / `feat-v20261015-unresolved-sqlid-error` 中的高置信退让逻辑）与下划线属性。
3. `src/main/resources/META-INF/plugin.xml` 中既有扩展点的顺序、id、属性与 `<depends>`。
4. `src/main/java/com/ax/sqltoy/SqlToySqlWordOccurrenceHighlighter.java`、`SqlToyXmlSqlAnnotator.java`、`SqlToyNavigationGutterIconRenderer.java` 等无关类。
5. `build.gradle.kts`、`settings.gradle.kts`、`release.sh`、`release.bat`、`gradle/wrapper/`、`build/`、`.gradle/`、`.idea/`、`.intellijPlatform/`。
6. 禁止自动执行 `git add` / `git commit` / `git push` / `git stash` / `git checkout`（切分支前必须由用户确认，且遵守 `docs/branches.md` §6.4 的 `git status` 核验纪律）。

## 步骤

| 阶段 | 内容 | 验收标准 |
|------|------|----------|
| 1 | 与用户确认技术路线（方案 A vs 方案 B）与落码目标分支（如基于 `develop` 或 `feat-v20261015-unresolved-sqlid-error` 新建功能分支） | 用户明确批准方案与分支 |
| 2 | 实现 `SqlToyCopySqlTooltipLinkHandler` 并按规范补齐类/方法中文 Javadoc（`@author ax`、`@date`、4 空格缩进、UTF-8 无 BOM）；在 `plugin.xml` 注册 `codeInsight.linkHandler` | `./gradlew compileJava --offline` 通过 |
| 3 | 修改 `SqlToySqlIdAnnotator.createSqlTooltip` 与缓存写入，确保 Swing HTML 3.2 下排版紧凑、短/长 SQL 均不破版 | `./gradlew compileJava --offline` 通过；`git diff` 逐行自检无范围外改动 |
| 4 | 同步更新 `docs/reference/class-catalog.md`（若在文档分支或合并后同步） | 源码类数、`plugin.xml` 注册条数与类目录完全一致 |
| 5 | 执行 `./gradlew runIde` 手工冒烟（逐条核验下方清单并记录结果） | 全部冒烟项与反例通过 |

## 验证方式

1. **编译验证**（含离线参数）：
   ```bash
   ./gradlew compileJava --offline
   ```
   （Windows PowerShell：`.\gradlew.bat compileJava --offline`）
   期望输出：`BUILD SUCCESSFUL`。

2. **打包验证**（可选，确认 `plugin.xml` 打包无 XML 语法或扩展点校验异常）：
   ```bash
   ./gradlew buildPlugin --offline
   ```
   期望输出：`BUILD SUCCESSFUL`，`build/distributions/` 生成插件 zip。

3. **编码与约束自检**：
   - `git diff` 逐行核对：仅触及文件清单中的文件；无 `System.out` / `printStackTrace` / `TODO` / `FIXME`；新增类为 `public final class`、包 `com.ax.sqltoy`、类名前缀 `SqlToy`、UTF-8 无 BOM、4 空格缩进、含 `@author ax` 与 `@date`。

4. **`./gradlew runIde` 手工冒烟清单**（吸取 `hover-hint-fix.md` 教训，交互功能必须实测）：
   - **正常复制**：悬停已定义的 Java `sqlId`（例如多行带缩进的 SQL）→ 原生 tooltip 弹出、样式与深/浅主题一致 → 鼠标移入弹窗不闪烁、不误关 → 点击「复制」→ tooltip 关闭并显示轻提示 → 粘贴到编辑器确认内容与 XML 中原始 SQL 完全一致，且**不含 `\u00A0`（`&nbsp;`）异常空格**。
   - **手动选择复制（DataGrip）**：在弹窗中 `Ctrl+A` / `Ctrl+C`（或拖选 SQL 正文复制）后粘贴到 DataGrip，确认空格为标准 ASCII `0x20`、无乱码与 NBSP 报错，且缩进/连续空格保持不变。
   - **长 SQL 滚动**：悬停超长 SQL（多行且宽行）→ tooltip 正常出滚动条、上下左右可滚动，且顶部「复制」按钮清晰可点、不被挤出视口。
   - **短 SQL 排版**：悬停极短 SQL（如 `select 1`）→ 「复制」链接不折行、排版自然。
   - **特殊字符 `sqlId`**：悬停含 `.` / `-` / `/` / `:` 的 `sqlId` → URL 编解码正确，点击仍能准确复制。
   - **方言等价 `sqlId`**：悬停通过方言前缀匹配到的 `sqlId`（如 Java 写 `order_list` 命中 `gaussdb_order_list`）→ 弹窗展示与复制内容一致。
   - **反例 1（未定义 `sqlId`）**：悬停未定义的 `sqlId` → 保持原置灰/报错表现，不弹出空 SQL 预览或复制按钮。
   - **反例 2（Dumb Mode）**：刚打开项目索引构建期间 → 不抛异常、不阻塞 EDT。

## 风险与依赖

- **分支现状需先明确**：当前停在纯文档分支 `harness-bootstrap`（源码停在 `develop` `ec09069`，未包含 `feat-v20261015-unresolved-sqlid-error` 的 `d9009c7`）。若后续两边都要合入 `develop`，`SqlToySqlIdAnnotator.java` 需注意只改已解析分支（62–66 行及 `createSqlTooltip`），避免与 `d9009c7` 对未解析分支的改动冲突。
- **Swing `JEditorPane` HTML 3.2 限制**：不支持 CSS Flexbox/Grid/现代 `border-radius` 按钮样式，布局必须使用 HTML 3.2 兼容标签与基础 CSS1（如 `text-align:right` 或 `<table>`），否则会退化变形。
- **`codeInsight.linkHandler` 属性名陷阱**：`TooltipLinkHandlerEP` 的 XML 属性名是 **`handlerClass`**（不是 `implementationClass`，也不是 `implementation`），写错会静默失效。
- **EDT 慢操作风险**：`handleLink` 运行在 EDT，直接全项目调 `PsiSearchHelper` 可能触发 IDEA 2024.1 `SlowOperations` 告警；采用 `Project` `UserData` 有界缓存可让常规点击 0 PSI 扫描完成。
- **轻提示与 `hint.hide()` 时序**：`handleLink` 返回 `true` 后平台立刻调用 `hint.hide()`，若在 `handleLink` 内同步弹 `HintManager` 气泡可能被立即清掉，需使用 `SwingUtilities.invokeLater` 或状态栏提示并在 `runIde` 实测确认。
- **原生 tooltip `...` 设置图标**：`LineTooltipRenderer.isActiveHtml` 检测到 HTML 含 `</a>` 时，会在原生弹窗右上角附带平台默认的 `...` 小菜单图标，属 IDEA 原生交互样式（与官方带链接 tooltip 一致），冒烟时一并确认观感是否满意。

## 决策记录

| 决策 | 备选与取舍 |
|------|-----------|
| **选方案 A：原生 `Annotator` Tooltip + `codeInsight.linkHandler`** | 零重复踩坑（原生保活、原生滚动、原生主题观感）、代码量最小（~70 行新类 + 少量 HTML 改动）、不污染 `Alt+Enter` 灯泡、不受 `tooltips.show.actions.in.key` 开关影响 |
| 暂不选方案 B：原生 Tooltip + `daemon.tooltipActionProvider`（`TooltipAction`） | 虽是原生底部栏，但 `DaemonTooltipWithActionRenderer.addActionsRow` 会强行附带 `Alt+Shift+Enter` 与 `More actions...`，且受用户 Show Quick Fixes 开关控制、还需按偏移反查识别 SqlToy `HighlightInfo`，体验反而不如方案 A 纯粹 |
| 否决方案 C：重做/合并 `9d004ce` 的 `SqlToySqlIdHoverHintProvider`（自绘 `JBPopup`） | 脱离原生 tooltip 体系，样式割裂且必须背负 `hover-hint-fix.md` 中三类易复发的 Swing/AWT 交互状态机维护成本 |
| 点击复制优先读 `Project` 级有界 `String -> String` 缓存 | 既保证复制到的是「当前弹窗展示的原始 SQL 纯文本（无 `&nbsp;`）」，又避免 EDT 上执行全项目 PSI 查找；不持有 PSI 引用，无内存泄漏 |

## 变更原因

| 日期 | 变更 |
|------|------|
| 2026-11-28 | 新增第二个需求：移除 `SqlToySqlIdAnnotator.createSqlTooltip` 中 `.replace(" ", "&nbsp;")` 与末尾 `&nbsp;`，修复手动全选复制粘贴到 DataGrip 因 `\u00A0`（NBSP）出现乱码/非法字符的问题。 |
| 2026-11-28 | 对齐本地 `1.1.1` 最新代码（`d9009c7`），版本升至 `1.1.2`；移除 `<table>` 外层定宽 `div` 修复宽弹窗下按钮居中的问题；将中文「复制」替换为 2x 高清空心双矩形复制图标（深浅色主题自适应）。 |
| 2026-11-28 | 恢复 `SqlToySqlIdAnnotator` 对高置信未定义 `sqlId` 的置灰（与 inspection 的红波浪线正交叠加）；将复制图标显示尺寸放大至 `18x18`（36x36 画布）以匹配原生 `⋮` 高度。 |
| 2026-11-28 | 修复 `plugin.xml` 中两条 `<localInspection>` 误写 `groupDisplayName` 导致 `InspectionProfileEntry.getGroupDisplayName` 抛 `PluginException` 的问题，统一改为 `groupName`。 |

## 当前进度与下次续接

- **做到哪了**：已在分支 `feat-v20261128-tooltip-copy-button` 完成阶段 1–4（新增 `SqlToyCopySqlTooltipLinkHandler`、最小更新 `SqlToySqlIdAnnotator`、`plugin.xml` 与 `docs/reference/class-catalog.md`，并通过 `gradlew.bat compileJava test`）。
- **下次从哪接着做**：执行阶段 5 —— `./gradlew runIde` 按「验证方式」第 4 条逐项手工冒烟并记录实测结果。
- **卡在哪**：无阻塞；需人工在图形界面启动沙箱 IDE 完成交互冒烟，且改动按约定只落盘未提交。
