package com.ae2toolkit.module.builder;

import appeng.me.cluster.IAECluster;
import appeng.me.cluster.IAEMultiBlock;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

/**
 * 服务端多方块一键拆除识别器：
 * 1. 有控制器的多方块：右键控制器自动识别归属结构（优先调用原生集群/边界，再回退同模组多方块族连通 BFS）；
 * 2. 无控制器的多方块（如 AE2 合成 CPU / ME 控制器框架 / 量子环 / 环子量 / 高级AE 量子计算机 / 扩展AE 组装矩阵 / 神秘学五芒星阵等）：
 *    右键结构任意组成部分即可自动识别整个多方块集群；
 * 3. 从多方块构筑器放置页面触发时，直接按当前投影/蓝图坐标精确扫描已放置方块。
 * 严格排除普通地形方块，绝不误拆普通建筑或地形！
 */
public final class MultiblockDismantleScanner {
    private static final int MAX_SCAN_BLOCKS = 16_384;

    public record ScanResult(
            String structureName,
            String modName,
            String dimensionsText,
            BlockPos anchorPos,
            List<BlockPos> positions,
            Map<ResourceLocation, Integer> itemCounts
    ) {
    }

    private MultiblockDismantleScanner() {
    }

    /**
     * 按蓝图与投影坐标直接扫描世界中已放置的对应多方块方块（用于构筑器界面内的「一键拆除」按钮）。
     */
    @Nullable
    public static ScanResult scanBlueprintFootprint(
            ServerLevel level,
            MultiblockBlueprint bp,
            BlockPos origin,
            Rotation rotation
    ) {
        if (bp == null || origin == null) {
            return null;
        }
        List<MultiblockBlueprint.BlockEntry> rotated = bp.rotatedBlocks(rotation);
        List<BlockPos> matched = new ArrayList<>();
        Set<Block> allowedBlocks = new HashSet<>();
        for (MultiblockBlueprint.BlockEntry e : rotated) {
            allowedBlocks.add(e.state().getBlock());
        }

        for (MultiblockBlueprint.BlockEntry entry : rotated) {
            BlockPos wp = origin.offset(entry.relPos());
            if (!level.isLoaded(wp)) continue;
            BlockState existing = level.getBlockState(wp);
            if (existing.isAir()) continue;
            // 精确匹配目标方块，或属于同一蓝图合法多方块族（兼容成型后方块形态变化，如奥瑞科技/IE/闪电科技）
            if (existing.getBlock() == entry.state().getBlock()
                    || allowedBlocks.contains(existing.getBlock())
                    || sameMultiblockNamespaceAndFamily(existing.getBlock(), entry.state().getBlock())) {
                matched.add(wp.immutable());
                if (matched.size() >= MAX_DISMANTLE_POSITIONS_SAFE()) break;
            }
        }
        if (matched.isEmpty()) {
            return null;
        }
        return buildResult(level, bp.displayName(), bp.modName(), origin, matched);
    }

