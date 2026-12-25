package com.ae2toolkit.module.pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

class DependencyGraphTest {

    private static final ResourceLocation OVERWORLD = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");

    private static PatternEntrySnapshot validPattern(
            int slotIndex,
            PatternType type,
            List<PatternStackRef> inputs,
            List<PatternStackRef> outputs
    ) {
        PatternSlotRef slot = new PatternSlotRef(
                OVERWORLD,
                new BlockPos(slotIndex, 64, 0),
                Direction.NORTH,
                slotIndex,
                "Provider #" + slotIndex,
                true,
                true
        );
        return new PatternEntrySnapshot(
                slot,
                slot.slotKey(),
                type,
                true,
                PatternValidator.CODE_VALID,
                "",
                outputs.isEmpty() ? "" : outputs.get(0).displayName(),
                inputs,
                outputs,
                "hash_" + slotIndex
        );
    }

    private static PatternEntrySnapshot invalidPattern(int slotIndex, String reasonCode, String detail) {
        PatternSlotRef slot = new PatternSlotRef(
                OVERWORLD,
                new BlockPos(slotIndex, 64, 10),
                null,
                slotIndex,
                "Broken Provider",
                true,
                true
        );
        return new PatternEntrySnapshot(
                slot,
                slot.slotKey(),
                PatternType.CRAFTING,
                false,
                reasonCode,
                detail,
                "recipe=mod:removed -> MISSING",
                List.of(item("mod:missing_part", "Missing Part", 1)),
                List.of(),
                "broken_hash_" + slotIndex
        );
    }

    private static PatternStackRef item(String id, String name, long amount) {
        return new PatternStackRef("item", id, name, amount);
    }

    private static PatternStackRef fluid(String id, String name, long amount) {
        return new PatternStackRef("fluid", id, name, amount);
    }

