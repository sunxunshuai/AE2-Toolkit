package com.ae2toolkit.module.multiblock;

import appeng.api.networking.IGridNode;
import appeng.blockentity.crafting.CraftingBlockEntity;
import appeng.blockentity.networking.ControllerBlockEntity;
import appeng.blockentity.qnb.QuantumBridgeBlockEntity;
import appeng.me.cluster.IAECluster;
import appeng.me.cluster.implementations.CraftingCPUCluster;
import appeng.me.cluster.implementations.QuantumCluster;
import com.ae2toolkit.api.Ae2ToolkitApi;
import com.ae2toolkit.module.health.BlockEntityProfiler;
import com.ae2toolkit.module.health.IoCounters;
import com.ae2toolkit.module.health.NodeMetrics;
import com.ae2toolkit.network.MachineDetailPayload;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.ByteArrayTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jetbrains.annotations.Nullable;

/**
 * 通用运行时多方块结构识别器：
 * - 零硬依赖，通过原生 AE2 API + 安全反射识别整合包内主流多方块机器；
 * - 支持：AE2 合成 CPU / 控制器阵列 / 量子环、ExtendedAE 组装矩阵、AdvancedAE 量子计算机、
 *   NeoEcoAE 集群、Mekanism 多方块、ExtremeReactors/ZeroCore2、沉浸工程、Oritech、UFO、AE2LT、戴森立方等；
 * - 用于网络体检中的多方块聚合、Jade 多方块整体性能展示与诊断仪单机详情。
 */
public final class MultiblockInspector {

    private MultiblockInspector() {
    }

    /**
     * 已识别的多方块结构摘要（纯不可变值对象）。
     */
    public record MultiblockInfo(
            String groupKey,
            String modId,
            String displayName,
            boolean formed,
            BlockPos controllerPos,
            int sizeX,
            int sizeY,
            int sizeZ,
            int memberCount,
            double totalAvgTickMicros,
            double maxTickMicros,
            String extraSummary
    ) {
        public String dimensionsText() {
            if (sizeX > 0 && sizeY > 0 && sizeZ > 0) {
                return sizeX + "×" + sizeY + "×" + sizeZ;
            }
            return memberCount > 0 ? memberCount + " 块" : "";
        }
    }

    /**
     * 尝试识别给定 BlockEntity（及可选 IGridNode）所属的多方块结构。
     */
    public static Optional<MultiblockInfo> inspect(@Nullable BlockEntity be, @Nullable IGridNode node, long nowSecond) {
        if (be == null) {
            return Optional.empty();
        }
        Level level = be.getLevel();
        if (level == null) {
            return Optional.empty();
        }
        String className = be.getClass().getName();
        ResourceLocation blockId = BuiltInRegistries.BLOCK.getKey(be.getBlockState().getBlock());
        String modId = blockId.getNamespace();

        // 0. 第三方模组通过 Ae2ToolkitApi 注册的自定义多方块诊断器（最高优先级）
        for (Ae2ToolkitApi.MultiblockDiagnosticProvider provider : Ae2ToolkitApi.getDiagnosticProviders()) {
            try {
                Optional<MultiblockInfo> custom = provider.inspect(be, nowSecond);
                if (custom != null && custom.isPresent()) {
                    return custom;
                }
            } catch (Throwable ignored) {
                // ignore broken third-party provider
            }
        }

        // 1. 原生 AE2 多方块：合成 CPU / 量子环 / 控制器阵列
        Optional<MultiblockInfo> ae2 = inspectAe2Native(be, nowSecond);
        if (ae2.isPresent()) {
            return ae2;
        }

        // 1.5 ExtendedAE Plus 终极超级组装矩阵 (SuperAssemblerMatrixBlockEntity -> eap$getSuperMatrixCluster)
        if (className.contains("extendedae_plus") && className.contains("SuperAssemblerMatrix")) {
            Optional<MultiblockInfo> eap = inspectExtendedAePlusSuperMatrix(be, nowSecond);
            if (eap.isPresent()) {
                return eap;
            }
        }

        // 2. ExtendedAE 组装矩阵 (TileAssemblerMatrixBase)
        if (className.contains("extendedae") && className.contains("AssemblerMatrix")) {
            Optional<MultiblockInfo> ext = inspectClusterReflection(
                    be, "extendedae", "组装矩阵", "mb:extendedae_matrix:", nowSecond
            );
            if (ext.isPresent()) {
                return ext;
            }
        }

        // 3. AdvancedAE 量子计算机 (QuantumComputerBaseEntity / QuantumComputerCluster)
        if (className.contains("advanced_ae") && className.contains("Quantum")) {
            Optional<MultiblockInfo> adv = inspectClusterReflection(
                    be, "advanced_ae", "量子计算机", "mb:advanced_ae_qc:", nowSecond
            );
            if (adv.isPresent()) {
                return adv;
            }
        }

        // 4. NeoEcoAE 集群 (ECOStorage / ECOCrafting / ECOComputation)
        if (className.contains("neoecoae")) {
            Optional<MultiblockInfo> eco = inspectNeoEco(be, nowSecond);
            if (eco.isPresent()) {
                return eco;
            }
        }

        // 5. Mekanism 多方块 (TileEntityMultiblock)
        if (className.contains("mekanism")) {
            Optional<MultiblockInfo> mek = inspectMekanism(be, modId, nowSecond);
            if (mek.isPresent()) {
                return mek;
            }
        }

        // 6. ZeroCore2 / Extreme Reactors 多方块
        if (className.contains("zerocore") || className.contains("extremereactors") || className.contains("bigreactors")) {
            Optional<MultiblockInfo> zc = inspectZeroCore(be, modId, nowSecond);
            if (zc.isPresent()) {
                return zc;
            }
        }

        // 7. 沉浸工程 Immersive Engineering 多方块
        if (className.contains("immersiveengineering")) {
            Optional<MultiblockInfo> ie = inspectImmersiveEngineering(be, nowSecond);
            if (ie.isPresent()) {
                return ie;
            }
        }

        // 8. Oritech 多方块
        if (className.contains("oritech")) {
            Optional<MultiblockInfo> ori = inspectOritech(be, nowSecond);
            if (ori.isPresent()) {
                return ori;
            }
        }

        // 8.5 万象构序 (molecularmanipulator) 物质构筑井 / 构序阵列 / 万物演算核心 / 视界奇点
        if ("molecularmanipulator".equals(modId) || className.contains("molecularmanipulator")) {
            Optional<MultiblockInfo> omni = inspectOmniSequence(be, nowSecond);
            if (omni.isPresent()) {
                return omni;
            }
        }

        // 8.6 整合包主流框架多方块诊断（MMR / Modern Industrialization / MBD2 / CustomMachinery）
        if (className.contains("mmreborn") || className.contains("modern_industrialization")
                || className.contains("mbd2") || className.contains("custommachinery")) {
            Optional<MultiblockInfo> packMb = inspectPackFrameworkMultiblock(be, modId, nowSecond);
            if (packMb.isPresent()) {
                return packMb;
            }
        }

        // 9. UFO / AE2LT / DysonCubeProject / 通用多方块控制器反射兜底
        Optional<MultiblockInfo> generic = inspectGenericReflection(be, modId, nowSecond);
        if (generic.isPresent()) {
            return generic;
        }

        return Optional.empty();
    }