    /**
     * 判断玩家右键的方块是否属于某个多方块（有控制器优先，亦完整支持无控制器多方块），若是则扫描完整结构。
     */
    @Nullable
    public static ScanResult scanAtClickedBlock(ServerLevel level, BlockPos clickedPos) {
        if (!level.isLoaded(clickedPos)) {
            return null;
        }
        BlockState state = level.getBlockState(clickedPos);
        if (state.isAir()) {
            return null;
        }
        Block clickedBlock = state.getBlock();
        ResourceLocation blockId = BuiltInRegistries.BLOCK.getKey(clickedBlock);
        if (blockId == null || "minecraft".equals(blockId.getNamespace())) {
            return null; // 严禁对原版地形方块误触发拆除
        }

        // 1. 优先识别 AE2 / 高级AE / 扩展AE / 环子量 等标准 IAEMultiBlock 集群（无控制器多方块最精准！）
        BlockEntity be = level.getBlockEntity(clickedPos);
        if (be instanceof IAEMultiBlock<?> aeMb) {
            ScanResult aeRes = scanAeMultiBlockCluster(level, clickedPos, aeMb, blockId);
            if (aeRes != null) {
                return aeRes;
            }
        }

        // 2. 奥瑞科技（Oritech）多方块机器控制器或核心方块
        if ("oritech".equals(blockId.getNamespace())) {
            ScanResult oriRes = scanOritechMultiblock(level, clickedPos, state);
            if (oriRes != null) {
                return oriRes;
            }
        }

        // 3. 判定是否为已知多方块控制器或可识别的无控制器多方块部件
        boolean isController = isLikelyMultiblockController(blockId, state);
        boolean isControllerlessMember = !isController && isKnownControllerlessMultiblockBlock(blockId);
        if (!isController && !isControllerlessMember) {
            return null;
        }

        // 4. 在同模组/同多方块家族白名单内执行有界 BFS 连通扫描，自动收拢整个多方块（绝不蔓延到无关机器或地形）
        Set<Block> familyBlocks = resolveMultiblockFamilyBlocks(level, clickedBlock, blockId);
        if (familyBlocks.isEmpty()) {
            return null;
        }
        List<BlockPos> found = boundedFamilyBfs(level, clickedPos, familyBlocks);
        if (found.size() < 2 && !isController) {
            return null;
        }
        String modName = MultiblockCatalog.resolveModDisplayName(blockId.getNamespace());
        String structName = resolveStructureTitle(level, clickedBlock, blockId);
        return buildResult(level, structName, modName, clickedPos, found);
    }

