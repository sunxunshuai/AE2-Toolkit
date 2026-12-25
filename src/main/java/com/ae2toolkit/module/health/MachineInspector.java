package com.ae2toolkit.module.health;

import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.IInWorldGridNodeHost;
import appeng.api.parts.IPart;
import appeng.api.parts.IPartHost;
import appeng.api.parts.SelectedPart;
import appeng.parts.p2p.P2PTunnelPart;
import com.ae2toolkit.api.Ae2ToolkitApi;
import com.ae2toolkit.core.ae2access.Ae2GridAccess;
import com.ae2toolkit.core.ae2access.Ae2P2PAccess;
import com.ae2toolkit.core.ae2access.Ae2TickAccess;
import com.ae2toolkit.core.grid.GridRegistry;
import com.ae2toolkit.core.perm.Permissions;
import com.ae2toolkit.module.builder.MultiblockCatalog;
import com.ae2toolkit.module.multiblock.MultiblockInspector;
import com.ae2toolkit.module.p2p.P2PNameStore;
import com.ae2toolkit.network.HighlightPayload;
import com.ae2toolkit.network.MachineDetailPayload;
import com.ae2toolkit.network.Ae2ToolkitNetwork;
import com.ae2toolkit.network.RequestMachineDetailPayload;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

/**
 * 服务端单机详情诊断器：
 * 当玩家使用 ME 诊断仪右键单独机器时，采集该机器的性能、卡顿等级、AE2 网络属性、
 * 多方块整体状态与能量/物品/流体能力，并下发 MachineDetailPayload。
 */
public final class MachineInspector {
    private MachineInspector() {
    }

    public static void registerNetworkHandler() {
        Ae2ToolkitNetwork.setServerMachineDetailHandler(MachineInspector::handleRequest);
    }

