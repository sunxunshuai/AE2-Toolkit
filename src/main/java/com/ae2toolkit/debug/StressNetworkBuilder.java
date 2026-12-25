package com.ae2toolkit.debug;

import appeng.api.ids.AEComponents;
import appeng.api.parts.PartHelper;
import appeng.api.util.AEColor;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEParts;
import appeng.parts.p2p.ItemP2PTunnelPart;
import appeng.util.SettingsFrom;
import com.ae2toolkit.Ae2Toolkit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.neoforged.fml.loading.FMLEnvironment;

/**
 * 仅限开发环境使用的 ME 压测网络生成器与清理器（供 /ae2toolkit stress 命令调用）。
 * 严禁强引用 Level / BlockEntity / IGrid / IGridNode，仅按 ResourceKey&lt;Level&gt; + BlockPos 边界记录已放置区域。
 */
public final class StressNetworkBuilder {
    public static final int MIN_NODES = 8;
    public static final int MAX_NODES = 1000;

    private static final int ROW_COLS = 8;
    private static final int CORE_NODES = 5;
    private static final int MAX_TRACKED_REGIONS_PER_DIM = 16;
    private static final short P2P_BASE_FREQUENCY = 0x1000;

    /**
     * 生成结果摘要（纯不可变值对象）。
     */
    public record BuildResult(
            int blocksPlaced,
            int targetNodes,
            BlockPos origin,
            BlockPos maxCorner
    ) {
    }

    /**
     * 清理结果摘要（纯不可变值对象）。
     */
    public record ClearResult(
            int regionsCleared,
            int blocksCleared
    ) {
    }

    private record PlacedRegion(BlockPos minCorner, BlockPos maxCorner) {
    }

    private static final Map<ResourceKey<Level>, List<PlacedRegion>> PLACED_REGIONS = new ConcurrentHashMap<>();

    private StressNetworkBuilder() {
    }

    /**
     * 判断当前是否处于允许使用压测生成器的非生产环境。
     */
    public static boolean isAvailable() {
        return !FMLEnvironment.production;
    }

    /**
     * 将目标节点数裁剪到安全范围 [8, 1000]。
     */
    public static int clampNodeCount(int requestedNodes) {
        return Math.max(MIN_NODES, Math.min(MAX_NODES, requestedNodes));
    }

    /**
     * 在玩家身旁（origin = player.blockPosition().offset(2, 0, 2)）构建连通压测 ME 网络。
     */
    public static BuildResult buildForPlayer(ServerPlayer player, int requestedNodes) {
        return build(player.serverLevel(), player.blockPosition().offset(2, 0, 2), requestedNodes);
    }

