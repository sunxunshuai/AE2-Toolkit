package com.ae2toolkit.command;

import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import com.ae2toolkit.config.Ae2ToolkitConfig;
import com.ae2toolkit.core.ae2access.Ae2GridAccess;
import com.ae2toolkit.core.budget.TickBudget;
import com.ae2toolkit.core.grid.GridRegistry;
import com.ae2toolkit.core.grid.GridSummary;
import com.ae2toolkit.core.grid.LocateService;
import com.ae2toolkit.core.perm.Permissions;
import com.ae2toolkit.core.snapshot.GridSnapshot;
import com.ae2toolkit.core.snapshot.NodeSnapshot;
import com.ae2toolkit.debug.StressNetworkBuilder;
import com.ae2toolkit.module.craft.CraftWatcher;
import com.ae2toolkit.module.health.HealthRanking;
import com.ae2toolkit.module.health.MixinHookStatus;
import com.ae2toolkit.module.health.RankMetric;
import com.ae2toolkit.module.health.ReportSessionManager;
import com.ae2toolkit.module.pattern.BatchReplaceOp;
import com.ae2toolkit.module.pattern.PatternBackupStore;
import com.ae2toolkit.network.HighlightPayload;
import com.ae2toolkit.network.OpenDiagnosticScreenPayload;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.IntSupplier;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * /ae2toolkit 服务端命令树：
 * - /ae2toolkit self
 * - /ae2toolkit grids [all]
 * - /ae2toolkit top <tick|max|freq|osc|io|power> [gridId|all] [n]
 * - /ae2toolkit report <gridId|all> [seconds=60]
 * - /ae2toolkit locate <gridId> <x> <y> <z>
 */
public final class Ae2ToolkitCommand {
    private static final int DEFAULT_REPORT_SECONDS = 60;

    private static volatile IntSupplier trackedNodeCounter = () -> 0;
    private static volatile IntSupplier subscriptionCountSupplier = () -> 0;

    private record RankedNode(int gridId, NodeSnapshot node) {
    }

    private Ae2ToolkitCommand() {
    }

    /**
     * 供健康采集与订阅模块注入实时跟踪节点数与订阅数（用于 /ae2toolkit self 展示）。
     */
    public static void setSelfStatsSuppliers(IntSupplier trackedNodes, IntSupplier subscriptions) {
        trackedNodeCounter = trackedNodes != null ? trackedNodes : () -> 0;
        subscriptionCountSupplier = subscriptions != null ? subscriptions : () -> 0;
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal("ae2toolkit")
                .then(Commands.literal("self")
                        .executes(Ae2ToolkitCommand::executeSelf))
                .then(Commands.literal("grids")
                        .executes(ctx -> executeGrids(ctx, false))
                        .then(Commands.literal("all")
                                .executes(ctx -> executeGrids(ctx, true))))
                .then(Commands.literal("top")
                        .then(Commands.argument("metric", StringArgumentType.word())
                                .executes(ctx -> executeTop(ctx, null, 10))
                                .then(Commands.argument("target", StringArgumentType.word())
                                        .executes(ctx -> executeTop(ctx, StringArgumentType.getString(ctx, "target"), 10))
                                        .then(Commands.argument("limit", IntegerArgumentType.integer(1, 50))
                                                .executes(ctx -> executeTop(
                                                        ctx,
                                                        StringArgumentType.getString(ctx, "target"),
                                                        IntegerArgumentType.getInteger(ctx, "limit")
                                                ))))))
                .then(Commands.literal("report")
                        .executes(ctx -> executeReport(ctx, "all", DEFAULT_REPORT_SECONDS))
                        .then(Commands.argument("target", StringArgumentType.word())
                                .executes(ctx -> executeReport(
                                        ctx,
                                        StringArgumentType.getString(ctx, "target"),
                                        DEFAULT_REPORT_SECONDS
                                ))
                                .then(Commands.argument("seconds", IntegerArgumentType.integer(5, 600))
                                        .executes(ctx -> executeReport(
                                                ctx,
                                                StringArgumentType.getString(ctx, "target"),
                                                IntegerArgumentType.getInteger(ctx, "seconds")
                                        )))))
                .then(Commands.literal("locate")
                        .then(Commands.argument("gridId", IntegerArgumentType.integer(0))
                                .then(Commands.argument("x", IntegerArgumentType.integer())
                                        .then(Commands.argument("y", IntegerArgumentType.integer())
                                                .then(Commands.argument("z", IntegerArgumentType.integer())
                                                        .executes(Ae2ToolkitCommand::executeLocate))))))
                .then(Commands.literal("craft")
                        .then(Commands.literal("open")
                                .then(Commands.argument("gridId", IntegerArgumentType.integer(0))
                                        .then(Commands.argument("cpuKey", StringArgumentType.greedyString())
                                                .executes(Ae2ToolkitCommand::executeCraftOpen)))))
                .then(Commands.literal("clear")
                        .executes(Ae2ToolkitCommand::executeClearHighlights))
                .then(Commands.literal("pattern")
                        .then(Commands.literal("undo")
                                .then(Commands.argument("batchId", StringArgumentType.word())
                                        .executes(Ae2ToolkitCommand::executePatternUndo)))
                        .then(Commands.literal("backups")
                                .executes(Ae2ToolkitCommand::executePatternBackups)));

        if (StressNetworkBuilder.isAvailable()) {
            root.then(Commands.literal("stress")
                    .then(Commands.literal("clear")
                            .executes(Ae2ToolkitCommand::executeStressClear))
                    .then(Commands.argument("nodes", IntegerArgumentType.integer(
                                    StressNetworkBuilder.MIN_NODES, StressNetworkBuilder.MAX_NODES))
                            .executes(Ae2ToolkitCommand::executeStressBuild)));
        }

        dispatcher.register(root);
    }

