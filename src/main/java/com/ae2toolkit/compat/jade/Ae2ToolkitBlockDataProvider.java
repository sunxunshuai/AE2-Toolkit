package com.ae2toolkit.compat.jade;

import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.IInWorldGridNodeHost;
import appeng.api.parts.IPart;
import appeng.api.parts.IPartHost;
import appeng.api.parts.SelectedPart;
import appeng.parts.p2p.P2PTunnelPart;
import com.ae2toolkit.core.ae2access.Ae2GridAccess;
import com.ae2toolkit.core.ae2access.Ae2P2PAccess;
import com.ae2toolkit.core.ae2access.Ae2TickAccess;
import com.ae2toolkit.core.perm.Permissions;
import com.ae2toolkit.module.health.BlockEntityProfiler;
import com.ae2toolkit.module.health.IoCounters;
import com.ae2toolkit.module.health.LagLevel;
import com.ae2toolkit.module.health.MixinHookStatus;
import com.ae2toolkit.module.health.NodeMetrics;
import com.ae2toolkit.module.health.OscillationAnalyzer;
import com.ae2toolkit.module.health.TickCollector;
import com.ae2toolkit.module.multiblock.MultiblockInspector;
import com.ae2toolkit.module.p2p.P2PNameStore;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import org.jetbrains.annotations.Nullable;
import snownee.jade.api.BlockAccessor;
import snownee.jade.api.IServerDataProvider;

/**
 * Jade 服务端数据提供者：
 * - 适配所有方块实体机器（AE2 网络设备、非 AE2 模组机器、多方块结构组件与主控）；
 * - 结合 AE2 TickManager + 通用 BlockEntityProfiler 输出直观的卡顿等级（不卡/轻微/较卡/很卡/非常卡）、
 *   耗时均值、峰值、占 tick 百分比、待机耗电、IO 速率、震荡分与多方块整体性能；
 * - 对 AE2 网络私有信息严格遵循 Permissions.canView(player, grid) 鉴权。
 */
public final class Ae2ToolkitBlockDataProvider implements IServerDataProvider<BlockAccessor> {
    public static final Ae2ToolkitBlockDataProvider INSTANCE = new Ae2ToolkitBlockDataProvider();

    static final String KEY_HAS_DATA = "ae2toolkit_has_data";
    static final String KEY_IS_AE2 = "ae2toolkit_is_ae2";
    static final String KEY_HAS_TICK = "ae2toolkit_has_tick";
    static final String KEY_PASSIVE = "ae2toolkit_passive";
    static final String KEY_AVG_US = "ae2toolkit_avg_us";
    static final String KEY_MAX_US = "ae2toolkit_max_us";
    static final String KEY_OSC = "ae2toolkit_osc";
    static final String KEY_IO_PER_SEC = "ae2toolkit_io";
    static final String KEY_IDLE_POWER = "ae2toolkit_idle_power";
    static final String KEY_NODE_ACTIVE = "ae2toolkit_node_active";
    static final String KEY_LAG_LEVEL = "ae2toolkit_lag_level";
    static final String KEY_P2P_NAME = "ae2toolkit_p2p_name";
    static final String KEY_P2P_FREQ = "ae2toolkit_p2p_freq";

    // 多方块聚合字段
    static final String KEY_HAS_MB = "ae2toolkit_has_mb";
    static final String KEY_MB_NAME = "ae2toolkit_mb_name";
    static final String KEY_MB_FORMED = "ae2toolkit_mb_formed";
    static final String KEY_MB_EXTRA = "ae2toolkit_mb_extra";
    static final String KEY_MB_AVG_US = "ae2toolkit_mb_avg_us";
    static final String KEY_MB_LAG_LEVEL = "ae2toolkit_mb_lag";

    private Ae2ToolkitBlockDataProvider() {
    }

    @Override
    public ResourceLocation getUid() {
        return Ae2ToolkitJadePlugin.UID;
    }

