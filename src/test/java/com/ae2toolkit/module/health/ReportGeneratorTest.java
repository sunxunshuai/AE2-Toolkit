package com.ae2toolkit.module.health;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ae2toolkit.core.grid.GridSummary;
import com.ae2toolkit.core.snapshot.NodeSnapshot;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ReportGeneratorTest {
    private static final ResourceLocation OVERWORLD = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");
    private static final ResourceLocation NETHER = ResourceLocation.fromNamespaceAndPath("minecraft", "the_nether");

    private static NodeSnapshot node(
            String id,
            String customName,
            ResourceLocation dim,
            BlockPos pos,
            Direction side,
            boolean active,
            boolean chunkLoaded,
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
                io,
                idlePower,
                MetricSource.L2_MIXIN_TIMER,
                MetricSource.L2_MIXIN_TIMER
        );
    }

    private static ReportData sampleReportData() {
        ReportData.ServerOverview overview = new ReportData.ServerOverview(
                "2026-12-17T09:15:00Z",
                "all",
                30,
                4,
                2,
                128,
                0.0842,
                0.2415,
                200
        );

        ReportData.DataSourceLegend legend = new ReportData.DataSourceLegend(
                false,
                true,
                true,
                true,
                List.of(MixinHookStatus.HOOK_TICK_TIMER, MixinHookStatus.HOOK_STORAGE_BUS),
                List.of(MixinHookStatus.HOOK_PATTERN_PROVIDER)
        );

        NodeSnapshot storageBus = node(
                "storage_bus",
                "Ore | Storage\nMain",
                OVERWORLD,
                new BlockPos(10, 64, -20),
                Direction.NORTH,
                true,
                true,
                412.5,
                980.0,
                4.5,
                14.0,
                32.5,
                1.0
        );
        NodeSnapshot unloadedBus = node(
                "export_bus",
                "RemoteExport",
                NETHER,
                new BlockPos.MutableBlockPos(100, 70, 200),
                null,
                false,
                false,
                15.0,
                30.0,
                1.0,
                0.0,
                0.0,
                2.5
        );
        List<NodeSnapshot> grid1Nodes = List.of(storageBus, unloadedBus);

        Map<RankMetric, List<NodeSnapshot>> topByMetric = new LinkedHashMap<>();
        for (RankMetric metric : RankMetric.values()) {
            topByMetric.put(metric, HealthRanking.filterAndSort(grid1Nodes, metric, false, ""));
        }

        GridSummary grid1Summary = new GridSummary(
                7,
                42,
                41,
                true,
                OVERWORLD,
                new BlockPos(0, 64, 0),
                Set.of(OVERWORLD, NETHER),
                List.of(UUID.fromString("00000000-0000-0000-0000-000000000001")),
                List.of("Steve"),
                85.5
        );

        PowerCollector.GridPowerSummary grid1Power = new PowerCollector.GridPowerSummary(
                500.0,
                215.25,
                120000.0,
                200000.0,
                12.5,
                85.5,
                List.of(
                        new PowerCollector.MachinePowerEntry(
                                ResourceLocation.fromNamespaceAndPath("ae2", "controller"),
                                "block.ae2.controller",
                                4,
                                4,
                                48.0
                        ),
                        new PowerCollector.MachinePowerEntry(
                                ResourceLocation.fromNamespaceAndPath("ae2", "storage_bus"),
                                "item.ae2.storage_bus",
                                10,
                                10,
                                10.0
                        )
                )
        );

        ReportData.GridReportSection grid1 = new ReportData.GridReportSection(
                grid1Summary,
                grid1Power,
                topByMetric,
                List.of(storageBus),
                List.of(unloadedBus)
        );

        GridSummary grid2Summary = new GridSummary(
                12,
                3,
                3,
                false,
                OVERWORLD,
                new BlockPos(-50, 65, 30),
                Set.of(OVERWORLD),
                List.of(),
                List.of(),
                3.0
        );
        PowerCollector.GridPowerSummary grid2Power = new PowerCollector.GridPowerSummary(
                10.0,
                3.0,
                1000.0,
                1000.0,
                0.0,
                3.0,
                List.of()
        );
        ReportData.GridReportSection grid2 = new ReportData.GridReportSection(
                grid2Summary,
                grid2Power,
                Map.of(),
                List.of(),
                List.of()
        );

        return new ReportData(overview, legend, List.of(grid1, grid2));
    }

    @Test
    void toMarkdownContainsAllSectionsAndEscapesPipesAndNewlines() {
        ReportData data = sampleReportData();
        String md = ReportGenerator.toMarkdown(data);

        // Server Overview
        assertTrue(md.contains("# AE2 Toolkit Diagnostic Report"));
        assertTrue(md.contains("## Server Overview"));
        assertTrue(md.contains("2026-12-17T09:15:00Z"));
        assertTrue(md.contains("30 s"));
        assertTrue(md.contains("0.0842 ms/tick"));
        assertTrue(md.contains("200 µs/tick"));

        // Data Source Legend
        assertTrue(md.contains("## Data Source Legend"));
        assertTrue(md.contains("Exact via L2 Hook"));
        assertTrue(md.contains(MixinHookStatus.HOOK_TICK_TIMER));
        assertTrue(md.contains(MixinHookStatus.HOOK_PATTERN_PROVIDER));

        // Per-grid sections & metadata
        assertTrue(md.contains("## Grid #7"));
        assertTrue(md.contains("| Topology | Controller |"));
        assertTrue(md.contains("Steve"));
        assertTrue(md.contains("## Grid #12"));
        assertTrue(md.contains("| Topology | AdHoc |"));

        // Machine-type power breakdown
        assertTrue(md.contains("### Machine-Type Power Breakdown (Top 20)"));
        assertTrue(md.contains("`ae2:controller`"));
        assertTrue(md.contains("48.00"));

        // All 6 Top-20 metric tables
        assertTrue(md.contains("### Top 20 — Avg Tick (µs)"));
        assertTrue(md.contains("### Top 20 — Max Tick (µs)"));
        assertTrue(md.contains("### Top 20 — Tick Frequency (/s)"));
        assertTrue(md.contains("### Top 20 — Oscillation Score"));
        assertTrue(md.contains("### Top 20 — IO Rate (/s)"));
        assertTrue(md.contains("### Top 20 — Idle Power (AE/t)"));

        // Oscillating nodes and unloaded chunk nodes
        assertTrue(md.contains("### Oscillating Nodes"));
        assertTrue(md.contains("### Nodes in Unloaded Chunks"));
        assertTrue(md.contains("RemoteExport"));

        // Pipe & newline escaping in custom name: "Ore | Storage\nMain" -> "Ore \| Storage Main"
        assertTrue(md.contains("Ore \\| Storage Main"));
        assertFalse(md.contains("Ore | Storage\nMain"));

        // Verify table row containing escaped name still has intact column count (10 columns -> 11 unescaped pipes)
        String matchedRow = md.lines()
                .filter(line -> line.contains("Ore \\| Storage Main") && line.contains("Exact (L2 Hook)"))
                .findFirst()
                .orElseThrow();
        long unescapedPipes = matchedRow.replace("\\|", "").chars().filter(ch -> ch == '|').count();
        assertEquals(11, unescapedPipes);
    }

    @Test
    void toJsonProducesValidParseableJsonWithCustomSerializers() {
        ReportData data = sampleReportData();
        String json = ReportGenerator.toJson(data);

        JsonElement rootElem = JsonParser.parseString(json);
        assertTrue(rootElem.isJsonObject());
        JsonObject root = rootElem.getAsJsonObject();

        JsonObject overview = root.getAsJsonObject("overview");
        assertNotNull(overview);
        assertEquals("all", overview.get("scope").getAsString());
        assertEquals(30, overview.get("captureDurationSeconds").getAsInt());
        assertEquals(200, overview.get("tickBudgetMicros").getAsInt());

        JsonObject dataSources = root.getAsJsonObject("dataSources");
        assertNotNull(dataSources);
        assertTrue(dataSources.get("l2TickHookAvailable").getAsBoolean());
        assertFalse(dataSources.get("ae2TickMonitorEnabled").getAsBoolean());

        JsonArray grids = root.getAsJsonArray("grids");
        assertEquals(2, grids.size());

        JsonObject grid1 = grids.get(0).getAsJsonObject();
        JsonObject summary = grid1.getAsJsonObject("summary");
        assertEquals(7, summary.get("gridId").getAsInt());
        assertEquals("minecraft:overworld", summary.get("primaryDimension").getAsString());

        JsonObject anchorPos = summary.getAsJsonObject("anchorPos");
        assertEquals(0, anchorPos.get("x").getAsInt());
        assertEquals(64, anchorPos.get("y").getAsInt());
        assertEquals(0, anchorPos.get("z").getAsInt());

        // MutableBlockPos inside unloadedChunkNodes also serialized via BlockPos hierarchy adapter
        JsonArray unloaded = grid1.getAsJsonArray("unloadedChunkNodes");
        assertEquals(1, unloaded.size());
        JsonObject unloadedNode = unloaded.get(0).getAsJsonObject();
        assertEquals("ae2:export_bus", unloadedNode.get("itemId").getAsString());
        assertEquals("minecraft:the_nether", unloadedNode.get("dimension").getAsString());
        JsonObject unloadedPos = unloadedNode.getAsJsonObject("pos");
        assertEquals(100, unloadedPos.get("x").getAsInt());
        assertEquals(70, unloadedPos.get("y").getAsInt());
        assertEquals(200, unloadedPos.get("z").getAsInt());
    }

    @Test
    void writeReportFilesCreatesBothFilesInTempDir(@TempDir Path tempDir) throws IOException {
        ReportData data = sampleReportData();
        Path reportsDir = tempDir.resolve("ae2toolkit").resolve("reports");
        Instant ts = Instant.parse("2026-12-17T09:15:30Z");

        ReportGenerator.WrittenReport written = ReportGenerator.writeReportFiles(reportsDir, data, ts);

        String expectedStamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
                .withZone(ZoneId.systemDefault())
                .format(ts);
        assertEquals("report-" + expectedStamp + ".md", written.markdownPath().getFileName().toString());
        assertEquals("report-" + expectedStamp + ".json", written.jsonPath().getFileName().toString());

        assertTrue(Files.isRegularFile(written.markdownPath()));
        assertTrue(Files.isRegularFile(written.jsonPath()));

        String mdContent = Files.readString(written.markdownPath(), StandardCharsets.UTF_8);
        String jsonContent = Files.readString(written.jsonPath(), StandardCharsets.UTF_8);

        assertEquals(ReportGenerator.toMarkdown(data), mdContent);
        assertEquals(ReportGenerator.toJson(data), jsonContent);
        assertTrue(JsonParser.parseString(jsonContent).isJsonObject());
    }
}
