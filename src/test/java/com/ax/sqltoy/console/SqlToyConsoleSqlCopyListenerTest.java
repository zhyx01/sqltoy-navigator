package com.ax.sqltoy.console;

import com.intellij.execution.filters.OpenFileHyperlinkInfo;
import com.intellij.execution.impl.EditorHyperlinkSupport;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.EditorFactory;
import com.intellij.openapi.editor.EditorKind;
import com.intellij.openapi.editor.Inlay;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;

import java.awt.Point;
import java.awt.Rectangle;
import java.awt.datatransfer.DataFlavor;
import java.awt.event.MouseEvent;
import java.util.List;

/**
 * {@link SqlToyConsoleSqlCopyListener} 控制台集成测试：
 * 验证真实 IntelliJ {@link EditorKind#CONSOLE} 编辑器下的 sqlId 行尾图标与 SQL 正文前内联图标挂载位置、
 * 文档零侵入、流式分片输出、多次执行独立绑定、控制台清空、共享文档释放以及主编辑器零干扰。
 *
 * @author ax
 * @date 2026-12-11
 */
public class SqlToyConsoleSqlCopyListenerTest extends BasePlatformTestCase {

    public void testConsoleInlayMountedAtSqlIdLineEndAndClearedOnConsoleClear() {
        EditorFactory editorFactory = EditorFactory.getInstance();
        Document document = editorFactory.createDocument("");
        Editor consoleEditor = editorFactory.createViewer(document, getProject(), EditorKind.CONSOLE);
        try {
            String part1 = String.join("\n",
                    "/*执行结果: 成功!",
                    "/*数据方言: oracle",
                    "/*执行类型: findPage",
                    "/*代码定位: java.lang.Thread.run[代码第:750 行]",
                    "/*对应sqlId: view_eqp_cache_all_list",
                    "过程:1,过程提示:分页优化条件命中，从缓存中获得总记录数:49632!",
                    "过程:3,执行查询sql参数:p[0]=37500,p[1]=500",
                    "SELECT EMP.RAWID, EMP.LOCATION_RAWID"
            );
            appendText(document, part1);

            // 报告尚未结束，不应提前挂载不完整 SQL 的复制入口，但 sqlId 行尾图标应已就绪
            assertTrue(getSqlInlays(consoleEditor).isEmpty());
            assertEquals(1, consoleEditor.getInlayModel().getAfterLineEndElementsForLogicalLine(4).size());

            // 模拟流式分片输出剩余多行 SQL 与结束标记（末尾故意不带换行符）
            String part2 = "\n" + String.join("\n",
                    "FROM EMP",
                    "WHERE EMP.STATUS = 1",
                    "ORDER BY EMP.CREATE_TIME DESC",
                    "过程:4,查询分页记录耗时:284毫秒",
                    "/*----------------完成执行报告输出----------------*/"
            );
            appendText(document, part2);

            // 原始文档文本未被修改
            assertEquals(part1 + part2, document.getText());

            List<Inlay<?>> allInlays = getSqlInlays(consoleEditor);
            assertEquals(1, allInlays.size());

            // 必须挂载在 /*对应sqlId: 所在行（第 4 行，0-based）的末尾，而非第 0 行 /*执行结果
            int sqlIdLine = 4;
            List<Inlay<?>> lineInlays = consoleEditor.getInlayModel().getAfterLineEndElementsForLogicalLine(sqlIdLine);
            assertEquals(1, lineInlays.size());
            assertTrue(consoleEditor.getInlayModel().getAfterLineEndElementsForLogicalLine(0).isEmpty());

            SqlToyCopyInlayRenderer renderer = (SqlToyCopyInlayRenderer) lineInlays.get(0).getRenderer();
            assertEquals("view_eqp_cache_all_list", renderer.copyText());
            assertEquals("sqlId", renderer.label());
            assertEquals(part1.indexOf("SELECT EMP"), allInlays.get(0).getOffset());
            assertEquals(
                    "SELECT EMP.RAWID, EMP.LOCATION_RAWID\nFROM EMP\nWHERE EMP.STATUS = 1\nORDER BY EMP.CREATE_TIME DESC",
                    ((SqlToyCopyInlayRenderer) allInlays.get(0).getRenderer()).copyText()
            );

            // 模拟同一 sqlId 第二次执行（先补上一次末尾的换行）
            String secondReport = "\n" + String.join("\n",
                    "/*执行结果: 成功!",
                    "/*对应sqlId: view_eqp_cache_all_list",
                    "过程:1,执行查询sql参数:p[0]=2",
                    "SELECT EMP.RAWID FROM EMP WHERE EMP.STATUS = 2",
                    "/*----------------完成执行报告输出----------------*/\n"
            );
            appendText(document, secondReport);

            List<Inlay<?>> twoInlays = getSqlInlays(consoleEditor);
            assertEquals(2, twoInlays.size());
            SqlToyCopyInlayRenderer firstRenderer = (SqlToyCopyInlayRenderer) twoInlays.get(0).getRenderer();
            SqlToyCopyInlayRenderer secondRenderer = (SqlToyCopyInlayRenderer) twoInlays.get(1).getRenderer();
            assertEquals(
                    "SELECT EMP.RAWID, EMP.LOCATION_RAWID\nFROM EMP\nWHERE EMP.STATUS = 1\nORDER BY EMP.CREATE_TIME DESC",
                    firstRenderer.copyText()
            );
            assertEquals("SELECT EMP.RAWID FROM EMP WHERE EMP.STATUS = 2", secondRenderer.copyText());

            // 模拟控制台清空
            WriteCommandAction.runWriteCommandAction(getProject(), () -> document.setText(""));
            assertTrue(getSqlInlays(consoleEditor).isEmpty());
            assertTrue(consoleEditor.getInlayModel().getAfterLineEndElementsForLogicalLine(0).isEmpty());

            // 清空后重新运行，仍可正常识别并挂载
            appendText(document, String.join("\n",
                    "/*对应sqlId: after_clear_query",
                    "SELECT 1 FROM DUAL",
                    "/*----------------完成执行报告输出----------------*/\n"
            ));
            List<Inlay<?>> afterClearInlays = getSqlInlays(consoleEditor);
            assertEquals(1, afterClearInlays.size());
            assertEquals("SELECT 1 FROM DUAL",
                    ((SqlToyCopyInlayRenderer) afterClearInlays.get(0).getRenderer()).copyText());
        } finally {
            editorFactory.releaseEditor(consoleEditor);
        }
    }