    private static void handleRequest(ServerPlayer player, RequestMachineDetailPayload req) {
        MinecraftServer server = player.getServer();
        if (server == null) {
            return;
        }
        ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION, req.dimension()));
        if (level == null || !level.isLoaded(req.pos())) {
            return;
        }
        // 非 OP 仅允许查询同维度 128 格内的机器详情
        if (!Permissions.canViewAll(player)) {
            if (!player.serverLevel().dimension().equals(level.dimension())
                    || player.blockPosition().distSqr(req.pos()) > 128.0 * 128.0) {
                return;
            }
        }

        if (req.locateOnly()) {
            BlockState state = level.getBlockState(req.pos());
            String label = state.getBlock().getName().getString();
            HighlightPayload.Target target = new HighlightPayload.Target(
                    req.dimension(),
                    req.pos().immutable(),
                    req.side(),
                    0xFFFFFFFF,
                    label
            );
            PacketDistributor.sendToPlayer(player, HighlightPayload.setTargets(List.of(target), HighlightPayload.DEFAULT_DURATION_SECONDS));
            return;
        }

        MachineDetailPayload detail = inspect(player, level, req.pos(), req.side(), null);
        if (detail != null) {
            PacketDistributor.sendToPlayer(player, detail);
        }
    }

    @Nullable
    public static MachineDetailPayload inspect(
            ServerPlayer player,
            ServerLevel level,
            BlockPos pos,
            @Nullable Direction clickedSide,
            @Nullable Vec3 hitLocation
    ) {
        if (!level.isLoaded(pos)) {
            return null;
        }
        BlockState state = level.getBlockState(pos);
        Block block = state.getBlock();
        ResourceLocation blockId = BuiltInRegistries.BLOCK.getKey(block);
        BlockEntity be = level.getBlockEntity(pos);

        Item item = block.asItem();
        String displayName = block.getName().getString();
        Direction resolvedSide = clickedSide;

        long nowSecond = System.currentTimeMillis() / 1000L;
        boolean hasTick = false;
        double avgUs = 0.0;
        double maxUs = 0.0;
        double tps = 0.0;

        boolean isAe2 = false;
        int gridId = -1;
        boolean nodeActive = true;
        double idlePower = 0.0;
        double ioPerSec = 0.0;
        double osc = 0.0;
        String p2pInfo = "";
        IGridNode resolvedNode = null;

        if (be != null && (be instanceof IInWorldGridNodeHost || be instanceof IPartHost)) {
            IPart part = null;
            if (be instanceof IPartHost partHost) {
                if (hitLocation != null) {
                    SelectedPart sel = partHost.selectPartWorld(hitLocation);
                    if (sel != null && sel.part != null) {
                        part = sel.part;
                        resolvedNode = sel.part.getGridNode();
                        resolvedSide = sel.side;
                    }
                } else if (clickedSide != null) {
                    IPart sidePart = partHost.getPart(clickedSide);
                    if (sidePart != null) {
                        part = sidePart;
                        resolvedNode = sidePart.getGridNode();
                    }
                }
            }
            if (resolvedNode == null && be instanceof IInWorldGridNodeHost host) {
                resolvedNode = clickedSide != null ? host.getGridNode(clickedSide) : null;
                if (resolvedNode == null) {
                    resolvedNode = host.getGridNode(null);
                }
            }

            if (part != null) {
                Item partItem = part.getPartItem().asItem();
                if (partItem != Items.AIR) {
                    item = partItem;
                    displayName = partItem.getDescription().getString();
                }
            }

            if (resolvedNode != null) {
                IGrid grid = Ae2GridAccess.getGridSafely(resolvedNode);
                if (grid != null && !grid.isEmpty() && Permissions.canView(player, grid)) {
                    isAe2 = true;
                    gridId = GridRegistry.getInstance().getOrAssignId(grid);
                    nodeActive = resolvedNode.isActive();
                    idlePower = resolvedNode.getIdlePowerUsage();

                    Optional<net.minecraft.network.chat.Component> customName = Ae2GridAccess.getNodeCustomName(resolvedNode);
                    if (customName.isPresent() && !customName.get().getString().isBlank()) {
                        displayName = customName.get().getString();
                    }

                    boolean ae2Monitor = Ae2TickAccess.isAe2TickMonitoringEnabled();
                    NodeMetrics metrics = IoCounters.getMetricsIfPresent(resolvedNode);
                    if (metrics == null) {
                        TickCollector.getInstance().sampleSingleNode(grid, resolvedNode, nowSecond, ae2Monitor);
                        metrics = IoCounters.getMetricsIfPresent(resolvedNode);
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
                            tps = summary.ticksPerSecond();
                        } else if (summary.ticksPerSecond() > 0.0) {
                            tps = summary.ticksPerSecond();
                        }
                        osc = OscillationAnalyzer.computeScore(summary);
                        if (summary.ioSource().isExact()) {
                            ioPerSec = summary.ioPerSecond();
                        }
                    }

                    if (part instanceof P2PTunnelPart<?> tunnel) {
                        p2pInfo = formatP2P(level, pos, tunnel);
                    }
                }
            }
        }

        // 通用 BlockEntity 耗时补全
        if (be != null) {
            NodeMetrics.WindowSummary beSummary = BlockEntityProfiler.summarizeIfTracked(be, nowSecond);
            if (beSummary != null) {
                if (!hasTick) {
                    hasTick = true;
                    avgUs = beSummary.avgTickMicros();
                    maxUs = beSummary.maxTickMicros();
                    tps = beSummary.ticksPerSecond();
                } else {
                    avgUs = Math.max(avgUs, beSummary.avgTickMicros());
                    maxUs = Math.max(maxUs, beSummary.maxTickMicros());
                    tps = Math.max(tps, beSummary.ticksPerSecond());
                }
            }
        }

        // 多方块识别
        boolean hasMb = false;
        String mbName = "";
        boolean mbFormed = false;
        String mbExtra = "";
        double mbAvgUs = 0.0;
        int mbLagOrd = LagLevel.NOT_LAGGING.ordinal();

        Optional<MultiblockInspector.MultiblockInfo> mbOpt = MultiblockInspector.inspect(be, resolvedNode, nowSecond);
        if (mbOpt.isPresent()) {
            MultiblockInspector.MultiblockInfo mb = mbOpt.get();
            hasMb = true;
            mbName = mb.displayName();
            mbFormed = mb.formed();
            mbExtra = mb.extraSummary();
            mbAvgUs = mb.totalAvgTickMicros();
            mbLagOrd = LagLevel.evaluateGroup(mb.totalAvgTickMicros(), mb.maxTickMicros(), osc).ordinal();
            if (!hasTick && mb.totalAvgTickMicros() > 0.0) {
                avgUs = mb.totalAvgTickMicros();
                maxUs = mb.maxTickMicros();
            }
        }

        // 能量 / 物品 / 流体能力读取
        boolean hasEnergy = false;
        long energyStored = 0L;
        long energyCapacity = 0L;
        IEnergyStorage energyCap = findEnergyCapability(level, pos, clickedSide);
        if (energyCap != null && energyCap.getMaxEnergyStored() > 0) {
            hasEnergy = true;
            energyStored = energyCap.getEnergyStored();
            energyCapacity = energyCap.getMaxEnergyStored();
        }

        boolean hasItems = false;
        int slotsUsed = 0;
        int slotsTotal = 0;
        IItemHandler itemCap = findItemCapability(level, pos, clickedSide);
        if (itemCap != null && itemCap.getSlots() > 0) {
            hasItems = true;
            slotsTotal = itemCap.getSlots();
            int checkLimit = Math.min(slotsTotal, 256);
            for (int i = 0; i < checkLimit; i++) {
                if (!itemCap.getStackInSlot(i).isEmpty()) {
                    slotsUsed++;
                }
            }
        }

        boolean hasFluid = false;
        long fluidStored = 0L;
        long fluidCapacity = 0L;
        String fluidName = "";
        IFluidHandler fluidCap = findFluidCapability(level, pos, clickedSide);
        if (fluidCap != null && fluidCap.getTanks() > 0) {
            long totalCap = 0L;
            long totalAmt = 0L;
            String firstFluid = "";
            int tankLimit = Math.min(fluidCap.getTanks(), 16);
            for (int i = 0; i < tankLimit; i++) {
                totalCap += fluidCap.getTankCapacity(i);
                FluidStack fs = fluidCap.getFluidInTank(i);
                if (!fs.isEmpty()) {
                    totalAmt += fs.getAmount();
                    if (firstFluid.isEmpty()) {
                        firstFluid = fs.getHoverName().getString();
                    }
                }
            }
            if (totalCap > 0L) {
                hasFluid = true;
                fluidStored = totalAmt;
                fluidCapacity = totalCap;
                fluidName = firstFluid;
            }
        }

        LagLevel lagLevel = hasTick
                ? LagLevel.evaluate(avgUs, maxUs, osc)
                : (hasMb ? LagLevel.byOrdinal(mbLagOrd) : LagLevel.evaluate(0.0, 0.0, osc));

        String modId = blockId.getNamespace();
        String modName = MultiblockCatalog.resolveModDisplayName(modId);

        List<String> extraLines = new ArrayList<>();
        if (be != null) {
            extraLines.add("BE: " + be.getClass().getSimpleName());
        }
        int redstone = level.getBestNeighborSignal(pos);
        if (redstone > 0) {
            extraLines.add("红石信号: " + redstone + "/15");
        }

        // 读取多方块组成与完整 NBT（已按同构方块折叠汇总）
        List<MachineDetailPayload.DetailSection> nbtSections = new ArrayList<>(
                MultiblockInspector.buildNbtSections(level, pos, be, mbOpt.orElse(null)));

        // 调用第三方模组通过 Ae2ToolkitApi 注册的单机/多方块诊断详情扩展贡献器
        for (Ae2ToolkitApi.MachineDetailContributor contributor : Ae2ToolkitApi.getDetailContributors()) {
            try {
                contributor.contribute(level, pos, be, mbOpt.orElse(null), extraLines, nbtSections);
            } catch (Throwable ignored) {
                // ignore broken third-party contributor
            }
        }

        ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(item);
        return new MachineDetailPayload(
                blockId,
                itemId,
                modName,
                displayName,
                level.dimension().location(),
                pos.immutable(),
                resolvedSide,
                hasTick,
                !hasTick,
                avgUs,
                maxUs,
                tps,
                lagLevel.ordinal(),
                isAe2,
                gridId,
                nodeActive,
                idlePower,
                ioPerSec,
                osc,
                p2pInfo,
                hasMb,
                mbName,
                mbFormed,
                mbExtra,
                mbAvgUs,
                mbLagOrd,
                hasEnergy,
                energyStored,
                energyCapacity,
                hasItems,
                slotsUsed,
                slotsTotal,
                hasFluid,
                fluidStored,
                fluidCapacity,
                fluidName,
                List.copyOf(extraLines),
                nbtSections
        );
    }

    @Nullable
    private static IEnergyStorage findEnergyCapability(ServerLevel level, BlockPos pos, @Nullable Direction preferred) {
        try {
            IEnergyStorage cap = level.getCapability(Capabilities.EnergyStorage.BLOCK, pos, null);
            if (cap != null) return cap;
            if (preferred != null) {
                cap = level.getCapability(Capabilities.EnergyStorage.BLOCK, pos, preferred);
                if (cap != null) return cap;
            }
            for (Direction dir : Direction.values()) {
                cap = level.getCapability(Capabilities.EnergyStorage.BLOCK, pos, dir);
                if (cap != null) return cap;
            }
        } catch (Throwable ignored) {
            // ignore broken mod caps
        }
        return null;
    }

    @Nullable
    private static IItemHandler findItemCapability(ServerLevel level, BlockPos pos, @Nullable Direction preferred) {
        try {
            IItemHandler cap = level.getCapability(Capabilities.ItemHandler.BLOCK, pos, null);
            if (cap != null) return cap;
            if (preferred != null) {
                cap = level.getCapability(Capabilities.ItemHandler.BLOCK, pos, preferred);
                if (cap != null) return cap;
            }
            for (Direction dir : Direction.values()) {
                cap = level.getCapability(Capabilities.ItemHandler.BLOCK, pos, dir);
                if (cap != null) return cap;
            }
        } catch (Throwable ignored) {
            // ignore
        }
        return null;
    }

    @Nullable
    private static IFluidHandler findFluidCapability(ServerLevel level, BlockPos pos, @Nullable Direction preferred) {
        try {
            IFluidHandler cap = level.getCapability(Capabilities.FluidHandler.BLOCK, pos, null);
            if (cap != null) return cap;
            if (preferred != null) {
                cap = level.getCapability(Capabilities.FluidHandler.BLOCK, pos, preferred);
                if (cap != null) return cap;
            }
            for (Direction dir : Direction.values()) {
                cap = level.getCapability(Capabilities.FluidHandler.BLOCK, pos, dir);
                if (cap != null) return cap;
            }
        } catch (Throwable ignored) {
            // ignore
        }
        return null;
    }

    private static String formatP2P(ServerLevel level, BlockPos pos, P2PTunnelPart<?> tunnel) {
        short freq = tunnel.getFrequency();
        String freqHex = freq != 0 ? String.format(Locale.ROOT, "%04X", freq & 0xFFFF) : "";
        String customName = Ae2P2PAccess.getNativeCustomName(tunnel);
        if ((customName == null || customName.isBlank()) && level.getServer() != null) {
            customName = P2PNameStore.get(level.getServer())
                    .getName(level.dimension().location(), pos, tunnel.getSide())
                    .orElse("");
        }
        if (customName != null && !customName.isBlank() && !freqHex.isBlank()) {
            return customName + " [" + freqHex + "]";
        }
        if (customName != null && !customName.isBlank()) {
            return customName;
        }
        return freqHex.isBlank() ? "" : ("频率 " + freqHex);
    }
}
