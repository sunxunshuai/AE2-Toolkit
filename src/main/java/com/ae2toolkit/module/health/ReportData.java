package com.ae2toolkit.module.health;

import com.ae2toolkit.core.grid.GridSummary;
import com.ae2toolkit.core.snapshot.NodeSnapshot;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 诊断导出报告的纯不可变数据快照集合。
 * 不含任何 AE2 / Level / BlockEntity / ServerPlayer 引用，可安全传递至后台 I/O 线程序列化为 Markdown 与 JSON。
 */
public record ReportData(
        ServerOverview overview,
        DataSourceLegend dataSources,
        List<GridReportSection> grids
) {
    public ReportData {
        grids = grids == null ? List.of() : List.copyOf(grids);
    }

    /**
     * 服务端整体概览与 AE2 Toolkit 自身性能统计。
     */
    public record ServerOverview(
            String generatedAtIso,
            String scope,
            int captureDurationSeconds,
            int onlinePlayers,
            int trackedGrids,
            int trackedNodes,
            double selfAvgMsPerTick,
            double selfMaxMsPerTick,
            int tickBudgetMicros
    ) {
    }

    /**
     * 指标数据来源与 Mixin 钩子挂载图例（向读者明确区分精确耗时、估算频率与不可用指标）。
     */
    public record DataSourceLegend(
            boolean ae2TickMonitorEnabled,
            boolean l2TickHookAvailable,
            boolean l2IoHookAvailable,
            boolean ioCountersConfigEnabled,
            List<String> loadedHooks,
            List<String> missingHooks
    ) {
        public DataSourceLegend {
            loadedHooks = loadedHooks == null ? List.of() : List.copyOf(loadedHooks);
            missingHooks = missingHooks == null ? List.of() : List.copyOf(missingHooks);
        }
    }

    /**
     * 单个 AE2 网络的诊断报告分节：概要、功耗构成、各维度 Top-20、震荡节点与未加载区块节点。
     */
    public record GridReportSection(
            GridSummary summary,
            PowerCollector.GridPowerSummary power,
            Map<RankMetric, List<NodeSnapshot>> topByMetric,
            List<NodeSnapshot> oscillatingNodes,
            List<NodeSnapshot> unloadedChunkNodes
    ) {
        public GridReportSection {
            Map<RankMetric, List<NodeSnapshot>> ordered = new LinkedHashMap<>();
            if (topByMetric != null) {
                for (RankMetric metric : RankMetric.values()) {
                    List<NodeSnapshot> list = topByMetric.get(metric);
                    if (list != null) {
                        ordered.put(metric, List.copyOf(list));
                    }
                }
            }
            topByMetric = Collections.unmodifiableMap(ordered);
            oscillatingNodes = oscillatingNodes == null ? List.of() : List.copyOf(oscillatingNodes);
            unloadedChunkNodes = unloadedChunkNodes == null ? List.of() : List.copyOf(unloadedChunkNodes);
        }
    }
}
