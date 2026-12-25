package com.ae2toolkit.module.health;

import com.ae2toolkit.core.snapshot.NodeSnapshot;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LagAndGroupingTest {

    @Test
    void lagLevelThresholdsMatchExpectations() {
        assertEquals(LagLevel.NOT_LAGGING, LagLevel.evaluate(0.0, 0.0, 0.0));
        assertEquals(LagLevel.NOT_LAGGING, LagLevel.evaluate(12.0, 50.0, 0.0));
        assertEquals(LagLevel.SLIGHT, LagLevel.evaluate(35.0, 100.0, 0.0));
        assertEquals(LagLevel.MODERATE, LagLevel.evaluate(110.0, 200.0, 0.0));
        assertEquals(LagLevel.LAGGY, LagLevel.evaluate(260.0, 500.0, 0.0));
        assertEquals(LagLevel.VERY_LAGGY, LagLevel.evaluate(620.0, 900.0, 0.0));
        assertEquals(LagLevel.VERY_LAGGY, LagLevel.evaluate(10.0, 3000.0, 0.0));
        assertEquals("1.50 ms", LagLevel.formatMicros(1500.0));
        assertEquals("42.5 µs", LagLevel.formatMicros(42.5));
    }

    @Test
    void simpleClusterCollapsesHundredsOfEnergyCellsIntoSingleSummedRow() {
        ResourceLocation cellId = ResourceLocation.fromNamespaceAndPath("ae2", "energy_cell");
        ResourceLocation ow = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");
        List<NodeSnapshot> raw = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            raw.add(new NodeSnapshot(
                    cellId, "block.ae2.energy_cell", ow, new BlockPos(i, 64, 0), null, "",
                    i < 298, true, 0.5, 2.0 + (i == 10 ? 20.0 : 0.0), 0.0, 0.0, 0.0, 1.0,
                    MetricSource.PASSIVE, MetricSource.UNAVAILABLE,
                    NodeSnapshot.GROUP_SIMPLE_CLUSTER, "simple:ae2:energy_cell:minecraft:overworld", "", 1, i < 298 ? 1 : 0
            ));
        }

        List<NodeSnapshot> aggregated = HealthRanking.aggregateGroups(raw);
        assertEquals(1, aggregated.size());
        NodeSnapshot group = aggregated.get(0);
        assertTrue(group.isGrouped());
        assertTrue(group.isSimpleClusterGroup());
        assertEquals(300, group.groupCount());
        assertEquals(298, group.groupActiveCount());
        assertEquals(150.0, group.avgTickMicros(), 0.01);
        assertEquals(22.0, group.maxTickMicros(), 0.01);
        assertEquals(300.0, group.idlePower(), 0.01);
    }

    @Test
    void multiblockNodesAggregateIntoSingleMultiblockRow() {
        ResourceLocation partId = ResourceLocation.fromNamespaceAndPath("extendedae", "assembler_matrix_crafter");
        ResourceLocation ow = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");
        List<NodeSnapshot> raw = List.of(
                new NodeSnapshot(partId, "block.extendedae.assembler_matrix_crafter", ow, new BlockPos(10, 64, 10), null, "",
                        true, true, 15.0, 40.0, 20.0, 1.0, 5.0, 2.0, MetricSource.L2_MIXIN_TIMER, MetricSource.L2_MIXIN_TIMER,
                        NodeSnapshot.GROUP_MULTIBLOCK, "mb:extendedae_matrix:10,64,10", "组装矩阵 (3×3×3)", 1, 1),
                new NodeSnapshot(partId, "block.extendedae.assembler_matrix_crafter", ow, new BlockPos(11, 64, 10), null, "",
                        true, true, 25.0, 80.0, 20.0, 3.0, 7.0, 2.0, MetricSource.L2_MIXIN_TIMER, MetricSource.L2_MIXIN_TIMER,
                        NodeSnapshot.GROUP_MULTIBLOCK, "mb:extendedae_matrix:10,64,10", "组装矩阵 (3×3×3)", 1, 1)
        );

        List<NodeSnapshot> aggregated = HealthRanking.aggregateGroups(raw);
        assertEquals(1, aggregated.size());
        NodeSnapshot mb = aggregated.get(0);
        assertTrue(mb.isMultiblockGroup());
        assertEquals(2, mb.groupCount());
        assertEquals(40.0, mb.avgTickMicros(), 0.01);
        assertEquals(80.0, mb.maxTickMicros(), 0.01);
        assertEquals(12.0, mb.ioPerSecond(), 0.01);
        assertEquals(4.0, mb.idlePower(), 0.01);
    }
}
