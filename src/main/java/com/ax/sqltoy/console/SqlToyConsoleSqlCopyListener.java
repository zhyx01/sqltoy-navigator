package com.ax.sqltoy.console;

import com.intellij.codeInsight.hint.HintManager;
import com.intellij.codeInsight.hint.HintUtil;
import com.intellij.ide.IdeTooltip;
import com.intellij.ide.IdeTooltipManager;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.EditorKind;
import com.intellij.openapi.editor.Inlay;
import com.intellij.openapi.editor.InlayProperties;
import com.intellij.openapi.editor.RangeMarker;
import com.intellij.openapi.editor.event.DocumentEvent;
import com.intellij.openapi.editor.event.DocumentListener;
import com.intellij.openapi.editor.event.EditorFactoryEvent;
import com.intellij.openapi.editor.event.EditorFactoryListener;
import com.intellij.openapi.editor.event.EditorMouseEvent;
import com.intellij.openapi.editor.event.EditorMouseEventArea;
import com.intellij.openapi.editor.event.EditorMouseListener;
import com.intellij.openapi.editor.event.EditorMouseMotionListener;
import com.intellij.openapi.editor.event.VisibleAreaEvent;
import com.intellij.openapi.editor.event.VisibleAreaListener;
import com.intellij.openapi.editor.ex.EditorEx;
import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.ui.popup.Balloon;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.TextRange;
import com.intellij.ui.awt.RelativePoint;
import com.intellij.util.ui.JBUI;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import java.awt.Cursor;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.datatransfer.StringSelection;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * 监听 IDEA 控制台编辑器（Run / Debug / Test 等 {@link EditorKind#CONSOLE} 编辑器），
 * 在 {@code /*对应sqlId: xxx} 行尾挂载一键复制 sqlId 图标，并在 SQL 正文前挂载一键复制完整 SQL 图标。
 * <p>
 * 仅作用于控制台编辑器，完全不介入 Java / XML 代码编辑器，不干扰现有 {@code sqlId} 导航与超链接。
 *
 * @author ax
 * @date 2026-12-11
 */
public final class SqlToyConsoleSqlCopyListener implements EditorFactoryListener, DumbAware {

    private static final Logger LOG = Logger.getInstance(SqlToyConsoleSqlCopyListener.class);

    private static final int COPY_HINT_TIMEOUT_MS = 1800;
    private static final int COPY_HINT_HIDE_FLAGS =
            HintManager.HIDE_BY_ANY_KEY
                    | HintManager.HIDE_BY_SCROLLING
                    | HintManager.HIDE_BY_TEXT_CHANGE;

    /**
     * 按控制台编辑器实例维护的控制器映射。
     */
    private final Map<Editor, ConsoleSqlCopyController> controllers = new WeakHashMap<>();

    @Override
    public void editorCreated(@NotNull EditorFactoryEvent event) {
        Editor editor = event.getEditor();
        if (editor.getEditorKind() != EditorKind.CONSOLE || editor.isDisposed()) {
            return;
        }
        ConsoleSqlCopyController controller = new ConsoleSqlCopyController(editor);
        controllers.put(editor, controller);
        controller.install();
    }

    @Override
    public void editorReleased(@NotNull EditorFactoryEvent event) {
        Editor editor = event.getEditor();
        ConsoleSqlCopyController controller = controllers.remove(editor);
        if (controller != null) {
            Disposer.dispose(controller);
        }
    }

    /**
     * 单个控制台编辑器实例对应的日志解析、行尾图标管理与鼠标交互控制器。
     */
    private static final class ConsoleSqlCopyController implements Disposable {

        private static final Object CURSOR_REQUESTER = new Object();

        private final Editor editor;
        private final Document document;
        private final SqlToySqlExtractor extractor;
        private final SqlToyReportSessionTracker<RangeMarker> tracker;
        private final List<Inlay<SqlToyCopyInlayRenderer>> mountedInlays = new ArrayList<>();

        private final DocumentListener documentListener;
        private final EditorMouseListener mouseListener;
        private final EditorMouseMotionListener mouseMotionListener;
        private final VisibleAreaListener visibleAreaListener;

        /**
         * 已消费解析到的文档字符偏移量。
         */
        private int parsedOffset = 0;

        /**
         * 当文档末尾不含换行符的报告结束行已被提前消费时，标记跳过紧随其后到达的换行符。
         */
        private boolean skipLeadingNewline = false;

        private @Nullable Inlay<SqlToyCopyInlayRenderer> hoveredInlay;
        private @Nullable Inlay<SqlToyCopyInlayRenderer> pressedInlay;
        private @Nullable IdeTooltip activeTooltip;
        private boolean disposed = false;

        private ConsoleSqlCopyController(@NotNull Editor editor) {
            this.editor = editor;
            this.document = editor.getDocument();
            this.extractor = new SqlToySqlExtractor();
            this.tracker = new SqlToyReportSessionTracker<>(
                    extractor,
                    this::onReportCompleted,
                    ConsoleSqlCopyController::disposeMarkerQuietly
            );

            this.documentListener = new DocumentListener() {
                @Override
                public void documentChanged(@NotNull DocumentEvent event) {
                    onDocumentChanged(event);
                }
            };
            this.mouseListener = new EditorMouseListener() {
                @Override
                public void mousePressed(@NotNull EditorMouseEvent event) {
                    onMousePressed(event);
                }

                @Override
                public void mouseReleased(@NotNull EditorMouseEvent event) {
                    onMouseReleased(event);
                }

                @Override
                public void mouseExited(@NotNull EditorMouseEvent event) {
                    clearHoverState();
                }
            };
            this.mouseMotionListener = new EditorMouseMotionListener() {
                @Override
                public void mouseMoved(@NotNull EditorMouseEvent event) {
                    onMouseMoved(event);
                }
            };
            this.visibleAreaListener = new VisibleAreaListener() {
                @Override
                public void visibleAreaChanged(@NotNull VisibleAreaEvent event) {
                    clearHoverState();
                }
            };
        }

        private void install() {
            document.addDocumentListener(documentListener, this);
            editor.addEditorMouseListener(mouseListener);
            editor.addEditorMouseMotionListener(mouseMotionListener);
            editor.getScrollingModel().addVisibleAreaListener(visibleAreaListener);

            // 若控制台创建时文档中已有日志内容，执行一次初始解析。
            if (document.getTextLength() > 0) {
                consumeAvailableText();
            }
        }

        @Override
        public void dispose() {
            if (disposed) {
                return;
            }
            disposed = true;

            editor.removeEditorMouseListener(mouseListener);
            editor.removeEditorMouseMotionListener(mouseMotionListener);
            editor.getScrollingModel().removeVisibleAreaListener(visibleAreaListener);

            resetState();
        }

        private void onDocumentChanged(@NotNull DocumentEvent event) {
            if (disposed || editor.isDisposed()) {
                return;
            }

            int docLength = document.getTextLength();
            if (docLength == 0) {
                // 控制台被清空：彻底释放全部状态、锚点和内联图标
                resetState();
                return;
            }

            // 控制台环形缓冲区（Cyclic Buffer）从头部裁切旧日志
            if (event.getOffset() == 0 && event.getOldLength() > 0 && event.getNewLength() == 0) {
                parsedOffset = Math.max(0, parsedOffset - event.getOldLength());
                pruneInvalidInlays();
                tracker.pruneInvalidAnchors(RangeMarker::isValid);
                return;
            }

            // 极少数场景：已解析区间之前发生内容替换，安全重扫保持一致
            if (event.getOffset() < parsedOffset) {
                resetState();
                consumeAvailableText();
                return;
            }

            consumeAvailableText();
        }

        private void consumeAvailableText() {
            CharSequence chars = document.getCharsSequence();
            int docLength = chars.length();

            if (skipLeadingNewline && parsedOffset < docLength) {
                if (chars.charAt(parsedOffset) == '\r') {
                    parsedOffset++;
                }
                if (parsedOffset < docLength && chars.charAt(parsedOffset) == '\n') {
                    parsedOffset++;
                }
                skipLeadingNewline = false;
            }

            int lineStart = parsedOffset;
            while (lineStart < docLength) {
                int newlineIndex = findNewline(chars, lineStart, docLength);
                if (newlineIndex >= 0) {
                    int lineEnd = (newlineIndex > lineStart && chars.charAt(newlineIndex - 1) == '\r')
                            ? newlineIndex - 1
                            : newlineIndex;
                    String rawLine = chars.subSequence(lineStart, lineEnd).toString();
                    final int anchorOffset = lineEnd;
                    tracker.onLine(rawLine, id -> attachSqlId(id, anchorOffset));
                    lineStart = newlineIndex + 1;
                    parsedOffset = lineStart;
                } else {
                    // 末尾未以换行符结束的最后一行：
                    // 仅当该行本身已经是完整的报告结束标记时才立即消费，其余等待流式补全换行。
                    int lineEnd = (docLength > lineStart && chars.charAt(docLength - 1) == '\r')
                            ? docLength - 1
                            : docLength;
                    String tailLine = chars.subSequence(lineStart, lineEnd).toString();
                    if (isStandaloneReportEnd(tailLine)) {
                        final int anchorOffset = lineEnd;
                        tracker.onLine(tailLine, () -> createAnchorMarker(anchorOffset));
                        parsedOffset = docLength;
                        skipLeadingNewline = true;
                    }
                    break;
                }
            }
        }

        private @NotNull RangeMarker attachSqlId(@NotNull String id, int end) {
            Inlay<SqlToyCopyInlayRenderer> inlay = editor.getInlayModel().addAfterLineEndElement(
                    end,
                    new InlayProperties().relatesToPrecedingText(true).disableSoftWrapping(false),
                    new SqlToyCopyInlayRenderer(id, null)
            );
            if (inlay != null) {
                track(inlay);
            }
            return createAnchorMarker(end);
        }

        private void onReportCompleted(@NotNull SqlToyReportSessionTracker.CompletedReport<RangeMarker> report) {
            RangeMarker marker = report.anchor();
            try {
                if (disposed || editor.isDisposed() || !marker.isValid()) {
                    return;
                }
                String sql = report.sql();
                if (sql.isBlank()) {
                    return;
                }

                int offset = marker.getEndOffset();
                if (offset < 0 || offset > document.getTextLength()) {
                    return;
                }

                int line = document.getLineNumber(offset) + report.sqlLineDelta();
                if (line < 0 || line >= document.getLineCount()) {
                    return;
                }

                int start = document.getLineStartOffset(line);
                String raw = document.getText(new TextRange(start, document.getLineEndOffset(line)));
                int newline = sql.indexOf('\n');
                String first = (newline < 0 ? sql : sql.substring(0, newline)).stripLeading();
                int column = raw.lastIndexOf(first);
                if (column < 0 || first.isEmpty()) {
                    return;
                }

                Inlay<SqlToyCopyInlayRenderer> inlay = editor.getInlayModel().addInlineElement(
                        start + column,
                        false,
                        new SqlToyCopyInlayRenderer(report.sqlId(), sql)
                );
                if (inlay != null) {
                    track(inlay);
                }
            } finally {
                disposeMarkerQuietly(marker);
            }
        }

        private void track(@NotNull Inlay<SqlToyCopyInlayRenderer> inlay) {
            mountedInlays.add(inlay);
            // 周期性清理被环形缓冲区裁切失效的引用，控制集合大小
            if (mountedInlays.size() % 128 == 0) {
                pruneInvalidInlays();
            }
        }

        private void onMouseMoved(@NotNull EditorMouseEvent event) {
            if (disposed || editor.isDisposed()) {
                return;
            }
            Inlay<SqlToyCopyInlayRenderer> hitInlay = findCopyInlay(event);
            if (hitInlay == hoveredInlay) {
                return;
            }

            clearHoverState();
            if (hitInlay == null || !hitInlay.isValid()) {
                return;
            }

            hoveredInlay = hitInlay;
            if (hitInlay.getRenderer().setHovered(true)) {
                hitInlay.repaint();
            }
            if (editor instanceof EditorEx editorEx) {
                editorEx.setCustomCursor(CURSOR_REQUESTER, Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            }
            showHoverTooltip(hitInlay);
        }

        private void onMousePressed(@NotNull EditorMouseEvent event) {
            pressedInlay = null;
            if (disposed || editor.isDisposed()) {
                return;
            }
            MouseEvent mouseEvent = event.getMouseEvent();
            if (!SwingUtilities.isLeftMouseButton(mouseEvent) || mouseEvent.isPopupTrigger()) {
                return;
            }

            Inlay<SqlToyCopyInlayRenderer> hitInlay = findCopyInlay(event);
            if (hitInlay == null || !hitInlay.isValid()) {
                return;
            }

            pressedInlay = hitInlay;
            event.consume();
            hideTooltip();
        }

        private void onMouseReleased(@NotNull EditorMouseEvent event) {
            MouseEvent mouseEvent = event.getMouseEvent();
            if (pressedInlay == null || !SwingUtilities.isLeftMouseButton(mouseEvent)) {
                return;
            }

            // 控制台超链接会在松开时按正文偏移跳转，等到 mouseClicked 再消费已经太晚。
            Inlay<SqlToyCopyInlayRenderer> hitInlay = pressedInlay;
            pressedInlay = null;
            event.consume();
            if (disposed || editor.isDisposed() || !hitInlay.isValid()
                    || mouseEvent.isPopupTrigger() || mouseEvent.getClickCount() != 1
                    || findCopyInlay(event) != hitInlay) {
                return;
            }

            SqlToyCopyInlayRenderer renderer = hitInlay.getRenderer();
            try {
                CopyPasteManager.getInstance().setContents(new StringSelection(renderer.copyText()));
                showFeedbackHint(hitInlay, "已复制 " + renderer.label() + " 到剪贴板", false);
            } catch (RuntimeException ex) {
                LOG.warn("复制 SqlToy 控制台内容失败, sqlId=" + renderer.getSqlId(), ex);
                showFeedbackHint(hitInlay, "复制 " + renderer.label() + " 失败，请重试", true);
            }
        }

        private void showHoverTooltip(@NotNull Inlay<SqlToyCopyInlayRenderer> inlay) {
            Rectangle bounds = inlay.getBounds();
            if (bounds == null) {
                return;
            }

            JComponent contentComponent = editor.getContentComponent();
            Point anchorPoint = new Point(bounds.x + bounds.width / 2, bounds.y);
            JLabel tipLabel = new JLabel("复制 " + inlay.getRenderer().label() + " 到剪贴板");
            tipLabel.setBorder(JBUI.Borders.empty(2, 4));

            IdeTooltip tooltip = new IdeTooltip(contentComponent, anchorPoint, tipLabel)
                    .setPreferredPosition(Balloon.Position.above)
                    .setToCenterIfSmall(true);
            activeTooltip = IdeTooltipManager.getInstance().show(tooltip, false);
        }

        private void hideTooltip() {
            if (activeTooltip != null) {
                IdeTooltipManager.getInstance().hide(activeTooltip);
                activeTooltip = null;
            }
        }

        private void showFeedbackHint(
                @NotNull Inlay<SqlToyCopyInlayRenderer> inlay,
                @NotNull String message,
                boolean error
        ) {
            if (disposed || editor.isDisposed()) {
                return;
            }
            Rectangle bounds = inlay.getBounds();
            if (bounds == null) {
                if (error) {
                    HintManager.getInstance().showErrorHint(editor, message);
                } else {
                    HintManager.getInstance().showInformationHint(editor, message);
                }
                return;
            }

            JComponent hintLabel = error
                    ? HintUtil.createErrorLabel(message)
                    : HintUtil.createInformationLabel(message);
            Point point = new Point(bounds.x + bounds.width / 2, bounds.y);
            RelativePoint relativePoint = new RelativePoint(editor.getContentComponent(), point);
            HintManager.getInstance().showHint(hintLabel, relativePoint, COPY_HINT_HIDE_FLAGS, COPY_HINT_TIMEOUT_MS);
        }

        private void clearHoverState() {
            hideTooltip();
            if (hoveredInlay != null) {
                Inlay<SqlToyCopyInlayRenderer> previous = hoveredInlay;
                hoveredInlay = null;
                if (previous.isValid() && previous.getRenderer().setHovered(false)) {
                    previous.repaint();
                }
            }
            if (!editor.isDisposed() && editor instanceof EditorEx editorEx) {
                editorEx.setCustomCursor(CURSOR_REQUESTER, null);
            }
        }

        private void resetState() {
            pressedInlay = null;
            clearHoverState();
            tracker.clear();
            for (Inlay<SqlToyCopyInlayRenderer> inlay : mountedInlays) {
                if (inlay.isValid()) {
                    Disposer.dispose(inlay);
                }
            }
            mountedInlays.clear();
            parsedOffset = 0;
            skipLeadingNewline = false;
        }

        private void pruneInvalidInlays() {
            Iterator<Inlay<SqlToyCopyInlayRenderer>> iterator = mountedInlays.iterator();
            while (iterator.hasNext()) {
                Inlay<SqlToyCopyInlayRenderer> inlay = iterator.next();
                if (!inlay.isValid()) {
                    iterator.remove();
                }
            }
        }

        @SuppressWarnings("unchecked")
        private @Nullable Inlay<SqlToyCopyInlayRenderer> findCopyInlay(@NotNull EditorMouseEvent event) {
            if (event.getArea() != EditorMouseEventArea.EDITING_AREA) {
                return null;
            }
            Inlay<?> inlay = event.getInlay();
            if (inlay == null) {
                inlay = editor.getInlayModel().getElementAt(event.getMouseEvent().getPoint());
            }
            if (inlay != null && inlay.getRenderer() instanceof SqlToyCopyInlayRenderer) {
                return (Inlay<SqlToyCopyInlayRenderer>) inlay;
            }
            return null;
        }

        private @NotNull RangeMarker createAnchorMarker(int offset) {
            int safeOffset = Math.max(0, Math.min(offset, document.getTextLength()));
            return document.createRangeMarker(safeOffset, safeOffset);
        }

        private boolean isStandaloneReportEnd(@NotNull String rawLine) {
            if (rawLine.isEmpty()) {
                return false;
            }
            String content = SqlToyConsoleLogLine.parse(rawLine).getContent();
            for (SqlToyLogFormatRule rule : extractor.getRules()) {
                if (rule.isReportEndLine(content)) {
                    return true;
                }
            }
            return false;
        }

        private static int findNewline(@NotNull CharSequence chars, int start, int end) {
            for (int i = start; i < end; i++) {
                if (chars.charAt(i) == '\n') {
                    return i;
                }
            }
            return -1;
        }

        private static void disposeMarkerQuietly(@NotNull RangeMarker marker) {
            if (marker.isValid()) {
                marker.dispose();
            }
        }
    }
}