    @Nullable
    private static ScanResult scanAeMultiBlockCluster(
            ServerLevel level,
            BlockPos clickedPos,
            IAEMultiBlock<?> aeMb,
            ResourceLocation blockId
    ) {
        try {
            IAECluster cluster = aeMb.getCluster();
            if (cluster != null) {
                BlockPos min = cluster.getBoundsMin();
                BlockPos max = cluster.getBoundsMax();
                if (min != null && max != null) {
                    long vol = (long) (max.getX() - min.getX() + 1)
                            * (max.getY() - min.getY() + 1)
                            * (max.getZ() - min.getZ() + 1);
                    if (vol >= 2 && vol <= MAX_SCAN_BLOCKS) {
                        List<BlockPos> positions = new ArrayList<>((int) vol);
                        for (BlockPos p : BlockPos.betweenClosed(min, max)) {
                            if (!level.isLoaded(p)) continue;
                            if (!level.getBlockState(p).isAir()) {
                                positions.add(p.immutable());
                            }
                        }
                        if (!positions.isEmpty()) {
                            String modName = MultiblockCatalog.resolveModDisplayName(blockId.getNamespace());
                            String title = inferAeClusterTitle(blockId, positions.size());
                            return buildResult(level, title, modName, clickedPos, positions);
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
            // fallback to BFS below
        }
        return null;
    }

    @Nullable
    private static ScanResult scanOritechMultiblock(ServerLevel level, BlockPos clickedPos, BlockState state) {
        try {
            Class<?> coreBlockCls = Class.forName("rearth.oritech.block.blocks.processing.MachineCoreBlock");
            BlockPos ctrlPos = clickedPos;
            if (coreBlockCls.isInstance(state.getBlock())) {
                Object p = coreBlockCls.getMethod("getControllerPos", net.minecraft.world.level.LevelAccessor.class, BlockPos.class)
                        .invoke(null, level, clickedPos);
                if (p instanceof BlockPos bp) {
                    ctrlPos = bp;
                }
            }
            BlockEntity ctrlBe = level.getBlockEntity(ctrlPos);
            Class<?> ctrlIface = Class.forName("rearth.oritech.util.MultiblockMachineController");
            if (ctrlBe != null && ctrlIface.isInstance(ctrlBe)) {
                List<BlockPos> found = new ArrayList<>();
                found.add(ctrlPos.immutable());
                Object connected = ctrlIface.getMethod("getConnectedCores").invoke(ctrlBe);
                if (connected instanceof Iterable<?> it) {
                    for (Object o : it) {
                        if (o instanceof BlockPos bp && level.isLoaded(bp) && !level.getBlockState(bp).isAir()) {
                            found.add(bp.immutable());
                        }
                    }
                }
                if (found.size() == 1) {
                    // 未成型状态下按奥瑞科技核心偏移扫描相邻核心方块
                    Set<Block> oriSet = new HashSet<>();
                    oriSet.add(level.getBlockState(ctrlPos).getBlock());
                    for (Block b : BuiltInRegistries.BLOCK) {
                        ResourceLocation rl = BuiltInRegistries.BLOCK.getKey(b);
                        if ("oritech".equals(rl.getNamespace()) && rl.getPath().startsWith("machine_core")) {
                            oriSet.add(b);
                        }
                    }
                    found = boundedFamilyBfs(level, ctrlPos, oriSet);
                }
                String name = level.getBlockState(ctrlPos).getBlock().getName().getString();
                return buildResult(level, name, MultiblockCatalog.resolveModDisplayName("oritech"), ctrlPos, found);
            }
        } catch (Throwable ignored) {
            // skip if oritech unavailable
        }
        return null;
    }

    public static boolean isLikelyMultiblockController(ResourceLocation blockId, BlockState state) {
        String ns = blockId.getNamespace();
        String path = blockId.getPath().toLowerCase(Locale.ROOT);
        if ("ae2".equals(ns)) {
            return false; // AE2 控制器走无控制器多方块框架识别（需至少 2 块）
        }
        if (path.contains("controller") || path.contains("keystone") || path.contains("projector")
                || path.contains("twin_star_hub") || path.contains("singularity_hub")
                || path.contains("quantum_core") || path.contains("matrix_controller")) {
            return true;
        }
        // 带有 formed / assembled 状态属性的多方块主机
        for (var prop : state.getProperties()) {
            String pn = prop.getName().toLowerCase(Locale.ROOT);
            if ((pn.equals("formed") || pn.equals("assembled"))
                    && (path.contains("reactor") || path.contains("matrix") || path.contains("supercomputer")
                    || path.contains("factory") || path.contains("tower") || path.contains("turbine")
                    || path.contains("boiler") || path.contains("evaporation") || path.contains("fusion"))) {
                return true;
            }
        }
        return false;
    }

    public static boolean isKnownControllerlessMultiblockBlock(ResourceLocation blockId) {
        String ns = blockId.getNamespace();
        String path = blockId.getPath().toLowerCase(Locale.ROOT);
        if ("ae2".equals(ns)) {
            return path.contains("crafting_") || path.equals("controller")
                    || path.equals("quantum_ring") || path.equals("quantum_link")
                    || path.equals("spatial_pylon");
        }
        if ("megacells".equals(ns) || "bigger_ae2".equals(ns)) {
            return path.contains("crafting_");
        }
        if ("advanced_ae".equals(ns)) {
            return path.startsWith("quantum_") || path.equals("data_entangler");
        }
        if ("extendedae".equals(ns) || "extendedae_plus".equals(ns)) {
            return path.contains("assembler_matrix");
        }
        if ("occultism".equals(ns)) {
            return path.contains("chalk_glyph") || path.contains("golden_sacrificial_bowl");
        }
        if ("mekanism".equals(ns) || "mekanismgenerators".equals(ns)) {
            return path.contains("dynamic_") || path.contains("boiler_") || path.contains("induction_")
                    || path.contains("thermal_evaporation") || path.contains("fission_") || path.contains("turbine_");
        }
        if ("bigreactors".equals(ns) || "pneumaticcraft".equals(ns)) {
            return path.contains("reactor") || path.contains("pressure_chamber");
        }
        return false;
    }

    private static Set<Block> resolveMultiblockFamilyBlocks(ServerLevel level, Block clickedBlock, ResourceLocation blockId) {
        Set<Block> allowed = new HashSet<>();
        allowed.add(clickedBlock);

        // 1. 优先从蓝图目录里查找所有包含 clickedBlock 的蓝图，收集其全部组成方块作为精确白名单！
        List<MultiblockBlueprint> catalog = MultiblockCatalog.getAll(level, level.getServer().getResourceManager());
        for (MultiblockBlueprint bp : catalog) {
            boolean contains = false;
            for (MultiblockBlueprint.BlockEntry e : bp.blocks()) {
                if (e.state().getBlock() == clickedBlock) {
                    contains = true;
                    break;
                }
            }
            if (contains) {
                for (MultiblockBlueprint.BlockEntry e : bp.blocks()) {
                    allowed.add(e.state().getBlock());
                    // 同时纳入该多方块允许替换的同类合法方块（如不同等级存储单元/样板仓/约束框架等）
                    allowed.addAll(MultiblockBlockPalette.getAllowedReplacements(bp, e.state().getBlock()));
                }
            }
        }

        // 2. 补充同家族核心方块（如 AE2 CPU 混装 MEGA/BiggerAE2、闪电科技超算/矩阵任意组件）
        String ns = blockId.getNamespace();
        String path = blockId.getPath().toLowerCase(Locale.ROOT);
        if (path.contains("crafting_") && ("ae2".equals(ns) || "megacells".equals(ns) || "bigger_ae2".equals(ns))) {
            for (Block b : BuiltInRegistries.BLOCK) {
                ResourceLocation rl = BuiltInRegistries.BLOCK.getKey(b);
                if (("ae2".equals(rl.getNamespace()) || "megacells".equals(rl.getNamespace()) || "bigger_ae2".equals(rl.getNamespace()))
                        && rl.getPath().contains("crafting_")) {
                    allowed.add(b);
                }
            }
        } else if ("ae2".equals(ns) && (path.equals("quantum_ring") || path.equals("quantum_link"))) {
            for (Block b : BuiltInRegistries.BLOCK) {
                ResourceLocation rl = BuiltInRegistries.BLOCK.getKey(b);
                if ("ae2".equals(rl.getNamespace()) && (rl.getPath().equals("quantum_ring") || rl.getPath().equals("quantum_link"))) {
                    allowed.add(b);
                }
            }
        } else if ("ae2lt".equals(ns)) {
            boolean isTianshu = path.contains("tianshu") || path.contains("supercomput") || path.contains("cooling") || path.contains("closed_loop");
            boolean isMatrix = path.contains("matter_warping_matrix");
            for (Block b : BuiltInRegistries.BLOCK) {
                ResourceLocation rl = BuiltInRegistries.BLOCK.getKey(b);
                if (!"ae2lt".equals(rl.getNamespace())) continue;
                String p = rl.getPath();
                if (isTianshu && (p.contains("tianshu") || p.contains("supercomput") || p.contains("cooling") || p.contains("closed_loop"))) {
                    allowed.add(b);
                } else if (isMatrix && p.contains("matter_warping_matrix")) {
                    allowed.add(b);
                }
            }
        } else if ("advanced_ae".equals(ns) && (path.startsWith("quantum_") || path.equals("data_entangler"))) {
            for (Block b : BuiltInRegistries.BLOCK) {
                ResourceLocation rl = BuiltInRegistries.BLOCK.getKey(b);
                if ("advanced_ae".equals(rl.getNamespace())
                        && (rl.getPath().startsWith("quantum_") || rl.getPath().equals("data_entangler"))
                        && !rl.getPath().contains("alloy") && !rl.getPath().contains("crafter") && !rl.getPath().contains("infusion")) {
                    allowed.add(b);
                }
            }
        } else if ("extendedae".equals(ns) && path.contains("assembler_matrix")) {
            for (Block b : BuiltInRegistries.BLOCK) {
                ResourceLocation rl = BuiltInRegistries.BLOCK.getKey(b);
                if ("extendedae".equals(rl.getNamespace()) && rl.getPath().contains("assembler_matrix")) {
                    allowed.add(b);
                }
            }
        }

        return allowed;
    }

    private static List<BlockPos> boundedFamilyBfs(ServerLevel level, BlockPos start, Set<Block> familyBlocks) {
        List<BlockPos> result = new ArrayList<>();
        Set<BlockPos> visited = new HashSet<>();
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        BlockPos startImm = start.immutable();
        visited.add(startImm);
        queue.add(startImm);

        while (!queue.isEmpty() && result.size() < MAX_SCAN_BLOCKS) {
            BlockPos cur = queue.poll();
            if (!level.isLoaded(cur)) continue;
            BlockState st = level.getBlockState(cur);
            if (!familyBlocks.contains(st.getBlock())) continue;
            result.add(cur);

            for (Direction dir : Direction.values()) {
                BlockPos next = cur.relative(dir);
                if (visited.contains(next)) continue;
                if (next.distSqr(startImm) > 96.0 * 96.0) continue;
                visited.add(next);
                if (level.isLoaded(next) && familyBlocks.contains(level.getBlockState(next).getBlock())) {
                    queue.add(next);
                }
            }
        }
        return result;
    }

    private static boolean sameMultiblockNamespaceAndFamily(Block a, Block b) {
        ResourceLocation ra = BuiltInRegistries.BLOCK.getKey(a);
        ResourceLocation rb = BuiltInRegistries.BLOCK.getKey(b);
        return ra.getNamespace().equals(rb.getNamespace()) && !"minecraft".equals(ra.getNamespace());
    }

    private static String inferAeClusterTitle(ResourceLocation blockId, int count) {
        String ns = blockId.getNamespace();
        String path = blockId.getPath();
        if ("advanced_ae".equals(ns)) return "量子计算机";
        if ("extendedae".equals(ns) || "extendedae_plus".equals(ns)) return "组装矩阵";
        if ("ae2".equals(ns) && (path.equals("quantum_ring") || path.equals("quantum_link"))) return "量子网络桥 / 环子量";
        if (path.contains("crafting_")) return "ME 合成 CPU";
        return BuiltInRegistries.BLOCK.get(blockId).getName().getString() + " (" + count + "块)";
    }

    private static String resolveStructureTitle(ServerLevel level, Block clickedBlock, ResourceLocation blockId) {
        List<MultiblockBlueprint> catalog = MultiblockCatalog.getAll(level, level.getServer().getResourceManager());
        for (MultiblockBlueprint bp : catalog) {
            if (bp.icon() != null && !bp.icon().isEmpty() && bp.icon().getItem() == clickedBlock.asItem()) {
                return bp.displayName();
            }
        }
        if ("ae2".equals(blockId.getNamespace()) && "controller".equals(blockId.getPath())) {
            return "ME 控制器框架";
        }
        return clickedBlock.getName().getString();
    }

    private static ScanResult buildResult(
            ServerLevel level,
            String structureName,
            String modName,
            BlockPos anchor,
            List<BlockPos> positions
    ) {
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        Map<ResourceLocation, Integer> counts = new LinkedHashMap<>();

        for (BlockPos p : positions) {
            if (p.getX() < minX) minX = p.getX();
            if (p.getY() < minY) minY = p.getY();
            if (p.getZ() < minZ) minZ = p.getZ();
            if (p.getX() > maxX) maxX = p.getX();
            if (p.getY() > maxY) maxY = p.getY();
            if (p.getZ() > maxZ) maxZ = p.getZ();

            Block block = level.getBlockState(p).getBlock();
            Item item = block.asItem();
            if (item != Items.AIR) {
                ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(item);
                counts.merge(itemId, 1, Integer::sum);
            }
        }

        List<Map.Entry<ResourceLocation, Integer>> sorted = new ArrayList<>(counts.entrySet());
        sorted.sort(Comparator.comparingInt((Map.Entry<ResourceLocation, Integer> e) -> e.getValue()).reversed());
        Map<ResourceLocation, Integer> ordered = new LinkedHashMap<>();
        for (Map.Entry<ResourceLocation, Integer> e : sorted) {
            ordered.put(e.getKey(), e.getValue());
        }

        String dim = (maxX - minX + 1) + "×" + (maxY - minY + 1) + "×" + (maxZ - minZ + 1);
        return new ScanResult(structureName, modName, dim, anchor.immutable(), List.copyOf(positions), Map.copyOf(ordered));
    }

    private static int MAX_DISMANTLE_POSITIONS_SAFE() {
        return Math.min(MAX_SCAN_BLOCKS, com.ae2toolkit.network.DismantleActionPayload.MAX_DISMANTLE_POSITIONS);
    }
}
