package com.ae2toolkit.module.craft;

import appeng.api.crafting.IPatternDetails;
import appeng.api.features.IPlayerRegistry;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.crafting.CraftingJobStatus;
import appeng.api.networking.crafting.ICraftingCPU;
import appeng.api.networking.crafting.ICraftingProvider;
import appeng.api.networking.crafting.ICraftingService;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import com.ae2toolkit.Ae2Toolkit;
import com.ae2toolkit.compat.CompatBootstrap;
import com.ae2toolkit.config.Ae2ToolkitConfig;
import com.ae2toolkit.core.ae2access.Ae2CraftAccess;
import com.ae2toolkit.core.budget.TickBudget;
import com.ae2toolkit.core.grid.GridPathFinder;
import com.ae2toolkit.core.grid.GridRegistry;
import com.ae2toolkit.core.grid.LocateService;
import com.ae2toolkit.network.CraftActionPayload;
import com.ae2toolkit.network.HighlightPayload;
import com.ae2toolkit.network.Ae2ToolkitNetwork;
import com.ae2toolkit.network.PagedSnapshotCodec;
import com.ae2toolkit.network.PagedSnapshotPayload;
import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

/**
 * 服务端合成任务卡单监视器与交互操作处理器：
 * - 挂接于 TickBudget 每 20 tick（1 秒）分片巡检全服所有活跃 ME 网络的合成 CPU（每次最多 8 个）；
 * - 严格使用 WeakHashMap / WeakReference 追踪 CPU 与网络，绝不强引用 IGrid / IGridNode / BlockEntity / Level；
 * - 进度指纹停滞超过阈值后启动分片 StuckAnalyzer 诊断，并在冷却外向在线下单玩家发送可点击聊天预警；
 * - 生成 CraftCpuSnapshot 列表并处理 C2S CraftActionPayload（立即重新诊断 / 世界高亮与供应器→目标连线）。
 */
public final class CraftWatcher {
    private static final String PERIODIC_ID = "ae2toolkit:craft_watcher";
    private static final int WATCH_INTERVAL_TICKS = 20;
    private static final int MAX_CPUS_PER_SLICE = 8;
    private static final int MAX_PRE_STUCK_PATTERNS = 16;
    private static final long REANALYZE_INTERVAL_MILLIS = 10_000L;
    private static final int SEND_BUFFER_STUCK_OBSERVATIONS = 3;
    private static final long SEND_BUFFER_OBSERVE_MIN_GAP_MILLIS = 800L;
    private static final long SEND_BUFFER_STALE_MILLIS = 300_000L;
    private static final long SEND_BUFFER_PRUNE_INTERVAL_MILLIS = 60_000L;
    private static final int MAX_SEND_BUFFER_ENTRIES = 2048;

    private static final ResourceLocation AIR_ID = ResourceLocation.fromNamespaceAndPath("minecraft", "air");
    private static final ResourceLocation BARRIER_ID = ResourceLocation.fromNamespaceAndPath("minecraft", "barrier");

    private static final CraftWatcher INSTANCE = new CraftWatcher();

    private record PendingCpuWork(
            int gridId,
            WeakReference<IGrid> gridRef,
            WeakReference<ICraftingCPU> cpuRef
    ) {
    }

    private record ActiveAnalysisWork(
            WeakReference<ICraftingCPU> cpuRef
    ) {
    }

    private record ProviderPosKey(
            ResourceLocation dimension,
            BlockPos pos
    ) {
    }

    private static final class SendBufferStreak {
        int consecutiveNonEmpty;
        long lastSeenMillis;

        SendBufferStreak(int consecutiveNonEmpty, long lastSeenMillis) {
            this.consecutiveNonEmpty = consecutiveNonEmpty;
            this.lastSeenMillis = lastSeenMillis;
        }
    }

    private static final class CpuTrackState {
        String cpuKey;
        long lastFingerprint;
        long lastProgressChangeMillis;
        long lastAnalyzedMillis;
        boolean stuck;
        List<Finding> cachedFindings = List.of();
        final Map<StuckReason, Long> lastNotifiedByReasonMillis = new EnumMap<>(StuckReason.class);
        @Nullable
        StuckAnalyzer.SlicedAnalysis activeAnalysis;
        @Nullable
        Integer orderingPlayerId;
        String lastOutputLabel = "";
        int lastGridId;

        CpuTrackState(
                String cpuKey,
                long lastFingerprint,
                long lastProgressChangeMillis,
                int lastGridId,
                @Nullable Integer orderingPlayerId,
                String lastOutputLabel
        ) {
            this.cpuKey = cpuKey;
            this.lastFingerprint = lastFingerprint;
            this.lastProgressChangeMillis = lastProgressChangeMillis;
            this.lastGridId = lastGridId;
            this.orderingPlayerId = orderingPlayerId;
            this.lastOutputLabel = lastOutputLabel == null ? "" : lastOutputLabel;
        }
    }

    private final WeakHashMap<ICraftingCPU, CpuTrackState> trackedCpus = new WeakHashMap<>();
    private final Deque<PendingCpuWork> pendingQueue = new ArrayDeque<>();
    private final Deque<ActiveAnalysisWork> activeAnalyses = new ArrayDeque<>();
    private final Map<ProviderPosKey, SendBufferStreak> sendBufferStreaks = new HashMap<>();

    private boolean passInProgress = false;
    private long lastSendBufferPruneMillis = 0L;
    private volatile @Nullable MinecraftServer serverRef;

    private CraftWatcher() {
    }

    public static CraftWatcher getInstance() {
        return INSTANCE;
    }

    /**
     * 注册默认 AE2 CPU 适配器及 C2S 合成操作处理器（幂等，在模组初始化时调用）。
     */
    public void registerNetworkHandlers() {
        CraftCpuAdapter.Registry.register(Ae2CraftAccess.AE2_DEFAULT_ADAPTER);
        Ae2ToolkitNetwork.setServerCraftActionHandler(this::handleCraftAction);
    }

