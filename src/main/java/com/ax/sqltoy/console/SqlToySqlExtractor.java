package com.ax.sqltoy.console;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 从单次 SqlToy 执行报告的日志行中精确提取真正执行的完整 SQL。
 * <p>
 * 设计原则：
 * <ol>
 *     <li>通过可扩展的 {@link SqlToyLogFormatRule} 规则链兼容多个 SqlToy 版本；</li>
 *     <li>严格区分过程提示、参数列表（如 {@code p[0]=...}）、耗时统计与真正 SQL；</li>
 *     <li>保留已替换参数的原始 SQL 格式与换行，不进行参数二次替换或长度截断；</li>
 *     <li>无法可靠判断 SQL 边界时宁可返回 {@code null} 安全降级，绝不输出错误 SQL。</li>
 * </ol>
 *
 * @author ax
 * @date 2026-12-11
 */
public final class SqlToySqlExtractor {

    /**
     * 默认启用的多版本 SqlToy 日志识别规则链（按优先级从高到低排列）。
     */
    private static final List<SqlToyLogFormatRule> DEFAULT_RULES = List.of(
            new StandardSqlToyLogFormatRule(),
            new LegacySqlToyLogFormatRule()
    );

    /**
     * SQL 合法起始关键字模式（忽略前导注释与可选括号后匹配）。
     */
    private static final Pattern SQL_START_KEYWORD_PATTERN = Pattern.compile(
            "^(?:\\(\\s*)*(\\{?\\s*CALL|SELECT|WITH|INSERT|UPDATE|DELETE|MERGE|REPLACE|EXPLAIN|SHOW|TRUNCATE|CREATE|ALTER|DROP|VALUES)(?=$|\\s|\\(|\\*|/\\*)",
            Pattern.CASE_INSENSITIVE
    );

    /**
     * 仅作为装饰分隔线的注释行（不应作为 SQL 前置注释并入）。
     */
    private static final Pattern DECORATIVE_DASH_COMMENT_PATTERN = Pattern.compile(
            "^\\s*--\\s*[-=*_]{4,}\\s*$"
    );

    /**
     * 常见异常类名首行，避免异常报告文本混入 SQL。
     */
    private static final Pattern EXCEPTION_HEADER_PATTERN = Pattern.compile(
            "^\\s*(?:[a-zA-Z_$][\\w.$]*\\.)?[A-Z][\\w$]*(?:Exception|Error|Throwable)\\s*[:：].*$"
    );