    @Test
    void queriesUpstreamAndDownstreamRespectingMaxDepthWithoutInfiniteLoop() {
        // 5 步线性链：a -> b -> c -> d -> e -> f
        PatternEntrySnapshot p1 = validPattern(0, PatternType.PROCESSING, List.of(item("test:a", "A", 2)), List.of(item("test:b", "B", 1)));
        PatternEntrySnapshot p2 = validPattern(1, PatternType.PROCESSING, List.of(item("test:b", "B", 1)), List.of(item("test:c", "C", 1)));
        PatternEntrySnapshot p3 = validPattern(2, PatternType.CRAFTING, List.of(item("test:c", "C", 1)), List.of(item("test:d", "D", 1)));
        PatternEntrySnapshot p4 = validPattern(3, PatternType.CRAFTING, List.of(item("test:d", "D", 1)), List.of(item("test:e", "E", 1)));
        PatternEntrySnapshot p5 = validPattern(4, PatternType.CRAFTING, List.of(item("test:e", "E", 1)), List.of(item("test:f", "F", 1)));

        DependencyGraph graph = new DependencyGraph(
                List.of(p1, p2, p3, p4, p5),
                Map.of("item:test:a", 128L)
        );

        // 上游 3 层查询（从 a 出发：depth 0=a, 1=p1->b, 2=p2->c, 3=p3->d；不包含 e/f）
        List<DependencyTreeNode> up = graph.queryUpstream("item:test:a", 3);
        Set<String> upKeys = up.stream().map(DependencyTreeNode::key).collect(Collectors.toSet());
        assertTrue(upKeys.contains("item:test:a"));
        assertTrue(upKeys.contains("item:test:b"));
        assertTrue(upKeys.contains("item:test:c"));
        assertTrue(upKeys.contains("item:test:d"));
        assertFalse(upKeys.contains("item:test:e"));
        assertFalse(upKeys.contains("item:test:f"));
        assertEquals(3, up.stream().mapToInt(DependencyTreeNode::depth).max().orElse(-1));

        // 校验节点类型与 slotRef
        DependencyTreeNode root = up.get(0);
        assertEquals(DependencyTreeNode.NodeKind.ITEM, root.nodeKind());
        assertEquals(-1, root.parentIndex());
        assertNull(root.slotRef());
        assertEquals(128L, root.networkStored());
        assertFalse(root.missingProducer());

        DependencyTreeNode firstPat = up.get(1);
        assertEquals(DependencyTreeNode.NodeKind.PATTERN, firstPat.nodeKind());
        assertEquals(0, firstPat.parentIndex());
        assertNotNull(firstPat.slotRef());
        assertEquals(1, firstPat.depth());

        // 从 patternKey 出发的上游查询（p2 输出 c，depth=2 到达 d -> e）
        List<DependencyTreeNode> upFromPattern = graph.queryUpstream(p2.patternKey(), 2);
        Set<String> upPatKeys = upFromPattern.stream().map(DependencyTreeNode::key).collect(Collectors.toSet());
        assertEquals(DependencyTreeNode.NodeKind.PATTERN, upFromPattern.get(0).nodeKind());
        assertTrue(upPatKeys.contains("item:test:c"));
        assertTrue(upPatKeys.contains("item:test:d"));
        assertTrue(upPatKeys.contains("item:test:e"));
        assertFalse(upPatKeys.contains("item:test:f"));

        // 下游 3 层查询（从 f 出发：depth 0=f, 1=p5->e, 2=p4->d, 3=p3->c；不包含 b/a）
        List<DependencyTreeNode> down = graph.queryDownstream("test:f", 3);
        Set<String> downKeys = down.stream().map(DependencyTreeNode::key).collect(Collectors.toSet());
        assertTrue(downKeys.contains("item:test:f"));
        assertTrue(downKeys.contains("item:test:e"));
        assertTrue(downKeys.contains("item:test:d"));
        assertTrue(downKeys.contains("item:test:c"));
        assertFalse(downKeys.contains("item:test:b"));
        assertFalse(downKeys.contains("item:test:a"));
        assertEquals(3, down.stream().mapToInt(DependencyTreeNode::depth).max().orElse(-1));

        // 带环图上的上下游查询必须有限终止并标记 cycle=true
        PatternEntrySnapshot loop1 = validPattern(10, PatternType.PROCESSING, List.of(item("test:x", "X", 1)), List.of(item("test:y", "Y", 1)));
        PatternEntrySnapshot loop2 = validPattern(11, PatternType.PROCESSING, List.of(item("test:y", "Y", 1)), List.of(item("test:x", "X", 1)));
        DependencyGraph cyclicGraph = new DependencyGraph(List.of(loop1, loop2), Map.of());

        List<DependencyTreeNode> cyclicUp = cyclicGraph.queryUpstream("item:test:x", 10);
        assertTrue(cyclicUp.stream().anyMatch(DependencyTreeNode::cycle));
        assertTrue(cyclicUp.size() < 20);

        List<DependencyTreeNode> cyclicDown = cyclicGraph.queryDownstream("item:test:x", 10);
        assertTrue(cyclicDown.stream().anyMatch(DependencyTreeNode::cycle));
        assertTrue(cyclicDown.size() < 20);
    }

    @Test
    void detectsMissingProducersExcludingStockedAndProducedInputs() {
        // p1: missing_ore (库存0, 无产出) + stocked_coal (库存64, 无产出) + water (库存0, 无产出) -> iron_ingot
        // p2: iron_ingot (库存0, 有p1产出) -> iron_gear
        // broken: 无效样板（其输入不得混入缺失前置）
        PatternEntrySnapshot p1 = validPattern(
                0,
                PatternType.PROCESSING,
                List.of(
                        item("test:missing_ore", "Missing Ore", 1),
                        item("test:stocked_coal", "Coal", 1),
                        fluid("minecraft:water", "Water", 1000)
                ),
                List.of(item("minecraft:iron_ingot", "Iron Ingot", 2))
        );
        PatternEntrySnapshot p2 = validPattern(
                1,
                PatternType.CRAFTING,
                List.of(item("minecraft:iron_ingot", "Iron Ingot", 4)),
                List.of(item("test:iron_gear", "Iron Gear", 1))
        );
        PatternEntrySnapshot broken = invalidPattern(2, PatternValidator.CODE_MISSING_CONTENT, "mod:missing_part");

        DependencyGraph graph = new DependencyGraph(
                List.of(p1, p2, broken),
                Map.of("item:test:stocked_coal", 64L)
        );

        assertEquals(3, graph.getTotalPatterns());
        assertEquals(2, graph.getValidPatterns());
        assertEquals(1, graph.getInvalidPatterns());

        List<MissingProducerEntry> missing = graph.findMissingProducers();
        Set<String> missingKeys = missing.stream().map(MissingProducerEntry::qualifiedKey).collect(Collectors.toSet());

        assertEquals(Set.of("item:test:missing_ore", "fluid:minecraft:water"), missingKeys);
        assertFalse(missingKeys.contains("item:test:stocked_coal"));
        assertFalse(missingKeys.contains("item:minecraft:iron_ingot"));
        assertFalse(missingKeys.contains("item:mod:missing_part"));

        MissingProducerEntry oreEntry = missing.stream()
                .filter(m -> m.qualifiedKey().equals("item:test:missing_ore"))
                .findFirst()
                .orElseThrow();
        assertEquals(0L, oreEntry.networkStored());
        assertEquals(List.of(p1.patternKey()), oreEntry.affectedPatternKeys());
        assertEquals(List.of(p1.slot()), oreEntry.affectedSlots());

        // 下游查询节点上的 missingProducer 与 networkStored 标志核验
        List<DependencyTreeNode> down = graph.queryDownstream("item:test:iron_gear", 3);
        DependencyTreeNode coalNode = down.stream()
                .filter(n -> n.key().equals("item:test:stocked_coal"))
                .findFirst()
                .orElseThrow();
        assertEquals(64L, coalNode.networkStored());
        assertFalse(coalNode.missingProducer());

        DependencyTreeNode oreNode = down.stream()
                .filter(n -> n.key().equals("item:test:missing_ore"))
                .findFirst()
                .orElseThrow();
        assertEquals(0L, oreNode.networkStored());
        assertTrue(oreNode.missingProducer());
    }

