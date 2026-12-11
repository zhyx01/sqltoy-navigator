package com.ax.sqltoy.console;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * {@link SqlToyReportSessionTracker} 单元测试：验证单次报告绑定、多次连续执行、
 * 多线程交错关联、不可靠交错安全降级、未结束报告、空 SQL 及清空重置逻辑。
 *
 * @author ax
 * @date 2026-12-11
 */
public class SqlToyReportSessionTrackerTest {

    @Test
    public void testSameSqlIdExecutedMultipleTimesBindsSeparately() {
        List<SqlToyReportSessionTracker.CompletedReport<Integer>> completed = new ArrayList<>();
        SqlToyReportSessionTracker<Integer> tracker = new SqlToyReportSessionTracker<>(
                new SqlToySqlExtractor(),
                completed::add,
                anchor -> {
                }
        );

        feedLines(tracker, List.of(
                "/*执行结果: 成功!",
                "/*执行sqlId: view_user_list",
                "/*对应sqlId: view_user_list",
                "过程:1,执行查询sql参数:p[0]=1",
                "SELECT * FROM sys_user WHERE id = 1",
                "过程:2,执行总时长:5毫秒!",
                "/*----------------完成执行报告输出----------------*/",
                "/*执行结果: 成功!",
                "/*对应sqlId: view_user_list",
                "过程:1,执行查询sql参数:p[0]=2",
                "SELECT * FROM sys_user WHERE id = 2",
                "过程:2,执行总时长:6毫秒!",
                "/*----------------完成执行报告输出----------------*/"
        ));

        assertEquals(2, completed.size());
        // 第一份报告绑定第 2 行（0-based）/*对应sqlId:，而非 /*执行结果:（0）或 /*执行sqlId:（1）
        assertEquals(Integer.valueOf(2), completed.get(0).anchor());
        assertEquals("view_user_list", completed.get(0).sqlId());
        assertEquals("SELECT * FROM sys_user WHERE id = 1", completed.get(0).sql());

        // 第二份报告绑定第 8 行 /*对应sqlId:，各自持有独立 SQL，不互相覆盖
        assertEquals(Integer.valueOf(8), completed.get(1).anchor());
        assertEquals("view_user_list", completed.get(1).sqlId());
        assertEquals("SELECT * FROM sys_user WHERE id = 2", completed.get(1).sql());
    }

    @Test
    public void testConcurrentInterleavedThreadsSameSqlIdNoCrossTalk() {
        List<SqlToyReportSessionTracker.CompletedReport<Integer>> completed = new ArrayList<>();
        SqlToyReportSessionTracker<Integer> tracker = new SqlToyReportSessionTracker<>(
                new SqlToySqlExtractor(),
                completed::add,
                anchor -> {
                }
        );

        feedLines(tracker, List.of(
                "2026-12-11 09:00:01.100 INFO [http-nio-8080-exec-1] SqlExecuteStat : /*执行结果: 成功!",
                "2026-12-11 09:00:01.101 INFO [http-nio-8080-exec-1] SqlExecuteStat : /*对应sqlId: query_order",
                "2026-12-11 09:00:01.102 INFO [http-nio-8080-exec-2] SqlExecuteStat : /*执行结果: 成功!",
                "2026-12-11 09:00:01.103 INFO [http-nio-8080-exec-2] SqlExecuteStat : /*对应sqlId: query_order",
                "2026-12-11 09:00:01.104 INFO [http-nio-8080-exec-1] SqlExecuteStat : 过程:1,执行查询sql参数:p[0]=1001",
                "2026-12-11 09:00:01.105 INFO [http-nio-8080-exec-1] SqlExecuteStat : SELECT * FROM t_order",
                "WHERE id = 1001",
                "2026-12-11 09:00:01.106 INFO [http-nio-8080-exec-3] com.demo.OrderService : unrelated business log",
                "2026-12-11 09:00:01.107 INFO [http-nio-8080-exec-2] SqlExecuteStat : 过程:1,执行查询sql参数:p[0]=2002",
                "2026-12-11 09:00:01.108 INFO [http-nio-8080-exec-2] SqlExecuteStat : SELECT * FROM t_order WHERE id = 2002",
                "2026-12-11 09:00:01.109 INFO [http-nio-8080-exec-2] SqlExecuteStat : /*----------------完成执行报告输出----------------*/",
                "2026-12-11 09:00:01.110 INFO [http-nio-8080-exec-1] SqlExecuteStat : 过程:2,执行总时长:15毫秒!",
                "2026-12-11 09:00:01.111 INFO [http-nio-8080-exec-1] SqlExecuteStat : /*----------------完成执行报告输出----------------*/"
        ));

        assertEquals(2, completed.size());
        // 线程 2 先结束，绑定第 3 行
        assertEquals(Integer.valueOf(3), completed.get(0).anchor());
        assertEquals("SELECT * FROM t_order WHERE id = 2002", completed.get(0).sql());

        // 线程 1 后结束，绑定第 1 行，且完整保留了多行 SQL 且未混入 exec-3 业务日志
        assertEquals(Integer.valueOf(1), completed.get(1).anchor());
        assertEquals("SELECT * FROM t_order\nWHERE id = 1001", completed.get(1).sql());
    }

