package com.ax.sqltoy.console;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * SqlToy 控制台日志的流式执行报告会话追踪器与并发关联引擎。
 * <p>
 * 核心保障：
 * <ul>
 *     <li>以<strong>单次执行报告</strong>为单位建立独立会话并绑定锚点（绝不按 sqlId 覆盖全局 Map）；</li>
 *     <li>支持带线程标识的并发日志交错（按 {@code threadKey} 路由分流，互不串单）；</li>
 *     <li>支持无线程标识的顺序执行与同一 sqlId 多次连续执行；</li>
 *     <li>当无线程标识且检测到真实并发重叠、无法可靠归属时，自动进入安全降级并隔离污染报告，绝不复制错误 SQL；</li>
 *     <li>报告未结束前不提前产出不完整 SQL；SQL 为空或提取失败时不产出无效复制入口。</li>
 * </ul>
 *
 * @param <A> 绑定到 {@code /*对应sqlId:} 行尾的锚点类型（IDE 运行时为 {@code RangeMarker}，单测可为行号）
 * @author ax
 * @date 2026-12-11
 */
public final class SqlToyReportSessionTracker<A> {

    /**
     * 单个执行报告允许缓存的最大正文行数，防止极端未闭合日志导致内存膨胀。
     */
    static final int MAX_LINES_PER_SESSION = 5_000;

    /**
     * 同时追踪的最大并发会话数上限。
     */
    static final int MAX_ACTIVE_SESSIONS = 64;

    // 控制台的物理行序号，包含穿插的其他线程日志。只使用相对行距，头部裁切不影响定位。
    private int lineNumber;
    private final SqlToySqlExtractor extractor;
    private final Consumer<CompletedReport<A>> onReportCompleted;
    private final Consumer<A> onAnchorDiscarded;

    /**
     * 带明确线程标识的活跃执行报告会话（threadKey -> session）。
     */
    private final Map<String, ActiveSession<A>> threadedSessions = new LinkedHashMap<>();

    /**
     * 无线程标识通道当前活跃的执行报告会话。
     */
    private @Nullable ActiveSession<A> unthreadedSession;

    /**
     * 无线程标识通道处于“不可靠并发重叠”隔离模式时的嵌套深度（> 0 表示正在隔离污染日志）。
     */
    private int unthreadedOverlapDepth = 0;

    /**
     * 最近一条已归属的线程键，用于承接同一线程通过单次多行日志打印的无前缀续行。
     */
    private @Nullable String lastAttributedThreadKey;

    /**
     * 单次已完成并成功提取出完整 SQL 的执行报告结果。
     *
     * @param sqlId        对应的 sqlId
     * @param sql          提取出的完整 SQL
     * @param anchor       绑定到 {@code /*对应sqlId:} 所在行尾的锚点
     * @param sqlLineDelta SQL 首行与 sqlId 行在控制台中的物理行距
     * @param <A>          锚点类型
     */
    public record CompletedReport<A>(@NotNull String sqlId, @NotNull String sql, @NotNull A anchor, int sqlLineDelta) {
    }

    /**
     * 创建流式执行报告追踪器。
     *
     * @param extractor         SQL 提取器
     * @param onReportCompleted 单次报告结束且提取出有效 SQL 时的回调
     * @param onAnchorDiscarded 会话被丢弃、清空或替换时的锚点释放回调
     */
    public SqlToyReportSessionTracker(
            @NotNull SqlToySqlExtractor extractor,
            @NotNull Consumer<CompletedReport<A>> onReportCompleted,
            @NotNull Consumer<A> onAnchorDiscarded
    ) {
        this.extractor = extractor;
        this.onReportCompleted = onReportCompleted;
        this.onAnchorDiscarded = onAnchorDiscarded;
    }

    /**
     * 顺序消费一行控制台日志文本。
     *
     * @param rawLine 原始行文本（不含末尾换行符）
     * @param anchor  若该行恰好为 {@code /*对应sqlId:} 起点行，用于绑定的锚点工厂
     */
    public void onLine(@NotNull String rawLine, @NotNull java.util.function.Supplier<A> anchor) {
        onLine(rawLine, id -> anchor.get());
    }

    void onLine(@NotNull String rawLine, @NotNull Function<String, A> anchor) {
        lineNumber++;
        SqlToyConsoleLogLine parsed = SqlToyConsoleLogLine.parse(rawLine);
        String content = parsed.getContent();
        String threadKey = parsed.getThreadKey();

        // 1. 优先识别 /*对应sqlId: xxx 起点行
        String matchedSqlId = matchSqlIdLine(content);
        if (matchedSqlId != null) {
            handleSqlIdLine(matchedSqlId, threadKey, parsed.hasLoggerPrefix(), anchor.apply(matchedSqlId));
            return;
        }

        // 2. 识别报告结束标记 /*----完成执行报告输出----*/
        if (isReportEndLine(content)) {
            handleReportEndLine(threadKey, parsed.hasLoggerPrefix());
            return;
        }

        // 3. 识别新报告头（如 /*执行结果:、/*数据方言:、/*执行sqlId:）
        if (isNewReportHeaderLine(content)) {
            handleNewReportHeader(threadKey, parsed.hasLoggerPrefix());
            return;
        }

        // 4. 其余行路由到对应的活跃会话
        handleBodyLine(parsed);
    }

    /**
     * 清空所有活跃会话并释放其绑定的锚点（如控制台清空或编辑器关闭时调用）。
     */
    public void clear() {
        for (ActiveSession<A> session : threadedSessions.values()) {
            onAnchorDiscarded.accept(session.anchor);
        }
        threadedSessions.clear();

        if (unthreadedSession != null) {
            onAnchorDiscarded.accept(unthreadedSession.anchor);
            unthreadedSession = null;
        }
        unthreadedOverlapDepth = 0;
        lastAttributedThreadKey = null;
    }

    /**
     * 清理锚点已失效（例如被控制台环形缓冲区裁切）的活跃会话。
     *
     * @param isAnchorValid 判断锚点是否仍有效的谓词
     */
    public void pruneInvalidAnchors(@NotNull Predicate<A> isAnchorValid) {
        Iterator<Map.Entry<String, ActiveSession<A>>> iterator = threadedSessions.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<String, ActiveSession<A>> entry = iterator.next();
            if (!isAnchorValid.test(entry.getValue().anchor)) {
                onAnchorDiscarded.accept(entry.getValue().anchor);
                iterator.remove();
            }
        }
        if (unthreadedSession != null && !isAnchorValid.test(unthreadedSession.anchor)) {
            onAnchorDiscarded.accept(unthreadedSession.anchor);
            unthreadedSession = null;
        }
    }

    /**
     * 返回当前尚未闭合的活跃会话总数（用于监控与测试验证）。
     *
     * @return 活跃会话数量
     */
    public int getActiveSessionCount() {
        return threadedSessions.size() + (unthreadedSession != null ? 1 : 0);
    }

    private void handleSqlIdLine(
            @NotNull String sqlId,
            @Nullable String threadKey,
            boolean hasLoggerPrefix,
            @NotNull A anchor
    ) {
        if (threadKey != null) {
            // 带线程标识：仅影响当前线程的会话，与其他并发线程完全隔离
            ActiveSession<A> existing = threadedSessions.remove(threadKey);
            if (existing != null) {
                finalizeLegacyOrDiscard(existing);
            }
            evictOldestThreadedSessionIfFull();
            threadedSessions.put(threadKey, new ActiveSession<>(sqlId, anchor, lineNumber));
            lastAttributedThreadKey = threadKey;
            return;
        }

        // 无线程标识，但有 logger 前缀但无线程名，或者纯无前缀行：
        // 若上一条明确属于某线程且当前只有该线程报告头部刚开启（多行 logger.info(report) 一次性输出场景），
        // 只有在“同线程还没有 session”时才沿用 lastAttributedThreadKey；若同线程已有 session，则说明是新报告，进入无线程并发判定。
        if (!hasLoggerPrefix && lastAttributedThreadKey != null && !threadedSessions.containsKey(lastAttributedThreadKey)
                && unthreadedSession == null && unthreadedOverlapDepth == 0) {
            evictOldestThreadedSessionIfFull();
            threadedSessions.put(lastAttributedThreadKey, new ActiveSession<>(sqlId, anchor, lineNumber));
            return;
        }

        // 进入无线程通道
        lastAttributedThreadKey = null;

        if (unthreadedOverlapDepth > 0) {
            // 仍处于无线程并发重叠污染窗口中：安全降级，不创建有效入口，增加待结束计数
            unthreadedOverlapDepth++;
            onAnchorDiscarded.accept(anchor);
            return;
        }

        if (unthreadedSession != null) {
            if (unthreadedSession.sawClosingStep) {
                // 旧版无结束分隔线但已看到明确耗时/总时长收尾行，按顺序闭合旧报告
                finalizeSession(unthreadedSession);
                unthreadedSession = new ActiveSession<>(sqlId, anchor, lineNumber);
            } else {
                // 前一份报告尚未收尾就出现第二份无线程 /*对应sqlId:，判定为不可靠并发交错 -> 全部安全降级隔离
                onAnchorDiscarded.accept(unthreadedSession.anchor);
                unthreadedSession = null;
                onAnchorDiscarded.accept(anchor);
                unthreadedOverlapDepth = 2;
            }
            return;
        }

        unthreadedSession = new ActiveSession<>(sqlId, anchor, lineNumber);
    }

    private void handleNewReportHeader(@Nullable String threadKey, boolean hasLoggerPrefix) {
        if (threadKey != null) {
            ActiveSession<A> existing = threadedSessions.remove(threadKey);
            if (existing != null) {
                finalizeLegacyOrDiscard(existing);
            }
            // 记录该线程刚输出报告头（例如 logger.info("/*执行结果: ...\n/*对应sqlId: ...") 的首行），
            // 以便紧跟的无前缀 /*对应sqlId: 行能归属到该线程。
            lastAttributedThreadKey = threadKey;
            return;
        }

        if (!hasLoggerPrefix && lastAttributedThreadKey != null && !threadedSessions.containsKey(lastAttributedThreadKey)
                && unthreadedSession == null && unthreadedOverlapDepth == 0) {
            // 仍在承接带线程名的单次多行报告头，保持 lastAttributedThreadKey
            return;
        }

        lastAttributedThreadKey = null;

        if (unthreadedOverlapDepth > 0) {
            // 已经处于重叠状态，保持隔离，等待 /*对应sqlId: 或结束标记推进计数
            return;
        }

        if (unthreadedSession != null) {
            if (unthreadedSession.sawClosingStep) {
                // 旧版无结束标记且前一份报告已有明确收尾过程，安全闭合前一份
                finalizeSession(unthreadedSession);
                unthreadedSession = null;
            } else {
                // 无线程标识下，前一份报告中途突然插入新报告头（/*执行结果: 等）-> 疑似并发交错，降级隔离
                onAnchorDiscarded.accept(unthreadedSession.anchor);
                unthreadedSession = null;
                unthreadedOverlapDepth = 1;
            }
        }
    }

    private void handleReportEndLine(@Nullable String threadKey, boolean hasLoggerPrefix) {
        if (threadKey != null) {
            ActiveSession<A> session = threadedSessions.remove(threadKey);
            if (session != null) {
                finalizeSession(session);
            }
            if (threadKey.equals(lastAttributedThreadKey)) {
                lastAttributedThreadKey = null;
            }
            return;
        }

        // 无前缀结束行：如果正好承接单一活跃线程的多行 logger 输出，优先闭合该线程会话
        if (!hasLoggerPrefix && lastAttributedThreadKey != null) {
            ActiveSession<A> threaded = threadedSessions.remove(lastAttributedThreadKey);
            lastAttributedThreadKey = null;
            if (threaded != null) {
                finalizeSession(threaded);
                return;
            }
        }

        if (unthreadedOverlapDepth > 0) {
            unthreadedOverlapDepth--;
            return;
        }

        if (unthreadedSession != null) {
            ActiveSession<A> finished = unthreadedSession;
            unthreadedSession = null;
            finalizeSession(finished);
        }
    }

    private void handleBodyLine(@NotNull SqlToyConsoleLogLine parsed) {
        String threadKey = parsed.getThreadKey();
        String content = parsed.getContent();

        if (threadKey != null) {
            ActiveSession<A> session = threadedSessions.get(threadKey);
            if (session != null) {
                appendLineToSession(session, content, threadKey);
                lastAttributedThreadKey = threadKey;
            }
            // 其他线程的普通业务日志直接忽略，不干扰任何活跃报告
            return;
        }

        // 若该行带有日志框架头（如时间戳+级别，但没有线程名）且明显不是 SqlToy 行：
        // 如果是纯普通业务日志插在无前缀报告之间，为防污染，仅当它属于 SqlToy 结构行时才追加；否则如果正在无线程通道中，跳过无关日志。
        if (parsed.hasLoggerPrefix()) {
            if (unthreadedOverlapDepth > 0) {
                return;
            }
            if (unthreadedSession != null) {
                if (isLikelySqlToyOrSqlLine(content)) {
                    appendLineToSession(unthreadedSession, content, null);
                }
            }
            return;
        }

        // 无日志前缀的续行（最常见：单次 logger.info(multiLineReport) 的后续行，或 System.out 多行报告）
        if (lastAttributedThreadKey != null) {
            ActiveSession<A> session = threadedSessions.get(lastAttributedThreadKey);
            if (session != null) {
                appendLineToSession(session, content, lastAttributedThreadKey);
                return;
            }
        }

        if (unthreadedOverlapDepth > 0) {
            return;
        }

        if (unthreadedSession != null) {
            appendLineToSession(unthreadedSession, content, null);
        }
    }

    private void appendLineToSession(
            @NotNull ActiveSession<A> session,
            @NotNull String content,
            @Nullable String threadKey
    ) {
        if (session.lines.size() >= MAX_LINES_PER_SESSION) {
            // 超出安全上限，视为异常未闭合日志，丢弃该会话防止内存泄漏
            if (threadKey != null) {
                threadedSessions.remove(threadKey);
            } else if (unthreadedSession == session) {
                unthreadedSession = null;
            }
            onAnchorDiscarded.accept(session.anchor);
            return;
        }

        session.lines.add(content);
        session.lineDeltas.add(lineNumber - session.idLine);
        if (isClosingStepLine(content)) {
            session.sawClosingStep = true;
        }
    }

    private void finalizeLegacyOrDiscard(@NotNull ActiveSession<A> session) {
        if (session.sawClosingStep) {
            finalizeSession(session);
        } else {
            onAnchorDiscarded.accept(session.anchor);
        }
    }

    private void finalizeSession(@NotNull ActiveSession<A> session) {
        SqlToySqlExtractor.SqlCandidate candidate = extractor.extractCandidate(session.lines);
        if (candidate != null && !candidate.sql().isBlank()) {
            onReportCompleted.accept(new CompletedReport<>(
                    session.sqlId,
                    candidate.sql(),
                    session.anchor,
                    session.lineDeltas.get(candidate.firstLine())
            ));
        } else {
            onAnchorDiscarded.accept(session.anchor);
        }
    }

    private void evictOldestThreadedSessionIfFull() {
        if (threadedSessions.size() < MAX_ACTIVE_SESSIONS) {
            return;
        }
        Iterator<Map.Entry<String, ActiveSession<A>>> iterator = threadedSessions.entrySet().iterator();
        if (iterator.hasNext()) {
            ActiveSession<A> evicted = iterator.next().getValue();
            iterator.remove();
            onAnchorDiscarded.accept(evicted.anchor);
        }
    }

    private @Nullable String matchSqlIdLine(@NotNull String content) {
        for (SqlToyLogFormatRule rule : extractor.getRules()) {
            String sqlId = rule.matchSqlIdLine(content);
            if (sqlId != null) {
                return sqlId;
            }
        }
        return null;
    }

    private boolean isReportEndLine(@NotNull String content) {
        for (SqlToyLogFormatRule rule : extractor.getRules()) {
            if (rule.isReportEndLine(content)) {
                return true;
            }
        }
        return false;
    }

    private boolean isNewReportHeaderLine(@NotNull String content) {
        for (SqlToyLogFormatRule rule : extractor.getRules()) {
            if (rule.isNewReportHeaderLine(content)) {
                return true;
            }
        }
        return false;
    }

    private boolean isClosingStepLine(@NotNull String content) {
        for (SqlToyLogFormatRule rule : extractor.getRules()) {
            if (rule.parseStepLine(content).kind() == SqlToyLogFormatRule.StepKind.REPORT_CLOSING_STEP) {
                return true;
            }
        }
        return false;
    }

    private boolean isLikelySqlToyOrSqlLine(@NotNull String content) {
        String trimmed = content.trim();
        if (trimmed.isEmpty()) {
            return true;
        }
        for (SqlToyLogFormatRule rule : extractor.getRules()) {
            if (rule.isReportMetaLine(content)
                    || rule.parseStepLine(content).kind() != SqlToyLogFormatRule.StepKind.NONE
                    || rule.isStandaloneNonSqlLine(content)) {
                return true;
            }
        }
        return SqlToySqlExtractor.startsLikeSqlStatement(trimmed);
    }

    private static final class ActiveSession<A> {
        private final String sqlId;
        private final A anchor;
        private final int idLine;
        private final List<Integer> lineDeltas = new ArrayList<>();
        private final List<String> lines = new ArrayList<>();
        private boolean sawClosingStep;

        private ActiveSession(@NotNull String sqlId, @NotNull A anchor, int idLine) {
            this.sqlId = sqlId;
            this.anchor = anchor;
            this.idLine = idLine;
        }
    }
}