    private static int executeClearHighlights(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (source.getEntity() instanceof ServerPlayer player) {
            PacketDistributor.sendToPlayer(player, HighlightPayload.clear());
            player.sendSystemMessage(Component.translatable("ae2toolkit.highlight.cleared").withStyle(ChatFormatting.GRAY));
            return 1;
        }
        return 0;
    }

    private static int executeSelf(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        TickBudget budget = TickBudget.getInstance();
        GridRegistry registry = GridRegistry.getInstance();

        String avgMs = String.format(Locale.ROOT, "%.4f", budget.getAverageMillisPerTick());
        String maxMs = String.format(Locale.ROOT, "%.4f", budget.getMaxMillisPerTick());
        String lastMs = String.format(Locale.ROOT, "%.4f", budget.getLastMillisPerTick());
        int budgetMicros = Ae2ToolkitConfig.getTickBudgetMicros();
        int trackedGrids = registry.getTrackedGridCount();
        int trackedNodes = trackedNodeCounter.getAsInt();
        int subs = subscriptionCountSupplier.getAsInt();

        source.sendSuccess(
                () -> Component.translatable("ae2toolkit.command.self.header")
                        .withStyle(ChatFormatting.AQUA),
                false
        );
        source.sendSuccess(
                () -> Component.translatable("ae2toolkit.command.self.timing", avgMs, maxMs, lastMs, budgetMicros)
                        .withStyle(ChatFormatting.GRAY),
                false
        );
        source.sendSuccess(
                () -> Component.translatable(
                        "ae2toolkit.command.self.tracking",
                        trackedGrids,
                        trackedNodes,
                        subs,
                        budget.getPendingTaskCount(),
                        budget.getDeferredTicks()
                ).withStyle(ChatFormatting.GRAY),
                false
        );
        int loadedHooks = MixinHookStatus.getLoadedHooks().size();
        int totalHooks = loadedHooks + MixinHookStatus.getMissingHooks().size();
        source.sendSuccess(
                () -> Component.translatable("ae2toolkit.command.self.hooks", loadedHooks, totalHooks)
                        .withStyle(ChatFormatting.DARK_GRAY),
                false
        );
        return 1;
    }