    private static final Pattern WORD_AS = Pattern.compile("\\bAS\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern WORD_SET = Pattern.compile("\\bSET\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern WORD_FROM = Pattern.compile("\\bFROM\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern WORD_WHERE = Pattern.compile("\\bWHERE\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern WORD_INTO_OR_VALUES_OR_SELECT = Pattern.compile(
            "\\b(?:INTO|VALUES|SELECT|ALL|FIRST|SET)\\b",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern WORD_MERGE_CLAUSE = Pattern.compile(
            "\\b(?:INTO|USING)\\b",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern WORD_DML_OR_SELECT = Pattern.compile(
            "\\b(?:SELECT|INSERT|UPDATE|DELETE|MERGE)\\b",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern SELECT_PLAUSIBLE_TAIL = Pattern.compile(
            "^(?:DISTINCT|ALL|TOP|FIRST|SKIP|COUNT|\\*|[A-Za-z0-9_$\"'`\\[\\(:/@])",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern SQL_ID_COMMENT = Pattern.compile(
            "^\\s*/\\*\\s*id\\s*=\\s*[^\\s*]+\\s*\\*/\\s*",
            Pattern.CASE_INSENSITIVE
    );

    private final List<SqlToyLogFormatRule> rules;

    /**
     * 使用默认规则链创建 SQL 提取器。
     */
    public SqlToySqlExtractor() {
        this(DEFAULT_RULES);
    }

    /**
     * 使用自定义规则链创建 SQL 提取器。
     *
     * @param rules 日志格式识别规则链
     */
    public SqlToySqlExtractor(@NotNull List<SqlToyLogFormatRule> rules) {
        this.rules = List.copyOf(rules);
    }

    /**
     * 返回当前提取器使用的规则链。
     *
     * @return 不可变规则列表
     */
    public @NotNull List<SqlToyLogFormatRule> getRules() {
        return rules;
    }

    /**
     * 从单次执行报告收集到的全部有效行内容（不含 {@code /*对应sqlId:} 起点行与结束标记行）中提取完整 SQL。
     *
     * @param reportBodyLines 报告正文行列表（每行已剥离日志框架前缀，保留 SQL 原始缩进）
     * @return 提取到的完整 SQL；无法可靠提取或无有效 SQL 时返回 {@code null}
     */
    public @Nullable String extractSql(@NotNull List<String> reportBodyLines) {
        SqlCandidate candidate = extractCandidate(reportBodyLines);
        return candidate == null ? null : candidate.sql();
    }

    @Nullable SqlCandidate extractCandidate(@NotNull List<String> reportBodyLines) {
        if (reportBodyLines.isEmpty()) {
            return null;
        }

        List<SqlCandidate> candidates = new ArrayList<>();
        List<String> currentSqlLines = new ArrayList<>();
        List<String> pendingComments = new ArrayList<>();
        boolean collectingSql = false;
        boolean currentSqlIsCount = false;
        boolean nextSqlIsCount = false;

        int firstLine = 0;
        for (int index = 0; index < reportBodyLines.size(); index++) {
            String line = reportBodyLines.get(index);
            String trimmed = line.trim();

            // 1. 报告结束标记或元信息行：立即收束当前 SQL 并清空挂起注释
            if (isReportEndLine(line) || isReportMetaLine(line)) {
                flushCandidate(candidates, currentSqlLines, currentSqlIsCount, firstLine);
                collectingSql = false;
                pendingComments.clear();
                nextSqlIsCount = false;
                continue;
            }

            // 2. 过程描述 / 旧版标签行
            SqlToyLogFormatRule.StepMatch stepMatch = parseStepLine(line);
            if (stepMatch.kind() != SqlToyLogFormatRule.StepKind.NONE) {
                flushCandidate(candidates, currentSqlLines, currentSqlIsCount, firstLine);
                collectingSql = false;
                pendingComments.clear();

                if (stepMatch.kind() == SqlToyLogFormatRule.StepKind.INLINE_SQL
                        && stepMatch.inlineSql() != null) {
                    firstLine = index;
                    currentSqlLines.add(stepMatch.inlineSql());
                    collectingSql = true;
                    currentSqlIsCount = stepMatch.countStep();
                    nextSqlIsCount = false;
                } else if (stepMatch.kind() == SqlToyLogFormatRule.StepKind.EXPECT_NEXT_SQL) {
                    nextSqlIsCount = stepMatch.countStep();
                } else {
                    nextSqlIsCount = false;
                }
                continue;
            }

            // 3. 明确的独立非 SQL 行（参数列表、Java 异常堆栈、异常首行）
            if (isStandaloneNonSqlLine(line) || isExceptionHeaderLine(trimmed)) {
                flushCandidate(candidates, currentSqlLines, currentSqlIsCount, firstLine);
                collectingSql = false;
                pendingComments.clear();
                nextSqlIsCount = false;
                continue;
            }

            // 4. 正在收集多行 SQL：原样保留续行（含空行与原始缩进）
            if (collectingSql) {
                currentSqlLines.add(line);
                continue;
            }

            // 5. 尚未进入 SQL 正文：忽略纯空行
            if (trimmed.isEmpty()) {
                continue;
            }

            if (pendingComments.isEmpty()) {
                // ID 注释可能独占一行，正文与它之间也可能有空行。
                if (trimmed.startsWith("/*") && SQL_ID_COMMENT.matcher(trimmed).matches()) {
                    continue;
                }
                firstLine = index;
            }
            // 6. SQL 前置注释（如 Oracle Hint /*+ ... */ 或 -- 业务注释）暂存，紧跟真正 SQL 时一并保留
            if (isLeadingSqlCommentLine(trimmed)) {
                if (startsLikeSqlStatement(trimmed)) {
                    // 单行内即包含 /*+ HINT */ SELECT ...
                    currentSqlLines.addAll(pendingComments);
                    pendingComments.clear();
                    currentSqlLines.add(line);
                    collectingSql = true;
                    currentSqlIsCount = nextSqlIsCount;
                    nextSqlIsCount = false;
                } else {
                    pendingComments.add(line);
                }
                continue;
            }

            // 7. 匹配到合法 SQL 起始语句：开启新 SQL 收集
            if (startsLikeSqlStatement(trimmed)) {
                if (!pendingComments.isEmpty()) {
                    currentSqlLines.addAll(pendingComments);
                    pendingComments.clear();
                }
                currentSqlLines.add(line);
                collectingSql = true;
                currentSqlIsCount = nextSqlIsCount;
                nextSqlIsCount = false;
            } else {
                // 遇到普通非 SQL 文本行，丢弃此前暂存的孤立注释，防止把注释拼到无关后续内容上
                pendingComments.clear();
            }
        }

        flushCandidate(candidates, currentSqlLines, currentSqlIsCount, firstLine);
        return selectBestCandidate(candidates);
    }

    /**
     * 判断文本是否以合法 SQL 语句起始模式开头（允许前导 SQL 注释如 {@code /*+ ... *\/}）。
     *
     * @param text 待检测文本
     * @return 符合 SQL 起始特征时返回 true
     */
    public static boolean startsLikeSqlStatement(@NotNull String text) {
        String stripped = stripLeadingSqlComments(text);
        if (stripped.isEmpty()) {
            return false;
        }
        String scanHead = stripped.length() > 128 ? stripped.substring(0, 128) : stripped;
        return SQL_START_KEYWORD_PATTERN.matcher(scanHead).find();
    }

    /**
     * 对提取出的 SQL 候选做语法特征合理性核验，避免把恰好以英文关键字开头的普通日志误判为 SQL。
     *
     * @param sql 候选 SQL 文本
     * @return 符合合理 SQL 特征时返回 true
     */
    public static boolean isPlausibleSql(@NotNull String sql) {
        String stripped = stripLeadingSqlComments(sql).trim();
        if (stripped.isEmpty()) {
            return false;
        }

        String scanHead = stripped.length() > 128 ? stripped.substring(0, 128) : stripped;
        Matcher matcher = SQL_START_KEYWORD_PATTERN.matcher(scanHead);
        if (!matcher.find()) {
            return false;
        }

        String keyword = matcher.group(1).replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
        String afterKeyword = stripped.substring(matcher.end()).trim();
        if (afterKeyword.isEmpty()) {
            return false;
        }

        return switch (keyword) {
            case "SELECT" -> SELECT_PLAUSIBLE_TAIL.matcher(afterKeyword).find();
            case "WITH" -> WORD_AS.matcher(stripped).find() || WORD_DML_OR_SELECT.matcher(afterKeyword).find();
            case "INSERT", "REPLACE" -> WORD_INTO_OR_VALUES_OR_SELECT.matcher(afterKeyword).find();
            case "UPDATE" -> WORD_SET.matcher(afterKeyword).find();
            case "DELETE" -> WORD_FROM.matcher(afterKeyword).find() || WORD_WHERE.matcher(afterKeyword).find();
            case "MERGE" -> WORD_MERGE_CLAUSE.matcher(afterKeyword).find();
            case "CALL", "{CALL" -> !afterKeyword.isEmpty() && (Character.isLetterOrDigit(afterKeyword.charAt(0))
                    || afterKeyword.charAt(0) == '_'
                    || afterKeyword.charAt(0) == '"'
                    || afterKeyword.charAt(0) == '`');
            case "EXPLAIN", "SHOW", "TRUNCATE", "CREATE", "ALTER", "DROP", "VALUES" ->
                    SELECT_PLAUSIBLE_TAIL.matcher(afterKeyword).find();
            default -> false;
        };
    }

    private void flushCandidate(
            @NotNull List<SqlCandidate> candidates,
            @NotNull List<String> currentSqlLines,
            boolean countStep,
            int firstLine
    ) {
        if (currentSqlLines.isEmpty()) {
            return;
        }
        String joined = trimBlankEdgeLines(currentSqlLines);
        currentSqlLines.clear();
        if (!joined.isEmpty() && isPlausibleSql(joined)) {
            // 只剥离开头的 SqlToy ID 标记，保留 Hint、业务注释和 SQL 内部原文。
            joined = SQL_ID_COMMENT.matcher(joined).replaceFirst("");
            candidates.add(new SqlCandidate(joined, countStep, firstLine));
        }
    }

    private static @Nullable SqlCandidate selectBestCandidate(@NotNull List<SqlCandidate> candidates) {
        if (candidates.isEmpty()) {
            return null;
        }
        if (candidates.size() == 1) {
            return candidates.get(0);
        }
        // 分页场景可能先输出 count SQL、再输出主分页查询 SQL，优先返回最后一条非 count 的主业务 SQL。
        for (int i = candidates.size() - 1; i >= 0; i--) {
            SqlCandidate candidate = candidates.get(i);
            if (!candidate.countStep() && !looksLikePureCountSql(candidate.sql())) {
                return candidate;
            }
        }
        return candidates.get(candidates.size() - 1);
    }

    private static boolean looksLikePureCountSql(@NotNull String sql) {
        String stripped = stripLeadingSqlComments(sql).trim();
        String head = stripped.length() > 80 ? stripped.substring(0, 80) : stripped;
        return head.matches("(?is)^SELECT\\s+COUNT\\s*\\([^)]*\\)\\s+FROM\\b.*");
    }

    private static @NotNull String trimBlankEdgeLines(@NotNull List<String> lines) {
        int start = 0;
        int end = lines.size() - 1;
        while (start <= end && lines.get(start).trim().isEmpty()) {
            start++;
        }
        while (end >= start && lines.get(end).trim().isEmpty()) {
            end--;
        }
        if (start > end) {
            return "";
        }

        StringBuilder sb = new StringBuilder();
        for (int i = start; i <= end; i++) {
            if (i > start) {
                sb.append('\n');
            }
            sb.append(lines.get(i));
        }
        return sb.toString();
    }

    private boolean isReportEndLine(@NotNull String content) {
        for (SqlToyLogFormatRule rule : rules) {
            if (rule.isReportEndLine(content)) {
                return true;
            }
        }
        return false;
    }

    private boolean isReportMetaLine(@NotNull String content) {
        for (SqlToyLogFormatRule rule : rules) {
            if (rule.isReportMetaLine(content)) {
                return true;
            }
        }
        return false;
    }

    private @NotNull SqlToyLogFormatRule.StepMatch parseStepLine(@NotNull String content) {
        for (SqlToyLogFormatRule rule : rules) {
            SqlToyLogFormatRule.StepMatch match = rule.parseStepLine(content);
            if (match.kind() != SqlToyLogFormatRule.StepKind.NONE) {
                return match;
            }
        }
        return SqlToyLogFormatRule.StepMatch.NONE;
    }

    private boolean isStandaloneNonSqlLine(@NotNull String content) {
        for (SqlToyLogFormatRule rule : rules) {
            if (rule.isStandaloneNonSqlLine(content)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isExceptionHeaderLine(@NotNull String trimmed) {
        if (trimmed.isEmpty() || trimmed.length() > 256) {
            return false;
        }
        return EXCEPTION_HEADER_PATTERN.matcher(trimmed).matches();
    }

    private static boolean isLeadingSqlCommentLine(@NotNull String trimmed) {
        if (trimmed.startsWith("--")) {
            return !DECORATIVE_DASH_COMMENT_PATTERN.matcher(trimmed).matches();
        }
        if (trimmed.startsWith("/*")) {
            // 常规单行块注释或 Oracle Hint（报告元信息行已在前面被过滤）
            return trimmed.startsWith("/*+") || trimmed.contains("*/");
        }
        return false;
    }

    /**
     * 剥离文本开头连续的空白、单行 SQL 注释（{@code --}）和块注释（{@code /* ... *\/}）。
     *
     * @param text 原始文本
     * @return 剥离前导注释后的文本
     */
    static @NotNull String stripLeadingSqlComments(@NotNull String text) {
        int len = text.length();
        int idx = 0;
        while (idx < len) {
            while (idx < len && Character.isWhitespace(text.charAt(idx))) {
                idx++;
            }
            if (idx + 1 < len && text.charAt(idx) == '-' && text.charAt(idx + 1) == '-') {
                int newline = text.indexOf('\n', idx + 2);
                if (newline < 0) {
                    return "";
                }
                idx = newline + 1;
                continue;
            }
            if (idx + 1 < len && text.charAt(idx) == '/' && text.charAt(idx + 1) == '*') {
                int close = text.indexOf("*/", idx + 2);
                if (close < 0) {
                    return "";
                }
                idx = close + 2;
                continue;
            }
            break;
        }
        return idx == 0 ? text : text.substring(idx);
    }

    record SqlCandidate(@NotNull String sql, boolean countStep, int firstLine) {
    }
}
