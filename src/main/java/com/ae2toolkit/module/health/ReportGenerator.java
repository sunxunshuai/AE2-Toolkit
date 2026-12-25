package com.ae2toolkit.module.health;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.JsonSerializer;
import com.ae2toolkit.core.grid.GridSummary;
import com.ae2toolkit.core.snapshot.NodeSnapshot;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/**
 * 诊断报告纯格式化与文件写出工具（Markdown / JSON）。
 * {@link #toMarkdown(ReportData)} 与 {@link #toJson(ReportData)} 不依赖 Minecraft 服务端或文件系统，可直接单元测试。
 */
public final class ReportGenerator {
    private static final int MAX_POWER_TYPES = 20;
    private static final int MAX_TOP_ROWS = 20;
    private static final DateTimeFormatter FILE_TIMESTAMP_FORMAT =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneId.systemDefault());

    private static final JsonSerializer<ResourceLocation> RESOURCE_LOCATION_SERIALIZER =
            (src, typeOfSrc, context) -> new JsonPrimitive(src.toString());

    private static final JsonSerializer<BlockPos> BLOCK_POS_SERIALIZER =
            (src, typeOfSrc, context) -> {
                JsonObject obj = new JsonObject();
                obj.addProperty("x", src.getX());
                obj.addProperty("y", src.getY());
                obj.addProperty("z", src.getZ());
                return obj;
            };

    private static final JsonSerializer<Direction> DIRECTION_SERIALIZER =
            (src, typeOfSrc, context) -> new JsonPrimitive(src.name());

    private static final JsonSerializer<Double> FINITE_DOUBLE_SERIALIZER =
            (src, typeOfSrc, context) -> new JsonPrimitive(Double.isFinite(src) ? src : 0.0);

    private static final Gson GSON = new GsonBuilder()
            .setPrettyPrinting()
            .disableHtmlEscaping()
            .registerTypeHierarchyAdapter(ResourceLocation.class, RESOURCE_LOCATION_SERIALIZER)
            .registerTypeHierarchyAdapter(BlockPos.class, BLOCK_POS_SERIALIZER)
            .registerTypeHierarchyAdapter(Direction.class, DIRECTION_SERIALIZER)
            .registerTypeAdapter(Double.class, FINITE_DOUBLE_SERIALIZER)
            .registerTypeAdapter(double.class, FINITE_DOUBLE_SERIALIZER)
            .create();

    /**
     * 已落盘报告文件路径对。
     */
    public record WrittenReport(Path markdownPath, Path jsonPath) {
    }

    private ReportGenerator() {
    }

    /**
     * 将不可变 {@link ReportData} 格式化为可直接粘贴至 GitHub Issue 的 GitHub-Flavored Markdown。
     */
    public static String toMarkdown(ReportData data) {
        Objects.requireNonNull(data, "data");
        StringBuilder sb = new StringBuilder(4096);
        sb.append("# AE2 Toolkit Diagnostic Report\n\n");

        appendServerOverview(sb, data.overview());
        appendDataSourceLegend(sb, data.dataSources());

        if (data.grids().isEmpty()) {
            sb.append("## Grids\n\n");
            sb.append("No accessible active ME grids were captured.\n");
        } else {
            for (ReportData.GridReportSection section : data.grids()) {
                appendGridSection(sb, section);
            }
        }
        return sb.toString();
    }

    /**
     * 将不可变 {@link ReportData} 序列化为格式化 JSON（对 ResourceLocation / BlockPos / Direction 使用专用序列化器）。
     */
    public static String toJson(ReportData data) {
        Objects.requireNonNull(data, "data");
        return GSON.toJson(data);
    }

    /**
     * 将 Markdown 与 JSON 报告同时写入目标目录（自动创建父目录）。
     * 文件名格式：{@code report-yyyyMMdd-HHmmss.md} 与 {@code report-yyyyMMdd-HHmmss.json}。
     */
    public static WrittenReport writeReportFiles(Path reportsDir, ReportData data, @Nullable Instant timestamp)
            throws IOException {
        Objects.requireNonNull(reportsDir, "reportsDir");
        Objects.requireNonNull(data, "data");
        Instant ts = timestamp != null ? timestamp : Instant.now();
        String baseName = "report-" + FILE_TIMESTAMP_FORMAT.format(ts);

        Files.createDirectories(reportsDir);
        Path markdownPath = reportsDir.resolve(baseName + ".md");
        Path jsonPath = reportsDir.resolve(baseName + ".json");

        Files.writeString(markdownPath, toMarkdown(data), StandardCharsets.UTF_8);
        Files.writeString(jsonPath, toJson(data), StandardCharsets.UTF_8);
        return new WrittenReport(markdownPath, jsonPath);
    }

    private static void appendServerOverview(StringBuilder sb, ReportData.ServerOverview overview) {
        sb.append("## Server Overview\n\n");
        sb.append("| Metric | Value |\n");
        sb.append("| :--- | :--- |\n");
        sb.append("| Generated At | ").append(escapeCell(overview.generatedAtIso())).append(" |\n");
        sb.append("| Scope | ").append(escapeCell(overview.scope())).append(" |\n");
        sb.append("| Capture Duration | ").append(overview.captureDurationSeconds()).append(" s |\n");
        sb.append("| Online Players | ").append(overview.onlinePlayers()).append(" |\n");
        sb.append("| Tracked Grids | ").append(overview.trackedGrids()).append(" |\n");
        sb.append("| Tracked Nodes | ").append(overview.trackedNodes()).append(" |\n");
        sb.append("| AE2 Toolkit Avg Overhead | ")
                .append(formatFixed(overview.selfAvgMsPerTick(), 4))
                .append(" ms/tick |\n");
        sb.append("| AE2 Toolkit Max Overhead | ")
                .append(formatFixed(overview.selfMaxMsPerTick(), 4))
                .append(" ms/tick |\n");
        sb.append("| Tick Budget | ").append(overview.tickBudgetMicros()).append(" µs/tick |\n\n");
    }

    private static void appendDataSourceLegend(StringBuilder sb, ReportData.DataSourceLegend ds) {
        sb.append("## Data Source Legend\n\n");
        sb.append("| Category | Status / Source |\n");
        sb.append("| :--- | :--- |\n");
        sb.append("| Tick Timing Source | ").append(describeTickSource(ds)).append(" |\n");
        sb.append("| IO Rate Source | ").append(describeIoSource(ds)).append(" |\n");
        sb.append("| AE2 `/ae2 tickmonitor` | ")
                .append(ds.ae2TickMonitorEnabled() ? "Enabled" : "Disabled")
                .append(" |\n");
        sb.append("| Config `enableIoCounters` | ")
                .append(ds.ioCountersConfigEnabled() ? "Enabled" : "Disabled")
                .append(" |\n");
        sb.append("| L2 Tick Hook (`TickManagerServiceMixin`) | ")
                .append(ds.l2TickHookAvailable() ? "Available" : "Missing")
                .append(" |\n");
        sb.append("| L2 IO Hooks | ")
                .append(ds.l2IoHookAvailable() ? "Available" : "Missing")
                .append(" |\n");
        sb.append("| Loaded Hooks (").append(ds.loadedHooks().size()).append(") | ")
                .append(ds.loadedHooks().isEmpty() ? "None" : escapeCell(String.join(", ", ds.loadedHooks())))
                .append(" |\n");
        sb.append("| Missing Hooks (").append(ds.missingHooks().size()).append(") | ")
                .append(ds.missingHooks().isEmpty() ? "None" : escapeCell(String.join(", ", ds.missingHooks())))
                .append(" |\n\n");
    }

    private static String describeTickSource(ReportData.DataSourceLegend ds) {
        if (ds.l2TickHookAvailable() && ds.ioCountersConfigEnabled()) {
            return ds.ae2TickMonitorEnabled()
                    ? "Exact via L2 Hook (60s sliding window; AE2 tickmonitor also enabled)"
                    : "Exact via L2 Hook (60s sliding window)";
        }
        if (ds.ae2TickMonitorEnabled()) {
            return "Exact via AE2 (`/ae2 tickmonitor` cumulative delta)";
        }
        return "Estimated via TickTracker (rate-only frequency; exact tick duration unavailable)";
    }

    private static String describeIoSource(ReportData.DataSourceLegend ds) {
        if (ds.l2IoHookAvailable() && ds.ioCountersConfigEnabled()) {
            return "Exact via L2 Hook";
        }
        if (!ds.ioCountersConfigEnabled()) {
            return "Unavailable (disabled by config `enableIoCounters=false`)";
        }
        return "Unavailable (L2 IO Mixin hooks missing)";
    }

    private static void appendGridSection(StringBuilder sb, ReportData.GridReportSection section) {
        GridSummary s = section.summary();
        PowerCollector.GridPowerSummary p = section.power();

        sb.append("## Grid #").append(s.gridId()).append("\n\n");
        sb.append("| Property | Value |\n");
        sb.append("| :--- | :--- |\n");
        sb.append("| Topology | ").append(s.hasController() ? "Controller" : "AdHoc").append(" |\n");
        sb.append("| Nodes (Active / Total) | ")
                .append(s.activeNodeCount()).append(" / ").append(s.nodeCount()).append(" |\n");
        sb.append("| Anchor | ").append(formatAnchor(s.primaryDimension(), s.anchorPos())).append(" |\n");
        sb.append("| Dimensions | ").append(formatDimensions(s)).append(" |\n");
        sb.append("| Owners | ")
                .append(s.ownerNames().isEmpty() ? "None / Public" : escapeCell(String.join(", ", s.ownerNames())))
                .append(" |\n");
        if (p != null) {
            sb.append("| Avg Power Usage | ").append(formatFixed(p.avgPowerUsage(), 2)).append(" AE/t |\n");
            sb.append("| Avg Power Injection | ").append(formatFixed(p.avgPowerInjection(), 2)).append(" AE/t |\n");
            sb.append("| Stored Power | ")
                    .append(formatFixed(p.storedPower(), 1))
                    .append(" / ")
                    .append(formatFixed(p.maxStoredPower(), 1))
                    .append(" AE |\n");
            sb.append("| Channel Power Usage | ").append(formatFixed(p.channelPowerUsage(), 2)).append(" AE/t |\n");
            sb.append("| Total Idle Power | ").append(formatFixed(p.totalIdlePower(), 2)).append(" AE/t |\n\n");
        } else {
            sb.append("| Total Idle Power | ").append(formatFixed(s.totalIdlePower(), 2)).append(" AE/t |\n\n");
        }

        appendPowerBreakdown(sb, p);

        for (RankMetric metric : RankMetric.values()) {
            List<NodeSnapshot> rows = section.topByMetric().getOrDefault(metric, List.of());
            appendMetricTopTable(sb, metric, rows);
        }

        appendOscillatingNodes(sb, section.oscillatingNodes());
        appendUnloadedChunkNodes(sb, section.unloadedChunkNodes());
    }

    private static void appendPowerBreakdown(StringBuilder sb, @Nullable PowerCollector.GridPowerSummary power) {
        sb.append("### Machine-Type Power Breakdown (Top ").append(MAX_POWER_TYPES).append(")\n\n");
        if (power == null || power.byMachineType().isEmpty()) {
            sb.append("None\n\n");
            return;
        }
        sb.append("| # | Machine | Active / Total | Idle Power (AE/t) |\n");
        sb.append("| ---: | :--- | ---: | ---: |\n");
        List<PowerCollector.MachinePowerEntry> entries = power.byMachineType();
        int limit = Math.min(MAX_POWER_TYPES, entries.size());
        for (int i = 0; i < limit; i++) {
            PowerCollector.MachinePowerEntry e = entries.get(i);
            sb.append("| ").append(i + 1)
                    .append(" | `").append(escapeCell(e.itemId().toString())).append("`")
                    .append(" | ").append(e.activeCount()).append(" / ").append(e.nodeCount())
                    .append(" | ").append(formatFixed(e.totalIdlePower(), 2))
                    .append(" |\n");
        }
        sb.append("\n");
    }

    private static void appendMetricTopTable(StringBuilder sb, RankMetric metric, List<NodeSnapshot> rows) {
        String label = metricHeading(metric);
        sb.append("### Top ").append(MAX_TOP_ROWS).append(" — ").append(label).append("\n\n");
        if (rows.isEmpty()) {
            sb.append("None\n\n");
            return;
        }
        sb.append("| # | Machine | Custom Name | ").append(label)
                .append(" | Dimension | Pos | Side | Active | Chunk Loaded | Source |\n");
        sb.append("| ---: | :--- | :--- | ---: | :--- | :--- | :--- | :---: | :---: | :--- |\n");

        int limit = Math.min(MAX_TOP_ROWS, rows.size());
        for (int i = 0; i < limit; i++) {
            NodeSnapshot n = rows.get(i);
            sb.append("| ").append(i + 1)
                    .append(" | `").append(escapeCell(n.itemId().toString())).append("`")
                    .append(" | ").append(formatCustomName(n.customName()))
                    .append(" | ").append(formatMetricValue(n, metric))
                    .append(" | `").append(escapeCell(n.dimension().toString())).append("`")
                    .append(" | ").append(formatPos(n.pos()))
                    .append(" | ").append(n.side() != null ? n.side().getSerializedName() : "center")
                    .append(" | ").append(n.active() ? "Yes" : "No")
                    .append(" | ").append(n.chunkLoaded() ? "Yes" : "No")
                    .append(" | ").append(formatSourceForMetric(n, metric))
                    .append(" |\n");
        }
        sb.append("\n");
    }

    private static void appendOscillatingNodes(StringBuilder sb, List<NodeSnapshot> oscillatingNodes) {
        sb.append("### Oscillating Nodes\n\n");
        if (oscillatingNodes.isEmpty()) {
            sb.append("None\n\n");
            return;
        }
        sb.append("| # | Machine | Custom Name | Oscillation Score | Tick Frequency (/s) | Avg Tick (µs) | Dimension | Pos |\n");
        sb.append("| ---: | :--- | :--- | ---: | ---: | ---: | :--- | :--- |\n");
        for (int i = 0; i < oscillatingNodes.size(); i++) {
            NodeSnapshot n = oscillatingNodes.get(i);
            sb.append("| ").append(i + 1)
                    .append(" | `").append(escapeCell(n.itemId().toString())).append("`")
                    .append(" | ").append(formatCustomName(n.customName()))
                    .append(" | ").append(formatFixed(n.oscillationScore(), 1))
                    .append(" | ").append(formatFixed(n.ticksPerSecond(), 2))
                    .append(" | ").append(formatFixed(n.avgTickMicros(), 1))
                    .append(" | `").append(escapeCell(n.dimension().toString())).append("`")
                    .append(" | ").append(formatPos(n.pos()))
                    .append(" |\n");
        }
        sb.append("\n");
    }

    private static void appendUnloadedChunkNodes(StringBuilder sb, List<NodeSnapshot> unloadedNodes) {
        sb.append("### Nodes in Unloaded Chunks\n\n");
        if (unloadedNodes.isEmpty()) {
            sb.append("None\n\n");
            return;
        }
        sb.append("| # | Machine | Custom Name | Active | Idle Power (AE/t) | Dimension | Pos |\n");
        sb.append("| ---: | :--- | :--- | :---: | ---: | :--- | :--- |\n");
        for (int i = 0; i < unloadedNodes.size(); i++) {
            NodeSnapshot n = unloadedNodes.get(i);
            sb.append("| ").append(i + 1)
                    .append(" | `").append(escapeCell(n.itemId().toString())).append("`")
                    .append(" | ").append(formatCustomName(n.customName()))
                    .append(" | ").append(n.active() ? "Yes" : "No")
                    .append(" | ").append(formatFixed(n.idlePower(), 2))
                    .append(" | `").append(escapeCell(n.dimension().toString())).append("`")
                    .append(" | ").append(formatPos(n.pos()))
                    .append(" |\n");
        }
        sb.append("\n");
    }

    static String escapeCell(@Nullable String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String sanitized = raw
                .replace("\r\n", " ")
                .replace('\r', ' ')
                .replace('\n', ' ')
                .replace("|", "\\|");
        return sanitized.trim();
    }

    private static String formatCustomName(@Nullable String customName) {
        String escaped = escapeCell(customName);
        return escaped.isEmpty() ? "-" : escaped;
    }

    private static String formatAnchor(@Nullable ResourceLocation dim, @Nullable BlockPos pos) {
        String dimStr = dim != null ? "`" + escapeCell(dim.toString()) + "`" : "unknown";
        String posStr = pos != null ? formatPos(pos) : "unknown";
        return dimStr + " (" + posStr + ")";
    }

    private static String formatDimensions(GridSummary summary) {
        if (summary.dimensions().isEmpty()) {
            return "unknown";
        }
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (ResourceLocation dim : summary.dimensions()) {
            if (!first) {
                sb.append(", ");
            }
            sb.append('`').append(escapeCell(dim.toString())).append('`');
            first = false;
        }
        return sb.toString();
    }

    private static String formatPos(BlockPos pos) {
        return pos.getX() + ", " + pos.getY() + ", " + pos.getZ();
    }

    private static String formatFixed(double value, int decimals) {
        double safe = Double.isFinite(value) ? value : 0.0;
        return String.format(Locale.ROOT, "%." + decimals + "f", safe);
    }

    private static String metricHeading(RankMetric metric) {
        return switch (metric) {
            case AVG_TICK -> "Avg Tick (µs)";
            case MAX_TICK -> "Max Tick (µs)";
            case FREQ -> "Tick Frequency (/s)";
            case OSCILLATION -> "Oscillation Score";
            case IO -> "IO Rate (/s)";
            case IDLE_POWER -> "Idle Power (AE/t)";
        };
    }

    private static String formatMetricValue(NodeSnapshot n, RankMetric metric) {
        return switch (metric) {
            case AVG_TICK -> formatFixed(n.avgTickMicros(), 1);
            case MAX_TICK -> formatFixed(n.maxTickMicros(), 1);
            case FREQ -> formatFixed(n.ticksPerSecond(), 2);
            case OSCILLATION -> formatFixed(n.oscillationScore(), 1);
            case IO -> formatFixed(n.ioPerSecond(), 2);
            case IDLE_POWER -> formatFixed(n.idlePower(), 2);
        };
    }

    private static String formatSourceForMetric(NodeSnapshot n, RankMetric metric) {
        if (metric == RankMetric.IDLE_POWER) {
            return "Exact (AE2 API)";
        }
        MetricSource src = metric == RankMetric.IO ? n.ioSource() : n.tickSource();
        return formatMetricSource(src);
    }

    private static String formatMetricSource(@Nullable MetricSource source) {
        if (source == null) {
            return "Unavailable";
        }
        return switch (source) {
            case AE2_TICK_MONITOR -> "Exact (AE2)";
            case L2_MIXIN_TIMER -> "Exact (L2 Hook)";
            case TRACKER_RATE_ONLY -> "Estimated (TickTracker)";
            case PASSIVE -> "Passive (0 µs)";
            case UNAVAILABLE -> "Unavailable";
        };
    }
}