    private static int executeGrids(CommandContext<CommandSourceStack> ctx, boolean forceAll) {
        CommandSourceStack source = ctx.getSource();
        GridRegistry registry = GridRegistry.getInstance();

        if (forceAll && !Permissions.canViewAll(source)) {
            source.sendFailure(Component.translatable("ae2toolkit.command.no_permission"));
            return 0;
        }

        List<GridSummary> summaries;
        if (forceAll || !(source.getEntity() instanceof ServerPlayer player)) {
            summaries = registry.listAllSummaries(source.getServer());
        } else {
            summaries = registry.listVisibleSummaries(player);
        }

        if (summaries.isEmpty()) {
            source.sendSuccess(
                    () -> Component.translatable("ae2toolkit.command.grids.empty").withStyle(ChatFormatting.YELLOW),
                    false
            );
            return 0;
        }

        source.sendSuccess(
                () -> Component.translatable("ae2toolkit.command.grids.header", summaries.size())
                        .withStyle(ChatFormatting.AQUA),
                false
        );
        for (GridSummary s : summaries) {
            String posText = s.anchorPos() != null
                    ? s.anchorPos().getX() + "," + s.anchorPos().getY() + "," + s.anchorPos().getZ()
                    : "?";
            String dimText = s.primaryDimension() != null ? s.primaryDimension().toString() : "?";
            String ownersText = s.ownerNames().isEmpty() ? "-" : String.join(", ", s.ownerNames());
            String powerText = String.format(Locale.ROOT, "%.1f", s.totalIdlePower());
            String ctrlTag = s.hasController() ? "C" : "AdHoc";

            source.sendSuccess(
                    () -> Component.translatable(
                            "ae2toolkit.command.grids.entry",
                            s.gridId(),
                            ctrlTag,
                            s.activeNodeCount(),
                            s.nodeCount(),
                            dimText,
                            posText,
                            ownersText,
                            powerText
                    ).withStyle(ChatFormatting.GRAY),
                    false
            );
        }
        return summaries.size();
    }

