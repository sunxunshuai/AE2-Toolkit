package com.ae2toolkit.core.budget;

import com.ae2toolkit.Ae2Toolkit;
import com.ae2toolkit.config.Ae2ToolkitConfig;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;

/**
 * 服务端每 tick 微秒级预算分片执行器。
 * 挂接于 ServerTickEvent.Post，超出预算的剩余任务顺延至下一 tick 继续执行，
 * 并维护最近 WINDOW_SIZE tick 的自身耗时滑动平均与峰值统计。
 */
public final class TickBudget {
    private static final int WINDOW_SIZE = 100;
    private static final TickBudget INSTANCE = new TickBudget();

    /**
     * 可分片执行的单步任务：返回 true 表示尚有剩余工作，下轮/下 tick 继续；返回 false 表示已完成。
     */
    @FunctionalInterface
    public interface BudgetTask {
        boolean runStep();
    }

    /**
     * 按固定 tick 周期自动入队的轻量任务定义。
     */
    public record PeriodicTask(String id, IntSupplier intervalTicks, BudgetTask task) {
    }

    private static final class ScheduledPeriodic {
        final PeriodicTask def;
        long nextRunTick;
        boolean queued;

        ScheduledPeriodic(PeriodicTask def, long nextRunTick) {
            this.def = def;
            this.nextRunTick = nextRunTick;
        }
    }

    private final Deque<BudgetTask> queue = new ArrayDeque<>();
    private final List<ScheduledPeriodic> periodics = new CopyOnWriteArrayList<>();
    private final LongSupplier nanoClock;
    private final IntSupplier budgetMicrosSupplier;

    private final long[] windowNanos = new long[WINDOW_SIZE];
    private int windowIndex = 0;
    private int windowCount = 0;
    private long windowSumNanos = 0L;
    private long maxTickNanos = 0L;
    private long lastTickNanos = 0L;
    private long tickCounter = 0L;
    private long deferredTicks = 0L;

    public TickBudget() {
        this(System::nanoTime, Ae2ToolkitConfig::getTickBudgetMicros);
    }

    /**
     * 供单元测试注入自定义时钟与预算。
     */
    public TickBudget(LongSupplier nanoClock, IntSupplier budgetMicrosSupplier) {
        this.nanoClock = nanoClock;
        this.budgetMicrosSupplier = budgetMicrosSupplier;
    }

    public static TickBudget getInstance() {
        return INSTANCE;
    }

    /**
     * 向队列提交一个一次性可分片任务（服务端主线程调用）。
     */
    public void submit(BudgetTask task) {
        if (task != null) {
            this.queue.addLast(task);
        }
    }

    /**
     * 注册周期性任务（按指定间隔自动推入分片队列，不重复排队）。
     */
    public void registerPeriodic(String id, IntSupplier intervalTicks, BudgetTask task) {
        this.periodics.removeIf(p -> p.def.id().equals(id));
        this.periodics.add(new ScheduledPeriodic(new PeriodicTask(id, intervalTicks, task), this.tickCounter + 1));
    }

    /**
     * 注销周期性任务。
     */
    public void unregisterPeriodic(String id) {
        this.periodics.removeIf(p -> p.def.id().equals(id));
    }

    /**
     * 在 ServerTickEvent.Post 中调用，按微秒预算执行队列中的任务。
     */
    public void onServerTickPost() {
        this.tickCounter++;
        long start = this.nanoClock.getAsLong();

        for (ScheduledPeriodic periodic : this.periodics) {
            if (!periodic.queued && this.tickCounter >= periodic.nextRunTick) {
                periodic.queued = true;
                this.queue.addLast(() -> {
                    boolean hasMore = periodic.def.task().runStep();
                    if (!hasMore) {
                        periodic.queued = false;
                        int interval = Math.max(1, periodic.def.intervalTicks().getAsInt());
                        periodic.nextRunTick = this.tickCounter + interval;
                    }
                    return hasMore;
                });
            }
        }

        long budgetNanos = Math.max(1L, this.budgetMicrosSupplier.getAsInt()) * 1000L;
        int stepsExecuted = 0;

        while (!this.queue.isEmpty()) {
            if (stepsExecuted > 0 && (this.nanoClock.getAsLong() - start) >= budgetNanos) {
                this.deferredTicks++;
                break;
            }
            BudgetTask task = this.queue.pollFirst();
            if (task == null) {
                break;
            }
            boolean hasMore = false;
            try {
                hasMore = task.runStep();
            } catch (Throwable t) {
                Ae2Toolkit.LOGGER.error("[ae2toolkit] BudgetTask threw an exception and was dropped", t);
            }
            stepsExecuted++;
            if (hasMore) {
                this.queue.addLast(task);
            }
        }

        long elapsed = Math.max(0L, this.nanoClock.getAsLong() - start);
        recordTickCost(elapsed);
    }

    private void recordTickCost(long elapsedNanos) {
        this.lastTickNanos = elapsedNanos;
        if (elapsedNanos > this.maxTickNanos) {
            this.maxTickNanos = elapsedNanos;
        }
        if (this.windowCount < WINDOW_SIZE) {
            this.windowNanos[this.windowIndex] = elapsedNanos;
            this.windowSumNanos += elapsedNanos;
            this.windowCount++;
        } else {
            this.windowSumNanos -= this.windowNanos[this.windowIndex];
            this.windowNanos[this.windowIndex] = elapsedNanos;
            this.windowSumNanos += elapsedNanos;
        }
        this.windowIndex = (this.windowIndex + 1) % WINDOW_SIZE;
    }

    /**
     * 返回最近窗口内的平均每 tick 耗时（毫秒）。
     */
    public double getAverageMillisPerTick() {
        if (this.windowCount == 0) {
            return 0.0;
        }
        return (this.windowSumNanos / (double) this.windowCount) / 1_000_000.0;
    }

    /**
     * 返回历史峰值单 tick 耗时（毫秒）。
     */
    public double getMaxMillisPerTick() {
        return this.maxTickNanos / 1_000_000.0;
    }

    /**
     * 返回最近一次 tick 的耗时（毫秒）。
     */
    public double getLastMillisPerTick() {
        return this.lastTickNanos / 1_000_000.0;
    }

    public int getPendingTaskCount() {
        return this.queue.size();
    }

    public int getPeriodicTaskCount() {
        return this.periodics.size();
    }

    public long getDeferredTicks() {
        return this.deferredTicks;
    }

    public long getTickCounter() {
        return this.tickCounter;
    }

    /**
     * 服务端停止时清空待执行队列与统计数据（保留已注册的周期任务定义但重置调度游标）。
     */
    public void resetOnServerStop() {
        this.queue.clear();
        for (ScheduledPeriodic periodic : this.periodics) {
            periodic.queued = false;
            periodic.nextRunTick = 1L;
        }
        for (int i = 0; i < WINDOW_SIZE; i++) {
            this.windowNanos[i] = 0L;
        }
        this.windowIndex = 0;
        this.windowCount = 0;
        this.windowSumNanos = 0L;
        this.maxTickNanos = 0L;
        this.lastTickNanos = 0L;
        this.tickCounter = 0L;
        this.deferredTicks = 0L;
    }
}
