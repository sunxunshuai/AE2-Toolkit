package com.ae2toolkit.core.budget;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class TickBudgetTest {

    @Test
    void defersRemainingStepsWhenBudgetExceeded() {
        AtomicLong fakeClock = new AtomicLong(0L);
        // 预算 = 200 µs = 200_000 ns
        TickBudget budget = new TickBudget(fakeClock::get, () -> 200);

        AtomicInteger steps = new AtomicInteger(0);
        budget.submit(() -> {
            // 每步消耗 120 µs
            fakeClock.addAndGet(120_000L);
            return steps.incrementAndGet() < 5;
        });

        // Tick 1：第 1 步 120 µs (<200)，第 2 步后累计 240 µs (>=200) -> 中断顺延
        budget.onServerTickPost();
        assertEquals(2, steps.get());
        assertEquals(1, budget.getPendingTaskCount());
        assertEquals(1L, budget.getDeferredTicks());

        // Tick 2：第 3、4 步
        budget.onServerTickPost();
        assertEquals(4, steps.get());
        assertEquals(1, budget.getPendingTaskCount());

        // Tick 3：第 5 步完成
        budget.onServerTickPost();
        assertEquals(5, steps.get());
        assertEquals(0, budget.getPendingTaskCount());

        assertTrue(budget.getAverageMillisPerTick() > 0.15);
        assertTrue(budget.getMaxMillisPerTick() >= 0.24 - 1e-6);
    }

    @Test
    void executesPeriodicTaskAtConfiguredInterval() {
        AtomicLong fakeClock = new AtomicLong(0L);
        TickBudget budget = new TickBudget(fakeClock::get, () -> 500);
        AtomicInteger runs = new AtomicInteger(0);

        budget.registerPeriodic("sample", () -> 3, () -> {
            fakeClock.addAndGet(10_000L);
            runs.incrementAndGet();
            return false;
        });

        // tick 1 立即触发，之后 tick 4、tick 7 触发
        for (int i = 0; i < 7; i++) {
            budget.onServerTickPost();
        }
        assertEquals(3, runs.get());
    }
}
