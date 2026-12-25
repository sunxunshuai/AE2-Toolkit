package com.ae2toolkit.module.builder;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ae2toolkit.Ae2Toolkit;
import com.ae2toolkit.api.Ae2ToolkitApi;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.neoforged.fml.ModList;
import org.jetbrains.annotations.Nullable;

/**
 * 整合包多方块机器自动匹配与蓝图发现中心：
 * - 运行期自动扫描并适配整合包内全部已安装模组的多方块结构，并尽可能翻译为中文模组名与结构名；
 * - 修复 Oritech 核心坐标未调用 Geometry.rotatePosition 导致的错位与未成型问题；
 * - 完整支持 AE2 轮椅（星渊仪、星霓穹仪、日晷浑天仪）等大型多方块蓝图；
 * - 为每个多方块保留 specialKind（IE / Oritech / Lunyi），便于构筑后预览与放置后自动成型。
 */
public final class MultiblockCatalog {
    private static final int MAX_BLUEPRINT_BLOCKS = 400_000;

    private static final Map<String, String> MOD_ZH_NAMES = Map.ofEntries(
            Map.entry("ae2", "应用能源2"),
            Map.entry("extendedae", "扩展AE"),
            Map.entry("extendedae_plus", "扩展AE Plus"),
            Map.entry("advanced_ae", "高级AE"),
            Map.entry("neoecoae", "生态AE (NeoEcoAE)"),
            Map.entry("ae2lt", "AE2 闪电科技"),
            Map.entry("ae2_gvt", "AE2 引力科技"),
            Map.entry("ae2_lunyi", "AE2 轮椅"),
            Map.entry("ae2mm", "AE2 更多机器"),
            Map.entry("ae2ts", "AE2 时空科技"),
            Map.entry("mekanism", "通用机械"),
            Map.entry("mekanismgenerators", "通用机械：发电机"),
            Map.entry("mekanism_extras", "通用机械：扩展"),
            Map.entry("morethermalevaporation", "更多热力蒸馏塔"),
            Map.entry("immersiveengineering", "沉浸工程"),
            Map.entry("oritech", "奥瑞科技"),
            Map.entry("bigreactors", "极限反应堆"),
            Map.entry("pneumaticcraft", "气动工艺"),
            Map.entry("draconicevolution", "龙之进化"),
            Map.entry("occultism", "神秘学"),
            Map.entry("dysoncubeproject", "戴森立方计划"),
            Map.entry("ufo", "UFO 量子科技"),
            Map.entry("astralsorcery", "星辉魔法"),
            Map.entry("custommachinery", "自定义机械"),
            Map.entry("create", "机械动力"),
            Map.entry("extendedcrafting", "合成拓展"),
            Map.entry("industrialforegoing", "工业先锋"),
            Map.entry("ars_nouveau", "新生魔艺"),
            Map.entry("modular_machinery", "模块化机械"),
            Map.entry("molecularmanipulator", "万象构序：超限"),
            Map.entry("omnisequence", "万象构序：超限")
    );

    private static final Map<String, String> IE_ZH_NAMES = Map.ofEntries(
            Map.entry("alloy_smelter", "合金窑"),
            Map.entry("arc_furnace", "电弧炉"),
            Map.entry("arcfurnace", "电弧炉"),
            Map.entry("assembler", "装配机"),
            Map.entry("auto_workbench", "自动化工程师装配台"),
            Map.entry("blast_furnace", "粗制高炉"),
            Map.entry("advanced_blast_furnace", "改良高炉"),
            Map.entry("improved_blast_furnace", "改良高炉"),
            Map.entry("bottling_machine", "灌装机"),
            Map.entry("bucket_wheel", "斗轮"),
            Map.entry("chunk_loader", "共振侦测器"),
            Map.entry("coke_oven", "焦炉"),
            Map.entry("crusher", "粉碎机"),
            Map.entry("diesel_generator", "柴油发电机"),
            Map.entry("excavator", "挖掘机"),
            Map.entry("excavator_demo", "挖掘机-斗轮"),
            Map.entry("excavator_full", "挖掘机-斗轮"),
            Map.entry("fermenter", "工业发酵机"),
            Map.entry("lightning_rod", "避雷针"),
            Map.entry("metal_press", "金属冲压机"),
            Map.entry("mixer", "搅拌机"),
            Map.entry("radio_tower", "广播塔"),
            Map.entry("refinery", "精炼厂"),
            Map.entry("sawmill", "锯木机"),
            Map.entry("sheetmetal_tank", "流体储罐"),
            Map.entry("shelf", "蓝图架"),
            Map.entry("silo", "储物筒仓"),
            Map.entry("squeezer", "工业挤压机"),
            Map.entry("feedthrough", "馈穿绝缘体")
    );

    private static final Map<String, String> OCCULTISM_ZH_NAMES = Map.ofEntries(
            Map.entry("summon_foliot", "召唤魔精五芒星阵"),
            Map.entry("summon_djinni", "召唤巨灵五芒星阵"),
            Map.entry("summon_afrit", "召唤火灵五芒星阵"),
            Map.entry("summon_wild_afrit", "召唤狂野火灵五芒星阵"),
            Map.entry("summon_marid", "召唤魔灵五芒星阵"),
            Map.entry("summon_wild_greater_spirit", "召唤狂野高等灵五芒星阵"),
            Map.entry("craft_foliot", "魔精注魔阵"),
            Map.entry("craft_djinni", "巨灵注魔阵"),
            Map.entry("craft_afrit", "火灵注魔阵"),
            Map.entry("craft_marid", "魔灵注魔阵"),
            Map.entry("possess_foliot", "魔精附身阵"),
            Map.entry("possess_djinni", "巨灵附身阵"),
            Map.entry("possess_afrit", "火灵附身阵"),
            Map.entry("possess_marid", "魔灵附身阵"),
            Map.entry("contact_eldritch_spirit", "联系异界灵五芒星阵"),
            Map.entry("contact_wild_spirit", "联系荒野灵五芒星阵")
    );

    private static volatile List<MultiblockBlueprint> cachedBlueprints = List.of();
    private static volatile Map<ResourceLocation, MultiblockBlueprint> cachedById = Map.of();
    private static volatile boolean initialized = false;

    private MultiblockCatalog() {
    }

    public static void invalidate() {
        initialized = false;
        cachedBlueprints = List.of();
        cachedById = Map.of();
        ConfigurableBlueprintFactory.clear();
        MultiblockBlockPalette.clearDynamicGroups();
        Ae2ToolkitApi.clearDynamicJsonRegistries();
    }

    public static List<MultiblockBlueprint> getAll(@Nullable Level level, @Nullable ResourceManager resourceManager) {
        if (!initialized || cachedBlueprints.isEmpty()) {
            rebuild(level, resourceManager);
        }
        return cachedBlueprints;
    }

    @Nullable
    public static MultiblockBlueprint getById(ResourceLocation id, @Nullable Level level, @Nullable ResourceManager resourceManager) {
        if (!initialized || cachedById.isEmpty()) {
            rebuild(level, resourceManager);
        }
        return cachedById.get(id);
    }

    /**
     * 按自定义配置参数动态生成蓝图；若该蓝图不支持自定义或未传参数，则回退默认蓝图。
     */
    @Nullable
    public static MultiblockBlueprint resolve(
            ResourceLocation id,
            @Nullable Map<String, Integer> configParams,
            @Nullable Level level,
            @Nullable ResourceManager resourceManager
    ) {
        return resolve(id, configParams, Map.of(), level, resourceManager);
    }

    @Nullable
    public static MultiblockBlueprint resolve(
            ResourceLocation id,
            @Nullable Map<String, Integer> configParams,
            @Nullable Map<ResourceLocation, ResourceLocation> blockOverrides,
            @Nullable Level level,
            @Nullable ResourceManager resourceManager
    ) {
        return resolve(id, configParams, blockOverrides, Map.of(), level, resourceManager);
    }

    @Nullable
    public static MultiblockBlueprint resolve(
            ResourceLocation id,
            @Nullable Map<String, Integer> configParams,
            @Nullable Map<ResourceLocation, ResourceLocation> blockOverrides,
            @Nullable Map<BlockPos, ResourceLocation> posOverrides,
            @Nullable Level level,
            @Nullable ResourceManager resourceManager
    ) {
        if (!initialized || cachedById.isEmpty()) {
            rebuild(level, resourceManager);
        }
        MultiblockBlueprint base = null;
        if (configParams != null && !configParams.isEmpty()) {
            base = ConfigurableBlueprintFactory.build(id, configParams);
        }
        if (base == null) {
            base = cachedById.get(id);
        }
        if (base != null && ((blockOverrides != null && !blockOverrides.isEmpty())
                || (posOverrides != null && !posOverrides.isEmpty()))) {
            return base.withOverrides(blockOverrides, posOverrides);
        }
        return base;
    }

