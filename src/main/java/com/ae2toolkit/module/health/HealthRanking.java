package com.ae2toolkit.module.health;

import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.energy.IEnergyService;
import com.ae2toolkit.config.Ae2ToolkitConfig;
import com.ae2toolkit.core.ae2access.Ae2GridAccess;
import com.ae2toolkit.core.ae2access.Ae2TickAccess;
import com.ae2toolkit.core.snapshot.GridSnapshot;
import com.ae2toolkit.core.snapshot.GridSnapshotHeader;
import com.ae2toolkit.core.snapshot.NodeSnapshot;
import com.ae2toolkit.module.multiblock.MultiblockInspector;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * 网络体检快照构建与多维度排行引擎：
 * - 优先使用 AE2 Tick/L2 Mixin，并自动回退通用 BlockEntityProfiler 与被动设备标记，避免节点全显示「暂无数据」；
 * - 默认开启多方块聚合（如组装矩阵/合成 CPU/量子计算机/控制器阵列/ECO 集群）与单方块同类聚合
 *   （如数百个能源元件/线缆/驱动器默认收起只显示总和，可展开查看每个成员）。
 */
public final class HealthRanking {
    private static final ResourceLocation UNKNOWN_DIM = ResourceLocation.fromNamespaceAndPath("minecraft", "unknown");

    public static final String FILTER_PREFIX_FLAT = "@flat:";
    public static final String FILTER_PREFIX_GROUP = "@group:";

    private HealthRanking() {
    }

