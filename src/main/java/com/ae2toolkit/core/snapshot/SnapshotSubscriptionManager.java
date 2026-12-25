package com.ae2toolkit.core.snapshot;

import appeng.api.networking.IGrid;
import com.ae2toolkit.Ae2Toolkit;
import com.ae2toolkit.config.Ae2ToolkitConfig;
import com.ae2toolkit.core.budget.TickBudget;
import com.ae2toolkit.core.grid.GridRegistry;
import com.ae2toolkit.core.grid.GridSummary;
import com.ae2toolkit.core.perm.Permissions;
import com.ae2toolkit.module.craft.CraftWatcher;
import com.ae2toolkit.module.health.HealthRanking;
import com.ae2toolkit.module.health.RankMetric;
import com.ae2toolkit.module.p2p.P2PScanner;
import com.ae2toolkit.module.pattern.PatternIndex;
import com.ae2toolkit.network.Ae2ToolkitNetwork;
import com.ae2toolkit.network.PagedSnapshotCodec;
import com.ae2toolkit.network.PagedSnapshotPayload;
import com.ae2toolkit.network.RequestKind;
import com.ae2toolkit.network.RequestPayload;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

/**
 * 服务端快照订阅与分页推送管理器：
 * - 玩家打开诊断界面发送请求即订阅指定网络与标签页，服务端默认每 2 秒（可配）自动推送最新页；
 * - 每次推送与请求均在服务端重新校验玩家在线、网络存在与 Permissions 权限；
 * - 严格通过 PagedSnapshotCodec 控制每页 ≤ pageSize 且单包 ≤ 512 KB；
 * - 玩家关闭界面（UNSUBSCRIBE）、断线或停服时自动退订清理。
 */
public final class SnapshotSubscriptionManager {
    private static final String PERIODIC_ID = "ae2toolkit:snapshot_push";
    private static final SnapshotSubscriptionManager INSTANCE = new SnapshotSubscriptionManager();

    private record Subscription(
            UUID playerId,
            RequestPayload request
    ) {
    }

    private final Map<UUID, Subscription> subscriptions = new ConcurrentHashMap<>();
    private volatile MinecraftServer serverRef;

    private SnapshotSubscriptionManager() {
    }

    public static SnapshotSubscriptionManager getInstance() {
        return INSTANCE;
    }

    /**
     * 绑定 C2S 请求处理器（在模组初始化时调用一次）。
     */
    public void registerNetworkHandlers() {
        Ae2ToolkitNetwork.registerServerHandler(RequestKind.HEALTH_SNAPSHOT, this::onHealthRequest);
        Ae2ToolkitNetwork.registerServerHandler(RequestKind.CRAFT_SNAPSHOT, this::onCraftRequest);
        Ae2ToolkitNetwork.registerServerHandler(RequestKind.P2P_SNAPSHOT, this::onP2PRequest);
        Ae2ToolkitNetwork.registerServerHandler(RequestKind.PATTERN_SNAPSHOT, this::onPatternRequest);
        Ae2ToolkitNetwork.registerServerHandler(RequestKind.GRID_LIST, this::onGridListRequest);
        Ae2ToolkitNetwork.registerServerHandler(RequestKind.UNSUBSCRIBE, this::onUnsubscribe);
    }

    /**
     * 在服务端启动时挂接定时推送任务到 TickBudget（默认每 40 tick = 2 秒）。
     */
    public void onServerStarting(MinecraftServer server, TickBudget budget) {
        this.serverRef = server;
        budget.registerPeriodic(
                PERIODIC_ID,
                () -> Math.max(20, Ae2ToolkitConfig.getSampleIntervalTicks() * 2),
                this::pushOnePass
        );
    }

    public void onPlayerLoggedOut(UUID playerId) {
        this.subscriptions.remove(playerId);
    }

    public void clearOnServerStop() {
        this.subscriptions.clear();
        this.serverRef = null;
    }

    public boolean hasActiveSubscribers() {
        return !this.subscriptions.isEmpty();
    }

    public int getActiveSubscriptionCount() {
        return this.subscriptions.size();
    }

    private void onHealthRequest(ServerPlayer player, RequestPayload request, @Nullable IGrid verifiedGrid) {
        if (verifiedGrid == null) {
            return;
        }
        if (request.filter() != null && request.filter().startsWith(HealthRanking.FILTER_PREFIX_GROUP)) {
            // 按需展开单个聚合分组，不覆盖玩家的定时主表订阅
            sendHealthGroupMembers(player, request, verifiedGrid);
            return;
        }
        this.subscriptions.put(player.getUUID(), new Subscription(player.getUUID(), request));
        sendHealthPage(player, request, verifiedGrid);
    }

