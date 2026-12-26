package com.ax.sqltoy.console;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * {@link SqlToySqlExtractor} 与多版本 {@link SqlToyLogFormatRule} 单元测试。
 *
 * @author ax
 * @date 2026-12-11
 */
public class SqlToySqlExtractorTest {

    private final SqlToySqlExtractor extractor = new SqlToySqlExtractor();

    @Test
    public void testIdMarkerAndSelectedPhysicalLine() {
        var result = extractor.extractCandidate(List.of(
                "/*|     模拟入参后sql:/* id=page */ SELECT COUNT(1) FROM orders",
                "/*|     sql参数: p[0]=42",
                "/*|     模拟入参后sql:/* id=page */ /*+ INDEX(o idx) */ SELECT o.id",
                "    FROM orders o WHERE o.id = 42",
                "/*|     sql参数: p[0]=42"
        ));
        assertNotNull(result);
        assertEquals(2, result.firstLine());
        assertEquals("/*+ INDEX(o idx) */ SELECT o.id\n    FROM orders o WHERE o.id = 42", result.sql());
        assertEquals("SELECT /* id=untouched */ 1", extractor.extractSql(List.of("SELECT /* id=untouched */ 1")));
        var separate = extractor.extractCandidate(List.of("/* id=page */", "", "SELECT 1"));
        assertNotNull(separate);
        assertEquals(2, separate.firstLine());
        assertEquals("SELECT 1", separate.sql());
        assertEquals("/* business */ SELECT 1", extractor.extractSql(List.of("/* business */ SELECT 1")));
    }

    @Test
    public void testStandardReportExtractionAndSqlIdAnchorRule() {
        StandardSqlToyLogFormatRule standardRule = new StandardSqlToyLogFormatRule();

        // 严格只匹配 /*对应sqlId:，绝不匹配 /*执行结果: 或 /*执行sqlId:
        assertNull(standardRule.matchSqlIdLine("/*执行结果: 成功!"));
        assertNull(standardRule.matchSqlIdLine("/*执行sqlId: view_eqp_cache_all_list"));
        assertNull(standardRule.matchSqlIdLine("执行sqlId: view_eqp_cache_all_list"));
        assertEquals("view_eqp_cache_all_list",
                standardRule.matchSqlIdLine("/*对应sqlId: view_eqp_cache_all_list"));
        assertEquals("view_eqp_cache_all_list",
                standardRule.matchSqlIdLine("/* 对应sqlId：view_eqp_cache_all_list */"));

        List<String> body = List.of(
                "过程:1,过程提示:分页优化条件命中，从缓存中获得总记录数:49632!",
                "过程:2,过程提示:分页查询提取count数为:49632",
                "过程:3,执行查询sql参数:p[0]=37500,p[1]=500",
                "SELECT EMP.RAWID, EMP.LOCATION_RAWID",
                "FROM EMP",
                "WHERE EMP.STATUS = 1",
                "ORDER BY EMP.CREATE_TIME DESC",
                "过程:4,查询分页记录耗时:284毫秒",
                "过程:5,查询结果:分页总记录数:49632条，取得本页记录数:500条!",
                "过程:6,执行总时长:287毫秒!"
        );

        String expected = String.join("\n",
                "SELECT EMP.RAWID, EMP.LOCATION_RAWID",
                "FROM EMP",
                "WHERE EMP.STATUS = 1",
                "ORDER BY EMP.CREATE_TIME DESC"
        );
        assertEquals(expected, extractor.extractSql(body));
    }

    @Test
    public void testSingleLineAndInlineStepSql() {
        List<String> inlineBody = List.of(
                "过程:1,执行查询sql: SELECT id, name FROM sys_user WHERE status = 1",
                "过程:2,执行参数:p[0]=1",
                "过程:3,执行总时长:12毫秒!"
        );
        assertEquals("SELECT id, name FROM sys_user WHERE status = 1", extractor.extractSql(inlineBody));

        List<String> finalSqlBody = List.of(
                "过程:1,最终执行sql: UPDATE sys_user SET status = 0 WHERE id = 1001",
                "过程:2,影响记录数:1条",
                "过程:3,执行总时长:8毫秒!"
        );
        assertEquals("UPDATE sys_user SET status = 0 WHERE id = 1001", extractor.extractSql(finalSqlBody));
    }

