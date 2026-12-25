package com.ae2toolkit.module.pattern;

import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import com.ae2toolkit.Ae2Toolkit;
import com.ae2toolkit.config.Ae2ToolkitConfig;
import com.ae2toolkit.core.ae2access.Ae2PatternAccess;
import com.ae2toolkit.core.budget.TickBudget;
import com.ae2toolkit.network.PagedSnapshotCodec;
import com.ae2toolkit.network.PagedSnapshotPayload;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

/**
 * 服务端样板索引与依赖图异步查询协调器：
 * - 按 IGrid 弱引用缓存不可变 GridPatternSnapshot（不强引用 IGrid / IGridNode / BlockEntity / Level）；
 * - 支持轻量指纹 + TTL 自动失效、显式 invalidate/forceRefresh 以及基于 TickBudget 的分片增量扫描；
 * - 依赖图查询在有界守护线程池上仅读取不可变快照，完成后通过 server.execute 投递分页载荷给玩家。
 */
public final class PatternIndex {
    private static final long CACHE_TTL_MS = 15_000L;
    private static final int INCREMENTAL_NODES_PER_SLICE = 24;
    private static final int WORKER_THREADS = 2;
    private static final int WORKER_QUEUE_CAPACITY = 32;

    private static final PatternIndex INSTANCE = new PatternIndex();

    /**
     * 单个 ME 网络的不可变样板与审计快照。
     */
    public record GridPatternSnapshot(
            int gridId,
            long builtAtMillis,
            List<PatternEntrySnapshot> entries,
            Map<String, Long> networkStock,
            List<String> missingProducerKeys,
            List<List<String>> cycles
    ) {
        public GridPatternSnapshot {
            entries = entries == null ? List.of() : List.copyOf(entries);
            networkStock = networkStock == null ? Map.of() : Map.copyOf(networkStock);
            missingProducerKeys = missingProducerKeys == null ? List.of() : List.copyOf(missingProducerKeys);
            if (cycles == null || cycles.isEmpty()) {
                cycles = List.of();
            } else {
                List<List<String>> copy = new ArrayList<>(cycles.size());
                for (List<String> chain : cycles) {
                    copy.add(chain == null ? List.of() : List.copyOf(chain));
                }
                cycles = List.copyOf(copy);
            }
        }
    }

    private record CacheEntry(
            GridPatternSnapshot snapshot,
            String fingerprint,
            long cachedAtMillis
    ) {
    }

    private final Map<IGrid, CacheEntry> cache = Collections.synchronizedMap(new WeakHashMap<>());
    private final Set<Integer> activeIncrementalGridIds = ConcurrentHashMap.newKeySet();
    private final Set<Future<?>> pendingFutures = ConcurrentHashMap.newKeySet();
    private final AtomicLong serverGeneration = new AtomicLong(0L);
    private final ExecutorService workerPool;

    private PatternIndex() {
        AtomicInteger threadIdx = new AtomicInteger(1);
        ThreadFactory daemonFactory = runnable -> {
            Thread t = new Thread(runnable, "ae2toolkit-pattern-worker-" + threadIdx.getAndIncrement());
            t.setDaemon(true);
            return t;
        };
        this.workerPool = new ThreadPoolExecutor(
                WORKER_THREADS,
                WORKER_THREADS,
                30L,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(WORKER_QUEUE_CAPACITY),
                daemonFactory,
                new ThreadPoolExecutor.DiscardOldestPolicy()
        );
    }

    public static PatternIndex getInstance() {
        return INSTANCE;
    }

    /**
     * 在服务端主线程获取缓存或即时构建指定网络的不可变样板快照。
     * 若缓存未过 TTL 且网络轻量指纹未变化，则零解码开销直接返回。
     */
    public GridPatternSnapshot getOrScan(int gridId, @Nullable IGrid grid) {
        if (grid == null || grid.isEmpty()) {
            return new GridPatternSnapshot(gridId, System.currentTimeMillis(), List.of(), Map.of(), List.of(), List.of());
        }
        long now = System.currentTimeMillis();
        String fingerprint = Ae2PatternAccess.computeGridFingerprint(grid);
        CacheEntry cached = this.cache.get(grid);
        if (cached != null
                && (now - cached.cachedAtMillis()) < CACHE_TTL_MS
                && fingerprint.equals(cached.fingerprint())) {
            return cached.snapshot();
        }
        return scanAndCache(gridId, grid, fingerprint, now);
    }

    /**
     * 强制失效并立即在服务端主线程重新扫描网络样板（供刷新按钮与 T17 批量替换后调用）。
     */
    public GridPatternSnapshot forceRefresh(int gridId, @Nullable IGrid grid) {
        if (grid == null || grid.isEmpty()) {
            return new GridPatternSnapshot(gridId, System.currentTimeMillis(), List.of(), Map.of(), List.of(), List.of());
        }
        this.cache.remove(grid);
        long now = System.currentTimeMillis();
        String fingerprint = Ae2PatternAccess.computeGridFingerprint(grid);
        return scanAndCache(gridId, grid, fingerprint, now);
    }

