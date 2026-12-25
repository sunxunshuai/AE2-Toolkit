package com.ae2toolkit.perf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import com.ae2toolkit.core.budget.TickBudget;
import com.ae2toolkit.core.grid.GridRegistry;
import com.ae2toolkit.core.snapshot.NodeSnapshot;
import com.ae2toolkit.module.health.HealthRanking;
import com.ae2toolkit.module.health.IoCounters;
import com.ae2toolkit.module.health.IoKind;
import com.ae2toolkit.module.health.MetricSource;
import com.ae2toolkit.module.health.NodeMetrics;
import com.ae2toolkit.module.health.OscillationAnalyzer;
import com.ae2toolkit.module.health.RankMetric;
import com.ae2toolkit.module.health.TickCollector;
import com.ae2toolkit.module.pattern.DependencyGraph;
import com.ae2toolkit.module.pattern.DependencyQueryResult;
import com.ae2toolkit.module.pattern.PatternEntrySnapshot;
import com.ae2toolkit.module.pattern.PatternIndex;
import com.ae2toolkit.module.pattern.PatternSlotRef;
import com.ae2toolkit.module.pattern.PatternStackRef;
import com.ae2toolkit.module.pattern.PatternType;
import com.ae2toolkit.module.pattern.PatternValidator;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * T19 性能基准与弱引用内存泄漏测试（纯 JUnit 5，不依赖 Minecraft 服务端启动）：
 * 1. 验证 GridRegistry / IoCounters / TickCollector / PatternIndex 对已销毁 IGrid / IGridNode 均能被 GC 完整回收至 0；
 * 2. 验证 500 节点 + 200 µs TickBudget + 震荡分析 + 3 并发 HealthRanking + 1,000 样板 DependencyGraph 的开销显著低于 0.3 ms/tick。
 */
class MemoryLeakAndBudgetBenchmarkTest {
    private static final ResourceLocation OVERWORLD = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");
    private static final ResourceLocation STORAGE_BUS_ID = ResourceLocation.fromNamespaceAndPath("ae2", "storage_bus");

    @BeforeEach
    void setUp() {
        IoCounters.clearOnServerStop();
        IoCounters.setEnabled(true);
        TickCollector.getInstance().clearOnServerStop();
        PatternIndex.getInstance().clearOnServerStop();
    }

    @AfterEach
    void tearDown() {
        IoCounters.clearOnServerStop();
        TickCollector.getInstance().clearOnServerStop();
        PatternIndex.getInstance().clearOnServerStop();
    }

    @Test
    void weakReferenceTrackingReclaimsDestroyedGridsAndNodes() throws Exception {
        GridRegistry registry = new GridRegistry(Collections::emptyList);
        int gridCount = 12;
        int nodesPerGrid = 10;

        WeakTrackingProbe probe = populateAndDropSyntheticGrids(registry, gridCount, nodesPerGrid);
        assertEquals(gridCount, probe.gridRefs().size());
        assertEquals(gridCount * nodesPerGrid, probe.nodeRefs().size());

        // 触发 GC 循环，等待弱引用全部被回收并清理
        boolean reclaimed = false;
        for (int attempt = 0; attempt < 50; attempt++) {
            System.gc();
            // 轻微分配以促使 HotSpot 清理弱引用队列
            byte[] pressure = new byte[256 * 1024];
            if (pressure[0] == 1) {
                throw new AssertionError("unreachable");
            }
            Thread.sleep(25L);

            int trackedGrids = registry.getTrackedGridCount();
            int trackedNodes = IoCounters.getTrackedNodeCount();
            int cachedPatternGrids = getPatternIndexCacheSize();
            if (trackedGrids == 0 && trackedNodes == 0 && cachedPatternGrids == 0) {
                reclaimed = true;
                break;
            }
        }

        assertTrue(
                reclaimed,
                String.format(
                        Locale.ROOT,
                        "Expected weak references to be reclaimed: grids=%d, ioNodes=%d, patternGrids=%d",
                        registry.getTrackedGridCount(),
                        IoCounters.getTrackedNodeCount(),
                        getPatternIndexCacheSize()
                )
        );
        assertEquals(0, registry.getTrackedGridCount(), "GridRegistry tracked count should return to 0");
        assertEquals(0, IoCounters.getTrackedNodeCount(), "IoCounters tracked node count should return to 0");
        assertEquals(0, getPatternIndexCacheSize(), "PatternIndex WeakHashMap cache should return to 0");
        assertEquals(0, TickCollector.getInstance().getPendingSliceCount(), "TickCollector pending slice queue should be empty");
    }