    public void testReleasingOneConsoleKeepsOtherConsoleOnSameDocumentActive() {
        EditorFactory editorFactory = EditorFactory.getInstance();
        Document document = editorFactory.createDocument("");
        Editor remaining = editorFactory.createViewer(document, getProject(), EditorKind.CONSOLE);
        try {
            Editor first = editorFactory.createViewer(document, getProject(), EditorKind.CONSOLE);
            try {
                appendText(document, String.join("\n",
                        "/*对应sqlId: shared_query",
                        "SELECT 1 FROM DUAL",
                        "/*----------------完成执行报告输出----------------*/\n"
                ));
                assertEquals(1, getSqlInlays(first).size());
                assertEquals(1, getSqlInlays(remaining).size());
                assertEquals(1, first.getInlayModel().getAfterLineEndElementsForLogicalLine(0).size());
                assertEquals(1, remaining.getInlayModel().getAfterLineEndElementsForLogicalLine(0).size());
            } finally {
                editorFactory.releaseEditor(first);
            }

            appendText(document, String.join("\n",
                    "/*对应sqlId: after_release",
                    "SELECT 2 FROM DUAL",
                    "/*----------------完成执行报告输出----------------*/\n"
            ));
            List<Inlay<?>> inlays = getSqlInlays(remaining);
            assertEquals(2, inlays.size());
            SqlToyCopyInlayRenderer renderer = (SqlToyCopyInlayRenderer) inlays.get(1).getRenderer();
            assertEquals("after_release", renderer.getSqlId());
            assertEquals("SELECT 2 FROM DUAL", renderer.copyText());
            List<Inlay<?>> idInlays = remaining.getInlayModel().getAfterLineEndElementsForLogicalLine(3);
            assertEquals(1, idInlays.size());
            assertEquals("after_release", ((SqlToyCopyInlayRenderer) idInlays.get(0).getRenderer()).copyText());
        } finally {
            editorFactory.releaseEditor(remaining);
        }
    }