    public static synchronized void rebuild(@Nullable Level level, @Nullable ResourceManager resourceManager) {
        Map<ResourceLocation, MultiblockBlueprint> collected = new LinkedHashMap<>();

        // 1. 可自由配置的折叠多方块模板（AE2 CPU / ECO 自定义长度 / 万象构序物质构筑井 / 通用机械等）
        ConfigurableBlueprintFactory.registerAll(collected);

        // 2. 固定结构内置模板（仅保留无法参数化的标准固定结构）
        registerBuiltinPackTemplates(collected);

        // 2. 自动反射采集各模组多方块注册表
        discoverImmersiveEngineering(collected, level);
        discoverPatchouli(collected, level);
        discoverModonomicon(collected, level);
        discoverUfo(collected);
        discoverOritech(collected);
        discoverAe2Lunyi(collected);
        discoverDysonCubeProject(collected);

        // 3. 自动扫描 JSON 多方块数据（Draconic Evolution / ExtendedAE Plus）
        // 同时扫描服务端 ResourceManager 与所有已加载模组 JAR 的 data/ 目录，确保客户端预览与服务端一致
        if (resourceManager != null) {
            discoverJsonMultiblocks(collected, resourceManager);
        }
        discoverJsonMultiblocksFromModJars(collected);

        // 4. 整合包主流框架自动发现（AE2 Toolkit 官方 JSON API / MMR / CustomMachinery / Modern Industrialization / MBD2 / AnvilCraft）
        PackMultiblockDiscovery.discoverAll(collected, level, resourceManager);

        // 5. 第三方模组通过 Ae2ToolkitApi 开放接口注册的自定义多方块
        for (Ae2ToolkitApi.MultiblockBlueprintProvider provider : Ae2ToolkitApi.getBlueprintProviders()) {
            try {
                provider.collectBlueprints(level, bp -> addIfValid(collected, bp));
            } catch (Throwable t) {
                Ae2Toolkit.LOGGER.warn("[ae2toolkit] Custom MultiblockBlueprintProvider failed: {}", t.toString());
            }
        }

        List<MultiblockBlueprint> sorted = new ArrayList<>(collected.values());
        sorted.sort(Comparator.comparing(MultiblockBlueprint::modName, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(MultiblockBlueprint::displayName, String.CASE_INSENSITIVE_ORDER));

        Map<ResourceLocation, MultiblockBlueprint> index = new LinkedHashMap<>(sorted.size());
        for (MultiblockBlueprint bp : sorted) {
            index.put(bp.id(), bp);
        }

        cachedBlueprints = List.copyOf(sorted);
        cachedById = Map.copyOf(index);
        initialized = true;
        Ae2Toolkit.LOGGER.info("[ae2toolkit] MultiblockCatalog discovered {} multiblock blueprints across pack", sorted.size());
    }

    private static void addIfValid(Map<ResourceLocation, MultiblockBlueprint> map, @Nullable MultiblockBlueprint bp) {
        if (bp == null || bp.blocks().isEmpty() || bp.totalBlocks() > MAX_BLUEPRINT_BLOCKS) {
            return;
        }
        map.putIfAbsent(bp.id(), bp);
    }

    /**
     * 通用 i18n 模组显示名解析：
     * 1. 优先查询标准客户端语言包 / 汉化资源包翻译键（modmenu / fml / mod / itemGroup），新模组零代码自动适配任意语言；
     * 2. 未命中时回退内置常用中文映射表与 NeoForge ModList 元数据名称。
     */
    public static String resolveModDisplayName(String modId) {
        if (modId == null || modId.isEmpty()) {
            String unknown = translateOrFallback("", "ae2toolkit.ui.unknown_mod");
            return !unknown.isEmpty() ? unknown : "未知模组";
        }
        String lower = modId.toLowerCase(Locale.ROOT);
        // 1. 通用 i18n 翻译键（支持 ModMenu 汉化包、模组自带语言文件与多语言自动切换）
        String i18nName = translateOrFallback(
                "",
                "modmenu.nameTranslation." + lower,
                "fml.menu.mods.info.displayname." + lower,
                "mod." + lower + ".name",
                "itemGroup." + lower,
                "itemGroup." + lower + ".main",
                "creativetab." + lower
        );
        if (!i18nName.isEmpty()) {
            return i18nName;
        }
        // 2. 内置中文回退表（保障缺失汉化包时常用科技模组仍可读）
        String zh = MOD_ZH_NAMES.get(lower);
        if (zh != null) {
            return zh;
        }
        // 3. NeoForge ModList 运行时元数据名称（任意新模组自动生效）
        try {
            ModList modList = ModList.get();
            if (modList != null) {
                var opt = modList.getModContainerById(modId);
                if (opt.isPresent()) {
                    String display = opt.get().getModInfo().getDisplayName();
                    if (display != null && !display.isBlank()) {
                        return display;
                    }
                }
            }
        } catch (Throwable ignored) {
            // headless unit test
        }
        return prettifyPath(modId);
    }

    /**
     * 通用 i18n 多方块显示名解析（优先语言包翻译键与图标方块本地化名，无需按模组逐个硬编码）。
     */
    public static String resolveGenericMultiblockName(String modId, String rawPath, @Nullable ItemStack icon) {
        String lower = rawPath == null ? "" : rawPath.toLowerCase(Locale.ROOT);
        String leaf = lower.contains("/") ? lower.substring(lower.lastIndexOf('/') + 1) : lower;

        // 1. 优先查询标准 Minecraft / 模组原生 i18n 键（自动跟随客户端当前语言！）
        String translated = translateOrFallback(
                "",
                "multiblock." + modId + "." + leaf,
                "machine." + modId + "." + leaf,
                "block." + modId + "." + leaf,
                "block." + modId + "." + leaf + "_controller",
                "item." + modId + "." + leaf,
                "ritual." + modId + "." + leaf,
                "pentacle." + modId + "." + leaf + ".title",
                "book." + modId + ".dictionary_of_spirits.pentacles." + leaf + ".name"
        );
        if (!translated.isEmpty()) {
            return translated;
        }
        // 2. 若提供了图标方块/控制器物品且已本地化，直接复用原生物品/方块翻译
        if (icon != null && !icon.isEmpty()) {
            String iconName = icon.getHoverName().getString();
            if (iconName != null && !iconName.isBlank() && !iconName.contains(".")) {
                return iconName;
            }
        }
        return translateGenericMultiblockName(modId, rawPath);
    }

    /**
     * 尝试按语言包翻译 key（客户端自动读取中文语言包/汉化模组），不存在则返回 fallback。
     */
    private static String translateOrFallback(String fallback, String... keys) {
        for (String key : keys) {
            if (key == null || key.isEmpty()) continue;
            String translated = Component.translatable(key).getString();
            if (!translated.equals(key) && !translated.isBlank()) {
                return translated;
            }
        }
        return fallback;
    }

    // =========================================================================
    // 1. Immersive Engineering (MultiblockHandler.getMultiblocks)
    // =========================================================================
    private static void discoverImmersiveEngineering(Map<ResourceLocation, MultiblockBlueprint> out, @Nullable Level level) {
        if (level == null || !ModList.get().isLoaded("immersiveengineering")) {
            return;
        }
        try {
            Class<?> handlerClass = Class.forName("blusunrize.immersiveengineering.api.multiblocks.MultiblockHandler");
            Method getMbs = handlerClass.getMethod("getMultiblocks");
            Object listObj = getMbs.invoke(null);
            if (!(listObj instanceof Collection<?> list)) {
                return;
            }
            for (Object mb : list) {
                try {
                    ResourceLocation uniqueName = (ResourceLocation) mb.getClass().getMethod("getUniqueName").invoke(mb);
                    if (uniqueName == null) continue;
                    List<MultiblockBlueprint.BlockEntry> entries = extractIeMultiblockEntries(mb, level);
                    if (entries.isEmpty()) continue;

                    String modId = uniqueName.getNamespace();
                    String shortPath = uniqueName.getPath();
                    if (shortPath.startsWith("multiblocks/")) {
                        shortPath = shortPath.substring("multiblocks/".length());
                    }
                    String displayName = resolveIeDisplayName(mb, modId, shortPath);
                    ResourceLocation id = ResourceLocation.fromNamespaceAndPath(modId, "ie_" + shortPath.replace('/', '_'));
                    addIfValid(out, new MultiblockBlueprint(
                            id,
                            modId,
                            resolveModDisplayName(modId),
                            displayName,
                            ItemStack.EMPTY,
                            "ie:" + uniqueName,
                            entries
                    ));
                } catch (Throwable ignored) {
                    // skip individual incompatible entry
                }
            }
        } catch (Throwable t) {
            Ae2Toolkit.LOGGER.debug("[ae2toolkit] IE multiblock discovery skipped: {}", t.toString());
        }
    }

    private static String resolveIeDisplayName(Object mb, String modId, String shortPath) {
        String key = shortPath.toLowerCase(Locale.ROOT);
        String zh = IE_ZH_NAMES.get(key);
        if (zh != null) {
            return zh;
        }
        String translated = translateOrFallback(
                "",
                "block." + modId + "." + key,
                "multiblock." + modId + "." + key,
                "desc." + modId + ".info.multiblock." + key
        );
        if (!translated.isEmpty()) {
            return translated;
        }
        try {
            Method m = findMethod(mb.getClass(), "getDisplayName");
            if (m != null) {
                Object res = m.invoke(mb);
                if (res instanceof Component comp) {
                    String s = comp.getString();
                    if (!s.isBlank()) {
                        // UnionMultiblock 默认用 ", " 拼接子结构名（如 "挖掘机, 斗轮"），统一规范为连字符格式（"挖掘机-斗轮"）
                        if (mb.getClass().getName().endsWith("UnionMultiblock")) {
                            s = s.replaceAll("\\s*[,，]\\s*", "-");
                        }
                        return s;
                    }
                }
            }
        } catch (Throwable ignored) {
            // fallback
        }
        return prettifyPath(shortPath);
    }

    /**
     * 提取沉浸工程多方块结构列表：
     * 对 {@code UnionMultiblock}（如「挖掘机-斗轮」）展开全部子结构并补齐子结构旋转后的精确 BlockState
     * （修复 IE 原生 {@code UnionMultiblock.getStructure} 仅变换坐标却未旋转子结构方块朝向的问题）。
     */
    private static List<MultiblockBlueprint.BlockEntry> extractIeMultiblockEntries(Object mb, Level level) throws Exception {
        List<MultiblockBlueprint.BlockEntry> entries = new ArrayList<>();
        if (mb.getClass().getName().endsWith("UnionMultiblock")) {
            try {
                Field partsField = mb.getClass().getDeclaredField("parts");
                partsField.setAccessible(true);
                Method getMinMethod = mb.getClass().getDeclaredMethod("getMin", Level.class);
                getMinMethod.setAccessible(true);
                Vec3i min = (Vec3i) getMinMethod.invoke(mb, level);
                if (partsField.get(mb) instanceof List<?> parts && !parts.isEmpty()) {
                    for (Object part : parts) {
                        Object subMb = part.getClass().getMethod("multiblock").invoke(part);
                        Rotation partRot = (Rotation) part.getClass().getMethod("rotation").invoke(part);
                        Method toUnion = part.getClass().getMethod("toUnionCoords", Vec3i.class);
                        Method subGetStruct = findMethod(subMb.getClass(), "getStructure", Level.class);
                        if (subGetStruct == null) continue;
                        Object subStruct = subGetStruct.invoke(subMb, level);
                        if (!(subStruct instanceof List<?> subList)) continue;
                        for (Object info : subList) {
                            if (info instanceof StructureTemplate.StructureBlockInfo sbi
                                    && sbi.state() != null && !sbi.state().isAir()) {
                                BlockPos unionPos = ((BlockPos) toUnion.invoke(part, sbi.pos())).subtract(min);
                                BlockState rotState = MultiblockBlueprint.rotateBlockState(sbi.state(), partRot);
                                entries.add(new MultiblockBlueprint.BlockEntry(unionPos, rotState));
                            }
                        }
                    }
                    if (!entries.isEmpty()) {
                        return entries;
                    }
                }
            } catch (Throwable ignored) {
                // fall back to standard getStructure
            }
        }
        Method getStructure = findMethod(mb.getClass(), "getStructure", Level.class);
        if (getStructure == null) return entries;
        Object structObj = getStructure.invoke(mb, level);
        if (!(structObj instanceof List<?> infoList)) return entries;
        for (Object info : infoList) {
            if (info instanceof StructureTemplate.StructureBlockInfo sbi
                    && sbi.state() != null && !sbi.state().isAir()) {
                entries.add(new MultiblockBlueprint.BlockEntry(sbi.pos(), sbi.state()));
            }
        }
        return entries;
    }

    // =========================================================================
    // 2. Patchouli (MultiblockRegistry.MULTIBLOCKS)
    // =========================================================================
    private static void discoverPatchouli(Map<ResourceLocation, MultiblockBlueprint> out, @Nullable Level level) {
        if (level == null || !ModList.get().isLoaded("patchouli")) {
            return;
        }
        try {
            Class<?> regClass = Class.forName("vazkii.patchouli.common.multiblock.MultiblockRegistry");
            Field mapField = regClass.getField("MULTIBLOCKS");
            Object mapObj = mapField.get(null);
            if (!(mapObj instanceof Map<?, ?> map)) {
                return;
            }
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!(entry.getKey() instanceof ResourceLocation rl) || entry.getValue() == null) {
                    continue;
                }
                try {
                    Object mb = entry.getValue();
                    Method simMethod = mb.getClass().getMethod("simulate", Level.class, BlockPos.class, Rotation.class, boolean.class);
                    Object pairObj = simMethod.invoke(mb, level, BlockPos.ZERO, Rotation.NONE, false);
                    if (pairObj == null) continue;
                    Object second = pairObj.getClass().getMethod("getSecond").invoke(pairObj);
                    if (!(second instanceof Collection<?> results)) continue;

                    List<MultiblockBlueprint.BlockEntry> entries = new ArrayList<>();
                    for (Object res : results) {
                        BlockPos pos = (BlockPos) res.getClass().getMethod("getWorldPosition").invoke(res);
                        Object matcher = res.getClass().getMethod("getStateMatcher").invoke(res);
                        if (pos == null || matcher == null) continue;
                        BlockState state = (BlockState) matcher.getClass().getMethod("getDisplayedState", long.class).invoke(matcher, 0L);
                        if (state != null && !state.isAir()) {
                            entries.add(new MultiblockBlueprint.BlockEntry(pos, state));
                        }
                    }
                    if (entries.isEmpty()) continue;

                    String modId = rl.getNamespace();
                    String path = rl.getPath();
                    String displayName = translateGenericMultiblockName(modId, path);
                    ResourceLocation id = ResourceLocation.fromNamespaceAndPath(modId, "patchouli_" + path.replace('/', '_'));
                    addIfValid(out, new MultiblockBlueprint(
                            id, modId, resolveModDisplayName(modId), displayName, ItemStack.EMPTY, entries
                    ));
                } catch (Throwable ignored) {
                    // skip
                }
            }
        } catch (Throwable t) {
            Ae2Toolkit.LOGGER.debug("[ae2toolkit] Patchouli multiblock discovery skipped: {}", t.toString());
        }
    }

    // =========================================================================
    // 3. Modonomicon / Occultism (MultiblockDataManager)
    // =========================================================================
    private static void discoverModonomicon(Map<ResourceLocation, MultiblockBlueprint> out, @Nullable Level level) {
        if (level == null || !ModList.get().isLoaded("modonomicon")) {
            return;
        }
        try {
            Class<?> mgrClass = Class.forName("com.klikli_dev.modonomicon.data.MultiblockDataManager");
            Object mgr = mgrClass.getMethod("get").invoke(null);
            Object mapObj = mgrClass.getMethod("getMultiblocks").invoke(mgr);
            if (!(mapObj instanceof Map<?, ?> map)) {
                return;
            }
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!(entry.getKey() instanceof ResourceLocation rl) || entry.getValue() == null) {
                    continue;
                }
                if ("modonomicon".equals(rl.getNamespace()) && rl.getPath().contains("demo")) {
                    continue;
                }
                try {
                    Object mb = entry.getValue();
                    Method simMethod = mb.getClass().getMethod("simulate", Level.class, BlockPos.class, Rotation.class, boolean.class, boolean.class);
                    Object pairObj = simMethod.invoke(mb, level, BlockPos.ZERO, Rotation.NONE, false, false);
                    if (pairObj == null) continue;
                    Object second = pairObj.getClass().getMethod("getSecond").invoke(pairObj);
                    if (!(second instanceof Collection<?> results)) continue;

                    List<MultiblockBlueprint.BlockEntry> entries = new ArrayList<>();
                    for (Object res : results) {
                        BlockPos pos = (BlockPos) res.getClass().getMethod("getWorldPosition").invoke(res);
                        Object matcher = res.getClass().getMethod("getStateMatcher").invoke(res);
                        if (pos == null || matcher == null) continue;
                        BlockState state = (BlockState) matcher.getClass().getMethod("getDisplayedState", long.class).invoke(matcher, 0L);
                        if (state != null && !state.isAir()) {
                            entries.add(new MultiblockBlueprint.BlockEntry(pos, state));
                        }
                    }
                    if (entries.isEmpty()) continue;

                    String modId = rl.getNamespace();
                    String path = rl.getPath();
                    String displayName = translateGenericMultiblockName(modId, path);
                    ResourceLocation id = ResourceLocation.fromNamespaceAndPath(modId, "modonomicon_" + path.replace('/', '_'));
                    addIfValid(out, new MultiblockBlueprint(
                            id, modId, resolveModDisplayName(modId), displayName, ItemStack.EMPTY, entries
                    ));
                } catch (Throwable ignored) {
                    // skip
                }
            }
        } catch (Throwable t) {
            Ae2Toolkit.LOGGER.debug("[ae2toolkit] Modonomicon multiblock discovery skipped: {}", t.toString());
        }
    }

    // =========================================================================
    // 4. UFO (MultiblockControllerDefinitions.getPreviewEntries)
    // =========================================================================
    private static void discoverUfo(Map<ResourceLocation, MultiblockBlueprint> out) {
        if (!ModList.get().isLoaded("ufo")) {
            return;
        }
        try {
            Class<?> defsClass = Class.forName("com.raishxn.ufo.api.multiblock.MultiblockControllerDefinitions");
            Object listObj = defsClass.getMethod("getPreviewEntries").invoke(null);
            if (!(listObj instanceof List<?> list)) {
                return;
            }
            int idx = 0;
            for (Object previewEntry : list) {
                idx++;
                try {
                    Object def = findNoArg(previewEntry, "definition");
                    if (def == null) def = previewEntry;
                    Object pattern = findNoArg(def, "pattern");
                    Object nameObj = findNoArg(def, "name");
                    Object statesObj = findNoArg(def, "defaultCreativeStates");
                    if (pattern == null || !(statesObj instanceof Map<?, ?> statesMap)) continue;

                    char[][][] grid = (char[][][]) pattern.getClass().getMethod("getPattern").invoke(pattern);
                    if (grid == null) continue;
                    List<MultiblockBlueprint.BlockEntry> entries = new ArrayList<>();
                    for (int y = 0; y < grid.length; y++) {
                        for (int z = 0; z < grid[y].length; z++) {
                            for (int x = 0; x < grid[y][z].length; x++) {
                                char ch = grid[y][z][x];
                                if (ch == ' ' || ch == '_') continue;
                                Object stObj = statesMap.get(ch);
                                if (stObj instanceof BlockState st && !st.isAir()) {
                                    entries.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), st));
                                }
                            }
                        }
                    }
                    if (entries.isEmpty()) continue;
                    String displayName = nameObj instanceof Component c ? c.getString() : ("UFO 量子多方块 #" + idx);
                    ResourceLocation id = ResourceLocation.fromNamespaceAndPath("ufo", "ufo_mb_" + idx);
                    addIfValid(out, new MultiblockBlueprint(
                            id, "ufo", resolveModDisplayName("ufo"), displayName, ItemStack.EMPTY, entries
                    ));
                } catch (Throwable ignored) {
                    // skip
                }
            }
        } catch (Throwable t) {
            Ae2Toolkit.LOGGER.debug("[ae2toolkit] UFO multiblock discovery skipped: {}", t.toString());
        }
    }

    // =========================================================================
    // 5. Oritech（调用 Geometry.rotatePosition 对齐朝向，确保放出来可自动成型）
    // =========================================================================
    private static void discoverOritech(Map<ResourceLocation, MultiblockBlueprint> out) {
        if (!ModList.get().isLoaded("oritech")) {
            return;
        }
        try {
            Class<?> mbControllerIface = Class.forName("rearth.oritech.util.MultiblockMachineController");
            Class<?> geometryClass = Class.forName("rearth.oritech.util.Geometry");
            Method rotatePosMethod = geometryClass.getMethod("rotatePosition", Vec3i.class, Direction.class);

            Block coreBlock = BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath("oritech", "machine_core_2"));
            if (coreBlock == Blocks.AIR) {
                coreBlock = BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath("oritech", "machine_core_1"));
            }
            BlockState coreState = coreBlock.defaultBlockState();
            if (coreState.isAir()) {
                return;
            }

            for (Block block : BuiltInRegistries.BLOCK) {
                ResourceLocation blockId = BuiltInRegistries.BLOCK.getKey(block);
                if (!"oritech".equals(blockId.getNamespace()) && !block.getClass().getName().contains("oritech")) {
                    continue;
                }
                try {
                    BlockState state = block.defaultBlockState();
                    Method newBe = findMethod(block.getClass(), "newBlockEntity", BlockPos.class, BlockState.class);
                    if (newBe == null) continue;
                    Object beObj = newBe.invoke(block, BlockPos.ZERO, state);
                    if (!(beObj instanceof BlockEntity) || !mbControllerIface.isInstance(beObj)) continue;

                    Object offsetsObj = findNoArg(beObj, "getCorePositions");
                    if (!(offsetsObj instanceof List<?> offsets) || offsets.isEmpty()) continue;

                    // 关键修复：读取主控默认朝向，并用 Oritech 官方 Geometry.rotatePosition(offset, facing) 计算真实世界偏移！
                    Direction facing = Direction.NORTH;
                    if (state.hasProperty(HorizontalDirectionalBlock.FACING)) {
                        facing = state.getValue(HorizontalDirectionalBlock.FACING);
                    } else {
                        Object fObj = findNoArg(beObj, "getFacingForMultiblock");
                        if (fObj instanceof Direction dir) {
                            facing = dir;
                        }
                    }

                    List<MultiblockBlueprint.BlockEntry> entries = new ArrayList<>();
                    entries.add(new MultiblockBlueprint.BlockEntry(BlockPos.ZERO, state));
                    for (Object o : offsets) {
                        if (o instanceof Vec3i rawOffset) {
                            Vec3i rotated = (Vec3i) rotatePosMethod.invoke(null, rawOffset, facing);
                            if (rotated != null) {
                                entries.add(new MultiblockBlueprint.BlockEntry(
                                        new BlockPos(rotated.getX(), rotated.getY(), rotated.getZ()),
                                        coreState
                                ));
                            }
                        }
                    }

                    String displayName = block.getName().getString();
                    ResourceLocation id = ResourceLocation.fromNamespaceAndPath(blockId.getNamespace(), "oritech_" + blockId.getPath());
                    addIfValid(out, new MultiblockBlueprint(
                            id,
                            blockId.getNamespace(),
                            resolveModDisplayName(blockId.getNamespace()),
                            displayName,
                            new ItemStack(block),
                            "oritech",
                            entries
                    ));
                } catch (Throwable ignored) {
                    // skip individual non-multiblock oritech block
                }
            }
        } catch (Throwable t) {
            Ae2Toolkit.LOGGER.debug("[ae2toolkit] Oritech multiblock discovery skipped: {}", t.toString());
        }
    }

    // =========================================================================
    // 6. AE2 Lunyi（轮椅星渊仪 / 星霓穹仪 / 日晷浑天仪，保留 specialKind 使用官方 3D 渲染器）
    // =========================================================================
    private static void discoverAe2Lunyi(Map<ResourceLocation, MultiblockBlueprint> out) {
        if (!ModList.get().isLoaded("ae2_lunyi")) {
            return;
        }
        try {
            Class<?> planClass = Class.forName("com.dianzhong.lunyi.item.BuilderPlan");
            String[][] plans = {
                    {"globe", "jei.ae2_lunyi.multiblock.astral_globe", "星渊仪", "lunyi_globe", "ae2_lunyi:astral_projector"},
                    {"armillary", "jei.ae2_lunyi.multiblock.solar_armillary", "日晷浑天仪", "lunyi_armillary", "ae2_lunyi:armillary_keystone"}
            };
            for (String[] spec : plans) {
                try {
                    Method m = planClass.getMethod(spec[0], Direction.class);
                    Object plan = m.invoke(null, Direction.NORTH);
                    if (plan == null) continue;
                    Object blocksObj = plan.getClass().getMethod("blocks").invoke(plan);
                    if (!(blocksObj instanceof List<?> ghostList) || ghostList.isEmpty()) continue;

                    List<MultiblockBlueprint.BlockEntry> entries = new ArrayList<>(ghostList.size());
                    for (Object gb : ghostList) {
                        BlockPos pos = (BlockPos) gb.getClass().getMethod("offset").invoke(gb);
                        BlockState st = (BlockState) gb.getClass().getMethod("state").invoke(gb);
                        if (pos != null && st != null && !st.isAir()) {
                            entries.add(new MultiblockBlueprint.BlockEntry(pos, st));
                        }
                    }
                    if (!entries.isEmpty()) {
                        BlockState iconSt = reqBlock(spec[4]);
                        ItemStack icon = iconSt != null ? new ItemStack(iconSt.getBlock()) : ItemStack.EMPTY;
                        String name = translateOrFallback(spec[2], spec[1]);
                        addIfValid(out, new MultiblockBlueprint(
                                ResourceLocation.fromNamespaceAndPath("ae2_lunyi", "lunyi_" + spec[0]),
                                "ae2_lunyi",
                                resolveModDisplayName("ae2_lunyi"),
                                name,
                                icon,
                                spec[3],
                                entries
                        ));
                    }
                } catch (Throwable ignored) {
                    // skip
                }
            }
        } catch (Throwable ignored) {
            // not loaded
        }
    }

    // =========================================================================
    // 7. Dyson Cube Project
    // =========================================================================
    private static void discoverDysonCubeProject(Map<ResourceLocation, MultiblockBlueprint> out) {
        if (!ModList.get().isLoaded("dysoncubeproject")) {
            return;
        }
        String[][] targets = {
                {"com.buuz135.dysoncubeproject.block.EMRailEjectorControllerBlock", "em_rail_ejector", "电磁轨道弹射器"},
                {"com.buuz135.dysoncubeproject.block.RayReceiverControllerBlock", "ray_receiver", "射线接收站"}
        };
        Block structBlock = BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath("dysoncubeproject", "multiblock_structure"));
        for (String[] target : targets) {
            try {
                Class<?> cls = Class.forName(target[0]);
                Field f = cls.getField("MULTIBLOCK_STRUCTURE");
                Object mbStruct = f.get(null);
                if (mbStruct == null) continue;
                Object mapObj = findNoArg(mbStruct, "getStructure");
                if (mapObj == null) mapObj = findFieldValue(mbStruct, "structure");
                if (mapObj instanceof Map<?, ?> map && !map.isEmpty()) {
                    List<MultiblockBlueprint.BlockEntry> entries = new ArrayList<>();
                    for (Map.Entry<?, ?> e : map.entrySet()) {
                        if (e.getKey() instanceof BlockPos bp) {
                            BlockState st = (e.getValue() instanceof BlockState bs) ? bs : structBlock.defaultBlockState();
                            if (!st.isAir()) {
                                entries.add(new MultiblockBlueprint.BlockEntry(bp, st));
                            }
                        }
                    }
                    if (!entries.isEmpty()) {
                        addIfValid(out, new MultiblockBlueprint(
                                ResourceLocation.fromNamespaceAndPath("dysoncubeproject", target[1]),
                                "dysoncubeproject",
                                resolveModDisplayName("dysoncubeproject"),
                                target[2],
                                ItemStack.EMPTY,
                                entries
                        ));
                    }
                }
            } catch (Throwable ignored) {
                // skip
            }
        }
    }

    // =========================================================================
    // 8. JSON Multiblocks (Draconic Evolution & ExtendedAE Plus)
    // =========================================================================
    private static void discoverJsonMultiblocks(Map<ResourceLocation, MultiblockBlueprint> out, ResourceManager rm) {
        // 8a. Draconic Evolution data/draconicevolution/multiblocks/*.json
        try {
            Map<ResourceLocation, Resource> found = rm.listResources("multiblocks", rl -> rl.getPath().endsWith(".json"));
            for (Map.Entry<ResourceLocation, Resource> entry : found.entrySet()) {
                ResourceLocation rl = entry.getKey();
                try (InputStreamReader reader = new InputStreamReader(entry.getValue().open(), StandardCharsets.UTF_8)) {
                    JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
                    String cleanPath = rl.getPath().replace("multiblocks/", "").replace(".json", "");
                    parseKeyGridJsonBlueprint(out, rl.getNamespace(), cleanPath, root);
                } catch (Throwable ignored) {
                    // skip
                }
            }
        } catch (Throwable ignored) {
            // ignore
        }

        // 8b. galidevtools:multiblock (ExtendedAE Plus structures/*.json)
        try {
            Map<ResourceLocation, Resource> found = rm.listResources("structures", rl -> rl.getPath().endsWith(".json"));
            for (Map.Entry<ResourceLocation, Resource> entry : found.entrySet()) {
                ResourceLocation rl = entry.getKey();
                try (InputStreamReader reader = new InputStreamReader(entry.getValue().open(), StandardCharsets.UTF_8)) {
                    JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
                    if (!root.has("blocks") || !root.get("blocks").isJsonArray()) continue;
                    List<MultiblockBlueprint.BlockEntry> entries = new ArrayList<>();
                    for (JsonElement el : root.getAsJsonArray("blocks")) {
                        JsonObject obj = el.getAsJsonObject();
                        if (!obj.has("pos") || !obj.has("state")) continue;
                        String stateStr = obj.get("state").getAsString();
                        BlockState parsed = PackMultiblockDiscovery.parseBlockStateWithProperties(stateStr);
                        if (parsed == null || parsed.isAir()) continue;
                        JsonArray posArr = obj.getAsJsonArray("pos");
                        if (posArr.size() != 3) continue;
                        entries.add(new MultiblockBlueprint.BlockEntry(
                                new BlockPos(posArr.get(0).getAsInt(), posArr.get(1).getAsInt(), posArr.get(2).getAsInt()),
                                parsed
                        ));
                    }
                    if (entries.size() > 1) {
                        String cleanPath = rl.getPath().replace("structures/", "").replace(".json", "");
                        String modId = rl.getNamespace();
                        addIfValid(out, new MultiblockBlueprint(
                                ResourceLocation.fromNamespaceAndPath(modId, "struct_" + cleanPath),
                                modId,
                                resolveModDisplayName(modId),
                                translateGenericMultiblockName(modId, cleanPath),
                                ItemStack.EMPTY,
                                entries
                        ));
                    }
                } catch (Throwable ignored) {
                    // skip
                }
            }
        } catch (Throwable ignored) {
            // ignore
        }
    }

    /**
     * 直接扫描已加载模组文件内的 data/<modid>/multiblocks/*.json 与 data/<modid>/structures/*.json，
     * 解决客户端 ResourceManager 仅含 assets/ 导致龙之进化与 ExtendedAE Plus JSON 多方块缺失的问题。
     */
    private static void discoverJsonMultiblocksFromModJars(Map<ResourceLocation, MultiblockBlueprint> out) {
        try {
            for (var modFileInfo : ModList.get().getModFiles()) {
                var modFile = modFileInfo.getFile();
                for (var modInfo : modFileInfo.getMods()) {
                    String modId = modInfo.getModId();
                    scanModDataDir(out, modFile, modId, "multiblocks", false);
                    scanModDataDir(out, modFile, modId, "structures", true);
                }
            }
        } catch (Throwable t) {
            Ae2Toolkit.LOGGER.debug("[ae2toolkit] Mod JAR JSON multiblock scan skipped: {}", t.toString());
        }
    }

    private static void scanModDataDir(
            Map<ResourceLocation, MultiblockBlueprint> out,
            net.neoforged.neoforgespi.locating.IModFile modFile,
            String modId,
            String folder,
            boolean galidevFormat
    ) {
        try {
            java.nio.file.Path dir = modFile.findResource("data", modId, folder);
            if (dir == null || !java.nio.file.Files.isDirectory(dir)) {
                return;
            }
            try (var stream = java.nio.file.Files.walk(dir, 3)) {
                stream.filter(p -> java.nio.file.Files.isRegularFile(p) && p.getFileName().toString().endsWith(".json"))
                        .forEach(p -> {
                            try (var reader = java.nio.file.Files.newBufferedReader(p, StandardCharsets.UTF_8)) {
                                JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
                                String relName = dir.relativize(p).toString().replace('\\', '/').replace(".json", "");
                                if (galidevFormat) {
                                    parseGalidevJsonBlueprint(out, modId, relName, root);
                                } else {
                                    parseKeyGridJsonBlueprint(out, modId, relName, root);
                                }
                            } catch (Throwable ignored) {
                                // skip non-multiblock json
                            }
                        });
            }
        } catch (Throwable ignored) {
            // ignore
        }
    }

    private static void parseKeyGridJsonBlueprint(
            Map<ResourceLocation, MultiblockBlueprint> out,
            String modId,
            String cleanPath,
            JsonObject root
    ) {
        if (!root.has("keys") || !root.has("structure")) return;
        Map<Character, BlockState> keyMap = new LinkedHashMap<>();
        JsonObject keysObj = root.getAsJsonObject("keys");
        for (Map.Entry<String, JsonElement> ke : keysObj.entrySet()) {
            if (ke.getKey().isEmpty()) continue;
            char ch = ke.getKey().charAt(0);
            BlockState st = parseJsonBlockState(ke.getValue());
            if (st != null && !st.isAir()) {
                keyMap.put(ch, st);
            }
        }
        List<MultiblockBlueprint.BlockEntry> entries = new ArrayList<>();
        JsonArray layers = root.getAsJsonArray("structure");
        for (int y = 0; y < layers.size(); y++) {
            JsonArray rows = layers.get(y).getAsJsonArray();
            for (int z = 0; z < rows.size(); z++) {
                String row = rows.get(z).getAsString();
                for (int x = 0; x < row.length(); x++) {
                    BlockState st = keyMap.get(row.charAt(x));
                    if (st != null && !st.isAir()) {
                        entries.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), st));
                    }
                }
            }
        }
        String specialKind = "";
        ItemStack icon = ItemStack.EMPTY;

        // 龙之进化能量核心（energy_core_1..8）：官方 JSON 仅含核心球体，自动补齐四周能量核心稳定器
        // T1~T4：四向各 1 个单格能量核心稳定器；T5~T8：四向各 1 座 3×3 高级稳定器环（垂直于指向核心的轴线，共 36 块）
        if ("draconicevolution".equals(modId)) {
            String leaf = cleanPath.contains("/") ? cleanPath.substring(cleanPath.lastIndexOf('/') + 1) : cleanPath;
            if (leaf.startsWith("energy_core_")) {
                int tier = -1;
                try {
                    tier = Integer.parseInt(leaf.substring("energy_core_".length()));
                } catch (NumberFormatException ignored) {
                    // non-numeric suffix
                }
                if (tier >= 1 && tier <= 8) {
                    int ox = 0, oy = 0, oz = 0;
                    if (root.has("origin") && root.get("origin").isJsonObject()) {
                        JsonObject orig = root.getAsJsonObject("origin");
                        if (orig.has("x")) ox = orig.get("x").getAsInt();
                        if (orig.has("y")) oy = orig.get("y").getAsInt();
                        if (orig.has("z")) oz = orig.get("z").getAsInt();
                    }
                    BlockState stabState = reqBlock("draconicevolution:energy_core_stabilizer");
                    BlockState coreState = reqBlock("draconicevolution:energy_core");
                    if (coreState != null) {
                        icon = new ItemStack(coreState.getBlock());
                    }
                    if (stabState != null) {
                        int radius = Math.max(ox, Math.max(oy, oz));
                        int dist = Math.min(14, radius + 3);
                        boolean advancedRing = tier >= 5;
                        if (!advancedRing) {
                            entries.add(new MultiblockBlueprint.BlockEntry(new BlockPos(ox + dist, oy, oz), stabState));
                            entries.add(new MultiblockBlueprint.BlockEntry(new BlockPos(ox - dist, oy, oz), stabState));
                            entries.add(new MultiblockBlueprint.BlockEntry(new BlockPos(ox, oy, oz + dist), stabState));
                            entries.add(new MultiblockBlueprint.BlockEntry(new BlockPos(ox, oy, oz - dist), stabState));
                        } else {
                            // 东/西稳定器环位于 Y-Z 平面（multiBlockAxis = Axis.X）；南/北稳定器环位于 X-Y 平面（multiBlockAxis = Axis.Z）
                            for (int dy = -1; dy <= 1; dy++) {
                                for (int dz = -1; dz <= 1; dz++) {
                                    entries.add(new MultiblockBlueprint.BlockEntry(new BlockPos(ox + dist, oy + dy, oz + dz), stabState));
                                    entries.add(new MultiblockBlueprint.BlockEntry(new BlockPos(ox - dist, oy + dy, oz + dz), stabState));
                                }
                            }
                            for (int dx = -1; dx <= 1; dx++) {
                                for (int dy = -1; dy <= 1; dy++) {
                                    entries.add(new MultiblockBlueprint.BlockEntry(new BlockPos(ox + dx, oy + dy, oz + dist), stabState));
                                    entries.add(new MultiblockBlueprint.BlockEntry(new BlockPos(ox + dx, oy + dy, oz - dist), stabState));
                                }
                            }
                        }
                    }
                    specialKind = "de_energy_core:" + tier;
                }
            }
        }

        if (entries.size() > 1) {
            addIfValid(out, new MultiblockBlueprint(
                    ResourceLocation.fromNamespaceAndPath(modId, "json_" + cleanPath.replace('/', '_')),
                    modId,
                    resolveModDisplayName(modId),
                    translateGenericMultiblockName(modId, cleanPath),
                    icon,
                    specialKind,
                    entries
            ));
        }
    }

    private static void parseGalidevJsonBlueprint(
            Map<ResourceLocation, MultiblockBlueprint> out,
            String modId,
            String cleanPath,
            JsonObject root
    ) {
        if (!root.has("blocks") || !root.get("blocks").isJsonArray()) return;
        List<MultiblockBlueprint.BlockEntry> entries = new ArrayList<>();
        for (JsonElement el : root.getAsJsonArray("blocks")) {
            JsonObject obj = el.getAsJsonObject();
            if (!obj.has("pos") || !obj.has("state")) continue;
            String stateStr = obj.get("state").getAsString();
            BlockState parsed = PackMultiblockDiscovery.parseBlockStateWithProperties(stateStr);
            if (parsed == null || parsed.isAir()) continue;
            JsonArray posArr = obj.getAsJsonArray("pos");
            if (posArr.size() != 3) continue;
            entries.add(new MultiblockBlueprint.BlockEntry(
                    new BlockPos(posArr.get(0).getAsInt(), posArr.get(1).getAsInt(), posArr.get(2).getAsInt()),
                    parsed
            ));
        }
        if (entries.size() > 1) {
            addIfValid(out, new MultiblockBlueprint(
                    ResourceLocation.fromNamespaceAndPath(modId, "struct_" + cleanPath.replace('/', '_')),
                    modId,
                    resolveModDisplayName(modId),
                    translateGenericMultiblockName(modId, cleanPath),
                    ItemStack.EMPTY,
                    entries
            ));
        }
    }

    private static String translateGenericMultiblockName(String modId, String rawPath) {
        String lower = rawPath.toLowerCase(Locale.ROOT);
        String leaf = lower.contains("/") ? lower.substring(lower.lastIndexOf('/') + 1) : lower;

        // 特定中文映射
        if ("draconicevolution".equals(modId)) {
            if (leaf.startsWith("energy_core_")) {
                return "龙之能量核心 (T" + leaf.substring("energy_core_".length()) + ")";
            }
            if (leaf.contains("reactor")) return "神龙反应堆";
        }
        if ("extendedae_plus".equals(modId) && leaf.contains("ultimate_super_assembler_matrix")) {
            return "终极超级组装矩阵";
        }
        if ("occultism".equals(modId)) {
            String occ = OCCULTISM_ZH_NAMES.get(leaf);
            if (occ != null) return occ;
        }
        String ie = IE_ZH_NAMES.get(leaf);
        if (ie != null) return ie;

        // 优先查找模组自带或汉化包提供的翻译键
        String translated = translateOrFallback(
                "",
                "multiblock." + modId + "." + leaf,
                "block." + modId + "." + leaf,
                "ritual." + modId + "." + leaf,
                "pentacle." + modId + "." + leaf + ".title",
                "book." + modId + ".dictionary_of_spirits.pentacles." + leaf + ".name"
        );
        if (!translated.isEmpty()) {
            return translated;
        }

        // 常见英文多方块词组兜底翻译
        return translateEnglishKeywords(prettifyPath(leaf));
    }

    private static String translateEnglishKeywords(String s) {
        String out = s;
        out = out.replace("Energy Core", "能量核心")
                .replace("Fission Reactor", "裂变反应堆")
                .replace("Fusion Reactor", "聚变反应堆")
                .replace("Thermal Evaporation", "热力蒸馏塔")
                .replace("Pressure Chamber", "压力室")
                .replace("Assembler Matrix", "组装矩阵")
                .replace("Quantum Computer", "量子计算机")
                .replace("Induction Matrix", "感应矩阵")
                .replace("Turbine", "涡轮机")
                .replace("Boiler", "锅炉")
                .replace("Reactor", "反应堆")
                .replace("Altar", "祭坛")
                .replace("Ritual", "仪式")
                .replace("Pentacle", "五芒星阵")
                .replace("Structure", "多方块结构")
                .replace("Multiblock", "多方块")
                .replace("Matrix", "矩阵")
                .replace("Furnace", "熔炉")
                .replace("Crusher", "粉碎机")
                .replace("Mixer", "混合机")
                .replace("Generator", "发电机");
        return out;
    }

    @Nullable
    private static BlockState parseJsonBlockState(JsonElement element) {
        BlockState parsed = PackMultiblockDiscovery.parseFlexibleBlockSpec(element, new ArrayList<>());
        if (parsed != null && !parsed.isAir()) {
            return parsed;
        }
        // 标签尚未同步时的常见方块标签兜底（如龙之进化能量核心 JSON 的 c:storage_blocks/*）
        if (element != null && element.isJsonObject() && element.getAsJsonObject().has("tag")) {
            String tag = element.getAsJsonObject().get("tag").getAsString().trim();
            return switch (tag) {
                case "c:storage_blocks/draconium" -> reqBlock("draconicevolution:draconium_block");
                case "c:storage_blocks/draconium_awakened" -> reqBlock("draconicevolution:awakened_draconium_block");
                case "c:storage_blocks/redstone" -> Blocks.REDSTONE_BLOCK.defaultBlockState();
                default -> null;
            };
        }
        return null;
    }

    // =========================================================================
    // 9. 固定尺寸标准多方块模板（可自定义尺寸/仓口的结构已在 ConfigurableBlueprintFactory 折叠注册）
    // =========================================================================
    private static void registerBuiltinPackTemplates(Map<ResourceLocation, MultiblockBlueprint> out) {
        registerAe2QuantumRing(out);
        registerAe2SpatialFrame(out);

        registerHollowBox(out, "mekanism", "sps_7", "超临界移相器 SPS (7×7×7)", 7, 7, 7,
                "mekanism:sps_casing", "mekanism:structural_glass",
                "mekanism:sps_port", "mekanism:sps_port", null);
        registerMekFusion(out, "fusion_reactor_5", "聚变反应堆 (5×5×5)");

        registerHollowBox(out, "mekanism_extras", "naquadah_reactor_5", "硅岩反应堆 (5×5×5)", 5, 5, 5,
                "mekanism_extras:naquadah_reactor_casing", "mekanismgenerators:reactor_glass",
                "mekanism_extras:naquadah_reactor_controller", "mekanism_extras:naquadah_reactor_port", null);

        registerHollowBox(out, "bigreactors", "reinforced_turbine_5", "强化涡轮机 (5×5×7)", 5, 7, 5,
                "bigreactors:reinforced_turbinecasing", "bigreactors:reinforced_turbineglass",
                "bigreactors:reinforced_turbinecontroller", "bigreactors:reinforced_turbinepowertapfe_active",
                "bigreactors:reinforced_turbinerotorshaft");
        registerHollowBox(out, "bigreactors", "fluidizer_3", "流体化机 (3×3×3)", 3, 3, 3,
                "bigreactors:fluidizercasing", "bigreactors:fluidizerglass",
                "bigreactors:fluidizercontroller", "bigreactors:fluidizeroutputport", null);
        registerHollowBox(out, "bigreactors", "reprocessor_3", "燃料重处理器 (3×3×3)", 3, 3, 3,
                "bigreactors:reprocessorcasing", "bigreactors:reprocessorglass",
                "bigreactors:reprocessorcontroller", "bigreactors:reprocessoroutputport", null);
        registerHollowBox(out, "bigreactors", "energizer_3", "能量存储矩阵 (3×3×3)", 3, 3, 3,
                "bigreactors:energizercasing", "bigreactors:energizercasing",
                "bigreactors:energizercontroller", "bigreactors:energizerpowerportfe_active", "bigreactors:energizercell");
    }

    @Nullable
    private static BlockState reqBlock(String idStr) {
        ResourceLocation rl = ResourceLocation.tryParse(idStr);
        if (rl == null) return null;
        Block b = BuiltInRegistries.BLOCK.get(rl);
        return (b != null && b != Blocks.AIR) ? b.defaultBlockState() : null;
    }

    private static void registerHollowFrame(Map<ResourceLocation, MultiblockBlueprint> out,
                                            String modId, String path, String name,
                                            int sx, int sy, int sz, String blockId) {
        BlockState st = reqBlock(blockId);
        if (st == null) return;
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
        addIfValid(out, new MultiblockBlueprint(
                ResourceLocation.fromNamespaceAndPath(modId, path), modId, resolveModDisplayName(modId), name,
                new ItemStack(st.getBlock()), list
        ));
    }

    private static void registerAe2CraftingCpu(Map<ResourceLocation, MultiblockBlueprint> out, String path, String name, int sx, int sy, int sz) {
        BlockState storage = reqBlock("ae2:64k_crafting_storage");
        if (storage == null) storage = reqBlock("ae2:16k_crafting_storage");
        BlockState accel = reqBlock("ae2:crafting_accelerator");
        BlockState monitor = reqBlock("ae2:crafting_monitor");
        if (storage == null || accel == null || monitor == null) return;

        List<MultiblockBlueprint.BlockEntry> list = new ArrayList<>();
        for (int y = 0; y < sy; y++) {
            for (int z = 0; z < sz; z++) {
                for (int x = 0; x < sx; x++) {
                    BlockState chosen;
                    if (y == sy - 1 && z == 0 && x == sx / 2) chosen = monitor;
                    else if (y == 0) chosen = storage;
                    else chosen = accel;
                    list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), chosen));
                }
            }
        }
        addIfValid(out, new MultiblockBlueprint(
                ResourceLocation.fromNamespaceAndPath("ae2", path), "ae2", resolveModDisplayName("ae2"), name,
                new ItemStack(storage.getBlock()), list
        ));
    }

    private static void registerAe2QuantumRing(Map<ResourceLocation, MultiblockBlueprint> out) {
        BlockState ring = reqBlock("ae2:quantum_ring");
        BlockState link = reqBlock("ae2:quantum_link");
        if (ring == null || link == null) return;
        List<MultiblockBlueprint.BlockEntry> list = new ArrayList<>();
        for (int y = 0; y < 3; y++) {
            for (int x = 0; x < 3; x++) {
                list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, 0), (x == 1 && y == 1) ? link : ring));
            }
        }
        addIfValid(out, new MultiblockBlueprint(
                ResourceLocation.fromNamespaceAndPath("ae2", "quantum_ring"), "ae2", resolveModDisplayName("ae2"),
                "ME 量子网络桥 (3×3×1)", new ItemStack(link.getBlock()), list
        ));
    }

    private static void registerAe2SpatialFrame(Map<ResourceLocation, MultiblockBlueprint> out) {
        BlockState pylon = reqBlock("ae2:spatial_pylon");
        BlockState io = reqBlock("ae2:spatial_io_port");
        if (pylon == null || io == null) return;
        List<MultiblockBlueprint.BlockEntry> list = new ArrayList<>();
        for (int i = 1; i <= 3; i++) {
            list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(i, 0, 0), pylon));
            list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(0, i, 0), pylon));
            list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(0, 0, i), pylon));
        }
        list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(0, 0, 0), io));
        addIfValid(out, new MultiblockBlueprint(
                ResourceLocation.fromNamespaceAndPath("ae2", "spatial_frame_3"), "ae2", resolveModDisplayName("ae2"),
                "ME 空间锚塔基础框架 (4×4×4)", new ItemStack(io.getBlock()), list
        ));
    }

    private static void registerAssemblerMatrix(Map<ResourceLocation, MultiblockBlueprint> out, String path, String name, int size) {
        BlockState frame = reqBlock("extendedae:assembler_matrix_frame");
        BlockState wall = reqBlock("extendedae:assembler_matrix_wall");
        BlockState glass = reqBlock("extendedae:assembler_matrix_glass");
        BlockState pattern = reqBlock("extendedae:assembler_matrix_pattern");
        BlockState crafter = reqBlock("extendedae:assembler_matrix_crafter");
        BlockState speed = reqBlock("extendedae:assembler_matrix_speed");
        if (frame == null || wall == null || glass == null || pattern == null || crafter == null || speed == null) return;

        List<MultiblockBlueprint.BlockEntry> list = new ArrayList<>();
        for (int y = 0; y < size; y++) {
            for (int z = 0; z < size; z++) {
                for (int x = 0; x < size; x++) {
                    int edges = (x == 0 || x == size - 1 ? 1 : 0)
                            + (y == 0 || y == size - 1 ? 1 : 0)
                            + (z == 0 || z == size - 1 ? 1 : 0);
                    BlockState st;
                    if (edges >= 2) st = frame;
                    else if (edges == 1) st = (y == 0 || y == size - 1) ? wall : glass;
                    else if (y == 1) st = pattern;
                    else if (y == size - 2 && size >= 5) st = speed;
                    else st = crafter;
                    list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), st));
                }
            }
        }
        addIfValid(out, new MultiblockBlueprint(
                ResourceLocation.fromNamespaceAndPath("extendedae", path), "extendedae",
                resolveModDisplayName("extendedae"), name, new ItemStack(crafter.getBlock()), list
        ));
    }

    private static void registerQuantumComputer(Map<ResourceLocation, MultiblockBlueprint> out, String path, String name, int size) {
        BlockState structure = reqBlock("advanced_ae:quantum_structure");
        BlockState core = reqBlock("advanced_ae:quantum_core");
        BlockState storage = reqBlock("advanced_ae:quantum_storage_256");
        if (storage == null) storage = reqBlock("advanced_ae:quantum_storage_128");
        BlockState accel = reqBlock("advanced_ae:quantum_accelerator");
        BlockState threader = reqBlock("advanced_ae:quantum_multi_threader");
        if (structure == null || core == null || storage == null || accel == null || threader == null) return;

        int mid = size / 2;
        List<MultiblockBlueprint.BlockEntry> list = new ArrayList<>();
        for (int y = 0; y < size; y++) {
            for (int z = 0; z < size; z++) {
                for (int x = 0; x < size; x++) {
                    boolean shell = (x == 0 || x == size - 1 || y == 0 || y == size - 1 || z == 0 || z == size - 1);
                    BlockState st;
                    if (shell) st = structure;
                    else if (x == mid && y == mid && z == mid) st = core;
                    else if (y == 1) st = storage;
                    else if (y == size - 2 && size >= 5) st = threader;
                    else st = accel;
                    list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), st));
                }
            }
        }
        addIfValid(out, new MultiblockBlueprint(
                ResourceLocation.fromNamespaceAndPath("advanced_ae", path), "advanced_ae",
                resolveModDisplayName("advanced_ae"), name, new ItemStack(core.getBlock()), list
        ));
    }

    private static void registerNeoEcoStorage(Map<ResourceLocation, MultiblockBlueprint> out) {
        BlockState casing = reqBlock("neoecoae:storage_casing");
        BlockState iface = reqBlock("neoecoae:storage_interface");
        BlockState drive = reqBlock("neoecoae:eco_drive");
        BlockState cell = reqBlock("neoecoae:energy_cell_l4");
        BlockState vent = reqBlock("neoecoae:storage_vent");
        if (casing == null || iface == null || drive == null || cell == null || vent == null) return;

        List<MultiblockBlueprint.BlockEntry> list = new ArrayList<>();
        for (int y = 0; y < 3; y++) {
            for (int z = 0; z < 3; z++) {
                for (int x = 0; x < 3; x++) {
                    BlockState st = casing;
                    if (y == 1 && z == 0 && x == 1) st = iface;
                    else if (y == 1 && z == 1 && x == 1) st = drive;
                    else if (y == 1 && z == 2 && x == 1) st = cell;
                    else if (y == 2 && x == 1 && z == 1) st = vent;
                    list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), st));
                }
            }
        }
        addIfValid(out, new MultiblockBlueprint(
                ResourceLocation.fromNamespaceAndPath("neoecoae", "eco_storage_l4"), "neoecoae",
                resolveModDisplayName("neoecoae"), "ECO 存储系统 (3×3×3)", new ItemStack(drive.getBlock()), list
        ));
    }

    private static void registerNeoEcoCrafting(Map<ResourceLocation, MultiblockBlueprint> out) {
        BlockState casing = reqBlock("neoecoae:crafting_casing");
        BlockState ctrl = reqBlock("neoecoae:crafting_system_l4");
        BlockState worker = reqBlock("neoecoae:crafting_worker");
        BlockState bus = reqBlock("neoecoae:crafting_pattern_bus");
        BlockState parallel = reqBlock("neoecoae:crafting_parallel_core_l4");
        BlockState vent = reqBlock("neoecoae:crafting_vent");
        if (casing == null || ctrl == null || worker == null || bus == null || parallel == null || vent == null) return;

        List<MultiblockBlueprint.BlockEntry> list = new ArrayList<>();
        for (int y = 0; y < 3; y++) {
            for (int z = 0; z < 3; z++) {
                for (int x = 0; x < 3; x++) {
                    BlockState st = casing;
                    if (y == 1 && z == 0 && x == 1) st = ctrl;
                    else if (y == 1 && z == 1 && x == 1) st = worker;
                    else if (y == 1 && z == 1 && x == 0) st = bus;
                    else if (y == 1 && z == 1 && x == 2) st = parallel;
                    else if (y == 2 && x == 1 && z == 1) st = vent;
                    list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), st));
                }
            }
        }
        addIfValid(out, new MultiblockBlueprint(
                ResourceLocation.fromNamespaceAndPath("neoecoae", "eco_crafting_l4"), "neoecoae",
                resolveModDisplayName("neoecoae"), "ECO 合成系统 (3×3×3)", new ItemStack(ctrl.getBlock()), list
        ));
    }

    private static void registerNeoEcoComputation(Map<ResourceLocation, MultiblockBlueprint> out) {
        BlockState casing = reqBlock("neoecoae:computation_casing");
        BlockState ctrl = reqBlock("neoecoae:computation_system_l4");
        BlockState drive = reqBlock("neoecoae:computation_drive");
        BlockState thread = reqBlock("neoecoae:computation_threading_core_l4");
        BlockState parallel = reqBlock("neoecoae:computation_parallel_core_l4");
        BlockState cool = reqBlock("neoecoae:computation_cooling_controller_l4");
        if (casing == null || ctrl == null || drive == null || thread == null || parallel == null || cool == null) return;

        List<MultiblockBlueprint.BlockEntry> list = new ArrayList<>();
        for (int y = 0; y < 3; y++) {
            for (int z = 0; z < 3; z++) {
                for (int x = 0; x < 3; x++) {
                    BlockState st = casing;
                    if (y == 1 && z == 0 && x == 1) st = ctrl;
                    else if (y == 1 && z == 1 && x == 1) st = thread;
                    else if (y == 1 && z == 1 && x == 0) st = drive;
                    else if (y == 1 && z == 1 && x == 2) st = parallel;
                    else if (y == 2 && x == 1 && z == 1) st = cool;
                    list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), st));
                }
            }
        }
        addIfValid(out, new MultiblockBlueprint(
                ResourceLocation.fromNamespaceAndPath("neoecoae", "eco_computation_l4"), "neoecoae",
                resolveModDisplayName("neoecoae"), "ECO 计算系统 (3×3×3)", new ItemStack(ctrl.getBlock()), list
        ));
    }

    private static void registerMekEvaporation(Map<ResourceLocation, MultiblockBlueprint> out, String path, String name, int height) {
        BlockState block = reqBlock("mekanism:thermal_evaporation_block");
        BlockState ctrl = reqBlock("mekanism:thermal_evaporation_controller");
        BlockState valve = reqBlock("mekanism:thermal_evaporation_valve");
        BlockState glass = reqBlock("mekanism:structural_glass");
        if (block == null || ctrl == null || valve == null || glass == null) return;

        List<MultiblockBlueprint.BlockEntry> list = new ArrayList<>();
        for (int y = 0; y < height; y++) {
            for (int z = 0; z < 4; z++) {
                for (int x = 0; x < 4; x++) {
                    boolean border = (x == 0 || x == 3 || z == 0 || z == 3);
                    if (y == 0) {
                        list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), block));
                    } else if (border) {
                        boolean corner = (x == 0 || x == 3) && (z == 0 || z == 3);
                        BlockState st;
                        if (y == 1 && z == 0 && x == 1) st = ctrl;
                        else if (y == 1 && z == 0 && x == 2) st = valve;
                        else if (y == 2 && z == 0 && x == 2) st = valve;
                        else if (!corner && y < height - 1) st = glass;
                        else st = block;
                        list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), st));
                    }
                }
            }
        }
        addIfValid(out, new MultiblockBlueprint(
                ResourceLocation.fromNamespaceAndPath("mekanism", path), "mekanism",
                resolveModDisplayName("mekanism"), name, new ItemStack(ctrl.getBlock()), list
        ));
    }

    private static void registerMekBoiler(Map<ResourceLocation, MultiblockBlueprint> out, String path, String name, int sx, int sy, int sz) {
        BlockState casing = reqBlock("mekanism:boiler_casing");
        BlockState valve = reqBlock("mekanism:boiler_valve");
        BlockState glass = reqBlock("mekanism:structural_glass");
        BlockState heater = reqBlock("mekanism:superheating_element");
        BlockState disperser = reqBlock("mekanism:pressure_disperser");
        if (casing == null || valve == null || glass == null || heater == null || disperser == null) return;

        List<MultiblockBlueprint.BlockEntry> list = new ArrayList<>();
        for (int y = 0; y < sy; y++) {
            for (int z = 0; z < sz; z++) {
                for (int x = 0; x < sx; x++) {
                    int edges = (x == 0 || x == sx - 1 ? 1 : 0)
                            + (y == 0 || y == sy - 1 ? 1 : 0)
                            + (z == 0 || z == sz - 1 ? 1 : 0);
                    if (edges >= 2) list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), casing));
                    else if (edges == 1) {
                        if (y == 1 && z == 0 && (x == 1 || x == 2 || x == 3))
                            list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), valve));
                        else if (y == 0 || y == sy - 1)
                            list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), casing));
                        else
                            list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), glass));
                    } else if (y == 1) list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), heater));
                    else if (y == 2) list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), disperser));
                }
            }
        }
        addIfValid(out, new MultiblockBlueprint(
                ResourceLocation.fromNamespaceAndPath("mekanism", path), "mekanism",
                resolveModDisplayName("mekanism"), name, new ItemStack(casing.getBlock()), list
        ));
    }

    private static void registerMekFission(Map<ResourceLocation, MultiblockBlueprint> out, String path, String name, int sx, int sy, int sz) {
        BlockState casing = reqBlock("mekanismgenerators:fission_reactor_casing");
        BlockState glass = reqBlock("mekanismgenerators:reactor_glass");
        BlockState port = reqBlock("mekanismgenerators:fission_reactor_port");
        BlockState fuel = reqBlock("mekanismgenerators:fission_fuel_assembly");
        BlockState rod = reqBlock("mekanismgenerators:control_rod_assembly");
        if (casing == null || glass == null || port == null || fuel == null || rod == null) return;

        List<MultiblockBlueprint.BlockEntry> list = new ArrayList<>();
        for (int y = 0; y < sy; y++) {
            for (int z = 0; z < sz; z++) {
                for (int x = 0; x < sx; x++) {
                    int edges = (x == 0 || x == sx - 1 ? 1 : 0)
                            + (y == 0 || y == sy - 1 ? 1 : 0)
                            + (z == 0 || z == sz - 1 ? 1 : 0);
                    if (edges >= 2) list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), casing));
                    else if (edges == 1) {
                        if (y == 1 && z == 0 && (x == 1 || x == sx - 2))
                            list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), port));
                        else if (y == 0 || y == sy - 1)
                            list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), casing));
                        else
                            list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), glass));
                    } else if (((x + z) & 1) == 0) {
                        if (y == sy - 2) list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), rod));
                        else if (y >= 1 && y < sy - 2) list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), fuel));
                    }
                }
            }
        }
        addIfValid(out, new MultiblockBlueprint(
                ResourceLocation.fromNamespaceAndPath("mekanismgenerators", path), "mekanismgenerators",
                resolveModDisplayName("mekanismgenerators"), name, new ItemStack(casing.getBlock()), list
        ));
    }

    private static void registerMekTurbine(Map<ResourceLocation, MultiblockBlueprint> out, String path, String name, int sx, int sy, int sz) {
        BlockState casing = reqBlock("mekanismgenerators:turbine_casing");
        BlockState valve = reqBlock("mekanismgenerators:turbine_valve");
        BlockState vent = reqBlock("mekanismgenerators:turbine_vent");
        BlockState glass = reqBlock("mekanism:structural_glass");
        BlockState rotor = reqBlock("mekanismgenerators:turbine_rotor");
        BlockState complex = reqBlock("mekanismgenerators:rotational_complex");
        BlockState disperser = reqBlock("mekanism:pressure_disperser");
        BlockState coil = reqBlock("mekanismgenerators:electromagnetic_coil");
        if (casing == null || valve == null || vent == null || glass == null || rotor == null
                || complex == null || disperser == null || coil == null) return;

        int cx = sx / 2;
        int cz = sz / 2;
        int complexY = sy - 3;
        List<MultiblockBlueprint.BlockEntry> list = new ArrayList<>();
        for (int y = 0; y < sy; y++) {
            for (int z = 0; z < sz; z++) {
                for (int x = 0; x < sx; x++) {
                    int edges = (x == 0 || x == sx - 1 ? 1 : 0)
                            + (y == 0 || y == sy - 1 ? 1 : 0)
                            + (z == 0 || z == sz - 1 ? 1 : 0);
                    if (edges >= 2) list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), casing));
                    else if (edges == 1) {
                        if (y == 0) list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), casing));
                        else if (y == sy - 1 || y >= complexY + 1) list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), vent));
                        else if (y == 1 && z == 0 && (x == 1 || x == sx - 2)) list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), valve));
                        else list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), glass));
                    } else {
                        if (x == cx && z == cz && y >= 1 && y < complexY)
                            list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), rotor));
                        else if (y == complexY)
                            list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), (x == cx && z == cz) ? complex : disperser));
                        else if (y == complexY + 1 && Math.abs(x - cx) + Math.abs(z - cz) <= 1)
                            list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), coil));
                    }
                }
            }
        }
        addIfValid(out, new MultiblockBlueprint(
                ResourceLocation.fromNamespaceAndPath("mekanismgenerators", path), "mekanismgenerators",
                resolveModDisplayName("mekanismgenerators"), name, new ItemStack(complex.getBlock()), list
        ));
    }

    private static void registerMekFusion(Map<ResourceLocation, MultiblockBlueprint> out, String path, String name) {
        BlockState frame = reqBlock("mekanismgenerators:fusion_reactor_frame");
        BlockState ctrl = reqBlock("mekanismgenerators:fusion_reactor_controller");
        BlockState port = reqBlock("mekanismgenerators:fusion_reactor_port");
        BlockState glass = reqBlock("mekanismgenerators:reactor_glass");
        if (frame == null || ctrl == null || port == null || glass == null) return;

        List<MultiblockBlueprint.BlockEntry> list = new ArrayList<>();
        for (int y = 0; y < 5; y++) {
            for (int z = 0; z < 5; z++) {
                for (int x = 0; x < 5; x++) {
                    int dx = Math.abs(x - 2);
                    int dy = Math.abs(y - 2);
                    int dz = Math.abs(z - 2);
                    int manhattan = dx + dy + dz;
                    int maxAxis = Math.max(dx, Math.max(dy, dz));
                    if (maxAxis == 2 && manhattan <= 4) {
                        BlockState st = frame;
                        if (y == 4 && x == 2 && z == 2) st = ctrl;
                        else if (y == 2 && z == 0 && x == 2) st = port;
                        else if (y == 2 && z == 4 && x == 2) st = port;
                        else if (manhattan == 2) st = glass;
                        list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), st));
                    }
                }
            }
        }
        addIfValid(out, new MultiblockBlueprint(
                ResourceLocation.fromNamespaceAndPath("mekanismgenerators", path), "mekanismgenerators",
                resolveModDisplayName("mekanismgenerators"), name, new ItemStack(ctrl.getBlock()), list
        ));
    }

    private static void registerErReactor(Map<ResourceLocation, MultiblockBlueprint> out,
                                          String path, String name, int size,
                                          String casingId, String glassId, String ctrlId,
                                          String powerId, String accessId, String fuelId, String rodId) {
        BlockState casing = reqBlock(casingId);
        BlockState glass = reqBlock(glassId);
        BlockState ctrl = reqBlock(ctrlId);
        BlockState power = reqBlock(powerId);
        BlockState access = reqBlock(accessId);
        BlockState fuel = reqBlock(fuelId);
        BlockState rod = reqBlock(rodId);
        if (casing == null || glass == null || ctrl == null || power == null || access == null || fuel == null || rod == null) return;

        int mid = size / 2;
        List<MultiblockBlueprint.BlockEntry> list = new ArrayList<>();
        for (int y = 0; y < size; y++) {
            for (int z = 0; z < size; z++) {
                for (int x = 0; x < size; x++) {
                    int edges = (x == 0 || x == size - 1 ? 1 : 0)
                            + (y == 0 || y == size - 1 ? 1 : 0)
                            + (z == 0 || z == size - 1 ? 1 : 0);
                    if (edges >= 2) list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), casing));
                    else if (edges == 1) {
                        if (y == 1 && z == 0 && x == mid) list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), ctrl));
                        else if (y == 1 && x == 0 && z == mid) list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), power));
                        else if (y == 1 && x == size - 1 && z == mid) list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), access));
                        else if (y == size - 1 && x == mid && z == mid) list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), rod));
                        else if (y == 0 || y == size - 1) list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), casing));
                        else list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), glass));
                    } else if (x == mid && z == mid) {
                        list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), fuel));
                    }
                }
            }
        }
        addIfValid(out, new MultiblockBlueprint(
                ResourceLocation.fromNamespaceAndPath("bigreactors", path), "bigreactors",
                resolveModDisplayName("bigreactors"), name, new ItemStack(ctrl.getBlock()), list
        ));
    }

    private static void registerHollowBox(Map<ResourceLocation, MultiblockBlueprint> out,
                                          String modId, String path, String name,
                                          int sx, int sy, int sz,
                                          String casingId, String glassId,
                                          String ctrlId, String portId, @Nullable String coreId) {
        BlockState casing = reqBlock(casingId);
        BlockState glass = reqBlock(glassId);
        BlockState ctrl = reqBlock(ctrlId);
        BlockState port = reqBlock(portId);
        BlockState core = coreId != null ? reqBlock(coreId) : null;
        if (casing == null || ctrl == null) return;
        if (glass == null) glass = casing;
        if (port == null) port = casing;

        int midX = sx / 2;
        int midY = sy / 2;
        int midZ = sz / 2;
        List<MultiblockBlueprint.BlockEntry> list = new ArrayList<>();
        for (int y = 0; y < sy; y++) {
            for (int z = 0; z < sz; z++) {
                for (int x = 0; x < sx; x++) {
                    int edges = (x == 0 || x == sx - 1 ? 1 : 0)
                            + (y == 0 || y == sy - 1 ? 1 : 0)
                            + (z == 0 || z == sz - 1 ? 1 : 0);
                    if (edges >= 2) list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), casing));
                    else if (edges == 1) {
                        if (y == 1 && z == 0 && x == midX) list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), MultiblockBlueprint.withFacing(ctrl, Direction.NORTH)));
                        else if (y == 1 && z == sz - 1 && x == midX) list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), MultiblockBlueprint.withFacing(port, Direction.SOUTH)));
                        else if (y == 0 || y == sy - 1) list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), casing));
                        else list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), glass));
                    } else if (core != null && x == midX && y == midY && z == midZ) {
                        list.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), core));
                    }
                }
            }
        }
        addIfValid(out, new MultiblockBlueprint(
                ResourceLocation.fromNamespaceAndPath(modId, path), modId,
                resolveModDisplayName(modId), name, new ItemStack(ctrl.getBlock()), list
        ));
    }

    @Nullable
    private static Method findMethod(Class<?> cls, String name, Class<?>... params) {
        try {
            return cls.getMethod(name, params);
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Nullable
    private static Object findNoArg(Object target, String methodName) {
        try {
            return target.getClass().getMethod(methodName).invoke(target);
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Nullable
    private static Object findFieldValue(Object target, String fieldName) {
        try {
            Field f = target.getClass().getDeclaredField(fieldName);
            f.setAccessible(true);
            return f.get(target);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String prettifyPath(String raw) {
        String s = raw.replace('/', ' ').replace('_', ' ').replace('-', ' ').trim();
        if (s.isEmpty()) return raw;
        String[] parts = s.split("\\s+");
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p.isEmpty()) continue;
            if (!sb.isEmpty()) sb.append(' ');
            sb.append(Character.toUpperCase(p.charAt(0)));
            if (p.length() > 1) {
                sb.append(p.substring(1).toLowerCase(Locale.ROOT));
            }
        }
        return sb.toString();
    }
}
