package com.ae2toolkit.module.health;

/**
 * 单个被跟踪节点的 60 秒（每格 1 秒）环形缓冲指标，不持有任何 AE2 对象引用。
 */
public final class NodeMetrics {
    public static final int WINDOW_SECONDS = 60;

    private final long[] slotSecond = new long[WINDOW_SECONDS];
    private final int[] tickCount = new int[WINDOW_SECONDS];
    private final long[] tickTotalNanos = new long[WINDOW_SECONDS];
    private final long[] tickMaxNanos = new long[WINDOW_SECONDS];
    private final int[] rateReversals = new int[WINDOW_SECONDS];
    private final int[] sleepWakeToggles = new int[WINDOW_SECONDS];
    private final int[] ioCount = new int[WINDOW_SECONDS];
    private final int[] scanIoCount = new int[WINDOW_SECONDS];

    // 速率方向与睡眠状态机（用于震荡分统计）
    private int lastRate = -1;
    private int lastRateDirection = 0; // -1 加速(间隔变小), 0 未变, +1 减速(间隔变大)
    private Boolean lastSleeping = null;

    // AE2 内置 /ae2 tickmonitor 累积增量游标
    private long prevAe2SampleCount = -1L;
    private long prevAe2TotalNanos = -1L;
    private long lastAe2DeltaMaxNanos = 0L;
    private boolean hasAe2MonitorData = false;
    private long lastAe2UpdateSecond = Long.MIN_VALUE;

    private long lastL2TickSecond = Long.MIN_VALUE;
    private long lastSampledSecond = Long.MIN_VALUE;
    private boolean hasTickTracker = false;

    public NodeMetrics() {
        for (int i = 0; i < WINDOW_SECONDS; i++) {
            this.slotSecond[i] = Long.MIN_VALUE;
        }
    }

    private int prepareSlot(long second) {
        int idx = (int) Math.floorMod(second, WINDOW_SECONDS);
        if (this.slotSecond[idx] != second) {
            this.slotSecond[idx] = second;
            this.tickCount[idx] = 0;
            this.tickTotalNanos[idx] = 0L;
            this.tickMaxNanos[idx] = 0L;
            this.rateReversals[idx] = 0;
            this.sleepWakeToggles[idx] = 0;
            this.ioCount[idx] = 0;
            this.scanIoCount[idx] = 0;
        }
        return idx;
    }

    /**
     * 记录一次 L2 Mixin 捕获的节点 tick 执行耗时（纳秒）。
     */
    public synchronized void recordL2Tick(long second, long elapsedNanos) {
        int idx = prepareSlot(second);
        long clamped = Math.max(0L, elapsedNanos);
        this.tickCount[idx]++;
        this.tickTotalNanos[idx] += clamped;
        if (clamped > this.tickMaxNanos[idx]) {
            this.tickMaxNanos[idx] = clamped;
        }
        this.lastL2TickSecond = second;
        this.hasTickTracker = true;
    }

    /**
     * 记录来自 AE2 内置 /ae2 tickmonitor 的累积统计，自动计算增量并写入环形缓冲。
     */
    public synchronized void recordAe2MonitorCumulative(
            long second,
            long cumulativeCount,
            long cumulativeSumNanos,
            long cumulativeMaxNanos
    ) {
        this.hasTickTracker = true;
        if (cumulativeCount <= 0L) {
            return;
        }
        if (this.prevAe2SampleCount < 0L || cumulativeCount < this.prevAe2SampleCount) {
            // 首次观察或节点重置：建立基线，不把历史总和一次性算进单秒
            this.prevAe2SampleCount = cumulativeCount;
            this.prevAe2TotalNanos = cumulativeSumNanos;
            this.lastAe2DeltaMaxNanos = cumulativeMaxNanos > 0L ? cumulativeMaxNanos : 0L;
            this.hasAe2MonitorData = true;
            this.lastAe2UpdateSecond = second;
            return;
        }
        long deltaCount = cumulativeCount - this.prevAe2SampleCount;
        long deltaSum = Math.max(0L, cumulativeSumNanos - this.prevAe2TotalNanos);
        this.prevAe2SampleCount = cumulativeCount;
        this.prevAe2TotalNanos = cumulativeSumNanos;
        this.hasAe2MonitorData = true;
        this.lastAe2UpdateSecond = second;
        if (cumulativeMaxNanos > 0L) {
            this.lastAe2DeltaMaxNanos = cumulativeMaxNanos;
        }

        if (deltaCount > 0L) {
            // 若同秒没有 L2 写入，则用 AE2 监控增量填充槽位
            int idx = prepareSlot(second);
            if (this.lastL2TickSecond != second) {
                this.tickCount[idx] += (int) Math.min(Integer.MAX_VALUE, deltaCount);
                this.tickTotalNanos[idx] += deltaSum;
                long estSingle = deltaSum / deltaCount;
                long maxCandidate = cumulativeMaxNanos > 0L ? cumulativeMaxNanos : estSingle;
                if (maxCandidate > this.tickMaxNanos[idx]) {
                    this.tickMaxNanos[idx] = maxCandidate;
                }
            }
        }
    }

