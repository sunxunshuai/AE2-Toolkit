package com.ae2toolkit.module.builder;

import com.ae2toolkit.Ae2Toolkit;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.ModList;
import org.jetbrains.annotations.Nullable;

/**
 * 动态可配置多方块工厂：
 * - 将 AE2 合成 CPU（不同存储大小 + 并行数 + 尺寸）、ME 控制器框架、ECO 多方块（自定义长度 + 等级 L4/L6/L9）、
 *   万象构序物质构筑井（自由配置样板总成与物品/流体输入输出口）、组装矩阵、量子计算机、通用机械、极限反应堆、气动压力室
 *   折叠为简洁的单一可配置蓝图条目，实时根据玩家配置参数重新生成精确方块结构。
 */
public final class ConfigurableBlueprintFactory {

    @FunctionalInterface
    public interface Generator {
        @Nullable MultiblockBlueprint generate(Map<String, Integer> config);
    }

    public record Entry(
            ResourceLocation id,
            List<BlueprintConfig.ParamDef> schema,
            Generator generator
    ) {
        public @Nullable MultiblockBlueprint build(Map<String, Integer> rawConfig) {
            Map<String, Integer> normalized = BlueprintConfig.normalize(this.schema, rawConfig);
            return this.generator.generate(normalized);
        }
    }

    private static final Map<ResourceLocation, Entry> REGISTRY = new ConcurrentHashMap<>();

    private ConfigurableBlueprintFactory() {
    }

    public static void clear() {
        REGISTRY.clear();
    }

    @Nullable
    public static Entry getEntry(ResourceLocation id) {
        return REGISTRY.get(id);
    }

    @Nullable
    public static MultiblockBlueprint build(ResourceLocation id, Map<String, Integer> config) {
        Entry entry = REGISTRY.get(id);
        return entry != null ? entry.build(config) : null;
    }

    /**
     * 注册整合包内所有可配置（折叠变体）多方块与万象构序/ECO 动态结构，并将其默认配置蓝图加入目录。
     */
    public static void registerAll(Map<ResourceLocation, MultiblockBlueprint> out) {
        REGISTRY.clear();
        registerAe2Configurable(out);
        registerAe2MoreMachines(out);
        registerAe2TimeSpace(out);
        registerAe2LtOfficial(out);
        registerGravityTechOfficial(out);
        registerOmniSequenceAll(out);
        registerNeoEcoConfigurable(out);
        registerExtendedAeConfigurable(out);
        registerAdvancedAeConfigurable(out);
        registerMekanismConfigurable(out);
        registerBigReactorsConfigurable(out);
        registerPneumaticCraftConfigurable(out);
        registerDraconicEvolutionConfigurable(out);

        // 第三方模组通过 Ae2ToolkitApi.registerConfigurableMultiblock 注册的可配置多方块
        for (com.ae2toolkit.api.Ae2ToolkitApi.ConfigurableBlueprintRegistration reg :
                com.ae2toolkit.api.Ae2ToolkitApi.getConfigurableBlueprints().values()) {
            try {
                register(out, new Entry(reg.id(), reg.schema(), reg.generator()::generate));
            } catch (Throwable t) {
                Ae2Toolkit.LOGGER.warn("[ae2toolkit] Custom configurable blueprint {} failed: {}", reg.id(), t.toString());
            }
        }
    }

    private static void register(Map<ResourceLocation, MultiblockBlueprint> out, Entry entry) {
        MultiblockBlueprint def = entry.build(BlueprintConfig.defaultsFor(entry.schema()));
        if (def != null && !def.blocks().isEmpty()) {
            REGISTRY.put(entry.id(), entry);
            out.put(entry.id(), def);
        }
    }