    private void sendHealthGroupMembers(ServerPlayer player, RequestPayload request, IGrid grid) {
        RankMetric metric = RankMetric.fromName(request.sortBy()).orElse(RankMetric.AVG_TICK);
        GridSnapshot snapshot = HealthRanking.buildGridSnapshot(
                request.gridId(),
                grid,
                metric,
                request.ascending(),
                request.filter()
        );
        int pageSize = Math.min(500, Math.max(Ae2ToolkitConfig.getPageSize(), 200));
        List<PagedSnapshotPayload> memberPages = PagedSnapshotCodec.encodeAllPages(
                request.requestId(),
                GridSummaryCodec.CHANNEL_HEALTH_GROUP_MEMBERS,
                request.gridId(),
                snapshot.nodes(),
                pageSize,
                PagedSnapshotPayload.SAFE_DATA_BYTES,
                NodeSnapshot::encode
        );
        int targetPage = Math.max(0, Math.min(request.page(), memberPages.size() - 1));
        PacketDistributor.sendToPlayer(player, memberPages.get(targetPage));
    }

    private void onCraftRequest(ServerPlayer player, RequestPayload request, @Nullable IGrid verifiedGrid) {
        if (verifiedGrid == null) {
            return;
        }
        this.subscriptions.put(player.getUUID(), new Subscription(player.getUUID(), request));
        CraftWatcher.getInstance().sendCraftSnapshotsToPlayer(
                player, request.requestId(), request.gridId(), verifiedGrid, request.page()
        );
    }

    private void onP2PRequest(ServerPlayer player, RequestPayload request, @Nullable IGrid verifiedGrid) {
        if (verifiedGrid == null) {
            return;
        }
        this.subscriptions.put(player.getUUID(), new Subscription(player.getUUID(), request));
        P2PScanner.getInstance().sendP2PSnapshotsToPlayer(
                player, request.requestId(), request.gridId(), verifiedGrid, request.page(), request.filter()
        );
    }

    private void onPatternRequest(ServerPlayer player, RequestPayload request, @Nullable IGrid verifiedGrid) {
        if (verifiedGrid == null) {
            return;
        }
        this.subscriptions.put(player.getUUID(), new Subscription(player.getUUID(), request));
        PatternIndex.getInstance().sendPatternSnapshotsToPlayer(
                player, request.requestId(), request.gridId(), verifiedGrid, request.page(), request.filter()
        );
    }

    private void onGridListRequest(ServerPlayer player, RequestPayload request, @Nullable IGrid ignored) {
        // 打开网络列表时取消此前对单个网络的定时推送，避免跨界面残留快照包
        this.subscriptions.remove(player.getUUID());
        List<GridSummary> summaries = GridRegistry.getInstance().listVisibleSummaries(player);
        int pageSize = Ae2ToolkitConfig.getPageSize();
        List<PagedSnapshotPayload> pages = PagedSnapshotCodec.encodeAllPages(
                request.requestId(),
                GridSummaryCodec.CHANNEL_GRID_LIST,
                -1,
                summaries,
                pageSize,
                PagedSnapshotPayload.SAFE_DATA_BYTES,
                GridSummaryCodec::encode
        );
        int targetPage = Math.max(0, Math.min(request.page(), pages.size() - 1));
        PacketDistributor.sendToPlayer(player, pages.get(targetPage));
    }

    private void onUnsubscribe(ServerPlayer player, RequestPayload request, @Nullable IGrid ignored) {
        this.subscriptions.remove(player.getUUID());
        Ae2Toolkit.LOGGER.debug("[ae2toolkit] Unsubscribed player {} from snapshots", player.getGameProfile().getName());
    }

    /**
     * 同步更新玩家在样板审计页的当前页码与筛选条件，防止每 2 秒定时推送冲掉用户的翻页/搜索状态。
     */
    public void updatePatternSubscription(ServerPlayer player, int gridId, int page, String filter) {
        if (player == null) {
            return;
        }
        String safeFilter = filter == null ? "" : filter;
        RequestPayload updated = new RequestPayload(0, RequestKind.PATTERN_SNAPSHOT, gridId, Math.max(0, page), safeFilter, "", false);
        this.subscriptions.put(player.getUUID(), new Subscription(player.getUUID(), updated));
    }

