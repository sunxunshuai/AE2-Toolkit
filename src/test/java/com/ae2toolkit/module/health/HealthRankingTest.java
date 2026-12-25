package com.ae2toolkit.module.health;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.ae2toolkit.core.snapshot.NodeSnapshot;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

class HealthRankingTest {

    private static NodeSnapshot node(
            String id,
            String customName,
            int x,
            double avgTick,
            double maxTick,
            double freq,
            double osc,
            double io,
            double idlePower
    ) {
        return new NodeSnapshot(
                ResourceLocation.fromNamespaceAndPath("ae2", id),
                "item.ae2." + id,
                ResourceLocation.fromNamespaceAndPath("minecraft", "overworld"),
                new BlockPos(x, 64, 0),
                Direction.NORTH,
                customName,
                true,
                true,
                avgTick,
                maxTick,
                freq,
                osc,
                io,
                idlePower,
                MetricSource.L2_MIXIN_TIMER,
                MetricSource.L2_MIXIN_TIMER
        );
    }

    @Test
    void sortsByEveryRankMetricAndFiltersCleanly() {
        NodeSnapshot storageBus = node("storage_bus", "BigChestBus", 1, 420.0, 900.0, 4.0, 1.0, 40.0, 1.0);
        NodeSnapshot iface = node("interface", "OscillatingIF", 2, 80.0, 200.0, 10.0, 18.0, 12.0, 1.0);
        NodeSnapshot controller = node("controller", "", 3, 0.0, 0.0, 0.0, 0.0, 0.0, 12.0);
        List<NodeSnapshot> all = List.of(iface, controller, storageBus);

        assertEquals("BigChestBus", HealthRanking.filterAndSort(all, RankMetric.AVG_TICK, false, "").get(0).customName());
        assertEquals("BigChestBus", HealthRanking.filterAndSort(all, RankMetric.MAX_TICK, false, "").get(0).customName());
        assertEquals("OscillatingIF", HealthRanking.filterAndSort(all, RankMetric.FREQ, false, "").get(0).customName());
        assertEquals("OscillatingIF", HealthRanking.filterAndSort(all, RankMetric.OSCILLATION, false, "").get(0).customName());
        assertEquals("BigChestBus", HealthRanking.filterAndSort(all, RankMetric.IO, false, "").get(0).customName());
        assertEquals("ae2:controller", HealthRanking.filterAndSort(all, RankMetric.IDLE_POWER, false, "").get(0).itemId().toString());

        List<NodeSnapshot> filtered = HealthRanking.filterAndSort(all, RankMetric.AVG_TICK, false, "bigchest");
        assertEquals(1, filtered.size());
        assertEquals("BigChestBus", filtered.get(0).customName());
    }
}