    public void testMainEditorIsUnaffected() {
        EditorFactory editorFactory = EditorFactory.getInstance();
        Document document = editorFactory.createDocument("");
        Editor mainEditor = editorFactory.createEditor(document, getProject(), EditorKind.MAIN_EDITOR);
        try {
            appendText(document, String.join("\n",
                    "/*对应sqlId: should_not_attach_in_main_editor",
                    "SELECT 1 FROM DUAL",
                    "/*----------------完成执行报告输出----------------*/\n"
            ));
            assertTrue(getSqlInlays(mainEditor).isEmpty());
            assertTrue(mainEditor.getInlayModel().getAfterLineEndElementsForLogicalLine(0).isEmpty());
        } finally {
            editorFactory.releaseEditor(mainEditor);
        }
    }

    public void testCyclicBufferTrimAndConcurrentReportsKeepAccurateAnchorLines() throws Exception {
        EditorFactory editorFactory = EditorFactory.getInstance();
        Document document = editorFactory.createDocument("");
        Editor consoleEditor = editorFactory.createViewer(document, getProject(), EditorKind.CONSOLE);
        try {
            String headerNoise = "old log line 1\nold log line 2\nold log line 3\n";
            appendText(document, headerNoise);

            appendText(document, String.join("\n",
                    "2026-12-11 09:00:01.001 INFO [worker-1] SqlExecuteStat : /*对应sqlId: concurrent_q",
                    "2026-12-11 09:00:01.002 INFO [worker-2] SqlExecuteStat : /*对应sqlId: concurrent_q",
                    "2026-12-11 09:00:01.003 INFO [worker-1] SqlExecuteStat : SELECT id FROM t_w1 WHERE x = 1",
                    ""
            ));

            // 模拟控制台环形缓冲区从头部裁切旧日志（删除前面的 headerNoise）
            WriteCommandAction.runWriteCommandAction(getProject(), () ->
                    document.deleteString(0, headerNoise.length()));

            appendText(document, String.join("\n",
                    "2026-12-11 09:00:01.004 INFO [worker-2] SqlExecuteStat : SELECT id FROM t_w2 WHERE x = 2",
                    "2026-12-11 09:00:01.005 INFO [worker-2] SqlExecuteStat : /*----------------完成执行报告输出----------------*/",
                    "2026-12-11 09:00:01.006 INFO [worker-1] SqlExecuteStat : /*----------------完成执行报告输出----------------*/\n"
            ));

            // 头部 3 行已被裁切，worker-1 的 /*对应sqlId: 现位于第 0 行，worker-2 现位于第 1 行
            List<Inlay<?>> line0 = consoleEditor.getInlayModel().getAfterLineEndElementsForLogicalLine(0);
            List<Inlay<?>> line1 = consoleEditor.getInlayModel().getAfterLineEndElementsForLogicalLine(1);
            assertEquals(1, line0.size());
            assertEquals(1, line1.size());

            List<Inlay<?>> sql = getSqlInlays(consoleEditor);
            assertEquals(2, sql.size());
            assertEquals(document.getText().indexOf("SELECT id FROM t_w1"), sql.get(0).getOffset());
            assertEquals(document.getText().indexOf("SELECT id FROM t_w2"), sql.get(1).getOffset());
            SqlToyCopyInlayRenderer worker1Renderer = (SqlToyCopyInlayRenderer) sql.get(0).getRenderer();
            SqlToyCopyInlayRenderer worker2Renderer = (SqlToyCopyInlayRenderer) sql.get(1).getRenderer();
            assertEquals("SELECT id FROM t_w1 WHERE x = 1", worker1Renderer.copyText());
            assertEquals("SELECT id FROM t_w2 WHERE x = 2", worker2Renderer.copyText());

            clickCopy(consoleEditor, line0.get(0), "concurrent_q");
            clickCopy(consoleEditor, sql.get(0), worker1Renderer.copyText());
            clickCopy(consoleEditor, sql.get(1), worker2Renderer.copyText());
        } finally {
            editorFactory.releaseEditor(consoleEditor);
        }
    }