    @Override
    public void appendServerData(CompoundTag data, BlockAccessor accessor) {
        if (!(accessor.getPlayer() instanceof ServerPlayer serverPlayer)) {
            return;
        }
        BlockEntity be = accessor.getBlockEntity();
        if (be == null) {
            return;
        }

        long nowSecond = System.currentTimeMillis() / 1000L;
        boolean isAe2Host = (be instanceof IInWorldGridNodeHost) || (be instanceof IPartHost);

        boolean hasTick = false;
        double avgUs = 0.0;
        double maxUs = 0.0;
        double osc = 0.0;
        double ioPerSec = 0.0;
        double idlePower = 0.0;
        boolean nodeActive = true;
        boolean isAe2 = false;
        IGridNode resolvedNode = null;

        if (isAe2Host) {
            ResolvedTarget target = resolveHoveredNode(be, accessor);
            if (target != null && target.node() != null) {
                IGridNode node = target.node();
                IGrid grid = Ae2GridAccess.getGridSafely(node);
                if (grid != null && !grid.isEmpty()) {
                    if (!Permissions.canView(serverPlayer, grid)) {
                        return;
                    }
                    isAe2 = true;
                    resolvedNode = node;
                    nodeActive = node.isActive();
                    idlePower = node.getIdlePowerUsage();

                    boolean ae2Monitor = Ae2TickAccess.isAe2TickMonitoringEnabled();
                    NodeMetrics metrics = IoCounters.getMetricsIfPresent(node);
                    if (metrics == null) {
                        TickCollector.getInstance().sampleSingleNode(grid, node, nowSecond, ae2Monitor);
                        metrics = IoCounters.getMetricsIfPresent(node);
                    }
                    if (metrics != null) {
                        boolean l2Timer = MixinHookStatus.isTickTimerAvailable() && IoCounters.isEnabled();
                        boolean ioHooks = MixinHookStatus.isAnyIoHookAvailable() && IoCounters.isEnabled();
                        NodeMetrics.WindowSummary summary = metrics.summarize(
                                nowSecond,
                                NodeMetrics.WINDOW_SECONDS,
                                ae2Monitor,
                                l2Timer,
                                ioHooks
                        );
                        if (summary.tickSource().isExact()) {
                            hasTick = true;
                            avgUs = summary.avgTickMicros();
                            maxUs = summary.maxTickMicros();
                        }
                        osc = OscillationAnalyzer.computeScore(summary);
                        if (summary.ioSource().isExact()) {
                            ioPerSec = summary.ioPerSecond();
                        }
                    }

                    if (target.part() instanceof P2PTunnelPart<?> tunnel) {
                        writeP2PData(data, be, tunnel);
                    }
                }
            }
        }

        // 若不是 IGridTickable（或属于非 AE2 机器），从通用 BlockEntityProfiler 补全真实 tick 耗时
        NodeMetrics.WindowSummary beSummary = BlockEntityProfiler.summarizeIfTracked(be, nowSecond);
        if (beSummary != null) {
            if (!hasTick) {
                hasTick = true;
                avgUs = beSummary.avgTickMicros();
                maxUs = beSummary.maxTickMicros();
            } else {
                // 同时存在 AE2 节点 tick 与 BE tick 时取较大者，避免低估真实卡顿
                avgUs = Math.max(avgUs, beSummary.avgTickMicros());
                maxUs = Math.max(maxUs, beSummary.maxTickMicros());
            }
        }

        // 多方块识别（支持 AE2 合成 CPU / 组装矩阵 / 量子计算机 / ECO / Mekanism / IE / ExtremeReactors / Oritech 等）
        Optional<MultiblockInspector.MultiblockInfo> mbOpt = MultiblockInspector.inspect(be, resolvedNode, nowSecond);
        if (mbOpt.isPresent()) {
            MultiblockInspector.MultiblockInfo mb = mbOpt.get();
            LagLevel mbLag = LagLevel.evaluateGroup(mb.totalAvgTickMicros(), mb.maxTickMicros(), osc);
            data.putBoolean(KEY_HAS_MB, true);
            data.putString(KEY_MB_NAME, mb.displayName());
            data.putBoolean(KEY_MB_FORMED, mb.formed());
            data.putString(KEY_MB_EXTRA, mb.extraSummary());
            data.putDouble(KEY_MB_AVG_US, mb.totalAvgTickMicros());
            data.putInt(KEY_MB_LAG_LEVEL, mbLag.ordinal());
            // 若当前查看的是多方块外壳/被动方块且自身没有 tick，则用多方块整体耗时反映性能状态
            if (!hasTick && mb.totalAvgTickMicros() > 0.0) {
                avgUs = mb.totalAvgTickMicros();
                maxUs = mb.maxTickMicros();
            }
        }

        // 纯装饰性无 tick 非 AE2 方块实体（如告示牌、头颅、展示框、旗帜等）不需要额外噪音，仅对有 tick / AE2 / 多方块 / 能力机器显示
        boolean isPassiveMachine = isAe2 || mbOpt.isPresent();
        if (!hasTick && !isPassiveMachine) {
            return;
        }

        LagLevel lagLevel = hasTick
                ? LagLevel.evaluate(avgUs, maxUs, osc)
                : (mbOpt.isPresent()
                        ? LagLevel.evaluateGroup(mbOpt.get().totalAvgTickMicros(), mbOpt.get().maxTickMicros(), osc)
                        : LagLevel.evaluate(0.0, 0.0, osc));

        data.putBoolean(KEY_HAS_DATA, true);
        data.putBoolean(KEY_IS_AE2, isAe2);
        data.putBoolean(KEY_HAS_TICK, hasTick);
        data.putBoolean(KEY_PASSIVE, !hasTick);
        data.putDouble(KEY_AVG_US, avgUs);
        data.putDouble(KEY_MAX_US, maxUs);
        data.putDouble(KEY_OSC, osc);
        data.putDouble(KEY_IO_PER_SEC, ioPerSec);
        data.putDouble(KEY_IDLE_POWER, idlePower);
        data.putBoolean(KEY_NODE_ACTIVE, nodeActive);
        data.putInt(KEY_LAG_LEVEL, lagLevel.ordinal());
    }

