package com.ae2toolkit.module.health;

import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import com.ae2toolkit.Ae2Toolkit;
import com.ae2toolkit.config.Ae2ToolkitConfig;
import com.ae2toolkit.core.ae2access.Ae2TickAccess;
import com.ae2toolkit.core.budget.TickBudget;
import com.ae2toolkit.core.grid.GridRegistry;
import com.ae2toolkit.core.grid.GridSummary;
import com.ae2toolkit.core.perm.Permissions;
import com.ae2toolkit.core.snapshot.GridSnapshot;
import com.ae2toolkit.core.snapshot.NodeSnapshot;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.Nullable;

/**
 * 定时诊断报告会话管理器：
 * - 支持多请求方（每个玩家或控制台至多 1 个活跃会话）异步采样并在到期后导出 Markdown + JSON；
 * - 到期检查挂接在 {@link TickBudget}（每 20 tick 检查一次），快照采集在服务端主线程执行，
 *   磁盘写出严格卸载到 {@link Util#ioPool()}，写完后再回到主线程推送带可点击定位/复制的聊天摘要；
 * - 绝不强引用 {@link IGrid} / {@link IGridNode} / {@link ServerPlayer} / {@code Level}。
 */
public final class ReportSessionManager {
    public static final int MIN_DURATION_SECONDS = 5;
    public static final int MAX_DURATION_SECONDS = 600;
    private static final int TOP_PER_METRIC = 20;
    private static final int CHAT_TOP_LIMIT = 10;
    private static final String PERIODIC_ID = "ae2toolkit:report_sessions";
    private static final String CONSOLE_KEY = "console";

    private static final ReportSessionManager INSTANCE = new ReportSessionManager();

    private record ActiveSession(
            String requesterKey,
            @Nullable UUID playerUuid,
            String requesterName,
            @Nullable Integer targetGridId,
            int durationSeconds,
            long endTimeMillis,
            boolean hadViewAllAtStart
    ) {
    }

    private record RankedNodeEntry(int gridId, NodeSnapshot node) {
    }

    private record CapturedReport(
            ReportData data,
            Instant timestamp,
            List<RankedNodeEntry> topAvgTickEntries
    ) {
    }

    private final Map<String, ActiveSession> activeSessions = new ConcurrentHashMap<>();
    private volatile MinecraftServer serverRef;

    private ReportSessionManager() {
    }

    public static ReportSessionManager getInstance() {
        return INSTANCE;
    }

    /**
     * 服务端启动时绑定服务器实例并在 TickBudget 注册每 20 tick 的到期检查任务。
     */
    public void onServerStarting(MinecraftServer server, TickBudget budget) {
        this.serverRef = server;
        this.activeSessions.clear();
        budget.registerPeriodic(PERIODIC_ID, () -> 20, this::checkExpiredSessions);
    }

    /**
     * 服务端停止时清理全部进行中的报告会话与引用。
     */
    public void clearOnServerStop() {
        this.activeSessions.clear();
        this.serverRef = null;
    }

    /**
     * 当前是否存在进行中的诊断报告会话（用于联动 TickCollector 维持高频采样）。
     */
    public boolean hasActiveReports() {
        return !this.activeSessions.isEmpty();
    }

    /**
     * 当前进行中的诊断报告会话数。
     */
    public int getActiveReportCount() {
        return this.activeSessions.size();
    }

