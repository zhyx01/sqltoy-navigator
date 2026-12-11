package com.ax.sqltoy.console;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 标准 SqlToy（4.x / 5.x 主流版本）执行报告日志识别规则。
 * <p>
 * 典型日志结构：
 * <pre>
 * /*执行结果: 成功!
 * /*数据方言: oracle
 * /*执行类型: findPage
 * /*代码定位: java.lang.Thread.run[代码第:750 行]
 * /*对应sqlId: view_eqp_cache_all_list
 * 过程:1,过程提示:...
 * 过程:3,执行查询sql参数:p[0]=37500,p[1]=500
 * SELECT ... FROM ...
 * 过程:4,查询分页记录耗时:284毫秒
 * /*----------------完成执行报告输出----------------*\/
 * </pre>
 *
 * @author ax
 * @date 2026-12-11
 */
public final class StandardSqlToyLogFormatRule implements SqlToyLogFormatRule {

    private static final int HEAD_SCAN_LIMIT = 256;

    /**
     * 匹配 {@code /*对应sqlId: xxx} 与 SqlToy 6.x {@code /*|对应sqlId: xxx}（严格不匹配 {@code 执行sqlId:}）。
     */
    private static final Pattern SQL_ID_LINE_PATTERN = Pattern.compile(
            "^\\s*/\\*\\s*\\|?\\s*对应\\s*sql[_\\s]?id\\s*[:：]\\s*(.+?)\\s*(?:\\*/)?\\s*$",
            Pattern.CASE_INSENSITIVE
    );

    /**
     * 匹配报告结束标记：{@code /*----------------完成执行报告输出----------------*\/}
     * 与 SqlToy 6.x {@code /*|----------------------完成执行报告输出 ----------------------*\/} 等变体。
     */
    private static final Pattern REPORT_END_PATTERN = Pattern.compile(
            "^\\s*(?:/\\*\\s*\\|?)?\\s*[-=*]{4,}\\s*完成执行报告(?:输出)?\\s*[-=*]{4,}\\s*(?:\\*/)?\\s*$"
    );

    /**
     * 匹配新报告头部标记（不包含 {@code /*对应sqlId:}）。
     */
    private static final Pattern NEW_REPORT_HEADER_PATTERN = Pattern.compile(
            "^\\s*/\\*\\s*\\|?\\s*(?:[-=*]{4,}\\s*开始执行报告.*|(?:任\\s*务\\s*ID|执行结果|数据方言|执行类型|执行\\s*sql[_\\s]?id|开始执行|sql执行报告)\\s*[:：].*)$",
            Pattern.CASE_INSENSITIVE
    );

    /**
     * 匹配标准 SqlToy 报告元信息行（排除 Oracle Hint {@code /*+}）。
     */
    private static final Pattern REPORT_META_PATTERN = Pattern.compile(
            "^\\s*/\\*\\s*\\|?\\s*(?:[-=*]{4,}\\s*开始执行报告.*|(?:任\\s*务\\s*ID|执行结果|数据方言|执行类型|代码定位|对应\\s*sql[_\\s]?id|执行\\s*sql[_\\s]?id|" +
                    "执行耗时|执行总时长|sql参数|执行参数|查询结果|异常信息|错误提示|分页信息)\\s*[:：].*)$",
            Pattern.CASE_INSENSITIVE
    );

    /**
     * 匹配 {@code 过程:N,xxx} 与 SqlToy 6.x {@code /*|---- 过程: N,xxx----------------} 格式的过程行。
     */
    private static final Pattern STEP_LINE_PATTERN = Pattern.compile(
            "^\\s*(?:/\\*\\s*\\|\\s*[-=*]{2,}\\s*)?过程\\s*[:：]\\s*\\d+\\s*[,，]\\s*"
    );

    /**
     * 匹配 SqlToy 6.x 报告体内以 {@code /*|} 开头的缩进子行（如 {@code /*|     模拟入参后sql:...}、{@code /*|     sql参数: ...}）。
     */
    private static final Pattern V6_INDENTED_SUBLINE_PATTERN = Pattern.compile(
            "^\\s*/\\*\\|\\s+(.+)$"
    );

