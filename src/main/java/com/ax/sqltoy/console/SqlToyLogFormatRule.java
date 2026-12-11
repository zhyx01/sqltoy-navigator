package com.ax.sqltoy.console;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * SqlToy 控制台日志格式识别规则接口。
 * <p>
 * 不同版本的 SqlToy 可以通过实现该接口独立扩展识别规则，避免与特定运行时版本耦合。
 *
 * @author ax
 * @date 2026-12-11
 */
public interface SqlToyLogFormatRule {

    /**
     * 过程行分类结果。
     */
    enum StepKind {
        /**
         * 不是当前规则识别的过程/标签行。
         */
        NONE,
        /**
         * 明确的非 SQL 过程行（如过程提示、缓存命中、影响行数等）。
         */
        NON_SQL,
        /**
         * 提示下一行大概率输出 SQL（如执行查询sql参数行、独立"最终执行sql:"标题行）。
         */
        EXPECT_NEXT_SQL,
        /**
         * 同行携带内联 SQL 文本的过程行（如"过程:1,执行查询sql: SELECT ..."）。
         */
        INLINE_SQL,
        /**
         * 明确表示报告进入收尾阶段的过程行（如执行总时长、查询结果汇总、耗时等）。
         */
        REPORT_CLOSING_STEP
    }

    /**
     * 过程行解析结果。
     *
     * @param kind      分类结果
     * @param inlineSql 当 {@code kind == INLINE_SQL} 时的内联 SQL 片段
     * @param countStep 该过程是否属于分页 count 查询步骤
     */
    record StepMatch(@NotNull StepKind kind, @Nullable String inlineSql, boolean countStep) {

        public static final StepMatch NONE = new StepMatch(StepKind.NONE, null, false);

        public static @NotNull StepMatch nonSql() {
            return new StepMatch(StepKind.NON_SQL, null, false);
        }

        public static @NotNull StepMatch expectNextSql(boolean countStep) {
            return new StepMatch(StepKind.EXPECT_NEXT_SQL, null, countStep);
        }

        public static @NotNull StepMatch inlineSql(@NotNull String sql, boolean countStep) {
            return new StepMatch(StepKind.INLINE_SQL, sql, countStep);
        }

        public static @NotNull StepMatch closingStep() {
            return new StepMatch(StepKind.REPORT_CLOSING_STEP, null, false);
        }
    }

    /**
     * 识别 {@code /*对应sqlId: xxx} 所在行，并提取对应的 sqlId。
     * <p>
     * 必须严格区分 {@code 对应sqlId:} 与日志首行的 {@code 执行sqlId:}，后者必须返回 {@code null}。
     *
     * @param content 剥离日志框架前缀后的行内容
     * @return 提取出的非空 sqlId；不匹配时返回 {@code null}
     */
    @Nullable String matchSqlIdLine(@NotNull String content);

    /**
     * 判断该行是否为 SqlToy 执行报告的结束标记（如 {@code /*----完成执行报告输出----*\/}）。
     *
     * @param content 剥离日志框架前缀后的行内容
     * @return 为结束标记时返回 true
     */
    boolean isReportEndLine(@NotNull String content);

    /**
     * 判断该行是否为一份新执行报告的头部元信息行（如 {@code /*执行结果:}、{@code /*执行sqlId:} 等）。
     *
     * @param content 剥离日志框架前缀后的行内容
     * @return 为新报告头时返回 true
     */
    boolean isNewReportHeaderLine(@NotNull String content);

    /**
     * 判断该行是否为报告元信息行（非 SQL 行，需排除 Oracle Hint {@code /*+}）。
     *
     * @param content 剥离日志框架前缀后的行内容
     * @return 为报告元信息行时返回 true
     */
    boolean isReportMetaLine(@NotNull String content);

    /**
     * 解析报告体内的过程描述或标签行。
     *
     * @param content 剥离日志框架前缀后的行内容
     * @return 过程行分类及附加信息
     */
    @NotNull StepMatch parseStepLine(@NotNull String content);

    /**
     * 判断该行是否为明确的非 SQL 独立行（例如参数列表 {@code p[0]=...}、Java 异常堆栈行等）。
     *
     * @param content 剥离日志框架前缀后的行内容
     * @return 为非 SQL 独立行时返回 true
     */
    boolean isStandaloneNonSqlLine(@NotNull String content);
}
