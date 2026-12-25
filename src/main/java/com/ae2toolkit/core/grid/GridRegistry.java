package com.ae2toolkit.core.grid;

import appeng.api.networking.GridHelper;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.IInWorldGridNodeHost;
import com.ae2toolkit.core.ae2access.Ae2GridAccess;
import com.ae2toolkit.core.perm.Permissions;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.GameProfileCache;
import org.jetbrains.annotations.Nullable;

/**
 * 全服 AE2 IGrid 弱引用注册表：为每个活跃网络分配会话内稳定的 int ID，
 * 绝不强引用 IGrid / IGridNode / BlockEntity / Level，网络销毁或 GC 后自动清理。
 */
public final class GridRegistry {
    private static final GridRegistry INSTANCE = new GridRegistry();

    private static final class IdGridRef extends WeakReference<IGrid> {
        final int gridId;

        IdGridRef(int gridId, IGrid referent, ReferenceQueue<IGrid> queue) {
            super(referent, queue);
            this.gridId = gridId;
        }
    }

    private final Supplier<List<IGrid>> gridSupplier;
    private final WeakHashMap<IGrid, Integer> gridToId = new WeakHashMap<>();
    private final Map<Integer, IdGridRef> idToGrid = new HashMap<>();
    private final ReferenceQueue<IGrid> refQueue = new ReferenceQueue<>();
    private final AtomicInteger fallbackIdGen = new AtomicInteger(100_000);

    public GridRegistry() {
        this(Ae2GridAccess::getAllActiveGrids);
    }

    /**
     * 供单元测试注入自定义 Grid 来源。
     */
    public GridRegistry(Supplier<List<IGrid>> gridSupplier) {
        this.gridSupplier = gridSupplier;
    }

    public static GridRegistry getInstance() {
        return INSTANCE;
    }

    /**
     * 清理已被 GC 回收或已变为空的网络映射条目。
     */
    public void purgeStale() {
        IdGridRef collected;
        while ((collected = (IdGridRef) this.refQueue.poll()) != null) {
            IdGridRef current = this.idToGrid.get(collected.gridId);
            if (current == collected) {
                this.idToGrid.remove(collected.gridId);
            }
        }
        this.idToGrid.entrySet().removeIf(entry -> {
            IGrid g = entry.getValue().get();
            return g == null || g.isEmpty();
        });
        this.gridToId.entrySet().removeIf(entry -> entry.getKey() == null || entry.getKey().isEmpty());
    }

    /**
     * 为给定非空 IGrid 获取或分配会话内稳定的 int ID。
     */
    public int getOrAssignId(IGrid grid) {
        purgeStale();
        Integer existing = this.gridToId.get(grid);
        if (existing != null) {
            IdGridRef ref = this.idToGrid.get(existing);
            if (ref == null || ref.get() != grid) {
                this.idToGrid.put(existing, new IdGridRef(existing, grid, this.refQueue));
            }
            return existing;
        }

        int assigned;
        OptionalInt serial = Ae2GridAccess.getGridSerialNumber(grid);
        if (serial.isPresent() && !this.idToGrid.containsKey(serial.getAsInt())) {
            assigned = serial.getAsInt();
        } else {
            do {
                assigned = this.fallbackIdGen.getAndIncrement();
            } while (this.idToGrid.containsKey(assigned));
        }

        this.gridToId.put(grid, assigned);
        this.idToGrid.put(assigned, new IdGridRef(assigned, grid, this.refQueue));
        return assigned;
    }

    /**
     * 刷新并返回当前全服所有非空 IGrid（按 gridId 排序）。
     */
    public List<Map.Entry<Integer, IGrid>> getAllLiveGrids() {
        purgeStale();
        List<IGrid> live = this.gridSupplier.get();
        if (live.isEmpty()) {
            return Collections.emptyList();
        }
        List<Map.Entry<Integer, IGrid>> entries = new ArrayList<>(live.size());
        for (IGrid grid : live) {
            if (grid != null && !grid.isEmpty()) {
                int id = getOrAssignId(grid);
                entries.add(Map.entry(id, grid));
            }
        }
        entries.sort(Comparator.comparingInt(Map.Entry::getKey));
        return entries;
    }

    /**
     * 根据会话内 gridId 查找仍存活的 IGrid。
     */
    public Optional<IGrid> getGridById(int gridId) {
        purgeStale();
        IdGridRef ref = this.idToGrid.get(gridId);
        if (ref != null) {
            IGrid g = ref.get();
            if (g != null && !g.isEmpty()) {
                return Optional.of(g);
            }
            this.idToGrid.remove(gridId);
        }
        // 若尚未扫描过，做一次实时枚举以同步新创建的网络
        for (Map.Entry<Integer, IGrid> entry : getAllLiveGrids()) {
            if (entry.getKey() == gridId) {
                return Optional.of(entry.getValue());
            }
        }
        return Optional.empty();
    }

    /**
     * 列出全服所有活跃网络的概要。
     */
    public List<GridSummary> listAllSummaries(@Nullable MinecraftServer server) {
        List<Map.Entry<Integer, IGrid>> live = getAllLiveGrids();
        List<GridSummary> summaries = new ArrayList<>(live.size());
        for (Map.Entry<Integer, IGrid> entry : live) {
            summaries.add(summarize(entry.getKey(), entry.getValue(), server));
        }
        return summaries;
    }