    /**
     * 匹配 SqlToy 6.x 模拟入参后 SQL / 内部 SQL 标签前缀。
     */
    private static final Pattern V6_SQL_VALUE_PREFIX_PATTERN = Pattern.compile(
            "^(?:模拟入参后\\s*sql|内部\\s*sql|最终执行\\s*sql|执行查询\\s*sql|执行\\s*sql)\\s*[:：]\\s*",
            Pattern.CASE_INSENSITIVE
    );

    /**
     * 匹配 SqlToy 6.x 非 SQL 缩进子行（参数说明、批量写提示等）。
     */
    private static final Pattern V6_NON_SQL_SUBLINE_PATTERN = Pattern.compile(
            "^(?:sql参数\\s*[:：]|执行参数\\s*[:：]|参数\\s*[:：]|save\\(All\\)\\|.*不输出sql执行参数).*$",
            Pattern.CASE_INSENSITIVE
    );

    /**
     * 匹配参数行内容（如 {@code p[0]=37500,p[1]=500} 或 {@code 无参数}）。
     */
    private static final Pattern PARAM_ASSIGNMENT_PATTERN = Pattern.compile(
            "^\\s*(?:p\\[\\d+]|param\\s*[:：]|参数\\s*[:：]|sql参数\\s*[:：]|执行参数\\s*[:：]|无参数|没有参数).*$",
            Pattern.CASE_INSENSITIVE
    );

    /**
     * 匹配 Java 异常堆栈行，避免异常报告把堆栈当成 SQL 续行。
     */
    private static final Pattern STACK_TRACE_LINE_PATTERN = Pattern.compile(
            "^\\s*(?:at\\s+[\\w.$]+\\([^\\r\\n)]*\\)|Caused by:\\s+.*|\\.\\.\\.\\s+\\d+\\s+more)\\s*$"
    );

    @Override
    public @Nullable String matchSqlIdLine(@NotNull String content) {
        if (content.length() > HEAD_SCAN_LIMIT) {
            return null;
        }
        Matcher matcher = SQL_ID_LINE_PATTERN.matcher(content);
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
        return REPORT_END_PATTERN.matcher(content).matches();
    }

    @Override
    public boolean isNewReportHeaderLine(@NotNull String content) {
        if (content.isEmpty()) {
            return false;
        }
        String head = headSlice(content);
        return NEW_REPORT_HEADER_PATTERN.matcher(head).matches();
    }

    @Override
    public boolean isReportMetaLine(@NotNull String content) {
        if (content.isEmpty()) {
            return false;
        }
        String trimmed = content.trim();
        // Oracle/MySQL Hint /*+ ... */ 属于有效 SQL 注释，绝不能误判为报告元信息。
        if (trimmed.startsWith("/*+")) {
            return false;
        }
        String head = headSlice(trimmed);
        return REPORT_META_PATTERN.matcher(head).matches();
    }

