package com.ae2toolkit.module.health;

import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import com.ae2toolkit.config.Ae2ToolkitConfig;
import com.ae2toolkit.core.ae2access.Ae2TickAccess;
import com.ae2toolkit.core.budget.TickBudget;
import com.ae2toolkit.core.grid.GridRegistry;
import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BooleanSupplier;

/**
 * 挂接于 TickBudget 的分片 Tick/震荡采集器。
 * 没有任何订阅者与报告任务时自动降为最低频采样（间隔 × 4）；
 * 每步最多扫描 NODES_PER_SLICE 个节点，绝不强引用 IGrid / IGridNode。
 */
public final class TickCollector {
    private static final String PERIODIC_ID = "ae2toolkit:tick_collector";
    private static final int NODES_PER_SLICE = 64;
    private static final TickCollector INSTANCE = new TickCollector();

    private record WeakNodeRef(WeakReference<IGrid> gridRef, WeakReference<IGridNode> nodeRef) {
    }

    private final Deque<WeakNodeRef> pendingNodes = new ArrayDeque<>();
    private long activeScanSecond = 0L;
    private boolean activeAe2Monitor = false;
    private volatile BooleanSupplier highDemandSupplier = () -> false;

    private TickCollector() {
    }

    public static TickCollector getInstance() {
        return INSTANCE;
    }

    /**
     * 注入“当前是否存在活跃 UI 订阅或报告任务”的判定，用于自适应采样频率。
     */
    public void setHighDemandSupplier(BooleanSupplier supplier) {
        this.highDemandSupplier = supplier != null ? supplier : () -> false;
    }

    /**
     * 注册到 TickBudget 周期调度。
     */
    public void registerOnBudget(TickBudget budget) {
        budget.registerPeriodic(
                PERIODIC_ID,
                this::computeNextIntervalTicks,
                this::runSliceStep
        );
    }

    private int computeNextIntervalTicks() {
        int base = Math.max(1, Ae2ToolkitConfig.getSampleIntervalTicks());
        if (this.highDemandSupplier.getAsBoolean()) {
            return base;
        }
        // 无订阅者且无报告任务时降至最低频（至少 80 tick = 4 秒）
        return Math.max(80, base * 4);
    }

    /**
     * TickBudget 单步分片回调：首次准备本轮所有弱引用节点列表，后续每步处理至多 NODES_PER_SLICE 个节点。
     */
    private boolean runSliceStep() {
        if (this.pendingNodes.isEmpty()) {
            List<Map.Entry<Integer, IGrid>> liveGrids = GridRegistry.getInstance().getAllLiveGrids();
            if (liveGrids.isEmpty()) {
                return false;
            }
            this.activeScanSecond = System.currentTimeMillis() / 1000L;
            this.activeAe2Monitor = Ae2TickAccess.isAe2TickMonitoringEnabled();

            for (Map.Entry<Integer, IGrid> entry : liveGrids) {
                IGrid grid = entry.getValue();
                WeakReference<IGrid> gridRef = new WeakReference<>(grid);
                for (IGridNode node : grid.getNodes()) {
                    this.pendingNodes.addLast(new WeakNodeRef(gridRef, new WeakReference<>(node)));
                }
            }
            if (this.pendingNodes.isEmpty()) {
                return false;
            }
        }

        int processed = 0;
        while (processed < NODES_PER_SLICE && !this.pendingNodes.isEmpty()) {
            WeakNodeRef ref = this.pendingNodes.pollFirst();
            IGrid grid = ref.gridRef().get();
            IGridNode node = ref.nodeRef().get();
            if (grid == null || grid.isEmpty() || node == null) {
                continue;
            }
            sampleSingleNode(grid, node, this.activeScanSecond, this.activeAe2Monitor);
            processed++;
        }

        return !this.pendingNodes.isEmpty();
    }

    /**
     * 对单个节点采集 TickTracker 状态与 AE2 tickmonitor 增量。
     */
    public void sampleSingleNode(IGrid grid, IGridNode node, long nowSecond, boolean ae2MonitorEnabled) {
        Optional<Ae2TickAccess.NodeTickInfo> infoOpt = Ae2TickAccess.readNodeTickInfo(grid, node);
        if (infoOpt.isEmpty()) {
            return;
        }
        Ae2TickAccess.NodeTickInfo info = infoOpt.get();
        NodeMetrics metrics = IoCounters.getOrCreateMetrics(node);
        metrics.recordRateSample(nowSecond, info.currentRate(), info.sleeping());

        if (ae2MonitorEnabled && info.ae2SampleCount() > 0L) {
            metrics.recordAe2MonitorCumulative(
                    nowSecond,
                    info.ae2SampleCount(),
                    info.ae2SumNanos(),
                    info.ae2MaxNanos()
            );
        }
    }

    public int getPendingSliceCount() {
        return this.pendingNodes.size();
    }

    public void clearOnServerStop() {
        this.pendingNodes.clear();
    }
}