    /**
     * 按玩家权限过滤可见网络的概要列表。
     */
    public List<GridSummary> listVisibleSummaries(ServerPlayer player) {
        List<Map.Entry<Integer, IGrid>> live = getAllLiveGrids();
        List<GridSummary> summaries = new ArrayList<>();
        MinecraftServer server = player.getServer();
        for (Map.Entry<Integer, IGrid> entry : live) {
            if (Permissions.canView(player, entry.getValue())) {
                summaries.add(summarize(entry.getKey(), entry.getValue(), server));
            }
        }
        return summaries;
    }

    /**
     * 从世界坐标与可选朝向反查所在 AE2 网络（使用公共 API GridHelper#getNodeHost）。
     */
    public Optional<IGrid> findGridAt(ServerLevel level, BlockPos pos, @Nullable Direction side) {
        if (level == null || pos == null || !level.isLoaded(pos)) {
            return Optional.empty();
        }
        IInWorldGridNodeHost host = GridHelper.getNodeHost(level, pos);
        if (host == null) {
            return Optional.empty();
        }
        if (side != null) {
            IGridNode node = host.getGridNode(side);
            IGrid g = node != null ? Ae2GridAccess.getGridSafely(node) : null;
            if (g != null && !g.isEmpty()) {
                getOrAssignId(g);
                return Optional.of(g);
            }
        }
        // 尝试中心节点与全部六个方向
        IGridNode center = host.getGridNode(null);
        IGrid centerGrid = center != null ? Ae2GridAccess.getGridSafely(center) : null;
        if (centerGrid != null && !centerGrid.isEmpty()) {
            getOrAssignId(centerGrid);
            return Optional.of(centerGrid);
        }
        for (Direction dir : Direction.values()) {
            IGridNode node = host.getGridNode(dir);
            IGrid g = node != null ? Ae2GridAccess.getGridSafely(node) : null;
            if (g != null && !g.isEmpty()) {
                getOrAssignId(g);
                return Optional.of(g);
            }
        }
        return Optional.empty();
    }

    /**
     * 为指定网络构造不可变概要快照（节点数、活跃数、控制器或锚点坐标、所有者、维度集合、空闲功耗）。
     */
    public GridSummary summarize(int gridId, IGrid grid, @Nullable MinecraftServer server) {
        int nodeCount = 0;
        int activeCount = 0;
        double totalIdlePower = 0.0;
        boolean hasController = false;
        BlockPos anchorPos = null;
        ResourceLocation primaryDimension = null;

        Set<ResourceLocation> dimensions = new LinkedHashSet<>();
        Set<UUID> ownerUuidSet = new LinkedHashSet<>();

        for (IGridNode node : grid.getNodes()) {
            nodeCount++;
            if (node.isActive()) {
                activeCount++;
            }
            totalIdlePower += node.getIdlePowerUsage();

            ServerLevel level = node.getLevel();
            ResourceLocation dimId = level != null ? level.dimension().location() : null;
            if (dimId != null) {
                dimensions.add(dimId);
            }

            UUID ownerUuid = node.getOwningPlayerProfileId();
            if (ownerUuid != null) {
                ownerUuidSet.add(ownerUuid);
            }

            if (Ae2GridAccess.isController(node)) {
                if (!hasController) {
                    Optional<BlockPos> ctrlPos = Ae2GridAccess.getNodePosition(node);
                    if (ctrlPos.isPresent()) {
                        anchorPos = ctrlPos.get();
                        primaryDimension = dimId;
                        hasController = true;
                    }
                }
            } else if (anchorPos == null) {
                Optional<BlockPos> pos = Ae2GridAccess.getNodePosition(node);
                if (pos.isPresent()) {
                    anchorPos = pos.get();
                    primaryDimension = dimId;
                }
            }
        }

        if (anchorPos == null) {
            IGridNode pivot = grid.getPivot();
            if (pivot != null) {
                anchorPos = Ae2GridAccess.getNodePosition(pivot).orElse(null);
                ServerLevel pivotLevel = pivot.getLevel();
                if (pivotLevel != null) {
                    primaryDimension = pivotLevel.dimension().location();
                }
            }
        }

        List<UUID> ownerUuids = new ArrayList<>(ownerUuidSet);
        List<String> ownerNames = resolveOwnerNames(ownerUuids, server);

        return new GridSummary(
                gridId,
                nodeCount,
                activeCount,
                hasController,
                primaryDimension,
                anchorPos,
                dimensions,
                ownerUuids,
                ownerNames,
                totalIdlePower
        );
    }

    private static List<String> resolveOwnerNames(List<UUID> uuids, @Nullable MinecraftServer server) {
        if (uuids.isEmpty()) {
            return Collections.emptyList();
        }
        GameProfileCache profileCache = server != null ? server.getProfileCache() : null;
        List<String> names = new ArrayList<>(uuids.size());
        for (UUID uuid : uuids) {
            String resolved = null;
            if (server != null) {
                ServerPlayer online = server.getPlayerList().getPlayer(uuid);
                if (online != null) {
                    resolved = online.getGameProfile().getName();
                }
            }
            if (resolved == null && profileCache != null) {
                resolved = profileCache.get(uuid).map(p -> p.getName()).orElse(null);
            }
            names.add(resolved != null ? resolved : uuid.toString().substring(0, 8));
        }
        return names;
    }

    /**
     * 当前弱引用注册表中正在追踪的活跃网络数量（清理失效引用后统计）。
     */
    public int getTrackedGridCount() {
        purgeStale();
        return this.idToGrid.size();
    }

    /**
     * 服务端停止时清空全部缓存。
     */
    public void clearOnServerStop() {
        this.gridToId.clear();
        this.idToGrid.clear();
        while (this.refQueue.poll() != null) {
            // drain
        }
    }
}