    /**
     * 在指定服务端世界的 origin 处铺设石质平台并构建连通 AE2 压测网络。
     * 包含：创造能源元件、2 个 ME 控制器、致密线缆主干、玻璃线缆支路、ME 接口、样板供应器、
     * 面向原版箱子的存储总线（触发 storage_bus_heavy）以及配对的物品 P2P 隧道。
     *
     * @throws IllegalStateException 若在生产环境（FMLEnvironment.production == true）调用
     */
    public static BuildResult build(ServerLevel level, BlockPos origin, int requestedNodes) {
        if (FMLEnvironment.production) {
            throw new IllegalStateException("StressNetworkBuilder is disabled in production environments");
        }

        int targetNodes = clampNodeCount(requestedNodes);
        BlockPos base = origin.immutable();
        int ox = base.getX();
        int oy = base.getY();
        int oz = base.getZ();

        // 估算所需行数（每行 2 格致密主干 + 最多 ROW_COLS 列 × 2 节点 = 18 节点）
        int remainingAfterCore = Math.max(0, targetNodes - CORE_NODES);
        int estimatedRows = Math.max(1, (remainingAfterCore + 15) / 16);
        int platformMaxX = ox + Math.max(4, 1 + ROW_COLS);
        int platformMaxZ = oz + 1 + Math.max(0, estimatedRows - 1) * 2;
        int minY = oy - 1;
        int maxY = oy + 1;

        int blocksPlaced = 0;

        // 1. 先清理工作空间并铺设平整石质平台（y = oy - 1）
        for (int z = oz; z <= platformMaxZ; z++) {
            for (int x = ox; x <= platformMaxX; x++) {
                clearBlockQuietly(level, new BlockPos(x, oy, z));
                clearBlockQuietly(level, new BlockPos(x, oy + 1, z));
                level.setBlock(new BlockPos(x, minY, z), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
                blocksPlaced++;
            }
        }

        int actualMaxX = ox + 4;
        int actualMaxZ = oz;
        int nodesPlaced = 0;

        // 2. 放置核心节点（共 5 个节点，相互紧邻连通）
        level.setBlockAndUpdate(new BlockPos(ox, oy, oz), AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
        blocksPlaced++;
        nodesPlaced++;

        level.setBlockAndUpdate(new BlockPos(ox + 1, oy, oz), AEBlocks.CONTROLLER.block().defaultBlockState());
        blocksPlaced++;
        nodesPlaced++;

        level.setBlockAndUpdate(new BlockPos(ox + 2, oy, oz), AEBlocks.CONTROLLER.block().defaultBlockState());
        blocksPlaced++;
        nodesPlaced++;

        level.setBlockAndUpdate(new BlockPos(ox + 3, oy, oz), AEBlocks.INTERFACE.block().defaultBlockState());
        blocksPlaced++;
        nodesPlaced++;

        level.setBlockAndUpdate(new BlockPos(ox + 4, oy, oz), AEBlocks.PATTERN_PROVIDER.block().defaultBlockState());
        blocksPlaced++;
        nodesPlaced++;

        // 3. 沿 +Z 构建致密线缆主干，并向 +X 分叉玻璃线缆支路与多样化设备节点
        int row = 0;
        int p2pPairIndex = 0;
        short pendingP2PFreq = 0;

        while (nodesPlaced < targetNodes) {
            int rowZ = oz + 1 + row * 2;
            if (rowZ > platformMaxZ) {
                // 扩展平台以容纳超出预估的行
                for (int ez = platformMaxZ + 1; ez <= rowZ; ez++) {
                    for (int ex = ox; ex <= platformMaxX; ex++) {
                        clearBlockQuietly(level, new BlockPos(ex, oy, ez));
                        clearBlockQuietly(level, new BlockPos(ex, oy + 1, ez));
                        level.setBlock(new BlockPos(ex, minY, ez), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
                        blocksPlaced++;
                    }
                }
                platformMaxZ = rowZ;
            }

            // 若 row > 0，先在 (ox + 1, oy, rowZ - 1) 放致密主干桥接上一行
            if (row > 0) {
                BlockPos bridgePos = new BlockPos(ox + 1, oy, rowZ - 1);
                PartHelper.setPart(level, bridgePos, null, null, AEParts.SMART_DENSE_CABLE.item(AEColor.TRANSPARENT));
                blocksPlaced++;
                nodesPlaced++;
                actualMaxZ = Math.max(actualMaxZ, rowZ - 1);
                if (nodesPlaced >= targetNodes) {
                    break;
                }
            }

            // 本行致密主干节点 (ox + 1, oy, rowZ)
            BlockPos spinePos = new BlockPos(ox + 1, oy, rowZ);
            PartHelper.setPart(level, spinePos, null, null, AEParts.SMART_DENSE_CABLE.item(AEColor.TRANSPARENT));
            blocksPlaced++;
            nodesPlaced++;
            actualMaxZ = Math.max(actualMaxZ, rowZ);

            // 沿 +X 放置至多 ROW_COLS 列玻璃线缆 + 附属设备（每支路最多 8 个耗频道设备，不超玻璃线缆上限）
            for (int col = 0; col < ROW_COLS && nodesPlaced < targetNodes; col++) {
                int x = ox + 2 + col;
                BlockPos cablePos = new BlockPos(x, oy, rowZ);
                PartHelper.setPart(level, cablePos, null, null, AEParts.GLASS_CABLE.item(AEColor.TRANSPARENT));
                blocksPlaced++;
                nodesPlaced++;
                actualMaxX = Math.max(actualMaxX, x);

                if (nodesPlaced >= targetNodes) {
                    break;
                }

                BlockPos abovePos = cablePos.above();
                int kind = col % 4;
                if (kind == 0) {
                    // 存储总线（朝上）+ 原版箱子（放入铁锭触发真实外部容器扫描）
                    PartHelper.setPart(level, cablePos, Direction.UP, null, AEParts.STORAGE_BUS.asItem());
                    nodesPlaced++;
                    level.setBlockAndUpdate(abovePos, Blocks.CHEST.defaultBlockState());
                    blocksPlaced++;
                    if (level.getBlockEntity(abovePos) instanceof ChestBlockEntity chest) {
                        chest.setItem(0, new ItemStack(Items.IRON_INGOT, 64));
                    }
                } else if (kind == 1) {
                    // ME 接口方块
                    level.setBlockAndUpdate(abovePos, AEBlocks.INTERFACE.block().defaultBlockState());
                    blocksPlaced++;
                    nodesPlaced++;
                } else if (kind == 2) {
                    // 样板供应器方块
                    level.setBlockAndUpdate(abovePos, AEBlocks.PATTERN_PROVIDER.block().defaultBlockState());
                    blocksPlaced++;
                    nodesPlaced++;
                } else {
                    // 成对配对的物品 P2P 隧道（朝上挂在线缆上）
                    ItemP2PTunnelPart tunnel = PartHelper.setPart(
                            level, cablePos, Direction.UP, null, AEParts.ITEM_P2P_TUNNEL.asItem()
                    );
                    nodesPlaced++;
                    if (tunnel != null) {
                        if (pendingP2PFreq == 0) {
                            short freq = (short) (P2P_BASE_FREQUENCY + (++p2pPairIndex));
                            tunnel.setFrequency(freq);
                            pendingP2PFreq = freq;
                        } else {
                            DataComponentMap freqData = DataComponentMap.builder()
                                    .set(AEComponents.EXPORTED_P2P_FREQUENCY, pendingP2PFreq)
                                    .build();
                            tunnel.importSettings(SettingsFrom.MEMORY_CARD, freqData, null);
                            pendingP2PFreq = 0;
                        }
                    }
                }
            }

            row++;
        }

        BlockPos minCorner = new BlockPos(ox, minY, oz);
        BlockPos maxCorner = new BlockPos(Math.max(actualMaxX, platformMaxX), maxY, Math.max(actualMaxZ, platformMaxZ));
        recordRegion(level.dimension(), new PlacedRegion(minCorner, maxCorner));

        Ae2Toolkit.LOGGER.info(
                "[ae2toolkit] Stress network built in {} from {} to {} (targetNodes={}, placedNodes={}, blocks={})",
                level.dimension().location(),
                minCorner.toShortString(),
                maxCorner.toShortString(),
                targetNodes,
                nodesPlaced,
                blocksPlaced
        );

        return new BuildResult(blocksPlaced, targetNodes, base, maxCorner);
    }

    /**
     * 清理指定维度内由压测生成器记录的全部方块区域（静默清空容器并还原为空气）。
     *
     * @throws IllegalStateException 若在生产环境调用
     */
    public static ClearResult clear(ServerLevel level) {
        if (FMLEnvironment.production) {
            throw new IllegalStateException("StressNetworkBuilder is disabled in production environments");
        }
        List<PlacedRegion> regions = PLACED_REGIONS.remove(level.dimension());
        if (regions == null || regions.isEmpty()) {
            return new ClearResult(0, 0);
        }

        int blocksCleared = 0;
        for (PlacedRegion region : regions) {
            BlockPos min = region.minCorner();
            BlockPos max = region.maxCorner();
            // 从高到低清理，避免方块掉落或多余邻接更新
            for (int y = max.getY(); y >= min.getY(); y--) {
                for (int z = min.getZ(); z <= max.getZ(); z++) {
                    for (int x = min.getX(); x <= max.getX(); x++) {
                        BlockPos pos = new BlockPos(x, y, z);
                        if (level.isLoaded(pos) && !level.isEmptyBlock(pos)) {
                            clearBlockQuietly(level, pos);
                            blocksCleared++;
                        }
                    }
                }
            }
        }

        Ae2Toolkit.LOGGER.info(
                "[ae2toolkit] Cleared {} stress network region(s) ({} blocks) in {}",
                regions.size(),
                blocksCleared,
                level.dimension().location()
        );
        return new ClearResult(regions.size(), blocksCleared);
    }

    /**
     * 返回当前已记录待清理的压测区域总数（用于调试/自检）。
     */
    public static int getTrackedRegionCount() {
        int total = 0;
        for (List<PlacedRegion> list : PLACED_REGIONS.values()) {
            total += list.size();
        }
        return total;
    }

    /**
     * 服务端停止时清空已记录的压测区域坐标（不残留跨存档坐标）。
     */
    public static void clearOnServerStop() {
        PLACED_REGIONS.clear();
    }

    private static void recordRegion(ResourceKey<Level> dimension, PlacedRegion region) {
        PLACED_REGIONS.compute(dimension, (k, existing) -> {
            List<PlacedRegion> list = existing != null ? new ArrayList<>(existing) : new ArrayList<>();
            while (list.size() >= MAX_TRACKED_REGIONS_PER_DIM) {
                list.remove(0);
            }
            list.add(region);
            return list;
        });
    }

    private static void clearBlockQuietly(ServerLevel level, BlockPos pos) {
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof Container container) {
            container.clearContent();
        }
        if (be != null) {
            level.removeBlockEntity(pos);
        }
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_NEIGHBORS);
    }
}