    private static Optional<MultiblockInfo> inspectAe2Native(BlockEntity be, long nowSecond) {
        if (be instanceof CraftingBlockEntity craftingBe) {
            CraftingCPUCluster cluster = craftingBe.getCluster();
            if (cluster != null) {
                BlockPos min = cluster.getBoundsMin();
                BlockPos max = cluster.getBoundsMax();
                int sx = max.getX() - min.getX() + 1;
                int sy = max.getY() - min.getY() + 1;
                int sz = max.getZ() - min.getZ() + 1;
                int count = sx * sy * sz;
                double[] timing = sumAeClusterTiming(cluster, nowSecond);
                String extra = "存储 " + formatBytes(cluster.getAvailableStorage()) + " · 并行 " + cluster.getCoProcessors();
                String name = cluster.getName() != null && !cluster.getName().getString().isBlank()
                        ? "合成 CPU (" + cluster.getName().getString() + ")"
                        : "ME 合成 CPU";
                return Optional.of(new MultiblockInfo(
                        "mb:ae2_cpu:" + posKey(min),
                        "ae2",
                        name,
                        true,
                        min.immutable(),
                        sx, sy, sz,
                        count,
                        timing[0], timing[1],
                        extra
                ));
            }
        }

        if (be instanceof QuantumBridgeBlockEntity qbe) {
            QuantumCluster cluster = qbe.getCluster();
            if (cluster != null) {
                BlockPos min = cluster.getBoundsMin();
                BlockPos max = cluster.getBoundsMax();
                int sx = max.getX() - min.getX() + 1;
                int sy = max.getY() - min.getY() + 1;
                int sz = max.getZ() - min.getZ() + 1;
                double[] timing = sumAeClusterTiming(cluster, nowSecond);
                return Optional.of(new MultiblockInfo(
                        "mb:ae2_qnb:" + posKey(min),
                        "ae2",
                        "ME 量子网络桥",
                        true,
                        min.immutable(),
                        sx, sy, sz,
                        9,
                        timing[0], timing[1],
                        "量子环已成型"
                ));
            }
        }

        if (be instanceof ControllerBlockEntity) {
            // 将相连的 ME 控制器聚合为同一个控制器阵列
            Level level = be.getLevel();
            if (level != null) {
                BlockPos anchor = findConnectedAnchor(level, be.getBlockPos(), ControllerBlockEntity.class, 64);
                int[] bounds = measureConnectedBounds(level, be.getBlockPos(), ControllerBlockEntity.class, 256);
                if (bounds[3] > 1) {
                    NodeMetrics.WindowSummary s = BlockEntityProfiler.summarizeIfTracked(be, nowSecond);
                    double avg = s != null ? s.avgTickMicros() : 0.0;
                    double max = s != null ? s.maxTickMicros() : 0.0;
                    return Optional.of(new MultiblockInfo(
                            "mb:ae2_controller:" + posKey(anchor),
                            "ae2",
                            "ME 控制器阵列",
                            true,
                            anchor,
                            bounds[0], bounds[1], bounds[2],
                            bounds[3],
                            avg, max,
                            "控制器方块 ×" + bounds[3]
                    ));
                }
            }
        }

        return Optional.empty();
    }

    private static double[] sumAeClusterTiming(IAECluster cluster, long nowSecond) {
        double totalAvg = 0.0;
        double maxSingle = 0.0;
        try {
            Iterator<? extends BlockEntity> it = cluster.getBlockEntities();
            while (it != null && it.hasNext()) {
                BlockEntity part = it.next();
                NodeMetrics.WindowSummary s = BlockEntityProfiler.summarizeIfTracked(part, nowSecond);
                if (s != null) {
                    totalAvg += s.avgTickMicros();
                    if (s.maxTickMicros() > maxSingle) {
                        maxSingle = s.maxTickMicros();
                    }
                }
            }
        } catch (Throwable ignored) {
            // ignore
        }
        return new double[]{totalAvg, maxSingle};
    }

    /**
     * 专用于 ExtendedAE Plus 终极超级组装矩阵：
     * 通过 eap$getSuperMatrixCluster() 准确区分「结构已成型（已连 AE）」「结构已成型（未连接 AE 网络）」与「未成型」。
     */
    private static Optional<MultiblockInfo> inspectExtendedAePlusSuperMatrix(BlockEntity be, long nowSecond) {
        try {
            Object cluster = invokeNoArg(be, "eap$getSuperMatrixCluster");
            if (cluster == null) {
                return Optional.of(new MultiblockInfo(
                        "mb:eap_super_matrix:unformed:" + posKey(be.getBlockPos()),
                        "extendedae_plus",
                        "终极超级组装矩阵",
                        false,
                        be.getBlockPos().immutable(),
                        1, 1, 1, 1,
                        readBeAvg(be, nowSecond),
                        readBeMax(be, nowSecond),
                        "未成型"
                ));
            }
            BlockPos min = castBlockPos(invokeNoArg(cluster, "getBoundsMin"));
            BlockPos max = castBlockPos(invokeNoArg(cluster, "getBoundsMax"));
            if (min == null) {
                min = readFieldBlockPos(cluster, "boundsMin");
            }
            if (max == null) {
                max = readFieldBlockPos(cluster, "boundsMax");
            }
            BlockPos anchor = min != null ? min.immutable() : be.getBlockPos().immutable();
            int sx = (min != null && max != null) ? (max.getX() - min.getX() + 1) : 0;
            int sy = (min != null && max != null) ? (max.getY() - min.getY() + 1) : 0;
            int sz = (min != null && max != null) ? (max.getZ() - min.getZ() + 1) : 0;
            int count = (sx > 0 && sy > 0 && sz > 0) ? (sx * sy * sz) : 1;

            // 判断是否已连接并接入活跃 AE2 网络
            Object grid = invokeNoArg(be, "getGrid");
            boolean aeConnected = grid != null;
            if (!aeConnected) {
                Object mainNode = invokeNoArg(be, "getMainNode");
                if (mainNode != null) {
                    aeConnected = Boolean.TRUE.equals(invokeNoArg(mainNode, "isOnline"))
                            || Boolean.TRUE.equals(invokeNoArg(mainNode, "isActive"));
                }
            }
            String dimStr = sx > 0 ? (sx + "×" + sy + "×" + sz) : (count + " 块");
            String statusSummary = aeConnected
                    ? ("已成型 " + dimStr + " · 已连接 AE 网络")
                    : ("已成型 " + dimStr + " · 未连接 AE 网络");

            double avg = readBeAvg(be, nowSecond);
            double peak = readBeMax(be, nowSecond);
            return Optional.of(new MultiblockInfo(
                    "mb:eap_super_matrix:" + posKey(anchor),
                    "extendedae_plus",
                    "终极超级组装矩阵",
                    true,
                    anchor,
                    sx, sy, sz,
                    count,
                    avg, peak,
                    statusSummary
            ));
        } catch (Throwable ignored) {
            return Optional.empty();
        }
    }