    /**
     * 显式使指定网络的样板缓存失效。
     */
    public void invalidate(@Nullable IGrid grid) {
        if (grid != null) {
            this.cache.remove(grid);
        }
    }

    /**
     * 清空全部网络缓存。
     */
    public void invalidateAll() {
        this.cache.clear();
    }

    /**
     * 将网络样板扫描提交到 TickBudget 分片执行（跨多 tick 平摊主线程开销，绝不强引用 IGrid / IGridNode）。
     * 扫描完成后更新缓存并可选回调 onComplete（在服务端主线程调用）。
     */
    public void scheduleIncrementalScan(
            int gridId,
            @Nullable IGrid grid,
            @Nullable Consumer<GridPatternSnapshot> onComplete
    ) {
        if (grid == null || grid.isEmpty()) {
            if (onComplete != null) {
                onComplete.accept(new GridPatternSnapshot(gridId, System.currentTimeMillis(), List.of(), Map.of(), List.of(), List.of()));
            }
            return;
        }
        if (!this.activeIncrementalGridIds.add(gridId)) {
            return;
        }

        long gen = this.serverGeneration.get();
        WeakReference<IGrid> gridRef = new WeakReference<>(grid);
        List<WeakReference<IGridNode>> nodeRefs = new ArrayList<>();
        try {
            for (IGridNode node : grid.getNodes()) {
                nodeRefs.add(new WeakReference<>(node));
            }
        } catch (Throwable t) {
            this.activeIncrementalGridIds.remove(gridId);
            Ae2Toolkit.LOGGER.debug("[ae2toolkit] Failed to snapshot node list for incremental pattern scan", t);
            return;
        }

        Ae2PatternAccess.ScanDedupeContext dedupe = new Ae2PatternAccess.ScanDedupeContext(true);
        List<PatternEntrySnapshot> collected = new ArrayList<>();
        int[] cursor = new int[]{0};

        TickBudget.getInstance().submit(() -> {
            if (this.serverGeneration.get() != gen) {
                this.activeIncrementalGridIds.remove(gridId);
                return false;
            }
            IGrid liveGrid = gridRef.get();
            if (liveGrid == null || liveGrid.isEmpty()) {
                this.activeIncrementalGridIds.remove(gridId);
                return false;
            }

            int processed = 0;
            while (cursor[0] < nodeRefs.size() && processed < INCREMENTAL_NODES_PER_SLICE) {
                IGridNode node = nodeRefs.get(cursor[0]++).get();
                if (node != null) {
                    Ae2PatternAccess.scanNodePatterns(node, dedupe, collected);
                }
                processed++;
            }

            if (cursor[0] < nodeRefs.size()) {
                return true;
            }

            // 全部节点扫描完毕：排序、采集库存、更新缓存并回调
            collected.sort(PatternValidator.AUDIT_COMPARATOR);
            long now = System.currentTimeMillis();
            Map<String, Long> stock = Ae2PatternAccess.snapshotNetworkStock(liveGrid);
            String fingerprint = Ae2PatternAccess.computeGridFingerprint(liveGrid);
            GridPatternSnapshot snapshot = buildSnapshot(gridId, now, collected, stock);
            this.cache.put(liveGrid, new CacheEntry(snapshot, fingerprint, now));
            this.activeIncrementalGridIds.remove(gridId);

            if (onComplete != null) {
                onComplete.accept(snapshot);
            }
            return false;
        });
    }

    /**
     * 服务端主线程分页编码并将指定页的样板审计快照下发给玩家。
     * 若已有有效缓存则直接命中；若缓存已过期但尚存旧快照且网络规模较大，也可通过 forceRefresh 强制刷新。
     */
    public void sendPatternSnapshotsToPlayer(
            ServerPlayer player,
            int requestId,
            int gridId,
            IGrid grid,
            int page,
            @Nullable String filter
    ) {
        GridPatternSnapshot snapshot = getOrScan(gridId, grid);
        sendSnapshotEntriesPage(player, requestId, gridId, snapshot.entries(), page, filter);
    }

    /**
     * 强制刷新后立即下发最新一页样板快照（供手动刷新或批量替换完成后使用）。
     */
    public void refreshAndSendPatternSnapshotsToPlayer(
            ServerPlayer player,
            int requestId,
            int gridId,
            IGrid grid,
            int page,
            @Nullable String filter
    ) {
        GridPatternSnapshot snapshot = forceRefresh(gridId, grid);
        sendSnapshotEntriesPage(player, requestId, gridId, snapshot.entries(), page, filter);
    }