    @Test
    void tickBudgetAndHighLoadBenchmarkStaysUnderBudget() throws Exception {
        final int nodeCount = 500;
        final int nodesPerSlice = 64;
        final int budgetMicros = 200;
        final int simulatedTicks = 100;
        final long baseSecond = 1_700_000_000L;

        // 1. 构造 500 个活跃 NodeMetrics 并填充 60 秒窗口内的 tick/速率反转/IO 样本
        List<NodeMetrics> metricsList = new ArrayList<>(nodeCount);
        for (int i = 0; i < nodeCount; i++) {
            NodeMetrics m = new NodeMetrics();
            boolean oscillating = (i % 5 == 0);
            for (int s = 0; s < 30; s++) {
                long sec = baseSecond + s;
                m.recordL2Tick(sec, 2_500L + (i % 40) * 100L);
                int rate = oscillating ? ((s % 2 == 0) ? 5 : 40) : 20;
                boolean sleeping = oscillating && (s % 3 == 0);
                m.recordRateSample(sec, rate, sleeping);
                if (i % 3 == 0) {
                    m.recordIo(sec, IoKind.STORAGE_BUS_SCAN);
                }
            }
            metricsList.add(m);
        }

        // 2. 配置 200 µs TickBudget 周期分片采样任务（模拟 TickCollector：每 20 tick 启动一轮，每片 64 节点）
        TickBudget budget = new TickBudget(System::nanoTime, () -> budgetMicros);
        int[] sliceCursor = new int[]{0};
        long[] sampleSec = new long[]{baseSecond + 30};
        double[] oscScoreSink = new double[]{0.0};

        budget.registerPeriodic("bench:tick_collector", () -> 20, () -> {
            int processed = 0;
            long sec = sampleSec[0];
            while (processed < nodesPerSlice && sliceCursor[0] < nodeCount) {
                int idx = sliceCursor[0]++;
                NodeMetrics m = metricsList.get(idx);
                m.recordL2Tick(sec, 3_000L + (idx % 25) * 80L);
                m.recordRateSample(sec, (idx % 2 == 0) ? 5 : 40, false);
                NodeMetrics.WindowSummary ws = m.summarize(sec, 60, false, true, true);
                oscScoreSink[0] += OscillationAnalyzer.computeScore(
                        ws.rateReversals(), ws.sleepWakeToggles(), 1.0, 1.5
                );
                processed++;
            }
            if (sliceCursor[0] >= nodeCount) {
                sliceCursor[0] = 0;
                sampleSec[0]++;
                return false;
            }
            return true;
        });

        // 预热 20 tick，避免 JIT 首次编译抖动污染测量数据
        for (int t = 0; t < 20; t++) {
            budget.onServerTickPost();
        }
        budget.resetOnServerStop();
        sliceCursor[0] = 0;

        // 正式运行 100 模拟 tick
        for (int t = 0; t < simulatedTicks; t++) {
            budget.onServerTickPost();
        }

        double avgTickMs = budget.getAverageMillisPerTick();
        double maxTickMs = budget.getMaxMillisPerTick();
        long deferredTicks = budget.getDeferredTicks();

        // 3. 构建 500 个不可变 NodeSnapshot，执行 3 路并发 HealthRanking 排行压测
        List<NodeSnapshot> nodeSnapshots = new ArrayList<>(nodeCount);
        long snapshotSec = sampleSec[0];
        for (int i = 0; i < nodeCount; i++) {
            NodeMetrics.WindowSummary ws = metricsList.get(i).summarize(snapshotSec, 60, false, true, true);
            double osc = OscillationAnalyzer.computeScore(ws.rateReversals(), ws.sleepWakeToggles(), 1.0, 1.5);
            nodeSnapshots.add(new NodeSnapshot(
                    STORAGE_BUS_ID,
                    "item.ae2.storage_bus",
                    OVERWORLD,
                    new BlockPos(i, 64, i % 32),
                    null,
                    i % 10 == 0 ? "Storage#" + i : "",
                    true,
                    true,
                    ws.avgTickMicros(),
                    ws.maxTickMicros(),
                    ws.ticksPerSecond(),
                    osc,
                    ws.ioPerSecond(),
                    1.0,
                    MetricSource.L2_MIXIN_TIMER,
                    MetricSource.L2_MIXIN_TIMER
            ));
        }

        ExecutorService rankingPool = Executors.newFixedThreadPool(3);
        long rankingElapsedNanos;
        try {
            List<Callable<List<NodeSnapshot>>> rankingTasks = List.of(
                    () -> HealthRanking.filterAndSort(nodeSnapshots, RankMetric.AVG_TICK, false, ""),
                    () -> HealthRanking.filterAndSort(nodeSnapshots, RankMetric.OSCILLATION, false, ""),
                    () -> HealthRanking.filterAndSort(nodeSnapshots, RankMetric.IO, false, "")
            );
            long rankStart = System.nanoTime();
            List<Future<List<NodeSnapshot>>> futures = rankingPool.invokeAll(rankingTasks);
            for (Future<List<NodeSnapshot>> f : futures) {
                List<NodeSnapshot> sorted = f.get();
                assertEquals(nodeCount, sorted.size());
            }
            rankingElapsedNanos = System.nanoTime() - rankStart;
        } finally {
            rankingPool.shutdownNow();
        }
        double rankingMs = rankingElapsedNanos / 1_000_000.0;

        // 4. 构建 1,000 样板 DependencyGraph（含深链、缺失前置与循环依赖）并执行完整查询
        List<PatternEntrySnapshot> patterns = buildSyntheticPatterns(1000);
        Map<String, Long> stock = new HashMap<>();
        stock.put("item:bench:raw_0", 10_000L);

        long graphStart = System.nanoTime();
        DependencyGraph graph = new DependencyGraph(patterns, stock);
        DependencyQueryResult queryResult = graph.query("item:bench:item_500", 6, true);
        long graphElapsedNanos = System.nanoTime() - graphStart;
        double graphMs = graphElapsedNanos / 1_000_000.0;

        System.out.printf(
                Locale.ROOT,
                "[PERF BENCHMARK] 500 nodes / 100 ticks (200us budget): avg=%.4f ms/tick, max=%.4f ms/tick, deferred=%d, oscSink=%.1f%n",
                avgTickMs, maxTickMs, deferredTicks, oscScoreSink[0]
        );
        System.out.printf(
                Locale.ROOT,
                "[PERF BENCHMARK] 3x concurrent HealthRanking (500 nodes): %.3f ms%n",
                rankingMs
        );
        System.out.printf(
                Locale.ROOT,
                "[PERF BENCHMARK] 1000-pattern DependencyGraph build+audit+query: %.3f ms (missing=%d, cycles=%d, upstream=%d, downstream=%d)%n",
                graphMs,
                queryResult.missingProducers().size(),
                queryResult.cycles().size(),
                queryResult.upstreamNodes().size(),
                queryResult.downstreamNodes().size()
        );

        assertTrue(
                avgTickMs < 0.3,
                String.format(Locale.ROOT, "Expected average TickBudget overhead < 0.3 ms/tick, got %.4f ms/tick", avgTickMs)
        );
        assertTrue(oscScoreSink[0] > 0.0, "Expected oscillating nodes to produce positive oscillation score");
        assertEquals(1000, queryResult.totalPatterns());
        assertFalse(queryResult.missingProducers().isEmpty(), "Expected synthetic graph to report missing producers");
        assertFalse(queryResult.cycles().isEmpty(), "Expected synthetic graph to detect cycle");
        assertTrue(graphMs < 1000.0, "Expected 1000-pattern DependencyGraph audit to complete in < 1000 ms, got " + graphMs);
    }

