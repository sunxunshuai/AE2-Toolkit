package com.ae2toolkit.module.builder;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ae2toolkit.Ae2Toolkit;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.neoforged.fml.ModList;
import org.jetbrains.annotations.Nullable;

/**
 * 整合包通用多方块框架发现器 & AE2 Toolkit 官方数据驱动 JSON 蓝图加载器（全纯反射隔离，零第三方静态 import）：
 * - 官方 JSON API：{@code data/<namespace>/ae2toolkit/multiblocks/*.json}（支持 KubeJS / 数据包 / 模组内置、{@code #tag} 与多选替代白名单）；
 * - Modular Machinery Reborn ({@code mmreborn})：自动读取 {@code ModularMachineryReborn.MACHINES} 及方块替代组；
 * - CustomMachinery ({@code custommachinery})：自动读取 {@code CustomMachinery.MACHINES} 结构需求；
 * - Modern Industrialization ({@code modern_industrialization})：自动读取 {@code ReiMachineRecipes.multiblockShapes}（含附属及 KubeJS 自定义机器）；
 * - Multiblocked2 ({@code mbd2})：自动读取 {@code MBDRegistries.MACHINE_DEFINITIONS} 多方块形态；
 * - AnvilCraft ({@code anvilcraft})：自动解析 {@code anvilcraft:multiblock_conversion} 配方结构。
 */
public final class PackMultiblockDiscovery {
    private static final int MAX_BLOCKS_PER_BLUEPRINT = 150_000;

    private PackMultiblockDiscovery() {
    }

    public static void discoverAll(
            Map<ResourceLocation, MultiblockBlueprint> out,
            @Nullable Level level,
            @Nullable ResourceManager rm
    ) {
        // 1. AE2 Toolkit 官方数据驱动 JSON 蓝图（数据包 / KubeJS / 模组内置）
        if (rm != null) {
            discoverAe2ToolkitJson(out, rm);
            discoverAnvilCraftRecipes(out, rm);
        }
        discoverAe2ToolkitJsonFromModJars(out);

        // 2. 整合包主流 1.21.1 多方块框架运行时反射自动发现
        discoverModularMachineryReborn(out);
        discoverCustomMachinery(out, level);
        discoverModernIndustrialization(out);
        discoverMultiblocked2(out);
    }

    // =========================================================================
    // 1. AE2 Toolkit 官方数据驱动 JSON 蓝图：data/<ns>/ae2toolkit/multiblocks/*.json
    // =========================================================================

    private static void discoverAe2ToolkitJson(Map<ResourceLocation, MultiblockBlueprint> out, ResourceManager rm) {
        try {
            Map<ResourceLocation, Resource> found = rm.listResources("ae2toolkit/multiblocks", rl -> rl.getPath().endsWith(".json"));
            for (Map.Entry<ResourceLocation, Resource> entry : found.entrySet()) {
                try (InputStreamReader reader = new InputStreamReader(entry.getValue().open(), StandardCharsets.UTF_8)) {
                    JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
                    MultiblockBlueprint bp = parseAe2ToolkitJsonBlueprint(entry.getKey(), root);
                    if (bp != null && !bp.blocks().isEmpty() && bp.totalBlocks() <= MAX_BLOCKS_PER_BLUEPRINT) {
                        out.put(bp.id(), bp); // 数据包/KubeJS 显式定义允许覆盖同名内置蓝图
                    }
                } catch (Throwable t) {
                    Ae2Toolkit.LOGGER.debug("[ae2toolkit] Failed to parse JSON multiblock {}: {}", entry.getKey(), t.toString());
                }
            }
        } catch (Throwable ignored) {
            // ignore
        }
    }

    private static void discoverAe2ToolkitJsonFromModJars(Map<ResourceLocation, MultiblockBlueprint> out) {
        try {
            ModList modList = ModList.get();
            if (modList == null) return;
            for (var modFileInfo : modList.getModFiles()) {
                var modFile = modFileInfo.getFile();
                for (var modInfo : modFileInfo.getMods()) {
                    String ns = modInfo.getModId();
                    java.nio.file.Path dir = modFile.findResource("data", ns, "ae2toolkit", "multiblocks");
                    if (dir == null || !java.nio.file.Files.isDirectory(dir)) {
                        continue;
                    }
                    try (var stream = java.nio.file.Files.walk(dir, 3)) {
                        stream.filter(p -> java.nio.file.Files.isRegularFile(p) && p.getFileName().toString().endsWith(".json"))
                                .forEach(p -> {
                                    try (var reader = java.nio.file.Files.newBufferedReader(p, StandardCharsets.UTF_8)) {
                                        JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
                                        String rel = dir.relativize(p).toString().replace('\\', '/');
                                        ResourceLocation srcRl = ResourceLocation.fromNamespaceAndPath(ns, "ae2toolkit/multiblocks/" + rel);
                                        MultiblockBlueprint bp = parseAe2ToolkitJsonBlueprint(srcRl, root);
                                        if (bp != null && !bp.blocks().isEmpty() && bp.totalBlocks() <= MAX_BLOCKS_PER_BLUEPRINT) {
                                            out.putIfAbsent(bp.id(), bp);
                                        }
                                    } catch (Throwable ignored) {
                                        // skip
                                    }
                                });
                    }
                }
            }
        } catch (Throwable ignored) {
            // ignore
        }
    }