    private void sendSnapshotEntriesPage(
            ServerPlayer player,
            int requestId,
            int gridId,
            List<PatternEntrySnapshot> allEntries,
            int page,
            @Nullable String filter
    ) {
        List<PatternEntrySnapshot> filtered = PatternValidator.filterEntries(allEntries, filter);
        int pageSize = Ae2ToolkitConfig.getPageSize();
        List<PagedSnapshotPayload> pages = PagedSnapshotCodec.encodeAllPages(
                requestId,
                PatternSnapshotCodec.CHANNEL_PATTERN_ENTRIES,
                gridId,
                filtered,
                pageSize,
                PagedSnapshotPayload.SAFE_DATA_BYTES,
                PatternSnapshotCodec::encodeEntry
        );
        int targetPage = Math.max(0, Math.min(page, pages.size() - 1));
        PacketDistributor.sendToPlayer(player, pages.get(targetPage));
    }

    /**
     * 异步依赖图查询：
     * 1. 在服务端主线程获取不可变 GridPatternSnapshot（不向后台线程传递任何 IGrid/Level）；
     * 2. 在有界守护线程池构建 DependencyGraph 并计算上下游、缺失前置与循环依赖；
     * 3. 通过 server.execute 回到主线程，在校验会话代次与玩家在线后发送 CHANNEL_PATTERN_DEPENDENCY 载荷。
     */
    public void queryDependencyAsync(
            ServerPlayer player,
            int requestId,
            int gridId,
            IGrid grid,
            @Nullable String targetKey,
            int maxDepth,
            boolean includeAll
    ) {
        MinecraftServer server = player.getServer();
        if (server == null) {
            return;
        }
        GridPatternSnapshot snapshot = getOrScan(gridId, grid);
        UUID playerId = player.getUUID();
        long gen = this.serverGeneration.get();
        String safeTargetKey = targetKey == null ? "" : targetKey.trim();
        int safeDepth = maxDepth < 0 ? DependencyGraph.DEFAULT_MAX_DEPTH : maxDepth;

        this.pendingFutures.removeIf(Future::isDone);
        Future<?>[] holder = new Future<?>[1];
        Future<?> future = this.workerPool.submit(() -> {
            try {
                if (this.serverGeneration.get() != gen) {
                    return;
                }
                DependencyGraph graph = new DependencyGraph(snapshot.entries(), snapshot.networkStock());
                DependencyQueryResult result = graph.query(safeTargetKey, safeDepth, includeAll);
                if (this.serverGeneration.get() != gen) {
                    return;
                }
                List<PagedSnapshotPayload> pages = PagedSnapshotCodec.encodeAllPages(
                        requestId,
                        PatternSnapshotCodec.CHANNEL_PATTERN_DEPENDENCY,
                        gridId,
                        List.of(result),
                        1,
                        PagedSnapshotPayload.SAFE_DATA_BYTES,
                        PatternSnapshotCodec::encodeDependencyResult
                );
                PagedSnapshotPayload payload = pages.get(0);
                server.execute(() -> {
                    if (this.serverGeneration.get() != gen) {
                        return;
                    }
                    ServerPlayer online = server.getPlayerList().getPlayer(playerId);
                    if (online != null && !online.isRemoved()) {
                        PacketDistributor.sendToPlayer(online, payload);
                    }
                });
            } catch (Throwable t) {
                Ae2Toolkit.LOGGER.warn("[ae2toolkit] Async dependency query failed for grid #{} key='{}'", gridId, safeTargetKey, t);
            } finally {
                if (holder[0] != null) {
                    this.pendingFutures.remove(holder[0]);
                }
            }
        });
        holder[0] = future;
        if (!future.isDone()) {
            this.pendingFutures.add(future);
        }
    }

    /**
     * 停服时清理缓存、递增会话代次并取消所有尚未完成的后台异步查询任务。
     */
    public void clearOnServerStop() {
        this.serverGeneration.incrementAndGet();
        this.cache.clear();
        this.activeIncrementalGridIds.clear();
        for (Future<?> future : this.pendingFutures) {
            future.cancel(true);
        }
        this.pendingFutures.clear();
    }

    private GridPatternSnapshot scanAndCache(int gridId, IGrid grid, String fingerprint, long now) {
        List<PatternEntrySnapshot> entries = Ae2PatternAccess.scanGridPatterns(grid);
        Map<String, Long> stock = Ae2PatternAccess.snapshotNetworkStock(grid);
        GridPatternSnapshot snapshot = buildSnapshot(gridId, now, entries, stock);
        this.cache.put(grid, new CacheEntry(snapshot, fingerprint, now));
        return snapshot;
    }

    private static GridPatternSnapshot buildSnapshot(
            int gridId,
            long builtAtMillis,
            List<PatternEntrySnapshot> entries,
            Map<String, Long> stock
    ) {
        DependencyGraph graph = new DependencyGraph(entries, stock);
        List<MissingProducerEntry> missing = graph.findMissingProducers();
        List<String> missingKeys = new ArrayList<>(missing.size());
        for (MissingProducerEntry m : missing) {
            missingKeys.add(m.qualifiedKey());
        }
        List<List<String>> cycles = graph.findCycles();
        return new GridPatternSnapshot(gridId, builtAtMillis, entries, stock, missingKeys, cycles);
    }
}