    private static int executeTop(CommandContext<CommandSourceStack> ctx, String targetArg, int limit) {
        CommandSourceStack source = ctx.getSource();
        String metricRaw = StringArgumentType.getString(ctx, "metric");
        Optional<RankMetric> metricOpt = RankMetric.fromName(metricRaw);
        if (metricOpt.isEmpty()) {
            source.sendFailure(Component.translatable("ae2toolkit.command.top.invalid_metric", metricRaw));
            return 0;
        }
        RankMetric metric = metricOpt.get();
        GridRegistry registry = GridRegistry.getInstance();

        List<Map.Entry<Integer, IGrid>> targets = new ArrayList<>();
        if (targetArg == null || "all".equalsIgnoreCase(targetArg)) {
            if ("all".equalsIgnoreCase(targetArg) && !Permissions.canViewAll(source)) {
                source.sendFailure(Component.translatable("ae2toolkit.command.no_permission"));
                return 0;
            }
            for (Map.Entry<Integer, IGrid> entry : registry.getAllLiveGrids()) {
                if (!(source.getEntity() instanceof ServerPlayer player)
                        || Permissions.canView(player, entry.getValue())) {
                    targets.add(entry);
                }
            }
        } else {
            int gridId;
            try {
                gridId = Integer.parseInt(targetArg);
            } catch (NumberFormatException e) {
                source.sendFailure(Component.translatable("ae2toolkit.command.top.invalid_target", targetArg));
                return 0;
            }
            Optional<IGrid> gridOpt = registry.getGridById(gridId);
            if (gridOpt.isEmpty()) {
                source.sendFailure(Component.translatable("ae2toolkit.network.grid_not_found", gridId));
                return 0;
            }
            if (source.getEntity() instanceof ServerPlayer player && !Permissions.canView(player, gridOpt.get())) {
                source.sendFailure(Component.translatable("ae2toolkit.command.no_permission"));
                return 0;
            }
            targets.add(Map.entry(gridId, gridOpt.get()));
        }

        if (targets.isEmpty()) {
            source.sendSuccess(
                    () -> Component.translatable("ae2toolkit.command.grids.empty").withStyle(ChatFormatting.YELLOW),
                    false
            );
            return 0;
        }

        List<RankedNode> combined = new ArrayList<>();
        for (Map.Entry<Integer, IGrid> entry : targets) {
            GridSnapshot snap = HealthRanking.buildGridSnapshot(entry.getKey(), entry.getValue(), metric, false, "");
            for (NodeSnapshot n : snap.nodes()) {
                combined.add(new RankedNode(entry.getKey(), n));
            }
        }

        Comparator<RankedNode> cmp = Comparator
                .comparingDouble((RankedNode r) -> HealthRanking.valueOf(r.node(), metric))
                .reversed()
                .thenComparingInt(r -> r.node().pos().getX())
                .thenComparingInt(r -> r.node().pos().getY())
                .thenComparingInt(r -> r.node().pos().getZ());
        combined.sort(cmp);
        int count = Math.min(limit, combined.size());
        List<RankedNode> top = combined.subList(0, count);

        source.sendSuccess(
                () -> Component.translatable(
                        "ae2toolkit.command.top.header",
                        Component.translatable(metric.getTranslationKey()),
                        top.size()
                ).withStyle(ChatFormatting.AQUA),
                false
        );

        boolean isPlayer = source.getEntity() instanceof ServerPlayer;
        for (int i = 0; i < top.size(); i++) {
            int rank = i + 1;
            RankedNode entry = top.get(i);
            NodeSnapshot n = entry.node();
            String valueText = formatMetricValue(n, metric);
            String posText = n.pos().getX() + "," + n.pos().getY() + "," + n.pos().getZ();
            String copyText = n.pos().getX() + " " + n.pos().getY() + " " + n.pos().getZ();
            Component nameComp = !n.customName().isEmpty()
                    ? Component.literal(n.customName())
                    : Component.translatable(n.nameTranslationKey());
            Component srcComp = Component.translatable(
                    metric == RankMetric.IO ? n.ioSource().getTranslationKey() : n.tickSource().getTranslationKey()
            );

            MutableComponent coordsComp = Component.literal(posText)
                    .withStyle(style -> style
                            .withColor(ChatFormatting.WHITE)
                            .withUnderlined(true)
                            .withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, copyText))
                            .withHoverEvent(new HoverEvent(
                                    HoverEvent.Action.SHOW_TEXT,
                                    Component.translatable("ae2toolkit.command.copy_coords_hint", copyText)
                            )));

            MutableComponent line = Component.translatable(
                    "ae2toolkit.command.top.entry",
                    rank,
                    nameComp,
                    valueText,
                    n.dimension().toString(),
                    coordsComp,
                    srcComp
            ).withStyle(ChatFormatting.GRAY);