    // =========================================================================
    // 1. AE2 可自定义合成 CPU & ME 控制器框架（折叠全部尺寸/存储/并行变体）
    // =========================================================================
    private static void registerAe2Configurable(Map<ResourceLocation, MultiblockBlueprint> out) {
        // 动态探测整合包中所有已注册的 AE2/MEGA/BiggerAE2 合成存储器与并行单元
        List<Block> storageBlocks = new ArrayList<>();
        List<String> storageLabels = new ArrayList<>();
        String[][] storageCandidates = {
                {"ae2:1k_crafting_storage", "1k 存储"},
                {"ae2:4k_crafting_storage", "4k 存储"},
                {"ae2:16k_crafting_storage", "16k 存储"},
                {"ae2:64k_crafting_storage", "64k 存储"},
                {"ae2:256k_crafting_storage", "256k 存储"},
                {"megacells:1m_crafting_storage", "1M 存储"},
                {"megacells:4m_crafting_storage", "4M 存储"},
                {"megacells:16m_crafting_storage", "16M 存储"},
                {"megacells:64m_crafting_storage", "64M 存储"},
                {"megacells:256m_crafting_storage", "256M 存储"},
                {"bigger_ae2:4_core_crafting_storage", "4核存储"},
                {"bigger_ae2:16_core_crafting_storage", "16核存储"},
                {"bigger_ae2:64_core_crafting_storage", "64核存储"}
        };
        for (String[] cand : storageCandidates) {
            Block b = findBlock(cand[0]);
            if (b != null) {
                storageBlocks.add(b);
                storageLabels.add(cand[1]);
            }
        }

        List<Block> accelBlocks = new ArrayList<>();
        List<String> accelLabels = new ArrayList<>();
        String[][] accelCandidates = {
                {"ae2:crafting_accelerator", "原版并行"},
                {"megacells:mega_crafting_accelerator", "MEGA并行 (4×)"},
                {"bigger_ae2:4_core_crafting_accelerator", "4核并行"},
                {"bigger_ae2:16_core_crafting_accelerator", "16核并行"},
                {"bigger_ae2:64_core_crafting_accelerator", "64核并行"},
                {"bigger_ae2:256_core_crafting_accelerator", "256核并行"}
        };
        for (String[] cand : accelCandidates) {
            Block b = findBlock(cand[0]);
            if (b != null) {
                accelBlocks.add(b);
                accelLabels.add(cand[1]);
            }
        }

        Block monitorBlock = findBlock("ae2:crafting_monitor");
        if (!storageBlocks.isEmpty() && !accelBlocks.isEmpty()) {
            int defaultStorageIdx = Math.min(3, storageBlocks.size() - 1); // 默认 64k
            List<BlueprintConfig.ParamDef> cpuSchema = List.of(
                    BlueprintConfig.ParamDef.intRange("sx", "宽 X", 3, 1, 7, 1),
                    BlueprintConfig.ParamDef.intRange("sy", "高 Y", 3, 1, 7, 1),
                    BlueprintConfig.ParamDef.intRange("sz", "深 Z", 3, 1, 7, 1),
                    BlueprintConfig.ParamDef.choice("storage", "合成存储", defaultStorageIdx, storageLabels),
                    BlueprintConfig.ParamDef.choice("accel_type", "并行类型", 0, accelLabels),
                    BlueprintConfig.ParamDef.intRange("co_count", "并行数量", 16, 0, 128, 1),
                    BlueprintConfig.ParamDef.toggle("monitor", "合成监控", monitorBlock != null)
            );
            ResourceLocation cpuId = ResourceLocation.fromNamespaceAndPath("ae2", "crafting_cpu");
            register(out, new Entry(cpuId, cpuSchema, cfg -> {
                int sx = cfg.get("sx");
                int sy = cfg.get("sy");
                int sz = cfg.get("sz");
                int total = sx * sy * sz;
                boolean useMonitor = cfg.get("monitor") == 1 && monitorBlock != null && total >= 2;
                int maxCo = Math.max(0, total - (useMonitor ? 2 : 1));
                int coCount = Math.min(cfg.get("co_count"), maxCo);
                BlockState storageSt = storageBlocks.get(cfg.get("storage")).defaultBlockState();
                BlockState accelSt = accelBlocks.get(cfg.get("accel_type")).defaultBlockState();
                BlockState monitorSt = monitorBlock != null ? withFacing(monitorBlock, Direction.NORTH) : storageSt;

                List<MultiblockBlueprint.BlockEntry> list = new ArrayList<>(total);
                int monitorX = sx / 2;
                int monitorY = sy - 1;
                int placedCo = 0;
                // 顶部预留监控，优先把并行块放上面，合成存储放底部（留至少 1 个合成存储）
                int storageNeeded = total - coCount - (useMonitor ? 1 : 0);
                int placedStorage = 0;
                for (int y = 0; y < sy; y++) {
                    for (int z = 0; z < sz; z++) {
                        for (int x = 0; x < sx; x++) {
                            BlockState chosen;
                            if (useMonitor && y == monitorY && z == 0 && x == monitorX) {
                                chosen = monitorSt;
                            } else if (placedStorage < storageNeeded) {
                                chosen = storageSt;
                                placedStorage++;
                            } else if (placedCo < coCount) {
                                chosen = accelSt;
                                placedCo++;
                            } else {
                                chosen = storageSt;
                            }
                            list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), chosen));
                        }
                    }
                }
                return new MultiblockBlueprint(
                        cpuId, "ae2", MultiblockCatalog.resolveModDisplayName("ae2"),
                        "ME 合成 CPU", new ItemStack(storageSt.getBlock()), "", list, cpuSchema, cfg
                );
            }));
        }

        Block ctrlBlock = findBlock("ae2:controller");
        if (ctrlBlock != null) {
            List<BlueprintConfig.ParamDef> ctrlSchema = List.of(
                    BlueprintConfig.ParamDef.intRange("sx", "宽 X", 5, 1, 7, 1),
                    BlueprintConfig.ParamDef.intRange("sy", "高 Y", 5, 1, 7, 1),
                    BlueprintConfig.ParamDef.intRange("sz", "深 Z", 5, 1, 7, 1)
            );
            ResourceLocation ctrlId = ResourceLocation.fromNamespaceAndPath("ae2", "controller_frame");
            register(out, new Entry(ctrlId, ctrlSchema, cfg -> {
                int sx = cfg.get("sx"), sy = cfg.get("sy"), sz = cfg.get("sz");
                BlockState st = ctrlBlock.defaultBlockState();
                List<MultiblockBlueprint.BlockEntry> list = new ArrayList<>();
                for (int y = 0; y < sy; y++) {
                    for (int z = 0; z < sz; z++) {
                        for (int x = 0; x < sx; x++) {
                            int edges = (x == 0 || x == sx - 1 ? 1 : 0)
                                    + (y == 0 || y == sy - 1 ? 1 : 0)
                                    + (z == 0 || z == sz - 1 ? 1 : 0);
                            if (edges >= 2) {
                                list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), st));
                            }
                        }
                    }
                }
                return new MultiblockBlueprint(
                        ctrlId, "ae2", MultiblockCatalog.resolveModDisplayName("ae2"),
                        "ME 控制器框架", new ItemStack(ctrlBlock), "", list, ctrlSchema, cfg
                );
            }));
        }
    }

    // =========================================================================
    // 1.5 AE2 闪电科技 (ae2lt) — 直接读取官方 MatrixMultiblockTemplate / TianshuMultiblockTemplate
    // =========================================================================
    private static void registerAe2LtOfficial(Map<ResourceLocation, MultiblockBlueprint> out) {
        if (!ModList.get().isLoaded("ae2lt")) {
            return;
        }
        String modId = "ae2lt";
        String modName = MultiblockCatalog.resolveModDisplayName(modId);

        // 1.5a 天枢物质扭曲矩阵（读取官方 MatrixMultiblockTemplate.entries()，支持自定义主核心、样板仓等级、合成单元与端口数）
        try {
            Class<?> tplCls = Class.forName("com.moakiee.ae2lt.logic.craft.MatrixMultiblockTemplate");
            Class<?> modBlocksCls = Class.forName("com.moakiee.ae2lt.registry.ModBlocks");
            List<?> rawEntries = (List<?>) tplCls.getMethod("entries").invoke(null);
            BlockPos craftCenter = (BlockPos) readStaticField(tplCls, "CRAFTING_CENTER_LOCAL");
            BlockPos ctrlLocal = (BlockPos) readStaticField(tplCls, "CONTROLLER_LOCAL");
            Number sizeXNum = (Number) readStaticField(tplCls, "SIZE_X");
            int sizeX = sizeXNum != null ? sizeXNum.intValue() : 7;
            BlockPos oppositePortPos = ctrlLocal != null
                    ? new BlockPos(sizeX - 1 - ctrlLocal.getX(), ctrlLocal.getY(), ctrlLocal.getZ())
                    : new BlockPos(6, 5, 3);

            Block casing = readDeferredBlock(modBlocksCls, "MATTER_WARPING_MATRIX_CASING");
            Block frame = readDeferredBlock(modBlocksCls, "MATTER_WARPING_MATRIX_CONSTRAINT_FRAME");
            Block glass = readDeferredBlock(modBlocksCls, "MATTER_WARPING_MATRIX_GLASS");
            Block ctrl = readDeferredBlock(modBlocksCls, "MATTER_WARPING_MATRIX_CONTROLLER");
            Block port = readDeferredBlock(modBlocksCls, "MATTER_WARPING_MATRIX_PORT");

            List<Block> mainCores = collectBlocks(modBlocksCls,
                    "MATTER_WARPING_MATRIX_STABLE_MAIN_CORE",
                    "MATTER_WARPING_MATRIX_QUANTUM_MAIN_CORE",
                    "MATTER_WARPING_MATRIX_OVERLOAD_MAIN_CORE",
                    "MATTER_WARPING_MATRIX_MULTIDIMENSIONAL_MAIN_CORE");
            List<String> coreNames = List.of("稳态核心", "量子核心", "过载核心", "多维核心").subList(0, mainCores.size());

            List<Block> patternBays = collectBlocks(modBlocksCls,
                    "MATTER_WARPING_MATRIX_PATTERN_STORAGE_T1",
                    "MATTER_WARPING_MATRIX_PATTERN_STORAGE_T2",
                    "MATTER_WARPING_MATRIX_PATTERN_STORAGE_T3");
            List<String> patNames = List.of("样板仓 T1", "样板仓 T2", "样板仓 T3").subList(0, patternBays.size());

            List<Block> craftUnits = collectBlocks(modBlocksCls,
                    "MATTER_WARPING_MATRIX_THREAD_UNIT_T1",
                    "MATTER_WARPING_MATRIX_THREAD_UNIT_T2",
                    "MATTER_WARPING_MATRIX_THERMAL_CONTROL_UNIT_T1",
                    "MATTER_WARPING_MATRIX_THERMAL_CONTROL_UNIT_T2");
            List<String> unitNames = List.of("线程单元 T1", "线程单元 T2", "热控单元 T1", "热控单元 T2").subList(0, craftUnits.size());

            if (rawEntries != null && !rawEntries.isEmpty() && casing != null && ctrl != null && port != null
                    && !mainCores.isEmpty() && !patternBays.isEmpty() && !craftUnits.isEmpty()) {
                int portSlots = 0;
                for (Object e : rawEntries) {
                    Object role = e.getClass().getMethod("role").invoke(e);
                    if (role != null && "PORT_CANDIDATE".equals(role.toString())) portSlots++;
                }
                int maxPorts = Math.max(1, portSlots);
                List<BlueprintConfig.ParamDef> schema = List.of(
                        BlueprintConfig.ParamDef.choice("core", "主核心", 0, coreNames),
                        BlueprintConfig.ParamDef.choice("pattern", "样板仓", 0, patNames),
                        BlueprintConfig.ParamDef.choice("unit", "合成单元", 0, unitNames),
                        BlueprintConfig.ParamDef.intRange("ports", "矩阵端口", 1, 1, maxPorts, 1)
                );
                ResourceLocation id = ResourceLocation.fromNamespaceAndPath(modId, "matter_warping_matrix");
                register(out, new Entry(id, schema, cfg -> {
                    try {
                        Block chosenCore = mainCores.get(cfg.get("core"));
                        Block chosenPat = patternBays.get(cfg.get("pattern"));
                        Block chosenUnit = craftUnits.get(cfg.get("unit"));
                        int wantPorts = cfg.get("ports");
                        int extraSidePorts = Math.max(0, wantPorts - 1);
                        int placedSidePorts = 0;
                        Block constraintFrame = frame != null ? frame : casing;
                        // MatrixControllerBlock.getStateForPlacement 使用水平朝向（指向结构内部），
                        // 官方 MatrixMultiblockScanner 中 EAST (+X) 为模板单位朝向（控制器位于 x=0，正面朝外 -X）。
                        BlockState ctrlState = withFacing(ctrl, Direction.EAST);
                        List<MultiblockBlueprint.BlockEntry> list = new ArrayList<>(rawEntries.size());
                        for (Object e : rawEntries) {
                            BlockPos pos = (BlockPos) e.getClass().getMethod("localPos").invoke(e);
                            Object roleObj = e.getClass().getMethod("role").invoke(e);
                            if (pos == null || roleObj == null) continue;
                            String role = roleObj.toString();
                            BlockState st = switch (role) {
                                case "CASING" -> casing.defaultBlockState();
                                case "CONSTRAINT_FRAME" -> constraintFrame.defaultBlockState();
                                case "GLASS" -> (glass != null ? glass : casing).defaultBlockState();
                                case "CONTROLLER" -> ctrlState;
                                case "PORT_CANDIDATE" -> {
                                    // 控制器对侧优先放物质扭曲矩阵端口，左右两侧相同位置使用约束框架填充（支持增加多端口）
                                    if (pos.equals(oppositePortPos) && wantPorts >= 1) {
                                        yield port.defaultBlockState();
                                    }
                                    if (placedSidePorts < extraSidePorts) {
                                        placedSidePorts++;
                                        yield port.defaultBlockState();
                                    }
                                    yield constraintFrame.defaultBlockState();
                                }
                                case "PATTERN_BAY" -> chosenPat.defaultBlockState();
                                case "CRAFTING_BAY" -> (pos.equals(craftCenter) ? chosenCore : chosenUnit).defaultBlockState();
                                default -> null;
                            };
                            if (st != null && !st.isAir()) {
                                list.add(new MultiblockBlueprint.BlockEntry(pos, st));
                            }
                        }
                        return new MultiblockBlueprint(id, modId, modName, "天枢物质扭曲矩阵",
                                new ItemStack(ctrl), "ae2lt_matrix", list, schema, cfg);
                    } catch (Throwable ignored) {
                        return null;
                    }
                }));
            }
        } catch (Throwable t) {
            Ae2Toolkit.LOGGER.debug("[ae2toolkit] AE2LT MatrixMultiblockTemplate skipped: {}", t.toString());
        }

        // 1.5b 天枢超级计算机（读取官方 TianshuMultiblockTemplate，支持自定义主核心、计算/存储/闭环单元与端口数）
        try {
            Class<?> tplCls = Class.forName("com.moakiee.ae2lt.logic.tianshu.TianshuMultiblockTemplate");
            Class<?> modBlocksCls = Class.forName("com.moakiee.ae2lt.registry.ModBlocks");
            int size = ((Number) readStaticField(tplCls, "SIZE")).intValue();
            Method roleAt = tplCls.getMethod("roleAt", BlockPos.class);
            BlockPos lowerPort = (BlockPos) readStaticField(tplCls, "LOWER_PORT");
            BlockPos upperPort = (BlockPos) readStaticField(tplCls, "UPPER_PORT");

            Block casing = readDeferredBlock(modBlocksCls, "TIANSHU_SUPERCOMPUTER_CASING");
            Block cooling = readDeferredBlock(modBlocksCls, "PHASE_CHANGE_COOLING_UNIT");
            Block glass = readDeferredBlock(modBlocksCls, "TIANSHU_SUPERCOMPUTER_GLASS");
            Block ctrl = readDeferredBlock(modBlocksCls, "TIANSHU_SUPERCOMPUTER_CONTROLLER");
            Block port = readDeferredBlock(modBlocksCls, "TIANSHU_SUPERCOMPUTER_PORT");

            List<Block> mainCores = collectBlocks(modBlocksCls,
                    "BASELINE_SUPERCOMPUTING_UNIT",
                    "QUANTUM_SUPERCOMPUTING_UNIT",
                    "OVERLOAD_SUPERCOMPUTING_UNIT",
                    "MULTIDIMENSIONAL_SUPERCOMPUTING_UNIT");
            List<String> coreNames = List.of("基准主核", "量子主核", "过载主核", "多维主核").subList(0, mainCores.size());

            List<Block> innerUnits = collectBlocks(modBlocksCls,
                    "STORAGE_SUPERCOMPUTING_UNIT",
                    "PARALLEL_SUPERCOMPUTING_UNIT",
                    "TIANSHU_AMPLIFIER_UNIT",
                    "CLOSED_LOOP_PATTERN_STORAGE",
                    "CLOSED_LOOP_SEED_STORAGE",
                    "TIANSHU_BLANK_UNIT");
            List<String> innerNames = List.of("存储单元", "并行单元", "增幅单元", "闭环样板仓", "闭环种子仓", "空白单元")
                    .subList(0, innerUnits.size());

            if (size > 0 && casing != null && ctrl != null && port != null && !mainCores.isEmpty() && !innerUnits.isEmpty()) {
                List<BlueprintConfig.ParamDef> schema = List.of(
                        BlueprintConfig.ParamDef.choice("core", "主核心", 0, coreNames),
                        BlueprintConfig.ParamDef.choice("unit", "内部单元", 0, innerNames),
                        BlueprintConfig.ParamDef.choice("ports", "端口配置", 0, List.of("单端口(上方)", "单端口(下方)", "上下双端口"))
                );
                ResourceLocation id = ResourceLocation.fromNamespaceAndPath(modId, "tianshu_supercomputer");
                int mid = size / 2;
                BlockPos centerPos = new BlockPos(mid, mid, mid);
                BlockPos resolvedLowerPort = lowerPort != null ? lowerPort : new BlockPos(mid, 0, mid);
                BlockPos resolvedUpperPort = upperPort != null ? upperPort : new BlockPos(mid, size - 1, mid);
                Block coolingUnit = cooling != null ? cooling : casing;
                // TianshuSupercomputerControllerBlock.getStateForPlacement 使用水平朝向（指向结构内部），
                // 官方 TianshuMultiblockScanner 中 WEST (-X) 为模板单位朝向（控制器位于 x=6，正面朝外 +X）。
                BlockState ctrlState = withFacing(ctrl, Direction.WEST);
                register(out, new Entry(id, schema, cfg -> {
                    try {
                        Block chosenCore = mainCores.get(cfg.get("core"));
                        Block chosenUnit = innerUnits.get(cfg.get("unit"));
                        int portMode = cfg.get("ports"); // 0=单端口(上方), 1=单端口(下方), 2=上下双端口
                        List<MultiblockBlueprint.BlockEntry> list = new ArrayList<>();
                        for (int y = 0; y < size; y++) {
                            for (int z = 0; z < size; z++) {
                                for (int x = 0; x < size; x++) {
                                    BlockPos pos = new BlockPos(x, y, z);
                                    Object roleObj = roleAt.invoke(null, pos);
                                    if (roleObj == null) continue;
                                    String role = roleObj.toString();
                                    BlockState st = switch (role) {
                                        case "CASING" -> casing.defaultBlockState();
                                        case "COOLING" -> coolingUnit.defaultBlockState();
                                        case "GLASS" -> (glass != null ? glass : casing).defaultBlockState();
                                        case "CONTROLLER" -> ctrlState;
                                        case "PORT_CANDIDATE" -> {
                                            boolean usePort = (portMode == 2)
                                                    || (portMode == 0 && pos.equals(resolvedUpperPort))
                                                    || (portMode == 1 && pos.equals(resolvedLowerPort));
                                            // 单端口时对侧必须使用超算冷却单元（相变冷却单元）填充，否则无法成型
                                            yield usePort ? port.defaultBlockState() : coolingUnit.defaultBlockState();
                                        }
                                        case "CORE_RESERVED" -> (pos.equals(centerPos) ? chosenCore : chosenUnit).defaultBlockState();
                                        default -> null;
                                    };
                                    if (st != null && !st.isAir()) {
                                        list.add(new MultiblockBlueprint.BlockEntry(pos, st));
                                    }
                                }
                            }
                        }
                        return new MultiblockBlueprint(id, modId, modName, "天枢超级计算机",
                                new ItemStack(ctrl), "ae2lt_tianshu", list, schema, cfg);
                    } catch (Throwable ignored) {
                        return null;
                    }
                }));
            }
        } catch (Throwable t) {
            Ae2Toolkit.LOGGER.debug("[ae2toolkit] AE2LT TianshuMultiblockTemplate skipped: {}", t.toString());
        }
    }

    // =========================================================================
    // 1.6 AE2 引力科技 (ae2_gvt) — 引力核聚变反应堆 & 双星调度中枢
    // =========================================================================
    private static void registerGravityTechOfficial(Map<ResourceLocation, MultiblockBlueprint> out) {
        if (!ModList.get().isLoaded("ae2_gvt")) {
            return;
        }
        String modId = "ae2_gvt";
        String modName = MultiblockCatalog.resolveModDisplayName(modId);

        // 1.6a 引力核聚变反应堆（调用 FusionStructure.cell(x, y, z)，支持自定义能量端口数量与外壳材质）
        try {
            Class<?> fusionCls = Class.forName("com.lumina.ae2_gvt.structure.FusionStructure");
            int size = ((Number) readStaticField(fusionCls, "SIZE")).intValue();
            Method cellMethod = fusionCls.getDeclaredMethod("cell", int.class, int.class, int.class);
            cellMethod.setAccessible(true);

            Block frame = findBlock("ae2_gvt:structure_frame");
            Block glass = findBlock("ae2_gvt:containment_glass");
            Block constrainer = findBlock("ae2_gvt:gravity_constrainer");
            Block controller = findBlock("ae2_gvt:fusion_controller");
            Block energyPort = findBlock("ae2_gvt:energy_port");

            if (size > 0 && frame != null && glass != null && constrainer != null && controller != null) {
                List<BlueprintConfig.ParamDef> schema = List.of(
                        BlueprintConfig.ParamDef.intRange("energy_ports", "能量端口", energyPort != null ? 2 : 0, 0, energyPort != null ? 8 : 0, 1),
                        BlueprintConfig.ParamDef.choice("face_mat", "壁面材质", 0, List.of("约束玻璃", "结构框架"))
                );
                ResourceLocation id = ResourceLocation.fromNamespaceAndPath(modId, "fusion_reactor");
                int mid = size / 2;
                register(out, new Entry(id, schema, cfg -> {
                    try {
                        int wantPorts = cfg.get("energy_ports");
                        Block faceBlock = cfg.get("face_mat") == 1 ? frame : glass;
                        int placedPorts = 0;
                        boolean placedCtrl = false;
                        List<MultiblockBlueprint.BlockEntry> list = new ArrayList<>();
                        for (int y = 0; y < size; y++) {
                            for (int z = 0; z < size; z++) {
                                for (int x = 0; x < size; x++) {
                                    Object cellObj = cellMethod.invoke(null, x, y, z);
                                    if (cellObj == null) continue;
                                    String cell = cellObj.toString();
                                    Block chosen = null;
                                    if ("EDGE".equals(cell)) {
                                        chosen = frame;
                                    } else if ("CONSTRAINER".equals(cell)) {
                                        chosen = constrainer;
                                    } else if ("FACE".equals(cell)) {
                                        if (!placedCtrl && z == 0 && x == mid && y == 1) {
                                            chosen = controller;
                                            placedCtrl = true;
                                        } else if (energyPort != null && placedPorts < wantPorts && y == 1 && (z == 0 || z == size - 1)) {
                                            chosen = energyPort;
                                            placedPorts++;
                                        } else {
                                            chosen = faceBlock;
                                        }
                                    }
                                    if (chosen != null) {
                                        BlockState st = chosen.defaultBlockState();
                                        if (chosen == constrainer) {
                                            // 官方 FusionStructure.inward(x, y, z)：引力约束器必须朝向球心 (mid, mid, mid)
                                            Direction inward = (x < mid) ? Direction.EAST
                                                    : (x > mid) ? Direction.WEST
                                                    : (y < mid) ? Direction.UP
                                                    : (y > mid) ? Direction.DOWN
                                                    : (z < mid) ? Direction.SOUTH : Direction.NORTH;
                                            st = withFacing(chosen, inward);
                                        } else if (chosen == controller) {
                                            st = withFacing(chosen, Direction.NORTH);
                                        }
                                        list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), st));
                                    }
                                }
                            }
                        }
                        return new MultiblockBlueprint(id, modId, modName, "引力核聚变反应堆",
                                new ItemStack(controller), "ae2_gvt_fusion", list, schema, cfg);
                    } catch (Throwable ignored) {
                        return null;
                    }
                }));
            }
        } catch (Throwable t) {
            Ae2Toolkit.LOGGER.debug("[ae2toolkit] AE2_GVT FusionStructure skipped: {}", t.toString());
        }

        // 1.6b 双星调度中枢（调用 HubShape.cell + HexagramHub.stateOf，支持自定义连接端口数）
        try {
            Class<?> shapeCls = Class.forName("com.lumina.ae2_gvt.hub.HubShape");
            Class<?> hexCls = Class.forName("com.lumina.ae2_gvt.hub.HexagramHub");
            int r = ((Number) readStaticField(shapeCls, "R")).intValue();
            int h = ((Number) readStaticField(shapeCls, "H")).intValue();
            Method cellMethod = shapeCls.getMethod("cell", int.class, int.class, int.class);
            Method stateOf = hexCls.getDeclaredMethod("stateOf", int.class);
            stateOf.setAccessible(true);
            Method isPortPlace = hexCls.getDeclaredMethod("isPortPlace", int.class, int.class);
            isPortPlace.setAccessible(true);

            Block hubCtrl = findBlock("ae2_gvt:twin_star_hub");
            Block hubPort = findBlock("ae2_gvt:hub_port");
            if (r > 0 && h > 0 && hubCtrl != null) {
                List<BlueprintConfig.ParamDef> schema = List.of(
                        BlueprintConfig.ParamDef.intRange("ports", "连接端口", hubPort != null ? 4 : 0, 0, hubPort != null ? 16 : 0, 1)
                );
                ResourceLocation id = ResourceLocation.fromNamespaceAndPath(modId, "twin_star_hub");
                // 预扫描原始非空单元，保留完整编码值 rawCell（含 bit 64 上半砖标志，防止误剥离导致全部上半砖变下半砖！）
                record HubCell(int x, int y, int z, int rawCell, boolean portSlot) {
                }
                List<HubCell> rawCells = new ArrayList<>();
                for (int y = 0; y < h; y++) {
                    for (int z = -r; z <= r; z++) {
                        for (int x = -r; x <= r; x++) {
                            int v = (int) cellMethod.invoke(null, x, y, z);
                            if (v != 0) {
                                boolean ps = Boolean.TRUE.equals(isPortPlace.invoke(null, v, y));
                                rawCells.add(new HubCell(x, y, z, v, ps));
                            }
                        }
                    }
                }
                if (!rawCells.isEmpty()) {
                    register(out, new Entry(id, schema, cfg -> {
                        try {
                            int wantPorts = cfg.get("ports");
                            int placedPorts = 0;
                            List<MultiblockBlueprint.BlockEntry> list = new ArrayList<>(rawCells.size());
                            for (HubCell c : rawCells) {
                                BlockState st;
                                if (hubPort != null && c.portSlot() && placedPorts < wantPorts) {
                                    st = hubPort.defaultBlockState();
                                    placedPorts++;
                                } else {
                                    st = (BlockState) stateOf.invoke(null, c.rawCell());
                                }
                                if (st != null && !st.isAir()) {
                                    list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(c.x(), c.y(), c.z()), st));
                                }
                            }
                            return new MultiblockBlueprint(id, modId, modName, "双星调度中枢",
                                    new ItemStack(hubCtrl), "ae2_gvt_hub", list, schema, cfg);
                        } catch (Throwable ignored) {
                            return null;
                        }
                    }));
                }
            }
        } catch (Throwable t) {
            Ae2Toolkit.LOGGER.debug("[ae2toolkit] AE2_GVT TwinStarHub skipped: {}", t.toString());
        }
    }

    // =========================================================================
    // 2. 万象构序: 超限（molecularmanipulator）— 物质构筑井自由配置样板仓与仓口 + 全系列结构
    // =========================================================================
    private static void registerOmniSequenceAll(Map<ResourceLocation, MultiblockBlueprint> out) {
        if (!ModList.get().isLoaded("molecularmanipulator")) {
            return;
        }
        String modId = "molecularmanipulator";
        String modName = MultiblockCatalog.resolveModDisplayName(modId);

        // 2a. 物质构筑井（完全支持自由配置样板总成数量 + 物品输入/输出口 + 流体输入/输出口）
        try {
            Class<?> structCls = Class.forName("com.atir.molecularmanipulator.blockentity.MatterFabricationStructure");
            Method partsMethod = structCls.getMethod("parts");
            Method baysMethod = structCls.getMethod("patternAssemblyBays");
            Class<?> partTypeCls = Class.forName("com.atir.molecularmanipulator.blockentity.MatterFabricationStructure$PartType");
            Method partStateMethod = structCls.getMethod("partState", partTypeCls);

            List<?> rawParts = (List<?>) partsMethod.invoke(null);
            List<?> rawBays = (List<?>) baysMethod.invoke(null);

            Block patternAssemblyBlock = findBlock("molecularmanipulator:matter_fabrication_pattern_assembly");
            Block ctrlBlock = findBlock("molecularmanipulator:matter_fabrication_controller");
            Object optItemIn = readStaticField(structCls, "ITEM_INPUT");
            Object optItemOut = readStaticField(structCls, "ITEM_OUTPUT");
            Object optFluidIn = readStaticField(structCls, "FLUID_INPUT");
            Object optFluidOut = readStaticField(structCls, "FLUID_OUTPUT");

            if (rawParts != null && !rawParts.isEmpty()) {
                int maxBays = rawBays != null ? rawBays.size() : 0;
                int defBays = Math.min(4, maxBays);
                List<BlueprintConfig.ParamDef> wellSchema = List.of(
                        BlueprintConfig.ParamDef.intRange("pattern_bays", "样板总成", defBays, 0, Math.max(1, maxBays), 1),
                        BlueprintConfig.ParamDef.toggle("item_in", "物品输入口", true),
                        BlueprintConfig.ParamDef.toggle("item_out", "物品输出口", true),
                        BlueprintConfig.ParamDef.toggle("fluid_in", "流体输入口", true),
                        BlueprintConfig.ParamDef.toggle("fluid_out", "流体输出口", true)
                );
                ResourceLocation wellId = ResourceLocation.fromNamespaceAndPath(modId, "matter_fabrication_well");
                register(out, new Entry(wellId, wellSchema, cfg -> {
                    try {
                        Map<BlockPos, BlockState> map = new LinkedHashMap<>();
                        for (Object p : rawParts) {
                            int x = (int) p.getClass().getMethod("x").invoke(p);
                            int y = (int) p.getClass().getMethod("y").invoke(p);
                            int z = (int) p.getClass().getMethod("z").invoke(p);
                            Object pt = p.getClass().getMethod("type").invoke(p);
                            BlockState st = (BlockState) partStateMethod.invoke(null, pt);
                            if (st != null && !st.isAir()) {
                                map.put(new BlockPos(x, y, z), st);
                            }
                        }
                        // 按用户配置装配样板总成仓位
                        int wantBays = cfg.get("pattern_bays");
                        if (rawBays != null && patternAssemblyBlock != null && wantBays > 0) {
                            BlockState baySt = patternAssemblyBlock.defaultBlockState();
                            int count = Math.min(wantBays, rawBays.size());
                            for (int i = 0; i < count; i++) {
                                Object bay = rawBays.get(i);
                                int x = (int) bay.getClass().getMethod("x").invoke(bay);
                                int y = (int) bay.getClass().getMethod("y").invoke(bay);
                                int z = (int) bay.getClass().getMethod("z").invoke(bay);
                                map.put(new BlockPos(x, y, z), baySt);
                            }
                        }
                        // 按用户配置装配 4 种可选物品/流体输入输出口
                        if (cfg.get("item_in") == 1) applyOptionalPart(map, optItemIn);
                        if (cfg.get("item_out") == 1) applyOptionalPart(map, optItemOut);
                        if (cfg.get("fluid_in") == 1) applyOptionalPart(map, optFluidIn);
                        if (cfg.get("fluid_out") == 1) applyOptionalPart(map, optFluidOut);

                        List<MultiblockBlueprint.BlockEntry> entries = new ArrayList<>(map.size());
                        for (Map.Entry<BlockPos, BlockState> e : map.entrySet()) {
                            entries.add(new MultiblockBlueprint.BlockEntry(e.getKey(), e.getValue()));
                        }
                        ItemStack icon = ctrlBlock != null ? new ItemStack(ctrlBlock) : ItemStack.EMPTY;
                        return new MultiblockBlueprint(
                                wellId, modId, modName, "物质构筑井", icon,
                                "omni_fabrication", entries, wellSchema, cfg
                        );
                    } catch (Throwable t) {
                        Ae2Toolkit.LOGGER.debug("[ae2toolkit] Failed generating MatterFabricationWell: {}", t.toString());
                        return null;
                    }
                }));
            }
        } catch (Throwable t) {
            Ae2Toolkit.LOGGER.debug("[ae2toolkit] OmniSequence MatterFabricationStructure skipped: {}", t.toString());
        }

        // 2b. 构序阵列 (MolecularCenterStructure) — 自动在 controllerPart 坐标放置构序阵列控制器（避免放成外壳）
        try {
            Class<?> cls = Class.forName("com.atir.molecularmanipulator.blockentity.MolecularCenterStructure");
            Class<?> ptCls = Class.forName("com.atir.molecularmanipulator.blockentity.MolecularCenterStructure$PartType");
            Method partsMethod = cls.getMethod("parts");
            Method stateMethod = cls.getMethod("partState", ptCls);
            List<?> rawParts = (List<?>) partsMethod.invoke(null);
            Block ctrlBlock = findBlock("molecularmanipulator:molecular_center_controller");
            // 读取当前布局的控制器坐标（官方 MolecularCenterStructure.controllerPart(CURRENT) 为 (0, 10, 0)）
            int ctrlX = 0, ctrlY = 10, ctrlZ = 0;
            try {
                Class<?> layoutCls = Class.forName("com.atir.molecularmanipulator.blockentity.MolecularCenterStructure$StructureLayout");
                Object currentLayout = Enum.valueOf((Class<? extends Enum>) layoutCls, "CURRENT");
                Object ctrlPart = cls.getMethod("controllerPart", layoutCls).invoke(null, currentLayout);
                if (ctrlPart != null) {
                    ctrlX = (int) ctrlPart.getClass().getMethod("x").invoke(ctrlPart);
                    ctrlY = (int) ctrlPart.getClass().getMethod("y").invoke(ctrlPart);
                    ctrlZ = (int) ctrlPart.getClass().getMethod("z").invoke(ctrlPart);
                }
            } catch (Throwable ignored) {
                Number nx = (Number) readStaticField(cls, "CONTROLLER_X");
                Number ny = (Number) readStaticField(cls, "CONTROLLER_Y");
                Number nz = (Number) readStaticField(cls, "CONTROLLER_Z");
                if (nx != null && ny != null && nz != null) {
                    ctrlX = nx.intValue();
                    ctrlY = ny.intValue();
                    ctrlZ = nz.intValue();
                }
            }
            if (rawParts != null && !rawParts.isEmpty()) {
                List<MultiblockBlueprint.BlockEntry> entries = new ArrayList<>(rawParts.size());
                boolean placedCtrl = false;
                for (Object p : rawParts) {
                    int x = (int) p.getClass().getMethod("x").invoke(p);
                    int y = (int) p.getClass().getMethod("y").invoke(p);
                    int z = (int) p.getClass().getMethod("z").invoke(p);
                    Object pt = p.getClass().getMethod("partType").invoke(p);
                    BlockState st;
                    if (ctrlBlock != null && x == ctrlX && y == ctrlY && z == ctrlZ) {
                        st = withFacing(ctrlBlock, Direction.NORTH);
                        placedCtrl = true;
                    } else {
                        st = (BlockState) stateMethod.invoke(null, pt);
                    }
                    if (st != null && !st.isAir()) {
                        entries.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), st));
                    }
                }
                if (ctrlBlock != null && !placedCtrl) {
                    entries.add(new MultiblockBlueprint.BlockEntry(new BlockPos(ctrlX, ctrlY, ctrlZ), withFacing(ctrlBlock, Direction.NORTH)));
                }
                if (!entries.isEmpty()) {
                    ResourceLocation id = ResourceLocation.fromNamespaceAndPath(modId, "molecular_center");
                    out.putIfAbsent(id, new MultiblockBlueprint(
                            id, modId, modName, "构序阵列", ctrlBlock != null ? new ItemStack(ctrlBlock) : ItemStack.EMPTY, "omni_fabrication", entries
                    ));
                }
            }
        } catch (Throwable ignored) {
            // skip
        }

        // 2c. 万物演算核心 (OmniComputationStructure)
        try {
            Class<?> cls = Class.forName("com.atir.molecularmanipulator.blockentity.OmniComputationStructure");
            Class<?> ptCls = Class.forName("com.atir.molecularmanipulator.blockentity.OmniComputationStructure$PartType");
            Method partsMethod = cls.getMethod("parts");
            Method blockMethod = cls.getMethod("block", ptCls);
            List<?> rawParts = (List<?>) partsMethod.invoke(null);
            if (rawParts != null && !rawParts.isEmpty()) {
                List<MultiblockBlueprint.BlockEntry> entries = new ArrayList<>(rawParts.size());
                for (Object p : rawParts) {
                    int x = (int) p.getClass().getMethod("x").invoke(p);
                    int y = (int) p.getClass().getMethod("y").invoke(p);
                    int z = (int) p.getClass().getMethod("z").invoke(p);
                    Object pt = p.getClass().getMethod("type").invoke(p);
                    Block b = (Block) blockMethod.invoke(null, pt);
                    if (b != null && b != Blocks.AIR) {
                        entries.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), b.defaultBlockState()));
                    }
                }
                if (!entries.isEmpty()) {
                    Block iconB = findBlock("molecularmanipulator:omni_computation_controller");
                    ResourceLocation id = ResourceLocation.fromNamespaceAndPath(modId, "omni_computation");
                    out.putIfAbsent(id, new MultiblockBlueprint(
                            id, modId, modName, "万物演算核心", iconB != null ? new ItemStack(iconB) : ItemStack.EMPTY, entries
                    ));
                }
            }
        } catch (Throwable ignored) {
            // skip
        }

        // 2d. 视界奇点 (SingularityStructure)
        try {
            Class<?> cls = Class.forName("com.atir.molecularmanipulator.blockentity.SingularityStructure");
            Class<?> partCls = Class.forName("com.atir.molecularmanipulator.blockentity.SingularityStructure$Part");
            Method partsMethod = cls.getMethod("parts");
            Method stateMethod = cls.getMethod("state", partCls, Direction.class);
            List<?> rawParts = (List<?>) partsMethod.invoke(null);
            if (rawParts != null && !rawParts.isEmpty()) {
                List<MultiblockBlueprint.BlockEntry> entries = new ArrayList<>(rawParts.size());
                for (Object p : rawParts) {
                    int x = (int) p.getClass().getMethod("x").invoke(p);
                    int y = (int) p.getClass().getMethod("y").invoke(p);
                    int z = (int) p.getClass().getMethod("z").invoke(p);
                    BlockState st = (BlockState) stateMethod.invoke(null, p, Direction.NORTH);
                    if (st != null && !st.isAir()) {
                        entries.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), st));
                    }
                }
                if (!entries.isEmpty()) {
                    Block iconB = findBlock("molecularmanipulator:event_horizon_singularity_hub");
                    ResourceLocation id = ResourceLocation.fromNamespaceAndPath(modId, "singularity_hub");
                    out.putIfAbsent(id, new MultiblockBlueprint(
                            id, modId, modName, "视界奇点中枢", iconB != null ? new ItemStack(iconB) : ItemStack.EMPTY, entries
                    ));
                }
            }
        } catch (Throwable ignored) {
            // skip
        }

        // 2e. 星算引擎 / 星仪 (StarOrreryCoreStructure)
        try {
            Class<?> cls = Class.forName("com.atir.molecularmanipulator.starcomputation.StarOrreryCoreStructure");
            List<?> members = (List<?>) cls.getMethod("members").invoke(null);
            Block casing = findBlock("molecularmanipulator:star_computation_engine_casing");
            Block port = findBlock("molecularmanipulator:star_computation_observation_port");
            Block core = findBlock("molecularmanipulator:star_computation_engine_core");
            if (members != null && !members.isEmpty() && casing != null) {
                List<MultiblockBlueprint.BlockEntry> entries = new ArrayList<>(members.size() + 1);
                if (core != null) {
                    entries.add(new MultiblockBlueprint.BlockEntry(BlockPos.ZERO, core.defaultBlockState()));
                }
                for (Object m : members) {
                    BlockPos off = (BlockPos) m.getClass().getMethod("offset").invoke(m);
                    Object mat = m.getClass().getMethod("material").invoke(m);
                    boolean isPort = mat != null && "OBSERVATION_PORT".equals(mat.toString());
                    Block b = (isPort && port != null) ? port : casing;
                    entries.add(new MultiblockBlueprint.BlockEntry(off, b.defaultBlockState()));
                }
                ResourceLocation id = ResourceLocation.fromNamespaceAndPath(modId, "star_orrery");
                out.putIfAbsent(id, new MultiblockBlueprint(
                        id, modId, modName, "星算引擎", core != null ? new ItemStack(core) : new ItemStack(casing), entries
                ));
            }
        } catch (Throwable ignored) {
            // skip
        }
    }

    private static void applyOptionalPart(Map<BlockPos, BlockState> map, @Nullable Object optPart) {
        if (optPart == null) return;
        try {
            int x = (int) optPart.getClass().getMethod("x").invoke(optPart);
            int y = (int) optPart.getClass().getMethod("y").invoke(optPart);
            int z = (int) optPart.getClass().getMethod("z").invoke(optPart);
            Block b = (Block) optPart.getClass().getMethod("block").invoke(optPart);
            if (b != null && b != Blocks.AIR) {
                map.put(new BlockPos(x, y, z), b.defaultBlockState());
            }
        } catch (Throwable ignored) {
            // ignore
        }
    }

    // =========================================================================
    // 3. ECO (neoecoae) — 调用官方 NEMultiBlocks.MultiBlockDefinition.requirements(length) 自定义大小与等级！
    // =========================================================================
    private static void registerNeoEcoConfigurable(Map<ResourceLocation, MultiblockBlueprint> out) {
        if (!ModList.get().isLoaded("neoecoae")) {
            return;
        }
        String modId = "neoecoae";
        String modName = MultiblockCatalog.resolveModDisplayName(modId);

        try {
            Class<?> neMbCls = Class.forName("cn.dancingsnow.neoecoae.all.NEMultiBlocks");

            registerEcoTieredGroup(out, neMbCls, modId, modName, "eco_storage", "ECO 存储系统",
                    new String[]{"STORAGE_SYSTEM_L4", "STORAGE_SYSTEM_L6", "STORAGE_SYSTEM_L9"},
                    List.of("L4", "L6", "L9"));
            registerEcoTieredGroup(out, neMbCls, modId, modName, "eco_crafting", "ECO 合成系统",
                    new String[]{"CRAFTING_SYSTEM_L4", "CRAFTING_SYSTEM_L6", "CRAFTING_SYSTEM_L9"},
                    List.of("L4", "L6", "L9"));
            registerEcoTieredGroup(out, neMbCls, modId, modName, "eco_computation", "ECO 计算系统",
                    new String[]{"COMPUTATION_SYSTEM_L4", "COMPUTATION_SYSTEM_L6", "COMPUTATION_SYSTEM_L9"},
                    List.of("L4", "L6", "L9"));
            registerEcoTieredGroup(out, neMbCls, modId, modName, "eco_workstation", "ECO 大型集成工作站",
                    new String[]{"LARGE_INTEGRATED_WORKING_STATION", "SMART_COOLING_WORKING_STATION"},
                    List.of("标准", "智能冷却"));
        } catch (Throwable t) {
            Ae2Toolkit.LOGGER.debug("[ae2toolkit] Official NEMultiBlocks reflection failed, using fallback: {}", t.toString());
            registerNeoEcoFallback(out, modId, modName);
        }
    }

    private static void registerEcoTieredGroup(
            Map<ResourceLocation, MultiblockBlueprint> out,
            Class<?> neMbCls,
            String modId,
            String modName,
            String path,
            String displayName,
            String[] fieldNames,
            List<String> labels
    ) {
        List<Object> defs = new ArrayList<>();
        List<String> validLabels = new ArrayList<>();
        int expandMin = 1;
        int expandMax = 15;
        for (int i = 0; i < fieldNames.length; i++) {
            Object def = readStaticField(neMbCls, fieldNames[i]);
            if (def != null) {
                defs.add(def);
                validLabels.add(labels.get(i));
                try {
                    int lo = (int) def.getClass().getMethod("getExpandMin").invoke(def);
                    int hi = (int) def.getClass().getMethod("getExpandMax").invoke(def);
                    expandMin = Math.max(0, lo);
                    expandMax = Math.max(expandMin, hi);
                } catch (Throwable ignored) {
                    // keep defaults
                }
            }
        }
        if (defs.isEmpty()) {
            return;
        }

        List<BlueprintConfig.ParamDef> schema = new ArrayList<>();
        if (defs.size() > 1) {
            schema.add(BlueprintConfig.ParamDef.choice("tier", "等级/模式", 0, validLabels));
        }
        if (expandMax > expandMin) {
            int defaultLen = Math.min(expandMax, Math.max(expandMin, Math.min(3, expandMax)));
            schema.add(BlueprintConfig.ParamDef.intRange("length", "扩展长度", defaultLen, expandMin, expandMax, 1));
        }

        ResourceLocation id = ResourceLocation.fromNamespaceAndPath(modId, path);
        final int fixedMin = expandMin;
        register(out, new Entry(id, List.copyOf(schema), cfg -> {
            try {
                int tierIdx = cfg.getOrDefault("tier", 0);
                Object def = defs.get(Math.max(0, Math.min(defs.size() - 1, tierIdx)));
                int repeats = cfg.getOrDefault("length", fixedMin);
                List<?> planned = (List<?>) def.getClass().getMethod("requirements", int.class).invoke(def, repeats);
                if (planned == null || planned.isEmpty()) {
                    return null;
                }
                List<MultiblockBlueprint.BlockEntry> entries = new ArrayList<>(planned.size());
                for (Object pb : planned) {
                    BlockPos pos = (BlockPos) pb.getClass().getMethod("relativePos").invoke(pb);
                    BlockState st = (BlockState) pb.getClass().getMethod("targetState").invoke(pb);
                    if (pos != null && st != null && !st.isAir()) {
                        entries.add(new MultiblockBlueprint.BlockEntry(pos, st));
                    }
                }
                if (entries.isEmpty()) return null;

                ItemStack icon = ItemStack.EMPTY;
                Object ownerObj = def.getClass().getMethod("getOwner").invoke(def);
                if (ownerObj instanceof Holder<?> holder && holder.value() instanceof Block b) {
                    icon = new ItemStack(b);
                }
                return new MultiblockBlueprint(
                        id, modId, modName, displayName, icon, "neoecoae", entries, List.copyOf(schema), cfg
                );
            } catch (Throwable ignored) {
                return null;
            }
        }));
    }

    private static void registerNeoEcoFallback(Map<ResourceLocation, MultiblockBlueprint> out, String modId, String modName) {
        Block casing = findBlock("neoecoae:storage_casing");
        Block iface = findBlock("neoecoae:storage_interface");
        Block drive = findBlock("neoecoae:eco_drive");
        Block vent = findBlock("neoecoae:storage_vent");
        if (casing == null || iface == null || drive == null || vent == null) return;
        List<BlueprintConfig.ParamDef> schema = List.of(
                BlueprintConfig.ParamDef.intRange("length", "扩展长度", 3, 1, 15, 1)
        );
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath(modId, "eco_storage");
        register(out, new Entry(id, schema, cfg -> {
            int len = cfg.get("length");
            int sx = len + 2;
            List<MultiblockBlueprint.BlockEntry> list = new ArrayList<>();
            for (int y = 0; y < 3; y++) {
                for (int z = 0; z < 3; z++) {
                    for (int x = 0; x < sx; x++) {
                        BlockState st = casing.defaultBlockState();
                        if (y == 1 && z == 0 && x == 1) st = withFacing(iface, Direction.NORTH);
                        else if (y == 1 && z == 1 && x >= 1 && x <= len) st = withFacing(drive, Direction.NORTH);
                        else if (y == 2 && z == 1 && x >= 1 && x <= len) st = vent.defaultBlockState();
                        list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), st));
                    }
                }
            }
            return new MultiblockBlueprint(id, modId, modName, "ECO 存储系统", new ItemStack(drive), "neoecoae", list, schema, cfg);
        }));
    }

    // =========================================================================
    // 4. 扩展 AE 组装矩阵（自定义尺寸 + 样板核心/速度核心配置）
    // =========================================================================
    private static void registerExtendedAeConfigurable(Map<ResourceLocation, MultiblockBlueprint> out) {
        Block frame = findBlock("extendedae:assembler_matrix_frame");
        Block wall = findBlock("extendedae:assembler_matrix_wall");
        Block glass = findBlock("extendedae:assembler_matrix_glass");
        Block pattern = findBlock("extendedae:assembler_matrix_pattern");
        Block crafter = findBlock("extendedae:assembler_matrix_crafter");
        Block speed = findBlock("extendedae:assembler_matrix_speed");
        if (frame == null || wall == null || glass == null || pattern == null || crafter == null || speed == null) {
            return;
        }
        List<BlueprintConfig.ParamDef> schema = List.of(
                BlueprintConfig.ParamDef.intRange("size", "边长", 5, 3, 7, 1),
                BlueprintConfig.ParamDef.intRange("pattern_cores", "样板核心", 9, 1, 64, 1),
                BlueprintConfig.ParamDef.intRange("speed_cores", "速度核心", 5, 0, 5, 1)
        );
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath("extendedae", "assembler_matrix");
        register(out, new Entry(id, schema, cfg -> {
            int size = cfg.get("size");
            int wantPat = cfg.get("pattern_cores");
            int wantSpd = cfg.get("speed_cores");
            int placedPat = 0, placedSpd = 0;
            List<MultiblockBlueprint.BlockEntry> list = new ArrayList<>();
            for (int y = 0; y < size; y++) {
                for (int z = 0; z < size; z++) {
                    for (int x = 0; x < size; x++) {
                        int edges = (x == 0 || x == size - 1 ? 1 : 0)
                                + (y == 0 || y == size - 1 ? 1 : 0)
                                + (z == 0 || z == size - 1 ? 1 : 0);
                        BlockState st;
                        if (edges >= 2) {
                            st = frame.defaultBlockState();
                        } else if (edges == 1) {
                            st = (y == 0 || y == size - 1) ? wall.defaultBlockState() : glass.defaultBlockState();
                        } else if (placedPat < wantPat) {
                            st = pattern.defaultBlockState();
                            placedPat++;
                        } else if (placedSpd < wantSpd) {
                            st = speed.defaultBlockState();
                            placedSpd++;
                        } else {
                            st = crafter.defaultBlockState();
                        }
                        list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), st));
                    }
                }
            }
            return new MultiblockBlueprint(
                    id, "extendedae", MultiblockCatalog.resolveModDisplayName("extendedae"),
                    "组装矩阵", new ItemStack(crafter), "", list, schema, cfg
            );
        }));
    }

    // =========================================================================
    // 5. 高级 AE 量子计算机（实时读取 AAEConfig 限额，防止多线程/纠缠器超限导致无法成型！）
    // =========================================================================
    private static void registerAdvancedAeConfigurable(Map<ResourceLocation, MultiblockBlueprint> out) {
        Block structure = findBlock("advanced_ae:quantum_structure");
        Block core = findBlock("advanced_ae:quantum_core");
        Block storage128 = findBlock("advanced_ae:quantum_storage_128");
        Block storage256 = findBlock("advanced_ae:quantum_storage_256");
        Block accel = findBlock("advanced_ae:quantum_accelerator");
        Block threader = findBlock("advanced_ae:quantum_multi_threader");
        Block entangler = findBlock("advanced_ae:data_entangler");
        if (structure == null || core == null || accel == null || threader == null || (storage128 == null && storage256 == null)) {
            return;
        }
        // 读取整合包 AAEConfig 实际允许的最大尺寸、多线程核心上限、数据纠缠器上限（默认 7 / 1 / 1）
        int maxSize = 7;
        int maxThreaders = 1;
        int maxEntanglers = 1;
        try {
            Class<?> cfgCls = Class.forName("net.pedroksl.advanced_ae.common.definitions.AAEConfig");
            Object inst = cfgCls.getMethod("instance").invoke(null);
            if (inst != null) {
                maxSize = Math.max(3, Math.min(12, ((Number) cfgCls.getMethod("getQuantumComputerMaxSize").invoke(inst)).intValue()));
                maxThreaders = Math.max(0, Math.min(8, ((Number) cfgCls.getMethod("getQuantumComputerMaxMultiThreaders").invoke(inst)).intValue()));
                maxEntanglers = Math.max(0, Math.min(8, ((Number) cfgCls.getMethod("getQuantumComputermaxDataEntanglers").invoke(inst)).intValue()));
            }
        } catch (Throwable ignored) {
            // 使用默认安全限额（7 / 1 / 1）
        }

        List<Block> storages = new ArrayList<>();
        List<String> storageNames = new ArrayList<>();
        if (storage128 != null) { storages.add(storage128); storageNames.add("128M"); }
        if (storage256 != null) { storages.add(storage256); storageNames.add("256M"); }

        List<BlueprintConfig.ParamDef> schema = new ArrayList<>();
        schema.add(BlueprintConfig.ParamDef.intRange("size", "边长", Math.min(5, maxSize), 3, maxSize, 1));
        schema.add(BlueprintConfig.ParamDef.choice("storage", "量子存储", storages.size() - 1, storageNames));
        schema.add(BlueprintConfig.ParamDef.intRange("threaders", "多线程核心", Math.min(1, maxThreaders), 0, Math.max(1, maxThreaders), 1));
        if (entangler != null) {
            schema.add(BlueprintConfig.ParamDef.intRange("entanglers", "数据纠缠器", Math.min(1, maxEntanglers), 0, Math.max(1, maxEntanglers), 1));
        }

        final int cappedMaxThreaders = maxThreaders;
        final int cappedMaxEntanglers = maxEntanglers;
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath("advanced_ae", "quantum_computer");
        register(out, new Entry(id, List.copyOf(schema), cfg -> {
            int size = cfg.get("size");
            int mid = size / 2;
            Block storageB = storages.get(cfg.get("storage"));
            // 严格遵守服务端 AAEConfig 限额，确保 100% 成型！
            int wantThr = Math.min(cfg.getOrDefault("threaders", 1), cappedMaxThreaders);
            int wantEnt = (entangler != null) ? Math.min(cfg.getOrDefault("entanglers", 1), cappedMaxEntanglers) : 0;
            int placedThr = 0;
            int placedEnt = 0;
            boolean placedStorage = false;
            List<MultiblockBlueprint.BlockEntry> list = new ArrayList<>();
            for (int y = 0; y < size; y++) {
                for (int z = 0; z < size; z++) {
                    for (int x = 0; x < size; x++) {
                        boolean shell = (x == 0 || x == size - 1 || y == 0 || y == size - 1 || z == 0 || z == size - 1);
                        BlockState st;
                        if (shell) {
                            st = structure.defaultBlockState();
                        } else if (x == mid && y == mid && z == mid) {
                            st = core.defaultBlockState();
                        } else if (y == 1) {
                            st = storageB.defaultBlockState();
                            placedStorage = true;
                        } else if (!placedStorage) {
                            // 3×3×3 时内部只有 1 格且给了 core；>=4×4×4 保证至少有 1 块量子存储
                            st = storageB.defaultBlockState();
                            placedStorage = true;
                        } else if (placedEnt < wantEnt && entangler != null) {
                            st = entangler.defaultBlockState();
                            placedEnt++;
                        } else if (placedThr < wantThr) {
                            st = threader.defaultBlockState();
                            placedThr++;
                        } else {
                            st = accel.defaultBlockState();
                        }
                        list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), st));
                    }
                }
            }
            return new MultiblockBlueprint(
                    id, "advanced_ae", MultiblockCatalog.resolveModDisplayName("advanced_ae"),
                    "量子计算机", new ItemStack(core), "advanced_ae_quantum", list, List.copyOf(schema), cfg
            );
        }));
    }

    // =========================================================================
    // 1.3 AE2 更多机器 (ae2mm) — 环子量（反转量子环）& AE 通用工厂
    // =========================================================================
    private static void registerAe2MoreMachines(Map<ResourceLocation, MultiblockBlueprint> out) {
        if (!ModList.get().isLoaded("ae2mm")) {
            return;
        }
        String modId = "ae2mm";
        String modName = MultiblockCatalog.resolveModDisplayName(modId);

        // 1.3a 环子量（ReverseQuantumCluster）：与 AE2 原版量子环相反——中心为量子环，外圈 8 格为量子链接仓！
        Block qRing = findBlock("ae2:quantum_ring");
        Block qLink = findBlock("ae2:quantum_link");
        if (qRing != null && qLink != null) {
            List<MultiblockBlueprint.BlockEntry> list = new ArrayList<>(9);
            for (int y = 0; y < 3; y++) {
                for (int x = 0; x < 3; x++) {
                    Block b = (x == 1 && y == 1) ? qRing : qLink;
                    list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, 0), b.defaultBlockState()));
                }
            }
            ResourceLocation id = ResourceLocation.fromNamespaceAndPath(modId, "reverse_quantum_ring");
            out.putIfAbsent(id, new MultiblockBlueprint(
                    id, modId, modName, "环子量 (反转量子环 3×3×1)", new ItemStack(qLink), "ae2_quantum", list
            ));
        }

        // 1.3b AE 通用工厂（FactoryStructure.definition() — 严格使用 Cell.placementState(0) 还原全部控制器/样板总成朝向及楼梯/半砖/活板门等完整 BlockState！）
        try {
            Class<?> fsCls = Class.forName("com.appliedmoremachines.factory.FactoryStructure");
            Object def = fsCls.getMethod("definition").invoke(null);
            if (def != null) {
                List<?> cells = (List<?>) fsCls.getMethod("cells").invoke(def);
                List<?> optPats = (List<?>) fsCls.getMethod("optionalPatternOffsets").invoke(def);
                Direction front = Direction.SOUTH;
                try {
                    Object fObj = fsCls.getMethod("front").invoke(def);
                    if (fObj instanceof Direction d) {
                        front = d;
                    }
                } catch (Throwable ignored) {
                    // default SOUTH
                }
                Block patBlock = findBlock("ae2mm:ae_factory_pattern");
                if (patBlock == null) {
                    ResourceLocation patRl = (ResourceLocation) readStaticField(fsCls, "PATTERN");
                    if (patRl != null) patBlock = findBlock(patRl.toString());
                }
                if (patBlock == null) {
                    patBlock = findBlock("ae2mm:factory_pattern");
                }
                ResourceLocation ctrlRl = (ResourceLocation) readStaticField(fsCls, "CONTROLLER");
                Block ctrlBlock = ctrlRl != null ? findBlock(ctrlRl.toString()) : findBlock("ae2mm:ae_factory_controller");
                if (cells != null && !cells.isEmpty()) {
                    int maxOpt = (optPats != null && patBlock != null) ? optPats.size() : 0;
                    List<BlueprintConfig.ParamDef> schema = maxOpt > 0
                            ? List.of(BlueprintConfig.ParamDef.intRange("opt_patterns", "扩展样板槽", Math.min(4, maxOpt), 0, maxOpt, 1))
                            : List.of();
                    final Block finalPat = patBlock;
                    final Block finalCtrl = ctrlBlock;
                    final Direction finalFront = front;
                    ResourceLocation id = ResourceLocation.fromNamespaceAndPath(modId, "universal_factory");
                    register(out, new Entry(id, schema, cfg -> {
                        try {
                            Map<BlockPos, BlockState> map = new LinkedHashMap<>();
                            for (Object c : cells) {
                                try {
                                    if (Boolean.TRUE.equals(c.getClass().getMethod("generated").invoke(c))) {
                                        continue; // 跳过自动生成的边界占位块
                                    }
                                } catch (Throwable ignored) {
                                    // ignore
                                }
                                BlockPos pos = null;
                                BlockState st = null;
                                try { pos = (BlockPos) c.getClass().getMethod("offset").invoke(c); } catch (Throwable ignored) {}
                                if (pos == null) try { pos = (BlockPos) c.getClass().getMethod("pos").invoke(c); } catch (Throwable ignored) {}
                                // 优先调用官方 Cell.placementState(0)，保留控制器/样板朝向及楼梯/半砖/活板门/梯子/玻璃板等全部属性！
                                try {
                                    st = (BlockState) c.getClass().getMethod("placementState", int.class).invoke(c, 0);
                                } catch (Throwable ignored) {
                                    // fallback below
                                }
                                if (st == null) {
                                    try { st = (BlockState) c.getClass().getMethod("state").invoke(c); } catch (Throwable ignored) {}
                                }
                                if (st == null) {
                                    try {
                                        Object blkId = c.getClass().getMethod("block").invoke(c);
                                        if (blkId instanceof ResourceLocation rl) {
                                            Block b = findBlock(rl.toString());
                                            if (b != null) st = b.defaultBlockState();
                                        } else if (blkId instanceof Block b) {
                                            st = b.defaultBlockState();
                                        }
                                    } catch (Throwable ignored) {}
                                }
                                if (pos != null && st != null && !st.isAir()) {
                                    map.put(pos, st);
                                }
                            }
                            int wantOpt = cfg.getOrDefault("opt_patterns", 0);
                            if (optPats != null && finalPat != null && wantOpt > 0) {
                                BlockState optPatState = withFacing(finalPat, finalFront);
                                for (int i = 0; i < Math.min(wantOpt, optPats.size()); i++) {
                                    if (optPats.get(i) instanceof BlockPos p) {
                                        map.put(p, optPatState);
                                    }
                                }
                            }
                            if (map.isEmpty()) return null;
                            List<MultiblockBlueprint.BlockEntry> entries = new ArrayList<>(map.size());
                            for (Map.Entry<BlockPos, BlockState> e : map.entrySet()) {
                                entries.add(new MultiblockBlueprint.BlockEntry(e.getKey(), e.getValue()));
                            }
                            return new MultiblockBlueprint(
                                    id, modId, modName, "AE 通用工厂",
                                    finalCtrl != null ? new ItemStack(finalCtrl) : ItemStack.EMPTY,
                                    "ae2mm_factory", entries, schema, cfg
                            );
                        } catch (Throwable ignored) {
                            return null;
                        }
                    }));
                }
            }
        } catch (Throwable t) {
            Ae2Toolkit.LOGGER.debug("[ae2toolkit] AE2MM FactoryStructure skipped: {}", t.toString());
        }
    }

    // =========================================================================
    // 1.35 AE2 时空科技 (ae2ts) — 递归时间熵阵列 & 宇宙之眼
    // =========================================================================
    private static void registerAe2TimeSpace(Map<ResourceLocation, MultiblockBlueprint> out) {
        if (!ModList.get().isLoaded("ae2ts")) {
            return;
        }
        String modId = "ae2ts";
        String modName = MultiblockCatalog.resolveModDisplayName(modId);

        // 递归时间熵阵列（cells() 为相对时间访问端口 (0,0,0) 朝向 UP 的偏移列表，需补齐原点处的访问端口控制器）
        try {
            Class<?> cls = Class.forName("org.ae2ts.ae2ts.block.RecursiveTimeEntropyBlueprint");
            List<?> cells = (List<?>) cls.getMethod("cells").invoke(null);
            if (cells != null && !cells.isEmpty()) {
                Map<BlockPos, BlockState> map = new LinkedHashMap<>(cells.size() + 1);
                Block accessPort = findBlock("ae2ts:time_cube_access_port");
                ItemStack icon = accessPort != null ? new ItemStack(accessPort) : ItemStack.EMPTY;
                if (accessPort != null) {
                    map.put(BlockPos.ZERO, withFacing(accessPort, Direction.UP));
                }
                for (Object c : cells) {
                    BlockPos pos = (BlockPos) c.getClass().getMethod("offset").invoke(c);
                    Block b = (Block) c.getClass().getMethod("block").invoke(c);
                    if (pos != null && b != null && b != Blocks.AIR) {
                        BlockState st = b.defaultBlockState();
                        if (pos.equals(BlockPos.ZERO)) {
                            st = withFacing(b, Direction.UP);
                        }
                        map.put(pos, st);
                        if (icon.isEmpty()) icon = new ItemStack(b);
                    }
                }
                if (!map.isEmpty()) {
                    List<MultiblockBlueprint.BlockEntry> entries = new ArrayList<>(map.size());
                    for (Map.Entry<BlockPos, BlockState> e : map.entrySet()) {
                        entries.add(new MultiblockBlueprint.BlockEntry(e.getKey(), e.getValue()));
                    }
                    ResourceLocation id = ResourceLocation.fromNamespaceAndPath(modId, "recursive_time_entropy_array");
                    out.putIfAbsent(id, new MultiblockBlueprint(id, modId, modName, "递归时间熵阵列", icon, "ae2ts", entries));
                }
            }
        } catch (Throwable t) {
            Ae2Toolkit.LOGGER.debug("[ae2toolkit] AE2TS RecursiveTimeEntropyBlueprint skipped: {}", t.toString());
        }

        // 宇宙之眼
        try {
            Class<?> cls = Class.forName("org.ae2ts.ae2ts.cosmiceye.CosmicEyeStructure");
            List<?> cells = (List<?>) cls.getMethod("cells").invoke(null);
            if (cells != null && !cells.isEmpty()) {
                List<MultiblockBlueprint.BlockEntry> entries = new ArrayList<>(cells.size());
                ItemStack icon = ItemStack.EMPTY;
                for (Object c : cells) {
                    int x = (int) c.getClass().getMethod("x").invoke(c);
                    int y = (int) c.getClass().getMethod("y").invoke(c);
                    int depth = (int) c.getClass().getMethod("depth").invoke(c);
                    BlockState st = (BlockState) c.getClass().getMethod("state").invoke(c);
                    boolean isCore = Boolean.TRUE.equals(c.getClass().getMethod("core").invoke(c));
                    if (st != null && !st.isAir()) {
                        entries.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, depth), st));
                        if (isCore) icon = new ItemStack(st.getBlock());
                    }
                }
                if (!entries.isEmpty()) {
                    ResourceLocation id = ResourceLocation.fromNamespaceAndPath(modId, "cosmic_eye");
                    out.putIfAbsent(id, new MultiblockBlueprint(id, modId, modName, "宇宙之眼", icon, "ae2ts", entries));
                }
            }
        } catch (Throwable t) {
            Ae2Toolkit.LOGGER.debug("[ae2toolkit] AE2TS CosmicEyeStructure skipped: {}", t.toString());
        }
    }

    // =========================================================================
    // 6. 通用机械（自定义尺寸：热力蒸馏塔 / 动态储罐 / 热力锅炉 / 感应矩阵 / 裂变堆 / 工业涡轮）
    // =========================================================================
    private static void registerMekanismConfigurable(Map<ResourceLocation, MultiblockBlueprint> out) {
        // 6a. 热力蒸馏塔（高度 3..18）
        Block evBlock = findBlock("mekanism:thermal_evaporation_block");
        Block evCtrl = findBlock("mekanism:thermal_evaporation_controller");
        Block evValve = findBlock("mekanism:thermal_evaporation_valve");
        Block sGlass = findBlock("mekanism:structural_glass");
        if (evBlock != null && evCtrl != null && evValve != null && sGlass != null) {
            List<BlueprintConfig.ParamDef> schema = List.of(
                    BlueprintConfig.ParamDef.intRange("height", "高度", 4, 3, 18, 1),
                    BlueprintConfig.ParamDef.intRange("valves", "蒸馏阀门", 2, 1, 8, 1)
            );
            ResourceLocation id = ResourceLocation.fromNamespaceAndPath("mekanism", "thermal_evaporation");
            register(out, new Entry(id, schema, cfg -> {
                int h = cfg.get("height");
                int wantValves = cfg.get("valves");
                int placedValves = 0;
                List<MultiblockBlueprint.BlockEntry> list = new ArrayList<>();
                for (int y = 0; y < h; y++) {
                    for (int z = 0; z < 4; z++) {
                        for (int x = 0; x < 4; x++) {
                            boolean border = (x == 0 || x == 3 || z == 0 || z == 3);
                            if (y == 0) list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), evBlock.defaultBlockState()));
                            else if (border) {
                                boolean corner = (x == 0 || x == 3) && (z == 0 || z == 3);
                                BlockState st;
                                if (y == 1 && z == 0 && x == 1) st = withFacing(evCtrl, Direction.NORTH);
                                else if (!corner && y < h - 1 && (z == 0 || z == 3) && placedValves < wantValves) {
                                    st = evValve.defaultBlockState();
                                    placedValves++;
                                } else if (!corner && y < h - 1) st = sGlass.defaultBlockState();
                                else st = evBlock.defaultBlockState();
                                list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), st));
                            }
                        }
                    }
                }
                return new MultiblockBlueprint(id, "mekanism", MultiblockCatalog.resolveModDisplayName("mekanism"),
                        "热力蒸馏塔", new ItemStack(evCtrl), "", list, schema, cfg);
            }));
        }

        // 6b. 动态储罐（宽 × 高 × 深 + 阀门数）
        Block dtTank = findBlock("mekanism:dynamic_tank");
        Block dtValve = findBlock("mekanism:dynamic_valve");
        if (dtTank != null && dtValve != null && sGlass != null) {
            List<BlueprintConfig.ParamDef> schema = List.of(
                    BlueprintConfig.ParamDef.intRange("sx", "宽 X", 5, 3, 18, 1),
                    BlueprintConfig.ParamDef.intRange("sy", "高 Y", 5, 3, 18, 1),
                    BlueprintConfig.ParamDef.intRange("sz", "深 Z", 5, 3, 18, 1),
                    BlueprintConfig.ParamDef.intRange("ports", "阀门数量", 2, 1, 8, 1)
            );
            ResourceLocation id = ResourceLocation.fromNamespaceAndPath("mekanism", "dynamic_tank");
            register(out, new Entry(id, schema, cfg -> buildHollowBoxBlueprint(
                    id, "mekanism", "动态储罐", cfg.get("sx"), cfg.get("sy"), cfg.get("sz"),
                    dtTank, sGlass, dtValve, dtValve, null, cfg.get("ports"), schema, cfg
            )));
        }

        // 6c. 热力锅炉
        Block bCasing = findBlock("mekanism:boiler_casing");
        Block bValve = findBlock("mekanism:boiler_valve");
        Block bHeater = findBlock("mekanism:superheating_element");
        Block bDisp = findBlock("mekanism:pressure_disperser");
        if (bCasing != null && bValve != null && sGlass != null && bHeater != null && bDisp != null) {
            List<BlueprintConfig.ParamDef> schema = List.of(
                    BlueprintConfig.ParamDef.intRange("size", "底边长", 5, 3, 18, 1),
                    BlueprintConfig.ParamDef.intRange("height", "高度", 5, 4, 18, 1),
                    BlueprintConfig.ParamDef.intRange("valves", "锅炉阀门", 3, 2, 8, 1)
            );
            ResourceLocation id = ResourceLocation.fromNamespaceAndPath("mekanism", "thermoelectric_boiler");
            register(out, new Entry(id, schema, cfg -> {
                int s = cfg.get("size"), h = cfg.get("height"), wantValves = cfg.get("valves");
                int placedValves = 0;
                List<MultiblockBlueprint.BlockEntry> list = new ArrayList<>();
                for (int y = 0; y < h; y++) {
                    for (int z = 0; z < s; z++) {
                        for (int x = 0; x < s; x++) {
                            int edges = (x == 0 || x == s - 1 ? 1 : 0) + (y == 0 || y == h - 1 ? 1 : 0) + (z == 0 || z == s - 1 ? 1 : 0);
                            if (edges >= 2) list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), bCasing.defaultBlockState()));
                            else if (edges == 1) {
                                if (y == 1 && (z == 0 || z == s - 1) && placedValves < wantValves) {
                                    list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), bValve.defaultBlockState()));
                                    placedValves++;
                                } else if (y == 0 || y == h - 1) list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), bCasing.defaultBlockState()));
                                else list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), sGlass.defaultBlockState()));
                            } else if (y == 1) list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), bHeater.defaultBlockState()));
                            else if (y == 2) list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), bDisp.defaultBlockState()));
                        }
                    }
                }
                return new MultiblockBlueprint(id, "mekanism", MultiblockCatalog.resolveModDisplayName("mekanism"),
                        "热力锅炉", new ItemStack(bCasing), "", list, schema, cfg);
            }));
        }

        // 6d. 感应矩阵
        Block indCasing = findBlock("mekanism:induction_casing");
        Block indPort = findBlock("mekanism:induction_port");
        Block indCell = findBlock("mekanism:basic_induction_cell");
        if (indCasing != null && indPort != null && sGlass != null && indCell != null) {
            List<BlueprintConfig.ParamDef> schema = List.of(
                    BlueprintConfig.ParamDef.intRange("size", "底边长", 5, 3, 18, 1),
                    BlueprintConfig.ParamDef.intRange("height", "高度", 5, 3, 18, 1),
                    BlueprintConfig.ParamDef.intRange("ports", "感应端口", 2, 1, 8, 1)
            );
            ResourceLocation id = ResourceLocation.fromNamespaceAndPath("mekanism", "induction_matrix");
            register(out, new Entry(id, schema, cfg -> buildHollowBoxBlueprint(
                    id, "mekanism", "感应矩阵", cfg.get("size"), cfg.get("height"), cfg.get("size"),
                    indCasing, sGlass, indPort, indPort, indCell, cfg.get("ports"), schema, cfg
            )));
        }

        // 6e. 裂变反应堆
        Block fCasing = findBlock("mekanismgenerators:fission_reactor_casing");
        Block fGlass = findBlock("mekanismgenerators:reactor_glass");
        Block fPort = findBlock("mekanismgenerators:fission_reactor_port");
        Block fFuel = findBlock("mekanismgenerators:fission_fuel_assembly");
        Block fRod = findBlock("mekanismgenerators:control_rod_assembly");
        if (fCasing != null && fGlass != null && fPort != null && fFuel != null && fRod != null) {
            List<BlueprintConfig.ParamDef> schema = List.of(
                    BlueprintConfig.ParamDef.intRange("size", "底边长", 5, 3, 18, 1),
                    BlueprintConfig.ParamDef.intRange("height", "高度", 5, 4, 18, 1),
                    BlueprintConfig.ParamDef.intRange("ports", "反应堆端口", 4, 2, 8, 1)
            );
            ResourceLocation id = ResourceLocation.fromNamespaceAndPath("mekanismgenerators", "fission_reactor");
            register(out, new Entry(id, schema, cfg -> {
                int s = cfg.get("size"), h = cfg.get("height"), wantPorts = cfg.get("ports");
                int placedPorts = 0;
                List<MultiblockBlueprint.BlockEntry> list = new ArrayList<>();
                for (int y = 0; y < h; y++) {
                    for (int z = 0; z < s; z++) {
                        for (int x = 0; x < s; x++) {
                            int edges = (x == 0 || x == s - 1 ? 1 : 0) + (y == 0 || y == h - 1 ? 1 : 0) + (z == 0 || z == s - 1 ? 1 : 0);
                            if (edges >= 2) list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), fCasing.defaultBlockState()));
                            else if (edges == 1) {
                                if (y == 1 && (z == 0 || z == s - 1) && placedPorts < wantPorts) {
                                    list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), fPort.defaultBlockState()));
                                    placedPorts++;
                                } else if (y == 0 || y == h - 1) list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), fCasing.defaultBlockState()));
                                else list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), fGlass.defaultBlockState()));
                            } else if (((x + z) & 1) == 0) {
                                if (y == h - 2) list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), fRod.defaultBlockState()));
                                else if (y >= 1 && y < h - 2) list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), fFuel.defaultBlockState()));
                            }
                        }
                    }
                }
                return new MultiblockBlueprint(id, "mekanismgenerators", MultiblockCatalog.resolveModDisplayName("mekanismgenerators"),
                        "裂变反应堆", new ItemStack(fCasing), "", list, schema, cfg);
            }));
        }

        // 6f. 工业涡轮机（奇数底边 5..17，高度 5..18 + 阀门数）
        Block tCasing = findBlock("mekanismgenerators:turbine_casing");
        Block tValve = findBlock("mekanismgenerators:turbine_valve");
        Block tVent = findBlock("mekanismgenerators:turbine_vent");
        Block tRotor = findBlock("mekanismgenerators:turbine_rotor");
        Block tComplex = findBlock("mekanismgenerators:rotational_complex");
        Block tCoil = findBlock("mekanismgenerators:electromagnetic_coil");
        if (tCasing != null && tValve != null && tVent != null && sGlass != null && tRotor != null && tComplex != null && bDisp != null && tCoil != null) {
            List<BlueprintConfig.ParamDef> schema = List.of(
                    BlueprintConfig.ParamDef.intRange("size", "底边(奇数)", 5, 5, 17, 2),
                    BlueprintConfig.ParamDef.intRange("height", "高度", 7, 5, 18, 1),
                    BlueprintConfig.ParamDef.intRange("valves", "涡轮阀门", 2, 1, 8, 1)
            );
            ResourceLocation id = ResourceLocation.fromNamespaceAndPath("mekanismgenerators", "industrial_turbine");
            register(out, new Entry(id, schema, cfg -> {
                int s = cfg.get("size"), h = cfg.get("height"), wantValves = cfg.get("valves");
                int placedValves = 0;
                int cx = s / 2, cz = s / 2;
                int complexY = h - 3;
                List<MultiblockBlueprint.BlockEntry> list = new ArrayList<>();
                for (int y = 0; y < h; y++) {
                    for (int z = 0; z < s; z++) {
                        for (int x = 0; x < s; x++) {
                            int edges = (x == 0 || x == s - 1 ? 1 : 0) + (y == 0 || y == h - 1 ? 1 : 0) + (z == 0 || z == s - 1 ? 1 : 0);
                            if (edges >= 2) list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), tCasing.defaultBlockState()));
                            else if (edges == 1) {
                                if (y == 0) list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), tCasing.defaultBlockState()));
                                else if (y == h - 1 || y >= complexY + 1) list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), tVent.defaultBlockState()));
                                else if (y == 1 && (z == 0 || z == s - 1) && placedValves < wantValves) {
                                    list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), tValve.defaultBlockState()));
                                    placedValves++;
                                } else list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), sGlass.defaultBlockState()));
                            } else {
                                if (x == cx && z == cz && y >= 1 && y < complexY) list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), tRotor.defaultBlockState()));
                                else if (y == complexY) list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), (x == cx && z == cz) ? tComplex.defaultBlockState() : bDisp.defaultBlockState()));
                                else if (y == complexY + 1 && Math.abs(x - cx) + Math.abs(z - cz) <= 1) list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), tCoil.defaultBlockState()));
                            }
                        }
                    }
                }
                return new MultiblockBlueprint(id, "mekanismgenerators", MultiblockCatalog.resolveModDisplayName("mekanismgenerators"),
                        "工业涡轮机", new ItemStack(tComplex), "", list, schema, cfg);
            }));
        }
    }

    // =========================================================================
    // 7. 极限反应堆（基础/强化切换 + 自定义尺寸）
    // =========================================================================
    private static void registerBigReactorsConfigurable(Map<ResourceLocation, MultiblockBlueprint> out) {
        Block basicCasing = findBlock("bigreactors:basic_reactorcasing");
        Block reinfCasing = findBlock("bigreactors:reinforced_reactorcasing");
        if (basicCasing == null && reinfCasing == null) return;
        List<String> prefixes = new ArrayList<>();
        List<String> tierLabels = new ArrayList<>();
        if (basicCasing != null) { prefixes.add("basic"); tierLabels.add("基础"); }
        if (reinfCasing != null) { prefixes.add("reinforced"); tierLabels.add("强化"); }

        List<BlueprintConfig.ParamDef> schema = List.of(
                BlueprintConfig.ParamDef.choice("tier", "等级", Math.min(1, prefixes.size() - 1), tierLabels),
                BlueprintConfig.ParamDef.intRange("size", "底边长", 5, 3, 11, 1),
                BlueprintConfig.ParamDef.intRange("height", "高度", 5, 3, 11, 1)
        );
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath("bigreactors", "reactor");
        register(out, new Entry(id, schema, cfg -> {
            String pfx = prefixes.get(cfg.get("tier"));
            Block casing = findBlock("bigreactors:" + pfx + "_reactorcasing");
            Block glass = findBlock("bigreactors:" + pfx + "_reactorglass");
            Block ctrl = findBlock("bigreactors:" + pfx + "_reactorcontroller");
            Block power = findBlock("bigreactors:" + pfx + "_reactorpowertapfe_active");
            Block access = findBlock("bigreactors:" + pfx + "_reactorsolidaccessport");
            Block fuel = findBlock("bigreactors:" + pfx + "_reactorfuelrod");
            Block rod = findBlock("bigreactors:" + pfx + "_reactorcontrolrod");
            if (casing == null || glass == null || ctrl == null || power == null || access == null || fuel == null || rod == null) {
                return null;
            }
            int s = cfg.get("size"), h = cfg.get("height"), mid = s / 2;
            List<MultiblockBlueprint.BlockEntry> list = new ArrayList<>();
            for (int y = 0; y < h; y++) {
                for (int z = 0; z < s; z++) {
                    for (int x = 0; x < s; x++) {
                        int edges = (x == 0 || x == s - 1 ? 1 : 0) + (y == 0 || y == h - 1 ? 1 : 0) + (z == 0 || z == s - 1 ? 1 : 0);
                        if (edges >= 2) list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), casing.defaultBlockState()));
                        else if (edges == 1) {
                            if (y == 1 && z == 0 && x == mid) list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), withFacing(ctrl, Direction.NORTH)));
                            else if (y == 1 && x == 0 && z == mid) list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), withFacing(power, Direction.WEST)));
                            else if (y == 1 && x == s - 1 && z == mid) list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), withFacing(access, Direction.EAST)));
                            else if (y == h - 1 && x == mid && z == mid) list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), rod.defaultBlockState()));
                            else if (y == 0 || y == h - 1) list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), casing.defaultBlockState()));
                            else list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), glass.defaultBlockState()));
                        } else if (x == mid && z == mid) {
                            list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), fuel.defaultBlockState()));
                        }
                    }
                }
            }
            return new MultiblockBlueprint(id, "bigreactors", MultiblockCatalog.resolveModDisplayName("bigreactors"),
                    "极限反应堆", new ItemStack(ctrl), "", list, schema, cfg);
        }));
    }

    // =========================================================================
    // 8. 气动工艺 压力室（自定义边长 3..5）
    // =========================================================================
    private static void registerPneumaticCraftConfigurable(Map<ResourceLocation, MultiblockBlueprint> out) {
        Block wall = findBlock("pneumaticcraft:pressure_chamber_wall");
        Block glass = findBlock("pneumaticcraft:pressure_chamber_glass");
        Block valve = findBlock("pneumaticcraft:pressure_chamber_valve");
        Block iface = findBlock("pneumaticcraft:pressure_chamber_interface");
        if (wall == null || glass == null || valve == null || iface == null) return;

        List<BlueprintConfig.ParamDef> schema = List.of(
                BlueprintConfig.ParamDef.intRange("size", "边长", 3, 3, 5, 1),
                BlueprintConfig.ParamDef.intRange("interfaces", "压力室接口", 2, 1, 4, 1)
        );
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath("pneumaticcraft", "pressure_chamber");
        register(out, new Entry(id, schema, cfg -> {
            int s = cfg.get("size");
            int wantIfaces = cfg.get("interfaces");
            int mid = s / 2;
            int placedIfaces = 0;
            List<MultiblockBlueprint.BlockEntry> list = new ArrayList<>();
            for (int y = 0; y < s; y++) {
                for (int z = 0; z < s; z++) {
                    for (int x = 0; x < s; x++) {
                        int edges = (x == 0 || x == s - 1 ? 1 : 0) + (y == 0 || y == s - 1 ? 1 : 0) + (z == 0 || z == s - 1 ? 1 : 0);
                        if (edges >= 2) {
                            list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), wall.defaultBlockState()));
                        } else if (edges == 1) {
                            if (y == 1 && z == 0 && x == mid) {
                                list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), withFacing(valve, Direction.NORTH)));
                            } else if (y == 1 && (z == 0 || z == s - 1) && placedIfaces < wantIfaces) {
                                // 第一个接口朝室内容器方向（输入 IMPORT），第二个接口朝室外方向（输出 EXPORT）
                                Direction ifaceDir = (z == 0)
                                        ? (placedIfaces % 2 == 0 ? Direction.SOUTH : Direction.NORTH)
                                        : (placedIfaces % 2 == 0 ? Direction.NORTH : Direction.SOUTH);
                                list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), withFacing(iface, ifaceDir)));
                                placedIfaces++;
                            } else if (y == 0 || y == s - 1) {
                                list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), wall.defaultBlockState()));
                            } else {
                                list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), glass.defaultBlockState()));
                            }
                        }
                    }
                }
            }
            return new MultiblockBlueprint(id, "pneumaticcraft", MultiblockCatalog.resolveModDisplayName("pneumaticcraft"),
                    "压力室", new ItemStack(valve), "", list, schema, cfg);
        }));
    }

    private static MultiblockBlueprint buildHollowBoxBlueprint(
            ResourceLocation id, String modId, String name, int sx, int sy, int sz,
            Block casing, Block glass, Block ctrl, Block port, @Nullable Block interior,
            int portCount,
            List<BlueprintConfig.ParamDef> schema, Map<String, Integer> cfg
    ) {
        List<MultiblockBlueprint.BlockEntry> list = new ArrayList<>();
        int midX = sx / 2;
        int placedPorts = 0;
        for (int y = 0; y < sy; y++) {
            for (int z = 0; z < sz; z++) {
                for (int x = 0; x < sx; x++) {
                    int edges = (x == 0 || x == sx - 1 ? 1 : 0) + (y == 0 || y == sy - 1 ? 1 : 0) + (z == 0 || z == sz - 1 ? 1 : 0);
                    if (edges >= 2) {
                        list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), casing.defaultBlockState()));
                    } else if (edges == 1) {
                        if (y == 1 && z == 0 && x == midX) {
                            list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), withFacing(ctrl, Direction.NORTH)));
                        } else if (y == 1 && (z == 0 || z == sz - 1) && placedPorts < portCount) {
                            Direction outDir = (z == 0) ? Direction.NORTH : Direction.SOUTH;
                            list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), withFacing(port, outDir)));
                            placedPorts++;
                        } else if (y == 0 || y == sy - 1) {
                            list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), casing.defaultBlockState()));
                        } else {
                            list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), glass.defaultBlockState()));
                        }
                    } else if (interior != null && y == 1 && x == midX && z == sz / 2) {
                        list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), interior.defaultBlockState()));
                    }
                }
            }
        }
        return new MultiblockBlueprint(id, modId, MultiblockCatalog.resolveModDisplayName(modId),
                name, new ItemStack(ctrl), "", list, schema, cfg);
    }

    // =========================================================================
    // 11. 龙之进化 (draconicevolution) — 神龙反应堆（4× 反应堆稳定器 + 反应堆核心 + 能量注入器）
    // =========================================================================
    private static void registerDraconicEvolutionConfigurable(Map<ResourceLocation, MultiblockBlueprint> out) {
        if (!ModList.get().isLoaded("draconicevolution")) {
            return;
        }
        Block core = findBlock("draconicevolution:reactor_core");
        Block stabilizer = findBlock("draconicevolution:reactor_stabilizer");
        Block injector = findBlock("draconicevolution:reactor_injector");
        if (core == null || stabilizer == null || injector == null) {
            return;
        }
        // 官方 TileReactorCore.findComponents() 扫描距离 i ∈ [4..7]，默认 5 格（留足安全球体膨胀空间）
        List<BlueprintConfig.ParamDef> schema = List.of(
                BlueprintConfig.ParamDef.intRange("dist", "稳定器距离", 5, 4, 7, 1),
                BlueprintConfig.ParamDef.choice("injector_pos", "注入器位置", 0, List.of("底部", "顶部", "上下双注入"))
        );
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath("draconicevolution", "draconic_reactor");
        register(out, new Entry(id, schema, cfg -> {
            int d = cfg.get("dist");
            int injPos = cfg.get("injector_pos");
            boolean bottomInj = (injPos == 0 || injPos == 2);
            boolean topInj = (injPos == 1 || injPos == 2);
            int coreY = bottomInj ? d : 0;

            List<MultiblockBlueprint.BlockEntry> entries = new ArrayList<>(7);
            entries.add(new MultiblockBlueprint.BlockEntry(new BlockPos(d, coreY, d), core.defaultBlockState()));
            // 水平四向稳定器（围绕 Axis.Y，建造时自动设置 TileReactorComponent.facing 朝向核心并初始化）
            entries.add(new MultiblockBlueprint.BlockEntry(new BlockPos(0, coreY, d), stabilizer.defaultBlockState()));
            entries.add(new MultiblockBlueprint.BlockEntry(new BlockPos(d * 2, coreY, d), stabilizer.defaultBlockState()));
            entries.add(new MultiblockBlueprint.BlockEntry(new BlockPos(d, coreY, 0), stabilizer.defaultBlockState()));
            entries.add(new MultiblockBlueprint.BlockEntry(new BlockPos(d, coreY, d * 2), stabilizer.defaultBlockState()));
            if (bottomInj) {
                entries.add(new MultiblockBlueprint.BlockEntry(new BlockPos(d, 0, d), injector.defaultBlockState()));
            }
            if (topInj) {
                entries.add(new MultiblockBlueprint.BlockEntry(new BlockPos(d, coreY + d, d), injector.defaultBlockState()));
            }
            return new MultiblockBlueprint(
                    id,
                    "draconicevolution",
                    MultiblockCatalog.resolveModDisplayName("draconicevolution"),
                    "神龙反应堆",
                    new ItemStack(core),
                    "de_reactor",
                    entries,
                    schema,
                    cfg
            );
        }));
    }

    @Nullable
    private static Block readDeferredBlock(Class<?> cls, String fieldName) {
        Object holder = readStaticField(cls, fieldName);
        if (holder == null) return null;
        try {
            Object val = holder.getClass().getMethod("get").invoke(holder);
            if (val instanceof Block b && b != Blocks.AIR) return b;
        } catch (Throwable ignored) {
            // ignore
        }
        return null;
    }

    private static List<Block> collectBlocks(Class<?> cls, String... fieldNames) {
        List<Block> out = new ArrayList<>();
        for (String name : fieldNames) {
            Block b = readDeferredBlock(cls, name);
            if (b != null) out.add(b);
        }
        return out;
    }

    @Nullable
    private static Block findBlock(String idStr) {
        ResourceLocation rl = ResourceLocation.tryParse(idStr);
        if (rl == null) return null;
        Block b = BuiltInRegistries.BLOCK.get(rl);
        return (b != null && b != Blocks.AIR) ? b : null;
    }

    private static BlockState withFacing(Block block, Direction dir) {
        return MultiblockBlueprint.withFacing(block.defaultBlockState(), dir);
    }

    @Nullable
    private static Object readStaticField(Class<?> cls, String name) {
        try {
            Field f = cls.getField(name);
            return f.get(null);
        } catch (Throwable ignored) {
            return null;
        }
    }
}