    /**
     * 在服务端主线程为指定网络生成完整的不可变体检快照（支持聚合视图、平铺视图及按组展开）。
     */
    public static GridSnapshot buildGridSnapshot(
            int gridId,
            IGrid grid,
            RankMetric sortMetric,
            boolean ascending,
            String filterText
    ) {
        String rawFilter = filterText == null ? "" : filterText.trim();
        boolean flatMode = false;
        String targetGroupKey = null;
        String effectiveFilter = rawFilter;

        if (rawFilter.startsWith(FILTER_PREFIX_GROUP)) {
            targetGroupKey = rawFilter.substring(FILTER_PREFIX_GROUP.length()).trim();
            effectiveFilter = "";
            flatMode = true;
        } else if (rawFilter.startsWith(FILTER_PREFIX_FLAT)) {
            flatMode = true;
            effectiveFilter = rawFilter.substring(FILTER_PREFIX_FLAT.length()).trim();
        }

        long nowMillis = System.currentTimeMillis();
        long nowSecond = nowMillis / 1000L;
        boolean ae2Monitor = Ae2TickAccess.isAe2TickMonitoringEnabled();
        boolean countersEnabled = IoCounters.isEnabled() && Ae2ToolkitConfig.isEnableIoCounters();
        boolean l2TimerActive = countersEnabled && MixinHookStatus.isTickTimerAvailable();
        boolean ioHooksActive = countersEnabled && MixinHookStatus.isAnyIoHookAvailable();

        IEnergyService energy = grid.getEnergyService();
        int totalNodes = 0;
        int activeNodes = 0;
        double totalIdlePower = 0.0;
        List<NodeSnapshot> rawSnapshots = new ArrayList<>();

        for (IGridNode node : grid.getNodes()) {
            totalNodes++;
            boolean active = node.isActive();
            if (active) {
                activeNodes++;
            }
            double idlePower = node.getIdlePowerUsage();
            totalIdlePower += idlePower;

            ServerLevel level = node.getLevel();
            ResourceLocation dim = level != null ? level.dimension().location() : UNKNOWN_DIM;
            BlockPos pos = Ae2GridAccess.getNodePosition(node).orElse(BlockPos.ZERO);
            Direction side = Ae2GridAccess.getNodeSide(node).orElse(null);
            boolean chunkLoaded = level != null && level.isLoaded(pos);

            Item item = Ae2GridAccess.getNodeVisualItem(node);
            ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(item);
            String nameKey = item.getDescriptionId();
            String customName = Ae2GridAccess.getNodeCustomName(node)
                    .map(Component::getString)
                    .orElse("");

            NodeMetrics metrics = IoCounters.getMetricsIfPresent(node);
            if (metrics == null) {
                TickCollector.getInstance().sampleSingleNode(grid, node, nowSecond, ae2Monitor);
                metrics = IoCounters.getMetricsIfPresent(node);
            }

            double avgTick = 0.0;
            double maxTick = 0.0;
            double freq = 0.0;
            double osc = 0.0;
            double ioPerSec = 0.0;
            MetricSource tickSource = MetricSource.PASSIVE;
            MetricSource ioSource = ioHooksActive ? MetricSource.L2_MIXIN_TIMER : MetricSource.UNAVAILABLE;

            if (metrics != null) {
                NodeMetrics.WindowSummary summary = metrics.summarize(
                        nowSecond,
                        NodeMetrics.WINDOW_SECONDS,
                        ae2Monitor,
                        l2TimerActive,
                        ioHooksActive
                );
                avgTick = summary.avgTickMicros();
                maxTick = summary.maxTickMicros();
                freq = summary.ticksPerSecond();
                osc = OscillationAnalyzer.computeScore(summary);
                ioPerSec = summary.ioPerSecond();
                tickSource = summary.tickSource() == MetricSource.UNAVAILABLE ? MetricSource.PASSIVE : summary.tickSource();
                ioSource = summary.ioSource();
            }

            BlockEntity be = (chunkLoaded && level != null) ? level.getBlockEntity(pos) : null;
            if (be != null && !tickSource.isExact()) {
                NodeMetrics.WindowSummary beSummary = BlockEntityProfiler.summarizeIfTracked(be, nowSecond);
                if (beSummary != null) {
                    avgTick = beSummary.avgTickMicros();
                    maxTick = beSummary.maxTickMicros();
                    freq = beSummary.ticksPerSecond();
                    tickSource = MetricSource.L2_MIXIN_TIMER;
                }
            }

            byte groupKind = NodeSnapshot.GROUP_SINGLE;
            String groupKey = "";
            String groupLabel = "";

            if (be != null && side == null) {
                Optional<MultiblockInspector.MultiblockInfo> mbOpt = MultiblockInspector.inspect(be, node, nowSecond);
                if (mbOpt.isPresent()) {
                    MultiblockInspector.MultiblockInfo mb = mbOpt.get();
                    groupKind = NodeSnapshot.GROUP_MULTIBLOCK;
                    groupKey = mb.groupKey();
                    String dims = mb.dimensionsText();
                    groupLabel = dims.isEmpty() ? mb.displayName() : (mb.displayName() + " (" + dims + ")");
                }
            }

            if (groupKind == NodeSnapshot.GROUP_SINGLE && customName.isEmpty()) {
                // 单方块简单连接/同类设备默认归入同类聚合键（多于 1 个时在聚合视图中自动收起）
                groupKind = NodeSnapshot.GROUP_SIMPLE_CLUSTER;
                groupKey = "simple:" + itemId + ":" + dim;
                groupLabel = "";
            }

            rawSnapshots.add(new NodeSnapshot(
                    itemId,
                    nameKey,
                    dim,
                    pos,
                    side,
                    customName,
                    active,
                    chunkLoaded,
                    avgTick,
                    maxTick,
                    freq,
                    osc,
                    ioPerSec,
                    idlePower,
                    tickSource,
                    ioSource,
                    groupKind,
                    groupKey,
                    groupLabel,
                    1,
                    active ? 1 : 0
            ));
        }

        List<NodeSnapshot> resultNodes;
        if (targetGroupKey != null) {
            List<NodeSnapshot> members = new ArrayList<>();
            for (NodeSnapshot s : rawSnapshots) {
                if (targetGroupKey.equals(s.groupKey())) {
                    members.add(s);
                }
            }
            resultNodes = filterAndSort(members, sortMetric, ascending, "");
        } else if (flatMode) {
            resultNodes = filterAndSort(rawSnapshots, sortMetric, ascending, effectiveFilter);
        } else {
            List<NodeSnapshot> aggregated = aggregateGroups(rawSnapshots);
            resultNodes = filterAndSort(aggregated, sortMetric, ascending, effectiveFilter);
        }

        GridSnapshotHeader header = new GridSnapshotHeader(
                gridId,
                totalNodes,
                activeNodes,
                energy.getAvgPowerUsage(),
                energy.getAvgPowerInjection(),
                totalIdlePower,
                nowMillis,
                l2TimerActive || (countersEnabled && MixinHookStatus.isBlockEntityTimerAvailable()),
                ioHooksActive,
                ae2Monitor
        );
        return new GridSnapshot(header, resultNodes);
    }