            if (isPlayer) {
                String locateCmd = "/ae2toolkit locate " + entry.gridId() + " "
                        + n.pos().getX() + " " + n.pos().getY() + " " + n.pos().getZ();
                MutableComponent locateBtn = Component.literal(" ")
                        .append(Component.translatable("ae2toolkit.command.locate_button")
                                .withStyle(style -> style
                                        .withColor(ChatFormatting.AQUA)
                                        .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, locateCmd))
                                        .withHoverEvent(new HoverEvent(
                                                HoverEvent.Action.SHOW_TEXT,
                                                Component.translatable("ae2toolkit.command.locate_hint", entry.gridId(), posText)
                                        ))));
                line.append(locateBtn);
            }

            source.sendSuccess(() -> line, false);
        }
        return top.size();
    }

    private static int executeReport(CommandContext<CommandSourceStack> ctx, String targetArg, int seconds) {
        CommandSourceStack source = ctx.getSource();
        Integer targetGridId;
        if ("all".equalsIgnoreCase(targetArg)) {
            if (!Permissions.canViewAll(source)) {
                source.sendFailure(Component.translatable("ae2toolkit.command.no_permission"));
                return 0;
            }
            targetGridId = null;
        } else {
            try {
                targetGridId = Integer.parseInt(targetArg);
            } catch (NumberFormatException e) {
                source.sendFailure(Component.translatable("ae2toolkit.command.top.invalid_target", targetArg));
                return 0;
            }
        }
        boolean started = ReportSessionManager.getInstance().startReport(source, targetGridId, seconds);
        return started ? 1 : 0;
    }

    private static int executeLocate(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            source.sendFailure(Component.translatable("ae2toolkit.command.locate.player_only"));
            return 0;
        }
        int gridId = IntegerArgumentType.getInteger(ctx, "gridId");
        int x = IntegerArgumentType.getInteger(ctx, "x");
        int y = IntegerArgumentType.getInteger(ctx, "y");
        int z = IntegerArgumentType.getInteger(ctx, "z");
        BlockPos targetPos = new BlockPos(x, y, z);

        Optional<IGrid> gridOpt = GridRegistry.getInstance().getGridById(gridId);
        if (gridOpt.isEmpty()) {
            source.sendFailure(Component.translatable("ae2toolkit.network.grid_not_found", gridId));
            return 0;
        }
        IGrid grid = gridOpt.get();
        if (!Permissions.canView(player, grid)) {
            source.sendFailure(Component.translatable("ae2toolkit.command.no_permission"));
            return 0;
        }

        // 在该网络内查找坐标匹配的真实节点（优先匹配玩家当前维度）
        ResourceLocation playerDim = player.serverLevel().dimension().location();
        ResourceLocation resolvedDim = null;
        for (IGridNode node : grid.getNodes()) {
            ServerLevel level = node.getLevel();
            if (level == null) {
                continue;
            }
            Optional<BlockPos> posOpt = Ae2GridAccess.getNodePosition(node);
            if (posOpt.isPresent() && posOpt.get().equals(targetPos)) {
                ResourceLocation dim = level.dimension().location();
                if (dim.equals(playerDim)) {
                    resolvedDim = dim;
                    break;
                }
                if (resolvedDim == null) {
                    resolvedDim = dim;
                }
            }
        }
        if (resolvedDim == null) {
            source.sendFailure(Component.translatable("ae2toolkit.locate.node_not_found", x, y, z, playerDim.toString()));
            return 0;
        }

        boolean ok = LocateService.locateAndHighlight(player, gridId, grid, resolvedDim, targetPos, null, "");
        return ok ? 1 : 0;
    }

    private static int executeCraftOpen(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            source.sendFailure(Component.translatable("ae2toolkit.command.locate.player_only"));
            return 0;
        }
        int gridId = IntegerArgumentType.getInteger(ctx, "gridId");
        String cpuKey = StringArgumentType.getString(ctx, "cpuKey").trim();

        Optional<IGrid> gridOpt = GridRegistry.getInstance().getGridById(gridId);
        if (gridOpt.isEmpty()) {
            source.sendFailure(Component.translatable("ae2toolkit.network.grid_not_found", gridId));
            return 0;
        }
        IGrid grid = gridOpt.get();
        if (!Permissions.canView(player, grid)) {
            source.sendFailure(Component.translatable("ae2toolkit.command.no_permission"));
            return 0;
        }

        CraftWatcher.getInstance().sendCraftSnapshotsToPlayer(player, 0, gridId, grid, 0);
        PacketDistributor.sendToPlayer(player, OpenDiagnosticScreenPayload.forCraftCpu(gridId, cpuKey));
        return 1;
    }

    private static int executePatternUndo(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        String batchId = StringArgumentType.getString(ctx, "batchId").trim();
        ServerPlayer player = source.getEntity() instanceof ServerPlayer p ? p : null;
        BatchReplaceOp.UndoResult result = BatchReplaceOp.getInstance().undo(
                source.getServer(), player, source, batchId
        );
        return result.success() ? 1 : 0;
    }

    private static int executePatternBackups(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (!Permissions.canViewAll(source)) {
            source.sendFailure(Component.translatable("ae2toolkit.command.no_permission"));
            return 0;
        }
        List<PatternBackupStore.BackupBatchSummary> list = BatchReplaceOp.getInstance().listBackups(source.getServer());
        if (list.isEmpty()) {
            source.sendSuccess(() -> Component.translatable("ae2toolkit.command.pattern.backups_empty")
                    .withStyle(ChatFormatting.YELLOW), false);
            return 0;
        }
        source.sendSuccess(() -> Component.translatable("ae2toolkit.command.pattern.backups_header", list.size())
                .withStyle(ChatFormatting.AQUA), false);
        for (PatternBackupStore.BackupBatchSummary s : list) {
            String undoCmd = "/ae2toolkit pattern undo " + s.batchId();
            MutableComponent line = Component.translatable(
                    "ae2toolkit.command.pattern.backups_entry",
                    s.batchId(),
                    s.actorName(),
                    s.gridId(),
                    s.slotCount(),
                    Component.translatable(s.undone()
                            ? "ae2toolkit.command.pattern.backup_undone"
                            : "ae2toolkit.command.pattern.backup_active")
            ).withStyle(s.undone() ? ChatFormatting.DARK_GRAY : ChatFormatting.GRAY);
            if (!s.undone()) {
                line.append(Component.literal(" "))
                        .append(Component.translatable("ae2toolkit.pattern.replace.undo_button")
                                .withStyle(style -> style
                                        .withColor(ChatFormatting.GOLD)
                                        .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, undoCmd))
                                        .withHoverEvent(new HoverEvent(
                                                HoverEvent.Action.SHOW_TEXT,
                                                Component.translatable("ae2toolkit.pattern.replace.undo_hint", undoCmd)
                                        ))));
            }
            source.sendSuccess(() -> line, false);
        }
        return list.size();
    }

    private static int executeStressBuild(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (!StressNetworkBuilder.isAvailable()) {
            source.sendFailure(Component.translatable("ae2toolkit.command.stress.dev_only"));
            return 0;
        }
        if (!source.hasPermission(2)) {
            source.sendFailure(Component.translatable("ae2toolkit.command.no_permission"));
            return 0;
        }
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            source.sendFailure(Component.translatable("ae2toolkit.command.locate.player_only"));
            return 0;
        }
        int nodes = IntegerArgumentType.getInteger(ctx, "nodes");
        StressNetworkBuilder.BuildResult res = StressNetworkBuilder.buildForPlayer(player, nodes);
        source.sendSuccess(() -> Component.translatable(
                "ae2toolkit.command.stress.built",
                res.targetNodes(),
                res.blocksPlaced(),
                res.origin().toShortString(),
                res.maxCorner().toShortString()
        ).withStyle(ChatFormatting.GREEN), false);
        return 1;
    }

    private static int executeStressClear(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (!StressNetworkBuilder.isAvailable()) {
            source.sendFailure(Component.translatable("ae2toolkit.command.stress.dev_only"));
            return 0;
        }
        if (!source.hasPermission(2)) {
            source.sendFailure(Component.translatable("ae2toolkit.command.no_permission"));
            return 0;
        }
        ServerLevel level = source.getLevel();
        StressNetworkBuilder.ClearResult res = StressNetworkBuilder.clear(level);
        if (res.regionsCleared() == 0) {
            source.sendSuccess(() -> Component.translatable("ae2toolkit.command.stress.nothing_to_clear")
                    .withStyle(ChatFormatting.YELLOW), false);
            return 0;
        }
        source.sendSuccess(() -> Component.translatable(
                "ae2toolkit.command.stress.cleared",
                res.regionsCleared(),
                res.blocksCleared()
        ).withStyle(ChatFormatting.GREEN), false);
        return res.regionsCleared();
    }

    private static String formatMetricValue(NodeSnapshot n, RankMetric metric) {
        return switch (metric) {
            case AVG_TICK -> String.format(Locale.ROOT, "%.1f µs", n.avgTickMicros());
            case MAX_TICK -> String.format(Locale.ROOT, "%.1f µs", n.maxTickMicros());
            case FREQ -> String.format(Locale.ROOT, "%.2f /s", n.ticksPerSecond());
            case OSCILLATION -> String.format(Locale.ROOT, "%.1f", n.oscillationScore());
            case IO -> String.format(Locale.ROOT, "%.2f /s", n.ioPerSecond());
            case IDLE_POWER -> String.format(Locale.ROOT, "%.1f AE/t", n.idlePower());
        };
    }
}
