package com.ax.sqltoy.console;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 控制台单行日志的结构化表示，负责安全剥离常见日志框架前缀并提取线程标识。
 * <p>
 * 仅当行首严格符合日志框架格式（时间戳 / 日志级别 / 线程名 / 分隔符）时才剥离前缀，
 * 避免误伤纯 SQL 多行正文的缩进空格或字面量内容。
 *
 * @author ax
 * @date 2026-12-11
 */
public final class SqlToyConsoleLogLine {

    /**
     * 前缀检测的最大扫描窗口，避免对数万字符的超长单行 SQL 执行全行正则匹配。
     */
    private static final int PREFIX_SCAN_LIMIT = 320;

    /**
     * 常见 Spring Boot 2/3 / Logback / Log4j2 日志前缀：
     * 例1：2026-12-11 09:12:17.123  INFO 12345 --- [http-nio-8080-exec-1] o.s.s.SqlExecuteStat : xxx
     * 例2：2026-12-11T09:50:02.126+08:00 DEBUG 11780 --- [sqltoy-navigator-demo] [           main] org.sagacity.sqltoy.SqlExecuteStat : xxx
     * 例3：2026-12-11 09:12:17.123 INFO [pool-1-thread-1] org.sagacity.sqltoy.SqlExecuteStat - xxx
     * 例4：09:12:17.123 [main] DEBUG org.sagacity.sqltoy.SqlExecuteStat - xxx
     */
    private static final Pattern TIMESTAMP_LOG_PREFIX_PATTERN = Pattern.compile(
            "^\\s*(?:\\d{4}[-/]\\d{2}[-/]\\d{2}[T\\s])?\\d{2}:\\d{2}:\\d{2}(?:[.,]\\d{1,6})?(?:Z|[+-]\\d{2}:?\\d{2})?" +
                    "\\s+(?:(?:TRACE|DEBUG|INFO|WARN|ERROR|FATAL)\\s+)?" +
                    "(?:\\d+\\s+---\\s+)?" +
                    "(?:\\[[^\\]\\r\\n]{1,120}]\\s+)?(?:\\[([^\\]\\r\\n]{1,120})]\\s+)?" +
                    "(?:(?:TRACE|DEBUG|INFO|WARN|ERROR|FATAL)\\s+)?" +
                    "(?:[\\w.$\\-/()<>]{1,160}\\s*)?(?::|-|\\|)\\s?"
    );

    /**
     * 当 Spring Boot 2 仅包含单个 {@code [thread]} 中括号时，用于提取该线程名。
     */
    private static final Pattern SINGLE_BRACKET_THREAD_PATTERN = Pattern.compile(
            "\\[([^\\]\\r\\n]{1,120})]"
    );

    /**
     * 无时间戳但带明确线程名与日志级别的前缀：
     * 例：[http-nio-8080-exec-1] INFO SqlExecuteStat - xxx
     * 例：INFO [http-nio-8080-exec-1] SqlExecuteStat : xxx
     */
    private static final Pattern LEVEL_THREAD_PREFIX_PATTERN = Pattern.compile(
            "^\\s*(?:(?:TRACE|DEBUG|INFO|WARN|ERROR|FATAL)\\s+\\[([^\\]\\r\\n]{1,120})]" +
                    "|\\[([^\\]\\r\\n]{1,120})]\\s+(?:TRACE|DEBUG|INFO|WARN|ERROR|FATAL))" +
                    "(?:\\s+[\\w.$\\-/()<>]{1,160})?\\s*(?::|-|\\|)\\s?"
    );

    private final String rawLine;
    private final String content;
    private final @Nullable String threadKey;
    private final boolean hasLoggerPrefix;

    private SqlToyConsoleLogLine(
            @NotNull String rawLine,
            @NotNull String content,
            @Nullable String threadKey,
            boolean hasLoggerPrefix
    ) {
        this.rawLine = rawLine;
        this.content = content;
        this.threadKey = threadKey;
        this.hasLoggerPrefix = hasLoggerPrefix;
    }

    /**
     * 解析控制台中的单行原始日志文本（不含末尾换行符）。
     *
     * @param rawLine 原始行文本
     * @return 结构化日志行对象
     */
    public static @NotNull SqlToyConsoleLogLine parse(@NotNull String rawLine) {
        if (rawLine.isEmpty()) {
            return new SqlToyConsoleLogLine(rawLine, rawLine, null, false);
        }

        String scanHead = rawLine.length() > PREFIX_SCAN_LIMIT
                ? rawLine.substring(0, PREFIX_SCAN_LIMIT)
                : rawLine;

        Matcher timestampMatcher = TIMESTAMP_LOG_PREFIX_PATTERN.matcher(scanHead);
        if (timestampMatcher.find()) {
            String matchedPrefix = scanHead.substring(0, timestampMatcher.end());
            String thread = normalizeThread(timestampMatcher.group(1));
            if (thread == null) {
                thread = extractLastBracketThread(matchedPrefix);
            }
            String content = rawLine.substring(timestampMatcher.end());
            return new SqlToyConsoleLogLine(rawLine, content, thread, true);
        }

        Matcher levelThreadMatcher = LEVEL_THREAD_PREFIX_PATTERN.matcher(scanHead);
        if (levelThreadMatcher.find()) {
            String thread = normalizeThread(
                    levelThreadMatcher.group(1) != null ? levelThreadMatcher.group(1) : levelThreadMatcher.group(2)
            );
            String content = rawLine.substring(levelThreadMatcher.end());
            return new SqlToyConsoleLogLine(rawLine, content, thread, true);
        }

        return new SqlToyConsoleLogLine(rawLine, rawLine, null, false);
    }

    /**
     * 返回原始行文本。
     *
     * @return 原始行文本
     */
    public @NotNull String getRawLine() {
        return rawLine;
    }

    /**
     * 返回剥离日志框架前缀后的有效文本；若无日志前缀则与原始行完全一致（保留前导缩进）。
     *
     * @return 有效行内容
     */
    public @NotNull String getContent() {
        return content;
    }

    /**
     * 返回从日志前缀中提取的线程标识，无法识别时为 {@code null}。
     *
     * @return 线程标识或 {@code null}
     */
    public @Nullable String getThreadKey() {
        return threadKey;
    }

    /**
     * 当前行是否包含明确的日志框架头前缀。
     *
     * @return 包含日志框架前缀时返回 true
     */
    public boolean hasLoggerPrefix() {
        return hasLoggerPrefix;
    }

    private static @Nullable String normalizeThread(@Nullable String rawThread) {
        if (rawThread == null) {
            return null;
        }
        String trimmed = rawThread.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static @Nullable String extractLastBracketThread(@NotNull String prefix) {
        Matcher matcher = SINGLE_BRACKET_THREAD_PATTERN.matcher(prefix);
        String last = null;
        while (matcher.find()) {
            last = normalizeThread(matcher.group(1));
        }
        return last;
    }
}