    /**
     * 将相同多方块实例及同类单方块简单设备聚合成单一摘要行（仅保留总和；仅 1 个成员的保持普通单节点）。
     */
    public static List<NodeSnapshot> aggregateGroups(List<NodeSnapshot> rawNodes) {
        Map<String, List<NodeSnapshot>> buckets = new LinkedHashMap<>();
        List<NodeSnapshot> ungrouped = new ArrayList<>();

        for (NodeSnapshot s : rawNodes) {
            if (s.groupKind() != NodeSnapshot.GROUP_SINGLE && s.groupKey() != null && !s.groupKey().isEmpty()) {
                buckets.computeIfAbsent(s.groupKey(), k -> new ArrayList<>()).add(s);
            } else {
                ungrouped.add(s);
            }
        }

        List<NodeSnapshot> output = new ArrayList<>(buckets.size() + ungrouped.size());
        output.addAll(ungrouped);

        for (Map.Entry<String, List<NodeSnapshot>> entry : buckets.entrySet()) {
            List<NodeSnapshot> members = entry.getValue();
            if (members.size() == 1) {
                NodeSnapshot single = members.get(0);
                // 单节点多方块保留多方块标记，普通单方块取消集群标记
                if (single.groupKind() == NodeSnapshot.GROUP_SIMPLE_CLUSTER) {
                    output.add(new NodeSnapshot(
                            single.itemId(), single.nameTranslationKey(), single.dimension(), single.pos(),
                            single.side(), single.customName(), single.active(), single.chunkLoaded(),
                            single.avgTickMicros(), single.maxTickMicros(), single.ticksPerSecond(),
                            single.oscillationScore(), single.ioPerSecond(), single.idlePower(),
                            single.tickSource(), single.ioSource(),
                            NodeSnapshot.GROUP_SINGLE, "", "", 1, single.active() ? 1 : 0
                    ));
                } else {
                    output.add(single);
                }
                continue;
            }

            NodeSnapshot rep = members.get(0);
            int count = members.size();
            int activeCount = 0;
            boolean allLoaded = true;
            double sumAvg = 0.0;
            double maxPeak = 0.0;
            double sumFreq = 0.0;
            double maxOsc = 0.0;
            double sumIo = 0.0;
            double sumIdle = 0.0;
            MetricSource bestTickSource = MetricSource.PASSIVE;
            MetricSource bestIoSource = MetricSource.UNAVAILABLE;

            for (NodeSnapshot m : members) {
                if (m.active()) {
                    activeCount++;
                }
                if (!m.chunkLoaded()) {
                    allLoaded = false;
                }
                sumAvg += m.avgTickMicros();
                if (m.maxTickMicros() > maxPeak) {
                    maxPeak = m.maxTickMicros();
                }
                sumFreq += m.ticksPerSecond();
                if (m.oscillationScore() > maxOsc) {
                    maxOsc = m.oscillationScore();
                }
                sumIo += m.ioPerSecond();
                sumIdle += m.idlePower();
                if (sourceRank(m.tickSource()) > sourceRank(bestTickSource)) {
                    bestTickSource = m.tickSource();
                }
                if (sourceRank(m.ioSource()) > sourceRank(bestIoSource)) {
                    bestIoSource = m.ioSource();
                }
            }

            output.add(new NodeSnapshot(
                    rep.itemId(),
                    rep.nameTranslationKey(),
                    rep.dimension(),
                    rep.pos(),
                    null,
                    rep.groupLabel(),
                    activeCount == count,
                    allLoaded,
                    sumAvg,
                    maxPeak,
                    sumFreq,
                    maxOsc,
                    sumIo,
                    sumIdle,
                    bestTickSource,
                    bestIoSource,
                    rep.groupKind(),
                    rep.groupKey(),
                    rep.groupLabel(),
                    count,
                    activeCount
            ));
        }

        return output;
    }