    /**
     * 启动一次定时诊断报告采集（可在 /ae2toolkit report 命令中直接调用）。
     *
     * @param source          命令来源（玩家或服务端控制台）
     * @param targetGridId    目标网络 ID，null 表示全服所有可访问网络
     * @param durationSeconds 采样时长（秒），自动裁剪至 [5, 600]
     * @return 是否成功启动会话
     */
    public boolean startReport(CommandSourceStack source, @Nullable Integer targetGridId, int durationSeconds) {
        int clampedDuration = Math.max(MIN_DURATION_SECONDS, Math.min(MAX_DURATION_SECONDS, durationSeconds));

        ServerPlayer player = source.getEntity() instanceof ServerPlayer sp ? sp : null;
        String requesterKey = player != null ? "player:" + player.getUUID() : CONSOLE_KEY;
        UUID playerUuid = player != null ? player.getUUID() : null;
        String requesterName = player != null ? player.getGameProfile().getName() : "CONSOLE";

        if (this.activeSessions.containsKey(requesterKey)) {
            source.sendFailure(Component.translatable("ae2toolkit.command.report.already_running"));
            return false;
        }

        boolean canViewAll = Permissions.canViewAll(source);
        if (targetGridId == null) {
            if (!canViewAll) {
                source.sendFailure(Component.translatable("ae2toolkit.command.no_permission"));
                return false;
            }
        } else {
            Optional<IGrid> gridOpt = GridRegistry.getInstance().getGridById(targetGridId);
            if (gridOpt.isEmpty()) {
                source.sendFailure(Component.translatable("ae2toolkit.network.grid_not_found", targetGridId));
                return false;
            }
            if (player != null && !Permissions.canView(player, gridOpt.get())) {
                source.sendFailure(Component.translatable("ae2toolkit.command.no_permission"));
                return false;
            }
        }

        if (this.serverRef == null && source.getServer() != null) {
            this.serverRef = source.getServer();
        }

        long endTimeMillis = System.currentTimeMillis() + clampedDuration * 1000L;
        ActiveSession session = new ActiveSession(
                requesterKey,
                playerUuid,
                requesterName,
                targetGridId,
                clampedDuration,
                endTimeMillis,
                canViewAll
        );
        if (this.activeSessions.putIfAbsent(requesterKey, session) != null) {
            source.sendFailure(Component.translatable("ae2toolkit.command.report.already_running"));
            return false;
        }

        String scopeDisplay = targetGridId == null ? "all" : "#" + targetGridId;
        source.sendSuccess(
                () -> Component.translatable("ae2toolkit.command.report.started", scopeDisplay, clampedDuration)
                        .withStyle(ChatFormatting.AQUA),
                false
        );
        Ae2Toolkit.LOGGER.debug(
                "[ae2toolkit] Started report session for {} (scope={}, duration={}s)",
                requesterName,
                scopeDisplay,
                clampedDuration
        );
        return true;
    }

    /**
     * TickBudget 周期回调：每次至多处理一个已到期的会话，避免单 tick 阻塞。
     */
    private boolean checkExpiredSessions() {
        MinecraftServer server = this.serverRef;
        if (server == null || this.activeSessions.isEmpty()) {
            return false;
        }

        long now = System.currentTimeMillis();
        ActiveSession due = null;
        int remainingDue = 0;
        for (ActiveSession session : this.activeSessions.values()) {
            if (session.endTimeMillis() <= now) {
                if (due == null) {
                    due = session;
                } else {
                    remainingDue++;
                }
            }
        }

        if (due == null) {
            return false;
        }

        if (this.activeSessions.remove(due.requesterKey(), due)) {
            finishSessionOnMainThread(server, due);
        }
        return remainingDue > 0;
    }

    private void finishSessionOnMainThread(MinecraftServer server, ActiveSession session) {
        CapturedReport captured = captureReportData(server, session);
        Path reportsDir = server.getServerDirectory()
                .resolve("ae2toolkit")
                .resolve("reports")
                .toAbsolutePath()
                .normalize();

        Util.ioPool().execute(() -> {
            try {
                ReportGenerator.WrittenReport written = ReportGenerator.writeReportFiles(
                        reportsDir,
                        captured.data(),
                        captured.timestamp()
                );
                Ae2Toolkit.LOGGER.info(
                        "[ae2toolkit] Diagnostic report for {} exported to {} and {}",
                        session.requesterName(),
                        written.markdownPath(),
                        written.jsonPath()
                );
                if (!server.isStopped()) {
                    server.execute(() -> notifyCompletion(server, session, written, captured.topAvgTickEntries()));
                }
            } catch (Exception e) {
                Ae2Toolkit.LOGGER.error("[ae2toolkit] Failed to export diagnostic report for {}", session.requesterName(), e);
                String errMsg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                if (!server.isStopped()) {
                    server.execute(() -> notifyFailure(server, session, errMsg));
                }
            }
        });
    }