    @Test
    public void testLegacySqlToyLogFormats() {
        LegacySqlToyLogFormatRule legacyRule = new LegacySqlToyLogFormatRule();
        assertEquals("legacy_query_order", legacyRule.matchSqlIdLine("对应sqlId: legacy_query_order"));
        assertNull(legacyRule.matchSqlIdLine("执行sqlId: legacy_query_order"));

        List<String> legacyBody = List.of(
                "/*sql语句:",
                "SELECT o.order_no, o.amount",
                "  FROM t_order o",
                " WHERE o.user_id = 88",
                "/*sql参数: [88]",
                "/*耗时: 15ms"
        );
        String expected = String.join("\n",
                "SELECT o.order_no, o.amount",
                "  FROM t_order o",
                " WHERE o.user_id = 88"
        );
        assertEquals(expected, extractor.extractSql(legacyBody));

        List<String> legacyInlineBody = List.of(
                "sql语句: DELETE FROM t_temp_log WHERE create_time < '2026-01-01'",
                "sql参数: p[0]='2026-01-01'",
                "执行耗时: 23毫秒"
        );
        assertEquals("DELETE FROM t_temp_log WHERE create_time < '2026-01-01'",
                extractor.extractSql(legacyInlineBody));
    }

    @Test
    public void testVeryLongSqlNotTruncated() {
        StringBuilder longSelect = new StringBuilder("SELECT ");
        for (int i = 0; i < 1500; i++) {
            if (i > 0) {
                longSelect.append(", ");
            }
            longSelect.append("col_").append(i).append(" AS alias_column_").append(i);
        }
        longSelect.append(" FROM very_wide_table WHERE tenant_id = 999");
        assertTrue(longSelect.length() > 35_000);

        List<String> body = List.of(
                "过程:1,执行查询sql参数:p[0]=999",
                longSelect.toString(),
                "过程:2,执行总时长:50毫秒!"
        );
        String extracted = extractor.extractSql(body);
        assertEquals(longSelect.toString(), extracted);
    }