    // ---- 弱引用合成代理与基准构造辅助 ----

    private record WeakTrackingProbe(
            List<WeakReference<IGrid>> gridRefs,
            List<WeakReference<IGridNode>> nodeRefs
    ) {
    }

    /**
     * 在独立栈帧中创建并注册合成 IGrid / IGridNode 代理，返回后仅保留 WeakReference，避免局部变量意外保活。
     */
    private static WeakTrackingProbe populateAndDropSyntheticGrids(
            GridRegistry registry,
            int gridCount,
            int nodesPerGrid
    ) {
        List<WeakReference<IGrid>> gridRefs = new ArrayList<>(gridCount);
        List<WeakReference<IGridNode>> nodeRefs = new ArrayList<>(gridCount * nodesPerGrid);
        List<IGrid> strongHold = new ArrayList<>(gridCount);

        for (int g = 0; g < gridCount; g++) {
            List<IGridNode> nodes = new ArrayList<>(nodesPerGrid);
            for (int n = 0; n < nodesPerGrid; n++) {
                IGridNode node = createFakeNode();
                nodes.add(node);
                nodeRefs.add(new WeakReference<>(node));

                IoCounters.onTickHead(node);
                IoCounters.onTickReturn(node, 20, null);
                IoCounters.hitNode(node, IoKind.STORAGE_BUS_SCAN);
            }

            IGrid grid = createFakeGrid(nodes);
            strongHold.add(grid);
            gridRefs.add(new WeakReference<>(grid));

            int gridId = registry.getOrAssignId(grid);
            PatternIndex.getInstance().getOrScan(gridId, grid);
            TickCollector.getInstance().sampleSingleNode(grid, nodes.get(0), System.currentTimeMillis() / 1000L, false);
        }

        assertEquals(gridCount, registry.getTrackedGridCount());
        assertEquals(gridCount * nodesPerGrid, IoCounters.getTrackedNodeCount());
        assertTrue(getPatternIndexCacheSize() >= gridCount, "Expected PatternIndex cache to hold synthetic grids");
        java.lang.ref.Reference.reachabilityFence(strongHold);

        return new WeakTrackingProbe(gridRefs, nodeRefs);
    }