    private CapturedReport captureReportData(MinecraftServer server, ActiveSession session) {
        GridRegistry registry = GridRegistry.getInstance();
        TickBudget budget = TickBudget.getInstance();
        Instant now = Instant.now();

        ServerPlayer requesterPlayer = session.playerUuid() != null
                ? server.getPlayerList().getPlayer(session.playerUuid())
                : null;

        List<Map.Entry<Integer, IGrid>> targetGrids = resolveAuthorizedGrids(registry, session, requesterPlayer);

        List<ReportData.GridReportSection> sections = new ArrayList<>(targetGrids.size());
        List<RankedNodeEntry> allRanked = new ArrayList<>();

        for (Map.Entry<Integer, IGrid> entry : targetGrids) {
            int gridId = entry.getKey();
            IGrid grid = entry.getValue();
            if (grid == null || grid.isEmpty()) {
                continue;
            }

            GridSummary summary = registry.summarize(gridId, grid, server);
            PowerCollector.GridPowerSummary power = PowerCollector.collect(grid);
            GridSnapshot fullSnap = HealthRanking.buildGridSnapshot(gridId, grid, RankMetric.AVG_TICK, false, "");
            List<NodeSnapshot> allNodes = fullSnap.nodes();

            Map<RankMetric, List<NodeSnapshot>> topByMetric = new LinkedHashMap<>();
            for (RankMetric metric : RankMetric.values()) {
                List<NodeSnapshot> sorted = HealthRanking.filterAndSort(allNodes, metric, false, "");
                topByMetric.put(metric, HealthRanking.topN(sorted, TOP_PER_METRIC));
            }

            List<NodeSnapshot> oscillatingRaw = new ArrayList<>();
            List<NodeSnapshot> unloadedRaw = new ArrayList<>();
            for (NodeSnapshot node : allNodes) {
                if (node.oscillationScore() > 0.0) {
                    oscillatingRaw.add(node);
                }
                if (!node.chunkLoaded()) {
                    unloadedRaw.add(node);
                }
                allRanked.add(new RankedNodeEntry(gridId, node));
            }

            List<NodeSnapshot> oscillatingSorted =
                    HealthRanking.filterAndSort(oscillatingRaw, RankMetric.OSCILLATION, false, "");
            unloadedRaw.sort(Comparator
                    .comparing((NodeSnapshot n) -> n.dimension().toString())
                    .thenComparingInt(n -> n.pos().getX())
                    .thenComparingInt(n -> n.pos().getY())
                    .thenComparingInt(n -> n.pos().getZ()));

            sections.add(new ReportData.GridReportSection(
                    summary,
                    power,
                    topByMetric,
                    oscillatingSorted,
                    unloadedRaw
            ));
        }

        allRanked.sort(Comparator
                .comparingDouble((RankedNodeEntry e) -> e.node().avgTickMicros())
                .reversed()
                .thenComparingInt(e -> e.node().pos().getX())
                .thenComparingInt(e -> e.node().pos().getY())
                .thenComparingInt(e -> e.node().pos().getZ()));
        List<RankedNodeEntry> top10 = allRanked.size() > CHAT_TOP_LIMIT
                ? List.copyOf(allRanked.subList(0, CHAT_TOP_LIMIT))
                : List.copyOf(allRanked);

        String scope = session.targetGridId() == null ? "all" : "grid#" + session.targetGridId();
        int onlinePlayers = server.getPlayerList() != null ? server.getPlayerList().getPlayerCount() : 0;

        ReportData.ServerOverview overview = new ReportData.ServerOverview(
                now.toString(),
                scope,
                session.durationSeconds(),
                onlinePlayers,
                registry.getTrackedGridCount(),
                IoCounters.getTrackedNodeCount(),
                budget.getAverageMillisPerTick(),
                budget.getMaxMillisPerTick(),
                Ae2ToolkitConfig.getTickBudgetMicros()
        );

        ReportData.DataSourceLegend legend = new ReportData.DataSourceLegend(
                Ae2TickAccess.isAe2TickMonitoringEnabled(),
                MixinHookStatus.isTickTimerAvailable(),
                MixinHookStatus.isAnyIoHookAvailable(),
                IoCounters.isEnabled() && Ae2ToolkitConfig.isEnableIoCounters(),
                MixinHookStatus.getLoadedHooks(),
                MixinHookStatus.getMissingHooks()
        );

        return new CapturedReport(new ReportData(overview, legend, sections), now, top10);
    }