    /**
     * 服务端启动时将每 20 tick 分片巡检任务挂接到 TickBudget。
     */
    public void onServerStarting(MinecraftServer server, TickBudget budget) {
        this.serverRef = server;
        budget.registerPeriodic(PERIODIC_ID, () -> WATCH_INTERVAL_TICKS, this::tickSlice);
    }

    /**
     * 服务端停止时清空全部状态与队列，避免跨存档残留。
     */
    public void clearOnServerStop() {
        this.trackedCpus.clear();
        this.pendingQueue.clear();
        this.activeAnalyses.clear();
        this.sendBufferStreaks.clear();
        this.passInProgress = false;
        this.lastSendBufferPruneMillis = 0L;
        this.serverRef = null;
    }

    /**
     * 返回当前正在追踪的忙碌 CPU 数量（供自检或调试使用）。
     */
    public int getTrackedCpuCount() {
        return this.trackedCpus.size();
    }

    // ---- TickBudget 20-tick 分片监控 ----

    private boolean tickSlice() {
        MinecraftServer server = this.serverRef;
        if (server == null) {
            return false;
        }
        long nowMillis = System.currentTimeMillis();
        maybePruneSendBufferStreaks(nowMillis);

        // 若本轮尚未开始，快照全服所有活跃网络的 CPU 弱引用入队
        if (!this.passInProgress && this.pendingQueue.isEmpty() && this.activeAnalyses.isEmpty()) {
            enqueueAllLiveCpus();
            if (this.pendingQueue.isEmpty()) {
                return false;
            }
            this.passInProgress = true;
        }

        // 先推进一条尚未完成的分片诊断任务
        if (!this.activeAnalyses.isEmpty()) {
            stepOnePendingAnalysis(server, nowMillis);
        }

        // 本片最多处理 MAX_CPUS_PER_SLICE 个 CPU
        int processed = 0;
        int thresholdSeconds = Ae2ToolkitConfig.getStuckThresholdSeconds();
        while (processed < MAX_CPUS_PER_SLICE && !this.pendingQueue.isEmpty()) {
            PendingCpuWork work = this.pendingQueue.pollFirst();
            if (work == null) {
                break;
            }
            IGrid grid = work.gridRef().get();
            ICraftingCPU cpu = work.cpuRef().get();
            if (grid == null || grid.isEmpty() || cpu == null) {
                continue;
            }
            processed++;
            processSingleCpu(server, work.gridId(), grid, cpu, thresholdSeconds, nowMillis);
        }

        if (this.pendingQueue.isEmpty() && this.activeAnalyses.isEmpty()) {
            this.passInProgress = false;
            return false;
        }
        return true;
    }

    private void enqueueAllLiveCpus() {
        List<Map.Entry<Integer, IGrid>> liveGrids = GridRegistry.getInstance().getAllLiveGrids();
        for (Map.Entry<Integer, IGrid> entry : liveGrids) {
            int gridId = entry.getKey();
            IGrid grid = entry.getValue();
            if (grid == null || grid.isEmpty()) {
                continue;
            }
            ICraftingService craftingService = grid.getCraftingService();
            if (craftingService == null) {
                continue;
            }
            WeakReference<IGrid> gridRef = new WeakReference<>(grid);
            for (ICraftingCPU cpu : craftingService.getCpus()) {
                if (cpu != null) {
                    this.pendingQueue.addLast(new PendingCpuWork(gridId, gridRef, new WeakReference<>(cpu)));
                }
            }
        }
    }

    private void stepOnePendingAnalysis(MinecraftServer server, long nowMillis) {
        ActiveAnalysisWork work = this.activeAnalyses.pollFirst();
        if (work == null) {
            return;
        }
        ICraftingCPU cpu = work.cpuRef().get();
        if (cpu == null || !cpu.isBusy() || cpu.getJobStatus() == null) {
            if (cpu != null) {
                this.trackedCpus.remove(cpu);
            }
            return;
        }
        CpuTrackState state = this.trackedCpus.get(cpu);
        if (state == null || state.activeAnalysis == null) {
            return;
        }
        boolean moreWork = state.activeAnalysis.step(StuckAnalyzer.DEFAULT_SLICE_BUDGET_NANOS);
        if (state.activeAnalysis.isDone() || !moreWork) {
            int stuckSeconds = computeStuckSeconds(state, nowMillis);
            finishActiveAnalysis(server, state, stuckSeconds, nowMillis);
        } else {
            this.activeAnalyses.addLast(work);
        }
    }

    private void processSingleCpu(
            MinecraftServer server,
            int gridId,
            IGrid grid,
            ICraftingCPU cpu,
            int thresholdSeconds,
            long nowMillis
    ) {
        CraftingJobStatus status = cpu.isBusy() ? cpu.getJobStatus() : null;
        if (!cpu.isBusy() || status == null) {
            // 任务结束、被取消或 NeoEcoAE 占位空闲 fakeCpu：立刻清理追踪状态
            this.trackedCpus.remove(cpu);
            return;
        }

        Optional<CraftCpuAdapter.CpuInspection> inspectionOpt = CraftCpuAdapter.Registry.inspectAny(cpu, grid);
        CraftCpuAdapter.CpuInspection inspection = inspectionOpt.orElse(null);
        String cpuKey = resolveCpuKey(cpu, inspection);
        String outputLabel = resolveOutputLabel(status);
        long fingerprint = computeFingerprint(status, inspection);

        CpuTrackState state = this.trackedCpus.get(cpu);
        if (state == null) {
            state = new CpuTrackState(
                    cpuKey,
                    fingerprint,
                    nowMillis,
                    gridId,
                    inspection != null ? inspection.playerId() : null,
                    outputLabel
            );
            this.trackedCpus.put(cpu, state);
            return;
        }

        state.cpuKey = cpuKey;
        state.lastGridId = gridId;
        state.lastOutputLabel = outputLabel;
        if (inspection != null && inspection.playerId() != null) {
            state.orderingPlayerId = inspection.playerId();
        }

        if (fingerprint != state.lastFingerprint) {
            state.lastFingerprint = fingerprint;
            state.lastProgressChangeMillis = nowMillis;
            state.stuck = false;
            state.cachedFindings = List.of();
            state.activeAnalysis = null;
            state.lastAnalyzedMillis = 0L;
            return;
        }

        int stuckSeconds = computeStuckSeconds(state, nowMillis);

        // 接近卡单阈值前轻量采样待发缓冲连续滞留次数（跳过外部容器 SIMULATE）
        int preSampleStart = Math.max(2, thresholdSeconds - 10);
        if (inspection != null && stuckSeconds >= preSampleStart && stuckSeconds < thresholdSeconds) {
            samplePendingProvidersSendBuffer(grid, inspection, nowMillis);
        }

        if (stuckSeconds < thresholdSeconds) {
            return;
        }

        state.stuck = true;

        boolean needNewAnalysis = state.activeAnalysis == null
                && (state.cachedFindings.isEmpty() || (nowMillis - state.lastAnalyzedMillis) >= REANALYZE_INTERVAL_MILLIS);
        if (needNewAnalysis) {
            StuckContext ctx = buildStuckContext(
                    gridId, state.cpuKey, cpu, grid, inspectionOpt, stuckSeconds, nowMillis
            );
            state.activeAnalysis = StuckAnalyzer.getInstance().startSlicedAnalysis(ctx);
        }

        if (state.activeAnalysis != null) {
            boolean moreWork = state.activeAnalysis.step(StuckAnalyzer.DEFAULT_SLICE_BUDGET_NANOS);
            if (state.activeAnalysis.isDone() || !moreWork) {
                finishActiveAnalysis(server, state, stuckSeconds, nowMillis);
            } else {
                this.activeAnalyses.addLast(new ActiveAnalysisWork(new WeakReference<>(cpu)));
            }
        }
    }