    @Override
    public @NotNull StepMatch parseStepLine(@NotNull String content) {
        String head = headSlice(content);

        // 先匹配 SqlToy 6.x 缩进子行（如 /*|     模拟入参后sql:... 或 /*|     sql参数: ...）
        Matcher v6SubMatcher = V6_INDENTED_SUBLINE_PATTERN.matcher(head);
        if (v6SubMatcher.find()) {
            int subStart = v6SubMatcher.start(1);
            String subFull = content.substring(subStart);
            String subHead = headSlice(subFull);
            if (V6_NON_SQL_SUBLINE_PATTERN.matcher(subHead).matches()) {
                return StepMatch.nonSql();
            }
            Matcher sqlPrefixMatcher = V6_SQL_VALUE_PREFIX_PATTERN.matcher(subHead);
            if (sqlPrefixMatcher.find()) {
                String remainder = subFull.substring(sqlPrefixMatcher.end()).trim();
                if (remainder.isEmpty()) {
                    return StepMatch.expectNextSql(false);
                }
                if (SqlToySqlExtractor.startsLikeSqlStatement(remainder)) {
                    return StepMatch.inlineSql(remainder, false);
                }
                return StepMatch.expectNextSql(false);
            }
        }

        Matcher stepMatcher = STEP_LINE_PATTERN.matcher(head);
        if (!stepMatcher.find()) {
            return StepMatch.NONE;
        }

        String body = stripTrailingDecorations(content.substring(stepMatcher.end()).trim());
        if (body.isEmpty()) {
            return StepMatch.nonSql();
        }

        int colonIndex = findFirstColon(body);
        String label = colonIndex >= 0 ? body.substring(0, colonIndex).trim() : body;
        String remainder = colonIndex >= 0 ? body.substring(colonIndex + 1).trim() : "";
        String lowerLabel = label.toLowerCase(Locale.ROOT);

        boolean countStep = isCountLabel(lowerLabel);

        // 1. 明确收尾过程（耗时、总时长、查询结果汇总等）
        if (isClosingLabel(lowerLabel)) {
            return StepMatch.closingStep();
        }

        // 2. 参数类过程行（例如：执行查询sql参数:p[0]=37500,p[1]=500）
        // 行本身绝不是 SQL，但紧随其后的下一行往往是真正执行的 SQL。
        if (isParamLabel(lowerLabel)) {
            return StepMatch.expectNextSql(countStep);
        }

        // 3. 过程提示 / 异常 / 缓存 / 分页提示等非 SQL 描述行
        if (isPromptOrInfoLabel(lowerLabel)) {
            return StepMatch.nonSql();
        }

        // 4. 显式 SQL 输出过程行（如：执行查询sql: SELECT ... / 最终执行sql: / 执行sql:）
        if (isSqlOutputLabel(lowerLabel)) {
            if (remainder.isEmpty()) {
                return StepMatch.expectNextSql(countStep);
            }
            if (SqlToySqlExtractor.startsLikeSqlStatement(remainder)) {
                return StepMatch.inlineSql(remainder, countStep);
            }
            return StepMatch.expectNextSql(countStep);
        }

        // 5. 其他未知过程行，默认视为非 SQL，确保不把过程描述当成 SQL
        return StepMatch.nonSql();
    }

    @Override
    public boolean isStandaloneNonSqlLine(@NotNull String content) {
        String head = headSlice(content);
        return PARAM_ASSIGNMENT_PATTERN.matcher(head).matches()
                || STACK_TRACE_LINE_PATTERN.matcher(head).matches();
    }

    private static @NotNull String headSlice(@NotNull String text) {
        return text.length() > HEAD_SCAN_LIMIT ? text.substring(0, HEAD_SCAN_LIMIT) : text;
    }

    private static @NotNull String stripTrailingDecorations(@NotNull String text) {
        int end = text.length();
        while (end > 0) {
            char c = text.charAt(end - 1);
            if (c == '-' || c == '=' || c == '*' || Character.isWhitespace(c)) {
                end--;
            } else {
                break;
            }
        }
        return end == text.length() ? text : text.substring(0, end);
    }

    private static int findFirstColon(@NotNull String text) {
        int ascii = text.indexOf(':');
        int fullWidth = text.indexOf('：');
        if (ascii < 0) {
            return fullWidth;
        }
        if (fullWidth < 0) {
            return ascii;
        }
        return Math.min(ascii, fullWidth);
    }

    private static boolean isCountLabel(@NotNull String lowerLabel) {
        return lowerLabel.contains("count")
                || lowerLabel.contains("总记录数")
                || lowerLabel.contains("记录总数");
    }

    private static boolean isClosingLabel(@NotNull String lowerLabel) {
        return lowerLabel.contains("执行总时长")
                || lowerLabel.contains("总耗时")
                || lowerLabel.contains("耗时")
                || lowerLabel.contains("查询结果")
                || lowerLabel.contains("执行结果")
                || lowerLabel.contains("影响记录");
    }

    private static boolean isParamLabel(@NotNull String lowerLabel) {
        return lowerLabel.contains("参数") || lowerLabel.contains("param");
    }

    private static boolean isPromptOrInfoLabel(@NotNull String lowerLabel) {
        return lowerLabel.contains("提示")
                || lowerLabel.contains("缓存")
                || lowerLabel.contains("异常")
                || lowerLabel.contains("错误")
                || lowerLabel.contains("error")
                || lowerLabel.contains("warn")
                || lowerLabel.contains("提取count");
    }

    private static boolean isSqlOutputLabel(@NotNull String lowerLabel) {
        return lowerLabel.contains("sql") || lowerLabel.contains("语句");
    }
}