    @Test
    public void testOracleMySqlAndPostgresDialects() {
        // Oracle: Hint + MERGE + 分页 ROWNUM
        List<String> oracleBody = List.of(
                "过程:1,执行查询sql参数:p[0]=10,p[1]=20",
                "/*+ INDEX(t idx_emp_status) */",
                "SELECT * FROM (",
                "    SELECT ROWNUM RN, T.* FROM (",
                "        SELECT ID, NAME FROM T_EMP t WHERE STATUS = 1",
                "    ) T WHERE ROWNUM <= 20",
                ") WHERE RN > 10",
                "过程:2,执行总时长:30毫秒!"
        );
        String oracleSql = extractor.extractSql(oracleBody);
        assertNotNull(oracleSql);
        assertTrue(oracleSql.startsWith("/*+ INDEX(t idx_emp_status) */\nSELECT * FROM ("));
        assertTrue(oracleSql.endsWith(") WHERE RN > 10"));

        // Oracle MERGE
        List<String> oracleMerge = List.of(
                "过程:1,执行sql参数:p[0]=1",
                "MERGE INTO t_target tgt",
                "USING (SELECT 1 AS id, 'ok' AS val FROM DUAL) src",
                "ON (tgt.id = src.id)",
                "WHEN MATCHED THEN UPDATE SET tgt.val = src.val",
                "WHEN NOT MATCHED THEN INSERT (id, val) VALUES (src.id, src.val)",
                "过程:2,执行总时长:14毫秒!"
        );
        String mergeSql = extractor.extractSql(oracleMerge);
        assertNotNull(mergeSql);
        assertTrue(mergeSql.startsWith("MERGE INTO t_target tgt"));

        // MySQL: 反引号 + INSERT ON DUPLICATE KEY UPDATE
        List<String> mysqlBody = List.of(
                "过程:1,执行sql参数:p[0]='alice',p[1]=1",
                "INSERT INTO `sys_user` (`name`, `status`)",
                "VALUES ('alice', 1)",
                "ON DUPLICATE KEY UPDATE `status` = VALUES(`status`)",
                "过程:2,执行总时长:5毫秒!"
        );
        String mysqlSql = extractor.extractSql(mysqlBody);
        assertEquals(
                "INSERT INTO `sys_user` (`name`, `status`)\nVALUES ('alice', 1)\nON DUPLICATE KEY UPDATE `status` = VALUES(`status`)",
                mysqlSql
        );

        // PostgreSQL: WITH RECURSIVE + ::jsonb + RETURNING
        List<String> pgBody = List.of(
                "过程:1,执行查询sql参数:p[0]=1",
                "-- 递归查询部门树",
                "WITH RECURSIVE dept_tree AS (",
                "    SELECT id, parent_id, meta::jsonb FROM sys_dept WHERE id = 1",
                "    UNION ALL",
                "    SELECT d.id, d.parent_id, d.meta::jsonb FROM sys_dept d JOIN dept_tree dt ON d.parent_id = dt.id",
                ")",
                "SELECT * FROM dept_tree LIMIT 100 OFFSET 0",
                "过程:2,执行总时长:18毫秒!"
        );
        String pgSql = extractor.extractSql(pgBody);
        assertNotNull(pgSql);
        assertTrue(pgSql.startsWith("-- 递归查询部门树\nWITH RECURSIVE dept_tree AS ("));
        assertTrue(pgSql.endsWith("SELECT * FROM dept_tree LIMIT 100 OFFSET 0"));
    }

    @Test
    public void testFindPagePrefersMainQueryOverCountQuery() {
        List<String> body = List.of(
                "过程:1,执行count查询sql参数:p[0]=1",
                "SELECT COUNT(1) FROM T_ORDER WHERE STATUS = 1",
                "过程:2,分页查询提取count数为:128",
                "过程:3,执行查询sql参数:p[0]=1,p[1]=0,p[2]=20",
                "SELECT ID, ORDER_NO FROM T_ORDER WHERE STATUS = 1 ORDER BY ID DESC LIMIT 20 OFFSET 0",
                "过程:4,查询分页记录耗时:16毫秒"
        );
        assertEquals(
                "SELECT ID, ORDER_NO FROM T_ORDER WHERE STATUS = 1 ORDER BY ID DESC LIMIT 20 OFFSET 0",
                extractor.extractSql(body)
        );
    }

    @Test
    public void testRejectsNonSqlHintsParamsAndFalsePositives() {
        // 仅含过程描述与参数（即便包含 SELECT / UPDATE 字样），不应误判为 SQL
        List<String> nonSqlBody = List.of(
                "过程:1,过程提示:本次命中SELECT缓存，跳过数据库执行",
                "过程:2,执行查询sql参数:p[0]=SELECT_ALL,p[1]=UPDATE",
                "p[0]=SELECT * FROM FAKE",
                "Update failed because cache expired",
                "过程:3,执行总时长:2毫秒!"
        );
        assertNull(extractor.extractSql(nonSqlBody));
    }

    @Test
    public void testExcludesJavaStackTraceFromSql() {
        List<String> bodyWithError = List.of(
                "过程:1,执行查询sql参数:p[0]=1",
                "SELECT id FROM broken_table WHERE id = 1",
                "java.sql.SQLSyntaxErrorException: ORA-00942: table or view does not exist",
                "\tat oracle.jdbc.driver.T4CTTIoer11.processError(T4CTTIoer11.java:509)",
                "\t... 24 more",
                "过程:2,执行总时长:9毫秒!"
        );
        assertEquals("SELECT id FROM broken_table WHERE id = 1", extractor.extractSql(bodyWithError));
    }