    private record ResolvedTarget(IGridNode node, @Nullable IPart part) {
    }

    @Nullable
    private static ResolvedTarget resolveHoveredNode(BlockEntity be, BlockAccessor accessor) {
        IPart hoveredPart = null;
        IGridNode node = null;

        if (be instanceof IPartHost partHost) {
            BlockHitResult hit = accessor.getHitResult();
            if (hit != null && hit.getLocation() != null) {
                SelectedPart selected = partHost.selectPartWorld(hit.getLocation());
                if (selected != null && selected.part != null) {
                    hoveredPart = selected.part;
                    node = selected.part.getGridNode();
                }
            }
        }

        if (node == null && be instanceof IInWorldGridNodeHost host) {
            node = host.getGridNode(accessor.getSide());
            if (node == null) {
                node = host.getGridNode(null);
            }
        }

        return node != null ? new ResolvedTarget(node, hoveredPart) : null;
    }

    private static void writeP2PData(CompoundTag data, BlockEntity be, P2PTunnelPart<?> tunnel) {
        short freq = tunnel.getFrequency();
        if (freq != 0) {
            data.putString(KEY_P2P_FREQ, String.format(Locale.ROOT, "%04X", freq & 0xFFFF));
        }

        String customName = Ae2P2PAccess.getNativeCustomName(tunnel);
        if ((customName == null || customName.isBlank())
                && be.getLevel() instanceof ServerLevel serverLevel
                && serverLevel.getServer() != null) {
            customName = P2PNameStore.get(serverLevel.getServer())
                    .getName(serverLevel.dimension().location(), be.getBlockPos(), tunnel.getSide())
                    .orElse("");
        }
        if (customName != null && !customName.isBlank()) {
            data.putString(KEY_P2P_NAME, customName);
        }
    }
}
