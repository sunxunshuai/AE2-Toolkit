package com.ae2toolkit.module.health;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class NodeMetricsTest {

    @Test
    void ringBufferDropsEntriesOlderThanSixtySeconds() {
        NodeMetrics metrics = new NodeMetrics();
        // t = 10s 记录一条极大耗时
        metrics.recordL2Tick(10L, 9_000_000L);
        // t = 100s 记录一条正常耗时（已超过 60 秒窗口）
        metrics.recordL2Tick(100L, 50_000L);
        metrics.recordL2Tick(100L, 150_000L);

        NodeMetrics.WindowSummary summary = metrics.summarize(100L, 60, false, true, false);
        assertEquals(MetricSource.L2_MIXIN_TIMER, summary.tickSource());
        assertEquals(100.0, summary.avgTickMicros(), 1e-3);
        assertEquals(150.0, summary.maxTickMicros(), 1e-3);
        assertEquals(2.0, summary.ticksPerSecond(), 1e-3);
    }

    @Test
    void dataSourcePriorityFollowsAe2ThenL2ThenRateThenUnavailable() {
        // ④ 无任何数据 -> UNAVAILABLE
        NodeMetrics empty = new NodeMetrics();
        assertEquals(MetricSource.UNAVAILABLE, empty.summarize(50L, 60, false, false, false).tickSource());

        // ③ 仅有 TickTracker 速率 -> TRACKER_RATE_ONLY
        NodeMetrics rateOnly = new NodeMetrics();
        rateOnly.recordRateSample(50L, 10, false);
        NodeMetrics.WindowSummary s3 = rateOnly.summarize(50L, 60, false, true, false);
        assertEquals(MetricSource.TRACKER_RATE_ONLY, s3.tickSource());
        assertEquals(2.0, s3.ticksPerSecond(), 1e-3);

        // ② 有 L2 计时且 AE2 监控未开 -> L2_MIXIN_TIMER
        NodeMetrics withL2 = new NodeMetrics();
        withL2.recordL2Tick(50L, 250_000L);
        NodeMetrics.WindowSummary s2 = withL2.summarize(50L, 60, false, true, true);
        assertEquals(MetricSource.L2_MIXIN_TIMER, s2.tickSource());
        assertEquals(250.0, s2.avgTickMicros(), 1e-3);

        // ① AE2 内置监控开启且有数据 -> AE2_TICK_MONITOR 优先于 L2
        NodeMetrics withAe2 = new NodeMetrics();
        withAe2.recordAe2MonitorCumulative(49L, 10L, 1_000_000L, 200_000L);
        withAe2.recordAe2MonitorCumulative(50L, 15L, 2_500_000L, 400_000L);
        NodeMetrics.WindowSummary s1 = withAe2.summarize(50L, 60, true, true, true);
        assertEquals(MetricSource.AE2_TICK_MONITOR, s1.tickSource());
        // deltaCount = 5, deltaSum = 1_500_000 ns => avg = 300 µs
        assertEquals(300.0, s1.avgTickMicros(), 1e-3);
        assertEquals(400.0, s1.maxTickMicros(), 1e-3);
    }

    @Test
    void ioCountersAggregateWithinWindow() {
        NodeMetrics metrics = new NodeMetrics();
        metrics.recordIo(20L, IoKind.STORAGE_BUS_SCAN);
        metrics.recordIo(20L, IoKind.STORAGE_BUS_INSERT);
        metrics.recordIo(21L, IoKind.STORAGE_BUS_SCAN);

        NodeMetrics.WindowSummary enabledSummary = metrics.summarize(21L, 60, false, false, true);
        assertEquals(MetricSource.L2_MIXIN_TIMER, enabledSummary.ioSource());
        assertEquals(1.5, enabledSummary.ioPerSecond(), 1e-3);
        assertEquals(2L, enabledSummary.scanIoTotal());

        NodeMetrics.WindowSummary disabledSummary = metrics.summarize(21L, 60, false, false, false);
        assertEquals(MetricSource.UNAVAILABLE, disabledSummary.ioSource());
        assertTrue(disabledSummary.ioPerSecond() == 0.0);
    }
}