    @Test
    void detectsTwoNodeThreeNodeSelfLoopCyclesAndReturnsEmptyForAcyclicDag() {
        // 1. 2 节点环 A <-> B
        DependencyGraph twoCycleGraph = new DependencyGraph(List.of(
                validPattern(0, PatternType.CRAFTING, List.of(item("test:a", "A", 1)), List.of(item("test:b", "B", 1))),
                validPattern(1, PatternType.CRAFTING, List.of(item("test:b", "B", 1)), List.of(item("test:a", "A", 1)))
        ), Map.of());
        assertEquals(
                List.of(List.of("item:test:a", "item:test:b", "item:test:a")),
                twoCycleGraph.findCycles()
        );

        // 2. 3 节点环 A -> B -> C -> A + 自环 X -> X
        DependencyGraph threeCycleGraph = new DependencyGraph(List.of(
                validPattern(0, PatternType.PROCESSING, List.of(item("test:a", "A", 1)), List.of(item("test:b", "B", 1))),
                validPattern(1, PatternType.PROCESSING, List.of(item("test:b", "B", 1)), List.of(item("test:c", "C", 1))),
                validPattern(2, PatternType.PROCESSING, List.of(item("test:c", "C", 1)), List.of(item("test:a", "A", 1))),
                validPattern(3, PatternType.PROCESSING, List.of(item("test:x", "X", 1)), List.of(item("test:x", "X", 2)))
        ), Map.of());
        assertEquals(
                List.of(
                        List.of("item:test:a", "item:test:b", "item:test:c", "item:test:a"),
                        List.of("item:test:x", "item:test:x")
                ),
                threeCycleGraph.findCycles()
        );

        // 3. 无环菱形 DAG：raw -> left, raw -> right, left + right -> final
        DependencyGraph dag = new DependencyGraph(List.of(
                validPattern(0, PatternType.CRAFTING, List.of(item("test:raw", "Raw", 1)), List.of(item("test:left", "Left", 1))),
                validPattern(1, PatternType.CRAFTING, List.of(item("test:raw", "Raw", 1)), List.of(item("test:right", "Right", 1))),
                validPattern(2, PatternType.CRAFTING, List.of(item("test:left", "Left", 1), item("test:right", "Right", 1)), List.of(item("test:final", "Final", 1)))
        ), Map.of());
        assertTrue(dag.findCycles().isEmpty());
    }