    @Test
    public void testUnthreadedAmbiguousOverlapSafelyDegradesAndRecovers() {
        List<SqlToyReportSessionTracker.CompletedReport<Integer>> completed = new ArrayList<>();
        List<Integer> discarded = new ArrayList<>();
        SqlToyReportSessionTracker<Integer> tracker = new SqlToyReportSessionTracker<>(
                new SqlToySqlExtractor(),
                completed::add,
                discarded::add
        );

        feedLines(tracker, List.of(
                "/*对应sqlId: overlap_a",
                "过程:1,执行查询sql参数:p[0]=1",
                "/*对应sqlId: overlap_b",
                "SELECT * FROM table_a WHERE id = 1",
                "SELECT * FROM table_b WHERE id = 2",
                "/*----------------完成执行报告输出----------------*/",
                "/*----------------完成执行报告输出----------------*/",
                // 重叠窗口结束后，后续正常报告必须自动恢复
                "/*对应sqlId: normal_after_overlap",
                "过程:1,执行查询sql参数:p[0]=3",
                "SELECT * FROM table_c WHERE id = 3",
                "/*----------------完成执行报告输出----------------*/"
        ));

        // 前两份无法可靠归属的交错报告被安全降级丢弃，仅恢复后的 normal_after_overlap 产出结果
        assertEquals(2, discarded.size());
        assertEquals(1, completed.size());
        assertEquals("normal_after_overlap", completed.get(0).sqlId());
        assertEquals("SELECT * FROM table_c WHERE id = 3", completed.get(0).sql());
    }

    @Test
    public void testIncompleteReportDoesNotEmitPrematurely() {
        List<SqlToyReportSessionTracker.CompletedReport<Integer>> completed = new ArrayList<>();
        SqlToyReportSessionTracker<Integer> tracker = new SqlToyReportSessionTracker<>(
                new SqlToySqlExtractor(),
                completed::add,
                anchor -> {
                }
        );

        feedLines(tracker, List.of(
                "/*对应sqlId: pending_sql",
                "过程:1,执行查询sql参数:p[0]=1",
                "SELECT id, name FROM t_user"
        ));

        assertTrue(completed.isEmpty());
        assertEquals(1, tracker.getActiveSessionCount());

        // 补齐剩余 SQL 和结束标记后才触发产出完整 SQL
        feedLines(tracker, List.of(
                "WHERE id = 1",
                "/*----------------完成执行报告输出----------------*/"
        ), 3);

        assertEquals(1, completed.size());
        assertEquals("SELECT id, name FROM t_user\nWHERE id = 1", completed.get(0).sql());
        assertEquals(0, tracker.getActiveSessionCount());
    }

