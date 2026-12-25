package com.ae2toolkit.module.builder;

import com.ae2toolkit.api.Ae2ToolkitApi;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.jetbrains.annotations.Nullable;

/**
 * 多方块「构筑前方块替换」合法白名单调色板：
 * 严格限定每个多方块只能替换为该多方块自身允许的同类合法方块（例如天枢超算只能替换为天枢超算的同类组件），
 * 防止把多方块改成无关方块导致无法成型或越权刷物。
 */
public final class MultiblockBlockPalette {
    private static final Map<ResourceLocation, List<List<Block>>> DYNAMIC_GROUPS = new ConcurrentHashMap<>();

    private MultiblockBlockPalette() {
    }

    /**
     * 为指定蓝图注册运行期动态合法替换组（来自 JSON {@code #tag}/{@code alternatives}/{@code replaceGroups} 或第三方多方块框架）。
     */
    public static void registerDynamicGroups(ResourceLocation blueprintId, List<List<Block>> groups) {
        if (blueprintId == null || groups == null || groups.isEmpty()) {
            return;
        }
        DYNAMIC_GROUPS.compute(blueprintId, (k, existing) -> {
            List<List<Block>> merged = existing != null ? new ArrayList<>(existing) : new ArrayList<>();
            for (List<Block> g : groups) {
                if (g != null && g.size() > 1) {
                    merged.add(List.copyOf(g));
                }
            }
            return List.copyOf(merged);
        });
    }

    public static void clearDynamicGroups() {
        DYNAMIC_GROUPS.clear();
    }

    /**
     * 获取指定多方块中，某个方块允许替换为的所有同组合法候选方块（包含其自身；若不可替换返回空列表或仅含自身）。
     */
    public static List<Block> getAllowedReplacements(MultiblockBlueprint bp, Block currentBlock) {
        if (bp == null || currentBlock == null || currentBlock == Blocks.AIR) {
            return List.of();
        }
        // 1. 优先查询开放 Java API 注册的自定义替换白名单
        for (Ae2ToolkitApi.BlockReplacementProvider provider : Ae2ToolkitApi.getReplacementProviders()) {
            try {
                List<List<Block>> apiGroups = provider.getReplacementGroups(bp, currentBlock);
                if (apiGroups != null) {
                    for (List<Block> group : apiGroups) {
                        if (group != null && group.size() > 1 && group.contains(currentBlock)) {
                            return List.copyOf(group);
                        }
                    }
                }
            } catch (Throwable ignored) {
                // ignore broken third-party provider
            }
        }
        // 2. 查询数据驱动 JSON / MMR / CustomMachinery 动态采集的替换组
        List<List<Block>> dynGroups = DYNAMIC_GROUPS.get(bp.id());
        if (dynGroups != null) {
            for (List<Block> group : dynGroups) {
                if (group.contains(currentBlock) && group.size() > 1) {
                    return group;
                }
            }
        }
        ResourceLocation curId = BuiltInRegistries.BLOCK.getKey(currentBlock);
        if (curId == null) {
            return List.of();
        }
        List<List<String>> groups = candidateGroupsFor(bp);
        for (List<String> group : groups) {
            if (!group.contains(curId.toString())) {
                continue;
            }
            List<Block> resolved = new ArrayList<>();
            for (String idStr : group) {
                Block b = findBlock(idStr);
                if (b != null && !resolved.contains(b)) {
                    resolved.add(b);
                }
            }
            if (resolved.size() > 1) {
                return List.copyOf(resolved);
            }
        }
        return List.of();
    }

    /**
     * 校验将 originalId 替换为 targetId 是否在该多方块的合法替换白名单内。
     */
    public static boolean isAllowedReplacement(MultiblockBlueprint bp, ResourceLocation originalId, ResourceLocation targetId) {
        if (bp == null || originalId == null || targetId == null || originalId.equals(targetId)) {
            return false;
        }
        Block orig = BuiltInRegistries.BLOCK.get(originalId);
        Block target = BuiltInRegistries.BLOCK.get(targetId);
        if (orig == null || orig == Blocks.AIR || target == null || target == Blocks.AIR) {
            return false;
        }
        List<Block> allowed = getAllowedReplacements(bp, orig);
        return allowed.contains(target);
    }