    @Test
    void validatesSummaryClassificationAndFilteringHelpers() {
        PatternEntrySnapshot valid = validPattern(
                0, PatternType.PROCESSING,
                List.of(item("minecraft:sand", "Sand", 1)),
                List.of(item("minecraft:glass", "Glass", 1))
        );
        PatternEntrySnapshot broken1 = invalidPattern(1, PatternValidator.CODE_RECIPE_NOT_FOUND, "mod:old_recipe");
        PatternEntrySnapshot broken2 = invalidPattern(2, PatternValidator.CODE_MISSING_CONTENT, "mod:gone_item");

        PatternValidator.ValidationSummary summary = PatternValidator.summarize(List.of(valid, broken1, broken2));
        assertEquals(3, summary.totalPatterns());
        assertEquals(1, summary.validPatterns());
        assertEquals(2, summary.invalidPatterns());
        assertEquals(1, summary.invalidReasonCounts().get(PatternValidator.CODE_RECIPE_NOT_FOUND));
        assertEquals(1, summary.invalidReasonCounts().get(PatternValidator.CODE_MISSING_CONTENT));

        assertEquals(
                "ae2toolkit.pattern.invalid.recipe_not_found",
                PatternValidator.translationKeyForReason(PatternValidator.CODE_RECIPE_NOT_FOUND)
        );
        assertEquals(
                PatternValidator.CODE_MISSING_CONTENT,
                PatternValidator.classifyException(new IllegalArgumentException("Pattern references missing content"))
        );
        assertEquals(
                PatternValidator.CODE_RECIPE_NOT_FOUND,
                PatternValidator.classifyException(new IllegalArgumentException("Pattern references unknown recipe mod:foo"))
        );

        List<PatternEntrySnapshot> all = List.of(valid, broken1, broken2);
        assertEquals(2, PatternValidator.filterEntries(all, "invalid").size());
        assertEquals(1, PatternValidator.filterEntries(all, "valid").size());
        assertEquals(1, PatternValidator.filterEntries(all, "glass").size());
        assertEquals(1, PatternValidator.filterEntries(all, "old_recipe").size());
    }

    @Test
    void benchmarksOneThousandPatternsUnder200Millis() {
        List<PatternEntrySnapshot> entries = new ArrayList<>(1000);
        Map<String, Long> stock = new HashMap<>();

        // 构建 1,000 张混合样板：多层树、线性链、缺失前置与 5 个循环依赖
        for (int i = 0; i < 980; i++) {
            String inKey1 = "test:item_" + i;
            String inKey2 = "test:base_" + (i % 40);
            String outKey = "test:item_" + (i + 1);
            entries.add(validPattern(
                    i,
                    i % 2 == 0 ? PatternType.CRAFTING : PatternType.PROCESSING,
                    List.of(item(inKey1, "Item " + i, 1), item(inKey2, "Base " + (i % 40), 2)),
                    List.of(item(outKey, "Item " + (i + 1), 1))
            ));
        }
        // 给一半基础材料库存，另一半保持缺失前置
        for (int b = 0; b < 20; b++) {
            stock.put("item:test:base_" + b, 500L);
        }
        // 加入 5 组 4 节点环（20 张样板，总计 1,000 张）
        for (int c = 0; c < 5; c++) {
            for (int step = 0; step < 4; step++) {
                int slot = 980 + c * 4 + step;
                String from = "test:cyc_" + c + "_" + step;
                String to = "test:cyc_" + c + "_" + ((step + 1) % 4);
                entries.add(validPattern(
                        slot,
                        PatternType.PROCESSING,
                        List.of(item(from, from, 1)),
                        List.of(item(to, to, 1))
                ));
            }
        }
        assertEquals(1000, entries.size());

        // JIT 预热
        DependencyGraph warmup = new DependencyGraph(entries, stock);
        warmup.queryUpstream("item:test:item_500", 3);
        warmup.queryDownstream("item:test:item_500", 3);
        warmup.findMissingProducers();
        warmup.findCycles();

        // 正式计时：构图 + 3 层上游 + 3 层下游 + 缺失前置 + 循环检测
        long startNanos = System.nanoTime();
        DependencyGraph graph = new DependencyGraph(entries, stock);
        List<DependencyTreeNode> up = graph.queryUpstream("item:test:item_500", 3);
        List<DependencyTreeNode> down = graph.queryDownstream("item:test:item_500", 3);
        List<MissingProducerEntry> missing = graph.findMissingProducers();
        List<List<String>> cycles = graph.findCycles();
        long elapsedNanos = System.nanoTime() - startNanos;

        assertFalse(up.isEmpty());
        assertFalse(down.isEmpty());
        assertEquals(21, missing.size()); // base_20..39 (20) + item_0 (1)
        assertEquals(5, cycles.size());
        assertTrue(
                elapsedNanos < 200_000_000L,
                "Expected 1,000-pattern graph build + queries in < 200 ms, took " + (elapsedNanos / 1_000_000.0) + " ms"
        );
    }
}