    /**
     * 解析 AE2 Toolkit 官方数据驱动 JSON 格式（同时注册 {@code #tag} / {@code alternatives} / {@code replaceGroups} 到合法替换白名单）。
     */
    @Nullable
    public static MultiblockBlueprint parseAe2ToolkitJsonBlueprint(ResourceLocation sourceRl, JsonObject root) {
        if (root == null) return null;
        String cleanPath = sourceRl.getPath()
                .replace("ae2toolkit/multiblocks/", "")
                .replace(".json", "");
        ResourceLocation id = root.has("id")
                ? ResourceLocation.tryParse(root.get("id").getAsString())
                : ResourceLocation.fromNamespaceAndPath(sourceRl.getNamespace(), cleanPath);
        if (id == null) {
            id = ResourceLocation.fromNamespaceAndPath(sourceRl.getNamespace(), cleanPath);
        }
        String modId = root.has("modId") && !root.get("modId").getAsString().isBlank()
                ? root.get("modId").getAsString()
                : id.getNamespace();
        String specialKind = root.has("specialKind") ? root.get("specialKind").getAsString() : "";

        List<List<Block>> dynamicReplaceGroups = new ArrayList<>();
        List<MultiblockBlueprint.BlockEntry> entries = new ArrayList<>();

        // A. 分层字符模板（layers / pattern / structure + keys）
        JsonArray layers = root.has("layers") && root.get("layers").isJsonArray() ? root.getAsJsonArray("layers")
                : (root.has("pattern") && root.get("pattern").isJsonArray() ? root.getAsJsonArray("pattern")
                : (root.has("structure") && root.get("structure").isJsonArray() ? root.getAsJsonArray("structure") : null));
        if (layers != null && root.has("keys") && root.get("keys").isJsonObject()) {
            Map<Character, BlockState> keyMap = new LinkedHashMap<>();
            JsonObject keysObj = root.getAsJsonObject("keys");
            for (Map.Entry<String, JsonElement> ke : keysObj.entrySet()) {
                if (ke.getKey().isEmpty()) continue;
                char ch = ke.getKey().charAt(0);
                List<Block> alts = new ArrayList<>();
                BlockState primary = parseFlexibleBlockSpec(ke.getValue(), alts);
                if (primary != null && !primary.isAir()) {
                    keyMap.put(ch, primary);
                    if (alts.size() > 1) {
                        dynamicReplaceGroups.add(List.copyOf(alts));
                    }
                }
            }
            for (int y = 0; y < layers.size(); y++) {
                JsonElement layerEl = layers.get(y);
                if (!layerEl.isJsonArray()) continue;
                JsonArray rows = layerEl.getAsJsonArray();
                for (int z = 0; z < rows.size(); z++) {
                    String row = rows.get(z).getAsString();
                    for (int x = 0; x < row.length(); x++) {
                        char ch = row.charAt(x);
                        if (ch == ' ' || ch == '_') continue;
                        BlockState st = keyMap.get(ch);
                        if (st != null && !st.isAir()) {
                            entries.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), st));
                        }
                    }
                }
            }
        }

        // B. 显式坐标列表模式（blocks: [{pos: [x,y,z], state: "..."}]）
        if (entries.isEmpty() && root.has("blocks") && root.get("blocks").isJsonArray()) {
            for (JsonElement el : root.getAsJsonArray("blocks")) {
                if (!el.isJsonObject()) continue;
                JsonObject obj = el.getAsJsonObject();
                if (!obj.has("pos") || !obj.get("pos").isJsonArray()) continue;
                JsonArray posArr = obj.getAsJsonArray("pos");
                if (posArr.size() != 3) continue;
                JsonElement stateEl = obj.has("state") ? obj.get("state") : obj.get("block");
                if (stateEl == null) continue;
                List<Block> alts = new ArrayList<>();
                BlockState st = parseFlexibleBlockSpec(stateEl, alts);
                if (st != null && !st.isAir()) {
                    entries.add(new MultiblockBlueprint.BlockEntry(
                            new BlockPos(posArr.get(0).getAsInt(), posArr.get(1).getAsInt(), posArr.get(2).getAsInt()),
                            st
                    ));
                    if (alts.size() > 1) {
                        dynamicReplaceGroups.add(List.copyOf(alts));
                    }
                }
            }
        }

        if (entries.isEmpty()) {
            return null;
        }

        // C. 显式声明的 replaceGroups
        if (root.has("replaceGroups") && root.get("replaceGroups").isJsonArray()) {
            for (JsonElement grpEl : root.getAsJsonArray("replaceGroups")) {
                if (!grpEl.isJsonArray()) continue;
                List<Block> grp = new ArrayList<>();
                for (JsonElement itemEl : grpEl.getAsJsonArray()) {
                    collectBlocksFromStringSpec(itemEl.getAsString(), grp);
                }
                if (grp.size() > 1) {
                    dynamicReplaceGroups.add(List.copyOf(grp));
                }
            }
        }

        // D. 图标与 i18n 名称解析
        ItemStack icon = ItemStack.EMPTY;
        if (root.has("icon")) {
            ResourceLocation iconRl = ResourceLocation.tryParse(root.get("icon").getAsString());
            if (iconRl != null) {
                Item item = BuiltInRegistries.ITEM.get(iconRl);
                if (item != Items.AIR) {
                    icon = new ItemStack(item);
                } else {
                    Block b = BuiltInRegistries.BLOCK.get(iconRl);
                    if (b != Blocks.AIR) {
                        icon = new ItemStack(b);
                    }
                }
            }
        }

        String displayName = null;
        if (root.has("nameKey")) {
            String key = root.get("nameKey").getAsString();
            String tr = Component.translatable(key).getString();
            if (!tr.equals(key) && !tr.isBlank()) {
                displayName = tr;
            }
        }
        if ((displayName == null || displayName.isBlank()) && root.has("name")) {
            String raw = root.get("name").getAsString();
            String tr = Component.translatable(raw).getString();
            displayName = (!tr.equals(raw) && !tr.isBlank()) ? tr : raw;
        }
        if (displayName == null || displayName.isBlank()) {
            displayName = MultiblockCatalog.resolveGenericMultiblockName(modId, id.getPath(), icon);
        }

        if (!dynamicReplaceGroups.isEmpty()) {
            MultiblockBlockPalette.registerDynamicGroups(id, dynamicReplaceGroups);
        }

        // E. 可选建造必需工具（requiredItem: "mod:item" 或 {"item": "mod:item", "vaultOnly": false}）
        if (root.has("requiredItem") && !root.get("requiredItem").isJsonNull()) {
            JsonElement reqEl = root.get("requiredItem");
            ResourceLocation reqItemId = null;
            boolean vaultOnly = false;
            if (reqEl.isJsonPrimitive()) {
                reqItemId = ResourceLocation.tryParse(reqEl.getAsString().trim());
            } else if (reqEl.isJsonObject()) {
                JsonObject reqObj = reqEl.getAsJsonObject();
                if (reqObj.has("item")) {
                    reqItemId = ResourceLocation.tryParse(reqObj.get("item").getAsString().trim());
                }
                if (reqObj.has("vaultOnly")) {
                    vaultOnly = reqObj.get("vaultOnly").getAsBoolean();
                }
            }
            if (reqItemId != null) {
                com.ae2toolkit.api.Ae2ToolkitApi.registerDynamicRequiredItem(id, reqItemId, vaultOnly);
            }
        }

        // F. 可选 3D 预览外观映射（previewAfter / previewPowered: {"mod:block_a": "mod:block_b[formed=true]"}）
        registerJsonPreviewOverrides(root, "previewAfter", MultiblockBlueprint.PreviewMode.AFTER_BUILD);
        registerJsonPreviewOverrides(root, "previewPowered", MultiblockBlueprint.PreviewMode.POWERED);

        return new MultiblockBlueprint(
                id,
                modId,
                MultiblockCatalog.resolveModDisplayName(modId),
                displayName,
                icon,
                specialKind,
                entries
        );
    }

    private static void registerJsonPreviewOverrides(
            JsonObject root,
            String fieldName,
            MultiblockBlueprint.PreviewMode mode
    ) {
        if (!root.has(fieldName) || !root.get(fieldName).isJsonObject()) {
            return;
        }
        JsonObject mapObj = root.getAsJsonObject(fieldName);
        for (Map.Entry<String, JsonElement> entry : mapObj.entrySet()) {
            ResourceLocation srcId = ResourceLocation.tryParse(entry.getKey().trim());
            if (srcId == null) continue;
            BlockState targetState = parseFlexibleBlockSpec(entry.getValue(), new ArrayList<>());
            if (targetState != null && !targetState.isAir()) {
                com.ae2toolkit.api.Ae2ToolkitApi.registerDynamicPreviewOverride(srcId, mode, targetState);
            }
        }
    }

    /**
     * 解析灵活的方块定义：支持 `"mod:block[prop=val]"`、`"#tag"`、或 `{"block": "...", "alternatives": [...]}`。
     */
    @Nullable
    public static BlockState parseFlexibleBlockSpec(JsonElement el, List<Block> alternativesOut) {
        if (el == null || el.isJsonNull()) return null;
        if (el.isJsonPrimitive()) {
            String s = el.getAsString().trim();
            if (s.isEmpty() || "minecraft:air".equals(s)) return null;
            if (s.startsWith("#")) {
                collectBlocksFromTag(s.substring(1), alternativesOut);
                return alternativesOut.isEmpty() ? null : alternativesOut.get(0).defaultBlockState();
            }
            BlockState st = parseBlockStateWithProperties(s);
            if (st != null && !st.isAir() && !alternativesOut.contains(st.getBlock())) {
                alternativesOut.add(st.getBlock());
            }
            return st;
        }
        if (el.isJsonObject()) {
            JsonObject obj = el.getAsJsonObject();
            BlockState primary = null;
            if (obj.has("block")) {
                primary = parseFlexibleBlockSpec(obj.get("block"), alternativesOut);
            } else if (obj.has("state")) {
                primary = parseFlexibleBlockSpec(obj.get("state"), alternativesOut);
            } else if (obj.has("id")) {
                primary = parseFlexibleBlockSpec(obj.get("id"), alternativesOut);
            } else if (obj.has("tag")) {
                collectBlocksFromTag(obj.get("tag").getAsString(), alternativesOut);
                if (!alternativesOut.isEmpty()) {
                    primary = alternativesOut.get(0).defaultBlockState();
                }
            }
            if (obj.has("alternatives") && obj.get("alternatives").isJsonArray()) {
                for (JsonElement altEl : obj.getAsJsonArray("alternatives")) {
                    if (altEl.isJsonPrimitive()) {
                        collectBlocksFromStringSpec(altEl.getAsString(), alternativesOut);
                    }
                }
            }
            if (primary == null && !alternativesOut.isEmpty()) {
                primary = alternativesOut.get(0).defaultBlockState();
            }
            if (primary != null && !primary.isAir()) {
                if (obj.has("properties") && obj.get("properties").isJsonObject()) {
                    primary = applyPropertiesFromJson(primary, obj.getAsJsonObject("properties"));
                }
                if (obj.has("states") && obj.get("states").isJsonObject()) {
                    primary = applyPropertiesFromJson(primary, obj.getAsJsonObject("states"));
                }
                if (obj.has("state") && obj.get("state").isJsonObject()) {
                    primary = applyPropertiesFromJson(primary, obj.getAsJsonObject("state"));
                }
            }
            return primary;
        }
        return null;
    }

    private static void collectBlocksFromStringSpec(String spec, List<Block> out) {
        if (spec == null || spec.isBlank()) return;
        String s = spec.trim();
        if (s.startsWith("#")) {
            collectBlocksFromTag(s.substring(1), out);
        } else {
            BlockState st = parseBlockStateWithProperties(s);
            if (st != null && !st.isAir() && !out.contains(st.getBlock())) {
                out.add(st.getBlock());
            }
        }
    }

    private static void collectBlocksFromTag(String tagIdStr, List<Block> out) {
        ResourceLocation tagRl = ResourceLocation.tryParse(tagIdStr);
        if (tagRl == null) return;
        try {
            TagKey<Block> key = TagKey.create(Registries.BLOCK, tagRl);
            var tagOpt = BuiltInRegistries.BLOCK.getTag(key);
            if (tagOpt.isPresent()) {
                int added = 0;
                for (Holder<Block> holder : tagOpt.get()) {
                    Block b = holder.value();
                    if (b != Blocks.AIR && !out.contains(b)) {
                        out.add(b);
                        if (++added >= 32) break;
                    }
                }
            }
        } catch (Throwable ignored) {
            // ignore in headless test without bound tags
        }
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    public static BlockState applyPropertiesFromJson(BlockState base, JsonObject propsObj) {
        if (base == null || base.isAir() || propsObj == null) {
            return base;
        }
        BlockState state = base;
        Block block = base.getBlock();
        for (Map.Entry<String, JsonElement> pe : propsObj.entrySet()) {
            if (!pe.getValue().isJsonPrimitive()) continue;
            Property prop = block.getStateDefinition().getProperty(pe.getKey().trim());
            if (prop != null) {
                Optional<?> parsed = prop.getValue(pe.getValue().getAsString().trim());
                if (parsed.isPresent()) {
                    try {
                        state = state.setValue(prop, (Comparable) parsed.get());
                    } catch (Throwable ignored) {
                        // keep default
                    }
                }
            }
        }
        return state;
    }

    /**
     * 解析含方块状态属性的方块字符串（如 {@code "minecraft:furnace[facing=north,lit=false]"}）。
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    @Nullable
    public static BlockState parseBlockStateWithProperties(String spec) {
        if (spec == null || spec.isBlank()) return null;
        String trimmed = spec.trim();
        int bracket = trimmed.indexOf('[');
        String blockIdStr = bracket >= 0 ? trimmed.substring(0, bracket).trim() : trimmed;
        ResourceLocation rl = ResourceLocation.tryParse(blockIdStr);
        if (rl == null) return null;
        Block block = BuiltInRegistries.BLOCK.get(rl);
        if (block == null || block == Blocks.AIR) return null;
        BlockState state = block.defaultBlockState();
        if (bracket >= 0 && trimmed.endsWith("]")) {
            String propsStr = trimmed.substring(bracket + 1, trimmed.length() - 1);
            for (String pair : propsStr.split(",")) {
                int eq = pair.indexOf('=');
                if (eq <= 0) continue;
                String propName = pair.substring(0, eq).trim();
                String valName = pair.substring(eq + 1).trim();
                Property prop = block.getStateDefinition().getProperty(propName);
                if (prop != null) {
                    Optional<?> parsed = prop.getValue(valName);
                    if (parsed.isPresent()) {
                        try {
                            state = state.setValue(prop, (Comparable) parsed.get());
                        } catch (Throwable ignored) {
                            // keep default
                        }
                    }
                }
            }
        }
        return state;
    }

    // =========================================================================
    // 2. Modular Machinery Reborn (mmreborn — Infinity Legacy II)
    // =========================================================================

    private static void discoverModularMachineryReborn(Map<ResourceLocation, MultiblockBlueprint> out) {
        if (!isModLoaded("modular_machinery_reborn")) {
            return;
        }
        try {
            Class<?> mmrCls = Class.forName("es.degrassi.mmreborn.ModularMachineryReborn");
            Field machinesField = mmrCls.getField("MACHINES");
            Field blocksField = mmrCls.getField("MACHINES_BLOCK");
            Object machinesObj = machinesField.get(null);
            Object blocksObj = blocksField.get(null);
            if (!(machinesObj instanceof Map<?, ?> machinesMap)) return;
            Map<?, ?> controllerMap = (blocksObj instanceof Map<?, ?> m) ? m : Map.of();

            for (Map.Entry<?, ?> e : machinesMap.entrySet()) {
                if (!(e.getKey() instanceof ResourceLocation machineId) || e.getValue() == null) continue;
                Object machine = e.getValue();
                if (Boolean.TRUE.equals(invokeNoArg(machine, "isDummy"))) continue;
                Object structure = invokeNoArg(machine, "getPattern");
                if (structure == null) continue;

                Object blocksMapObj = structure.getClass().getMethod("getBlocks", Direction.class)
                        .invoke(structure, Direction.NORTH);
                if (!(blocksMapObj instanceof Map<?, ?> relMap) || relMap.isEmpty()) continue;

                Block controllerBlock = null;
                Object ctrlObj = controllerMap.get(machineId);
                if (ctrlObj instanceof Block b && b != Blocks.AIR) {
                    controllerBlock = b;
                }

                List<MultiblockBlueprint.BlockEntry> entries = new ArrayList<>();
                List<List<Block>> replaceGroups = new ArrayList<>();
                Set<String> seenGroups = new LinkedHashSet<>();
                boolean hasOrigin = false;

                for (Map.Entry<?, ?> pe : relMap.entrySet()) {
                    if (!(pe.getKey() instanceof BlockPos relPos) || pe.getValue() == null) continue;
                    Object ingredient = pe.getValue();
                    if (relPos.equals(BlockPos.ZERO) && controllerBlock != null) {
                        entries.add(new MultiblockBlueprint.BlockEntry(relPos,
                                MultiblockBlueprint.withFacing(controllerBlock.defaultBlockState(), Direction.NORTH)));
                        hasOrigin = true;
                        continue;
                    }
                    List<BlockState> states = extractMmrIngredientStates(ingredient);
                    if (states.isEmpty()) continue;
                    entries.add(new MultiblockBlueprint.BlockEntry(relPos, states.get(0)));
                    if (states.size() > 1) {
                        List<Block> grp = uniqueBlocks(states);
                        if (grp.size() > 1 && seenGroups.add(groupKey(grp))) {
                            replaceGroups.add(grp);
                        }
                    }
                }
                if (!hasOrigin && controllerBlock != null) {
                    entries.add(new MultiblockBlueprint.BlockEntry(BlockPos.ZERO,
                            MultiblockBlueprint.withFacing(controllerBlock.defaultBlockState(), Direction.NORTH)));
                }
                if (entries.size() <= 1 || entries.size() > MAX_BLOCKS_PER_BLUEPRINT) continue;

                String name = resolveComponentOrFallback(invokeNoArg(machine, "getName"),
                        MultiblockCatalog.resolveGenericMultiblockName("modular_machinery_reborn", machineId.getPath(),
                                controllerBlock != null ? new ItemStack(controllerBlock) : ItemStack.EMPTY));
                ResourceLocation bpId = ResourceLocation.fromNamespaceAndPath("modular_machinery_reborn",
                        "mmr_" + machineId.getNamespace() + "_" + machineId.getPath());
                if (!replaceGroups.isEmpty()) {
                    MultiblockBlockPalette.registerDynamicGroups(bpId, replaceGroups);
                }
                ItemStack icon = controllerBlock != null ? new ItemStack(controllerBlock) : ItemStack.EMPTY;
                out.putIfAbsent(bpId, new MultiblockBlueprint(
                        bpId,
                        "modular_machinery_reborn",
                        MultiblockCatalog.resolveModDisplayName("modular_machinery_reborn"),
                        name,
                        icon,
                        "mmreborn",
                        entries
                ));
            }
        } catch (Throwable t) {
            Ae2Toolkit.LOGGER.debug("[ae2toolkit] MMR discovery skipped: {}", t.toString());
        }
    }

    private static List<BlockState> extractMmrIngredientStates(Object ingredient) {
        List<BlockState> out = new ArrayList<>();
        try {
            Object listObj = invokeNoArg(ingredient, "getAll");
            if (listObj instanceof Collection<?> col) {
                for (Object pbs : col) {
                    if (pbs == null) continue;
                    Object stObj = invokeNoArg(pbs, "getBlockState");
                    if (stObj instanceof BlockState st && !st.isAir()) {
                        out.add(st);
                        if (out.size() >= 16) break;
                    }
                }
            }
        } catch (Throwable ignored) {
            // ignore
        }
        return out;
    }

    // =========================================================================
    // 3. CustomMachinery (custommachinery — StoneBlock 4 / Infinity Legacy II / ALLALLALL)
    // =========================================================================

    private static void discoverCustomMachinery(Map<ResourceLocation, MultiblockBlueprint> out, @Nullable Level level) {
        if (!isModLoaded("custommachinery") || level == null) {
            return;
        }
        try {
            Class<?> cmCls = Class.forName("fr.frinn.custommachinery.CustomMachinery");
            Object machinesObj = cmCls.getField("MACHINES").get(null);
            Object customBlocksObj = cmCls.getField("CUSTOM_BLOCK_MACHINES").get(null);
            if (!(machinesObj instanceof Map<?, ?> machinesMap) || machinesMap.isEmpty()) return;
            Map<?, ?> customBlocks = (customBlocksObj instanceof Map<?, ?> m) ? m : Map.of();

            Block defaultCmBlock = BuiltInRegistries.BLOCK.get(
                    ResourceLocation.fromNamespaceAndPath("custommachinery", "custom_machine_block"));

            // 扫描 RecipeManager 中带有 StructureRequirement 的 CustomMachinery 配方，映射回所属机器 ID
            Map<ResourceLocation, Object> structureByMachine = new LinkedHashMap<>();
            Class<?> structReqCls = Class.forName("fr.frinn.custommachinery.common.requirement.StructureRequirement");
            for (var holder : level.getRecipeManager().getRecipes()) {
                Object recipe = holder.value();
                if (recipe == null || !recipe.getClass().getName().contains("custommachinery")) continue;
                Object machineIdObj = invokeNoArg(recipe, "getMachineId");
                if (!(machineIdObj instanceof ResourceLocation mid) || structureByMachine.containsKey(mid)) continue;
                Object reqsObj = invokeNoArg(recipe, "getRequirements");
                if (!(reqsObj instanceof Collection<?> reqs)) continue;
                for (Object req : reqs) {
                    if (structReqCls.isInstance(req)) {
                        Object bs = invokeNoArg(req, "getStructure");
                        if (bs == null) bs = readField(req, "structure");
                        if (bs != null) {
                            structureByMachine.put(mid, bs);
                            break;
                        }
                    }
                }
            }

            for (Map.Entry<ResourceLocation, Object> e : structureByMachine.entrySet()) {
                ResourceLocation mid = e.getKey();
                Object blockStructure = e.getValue();
                Object machine = machinesMap.get(mid);
                Object blocksMapObj = blockStructure.getClass().getMethod("getBlocks", Direction.class)
                        .invoke(blockStructure, Direction.NORTH);
                if (!(blocksMapObj instanceof Map<?, ?> relMap) || relMap.isEmpty()) continue;

                Block controllerBlock = (customBlocks.get(mid) instanceof Block cb && cb != Blocks.AIR)
                        ? cb : defaultCmBlock;
                List<MultiblockBlueprint.BlockEntry> entries = new ArrayList<>();
                List<List<Block>> replaceGroups = new ArrayList<>();
                Set<String> seenGroups = new LinkedHashSet<>();

                for (Map.Entry<?, ?> pe : relMap.entrySet()) {
                    if (!(pe.getKey() instanceof BlockPos relPos) || !(pe.getValue() instanceof List<?> ingList)) continue;
                    List<BlockState> states = new ArrayList<>();
                    for (Object ing : ingList) {
                        if (ing == null) continue;
                        if (Boolean.TRUE.equals(invokeNoArg(ing, "not"))) continue;
                        Object allObj = invokeNoArg(ing, "getAll");
                        if (allObj instanceof Collection<?> col) {
                            for (Object pbs : col) {
                                Object stObj = invokeNoArg(pbs, "getBlockState");
                                if (stObj instanceof BlockState st && !st.isAir()) {
                                    states.add(st);
                                    if (states.size() >= 16) break;
                                }
                            }
                        }
                    }
                    if (!states.isEmpty()) {
                        entries.add(new MultiblockBlueprint.BlockEntry(relPos, states.get(0)));
                        List<Block> grp = uniqueBlocks(states);
                        if (grp.size() > 1 && seenGroups.add(groupKey(grp))) {
                            replaceGroups.add(grp);
                        }
                    }
                }
                if (controllerBlock != null && controllerBlock != Blocks.AIR) {
                    boolean hasZero = entries.stream().anyMatch(be -> be.relPos().equals(BlockPos.ZERO));
                    if (!hasZero) {
                        entries.add(new MultiblockBlueprint.BlockEntry(BlockPos.ZERO,
                                MultiblockBlueprint.withFacing(controllerBlock.defaultBlockState(), Direction.NORTH)));
                    }
                }
                if (entries.size() <= 1 || entries.size() > MAX_BLOCKS_PER_BLUEPRINT) continue;

                ItemStack icon = (controllerBlock != null && controllerBlock != Blocks.AIR)
                        ? new ItemStack(controllerBlock) : ItemStack.EMPTY;
                String name = machine != null
                        ? resolveComponentOrFallback(invokeNoArg(machine, "getName"),
                                MultiblockCatalog.resolveGenericMultiblockName(mid.getNamespace(), mid.getPath(), icon))
                        : MultiblockCatalog.resolveGenericMultiblockName(mid.getNamespace(), mid.getPath(), icon);
                ResourceLocation bpId = ResourceLocation.fromNamespaceAndPath("custommachinery",
                        "cm_" + mid.getNamespace() + "_" + mid.getPath());
                if (!replaceGroups.isEmpty()) {
                    MultiblockBlockPalette.registerDynamicGroups(bpId, replaceGroups);
                }
                out.putIfAbsent(bpId, new MultiblockBlueprint(
                        bpId,
                        "custommachinery",
                        MultiblockCatalog.resolveModDisplayName("custommachinery"),
                        name,
                        icon,
                        "custommachinery",
                        entries
                ));
            }
        } catch (Throwable t) {
            Ae2Toolkit.LOGGER.debug("[ae2toolkit] CustomMachinery discovery skipped: {}", t.toString());
        }
    }

    // =========================================================================
    // 4. Modern Industrialization (modern_industrialization — Infinity Legacy II)
    // =========================================================================

    private static void discoverModernIndustrialization(Map<ResourceLocation, MultiblockBlueprint> out) {
        if (!isModLoaded("modern_industrialization")) {
            return;
        }
        try {
            Class<?> reiCls = Class.forName("aztech.modern_industrialization.compat.rei.machines.ReiMachineRecipes");
            Object shapesObj = reiCls.getField("multiblockShapes").get(null);
            if (!(shapesObj instanceof List<?> shapes) || shapes.isEmpty()) return;

            for (Object shapeRecord : shapes) {
                if (shapeRecord == null) continue;
                Object machineRlObj = invokeNoArg(shapeRecord, "machine");
                Object template = invokeNoArg(shapeRecord, "shapeTemplate");
                Object altObj = invokeNoArg(shapeRecord, "alternative");
                if (!(machineRlObj instanceof ResourceLocation machineId) || template == null) continue;

                Object membersObj = template.getClass().getField("simpleMembers").get(template);
                if (!(membersObj instanceof Map<?, ?> membersMap) || membersMap.isEmpty()) continue;

                Block controllerBlock = BuiltInRegistries.BLOCK.get(machineId);
                List<MultiblockBlueprint.BlockEntry> entries = new ArrayList<>();
                boolean hasOrigin = false;

                for (Map.Entry<?, ?> me : membersMap.entrySet()) {
                    if (!(me.getKey() instanceof BlockPos relPos) || me.getValue() == null) continue;
                    Object stObj = invokeNoArg(me.getValue(), "getPreviewState");
                    if (stObj instanceof BlockState st && !st.isAir()) {
                        entries.add(new MultiblockBlueprint.BlockEntry(relPos, st));
                        if (relPos.equals(BlockPos.ZERO)) hasOrigin = true;
                    }
                }
                if (!hasOrigin && controllerBlock != null && controllerBlock != Blocks.AIR) {
                    entries.add(new MultiblockBlueprint.BlockEntry(BlockPos.ZERO,
                            MultiblockBlueprint.withFacing(controllerBlock.defaultBlockState(), Direction.NORTH)));
                }
                if (entries.size() <= 1 || entries.size() > MAX_BLOCKS_PER_BLUEPRINT) continue;

                ItemStack icon = (controllerBlock != null && controllerBlock != Blocks.AIR)
                        ? new ItemStack(controllerBlock) : ItemStack.EMPTY;
                String alt = (altObj instanceof String s && !s.isBlank()) ? s : "";
                String baseName = (controllerBlock != null && controllerBlock != Blocks.AIR)
                        ? controllerBlock.getName().getString()
                        : MultiblockCatalog.resolveGenericMultiblockName(machineId.getNamespace(), machineId.getPath(), icon);
                String displayName = alt.isEmpty() ? baseName : (baseName + " (" + alt + ")");
                String modId = machineId.getNamespace();
                String pathSuffix = alt.isEmpty() ? machineId.getPath() : (machineId.getPath() + "_" + alt.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9_]", "_"));
                ResourceLocation bpId = ResourceLocation.fromNamespaceAndPath(modId, "mi_" + pathSuffix);

                out.putIfAbsent(bpId, new MultiblockBlueprint(
                        bpId,
                        modId,
                        MultiblockCatalog.resolveModDisplayName(modId),
                        displayName,
                        icon,
                        "modern_industrialization",
                        entries
                ));
            }
        } catch (Throwable t) {
            Ae2Toolkit.LOGGER.debug("[ae2toolkit] Modern Industrialization discovery skipped: {}", t.toString());
        }
    }

    // =========================================================================
    // 5. Multiblocked2 (mbd2 — 水槽无战事)
    // =========================================================================

    @SuppressWarnings("unchecked")
    private static void discoverMultiblocked2(Map<ResourceLocation, MultiblockBlueprint> out) {
        if (!isModLoaded("mbd2")) {
            return;
        }
        try {
            Class<?> regCls = Class.forName("com.lowdragmc.mbd2.api.registry.MBDRegistries");
            Class<?> mbDefCls = Class.forName("com.lowdragmc.mbd2.common.machine.definition.MultiblockMachineDefinition");
            Object defsReg = regCls.getField("MACHINE_DEFINITIONS").get(null);
            if (defsReg == null) return;
            Object valuesObj = invokeNoArg(defsReg, "values");
            if (!(valuesObj instanceof Iterable<?> iterable)) return;

            for (Object def : iterable) {
                if (!mbDefCls.isInstance(def)) continue;
                Object idObj = invokeNoArg(def, "id");
                if (!(idObj instanceof ResourceLocation defId)) continue;

                Object[][][] grid = null;
                Object shapeFactoryObj = invokeNoArg(def, "shapeInfoFactory");
                if (shapeFactoryObj instanceof Function<?, ?> fn) {
                    Object arr = ((Function<Object, Object>) fn).apply(def);
                    if (arr instanceof Object[] shapeInfos && shapeInfos.length > 0 && shapeInfos[0] != null) {
                        Object blocksObj = invokeNoArg(shapeInfos[0], "getBlocks");
                        if (blocksObj instanceof Object[][][] g) {
                            grid = g;
                        }
                    }
                }
                if (grid == null) {
                    Object pattern = def.getClass().getMethod("getPattern",
                            Class.forName("com.lowdragmc.mbd2.common.machine.MBDMultiblockMachine")).invoke(def, (Object) null);
                    if (pattern != null) {
                        Object prev = pattern.getClass().getMethod("getPreview", int[].class).invoke(pattern, (Object) new int[]{1});
                        if (prev instanceof Object[][][] g) {
                            grid = g;
                        }
                    }
                }
                if (grid == null) continue;

                List<MultiblockBlueprint.BlockEntry> entries = new ArrayList<>();
                for (int x = 0; x < grid.length; x++) {
                    if (grid[x] == null) continue;
                    for (int y = 0; y < grid[x].length; y++) {
                        if (grid[x][y] == null) continue;
                        for (int z = 0; z < grid[x][y].length; z++) {
                            Object bi = grid[x][y][z];
                            if (bi == null) continue;
                            Object stObj = invokeNoArg(bi, "getBlockState");
                            if (stObj instanceof BlockState st && !st.isAir()) {
                                entries.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), st));
                            }
                        }
                    }
                }
                if (entries.size() <= 1 || entries.size() > MAX_BLOCKS_PER_BLUEPRINT) continue;

                Object blkObj = invokeNoArg(def, "block");
                Block ctrlBlock = blkObj instanceof Block b ? b : BuiltInRegistries.BLOCK.get(defId);
                ItemStack icon = (ctrlBlock != null && ctrlBlock != Blocks.AIR) ? new ItemStack(ctrlBlock) : ItemStack.EMPTY;
                String displayName = (ctrlBlock != null && ctrlBlock != Blocks.AIR)
                        ? ctrlBlock.getName().getString()
                        : MultiblockCatalog.resolveGenericMultiblockName(defId.getNamespace(), defId.getPath(), icon);

                String modId = defId.getNamespace();
                ResourceLocation bpId = ResourceLocation.fromNamespaceAndPath("mbd2",
                        "mbd2_" + defId.getNamespace() + "_" + defId.getPath());
                out.putIfAbsent(bpId, new MultiblockBlueprint(
                        bpId,
                        "mbd2".equals(modId) ? "mbd2" : modId,
                        MultiblockCatalog.resolveModDisplayName("mbd2".equals(modId) ? "mbd2" : modId),
                        displayName,
                        icon,
                        "mbd2",
                        entries
                ));
            }
        } catch (Throwable t) {
            Ae2Toolkit.LOGGER.debug("[ae2toolkit] MBD2 discovery skipped: {}", t.toString());
        }
    }

    // =========================================================================
    // 6. AnvilCraft 多方块转换配方 (anvilcraft:multiblock_conversion — 水槽无战事)
    // =========================================================================

    private static void discoverAnvilCraftRecipes(Map<ResourceLocation, MultiblockBlueprint> out, ResourceManager rm) {
        if (!isModLoaded("anvilcraft")) {
            return;
        }
        try {
            Map<ResourceLocation, Resource> found = rm.listResources("recipe", rl -> rl.getPath().endsWith(".json"));
            for (Map.Entry<ResourceLocation, Resource> entry : found.entrySet()) {
                try (InputStreamReader reader = new InputStreamReader(entry.getValue().open(), StandardCharsets.UTF_8)) {
                    JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
                    if (!root.has("type") || !root.has("inputPattern")) continue;
                    String type = root.get("type").getAsString();
                    if (!type.contains("anvilcraft:multiblock")) continue;

                    JsonObject pattern = root.getAsJsonObject("inputPattern");
                    if (!pattern.has("grid") || !pattern.has("mapping")) continue;
                    JsonObject mapping = pattern.getAsJsonObject("mapping");
                    Map<Character, BlockState> keyMap = new LinkedHashMap<>();
                    for (Map.Entry<String, JsonElement> ke : mapping.entrySet()) {
                        if (ke.getKey().isEmpty() || !ke.getValue().isJsonObject()) continue;
                        JsonObject mObj = ke.getValue().getAsJsonObject();
                        if (!mObj.has("blocks")) continue;
                        BlockState st = parseFlexibleBlockSpec(mObj.get("blocks"), new ArrayList<>());
                        if (st != null && !st.isAir()) {
                            if (mObj.has("states") && mObj.get("states").isJsonObject()) {
                                st = applyPropertiesFromJson(st, mObj.getAsJsonObject("states"));
                            }
                            keyMap.put(ke.getKey().charAt(0), st);
                        }
                    }
                    JsonArray grid = pattern.getAsJsonArray("grid");
                    List<MultiblockBlueprint.BlockEntry> entries = new ArrayList<>();
                    for (int y = 0; y < grid.size(); y++) {
                        JsonArray rows = grid.get(y).getAsJsonArray();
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
                    if (entries.size() <= 1 || entries.size() > MAX_BLOCKS_PER_BLUEPRINT) continue;
                    String cleanPath = entry.getKey().getPath().replace("recipe/", "").replace(".json", "");
                    ResourceLocation bpId = ResourceLocation.fromNamespaceAndPath("anvilcraft", "anvil_" + cleanPath);
                    out.putIfAbsent(bpId, new MultiblockBlueprint(
                            bpId,
                            "anvilcraft",
                            MultiblockCatalog.resolveModDisplayName("anvilcraft"),
                            MultiblockCatalog.resolveGenericMultiblockName("anvilcraft", cleanPath, ItemStack.EMPTY),
                            ItemStack.EMPTY,
                            "anvilcraft",
                            entries
                    ));
                } catch (Throwable ignored) {
                    // skip non-multiblock recipe
                }
            }
        } catch (Throwable ignored) {
            // ignore
        }
    }

    // =========================================================================
    // 工具方法
    // =========================================================================

    private static boolean isModLoaded(String modId) {
        try {
            ModList list = ModList.get();
            return list != null && list.isLoaded(modId);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static List<Block> uniqueBlocks(List<BlockState> states) {
        List<Block> out = new ArrayList<>();
        for (BlockState st : states) {
            Block b = st.getBlock();
            if (b != Blocks.AIR && !out.contains(b)) {
                out.add(b);
            }
        }
        return out;
    }

    private static String groupKey(List<Block> blocks) {
        StringBuilder sb = new StringBuilder();
        for (Block b : blocks) {
            sb.append(BuiltInRegistries.BLOCK.getKey(b)).append('|');
        }
        return sb.toString();
    }

    private static String resolveComponentOrFallback(@Nullable Object compObj, String fallback) {
        if (compObj instanceof Component c) {
            String s = c.getString();
            if (s != null && !s.isBlank()) return s;
        }
        return fallback;
    }

    @Nullable
    private static Object invokeNoArg(Object target, String methodName) {
        try {
            Method m = target.getClass().getMethod(methodName);
            m.setAccessible(true);
            return m.invoke(target);
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Nullable
    private static Object readField(Object target, String fieldName) {
        Class<?> cls = target.getClass();
        while (cls != null && cls != Object.class) {
            try {
                Field f = cls.getDeclaredField(fieldName);
                f.setAccessible(true);
                return f.get(target);
            } catch (NoSuchFieldException e) {
                cls = cls.getSuperclass();
            } catch (Throwable ignored) {
                return null;
            }
        }
        return null;
    }
}
