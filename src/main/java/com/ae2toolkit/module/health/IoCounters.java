package com.ae2toolkit.module.health;

import appeng.api.config.Actionable;
import appeng.api.networking.IGridNode;
import appeng.api.networking.IManagedGridNode;
import appeng.api.networking.ticking.TickRateModulation;
import appeng.me.storage.MEInventoryHandler;
import appeng.parts.storagebus.StorageBusPart;
import com.ae2toolkit.core.ae2access.Ae2TickAccess;
import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import org.jetbrains.annotations.Nullable;

/**
 * L2 Mixin 静态计数入口：
 * - 所有 Mixin 注入体仅调用本类静态方法，绝不改变 AE2 原有逻辑；
 * - 配置关闭（enableIoCounters = false）时入口第一行立即返回，开销可忽略；
 * - 使用 WeakHashMap 弱引用映射 IGridNode / MEInventoryHandler，防止任何内存泄漏。
 */
public final class IoCounters {
    private static volatile boolean enabled = true;

    private static final Map<IGridNode, NodeMetrics> NODE_METRICS =
            Collections.synchronizedMap(new WeakHashMap<>());

    private static final Map<MEInventoryHandler, WeakReference<IGridNode>> HANDLER_TO_NODE =
            Collections.synchronizedMap(new WeakHashMap<>());

    // 轻量级每线程纳秒计时栈（零堆分配，兼容嵌套 tick 调用）
    private static final int MAX_STACK_DEPTH = 16;
    private static final ThreadLocal<TickTimerStack> TIMER_STACK = ThreadLocal.withInitial(TickTimerStack::new);

    private static final class TickTimerStack {
        final long[] startNanos = new long[MAX_STACK_DEPTH];
        int depth = 0;

        void push(long nowNanos) {
            if (depth < MAX_STACK_DEPTH) {
                startNanos[depth] = nowNanos;
            }
            depth++;
        }

        long popElapsed(long nowNanos) {
            if (depth <= 0) {
                return -1L;
            }
            depth--;
            if (depth < MAX_STACK_DEPTH) {
                return Math.max(0L, nowNanos - startNanos[depth]);
            }
            return -1L;
        }
    }

    private IoCounters() {
    }

    public static boolean isEnabled() {
        return enabled;
    }

    public static void setEnabled(boolean value) {
        enabled = value;
    }

    /**
     * 获取或创建指定节点的指标环形缓冲（弱引用保存）。
     */
    public static NodeMetrics getOrCreateMetrics(IGridNode node) {
        synchronized (NODE_METRICS) {
            return NODE_METRICS.computeIfAbsent(node, ignored -> new NodeMetrics());
        }
    }

    @Nullable
    public static NodeMetrics getMetricsIfPresent(IGridNode node) {
        synchronized (NODE_METRICS) {
            return NODE_METRICS.get(node);
        }
    }

    public static int getTrackedNodeCount() {
        synchronized (NODE_METRICS) {
            return NODE_METRICS.size();
        }
    }

    public static void clearOnServerStop() {
        synchronized (NODE_METRICS) {
            NODE_METRICS.clear();
        }
        synchronized (HANDLER_TO_NODE) {
            HANDLER_TO_NODE.clear();
        }
    }

    private static long currentSecond() {
        return System.currentTimeMillis() / 1000L;
    }

    // --- 以下方法仅供 L2 Mixin 注入体单行调用 ---

    public static void onTickHead(@Nullable IGridNode node) {
        if (!enabled || node == null) {
            return;
        }
        TIMER_STACK.get().push(System.nanoTime());
    }

    public static void onTickReturn(@Nullable IGridNode node, int currentRate, @Nullable TickRateModulation modulation) {
        if (!enabled || node == null) {
            return;
        }
        long elapsed = TIMER_STACK.get().popElapsed(System.nanoTime());
        if (elapsed < 0L) {
            return;
        }
        long sec = currentSecond();
        NodeMetrics metrics = getOrCreateMetrics(node);
        metrics.recordL2Tick(sec, elapsed);
        if (currentRate > 0) {
            metrics.recordRateSample(sec, currentRate, modulation == TickRateModulation.SLEEP);
        }
    }

    public static void hitNode(@Nullable IGridNode node, IoKind kind) {
        if (!enabled || node == null) {
            return;
        }
        getOrCreateMetrics(node).recordIo(currentSecond(), kind);
    }

    public static void hitManagedNode(@Nullable IManagedGridNode managed, boolean didWork, IoKind kind) {
        if (!enabled || !didWork || managed == null) {
            return;
        }
        IGridNode node = managed.getNode();
        if (node != null) {
            getOrCreateMetrics(node).recordIo(currentSecond(), kind);
        }
    }

    public static void hitIOBus(@Nullable IGridNode node, @Nullable TickRateModulation modulation) {
        if (!enabled || node == null || modulation != TickRateModulation.FASTER) {
            return;
        }
        getOrCreateMetrics(node).recordIo(currentSecond(), IoKind.IO_BUS_WORK);
    }

    public static void bindStorageBus(@Nullable StorageBusPart part) {
        if (!enabled || part == null) {
            return;
        }
        IGridNode node = part.getGridNode();
        if (node == null) {
            return;
        }
        Ae2TickAccess.getStorageBusHandler(part).ifPresent(h -> bindStorageHandler(h, node));
    }

    public static void bindStorageHandler(@Nullable MEInventoryHandler handler, @Nullable IGridNode node) {
        if (!enabled || handler == null || node == null) {
            return;
        }
        synchronized (HANDLER_TO_NODE) {
            HANDLER_TO_NODE.put(handler, new WeakReference<>(node));
        }
    }

    public static void hitStorageHandler(
            MEInventoryHandler handler,
            Actionable mode,
            long moved,
            IoKind kind
    ) {
        if (!enabled || mode != Actionable.MODULATE || moved <= 0L) {
            return;
        }
        WeakReference<IGridNode> ref;
        synchronized (HANDLER_TO_NODE) {
            ref = HANDLER_TO_NODE.get(handler);
        }
        if (ref == null) {
            return;
        }
        IGridNode node = ref.get();
        if (node != null) {
            getOrCreateMetrics(node).recordIo(currentSecond(), kind);
        }
    }
}
