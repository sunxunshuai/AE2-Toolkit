package com.ae2toolkit.module.health;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jetbrains.annotations.Nullable;

/**
 * 通用服务端 BlockEntity 耗时剖析器：
 * - 通过 LevelChunkTickerMixin 捕获全服任意会 tick 的方块实体（AE2、通用机械、机械动力、沉浸工程、Oritech、极限反应堆等）；
 * - 使用 WeakHashMap 弱引用 BlockEntity，不阻止区块卸载与 GC；
 * - 仅在服务端线程且 IoCounters 启用时记录，关闭时零开销立即返回。
 */
public final class BlockEntityProfiler {
    private static final Map<BlockEntity, NodeMetrics> BE_METRICS =
            Collections.synchronizedMap(new WeakHashMap<>());

    private static final int MAX_STACK_DEPTH = 16;
    private static final ThreadLocal<TimerStack> TIMER_STACK = ThreadLocal.withInitial(TimerStack::new);

    private static final class TimerStack {
        final long[] startNanos = new long[MAX_STACK_DEPTH];
        final boolean[] active = new boolean[MAX_STACK_DEPTH];
        int depth = 0;

        void push(boolean track) {
            if (depth < MAX_STACK_DEPTH) {
                active[depth] = track;
                if (track) {
                    startNanos[depth] = System.nanoTime();
                }
            }
            depth++;
        }

        long pop() {
            if (depth <= 0) {
                return -1L;
            }
            depth--;
            if (depth < MAX_STACK_DEPTH && active[depth]) {
                return Math.max(0L, System.nanoTime() - startNanos[depth]);
            }
            return -1L;
        }
    }

    private BlockEntityProfiler() {
    }

    public static void onTickHead(@Nullable BlockEntity be) {
        if (!IoCounters.isEnabled() || be == null) {
            TIMER_STACK.get().push(false);
            return;
        }
        Level level = be.getLevel();
        if (level == null || level.isClientSide()) {
            TIMER_STACK.get().push(false);
            return;
        }
        TIMER_STACK.get().push(true);
    }

    public static void onTickReturn(@Nullable BlockEntity be) {
        long elapsed = TIMER_STACK.get().pop();
        if (elapsed < 0L || be == null || !IoCounters.isEnabled()) {
            return;
        }
        long sec = System.currentTimeMillis() / 1000L;
        NodeMetrics metrics;
        synchronized (BE_METRICS) {
            metrics = BE_METRICS.computeIfAbsent(be, ignored -> new NodeMetrics());
        }
        metrics.recordL2Tick(sec, elapsed);
    }

    @Nullable
    public static NodeMetrics getMetricsIfPresent(@Nullable BlockEntity be) {
        if (be == null) {
            return null;
        }
        synchronized (BE_METRICS) {
            return BE_METRICS.get(be);
        }
    }

    /**
     * 汇总指定 BlockEntity 最近窗口内的耗时数据。
     * 若未检测到 tick，则返回 null（表示被动/非 tick 方块实体）。
     */
    @Nullable
    public static NodeMetrics.WindowSummary summarizeIfTracked(@Nullable BlockEntity be, long nowSecond) {
        NodeMetrics metrics = getMetricsIfPresent(be);
        if (metrics == null) {
            return null;
        }
        boolean timerActive = MixinHookStatus.isBlockEntityTimerAvailable() && IoCounters.isEnabled();
        NodeMetrics.WindowSummary summary = metrics.summarize(
                nowSecond,
                NodeMetrics.WINDOW_SECONDS,
                false,
                timerActive,
                false
        );
        return summary.tickSource().isExact() ? summary : null;
    }

    public static int getTrackedBlockEntityCount() {
        synchronized (BE_METRICS) {
            return BE_METRICS.size();
        }
    }

    public static void clearOnServerStop() {
        synchronized (BE_METRICS) {
            BE_METRICS.clear();
        }
    }
}
