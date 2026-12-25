package com.ae2toolkit.core.ae2access;

import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.ticking.ITickManager;
import appeng.me.service.TickManagerService;
import appeng.me.service.helpers.TickTracker;
import appeng.me.storage.MEInventoryHandler;
import appeng.parts.storagebus.StorageBusPart;
import com.ae2toolkit.mixin.TickManagerServiceAccessor;
import java.lang.reflect.Field;
import java.util.LongSummaryStatistics;
import java.util.Map;
import java.util.Optional;
import org.jetbrains.annotations.Nullable;

/**
 * 集中封装对 AE2 TickManagerService / TickTracker / StorageBusPart#handler 的只读访问。
 * 优先使用 L1 @Accessor（O(1)），若未挂载则平滑回退到缓存反射；失败返回 Optional.empty() 并仅警告一次。
 */
public final class Ae2TickAccess {
    private static volatile boolean reflectionInitDone = false;
    private static Field awakeField;
    private static Field sleepingField;
    private static Field storageBusHandlerField;

    private Ae2TickAccess() {
    }

    /**
     * 单个可 tick 节点的瞬时采样视图（纯值 record，不保留任何 AE2 引用）。
     */
    public record NodeTickInfo(
            int currentRate,
            boolean sleeping,
            long lastTick,
            long ae2SampleCount,
            long ae2SumNanos,
            long ae2MaxNanos
    ) {
    }

    /**
     * 检查 AE2 内置 /ae2 tickmonitor 是否开启。
     */
    public static boolean isAe2TickMonitoringEnabled() {
        try {
            return TickManagerService.MONITORING_ENABLED;
        } catch (Throwable t) {
            Ae2GridAccess.warnOnce("tickmanager.monitoring_enabled", "Failed to read TickManagerService.MONITORING_ENABLED", t);
            return false;
        }
    }

    /**
     * 以 O(1) 复杂度读取指定节点在 TickManagerService 中的 TickTracker 状态。
     */
    public static Optional<NodeTickInfo> readNodeTickInfo(IGrid grid, IGridNode node) {
        try {
            ITickManager tickManager = grid.getTickManager();
            if (!(tickManager instanceof TickManagerService service)) {
                return Optional.empty();
            }
            Map<IGridNode, TickTracker> awake = getAwakeMap(service);
            Map<IGridNode, TickTracker> sleeping = getSleepingMap(service);
            if (awake == null || sleeping == null) {
                return Optional.empty();
            }

            TickTracker tracker = awake.get(node);
            boolean isSleeping = false;
            if (tracker == null) {
                tracker = sleeping.get(node);
                if (tracker == null) {
                    return Optional.empty();
                }
                isSleeping = true;
            }

            LongSummaryStatistics stats = tracker.getStatistics();
            long count = stats != null ? stats.getCount() : 0L;
            long sum = count > 0L ? stats.getSum() : 0L;
            // docs/API_NOTES.md §5：count == 0 时 LongSummaryStatistics#getMax() 返回 Long.MIN_VALUE
            long max = count > 0L ? Math.max(0L, stats.getMax()) : 0L;

            return Optional.of(new NodeTickInfo(
                    tracker.getCurrentRate(),
                    isSleeping,
                    tracker.getLastTick(),
                    count,
                    sum,
                    max
            ));
        } catch (Throwable t) {
            Ae2GridAccess.warnOnce("tickmanager.readNodeTickInfo", "Failed to read TickTracker state from TickManagerService", t);
            return Optional.empty();
        }
    }

    /**
     * 通过缓存反射获取 StorageBusPart 内部的 handler（私有内部类 StorageBusInventory 继承自 MEInventoryHandler）。
     */
    public static Optional<MEInventoryHandler> getStorageBusHandler(StorageBusPart part) {
        try {
            ensureReflectionInit();
            if (storageBusHandlerField != null) {
                Object val = storageBusHandlerField.get(part);
                if (val instanceof MEInventoryHandler handler) {
                    return Optional.of(handler);
                }
            }
        } catch (Throwable t) {
            Ae2GridAccess.warnOnce("storagebus.handler", "Failed to read StorageBusPart#handler via reflection", t);
        }
        return Optional.empty();
    }

    @Nullable
    @SuppressWarnings("unchecked")
    private static Map<IGridNode, TickTracker> getAwakeMap(TickManagerService service) throws IllegalAccessException {
        if (service instanceof TickManagerServiceAccessor accessor) {
            return accessor.ae2toolkit$getAwake();
        }
        ensureReflectionInit();
        return awakeField != null ? (Map<IGridNode, TickTracker>) awakeField.get(service) : null;
    }

    @Nullable
    @SuppressWarnings("unchecked")
    private static Map<IGridNode, TickTracker> getSleepingMap(TickManagerService service) throws IllegalAccessException {
        if (service instanceof TickManagerServiceAccessor accessor) {
            return accessor.ae2toolkit$getSleeping();
        }
        ensureReflectionInit();
        return sleepingField != null ? (Map<IGridNode, TickTracker>) sleepingField.get(service) : null;
    }

    private static void ensureReflectionInit() {
        if (reflectionInitDone) {
            return;
        }
        synchronized (Ae2TickAccess.class) {
            if (reflectionInitDone) {
                return;
            }
            try {
                awakeField = TickManagerService.class.getDeclaredField("awake");
                awakeField.setAccessible(true);
            } catch (Throwable t) {
                Ae2GridAccess.warnOnce("reflect.tickmanager.awake", "Failed to reflect TickManagerService#awake", t);
            }
            try {
                sleepingField = TickManagerService.class.getDeclaredField("sleeping");
                sleepingField.setAccessible(true);
            } catch (Throwable t) {
                Ae2GridAccess.warnOnce("reflect.tickmanager.sleeping", "Failed to reflect TickManagerService#sleeping", t);
            }
            try {
                storageBusHandlerField = StorageBusPart.class.getDeclaredField("handler");
                storageBusHandlerField.setAccessible(true);
            } catch (Throwable t) {
                Ae2GridAccess.warnOnce("reflect.storagebus.handler", "Failed to reflect StorageBusPart#handler", t);
            }
            reflectionInitDone = true;
        }
    }
}