    @Test
    public void testLogLinePrefixParsingPreservesSqlIndentation() {
        SqlToyConsoleLogLine springBootLine = SqlToyConsoleLogLine.parse(
                "2026-12-11 09:12:17.123  INFO 12345 --- [http-nio-8080-exec-1] o.s.s.SqlExecuteStat : /*对应sqlId: q_demo"
        );
        assertTrue(springBootLine.hasLoggerPrefix());
        assertEquals("http-nio-8080-exec-1", springBootLine.getThreadKey());
        assertEquals("/*对应sqlId: q_demo", springBootLine.getContent());

        SqlToyConsoleLogLine springBoot3Line = SqlToyConsoleLogLine.parse(
                "2026-12-11T09:50:02.126+08:00 DEBUG 11780 --- [sqltoy-navigator-demo] [           main] org.sagacity.sqltoy.SqlExecuteStat       : /*|对应sqlId: user_list"
        );
        assertTrue(springBoot3Line.hasLoggerPrefix());
        assertEquals("main", springBoot3Line.getThreadKey());
        assertEquals("/*|对应sqlId: user_list", springBoot3Line.getContent());

        SqlToyConsoleLogLine indentedSqlLine = SqlToyConsoleLogLine.parse("    AND create_time >= '2026-12-11 09:00:00'");
        assertFalse(indentedSqlLine.hasLoggerPrefix());
        assertNull(indentedSqlLine.getThreadKey());
        assertEquals("    AND create_time >= '2026-12-11 09:00:00'", indentedSqlLine.getContent());
    }

    @Test
    public void testParenthesizedUnionSql() {
        List<String> body = Arrays.asList(
                "过程:1,执行查询sql参数:无参数",
                "(SELECT id FROM t_a WHERE status = 1)",
                "UNION ALL",
                "(SELECT id FROM t_b WHERE status = 1)",
                "过程:2,执行总时长:7毫秒!"
        );
        assertEquals(
                "(SELECT id FROM t_a WHERE status = 1)\nUNION ALL\n(SELECT id FROM t_b WHERE status = 1)",
                extractor.extractSql(body)
        );
    }

    @Test
    public void testSqlToy6PipeStyleReportFormat() {
        StandardSqlToyLogFormatRule rule = new StandardSqlToyLogFormatRule();
        assertEquals("user_list", rule.matchSqlIdLine("/*|对应sqlId: user_list"));
        assertTrue(rule.isNewReportHeaderLine(
                "/*|----------------------开始执行报告输出 --------------------------------------------------*/"));
        assertTrue(rule.isReportEndLine(
                "/*|----------------------完成执行报告输出 --------------------------------------------------*/"));

        List<String> v6Body = List.of(
                "/*|---- 过程: 1,执行分页count查询----------------",
                "/*|     模拟入参后sql:SELECT COUNT(1) FROM demo_user u WHERE u.status = 1",
                "/*|     sql参数: p[0]=1",
                "/*|---- 过程: 2,执行分页记录查询----------------",
                "/*|     模拟入参后sql:SELECT u.id,",
                "       u.user_name,",
                "       u.email",
                "FROM demo_user u",
                "WHERE u.status = 1",
                "ORDER BY u.id ASC LIMIT 10 OFFSET 0",
                "/*|     sql参数: p[0]=1",
                "/*|---- 过程: 3,执行总时长:8毫秒!"
        );
        String expected = String.join("\n",
                "SELECT u.id,",
                "       u.user_name,",
                "       u.email",
                "FROM demo_user u",
                "WHERE u.status = 1",
                "ORDER BY u.id ASC LIMIT 10 OFFSET 0"
        );
        assertEquals(expected, extractor.extractSql(v6Body));
    }
}