    public void testSqlToy6DualCopyStripsIdCommentWithoutConsoleNavigation() {
        myFixture.addFileToProject("demo/DemoQueryService.java", """
                package demo;
                class DemoQueryService {
                    void recent() {
                        dao.find("recent_count");
                    }
                }
                """);
        EditorFactory factory = EditorFactory.getInstance();
        Document document = factory.createDocument("");
        Editor editor = factory.createViewer(document, getProject(), EditorKind.CONSOLE);
        try {
            String report = String.join("\n",
                    "/*|执行类型: findByQuery",
                    "/*|代码定位: demo.MultiLightDao.findMultiData[代码第:238 行]",
                    "/*|对应sqlId: recent_count",
                    "/*|---- 过程: 1,执行查询----------------",
                    "/*|     模拟入参后sql:/* id=recent_count */ SELECT RAWID, EQP_MODULE_ID",
                    "  FROM EQP WHERE NAME = '/* id=keep */'",
                    "/*|     sql参数: p[0]=HeFei",
                    "/*|---- 过程: 2,查询结果:共查询出记录数=1条!",
                    "/*|----------------完成执行报告输出----------------*/\n");
            appendText(document, report);
            assertEquals(report, document.getText());
            assertEquals(0, editor.getMarkupModel().getAllHighlighters().length);

            var ids = editor.getInlayModel().getAfterLineEndElementsForLogicalLine(2);
            assertEquals(1, ids.size());
            var id = (SqlToyCopyInlayRenderer) ids.get(0).getRenderer();
            assertEquals("recent_count", id.copyText());
            assertEquals("sqlId", id.label());
            clickCopy(editor, ids.get(0), "recent_count");

            var inlays = getSqlInlays(editor);
            assertEquals(1, inlays.size());
            assertEquals(report.indexOf("SELECT RAWID"), inlays.get(0).getOffset());
            var sql = (SqlToyCopyInlayRenderer) inlays.get(0).getRenderer();
            assertEquals("SELECT RAWID, EQP_MODULE_ID\n  FROM EQP WHERE NAME = '/* id=keep */'", sql.copyText());
            assertEquals("完整 SQL", sql.label());
            clickCopy(editor, inlays.get(0), sql.copyText());

            // 单击控制台 sqlId 文字不触发跳转
            Point point = editor.offsetToXY(report.indexOf("recent_count") + 3);
            click(editor, point.x, point.y + editor.getLineHeight() / 2);
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
            assertNull(FileEditorManager.getInstance(getProject()).getSelectedTextEditor());
            assertEquals(sql.copyText(), CopyPasteManager.getInstance().getContents(DataFlavor.stringFlavor));
        } finally {
            factory.releaseEditor(editor);
        }
    }

    public void testSqlIconTakesPrecedenceOverConsoleHyperlinkAtSameOffset() {
        EditorFactory factory = EditorFactory.getInstance();
        Document document = factory.createDocument("");
        Editor editor = factory.createViewer(document, getProject(), EditorKind.CONSOLE);
        try {
            String report = "/*|对应sqlId: recent_count\n"
                    + "/*|     模拟入参后sql:/* id=recent_count */ SELECT 1\n"
                    + "/*|----------------完成执行报告输出----------------*/\n";
            appendText(document, report);
            Inlay<?> sql = assertOneElement(getSqlInlays(editor));
            var source = myFixture.addFileToProject("demo/Query.java", "package demo;\nclass Query {}\n").getVirtualFile();
            var files = FileEditorManager.getInstance(getProject());
            EditorHyperlinkSupport.get(editor).createHyperlink(sql.getOffset(), sql.getOffset() + 6,
                    null, new OpenFileHyperlinkInfo(getProject(), source, 1));

            clickCopy(editor, assertOneElement(editor.getInlayModel().getAfterLineEndElementsForLogicalLine(0)),
                    "recent_count");
            clickCopy(editor, sql, "SELECT 1");
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
            assertFalse(files.isFileOpen(source));

            Point text = editor.offsetToXY(sql.getOffset() + 2);
            click(editor, text.x, text.y + editor.getLineHeight() / 2);
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
            assertTrue(files.isFileOpen(source));
            assertEquals("SELECT 1", CopyPasteManager.getInstance().getContents(DataFlavor.stringFlavor));
        } finally {
            factory.releaseEditor(editor);
        }
    }