    @Test
    public void testEmptySqlReportDoesNotEmitAndDiscardsAnchor() {
        List<SqlToyReportSessionTracker.CompletedReport<Integer>> completed = new ArrayList<>();
        AtomicInteger discardedCount = new AtomicInteger();
        SqlToyReportSessionTracker<Integer> tracker = new SqlToyReportSessionTracker<>(
                new SqlToySqlExtractor(),
                completed::add,
                anchor -> discardedCount.incrementAndGet()
        );

        feedLines(tracker, List.of(
                "/*对应sqlId: empty_sql_report",
                "过程:1,过程提示:命中缓存，无需访问数据库",
                "过程:2,执行总时长:1毫秒!",
                "/*----------------完成执行报告输出----------------*/"
        ));

        assertTrue(completed.isEmpty());
        assertEquals(1, discardedCount.get());
    }

    @Test
    public void testClearAndPruneResetStateProperly() {
        List<SqlToyReportSessionTracker.CompletedReport<Integer>> completed = new ArrayList<>();
        AtomicInteger discardedCount = new AtomicInteger();
        SqlToyReportSessionTracker<Integer> tracker = new SqlToyReportSessionTracker<>(
                new SqlToySqlExtractor(),
                completed::add,
                anchor -> discardedCount.incrementAndGet()
        );

        feedLines(tracker, List.of(
                "/*对应sqlId: interrupted_before_clear",
                "SELECT * FROM old_table"
        ));
        assertEquals(1, tracker.getActiveSessionCount());

        // 模拟控制台清空
        tracker.clear();
        assertEquals(0, tracker.getActiveSessionCount());
        assertEquals(1, discardedCount.get());

        // 清空后重新输出报告应完全正常工作
        feedLines(tracker, List.of(
                "/*对应sqlId: fresh_after_clear",
                "SELECT * FROM fresh_table WHERE id = 9",
                "/*----------------完成执行报告输出----------------*/"
        ));
        assertEquals(1, completed.size());
        assertEquals("fresh_after_clear", completed.get(0).sqlId());
        assertEquals("SELECT * FROM fresh_table WHERE id = 9", completed.get(0).sql());

        // 模拟环形缓冲区裁切导致活跃会话锚点失效
        feedLines(tracker, List.of(
                "/*对应sqlId: evicted_by_buffer",
                "SELECT * FROM evicted_table"
        ));
        assertEquals(1, tracker.getActiveSessionCount());
        tracker.pruneInvalidAnchors(anchor -> false);
        assertEquals(0, tracker.getActiveSessionCount());
        assertEquals(2, discardedCount.get());
    }

    @Test
    public void testLegacySequentialReportWithoutExplicitEndMarker() {
        List<SqlToyReportSessionTracker.CompletedReport<Integer>> completed = new ArrayList<>();
        SqlToyReportSessionTracker<Integer> tracker = new SqlToyReportSessionTracker<>(
                new SqlToySqlExtractor(),
                completed::add,
                anchor -> {
                }
        );

        feedLines(tracker, List.of(
                "/*对应sqlId: legacy_first",
                "sql语句: SELECT id FROM t_first WHERE flag = 1",
                "执行耗时: 12毫秒",
                // 新报告开始，前一份已有明确耗时收尾，安全闭合
                "/*执行结果: 成功!",
                "/*对应sqlId: legacy_second",
                "sql语句: SELECT id FROM t_second WHERE flag = 2",
                "/*----------------完成执行报告输出----------------*/"
        ));

        assertEquals(2, completed.size());
        assertEquals("legacy_first", completed.get(0).sqlId());
        assertEquals("SELECT id FROM t_first WHERE flag = 1", completed.get(0).sql());
        assertEquals("legacy_second", completed.get(1).sqlId());
        assertEquals("SELECT id FROM t_second WHERE flag = 2", completed.get(1).sql());
    }

    private static void feedLines(SqlToyReportSessionTracker<Integer> tracker, List<String> lines) {
        feedLines(tracker, lines, 0);
    }

    private static void feedLines(SqlToyReportSessionTracker<Integer> tracker, List<String> lines, int baseLine) {
        for (int i = 0; i < lines.size(); i++) {
            final int lineIndex = baseLine + i;
            tracker.onLine(lines.get(i), () -> lineIndex);
        }
    }
}