    private static IGrid createFakeGrid(List<IGridNode> nodes) {
        List<IGridNode> ownedNodes = List.copyOf(nodes);
        return (IGrid) Proxy.newProxyInstance(
                IGrid.class.getClassLoader(),
                new Class<?>[]{IGrid.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "isEmpty" -> false;
                    case "getNodes" -> ownedNodes;
                    case "size" -> ownedNodes.size();
                    case "getStorageService", "getTickManager", "getEnergyService", "getCraftingService" -> null;
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    case "toString" -> "SyntheticGrid@" + System.identityHashCode(proxy);
                    default -> null;
                }
        );
    }

    private static IGridNode createFakeNode() {
        return (IGridNode) Proxy.newProxyInstance(
                IGridNode.class.getClassLoader(),
                new Class<?>[]{IGridNode.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getOwner", "getLevel", "getGrid", "getVisualRepresentation", "getOwningPlayerProfileId" -> null;
                    case "isActive", "isOnline", "hasGridBooted", "isPowered", "meetsChannelRequirements" -> true;
                    case "getIdlePowerUsage" -> 1.0;
                    case "getOwningPlayerId" -> -1;
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    case "toString" -> "SyntheticNode@" + System.identityHashCode(proxy);
                    default -> null;
                }
        );
    }

    @SuppressWarnings("unchecked")
    private static int getPatternIndexCacheSize() {
        try {
            Field cacheField = PatternIndex.class.getDeclaredField("cache");
            cacheField.setAccessible(true);
            Map<IGrid, ?> cache = (Map<IGrid, ?>) cacheField.get(PatternIndex.getInstance());
            synchronized (cache) {
                return cache.size();
            }
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("Failed to inspect PatternIndex#cache via reflection", e);
        }
    }

    private static List<PatternEntrySnapshot> buildSyntheticPatterns(int count) {
        List<PatternEntrySnapshot> entries = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            PatternSlotRef slot = new PatternSlotRef(
                    OVERWORLD,
                    new BlockPos(i / 36, 64, 0),
                    null,
                    i % 36,
                    "BenchProvider#" + (i / 36),
                    true,
                    true
            );
            String inputId;
            if (i == 0) {
                inputId = "bench:raw_0";
            } else if (i == 1) {
                // 故意引入缺失前置（无产出且无库存）
                inputId = "bench:missing_catalyst";
            } else if (i == count - 1) {
                // 构成循环依赖：item_997 -> item_998 -> item_997
                inputId = "bench:item_" + (count - 2);
            } else {
                inputId = "bench:item_" + (i - 1);
            }
            String outputId = (i == count - 1) ? ("bench:item_" + (count - 3)) : ("bench:item_" + i);

            List<PatternStackRef> inputs = List.of(new PatternStackRef("item", inputId, inputId, 1L));
            List<PatternStackRef> outputs = List.of(new PatternStackRef("item", outputId, outputId, 1L));
            entries.add(new PatternEntrySnapshot(
                    slot,
                    slot.slotKey(),
                    PatternType.PROCESSING,
                    true,
                    PatternValidator.CODE_VALID,
                    "",
                    inputId + " -> " + outputId,
                    inputs,
                    outputs,
                    "hash_" + i
            ));
        }
        return entries;
    }
}