    @Nullable
    private static BlockPos readFieldBlockPos(Object obj, String fieldName) {
        try {
            var f = obj.getClass().getDeclaredField(fieldName);
            f.setAccessible(true);
            Object v = f.get(obj);
            return v instanceof BlockPos bp ? bp : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Optional<MultiblockInfo> inspectClusterReflection(
            BlockEntity be,
            String modId,
            String fallbackName,
            String keyPrefix,
            long nowSecond
    ) {
        try {
            Object cluster = invokeNoArg(be, "getCluster");
            if (cluster == null) {
                boolean formed = Boolean.TRUE.equals(invokeNoArg(be, "isFormed"));
                if (!formed) {
                    return Optional.of(new MultiblockInfo(
                            keyPrefix + "unformed:" + posKey(be.getBlockPos()),
                            modId,
                            fallbackName,
                            false,
                            be.getBlockPos().immutable(),
                            1, 1, 1, 1,
                            readBeAvg(be, nowSecond),
                            readBeMax(be, nowSecond),
                            "未成型"
                    ));
                }
                return Optional.empty();
            }

            BlockPos min = castBlockPos(invokeNoArg(cluster, "getBoundsMin"));
            BlockPos max = castBlockPos(invokeNoArg(cluster, "getBoundsMax"));
            BlockPos anchor = min != null ? min.immutable() : be.getBlockPos().immutable();
            int sx = (min != null && max != null) ? (max.getX() - min.getX() + 1) : 0;
            int sy = (min != null && max != null) ? (max.getY() - min.getY() + 1) : 0;
            int sz = (min != null && max != null) ? (max.getZ() - min.getZ() + 1) : 0;
            int count = (sx > 0 && sy > 0 && sz > 0) ? (sx * sy * sz) : 0;

            double totalAvg = 0.0;
            double maxSingle = 0.0;
            Object itObj = invokeNoArg(cluster, "getBlockEntities");
            if (itObj instanceof Iterator<?> it) {
                int counted = 0;
                while (it.hasNext() && counted < 2048) {
                    Object elem = it.next();
                    counted++;
                    if (elem instanceof BlockEntity partBe) {
                        double a = readBeAvg(partBe, nowSecond);
                        double m = readBeMax(partBe, nowSecond);
                        totalAvg += a;
                        if (m > maxSingle) {
                            maxSingle = m;
                        }
                    }
                }
                if (count == 0) {
                    count = counted;
                }
            }

            return Optional.of(new MultiblockInfo(
                    keyPrefix + posKey(anchor),
                    modId,
                    fallbackName,
                    true,
                    anchor,
                    sx, sy, sz,
                    Math.max(1, count),
                    totalAvg, maxSingle,
                    sx > 0 ? "已成型 " + sx + "×" + sy + "×" + sz : "已成型"
            ));
        } catch (Throwable ignored) {
            return Optional.empty();
        }
    }

    private static Optional<MultiblockInfo> inspectNeoEco(BlockEntity be, long nowSecond) {
        try {
            Object cluster = invokeNoArg(be, "getCluster");
            if (cluster == null) {
                return Optional.empty();
            }
            Object controllerObj = invokeNoArg(cluster, "getController");
            BlockPos controllerPos = controllerObj instanceof BlockEntity cbe
                    ? cbe.getBlockPos().immutable()
                    : be.getBlockPos().immutable();
            String clusterClass = cluster.getClass().getSimpleName();
            String name = "ECO 多方块";
            if (clusterClass.contains("Storage")) {
                name = "ECO 存储集群";
            } else if (clusterClass.contains("Crafting")) {
                name = "ECO 合成集群";
            } else if (clusterClass.contains("Computation")) {
                name = "ECO 计算集群";
            } else if (clusterClass.contains("WorkingStation")) {
                name = "ECO 集成工作站";
            }

            double avg = controllerObj instanceof BlockEntity cbe ? readBeAvg(cbe, nowSecond) : readBeAvg(be, nowSecond);
            double max = controllerObj instanceof BlockEntity cbe ? readBeMax(cbe, nowSecond) : readBeMax(be, nowSecond);
            int count = 1;
            Object itObj = invokeNoArg(cluster, "getBlockEntities");
            if (itObj instanceof Iterator<?> it) {
                int c = 0;
                double sumAvg = 0.0;
                double peak = 0.0;
                while (it.hasNext() && c < 2048) {
                    Object o = it.next();
                    c++;
                    if (o instanceof BlockEntity p) {
                        sumAvg += readBeAvg(p, nowSecond);
                        peak = Math.max(peak, readBeMax(p, nowSecond));
                    }
                }
                if (c > 0) {
                    count = c;
                    avg = Math.max(avg, sumAvg);
                    max = Math.max(max, peak);
                }
            }

            return Optional.of(new MultiblockInfo(
                    "mb:neoecoae:" + clusterClass + ":" + posKey(controllerPos),
                    "neoecoae",
                    name,
                    true,
                    controllerPos,
                    0, 0, 0,
                    count,
                    avg, max,
                    "ECO 集群 · " + count + " 块"
            ));
        } catch (Throwable ignored) {
            return Optional.empty();
        }
    }

    private static Optional<MultiblockInfo> inspectMekanism(BlockEntity be, String modId, long nowSecond) {
        try {
            Object mbData = invokeNoArg(be, "getMultiblock");
            if (mbData == null) {
                return Optional.empty();
            }
            boolean formed = Boolean.TRUE.equals(invokeNoArg(mbData, "isFormed"));
            String typeName = resolveMekanismMultiblockName(mbData.getClass().getSimpleName(), be.getBlockState().getBlock().getName().getString());
            if (!formed) {
                return Optional.of(new MultiblockInfo(
                        "mb:mek:unformed:" + posKey(be.getBlockPos()),
                        modId,
                        typeName,
                        false,
                        be.getBlockPos().immutable(),
                        1, 1, 1, 1,
                        readBeAvg(be, nowSecond),
                        readBeMax(be, nowSecond),
                        "未成型"
                ));
            }

            BlockPos min = castBlockPos(invokeNoArg(mbData, "getMinPos"));
            BlockPos max = castBlockPos(invokeNoArg(mbData, "getMaxPos"));
            BlockPos anchor = min != null ? min.immutable() : be.getBlockPos().immutable();
            int sx = (min != null && max != null) ? (max.getX() - min.getX() + 1) : 0;
            int sy = (min != null && max != null) ? (max.getY() - min.getY() + 1) : 0;
            int sz = (min != null && max != null) ? (max.getZ() - min.getZ() + 1) : 0;
            int vol = (sx > 0 && sy > 0 && sz > 0) ? sx * sy * sz : 1;

            // Mekanism 多方块通常只在主方块/端口 tick，汇总当前方块及最小角主控的耗时
            double avg = readBeAvg(be, nowSecond);
            double peak = readBeMax(be, nowSecond);
            Level level = be.getLevel();
            if (level != null && min != null && !min.equals(be.getBlockPos()) && level.isLoaded(min)) {
                BlockEntity master = level.getBlockEntity(min);
                if (master != null) {
                    avg = Math.max(avg, readBeAvg(master, nowSecond));
                    peak = Math.max(peak, readBeMax(master, nowSecond));
                }
            }

            Object idObj = invokeNoArg(mbData, "inventoryID");
            String key = "mb:mek:" + (idObj != null ? idObj.toString() : posKey(anchor));
            return Optional.of(new MultiblockInfo(
                    key,
                    modId,
                    typeName,
                    true,
                    anchor,
                    sx, sy, sz,
                    vol,
                    avg, peak,
                    sx > 0 ? "已成型 " + sx + "×" + sy + "×" + sz : "已成型"
            ));
        } catch (Throwable ignored) {
            return Optional.empty();
        }
    }

    private static String resolveMekanismMultiblockName(String classSimpleName, String blockName) {
        String lower = classSimpleName.toLowerCase();
        if (lower.contains("fission")) return "裂变反应堆";
        if (lower.contains("fusion")) return "聚变反应堆";
        if (lower.contains("turbine")) return "工业涡轮";
        if (lower.contains("boiler")) return "热力锅炉";
        if (lower.contains("evaporation")) return "热力蒸馏塔";
        if (lower.contains("matrix")) return "感应矩阵";
        if (lower.contains("sps")) return "超临界移相器 (SPS)";
        if (lower.contains("tank")) return "动态储罐";
        if (lower.contains("naquadah")) return "硅岩反应堆";
        return blockName;
    }

    private static Optional<MultiblockInfo> inspectZeroCore(BlockEntity be, String modId, long nowSecond) {
        try {
            Object optCtrl = invokeNoArg(be, "getMultiblockController");
            Object ctrl = null;
            if (optCtrl instanceof Optional<?> opt) {
                ctrl = opt.orElse(null);
            } else {
                ctrl = optCtrl;
            }
            if (ctrl == null) {
                return Optional.empty();
            }
            boolean formed = Boolean.TRUE.equals(invokeNoArg(ctrl, "isAssembled"));
            BlockPos min = castBlockPos(invokeNoArg(ctrl, "getMinimumCoord"));
            BlockPos max = castBlockPos(invokeNoArg(ctrl, "getMaximumCoord"));
            BlockPos anchor = min != null ? min.immutable() : be.getBlockPos().immutable();
            int sx = (min != null && max != null) ? (max.getX() - min.getX() + 1) : 0;
            int sy = (min != null && max != null) ? (max.getY() - min.getY() + 1) : 0;
            int sz = (min != null && max != null) ? (max.getZ() - min.getZ() + 1) : 0;
            int count = 1;
            Object countObj = invokeNoArg(ctrl, "getPartsCount");
            if (countObj instanceof Number n) {
                count = Math.max(1, n.intValue());
            }
            String simple = ctrl.getClass().getSimpleName();
            String name = simple.contains("Turbine") ? "极限涡轮机"
                    : simple.contains("Reactor") ? "极限反应堆"
                    : simple.contains("Energizer") ? "能量存储矩阵"
                    : simple.contains("Fluidizer") ? "流体化机"
                    : simple.contains("Reprocessor") ? "燃料重处理器"
                    : be.getBlockState().getBlock().getName().getString();

            return Optional.of(new MultiblockInfo(
                    "mb:zerocore:" + posKey(anchor),
                    modId,
                    name,
                    formed,
                    anchor,
                    sx, sy, sz,
                    count,
                    readBeAvg(be, nowSecond),
                    readBeMax(be, nowSecond),
                    formed ? ("已成型 · " + count + " 块") : "未成型"
            ));
        } catch (Throwable ignored) {
            return Optional.empty();
        }
    }

    private static Optional<MultiblockInfo> inspectImmersiveEngineering(BlockEntity be, long nowSecond) {
        try {
            Object helper = invokeNoArg(be, "getHelper");
            if (helper == null) {
                return Optional.empty();
            }
            Object ctx = invokeNoArg(helper, "getContext");
            Object masterPosObj = ctx != null ? invokeNoArg(ctx, "getLevelOrigin") : null;
            BlockPos masterPos = castBlockPos(masterPosObj);
            if (masterPos == null) {
                masterPos = be.getBlockPos().immutable();
            }
            Level level = be.getLevel();
            BlockEntity masterBe = (level != null && level.isLoaded(masterPos)) ? level.getBlockEntity(masterPos) : be;
            double avg = readBeAvg(masterBe != null ? masterBe : be, nowSecond);
            double peak = readBeMax(masterBe != null ? masterBe : be, nowSecond);
            String name = be.getBlockState().getBlock().getName().getString();
            return Optional.of(new MultiblockInfo(
                    "mb:ie:" + posKey(masterPos),
                    "immersiveengineering",
                    name,
                    true,
                    masterPos,
                    0, 0, 0,
                    0,
                    avg, peak,
                    "沉浸工程多方块"
            ));
        } catch (Throwable ignored) {
            return Optional.empty();
        }
    }

    private static Optional<MultiblockInfo> inspectOritech(BlockEntity be, long nowSecond) {
        try {
            // MachineCoreEntity -> getControllerPos()
            Object ctrlPosObj = invokeNoArg(be, "getControllerPos");
            BlockPos ctrlPos = castBlockPos(ctrlPosObj);
            BlockEntity ctrlBe = be;
            if (ctrlPos != null && be.getLevel() != null && be.getLevel().isLoaded(ctrlPos)) {
                BlockEntity found = be.getLevel().getBlockEntity(ctrlPos);
                if (found != null) {
                    ctrlBe = found;
                }
            }
            Object cores = invokeNoArg(ctrlBe, "getConnectedCores");
            if (cores instanceof java.util.Collection<?> col && !col.isEmpty()) {
                BlockPos anchor = ctrlBe.getBlockPos().immutable();
                return Optional.of(new MultiblockInfo(
                        "mb:oritech:" + posKey(anchor),
                        "oritech",
                        ctrlBe.getBlockState().getBlock().getName().getString(),
                        true,
                        anchor,
                        0, 0, 0,
                        col.size() + 1,
                        readBeAvg(ctrlBe, nowSecond),
                        readBeMax(ctrlBe, nowSecond),
                        "Oritech 多方块 · " + (col.size() + 1) + " 块"
                ));
            }
        } catch (Throwable ignored) {
            // ignore
        }
        return Optional.empty();
    }

    private static Optional<MultiblockInfo> inspectPackFrameworkMultiblock(BlockEntity be, String modId, long nowSecond) {
        try {
            String cn = be.getClass().getName();
            String blockName = be.getBlockState().getBlock().getName().getString();
            BlockPos pos = be.getBlockPos().immutable();
            double avg = readBeAvg(be, nowSecond);
            double max = readBeMax(be, nowSecond);

            if (cn.contains("mmreborn")) {
                Object formedObj = invokeNoArg(be, "isStructureFormed");
                if (formedObj == null) formedObj = invokeNoArg(be, "isFormed");
                boolean formed = Boolean.TRUE.equals(formedObj);
                Object machine = invokeNoArg(be, "getFoundMachine");
                String name = blockName;
                if (machine != null) {
                    Object comp = invokeNoArg(machine, "getName");
                    if (comp instanceof net.minecraft.network.chat.Component c && !c.getString().isBlank()) {
                        name = c.getString();
                    }
                }
                return Optional.of(new MultiblockInfo(
                        "mb:mmreborn:" + posKey(pos), modId, name, formed, pos, 0, 0, 0, 1, avg, max,
                        formed ? "MMR · 已成型" : "MMR · 未成型"
                ));
            }
            if (cn.contains("modern_industrialization")) {
                Object valid = invokeNoArg(be, "isShapeValid");
                if (valid == null) valid = invokeNoArg(be, "isFormed");
                if (valid instanceof Boolean formed) {
                    return Optional.of(new MultiblockInfo(
                            "mb:mi:" + posKey(pos), modId, blockName, formed, pos, 0, 0, 0, 1, avg, max,
                            formed ? "MI · 已成型" : "MI · 未成型"
                    ));
                }
            }
            if (cn.contains("mbd2")) {
                Object meta = invokeNoArg(be, "getMetaMachine");
                if (meta != null) {
                    Object formedObj = invokeNoArg(meta, "isFormed");
                    if (formedObj instanceof Boolean formed) {
                        return Optional.of(new MultiblockInfo(
                                "mb:mbd2:" + posKey(pos), modId, blockName, formed, pos, 0, 0, 0, 1, avg, max,
                                formed ? "MBD2 · 已成型" : "MBD2 · 未成型"
                        ));
                    }
                }
            }
            if (cn.contains("custommachinery")) {
                Object machine = invokeNoArg(be, "getMachine");
                String name = blockName;
                if (machine != null) {
                    Object comp = invokeNoArg(machine, "getName");
                    if (comp instanceof net.minecraft.network.chat.Component c && !c.getString().isBlank()) {
                        name = c.getString();
                    }
                }
                Object status = invokeNoArg(be, "getStatus");
                String statusStr = status != null ? status.toString() : "";
                return Optional.of(new MultiblockInfo(
                        "mb:cm:" + posKey(pos), modId, name, true, pos, 0, 0, 0, 1, avg, max,
                        statusStr.isEmpty() ? "CustomMachinery" : ("CM · " + statusStr)
                ));
            }
        } catch (Throwable ignored) {
            // ignore
        }
        return Optional.empty();
    }

    private static Optional<MultiblockInfo> inspectOmniSequence(BlockEntity be, long nowSecond) {
        try {
            String simple = be.getClass().getSimpleName();
            String name = be.getBlockState().getBlock().getName().getString();
            if (simple.contains("MatterFabrication")) name = "物质构筑井";
            else if (simple.contains("MolecularCenter")) name = "构序阵列";
            else if (simple.contains("OmniComputation")) name = "万物演算核心";
            else if (simple.contains("Singularity")) name = "视界奇点中枢";
            else if (simple.contains("Star")) name = "星算引擎";

            Object formedObj = invokeNoArg(be, "isFormed");
            if (formedObj == null) formedObj = invokeNoArg(be, "isStructureFormed");
            boolean formed = Boolean.TRUE.equals(formedObj);
            BlockPos pos = be.getBlockPos().immutable();
            return Optional.of(new MultiblockInfo(
                    "mb:omni:" + posKey(pos),
                    "molecularmanipulator",
                    name,
                    formed,
                    pos,
                    0, 0, 0,
                    1,
                    readBeAvg(be, nowSecond),
                    readBeMax(be, nowSecond),
                    formed ? "万象构序多方块（已成型）" : "万象构序多方块"
            ));
        } catch (Throwable ignored) {
            return Optional.empty();
        }
    }

    /**
     * 读取单机或多方块的全部成员组成与完整 NBT 数据，按方块类型去重折叠为可展开的 DetailSection 列表：
     * - 多方块方块组成（例如 AE2 CPU 折叠显示 64k合成存储×12, 并行×8, 监控×1）；
     * - 当前方块完整 NBT；
     * - 主控完整 NBT（若右键的是非主控成员）；
     * - 多方块全部成员去重聚合 NBT（相同方块与相同 NBT 字段自动折叠计数，不同配置单独分组可展开）。
     */
    public static List<MachineDetailPayload.DetailSection> buildNbtSections(
            ServerLevel level,
            BlockPos clickedPos,
            @Nullable BlockEntity clickedBe,
            @Nullable MultiblockInfo mbInfo
    ) {
        List<MachineDetailPayload.DetailSection> sections = new ArrayList<>();

        // 1. 收集多方块成员（用于折叠统计方块组成与聚合全部成员 NBT）
        List<BlockEntity> members = collectMemberBlockEntities(level, clickedBe, mbInfo);
        if (members.size() > 1) {
            Map<String, Integer> blockCounts = new LinkedHashMap<>();
            for (BlockEntity m : members) {
                String bName = m.getBlockState().getBlock().getName().getString();
                blockCounts.merge(bName, 1, Integer::sum);
            }
            List<Map.Entry<String, Integer>> sorted = new ArrayList<>(blockCounts.entrySet());
            sorted.sort(Comparator.comparingInt((Map.Entry<String, Integer> e) -> e.getValue()).reversed());
            List<String> compLines = new ArrayList<>(sorted.size());
            StringBuilder summarySb = new StringBuilder();
            summarySb.append(sorted.size()).append(" 种 / 共 ").append(members.size()).append(" 块");
            if (!sorted.isEmpty()) {
                summarySb.append(" (");
                for (int i = 0; i < Math.min(3, sorted.size()); i++) {
                    if (i > 0) summarySb.append(", ");
                    summarySb.append(sorted.get(i).getKey()).append("×").append(sorted.get(i).getValue());
                }
                if (sorted.size() > 3) summarySb.append("...");
                summarySb.append(')');
            }
            for (Map.Entry<String, Integer> e : sorted) {
                compLines.add("• " + e.getKey() + " ×" + e.getValue());
            }
            sections.add(new MachineDetailPayload.DetailSection("多方块方块组成", summarySb.toString(), compLines));
        }

        // 2. 当前方块完整 NBT
        if (clickedBe != null) {
            CompoundTag selfTag = readFullNbtSafely(level, clickedBe);
            if (selfTag != null) {
                List<String> lines = formatCompoundLines(selfTag, 160);
                sections.add(new MachineDetailPayload.DetailSection(
                        "当前方块 NBT",
                        selfTag.size() + " 个根字段 (" + clickedPos.toShortString() + ")",
                        lines
                ));
            }
        }

        // 3. 若当前方块属于多方块且主控在不同位置，附带主控完整 NBT
        if (mbInfo != null && mbInfo.controllerPos() != null && !mbInfo.controllerPos().equals(clickedPos)
                && level.isLoaded(mbInfo.controllerPos())) {
            BlockEntity ctrlBe = level.getBlockEntity(mbInfo.controllerPos());
            if (ctrlBe != null) {
                CompoundTag ctrlTag = readFullNbtSafely(level, ctrlBe);
                if (ctrlTag != null) {
                    List<String> lines = formatCompoundLines(ctrlTag, 160);
                    sections.add(new MachineDetailPayload.DetailSection(
                            "多方块主控 NBT (" + ctrlBe.getBlockState().getBlock().getName().getString() + ")",
                            ctrlTag.size() + " 个根字段 (" + mbInfo.controllerPos().toShortString() + ")",
                            lines
                    ));
                }
            }
        }

        // 4. 多方块全部成员去重聚合 NBT（例如 AE2 CPU 几十个合成存储/并行自动折叠为几组，不再刷屏）
        if (members.size() > 1) {
            record NbtGroup(String blockName, CompoundTag sampleTag, List<BlockPos> positions) {
            }
            Map<String, NbtGroup> grouped = new LinkedHashMap<>();
            for (BlockEntity m : members) {
                if (m.getBlockPos().equals(clickedPos)) {
                    continue;
                }
                CompoundTag tag = readFullNbtSafely(level, m);
                if (tag == null) continue;
                String bName = m.getBlockState().getBlock().getName().getString();
                // 剔除坐标字段以归并同构成员 NBT
                CompoundTag normalized = stripPosKeys(tag);
                String sig = bName + "|" + normalized.toString();
                NbtGroup existing = grouped.get(sig);
                if (existing == null) {
                    List<BlockPos> posList = new ArrayList<>();
                    posList.add(m.getBlockPos().immutable());
                    grouped.put(sig, new NbtGroup(bName, normalized, posList));
                } else {
                    existing.positions().add(m.getBlockPos().immutable());
                }
            }
            int added = 0;
            for (NbtGroup g : grouped.values()) {
                if (added >= 16) break;
                int cnt = g.positions().size();
                List<String> lines = new ArrayList<>();
                lines.add("匹配成员数: " + cnt + " 块（示例坐标: " + g.positions().get(0).toShortString() + "）");
                lines.addAll(formatCompoundLines(g.sampleTag(), 120));
                sections.add(new MachineDetailPayload.DetailSection(
                        "成员 NBT: " + g.blockName() + (cnt > 1 ? " ×" + cnt : ""),
                        g.sampleTag().size() + " 个字段" + (cnt > 1 ? " · 已折叠 " + cnt + " 个相同方块" : ""),
                        lines
                ));
                added++;
            }
        }

        return List.copyOf(sections);
    }

    private static List<BlockEntity> collectMemberBlockEntities(
            ServerLevel level,
            @Nullable BlockEntity clickedBe,
            @Nullable MultiblockInfo mbInfo
    ) {
        List<BlockEntity> out = new ArrayList<>();
        if (clickedBe == null) {
            return out;
        }
        java.util.Set<BlockPos> seen = new java.util.HashSet<>();
        int cap = 512;

        // 1. AE2 IAECluster（合成 CPU / 量子环）
        if (clickedBe instanceof CraftingBlockEntity cbe && cbe.getCluster() != null) {
            collectFromIterator(cbe.getCluster().getBlockEntities(), out, seen, cap);
            return out;
        }
        if (clickedBe instanceof QuantumBridgeBlockEntity qbe && qbe.getCluster() != null) {
            collectFromIterator(qbe.getCluster().getBlockEntities(), out, seen, cap);
            return out;
        }
        if (clickedBe instanceof ControllerBlockEntity) {
            collectConnectedSameClass(level, clickedBe.getBlockPos(), ControllerBlockEntity.class, out, seen, 256);
            return out;
        }

        // 2. 反射集群 getCluster().getBlockEntities()（ExtendedAE / AdvancedAE / NeoEcoAE）
        Object cluster = invokeNoArg(clickedBe, "getCluster");
        if (cluster != null) {
            Object itObj = invokeNoArg(cluster, "getBlockEntities");
            if (itObj instanceof Iterator<?> it) {
                collectFromIterator(it, out, seen, cap);
                if (!out.isEmpty()) return out;
            }
        }

        // 3. Oritech 主控 + getConnectedCores()
        String clsName = clickedBe.getClass().getName();
        if (clsName.contains("oritech")) {
            BlockEntity ctrlBe = clickedBe;
            BlockPos ctrlPos = castBlockPos(invokeNoArg(clickedBe, "getControllerPos"));
            if (ctrlPos != null && level.isLoaded(ctrlPos)) {
                BlockEntity found = level.getBlockEntity(ctrlPos);
                if (found != null) ctrlBe = found;
            }
            addIfUnseen(ctrlBe, out, seen);
            Object cores = invokeNoArg(ctrlBe, "getConnectedCores");
            if (cores instanceof java.util.Collection<?> col) {
                for (Object o : col) {
                    if (out.size() >= cap) break;
                    if (o instanceof BlockPos bp && level.isLoaded(bp)) {
                        addIfUnseen(level.getBlockEntity(bp), out, seen);
                    }
                }
            }
            if (out.size() > 1) return out;
        }

        // 4. 若已知包围盒（Mekanism / ZeroCore2 等）且体积适中，扫描包围盒内成员 BlockEntity
        if (mbInfo != null && mbInfo.sizeX() > 0 && mbInfo.sizeY() > 0 && mbInfo.sizeZ() > 0) {
            int vol = mbInfo.sizeX() * mbInfo.sizeY() * mbInfo.sizeZ();
            if (vol > 1 && vol <= 1024 && mbInfo.controllerPos() != null) {
                BlockPos min = mbInfo.controllerPos();
                for (int y = 0; y < mbInfo.sizeY() && out.size() < cap; y++) {
                    for (int z = 0; z < mbInfo.sizeZ() && out.size() < cap; z++) {
                        for (int x = 0; x < mbInfo.sizeX() && out.size() < cap; x++) {
                            BlockPos p = min.offset(x, y, z);
                            if (level.isLoaded(p)) {
                                BlockEntity mbe = level.getBlockEntity(p);
                                if (mbe != null && mbe.getBlockState().getBlock().builtInRegistryHolder().key().location()
                                        .getNamespace().equals(mbInfo.modId())) {
                                    addIfUnseen(mbe, out, seen);
                                }
                            }
                        }
                    }
                }
            }
        }
        return out;
    }

    private static void collectFromIterator(@Nullable Iterator<?> it, List<BlockEntity> out, java.util.Set<BlockPos> seen, int cap) {
        if (it == null) return;
        while (it.hasNext() && out.size() < cap) {
            Object elem = it.next();
            if (elem instanceof BlockEntity be) {
                addIfUnseen(be, out, seen);
            }
        }
    }

    private static void collectConnectedSameClass(Level level, BlockPos start, Class<?> cls,
                                                  List<BlockEntity> out, java.util.Set<BlockPos> seen, int cap) {
        java.util.ArrayDeque<BlockPos> q = new java.util.ArrayDeque<>();
        q.add(start.immutable());
        seen.add(start.immutable());
        while (!q.isEmpty() && out.size() < cap) {
            BlockPos cur = q.poll();
            BlockEntity be = level.getBlockEntity(cur);
            if (be != null && cls.isInstance(be)) {
                out.add(be);
                for (net.minecraft.core.Direction d : net.minecraft.core.Direction.values()) {
                    BlockPos next = cur.relative(d);
                    if (!seen.contains(next) && level.isLoaded(next)) {
                        BlockEntity nbe = level.getBlockEntity(next);
                        if (nbe != null && cls.isInstance(nbe)) {
                            seen.add(next.immutable());
                            q.add(next.immutable());
                        }
                    }
                }
            }
        }
    }

    private static void addIfUnseen(@Nullable BlockEntity be, List<BlockEntity> out, java.util.Set<BlockPos> seen) {
        if (be != null && seen.add(be.getBlockPos().immutable())) {
            out.add(be);
        }
    }

    @Nullable
    private static CompoundTag readFullNbtSafely(ServerLevel level, BlockEntity be) {
        try {
            return be.saveWithoutMetadata(level.registryAccess());
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static CompoundTag stripPosKeys(CompoundTag original) {
        CompoundTag copy = original.copy();
        copy.remove("x");
        copy.remove("y");
        copy.remove("z");
        return copy;
    }

    /**
     * 将 CompoundTag 递归格式化为缩进清晰、易读的多行文本（支持列表、嵌套复合标签、数组与长度截断）。
     */
    public static List<String> formatCompoundLines(CompoundTag tag, int maxLines) {
        List<String> lines = new ArrayList<>();
        appendCompoundLines(tag, "", 0, lines, maxLines);
        if (lines.isEmpty()) {
            lines.add("(空 NBT)");
        }
        return lines;
    }

    private static void appendCompoundLines(CompoundTag tag, String indent, int depth, List<String> out, int maxLines) {
        if (depth > 5) {
            out.add(indent + "{... " + tag.size() + " 项}");
            return;
        }
        List<String> keys = new ArrayList<>(tag.getAllKeys());
        keys.sort(String.CASE_INSENSITIVE_ORDER);
        for (String key : keys) {
            if (out.size() >= maxLines) {
                out.add(indent + "... (已截断剩余字段)");
                return;
            }
            Tag val = tag.get(key);
            if (val == null) continue;
            if (val instanceof CompoundTag child) {
                if (child.isEmpty()) {
                    out.add(indent + key + ": {}");
                } else {
                    out.add(indent + key + ": {" + child.size() + " 项}");
                    appendCompoundLines(child, indent + "  ", depth + 1, out, maxLines);
                }
            } else if (val instanceof ListTag list) {
                if (list.isEmpty()) {
                    out.add(indent + key + ": []");
                } else {
                    out.add(indent + key + ": [" + list.size() + " 项]");
                    int show = Math.min(list.size(), 12);
                    for (int i = 0; i < show && out.size() < maxLines; i++) {
                        Tag elem = list.get(i);
                        if (elem instanceof CompoundTag elemComp) {
                            out.add(indent + "  [" + i + "]: {" + elemComp.size() + " 项}");
                            appendCompoundLines(elemComp, indent + "    ", depth + 2, out, maxLines);
                        } else {
                            out.add(indent + "  [" + i + "]: " + summarizeScalar(elem));
                        }
                    }
                    if (list.size() > show && out.size() < maxLines) {
                        out.add(indent + "  ... +" + (list.size() - show) + " 项");
                    }
                }
            } else {
                out.add(indent + key + ": " + summarizeScalar(val));
            }
        }
    }

    private static String summarizeScalar(Tag tag) {
        if (tag instanceof ByteArrayTag ba) return "byte[" + ba.size() + "]";
        if (tag instanceof IntArrayTag ia) return "int[" + ia.size() + "]";
        if (tag instanceof LongArrayTag la) return "long[" + la.size() + "]";
        String s = tag.getAsString();
        return s.length() > 140 ? s.substring(0, 137) + "..." : s;
    }

    private static Optional<MultiblockInfo> inspectGenericReflection(BlockEntity be, String modId, long nowSecond) {
        try {
            Object formedObj = invokeNoArg(be, "isFormed");
            if (formedObj == null) {
                formedObj = invokeNoArg(be, "isAssembled");
            }
            if (formedObj instanceof Boolean formed) {
                String name = be.getBlockState().getBlock().getName().getString();
                BlockPos pos = be.getBlockPos().immutable();
                return Optional.of(new MultiblockInfo(
                        "mb:" + modId + ":" + posKey(pos),
                        modId,
                        name,
                        formed,
                        pos,
                        0, 0, 0,
                        1,
                        readBeAvg(be, nowSecond),
                        readBeMax(be, nowSecond),
                        formed ? "已成型多方块" : "未成型多方块"
                ));
            }
        } catch (Throwable ignored) {
            // ignore
        }
        return Optional.empty();
    }

    private static double readBeAvg(BlockEntity be, long nowSecond) {
        NodeMetrics.WindowSummary s = BlockEntityProfiler.summarizeIfTracked(be, nowSecond);
        return s != null ? s.avgTickMicros() : 0.0;
    }

    private static double readBeMax(BlockEntity be, long nowSecond) {
        NodeMetrics.WindowSummary s = BlockEntityProfiler.summarizeIfTracked(be, nowSecond);
        return s != null ? s.maxTickMicros() : 0.0;
    }

    @Nullable
    private static Object invokeNoArg(Object target, String methodName) {
        try {
            Method m = target.getClass().getMethod(methodName);
            return m.invoke(target);
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Nullable
    private static BlockPos castBlockPos(@Nullable Object obj) {
        if (obj instanceof BlockPos bp) {
            return bp;
        }
        if (obj instanceof Optional<?> opt && opt.orElse(null) instanceof BlockPos bp) {
            return bp;
        }
        return null;
    }

    private static String posKey(BlockPos pos) {
        return pos.getX() + "," + pos.getY() + "," + pos.getZ();
    }

    private static BlockPos findConnectedAnchor(Level level, BlockPos start, Class<?> beClass, int limit) {
        java.util.ArrayDeque<BlockPos> queue = new java.util.ArrayDeque<>();
        java.util.HashSet<BlockPos> visited = new java.util.HashSet<>();
        queue.add(start.immutable());
        visited.add(start.immutable());
        BlockPos best = start.immutable();
        while (!queue.isEmpty() && visited.size() < limit) {
            BlockPos cur = queue.poll();
            if (comparePos(cur, best) < 0) {
                best = cur;
            }
            for (net.minecraft.core.Direction dir : net.minecraft.core.Direction.values()) {
                BlockPos next = cur.relative(dir);
                if (visited.contains(next) || !level.isLoaded(next)) {
                    continue;
                }
                BlockEntity nbe = level.getBlockEntity(next);
                if (nbe != null && beClass.isInstance(nbe)) {
                    visited.add(next.immutable());
                    queue.add(next.immutable());
                }
            }
        }
        return best;
    }

    private static int[] measureConnectedBounds(Level level, BlockPos start, Class<?> beClass, int limit) {
        java.util.ArrayDeque<BlockPos> queue = new java.util.ArrayDeque<>();
        java.util.HashSet<BlockPos> visited = new java.util.HashSet<>();
        queue.add(start.immutable());
        visited.add(start.immutable());
        int minX = start.getX(), maxX = start.getX();
        int minY = start.getY(), maxY = start.getY();
        int minZ = start.getZ(), maxZ = start.getZ();
        while (!queue.isEmpty() && visited.size() < limit) {
            BlockPos cur = queue.poll();
            minX = Math.min(minX, cur.getX());
            maxX = Math.max(maxX, cur.getX());
            minY = Math.min(minY, cur.getY());
            maxY = Math.max(maxY, cur.getY());
            minZ = Math.min(minZ, cur.getZ());
            maxZ = Math.max(maxZ, cur.getZ());
            for (net.minecraft.core.Direction dir : net.minecraft.core.Direction.values()) {
                BlockPos next = cur.relative(dir);
                if (visited.contains(next) || !level.isLoaded(next)) {
                    continue;
                }
                BlockEntity nbe = level.getBlockEntity(next);
                if (nbe != null && beClass.isInstance(nbe)) {
                    visited.add(next.immutable());
                    queue.add(next.immutable());
                }
            }
        }
        return new int[]{maxX - minX + 1, maxY - minY + 1, maxZ - minZ + 1, visited.size()};
    }

    private static int comparePos(BlockPos a, BlockPos b) {
        int c = Integer.compare(a.getX(), b.getX());
        if (c != 0) return c;
        c = Integer.compare(a.getY(), b.getY());
        return c != 0 ? c : Integer.compare(a.getZ(), b.getZ());
    }

    private static String formatBytes(long bytes) {
        if (bytes >= 1024L * 1024L) {
            return (bytes / (1024L * 1024L)) + "M";
        }
        if (bytes >= 1024L) {
            return (bytes / 1024L) + "K";
        }
        return bytes + "B";
    }
}