    public void testReleaseOutsidePressedIconDoesNotCopy() {
        EditorFactory factory = EditorFactory.getInstance();
        Document document = factory.createDocument("");
        Editor editor = factory.createViewer(document, getProject(), EditorKind.CONSOLE);
        try {
            appendText(document, "/*|对应sqlId: sample\n/*|     模拟入参后sql:SELECT 2\n"
                    + "/*|----------------完成执行报告输出----------------*/\n");
            var id = assertOneElement(editor.getInlayModel().getAfterLineEndElementsForLogicalLine(0));
            clickCopy(editor, id, "sample");
            var sql = assertOneElement(getSqlInlays(editor));
            Rectangle bounds = sql.getBounds();
            assertNotNull(bounds);
            int x = bounds.x + bounds.width / 2;
            int y = bounds.y + bounds.height / 2;
            dispatchMouse(editor, MouseEvent.MOUSE_PRESSED, x, y);
            dispatchMouse(editor, MouseEvent.MOUSE_RELEASED, x + bounds.width, y);
            assertEquals("sample", CopyPasteManager.getInstance().getContents(DataFlavor.stringFlavor));
            clickCopy(editor, sql, "SELECT 2");
        } finally {
            factory.releaseEditor(editor);
        }
    }

    public void testIncompleteSqlReportKeepsOnlyIdCopyUntilCompleted() {
        EditorFactory factory = EditorFactory.getInstance();
        Document document = factory.createDocument("");
        Editor editor = factory.createViewer(document, getProject(), EditorKind.CONSOLE);
        try {
            String report = "/*|对应sqlId: missing_location\n/*|     模拟入参后sql:SELECT 1\n";
            appendText(document, report);
            var button = assertOneElement(editor.getInlayModel().getAfterLineEndElementsForLogicalLine(0));
            assertTrue(getSqlInlays(editor).isEmpty());
            clickCopy(editor, button, "missing_location");

            appendText(document, "/*|----------------完成执行报告输出----------------*/\n");
            var sql = assertOneElement(getSqlInlays(editor));
            assertEquals(report.indexOf("SELECT"), sql.getOffset());
            clickCopy(editor, sql, "SELECT 1");
        } finally {
            factory.releaseEditor(editor);
        }
    }

    private void clickCopy(Editor editor, Inlay<?> inlay, String expected) {
        Rectangle bounds = inlay.getBounds();
        assertNotNull(bounds);
        click(editor, bounds.x + bounds.width / 2, bounds.y + bounds.height / 2);
        assertEquals(expected, CopyPasteManager.getInstance().getContents(DataFlavor.stringFlavor));
    }

    private void click(Editor editor, int x, int y) {
        dispatchMouse(editor, MouseEvent.MOUSE_PRESSED, x, y);
        dispatchMouse(editor, MouseEvent.MOUSE_RELEASED, x, y);
    }

    private void dispatchMouse(Editor editor, int type, int x, int y) {
        var component = editor.getContentComponent();
        component.dispatchEvent(new MouseEvent(component, type, System.currentTimeMillis(),
                type == MouseEvent.MOUSE_PRESSED ? MouseEvent.BUTTON1_DOWN_MASK : 0,
                x, y, 1, false, MouseEvent.BUTTON1));
    }

    private void appendText(Document document, String text) {
        WriteCommandAction.runWriteCommandAction(getProject(), () ->
                document.insertString(document.getTextLength(), text));
    }

    private static List<Inlay<?>> getSqlInlays(Editor editor) {
        return editor.getInlayModel()
                .getInlineElementsInRange(0, editor.getDocument().getTextLength())
                .stream()
                .filter(inlay -> inlay.getRenderer() instanceof SqlToyCopyInlayRenderer)
                .toList();
    }
}
