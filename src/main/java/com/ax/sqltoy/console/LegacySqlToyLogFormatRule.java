package com.ax.sqltoy.console;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 历史旧版及变体 SqlToy 日志格式兼容规则。
 * <p>
 * 覆盖不使用 {@code 过程:N,} 编号或注释前缀略有不同的旧版输出，例如：
 * <ul>
 *     <li>不带 {@code /*} 的 {@code 对应sqlId: xxx}</li>
 *     <li>{@code /*sql语句: SELECT ...}、{@code sql语句: SELECT ...}、{@code 最终执行sql: ...}</li>
 *     <li>{@code /*sql参数: ...}、{@code /*耗时: 15ms}、{@code 执行耗时: 15毫秒}</li>
 *     <li>变体结束分隔线（含英文 finish/end report 或纯横线完成执行报告）</li>
 * </ul>
 * 仍然严格排除 {@code 执行sqlId:} 行。
 *
 * @author ax
 * @date 2026-12-11
 */
public final class LegacySqlToyLogFormatRule implements SqlToyLogFormatRule {

    private static final int HEAD_SCAN_LIMIT = 256;

    /**
     * 兼容不带 {@code /*} 前缀的旧版 {@code 对应sqlId: xxx} 行（严格排除 {@code 执行sqlId:}）。
     */
    private static final Pattern LEGACY_SQL_ID_PATTERN = Pattern.compile(
            "^\\s*对应\\s*sql[_\\s]?id\\s*[:：]\\s*(.+?)\\s*$",
            Pattern.CASE_INSENSITIVE
    );

    /**
     * 兼容英文或其他变体结束分隔线。
     */
    private static final Pattern LEGACY_END_PATTERN = Pattern.compile(
            "^\\s*(?:/\\*)?\\s*[-=*]{4,}\\s*(?:finish|end)[^\\r\\n]{0,40}(?:report|sql)\\s*[-=*]{4,}\\s*(?:\\*/)?\\s*$",
            Pattern.CASE_INSENSITIVE
    );

    /**
     * 兼容旧版不带 {@code /*} 的报告头行（如 {@code 执行结果:}、{@code 执行sqlId:}、{@code 数据方言:}）。
     */
    private static final Pattern LEGACY_HEADER_PATTERN = Pattern.compile(
            "^\\s*(?:执行结果|数据方言|执行类型|执行\\s*sql[_\\s]?id)\\s*[:：].*$",
            Pattern.CASE_INSENSITIVE
    );

    /**
     * 兼容旧版带或不带 {@code /*} 的独立 SQL 标签行（例如 {@code /*sql语句:}、{@code 最终执行sql:}）。
     */
    private static final Pattern LEGACY_SQL_LABEL_PATTERN = Pattern.compile(
            "^\\s*(?:/\\*\\s*)?((?:最终|实际|当前|执行|查询|分页|count|统计)?\\s*(?:执行)?(?:查询)?\\s*(?:sql语句|sql|语句))\\s*[:：]\\s*",
            Pattern.CASE_INSENSITIVE
    );

    /**
     * 兼容旧版带或不带 {@code /*} 的参数/耗时/统计行。
     */
    private static final Pattern LEGACY_PARAM_LINE_PATTERN = Pattern.compile(
            "^\\s*(?:/\\*\\s*)?(?:执行)?(?:查询)?(?:count)?\\s*(?:sql)?(?:参数|params?)\\s*[:：].*$",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern LEGACY_CLOSING_LINE_PATTERN = Pattern.compile(
            "^\\s*(?:/\\*\\s*)?(?:执行总时长|执行耗时|查询耗时|耗时|总耗时|查询结果|分页总记录数|影响记录数?|执行时间)\\s*[:：].*$",
            Pattern.CASE_INSENSITIVE
    );

    @Override
    public @Nullable String matchSqlIdLine(@NotNull String content) {
        if (content.length() > HEAD_SCAN_LIMIT) {
            return null;
        }
        Matcher matcher = LEGACY_SQL_ID_PATTERN.matcher(content);
        if (!matcher.matches()) {
            return null;
        }
        String sqlId = matcher.group(1).trim();
        return sqlId.isEmpty() ? null : sqlId;
    }

    @Override
    public boolean isReportEndLine(@NotNull String content) {
        if (content.length() > HEAD_SCAN_LIMIT) {
            return false;
        }
        return LEGACY_END_PATTERN.matcher(content).matches();
    }

    @Override
    public boolean isNewReportHeaderLine(@NotNull String content) {
        if (content.isEmpty()) {
            return false;
        }
        return LEGACY_HEADER_PATTERN.matcher(headSlice(content)).matches();
    }

    @Override
    public boolean isReportMetaLine(@NotNull String content) {
        if (content.isEmpty()) {
            return false;
        }
        String trimmed = content.trim();
        if (trimmed.startsWith("/*+")) {
            return false;
        }
        String head = headSlice(trimmed);
        return LEGACY_HEADER_PATTERN.matcher(head).matches()
                || head.startsWith("代码定位:")
                || head.startsWith("代码定位：");
    }

    @Override
    public @NotNull StepMatch parseStepLine(@NotNull String content) {
        if (content.isEmpty()) {
            return StepMatch.NONE;
        }
        String head = headSlice(content);

        if (LEGACY_CLOSING_LINE_PATTERN.matcher(head).matches()) {
            return StepMatch.closingStep();
        }

        if (LEGACY_PARAM_LINE_PATTERN.matcher(head).matches()) {
            boolean countStep = head.toLowerCase(Locale.ROOT).contains("count");
            return StepMatch.expectNextSql(countStep);
        }

        Matcher sqlLabelMatcher = LEGACY_SQL_LABEL_PATTERN.matcher(head);
        if (sqlLabelMatcher.find()) {
            String label = sqlLabelMatcher.group(1).toLowerCase(Locale.ROOT);
            boolean countStep = label.contains("count") || label.contains("统计");
            String remainder = content.substring(sqlLabelMatcher.end()).trim();
            if (remainder.isEmpty()) {
                return StepMatch.expectNextSql(countStep);
            }
            if (SqlToySqlExtractor.startsLikeSqlStatement(remainder)) {
                return StepMatch.inlineSql(remainder, countStep);
            }
            return StepMatch.nonSql();
        }

        return StepMatch.NONE;
    }

    @Override
    public boolean isStandaloneNonSqlLine(@NotNull String content) {
        return false;
    }

    private static @NotNull String headSlice(@NotNull String text) {
        return text.length() > HEAD_SCAN_LIMIT ? text.substring(0, HEAD_SCAN_LIMIT) : text;
    }
}