    /**
     * 过滤掉任何不在该多方块合法白名单内的替换项，保证服务端/客户端 100% 一致安全。
     */
    public static Map<ResourceLocation, ResourceLocation> sanitizeOverrides(
            MultiblockBlueprint bp,
            @Nullable Map<ResourceLocation, ResourceLocation> rawOverrides
    ) {
        if (bp == null || rawOverrides == null || rawOverrides.isEmpty()) {
            return Map.of();
        }
        Map<ResourceLocation, ResourceLocation> clean = new LinkedHashMap<>();
        for (Map.Entry<ResourceLocation, ResourceLocation> e : rawOverrides.entrySet()) {
            if (isAllowedReplacement(bp, e.getKey(), e.getValue())) {
                clean.put(e.getKey(), e.getValue());
            }
        }
        return clean.isEmpty() ? Map.of() : Map.copyOf(clean);
    }

    private static List<List<String>> candidateGroupsFor(MultiblockBlueprint bp) {
        String id = bp.id().toString();
        String modId = bp.modId();

        // 1. AE2 闪电科技 · 天枢超级计算机（严格仅限天枢超算内部/外壳/端口/主核同类组件）
        if ("ae2lt:tianshu_supercomputer".equals(id) || "ae2lt_tianshu".equals(bp.specialKind())) {
            return List.of(
                    List.of(
                            "ae2lt:baseline_supercomputing_unit",
                            "ae2lt:quantum_supercomputing_unit",
                            "ae2lt:overload_supercomputing_unit",
                            "ae2lt:multidimensional_supercomputing_unit"
                    ),
                    List.of(
                            "ae2lt:storage_supercomputing_unit",
                            "ae2lt:parallel_supercomputing_unit",
                            "ae2lt:tianshu_amplifier_unit",
                            "ae2lt:closed_loop_pattern_storage",
                            "ae2lt:closed_loop_seed_storage",
                            "ae2lt:tianshu_blank_unit"
                    ),
                    List.of(
                            "ae2lt:tianshu_supercomputer_casing",
                            "ae2lt:tianshu_supercomputer_glass"
                    ),
                    List.of(
                            "ae2lt:tianshu_supercomputer_port",
                            "ae2lt:phase_change_cooling_unit"
                    )
            );
        }

        // 2. AE2 闪电科技 · 天枢物质扭曲矩阵（严格仅限矩阵专属组件）
        if ("ae2lt:matter_warping_matrix".equals(id) || "ae2lt_matrix".equals(bp.specialKind())) {
            return List.of(
                    List.of(
                            "ae2lt:matter_warping_matrix_stable_main_core",
                            "ae2lt:matter_warping_matrix_quantum_main_core",
                            "ae2lt:matter_warping_matrix_overload_main_core",
                            "ae2lt:matter_warping_matrix_multidimensional_main_core"
                    ),
                    List.of(
                            "ae2lt:matter_warping_matrix_pattern_storage_t1",
                            "ae2lt:matter_warping_matrix_pattern_storage_t2",
                            "ae2lt:matter_warping_matrix_pattern_storage_t3"
                    ),
                    List.of(
                            "ae2lt:matter_warping_matrix_thread_unit_t1",
                            "ae2lt:matter_warping_matrix_thread_unit_t2",
                            "ae2lt:matter_warping_matrix_thermal_control_unit_t1",
                            "ae2lt:matter_warping_matrix_thermal_control_unit_t2"
                    ),
                    List.of(
                            "ae2lt:matter_warping_matrix_casing",
                            "ae2lt:matter_warping_matrix_glass"
                    ),
                    List.of(
                            "ae2lt:matter_warping_matrix_port",
                            "ae2lt:matter_warping_matrix_constraint_frame"
                    )
            );
        }

        // 3. AE2 合成 CPU（允许替换为任意合法 AE2/MEGA/BiggerAE2 合成存储器或并行单元）
        if ("ae2:crafting_cpu".equals(id)) {
            return List.of(
                    List.of(
                            "ae2:1k_crafting_storage",
                            "ae2:4k_crafting_storage",
                            "ae2:16k_crafting_storage",
                            "ae2:64k_crafting_storage",
                            "ae2:256k_crafting_storage",
                            "megacells:1m_crafting_storage",
                            "megacells:4m_crafting_storage",
                            "megacells:16m_crafting_storage",
                            "megacells:64m_crafting_storage",
                            "megacells:256m_crafting_storage",
                            "bigger_ae2:4_core_crafting_storage",
                            "bigger_ae2:16_core_crafting_storage",
                            "bigger_ae2:64_core_crafting_storage",
                            "ae2:crafting_unit",
                            "ae2:crafting_accelerator",
                            "megacells:mega_crafting_accelerator",
                            "bigger_ae2:4_core_crafting_accelerator",
                            "bigger_ae2:16_core_crafting_accelerator",
                            "bigger_ae2:64_core_crafting_accelerator",
                            "bigger_ae2:256_core_crafting_accelerator",
                            "ae2:crafting_monitor"
                    )
            );
        }

        // 4. 高级 AE 量子计算机（仅限量子计算机内部单元互换）
        if ("advanced_ae:quantum_computer".equals(id) || "advanced_ae_quantum".equals(bp.specialKind())) {
            return List.of(
                    List.of(
                            "advanced_ae:quantum_storage_128",
                            "advanced_ae:quantum_storage_256",
                            "advanced_ae:quantum_accelerator",
                            "advanced_ae:quantum_unit"
                    ),
                    List.of(
                            "advanced_ae:quantum_multi_threader",
                            "advanced_ae:data_entangler",
                            "advanced_ae:quantum_accelerator",
                            "advanced_ae:quantum_storage_256"
                    )
            );
        }

        // 5. 扩展 AE 组装矩阵
        if ("extendedae:assembler_matrix".equals(id)) {
            return List.of(
                    List.of(
                            "extendedae:assembler_matrix_pattern",
                            "extendedae:assembler_matrix_crafter",
                            "extendedae:assembler_matrix_speed"
                    ),
                    List.of(
                            "extendedae:assembler_matrix_wall",
                            "extendedae:assembler_matrix_glass"
                    )
            );
        }

        // 6. AE2 引力科技 · 引力核聚变反应堆
        if ("ae2_gvt:fusion_reactor".equals(id) || "ae2_gvt_fusion".equals(bp.specialKind())) {
            return List.of(
                    List.of(
                            "ae2_gvt:containment_glass",
                            "ae2_gvt:structure_frame",
                            "ae2_gvt:energy_port"
                    )
            );
        }

        // 7. 万象构序 · 物质构筑井
        if ("molecularmanipulator:matter_fabrication_well".equals(id) || "omni_fabrication".equals(bp.specialKind())) {
            return List.of(
                    List.of(
                            "molecularmanipulator:matter_fabrication_pattern_assembly",
                            "molecularmanipulator:matter_fabrication_casing"
                    )
            );
        }

        // 8. 通用机械多方块（外壳 ⇄ 结构玻璃，感应元件等级切换）
        if ("mekanism".equals(modId) || "mekanismgenerators".equals(modId)) {
            return List.of(
                    List.of("mekanism:dynamic_tank", "mekanism:structural_glass"),
                    List.of("mekanism:boiler_casing", "mekanism:structural_glass"),
                    List.of("mekanism:induction_casing", "mekanism:structural_glass"),
                    List.of("mekanism:thermal_evaporation_block", "mekanism:structural_glass"),
                    List.of("mekanismgenerators:fission_reactor_casing", "mekanismgenerators:reactor_glass"),
                    List.of("mekanismgenerators:turbine_casing", "mekanism:structural_glass"),
                    List.of(
                            "mekanism:basic_induction_cell",
                            "mekanism:advanced_induction_cell",
                            "mekanism:elite_induction_cell",
                            "mekanism:ultimate_induction_cell"
                    ),
                    List.of(
                            "mekanism:basic_induction_provider",
                            "mekanism:advanced_induction_provider",
                            "mekanism:elite_induction_provider",
                            "mekanism:ultimate_induction_provider"
                    )
            );
        }

        // 9. 极限反应堆
        if ("bigreactors".equals(modId)) {
            return List.of(
                    List.of("bigreactors:basic_reactorcasing", "bigreactors:basic_reactorglass"),
                    List.of("bigreactors:reinforced_reactorcasing", "bigreactors:reinforced_reactorglass")
            );
        }

        // 10. 气动工艺压力室
        if ("pneumaticcraft".equals(modId)) {
            return List.of(
                    List.of("pneumaticcraft:pressure_chamber_wall", "pneumaticcraft:pressure_chamber_glass")
            );
        }

        // 11. AE2 量子环 / 环子量（允许在量子环与量子链接仓之间按需互换）
        if ("ae2:quantum_ring".equals(id) || "ae2mm:reverse_quantum_ring".equals(id)) {
            return List.of(
                    List.of("ae2:quantum_ring", "ae2:quantum_link")
            );
        }

        return List.of();
    }

    @Nullable
    private static Block findBlock(String idStr) {
        ResourceLocation rl = ResourceLocation.tryParse(idStr);
        if (rl == null) return null;
        Block b = BuiltInRegistries.BLOCK.get(rl);
        return (b != null && b != Blocks.AIR) ? b : null;
    }
}