    /**
     * 立即向所有正在查看指定网络和标签页的在线订阅者推送最新快照（例如多人联机下有人改名 P2P 或批量替换样板）。
     */
    public void notifyGridSubscribers(int gridId, RequestKind kind) {
        MinecraftServer server = this.serverRef;
        if (server == null || this.subscriptions.isEmpty()) {
            return;
        }
        Optional<IGrid> gridOpt = GridRegistry.getInstance().getGridById(gridId);
        if (gridOpt.isEmpty()) {
            return;
        }
        IGrid grid = gridOpt.get();
        for (Subscription sub : this.subscriptions.values()) {
            if (sub.request().gridId() != gridId || sub.request().kind() != kind) {
                continue;
            }
            ServerPlayer player = server.getPlayerList().getPlayer(sub.playerId());
            if (player == null || player.isRemoved() || !Permissions.canView(player, grid)) {
                continue;
            }
            if (kind == RequestKind.P2P_SNAPSHOT) {
                P2PScanner.getInstance().sendP2PSnapshotsToPlayer(
                        player, 0, gridId, grid, sub.request().page(), sub.request().filter()
                );
            } else if (kind == RequestKind.PATTERN_SNAPSHOT) {
                PatternIndex.getInstance().sendPatternSnapshotsToPlayer(
                        player, 0, gridId, grid, sub.request().page(), sub.request().filter()
                );
            } else if (kind == RequestKind.CRAFT_SNAPSHOT) {
                CraftWatcher.getInstance().sendCraftSnapshotsToPlayer(
                        player, 0, gridId, grid, sub.request().page()
                );
            }
        }
    }

    private boolean pushOnePass() {
        MinecraftServer server = this.serverRef;
        if (server == null || this.subscriptions.isEmpty()) {
            return false;
        }
        Iterator<Map.Entry<UUID, Subscription>> it = this.subscriptions.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Subscription> entry = it.next();
            Subscription sub = entry.getValue();
            ServerPlayer player = server.getPlayerList().getPlayer(sub.playerId());
            if (player == null || player.isRemoved()) {
                it.remove();
                continue;
            }
            if (sub.request().kind() == RequestKind.HEALTH_SNAPSHOT
                    || sub.request().kind() == RequestKind.CRAFT_SNAPSHOT
                    || sub.request().kind() == RequestKind.P2P_SNAPSHOT
                    || sub.request().kind() == RequestKind.PATTERN_SNAPSHOT) {
                Optional<IGrid> gridOpt = GridRegistry.getInstance().getGridById(sub.request().gridId());
                if (gridOpt.isEmpty() || !Permissions.canView(player, gridOpt.get())) {
                    it.remove();
                    continue;
                }
                if (sub.request().kind() == RequestKind.HEALTH_SNAPSHOT) {
                    sendHealthPage(player, sub.request(), gridOpt.get());
                } else if (sub.request().kind() == RequestKind.CRAFT_SNAPSHOT) {
                    CraftWatcher.getInstance().sendCraftSnapshotsToPlayer(
                            player, sub.request().requestId(), sub.request().gridId(), gridOpt.get(), sub.request().page()
                    );
                } else if (sub.request().kind() == RequestKind.P2P_SNAPSHOT) {
                    P2PScanner.getInstance().sendP2PSnapshotsToPlayer(
                            player, sub.request().requestId(), sub.request().gridId(), gridOpt.get(),
                            sub.request().page(), sub.request().filter()
                    );
                } else {
                    PatternIndex.getInstance().sendPatternSnapshotsToPlayer(
                            player, sub.request().requestId(), sub.request().gridId(), gridOpt.get(),
                            sub.request().page(), sub.request().filter()
                    );
                }
            }
        }
        return false;
    }

    private void sendHealthPage(ServerPlayer player, RequestPayload request, IGrid grid) {
        RankMetric metric = RankMetric.fromName(request.sortBy()).orElse(RankMetric.AVG_TICK);
        GridSnapshot snapshot = HealthRanking.buildGridSnapshot(
                request.gridId(),
                grid,
                metric,
                request.ascending(),
                request.filter()
        );

        // 1. 先发送概要头信息（单条）
        List<PagedSnapshotPayload> headerPages = PagedSnapshotCodec.encodeAllPages(
                request.requestId(),
                GridSummaryCodec.CHANNEL_HEALTH_HEADER,
                request.gridId(),
                List.of(snapshot.header()),
                1,
                PagedSnapshotPayload.SAFE_DATA_BYTES,
                GridSnapshotHeader::encode
        );
        PacketDistributor.sendToPlayer(player, headerPages.get(0));

        // 2. 分页编码节点列表（同时受 pageSize 与 ≤512KB 双重约束）
        int pageSize = Ae2ToolkitConfig.getPageSize();
        List<PagedSnapshotPayload> nodePages = PagedSnapshotCodec.encodeAllPages(
                request.requestId(),
                GridSummaryCodec.CHANNEL_HEALTH_NODES,
                request.gridId(),
                snapshot.nodes(),
                pageSize,
                PagedSnapshotPayload.SAFE_DATA_BYTES,
                NodeSnapshot::encode
        );
        int targetPage = Math.max(0, Math.min(request.page(), nodePages.size() - 1));
        PacketDistributor.sendToPlayer(player, nodePages.get(targetPage));
    }
}