    private static int sourceRank(MetricSource src) {
        return switch (src) {
            case AE2_TICK_MONITOR -> 4;
            case L2_MIXIN_TIMER -> 3;
            case TRACKER_RATE_ONLY -> 2;
            case PASSIVE -> 1;
            case UNAVAILABLE -> 0;
        };
    }

    /**
     * 纯快照过滤与排序（不触碰任何 AE2 对象，可在异步线程与 JUnit 中直接调用）。
     */
    public static List<NodeSnapshot> filterAndSort(
            List<NodeSnapshot> input,
            RankMetric metric,
            boolean ascending,
            String filterText
    ) {
        String normalizedFilter = filterText == null ? "" : filterText.trim().toLowerCase(Locale.ROOT);
        List<NodeSnapshot> result = new ArrayList<>(input.size());
        for (NodeSnapshot s : input) {
            if (!normalizedFilter.isEmpty() && !matchesFilter(s, normalizedFilter)) {
                continue;
            }
            result.add(s);
        }

        Comparator<NodeSnapshot> comparator = comparatorFor(metric == null ? RankMetric.AVG_TICK : metric);
        if (!ascending) {
            comparator = comparator.reversed();
        }
        comparator = comparator
                .thenComparingInt(s -> s.pos().getX())
                .thenComparingInt(s -> s.pos().getY())
                .thenComparingInt(s -> s.pos().getZ());
        result.sort(comparator);
        return result;
    }

    public static List<NodeSnapshot> topN(List<NodeSnapshot> sorted, int limit) {
        int safeLimit = Math.max(0, Math.min(limit, sorted.size()));
        return List.copyOf(sorted.subList(0, safeLimit));
    }

    public static double valueOf(NodeSnapshot snapshot, RankMetric metric) {
        return switch (metric) {
            case AVG_TICK -> snapshot.avgTickMicros();
            case MAX_TICK -> snapshot.maxTickMicros();
            case FREQ -> snapshot.ticksPerSecond();
            case OSCILLATION -> snapshot.oscillationScore();
            case IO -> snapshot.ioPerSecond();
            case IDLE_POWER -> snapshot.idlePower();
        };
    }

    private static Comparator<NodeSnapshot> comparatorFor(RankMetric metric) {
        return Comparator.comparingDouble(s -> valueOf(s, metric));
    }

    private static boolean matchesFilter(NodeSnapshot s, String filterLower) {
        if (s.itemId().toString().toLowerCase(Locale.ROOT).contains(filterLower)) {
            return true;
        }
        if (s.nameTranslationKey().toLowerCase(Locale.ROOT).contains(filterLower)) {
            return true;
        }
        if (!s.customName().isEmpty() && s.customName().toLowerCase(Locale.ROOT).contains(filterLower)) {
            return true;
        }
        if (!s.groupLabel().isEmpty() && s.groupLabel().toLowerCase(Locale.ROOT).contains(filterLower)) {
            return true;
        }
        String posStr = s.pos().getX() + "," + s.pos().getY() + "," + s.pos().getZ();
        return posStr.contains(filterLower) || s.dimension().toString().toLowerCase(Locale.ROOT).contains(filterLower);
    }
}