    private List<Map.Entry<Integer, IGrid>> resolveAuthorizedGrids(
            GridRegistry registry,
            ActiveSession session,
            @Nullable ServerPlayer requesterPlayer
    ) {
        List<Map.Entry<Integer, IGrid>> result = new ArrayList<>();
        Integer targetId = session.targetGridId();

        if (targetId != null) {
            Optional<IGrid> gridOpt = registry.getGridById(targetId);
            if (gridOpt.isPresent() && isAllowedAtCapture(session, requesterPlayer, gridOpt.get())) {
                result.add(Map.entry(targetId, gridOpt.get()));
            }
            return result;
        }

        // 全服范围报告：在线玩家需重新校验 Permissions.canViewAll
        if (requesterPlayer != null && !Permissions.canViewAll(requesterPlayer)) {
            return result;
        }
        if (session.playerUuid() != null && requesterPlayer == null && !session.hadViewAllAtStart()) {
            return result;
        }

        for (Map.Entry<Integer, IGrid> entry : registry.getAllLiveGrids()) {
            if (isAllowedAtCapture(session, requesterPlayer, entry.getValue())) {
                result.add(entry);
            }
        }
        return result;
    }

    private static boolean isAllowedAtCapture(
            ActiveSession session,
            @Nullable ServerPlayer requesterPlayer,
            IGrid grid
    ) {
        if (session.playerUuid() == null) {
            return true;
        }
        if (requesterPlayer != null && !requesterPlayer.isRemoved()) {
            return Permissions.canView(requesterPlayer, grid);
        }
        if (session.hadViewAllAtStart()) {
            return true;
        }
        // 离线非 OP 玩家仅允许访问明确归属于自身或无显式所有者的网络
        boolean hasAnyOwner = false;
        for (IGridNode node : grid.getNodes()) {
            if (node.getOwningPlayerId() >= 0) {
                hasAnyOwner = true;
            }
            UUID ownerUuid = node.getOwningPlayerProfileId();
            if (ownerUuid != null) {
                hasAnyOwner = true;
                if (ownerUuid.equals(session.playerUuid())) {
                    return true;
                }
            }
        }
        return !hasAnyOwner;
    }

    private void notifyCompletion(
            MinecraftServer server,
            ActiveSession session,
            ReportGenerator.WrittenReport written,
            List<RankedNodeEntry> topEntries
    ) {
        if (this.serverRef != server) {
            return;
        }

        Component doneMsg = Component.translatable(
                "ae2toolkit.command.report.done",
                written.markdownPath().toString(),
                written.jsonPath().toString()
        ).withStyle(ChatFormatting.GREEN);

        if (session.playerUuid() == null) {
            server.sendSystemMessage(doneMsg);
            sendConsoleTopSummary(server, topEntries);
            return;
        }

        ServerPlayer player = server.getPlayerList().getPlayer(session.playerUuid());
        if (player == null || player.isRemoved()) {
            return;
        }
        player.sendSystemMessage(doneMsg);
        sendPlayerTopSummary(player, topEntries);
    }

    private void notifyFailure(MinecraftServer server, ActiveSession session, String errorMessage) {
        if (this.serverRef != server) {
            return;
        }
        Component failMsg = Component.translatable("ae2toolkit.command.report.failed", errorMessage)
                .withStyle(ChatFormatting.RED);
        if (session.playerUuid() == null) {
            server.sendSystemMessage(failMsg);
            return;
        }
        ServerPlayer player = server.getPlayerList().getPlayer(session.playerUuid());
        if (player != null && !player.isRemoved()) {
            player.sendSystemMessage(failMsg);
        }
    }