    private void finishActiveAnalysis(
            MinecraftServer server,
            CpuTrackState state,
            int stuckSeconds,
            long nowMillis
    ) {
        if (state.activeAnalysis == null) {
            return;
        }
        List<Finding> result = state.activeAnalysis.getResult();
        state.cachedFindings = result == null ? List.of() : List.copyOf(result);
        state.lastAnalyzedMillis = nowMillis;
        state.activeAnalysis = null;
        maybeNotifyOrderingPlayer(server, state, stuckSeconds, nowMillis);
    }

    private void maybeNotifyOrderingPlayer(
            @Nullable MinecraftServer server,
            CpuTrackState state,
            int stuckSeconds,
            long nowMillis
    ) {
        if (server == null || state.orderingPlayerId == null) {
            return;
        }
        ServerPlayer player;
        try {
            player = IPlayerRegistry.getConnected(server, state.orderingPlayerId);
        } catch (Throwable t) {
            Ae2Toolkit.LOGGER.debug("[ae2toolkit] Failed to resolve ordering playerId={}", state.orderingPlayerId, t);
            return;
        }
        if (player == null || player.isRemoved()) {
            return;
        }

        StuckReason primaryReason = !state.cachedFindings.isEmpty()
                ? state.cachedFindings.get(0).reason()
                : StuckReason.UNKNOWN;

        long cooldownMillis = Math.max(1L, Ae2ToolkitConfig.getStuckNotifyCooldownSeconds()) * 1000L;
        Long lastNotified = state.lastNotifiedByReasonMillis.get(primaryReason);
        if (lastNotified != null && (nowMillis - lastNotified) < cooldownMillis) {
            return;
        }
        state.lastNotifiedByReasonMillis.put(primaryReason, nowMillis);

        String outputName = state.lastOutputLabel.isEmpty() ? "?" : state.lastOutputLabel;
        String openCmd = "/ae2toolkit craft open " + state.lastGridId + " " + state.cpuKey;

        Component outputComp = Component.literal(outputName).withStyle(ChatFormatting.YELLOW);
        Component reasonComp = Component.translatable(primaryReason.getTitleKey()).withStyle(ChatFormatting.YELLOW);
        MutableComponent msg = Component.translatable(
                "ae2toolkit.craft.alert.stuck",
                outputComp,
                stuckSeconds,
                reasonComp
        ).withStyle(style -> style
                .withColor(ChatFormatting.RED)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, openCmd))
                .withHoverEvent(new HoverEvent(
                        HoverEvent.Action.SHOW_TEXT,
                        Component.translatable("ae2toolkit.craft.alert.click_hint")
                )));
        player.sendSystemMessage(msg);

        Ae2Toolkit.LOGGER.debug(
                "[ae2toolkit] Notified {} of stuck craft '{}' in grid #{} cpu={} ({}s, reason={})",
                player.getGameProfile().getName(), outputName, state.lastGridId, state.cpuKey, stuckSeconds, primaryReason
        );
    }

    // ---- StuckContext 构建（自动巡检与手动重新诊断复用） ----

    /**
     * 将合成 CPU 当前状态与样板供应器检查结果转换为纯只读不可变 StuckContext。
     */
    public StuckContext buildStuckContext(
            int gridId,
            String cpuKey,
            ICraftingCPU cpu,
            IGrid grid,
            Optional<CraftCpuAdapter.CpuInspection> inspectionOpt,
            int stuckSeconds
    ) {
        return buildStuckContext(gridId, cpuKey, cpu, grid, inspectionOpt, stuckSeconds, System.currentTimeMillis());
    }

    private StuckContext buildStuckContext(
            int gridId,
            String cpuKey,
            ICraftingCPU cpu,
            IGrid grid,
            Optional<CraftCpuAdapter.CpuInspection> inspectionOpt,
            int stuckSeconds,
            long nowMillis
    ) {
        CraftingJobStatus status = cpu.getJobStatus();
        CraftCpuAdapter.CpuInspection inspection = inspectionOpt.orElse(null);

        String cpuName = resolveCpuName(cpu, -1);
        String outputLabel = resolveOutputLabel(status);
        long totalItems = status != null ? status.totalItems() : 0L;
        long progress = status != null ? status.progress() : 0L;
        long remainingAmount = inspection != null
                ? inspection.remainingAmount()
                : Math.max(0L, totalItems - progress);
        boolean suspended = inspection != null && inspection.suspended();
        boolean cantStore = inspection != null && inspection.cantStoreItems();
        boolean degraded = inspection == null || inspection.degraded();
        String degradedNote = inspection == null
                ? "No CraftCpuAdapter for " + cpu.getClass().getSimpleName()
                : inspection.degradedNote();

        Level patternLevel = resolveGridLevel(grid, inspection);
        List<StuckContext.PendingPatternView> pendingPatterns = new ArrayList<>();
        Set<AEKey> pendingOutputKeys = new HashSet<>();

        if (inspection != null && !inspection.pendingTasks().isEmpty()) {
            for (Map.Entry<IPatternDetails, Long> entry : inspection.pendingTasks().entrySet()) {
                IPatternDetails pattern = entry.getKey();
                long remainingTasks = entry.getValue() != null ? entry.getValue() : 0L;
                if (pattern == null || remainingTasks <= 0L) {
                    continue;
                }
                List<StuckContext.StackView> inputs = extractPatternInputs(pattern);
                List<StuckContext.StackView> outputs = extractPatternOutputs(pattern, pendingOutputKeys);
                String patternLabel = resolvePatternLabel(pattern, outputs);
                boolean valid = Ae2CraftAccess.isPatternValidInLevel(pattern, patternLevel);
                String invalidReason = valid ? null : "Pattern cannot be decoded in current level";
                boolean supportsExternalPush = pattern.supportsPushInputsToExternalInventory();

                List<ICraftingProvider> providers = Ae2CraftAccess.getProvidersForPattern(grid, pattern);
                List<StuckContext.ProviderView> providerViews = new ArrayList<>(providers.size());
                for (ICraftingProvider provider : providers) {
                    Optional<StuckContext.ProviderView> pvOpt = Ae2CraftAccess.asPatternProviderLogic(provider)
                            .flatMap(logic -> Ae2CraftAccess.inspectPatternProvider(logic, pattern, false))
                            .or(() -> CompatBootstrap.inspectOptionalProvider(provider));
                    if (pvOpt.isPresent()) {
                        StuckContext.ProviderView pv = pvOpt.get();
                        boolean bufStuck = observeSendBuffer(pv.dimension(), pv.pos(), pv.sendBufferSize(), nowMillis);
                        if (bufStuck != pv.sendBufferStuck()) {
                            pv = new StuckContext.ProviderView(
                                    pv.dimension(), pv.pos(), pv.side(), pv.label(),
                                    pv.chunkLoaded(), pv.nodeActive(), pv.blockingMode(),
                                    pv.lockReason(), pv.sendBufferSize(), bufStuck, pv.targets()
                            );
                        }
                        providerViews.add(pv);
                    }
                }

                pendingPatterns.add(new StuckContext.PendingPatternView(
                        patternLabel,
                        inputs,
                        outputs,
                        remainingTasks,
                        valid,
                        invalidReason,
                        supportsExternalPush,
                        providerViews
                ));
            }
        }

        List<StuckContext.WaitingItemView> waitingItems = new ArrayList<>();
        if (inspection != null && !inspection.waitingFor().isEmpty()) {
            ICraftingService craftingService = grid.getCraftingService();
            for (Map.Entry<AEKey, Long> entry : inspection.waitingFor().entrySet()) {
                AEKey key = entry.getKey();
                long waitingAmount = entry.getValue() != null ? entry.getValue() : 0L;
                if (key == null || waitingAmount <= 0L) {
                    continue;
                }
                long networkStored = Ae2CraftAccess.getNetworkStoredAmount(grid, key);
                boolean hasCraftable = false;
                if (craftingService != null) {
                    try {
                        hasCraftable = !craftingService.getCraftingFor(key).isEmpty();
                    } catch (Throwable ignored) {
                        hasCraftable = false;
                    }
                }
                boolean hasPendingTask = pendingOutputKeys.contains(key);
                waitingItems.add(new StuckContext.WaitingItemView(
                        safeKeyId(key),
                        safeKeyDisplayName(key),
                        waitingAmount,
                        networkStored,
                        hasCraftable,
                        hasPendingTask
                ));
            }
        }

        String rawDebug = buildRawDebugSummary(
                cpuName, outputLabel, progress, totalItems, remainingAmount,
                stuckSeconds, suspended, cantStore, pendingPatterns.size(),
                waitingItems.size(), degraded, degradedNote
        );

        return new StuckContext(
                gridId,
                cpuKey,
                cpuName,
                outputLabel,
                totalItems,
                progress,
                remainingAmount,
                stuckSeconds,
                Ae2ToolkitConfig.getStuckThresholdSeconds(),
                suspended,
                cantStore,
                degraded,
                degradedNote,
                pendingPatterns,
                waitingItems,
                rawDebug
        );
    }

    // ---- 快照生成与推送 ----

    /**
     * 为指定网络构建全部合成 CPU 的不可变快照列表（卡单优先按卡单时长降序，其次忙碌，最后空闲）。
     */
    public List<CraftCpuSnapshot> buildGridCraftSnapshots(int gridId, IGrid grid) {
        ICraftingService craftingService = grid.getCraftingService();
        if (craftingService == null) {
            return List.of();
        }
        long nowMillis = System.currentTimeMillis();
        int thresholdSeconds = Ae2ToolkitConfig.getStuckThresholdSeconds();

        List<CraftCpuSnapshot> snapshots = new ArrayList<>();
        int index = 0;
        for (ICraftingCPU cpu : craftingService.getCpus()) {
            if (cpu == null) {
                continue;
            }
            // 过滤零容量空闲占位 CPU（例如 NeoEcoAE fakeCpu）
            if (cpu.getAvailableStorage() <= 0L && !cpu.isBusy() && cpu.getName() == null) {
                continue;
            }
            index++;

            boolean busy = cpu.isBusy();
            CraftingJobStatus status = busy ? cpu.getJobStatus() : null;
            if (status == null) {
                busy = false;
            }

            Optional<CraftCpuAdapter.CpuInspection> inspectionOpt = CraftCpuAdapter.Registry.inspectAny(cpu, grid);
            CraftCpuAdapter.CpuInspection inspection = inspectionOpt.orElse(null);

            CpuTrackState state = this.trackedCpus.get(cpu);
            String cpuKey = state != null ? state.cpuKey : resolveCpuKey(cpu, inspection);
            String cpuName = resolveCpuName(cpu, index);
            long storageBytes = cpu.getAvailableStorage();
            int coProcessors = cpu.getCoProcessors();

            boolean stuck = false;
            int stuckSeconds = 0;
            List<Finding> findings = List.of();
            boolean degraded = false;
            ResourceLocation outputItemId = AIR_ID;
            String outputNameKey = "";
            String outputCustomLabel = "";
            long totalItems = 0L;
            long progress = 0L;
            long elapsedSeconds = 0L;

            if (busy && status != null) {
                totalItems = status.totalItems();
                progress = status.progress();
                elapsedSeconds = Math.max(0L, status.elapsedTimeNanos() / 1_000_000_000L);
                degraded = inspection == null || inspection.degraded();

                GenericStack crafting = status.crafting();
                if (crafting != null && crafting.what() != null) {
                    AEKey what = crafting.what();
                    if (what instanceof AEItemKey itemKey) {
                        outputItemId = BuiltInRegistries.ITEM.getKey(itemKey.getItem());
                        outputNameKey = itemKey.getItem().getDescriptionId();
                        ItemStack roStack = itemKey.getReadOnlyStack();
                        if (roStack.has(DataComponents.CUSTOM_NAME)) {
                            outputCustomLabel = roStack.getHoverName().getString();
                        }
                    } else {
                        outputItemId = BARRIER_ID;
                        Component disp = what.getDisplayName();
                        if (disp.getContents() instanceof TranslatableContents tc) {
                            outputNameKey = tc.getKey();
                        } else {
                            outputCustomLabel = disp.getString();
                        }
                    }
                }

                if (state != null) {
                    stuckSeconds = computeStuckSeconds(state, nowMillis);
                    stuck = state.stuck || stuckSeconds >= thresholdSeconds;
                    findings = state.cachedFindings;
                }
            }

            snapshots.add(new CraftCpuSnapshot(
                    cpuKey,
                    cpuName,
                    storageBytes,
                    coProcessors,
                    busy,
                    stuck,
                    stuckSeconds,
                    outputItemId,
                    outputNameKey,
                    outputCustomLabel,
                    totalItems,
                    progress,
                    elapsedSeconds,
                    degraded,
                    findings
            ));
        }

        snapshots.sort((a, b) -> {
            int cmp = Boolean.compare(b.stuck(), a.stuck());
            if (cmp != 0) {
                return cmp;
            }
            cmp = Integer.compare(b.stuckSeconds(), a.stuckSeconds());
            if (cmp != 0) {
                return cmp;
            }
            cmp = Boolean.compare(b.busy(), a.busy());
            if (cmp != 0) {
                return cmp;
            }
            cmp = Long.compare(b.storageBytes(), a.storageBytes());
            if (cmp != 0) {
                return cmp;
            }
            cmp = a.cpuName().compareToIgnoreCase(b.cpuName());
            if (cmp != 0) {
                return cmp;
            }
            return a.cpuKey().compareTo(b.cpuKey());
        });
        return snapshots;
    }

    /**
     * 编码并向指定玩家推送指定页的合成 CPU 快照（供 SnapshotSubscriptionManager 与手动重诊共用）。
     */
    public void sendCraftSnapshotsToPlayer(
            ServerPlayer player,
            int requestId,
            int gridId,
            IGrid grid,
            int page
    ) {
        List<CraftCpuSnapshot> snapshots = buildGridCraftSnapshots(gridId, grid);
        int pageSize = Ae2ToolkitConfig.getPageSize();
        List<PagedSnapshotPayload> pages = PagedSnapshotCodec.encodeAllPages(
                requestId,
                CraftSnapshotCodec.CHANNEL_CRAFT_CPUS,
                gridId,
                snapshots,
                pageSize,
                PagedSnapshotPayload.SAFE_DATA_BYTES,
                CraftSnapshotCodec::encode
        );
        int targetPage = Math.max(0, Math.min(page, pages.size() - 1));
        PacketDistributor.sendToPlayer(player, pages.get(targetPage));
    }

    // ---- C2S CraftActionPayload 处理器 ----

    /**
     * 处理已通过服务端权限与 gridId 校验的合成诊断交互包（REDIAGNOSE / LOCATE_FINDING）。
     */
    public void handleCraftAction(ServerPlayer player, CraftActionPayload request, IGrid verifiedGrid) {
        ICraftingCPU cpu = findCpuByKey(verifiedGrid, request.cpuKey());
        if (cpu == null) {
            player.sendSystemMessage(
                    Component.translatable("ae2toolkit.craft.action.cpu_not_found").withStyle(ChatFormatting.RED)
            );
            sendCraftSnapshotsToPlayer(player, 0, request.gridId(), verifiedGrid, 0);
            return;
        }

        switch (request.action()) {
            case REDIAGNOSE -> handleRediagnose(player, request.gridId(), verifiedGrid, cpu);
            case LOCATE_FINDING -> handleLocateFinding(player, request.gridId(), verifiedGrid, cpu, request.findingIndex());
        }
    }

    private void handleRediagnose(ServerPlayer player, int gridId, IGrid grid, ICraftingCPU cpu) {
        long nowMillis = System.currentTimeMillis();
        CraftingJobStatus status = cpu.isBusy() ? cpu.getJobStatus() : null;
        if (!cpu.isBusy() || status == null) {
            this.trackedCpus.remove(cpu);
            sendCraftSnapshotsToPlayer(player, 0, gridId, grid, 0);
            return;
        }

        Optional<CraftCpuAdapter.CpuInspection> inspectionOpt = CraftCpuAdapter.Registry.inspectAny(cpu, grid);
        CraftCpuAdapter.CpuInspection inspection = inspectionOpt.orElse(null);
        CpuTrackState state = ensureTrackState(gridId, cpu, status, inspection, nowMillis);
        int stuckSeconds = computeStuckSeconds(state, nowMillis);

        StuckContext ctx = buildStuckContext(
                gridId, state.cpuKey, cpu, grid, inspectionOpt, stuckSeconds, nowMillis
        );
        List<Finding> findings = StuckAnalyzer.getInstance().analyze(ctx);
        state.cachedFindings = findings == null ? List.of() : List.copyOf(findings);
        state.lastAnalyzedMillis = nowMillis;
        state.activeAnalysis = null;

        sendCraftSnapshotsToPlayer(player, 0, gridId, grid, 0);
        Ae2Toolkit.LOGGER.debug(
                "[ae2toolkit] Rediagnosed cpu={} in grid #{} for {} -> {} findings",
                state.cpuKey, gridId, player.getGameProfile().getName(), state.cachedFindings.size()
        );
    }

    private void handleLocateFinding(
            ServerPlayer player,
            int gridId,
            IGrid grid,
            ICraftingCPU cpu,
            int findingIndex
    ) {
        long nowMillis = System.currentTimeMillis();
        CpuTrackState state = this.trackedCpus.get(cpu);
        List<Finding> findings = state != null ? state.cachedFindings : List.of();

        // 若尚未缓存结论且 CPU 正在忙碌，即时执行一次诊断
        if ((findings.isEmpty() || findingIndex >= findings.size()) && cpu.isBusy() && cpu.getJobStatus() != null) {
            Optional<CraftCpuAdapter.CpuInspection> inspectionOpt = CraftCpuAdapter.Registry.inspectAny(cpu, grid);
            CraftCpuAdapter.CpuInspection inspection = inspectionOpt.orElse(null);
            state = ensureTrackState(gridId, cpu, cpu.getJobStatus(), inspection, nowMillis);
            int stuckSeconds = computeStuckSeconds(state, nowMillis);
            StuckContext ctx = buildStuckContext(
                    gridId, state.cpuKey, cpu, grid, inspectionOpt, stuckSeconds, nowMillis
            );
            List<Finding> fresh = StuckAnalyzer.getInstance().analyze(ctx);
            state.cachedFindings = fresh == null ? List.of() : List.copyOf(fresh);
            state.lastAnalyzedMillis = nowMillis;
            state.activeAnalysis = null;
            findings = state.cachedFindings;
        }

        if (findingIndex < 0 || findingIndex >= findings.size()) {
            player.sendSystemMessage(
                    Component.translatable("ae2toolkit.craft.action.finding_not_found").withStyle(ChatFormatting.YELLOW)
            );
            return;
        }

        Finding finding = findings.get(findingIndex);
        List<LocateTarget> locateTargets = finding.targets();
        if (locateTargets.isEmpty()) {
            player.sendSystemMessage(
                    Component.translatable("ae2toolkit.craft.action.no_targets").withStyle(ChatFormatting.YELLOW)
            );
            return;
        }

        List<HighlightPayload.Target> hlTargets = new ArrayList<>(locateTargets.size() * 2);
        List<HighlightPayload.Link> hlLinks = new ArrayList<>();
        for (LocateTarget t : locateTargets) {
            BlockPos pos = t.pos().immutable();
            hlTargets.add(new HighlightPayload.Target(
                    t.dimension(),
                    pos,
                    t.side(),
                    t.colorArgb(),
                    t.label() == null ? "" : t.label()
            ));
            if (t.linkToPos() != null) {
                BlockPos linkPos = t.linkToPos().immutable();
                hlTargets.add(new HighlightPayload.Target(
                        t.dimension(),
                        linkPos,
                        null,
                        LocateTarget.COLOR_TARGET,
                        t.linkToLabel() == null ? "" : t.linkToLabel()
                ));
                hlLinks.add(new HighlightPayload.Link(
                        t.dimension(),
                        pos,
                        List.of(linkPos),
                        LocateTarget.COLOR_TARGET,
                        true
                ));
            }
        }

        LocateTarget primary = locateTargets.get(0);
        GridPathFinder.PathResult pathResult = GridPathFinder.findPathToNode(
                grid, primary.dimension(), primary.pos(), primary.side()
        );

        HighlightPayload payload = new HighlightPayload(
                HighlightPayload.Action.SET,
                hlTargets,
                pathResult.dimension(),
                pathResult.points(),
                LocateService.DEFAULT_PATH_COLOR,
                pathResult.truncated(),
                hlLinks,
                HighlightPayload.DEFAULT_DURATION_SECONDS
        );
        PacketDistributor.sendToPlayer(player, payload);

        BlockPos primaryPos = primary.pos().immutable();
        String primaryLabel = (primary.label() == null || primary.label().isBlank())
                ? primaryPos.getX() + "," + primaryPos.getY() + "," + primaryPos.getZ()
                : primary.label();
        String copyCoords = primaryPos.getX() + " " + primaryPos.getY() + " " + primaryPos.getZ();
        Component copyButton = Component.translatable("ae2toolkit.locate.copy_coords")
                .withStyle(style -> style
                        .withColor(ChatFormatting.AQUA)
                        .withUnderlined(true)
                        .withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, copyCoords))
                        .withHoverEvent(new HoverEvent(
                                HoverEvent.Action.SHOW_TEXT,
                                Component.translatable("ae2toolkit.locate.copy_coords_hover", copyCoords)
                        )));
        MutableComponent msg = Component.translatable(
                "ae2toolkit.locate.highlighted",
                primaryLabel,
                primary.dimension().toString(),
                primaryPos.getX(),
                primaryPos.getY(),
                primaryPos.getZ()
        ).withStyle(ChatFormatting.GREEN)
                .append(Component.literal(" "))
                .append(copyButton);
        player.sendSystemMessage(msg);

        if (pathResult.truncated()) {
            player.sendSystemMessage(
                    Component.translatable("ae2toolkit.locate.path_truncated", GridPathFinder.MAX_PATH_POINTS)
                            .withStyle(ChatFormatting.YELLOW)
            );
        }

        Ae2Toolkit.LOGGER.debug(
                "[ae2toolkit] Highlighted craft finding #{} ({}) in grid #{} for {} (boxes={}, links={}, pathPoints={})",
                findingIndex, finding.reason(), gridId, player.getGameProfile().getName(),
                hlTargets.size(), hlLinks.size(), pathResult.points().size()
        );
    }

    // ---- 内部辅助方法 ----

    @Nullable
    private ICraftingCPU findCpuByKey(IGrid grid, String cpuKey) {
        if (cpuKey == null || cpuKey.isEmpty()) {
            return null;
        }
        ICraftingService craftingService = grid.getCraftingService();
        if (craftingService == null) {
            return null;
        }
        for (ICraftingCPU cpu : craftingService.getCpus()) {
            if (cpu == null) {
                continue;
            }
            CpuTrackState state = this.trackedCpus.get(cpu);
            if (state != null && cpuKey.equals(state.cpuKey)) {
                return cpu;
            }
            Optional<CraftCpuAdapter.CpuInspection> insp = CraftCpuAdapter.Registry.inspectAny(cpu, grid);
            String resolved = resolveCpuKey(cpu, insp.orElse(null));
            if (cpuKey.equals(resolved)) {
                return cpu;
            }
        }
        return null;
    }

    private CpuTrackState ensureTrackState(
            int gridId,
            ICraftingCPU cpu,
            CraftingJobStatus status,
            @Nullable CraftCpuAdapter.CpuInspection inspection,
            long nowMillis
    ) {
        String cpuKey = resolveCpuKey(cpu, inspection);
        String outputLabel = resolveOutputLabel(status);
        long fingerprint = computeFingerprint(status, inspection);
        CpuTrackState state = this.trackedCpus.get(cpu);
        if (state == null) {
            state = new CpuTrackState(
                    cpuKey,
                    fingerprint,
                    nowMillis,
                    gridId,
                    inspection != null ? inspection.playerId() : null,
                    outputLabel
            );
            this.trackedCpus.put(cpu, state);
        } else {
            state.cpuKey = cpuKey;
            state.lastGridId = gridId;
            state.lastOutputLabel = outputLabel;
            if (inspection != null && inspection.playerId() != null) {
                state.orderingPlayerId = inspection.playerId();
            }
        }
        return state;
    }

    private void samplePendingProvidersSendBuffer(
            IGrid grid,
            CraftCpuAdapter.CpuInspection inspection,
            long nowMillis
    ) {
        int checked = 0;
        for (IPatternDetails pattern : inspection.pendingTasks().keySet()) {
            if (pattern == null) {
                continue;
            }
            if (++checked > MAX_PRE_STUCK_PATTERNS) {
                break;
            }
            for (ICraftingProvider provider : Ae2CraftAccess.getProvidersForPattern(grid, pattern)) {
                Ae2CraftAccess.asPatternProviderLogic(provider)
                        .flatMap(logic -> Ae2CraftAccess.inspectPatternProvider(logic, null, false))
                        .ifPresent(pv -> observeSendBuffer(pv.dimension(), pv.pos(), pv.sendBufferSize(), nowMillis));
            }
        }
    }

    private boolean observeSendBuffer(ResourceLocation dim, BlockPos pos, int sendBufferSize, long nowMillis) {
        ProviderPosKey key = new ProviderPosKey(dim, pos.immutable());
        if (sendBufferSize <= 0) {
            this.sendBufferStreaks.remove(key);
            return false;
        }
        SendBufferStreak streak = this.sendBufferStreaks.get(key);
        if (streak == null) {
            if (this.sendBufferStreaks.size() >= MAX_SEND_BUFFER_ENTRIES) {
                pruneSendBufferStreaksNow(nowMillis);
            }
            streak = new SendBufferStreak(1, nowMillis);
            this.sendBufferStreaks.put(key, streak);
        } else if ((nowMillis - streak.lastSeenMillis) >= SEND_BUFFER_OBSERVE_MIN_GAP_MILLIS) {
            streak.consecutiveNonEmpty++;
            streak.lastSeenMillis = nowMillis;
        }
        return streak.consecutiveNonEmpty >= SEND_BUFFER_STUCK_OBSERVATIONS;
    }

    private void maybePruneSendBufferStreaks(long nowMillis) {
        if ((nowMillis - this.lastSendBufferPruneMillis) >= SEND_BUFFER_PRUNE_INTERVAL_MILLIS) {
            pruneSendBufferStreaksNow(nowMillis);
        }
    }

    private void pruneSendBufferStreaksNow(long nowMillis) {
        this.lastSendBufferPruneMillis = nowMillis;
        this.sendBufferStreaks.entrySet().removeIf(
                entry -> (nowMillis - entry.getValue().lastSeenMillis) > SEND_BUFFER_STALE_MILLIS
        );
        if (this.sendBufferStreaks.size() > MAX_SEND_BUFFER_ENTRIES) {
            this.sendBufferStreaks.clear();
        }
    }

    private static int computeStuckSeconds(CpuTrackState state, long nowMillis) {
        return (int) Math.max(0L, (nowMillis - state.lastProgressChangeMillis) / 1000L);
    }

    private static String resolveCpuKey(ICraftingCPU cpu, @Nullable CraftCpuAdapter.CpuInspection inspection) {
        if (inspection != null && inspection.anchorPos() != null) {
            BlockPos pos = inspection.anchorPos();
            String dim = inspection.level() != null
                    ? inspection.level().dimension().location().toString()
                    : "unknown";
            return "pos:" + dim + "@" + pos.getX() + "," + pos.getY() + "," + pos.getZ();
        }
        return "cpu:" + System.identityHashCode(cpu);
    }

    private static String resolveCpuName(ICraftingCPU cpu, int fallbackIndex) {
        Component custom = cpu.getName();
        if (custom != null) {
            String str = custom.getString().trim();
            if (!str.isEmpty()) {
                return str;
            }
        }
        return fallbackIndex > 0 ? "CPU #" + fallbackIndex : "CPU";
    }

    private static String resolveOutputLabel(@Nullable CraftingJobStatus status) {
        if (status == null || status.crafting() == null || status.crafting().what() == null) {
            return "";
        }
        return safeKeyDisplayName(status.crafting().what());
    }

    private static long computeFingerprint(
            CraftingJobStatus status,
            @Nullable CraftCpuAdapter.CpuInspection inspection
    ) {
        long h = 1469598103934665603L;
        if (status.crafting() != null && status.crafting().what() != null) {
            h = mixHash(h, status.crafting().what().hashCode());
            h = mixHash(h, status.crafting().amount());
        }
        h = mixHash(h, status.totalItems());
        h = mixHash(h, status.progress());

        if (inspection != null) {
            h = mixHash(h, inspection.remainingAmount());
            h = mixHash(h, inspection.suspended() ? 1L : 0L);
            h = mixHash(h, inspection.cantStoreItems() ? 1L : 0L);

            // 顺序无关聚合 waitingFor 与 pendingTasks，避免 Map 顺序波动导致误判进度变化
            long waitingSum = 0L;
            long waitingXor = 0L;
            for (Map.Entry<AEKey, Long> e : inspection.waitingFor().entrySet()) {
                long eh = mixHash(e.getKey() != null ? e.getKey().hashCode() : 0L, e.getValue() != null ? e.getValue() : 0L);
                waitingSum += eh;
                waitingXor ^= Long.rotateLeft(eh, 17);
            }
            h = mixHash(h, waitingSum);
            h = mixHash(h, waitingXor);

            long taskSum = 0L;
            long taskXor = 0L;
            for (Map.Entry<IPatternDetails, Long> e : inspection.pendingTasks().entrySet()) {
                long kh = (e.getKey() != null && e.getKey().getDefinition() != null)
                        ? e.getKey().getDefinition().hashCode()
                        : (e.getKey() != null ? e.getKey().hashCode() : 0L);
                long eh = mixHash(kh, e.getValue() != null ? e.getValue() : 0L);
                taskSum += eh;
                taskXor ^= Long.rotateLeft(eh, 23);
            }
            h = mixHash(h, taskSum);
            h = mixHash(h, taskXor);
        }
        return h;
    }

    private static long mixHash(long acc, long value) {
        return (acc ^ value) * 1099511628211L;
    }

    @Nullable
    private static Level resolveGridLevel(IGrid grid, @Nullable CraftCpuAdapter.CpuInspection inspection) {
        if (inspection != null && inspection.level() != null) {
            return inspection.level();
        }
        IGridNode pivot = grid.getPivot();
        return pivot != null ? pivot.getLevel() : null;
    }

    private static List<StuckContext.StackView> extractPatternInputs(IPatternDetails pattern) {
        IPatternDetails.IInput[] rawInputs = pattern.getInputs();
        if (rawInputs == null || rawInputs.length == 0) {
            return List.of();
        }
        List<StuckContext.StackView> out = new ArrayList<>(rawInputs.length);
        for (IPatternDetails.IInput input : rawInputs) {
            if (input == null) {
                continue;
            }
            GenericStack[] possible = input.getPossibleInputs();
            if (possible == null || possible.length == 0 || possible[0] == null || possible[0].what() == null) {
                continue;
            }
            GenericStack primary = possible[0];
            long mult = Math.max(1L, input.getMultiplier());
            long needed = Math.max(1L, primary.amount() * mult);
            out.add(new StuckContext.StackView(
                    safeKeyId(primary.what()),
                    safeKeyDisplayName(primary.what()),
                    needed
            ));
        }
        return out;
    }

    private static List<StuckContext.StackView> extractPatternOutputs(
            IPatternDetails pattern,
            Set<AEKey> outputCollector
    ) {
        List<GenericStack> rawOutputs = pattern.getOutputs();
        if (rawOutputs == null || rawOutputs.isEmpty()) {
            return List.of();
        }
        List<StuckContext.StackView> out = new ArrayList<>(rawOutputs.size());
        for (GenericStack stack : rawOutputs) {
            if (stack == null || stack.what() == null) {
                continue;
            }
            outputCollector.add(stack.what());
            out.add(new StuckContext.StackView(
                    safeKeyId(stack.what()),
                    safeKeyDisplayName(stack.what()),
                    stack.amount()
            ));
        }
        return out;
    }

    private static String resolvePatternLabel(IPatternDetails pattern, List<StuckContext.StackView> outputs) {
        if (!outputs.isEmpty() && !outputs.get(0).displayName().isBlank()) {
            return outputs.get(0).displayName();
        }
        AEItemKey def = pattern.getDefinition();
        return def != null ? safeKeyDisplayName(def) : "Pattern";
    }

    private static String safeKeyId(AEKey key) {
        try {
            ResourceLocation id = key.getId();
            return id != null ? id.toString() : key.toString();
        } catch (Throwable ignored) {
            return key.toString();
        }
    }

    private static String safeKeyDisplayName(AEKey key) {
        try {
            Component disp = key.getDisplayName();
            if (disp != null) {
                String s = disp.getString().trim();
                if (!s.isEmpty()) {
                    return s;
                }
            }
        } catch (Throwable ignored) {
            // fallback below
        }
        return safeKeyId(key);
    }

    private static String buildRawDebugSummary(
            String cpuName,
            String outputLabel,
            long progress,
            long totalItems,
            long remainingAmount,
            int stuckSeconds,
            boolean suspended,
            boolean cantStore,
            int pendingTaskCount,
            int waitingItemCount,
            boolean degraded,
            String degradedNote
    ) {
        StringBuilder sb = new StringBuilder(160);
        sb.append("cpu=").append(cpuName)
                .append(", out=").append(outputLabel)
                .append(", prog=").append(progress).append('/').append(totalItems)
                .append(", rem=").append(remainingAmount)
                .append(", stuck=").append(stuckSeconds).append('s')
                .append(", tasks=").append(pendingTaskCount)
                .append(", wait=").append(waitingItemCount);
        if (suspended) {
            sb.append(", suspended");
        }
        if (cantStore) {
            sb.append(", cantStore");
        }
        if (degraded) {
            sb.append(", degraded");
            if (!degradedNote.isEmpty()) {
                sb.append('(').append(degradedNote).append(')');
            }
        }
        return sb.length() > 240 ? sb.substring(0, 240) : sb.toString();
    }
}