    /**
     * 采样节点的 TickTracker 当前速率与睡眠状态，累计速率反转与睡眠/唤醒切换。
     */
    public synchronized void recordRateSample(long second, int currentRate, boolean sleeping) {
        int idx = prepareSlot(second);
        this.hasTickTracker = true;
        this.lastSampledSecond = second;

        if (this.lastSleeping != null && this.lastSleeping != sleeping) {
            this.sleepWakeToggles[idx]++;
        }

        if (currentRate > 0) {
            if (this.lastRate > 0 && currentRate != this.lastRate) {
                int newDir = Integer.compare(currentRate, this.lastRate);
                if (this.lastRateDirection != 0 && newDir != this.lastRateDirection) {
                    this.rateReversals[idx]++;
                }
                this.lastRateDirection = newDir;
            }
            this.lastRate = currentRate;
        }
        this.lastSleeping = sleeping;
    }

    /**
     * 记录一次 IO 操作计数。
     */
    public synchronized void recordIo(long second, IoKind kind) {
        int idx = prepareSlot(second);
        this.ioCount[idx]++;
        if (kind == IoKind.STORAGE_BUS_SCAN) {
            this.scanIoCount[idx]++;
        }
    }

    /**
     * 对过去 windowSeconds 秒（≤ 60）汇总不可变统计视图。
     */
    public synchronized WindowSummary summarize(
            long nowSecond,
            int windowSeconds,
            boolean ae2MonitorActive,
            boolean l2TimerActive,
            boolean ioHooksActive
    ) {
        int effectiveWindow = Math.max(1, Math.min(WINDOW_SECONDS, windowSeconds));
        long minSecond = nowSecond - effectiveWindow + 1;

        long totalTicks = 0L;
        long totalNanos = 0L;
        long maxNanos = 0L;
        int totalReversals = 0;
        int totalSleepToggles = 0;
        long totalIo = 0L;
        long totalScanIo = 0L;
        int activeSeconds = 0;

        for (int i = 0; i < WINDOW_SECONDS; i++) {
            long sec = this.slotSecond[i];
            if (sec >= minSecond && sec <= nowSecond) {
                activeSeconds++;
                totalTicks += this.tickCount[i];
                totalNanos += this.tickTotalNanos[i];
                if (this.tickMaxNanos[i] > maxNanos) {
                    maxNanos = this.tickMaxNanos[i];
                }
                totalReversals += this.rateReversals[i];
                totalSleepToggles += this.sleepWakeToggles[i];
                totalIo += this.ioCount[i];
                totalScanIo += this.scanIoCount[i];
            }
        }

        int denomSeconds = Math.max(1, activeSeconds);

        // 数据源优先级：① AE2 自带 tickmonitor → ② L2 Mixin 计时钩子 → ③ 仅 TickTracker 速率 → ④ 不可用
        MetricSource tickSource;
        double avgMicros;
        double maxMicros;
        double ticksPerSec;

        boolean hasRecentAe2 = ae2MonitorActive && this.hasAe2MonitorData && this.lastAe2UpdateSecond >= minSecond;
        boolean hasRecentL2 = l2TimerActive && this.lastL2TickSecond >= minSecond && totalTicks > 0;

        if (hasRecentAe2) {
            tickSource = MetricSource.AE2_TICK_MONITOR;
            avgMicros = totalTicks > 0 ? (totalNanos / (double) totalTicks) / 1000.0 : 0.0;
            long bestMax = Math.max(maxNanos, this.lastAe2DeltaMaxNanos);
            maxMicros = bestMax / 1000.0;
            ticksPerSec = totalTicks / (double) denomSeconds;
        } else if (hasRecentL2) {
            tickSource = MetricSource.L2_MIXIN_TIMER;
            avgMicros = (totalNanos / (double) totalTicks) / 1000.0;
            maxMicros = maxNanos / 1000.0;
            ticksPerSec = totalTicks / (double) denomSeconds;
        } else if (this.hasTickTracker && this.lastRate > 0) {
            tickSource = MetricSource.TRACKER_RATE_ONLY;
            avgMicros = 0.0;
            maxMicros = 0.0;
            ticksPerSec = Boolean.TRUE.equals(this.lastSleeping) ? 0.0 : (20.0 / this.lastRate);
        } else {
            tickSource = MetricSource.UNAVAILABLE;
            avgMicros = 0.0;
            maxMicros = 0.0;
            ticksPerSec = 0.0;
        }

        MetricSource ioSource = ioHooksActive ? MetricSource.L2_MIXIN_TIMER : MetricSource.UNAVAILABLE;
        double ioPerSec = ioHooksActive ? (totalIo / (double) denomSeconds) : 0.0;

        return new WindowSummary(
                avgMicros,
                maxMicros,
                ticksPerSec,
                totalReversals,
                totalSleepToggles,
                ioPerSec,
                totalScanIo,
                this.lastRate,
                Boolean.TRUE.equals(this.lastSleeping),
                tickSource,
                ioSource
        );
    }

    public synchronized long getLastSampledSecond() {
        return this.lastSampledSecond;
    }

    public record WindowSummary(
            double avgTickMicros,
            double maxTickMicros,
            double ticksPerSecond,
            int rateReversals,
            int sleepWakeToggles,
            double ioPerSecond,
            long scanIoTotal,
            int currentRate,
            boolean sleeping,
            MetricSource tickSource,
            MetricSource ioSource
    ) {
    }
}