    private static void sendPlayerTopSummary(ServerPlayer player, List<RankedNodeEntry> topEntries) {
        if (topEntries.isEmpty()) {
            player.sendSystemMessage(
                    Component.translatable("ae2toolkit.command.report.empty_nodes").withStyle(ChatFormatting.YELLOW)
            );
            return;
        }
        player.sendSystemMessage(
                Component.translatable("ae2toolkit.command.report.top_header", topEntries.size())
                        .withStyle(ChatFormatting.AQUA)
        );
        for (int i = 0; i < topEntries.size(); i++) {
            RankedNodeEntry entry = topEntries.get(i);
            NodeSnapshot n = entry.node();
            int rank = i + 1;

            String valueText = String.format(Locale.ROOT, "%.1f µs", n.avgTickMicros());
            String posText = n.pos().getX() + "," + n.pos().getY() + "," + n.pos().getZ();
            String copyText = n.dimension() + " " + n.pos().getX() + " " + n.pos().getY() + " " + n.pos().getZ();

            Component nameComp = !n.customName().isEmpty()
                    ? Component.literal(n.customName())
                    : Component.translatable(n.nameTranslationKey());
            Component srcComp = Component.translatable(n.tickSource().getTranslationKey());

            MutableComponent coordsComp = Component.literal(posText).withStyle(style -> style
                    .withColor(ChatFormatting.YELLOW)
                    .withUnderlined(true)
                    .withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, copyText))
                    .withHoverEvent(new HoverEvent(
                            HoverEvent.Action.SHOW_TEXT,
                            Component.translatable("ae2toolkit.command.copy_coords_hint", copyText)
                    )));

            String locateCmd = String.format(
                    Locale.ROOT,
                    "/ae2toolkit locate %d %d %d %d",
                    entry.gridId(),
                    n.pos().getX(),
                    n.pos().getY(),
                    n.pos().getZ()
            );
            MutableComponent locateBtn = Component.translatable("ae2toolkit.command.locate_button").withStyle(style -> style
                    .withColor(ChatFormatting.AQUA)
                    .withUnderlined(true)
                    .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, locateCmd))
                    .withHoverEvent(new HoverEvent(
                            HoverEvent.Action.SHOW_TEXT,
                            Component.translatable("ae2toolkit.command.locate_hint", entry.gridId(), posText)
                    )));

            MutableComponent line = Component.translatable(
                    "ae2toolkit.command.report.top_entry",
                    rank,
                    nameComp,
                    valueText,
                    n.dimension().toString(),
                    coordsComp,
                    srcComp
            ).withStyle(ChatFormatting.GRAY)
                    .append(Component.literal(" "))
                    .append(locateBtn);

            player.sendSystemMessage(line);
        }
    }

    private static void sendConsoleTopSummary(MinecraftServer server, List<RankedNodeEntry> topEntries) {
        if (topEntries.isEmpty()) {
            server.sendSystemMessage(Component.translatable("ae2toolkit.command.report.empty_nodes"));
            return;
        }
        server.sendSystemMessage(Component.translatable("ae2toolkit.command.report.top_header", topEntries.size()));
        for (int i = 0; i < topEntries.size(); i++) {
            RankedNodeEntry entry = topEntries.get(i);
            NodeSnapshot n = entry.node();
            int rank = i + 1;
            String valueText = String.format(Locale.ROOT, "%.1f µs", n.avgTickMicros());
            String posText = n.pos().getX() + "," + n.pos().getY() + "," + n.pos().getZ();
            Component nameComp = !n.customName().isEmpty()
                    ? Component.literal(n.customName())
                    : Component.translatable(n.nameTranslationKey());
            Component srcComp = Component.translatable(n.tickSource().getTranslationKey());

            server.sendSystemMessage(Component.translatable(
                    "ae2toolkit.command.report.top_entry",
                    rank,
                    nameComp,
                    valueText,
                    n.dimension().toString(),
                    posText,
                    srcComp
            ));
        }
    }
}
