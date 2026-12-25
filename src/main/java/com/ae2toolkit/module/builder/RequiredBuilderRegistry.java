package com.ae2toolkit.module.builder;

import com.ae2toolkit.item.ModDataComponents;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;
import org.jetbrains.annotations.Nullable;

/**
 * 特定模组多方块搭建器 & 神秘学粉笔/挎包检测与托管解析器：
 * - AE2 轮椅（星渊仪/星霓穹仪/日晷浑天仪）：默认仅作展示，只有将对应轮椅搭建器放入「工具库」后才允许搭建，并 100% 走轮椅模组原生逻辑；
 * - 沉浸工程：需要工程师锤（工具库或背包）；
 * - 神秘学（Occultism）：检测阵法中的全部粉笔符文，要求具备对应颜色粉笔、仪式挎包（含对应粉笔）或彩虹粉笔/虚空粉笔！
 */
public final class RequiredBuilderRegistry {

    public record Requirement(
            ResourceLocation requiredItemId,
            String displayName,
            boolean vaultOnly,
            boolean nativeDelegate
    ) {
    }

    public record CheckResult(
            @Nullable Requirement requirement,
            boolean satisfied,
            boolean inVault,
            int vaultSlotIndex,
            ItemStack matchedStack,
            String statusMessage
    ) {
        public static final CheckResult NONE = new CheckResult(null, true, false, -1, ItemStack.EMPTY, "");
    }

    public record OccultismChalkCheck(
            boolean hasChalkGlyphs,
            boolean satisfied,
            boolean unlimitedTool,
            String matchedSourceName,
            List<String> missingChalkNames,
            Map<Item, Integer> requiredChalkUses
    ) {
        public static final OccultismChalkCheck NONE =
                new OccultismChalkCheck(false, true, false, "", List.of(), Map.of());
    }

    private RequiredBuilderRegistry() {
    }

    /**
     * 推断指定多方块蓝图是否需要特定的模组搭建器/成型工具。
     */
    @Nullable
    public static Requirement requirementFor(@Nullable MultiblockBlueprint bp) {
        if (bp == null) {
            return null;
        }
        // 0. 第三方模组通过 Ae2ToolkitApi 注册的必需工具规则（最高优先级）
        for (com.ae2toolkit.api.Ae2ToolkitApi.RequiredToolRule rule :
                com.ae2toolkit.api.Ae2ToolkitApi.getRequiredToolRules()) {
            try {
                var opt = rule.requirementFor(bp);
                if (opt != null && opt.isPresent()) {
                    return opt.get();
                }
            } catch (Throwable ignored) {
                // ignore broken third-party required tool rule
            }
        }
        // 0.5 数据驱动 JSON 蓝图声明的 requiredItem
        Requirement jsonReq = com.ae2toolkit.api.Ae2ToolkitApi.getDynamicRequiredItem(bp.id());
        if (jsonReq != null) {
            return jsonReq;
        }

        String kind = bp.specialKind();
        // 轮椅多方块：常规仅做展示，只有放入工具库对应搭建工具后才允许走轮椅原生搭建逻辑
        if ("lunyi_globe".equals(kind)) {
            return makeIfRegistered("ae2_lunyi:multiblock_builder", "星渊仪一键搭建器", true, true);
        }
        if ("lunyi_prism".equals(kind)) {
            return makeIfRegistered("ae2_lunyi:prism_builder", "星霓穹仪一键搭建器", true, true);
        }
        if ("lunyi_armillary".equals(kind)) {
            return makeIfRegistered("ae2_lunyi:armillary_builder", "日晷浑天仪一键搭建器", true, true);
        }
        if (kind.startsWith("ie:") || "immersiveengineering".equals(bp.modId())) {
            return makeIfRegistered("immersiveengineering:hammer", "工程师锤", false, false);
        }
        return null;
    }

    @Nullable
    private static Requirement makeIfRegistered(String itemIdStr, String fallbackName, boolean vaultOnly, boolean nativeDelegate) {
        ResourceLocation rl = ResourceLocation.tryParse(itemIdStr);
        if (rl == null) return null;
        Item item = BuiltInRegistries.ITEM.get(rl);
        if (item == null || item == Items.AIR) {
            return null;
        }
        String name = item.getDescription().getString();
        if (name == null || name.isBlank()) {
            name = fallbackName;
        }
        return new Requirement(rl, name, vaultOnly, nativeDelegate);
    }

    public static NonNullList<ItemStack> loadVaultList(ItemStack builderTool) {
        NonNullList<ItemStack> list = NonNullList.withSize(18, ItemStack.EMPTY);
        if (builderTool == null || builderTool.isEmpty()) {
            return list;
        }
        ItemContainerContents contents = builderTool.get(ModDataComponents.STORED_BUILDERS.get());
        if (contents != null) {
            contents.copyInto(list);
        }
        return list;
    }

    public static void saveVaultList(ItemStack builderTool, NonNullList<ItemStack> list) {
        if (builderTool == null || builderTool.isEmpty()) {
            return;
        }
        builderTool.set(ModDataComponents.STORED_BUILDERS.get(), ItemContainerContents.fromItems(list));
    }

    public static List<ItemStack> getVaultItems(ItemStack builderTool) {
        List<ItemStack> nonEmpty = new ArrayList<>();
        for (ItemStack s : loadVaultList(builderTool)) {
            if (!s.isEmpty()) {
                nonEmpty.add(s);
            }
        }
        return nonEmpty;
    }

    public static int countVaultItems(ItemStack builderTool) {
        return getVaultItems(builderTool).size();
    }

    /**
     * 检查玩家是否满足特定搭建器需求：
     * - 对于 vaultOnly（如 AE2 轮椅）：必须放入「工具库」，否则一律仅作展示！
     * - 对于普通特定工具（如沉浸工程工程师锤）：优先从工具库查找，亦兼容背包/创造模式。
     */
    public static CheckResult check(MultiblockBlueprint bp, ItemStack builderTool, @Nullable Player player) {
        Requirement req = requirementFor(bp);
        if (req == null) {
            return CheckResult.NONE;
        }
        Item targetItem = BuiltInRegistries.ITEM.get(req.requiredItemId());
        if (targetItem == null || targetItem == Items.AIR) {
            return CheckResult.NONE;
        }

        // 1. 检查工具库槽位
        NonNullList<ItemStack> vault = loadVaultList(builderTool);
        for (int i = 0; i < vault.size(); i++) {
            ItemStack stored = vault.get(i);
            if (!stored.isEmpty() && stored.is(targetItem)) {
                String msg = req.nativeDelegate()
                        ? ("✓ 轮椅原生接管: " + req.displayName())
                        : ("✓ 已托管: " + req.displayName());
                return new CheckResult(req, true, true, i, stored, msg);
            }
        }

        // 轮椅等严格要求放入工具库的模组：未放入时始终仅展示，不绕过！
        if (req.vaultOnly()) {
            return new CheckResult(req, false, false, -1, ItemStack.EMPTY,
                    "仅展示 · 放入工具库[" + req.displayName() + "]可接管搭建");
        }

        // 2. 兼容玩家背包携带
        if (player != null) {
            for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
                ItemStack s = player.getInventory().getItem(i);
                if (!s.isEmpty() && s.is(targetItem)) {
                    return new CheckResult(req, true, false, -1, s, "✓ 背包携带: " + req.displayName());
                }
            }
            if (player.isCreative() && player.getAbilities().instabuild) {
                return new CheckResult(req, true, false, -1, new ItemStack(targetItem), "✓ 创造模式");
            }
        }

        return new CheckResult(req, false, false, -1, ItemStack.EMPTY, "⚠ 需放入工具库: " + req.displayName());
    }

    // =========================================================================
    // 神秘学（Occultism）粉笔符文校验：支持对应颜色粉笔 / 仪式挎包 / 彩虹粉笔 / 虚空粉笔
    // =========================================================================

    public static boolean isOccultismChalkGlyph(Block block) {
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
        return "occultism".equals(id.getNamespace()) && id.getPath().startsWith("chalk_glyph");
    }

    @Nullable
    public static Item resolveChalkItemForGlyph(Block glyphBlock) {
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(glyphBlock);
        if (!"occultism".equals(id.getNamespace()) || !id.getPath().startsWith("chalk_glyph")) {
            return null;
        }
        String suffix = id.getPath().substring("chalk_glyph".length());
        if (suffix.startsWith("_")) {
            suffix = suffix.substring(1);
        }
        if (suffix.isEmpty()) {
            suffix = "white";
        }
        // Occultism 的黄色符文（chalk_glyph_yellow / chalk_glyph_gold）对应 chalk_gold
        String[] candidates = suffix.equals("yellow") || suffix.equals("gold")
                ? new String[]{"chalk_gold", "chalk_yellow"}
                : new String[]{"chalk_" + suffix};
        for (String path : candidates) {
            Item item = BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath("occultism", path));
            if (item != null && item != Items.AIR) {
                return item;
            }
        }
        return null;
    }

    /**
     * 检查神秘学多方块（五芒星阵）的粉笔需求：
     * - 拥有「彩虹粉笔」或「虚空粉笔」（在工具库、背包或仪式挎包内） -> 直接全部满足且无限耐久；
     * - 拥有「仪式挎包 (T1/T2)」或单支粉笔（在工具库或背包内） -> 校验包含全部所需颜色粉笔且剩余耐久足够！
     */
    public static OccultismChalkCheck checkOccultismChalks(
            MultiblockBlueprint bp,
            ItemStack builderTool,
            @Nullable Player player
    ) {
        if (bp == null) {
            return OccultismChalkCheck.NONE;
        }
        Map<Item, Integer> neededChalks = new LinkedHashMap<>();
        int totalGlyphs = 0;
        for (MultiblockBlueprint.BlockEntry e : bp.blocks()) {
            Block b = e.state().getBlock();
            if (isOccultismChalkGlyph(b)) {
                totalGlyphs++;
                Item chalkItem = resolveChalkItemForGlyph(b);
                if (chalkItem != null) {
                    neededChalks.merge(chalkItem, 1, Integer::sum);
                }
            }
        }
        if (totalGlyphs == 0) {
            return OccultismChalkCheck.NONE;
        }

        // 收集所有可用工具来源：工具库 + 玩家背包 + 挎包内部物品
        List<ItemStack> allAvailable = collectAvailableToolsIncludingSatchels(builderTool, player);
        boolean hasRitualSatchel = false;
        for (ItemStack s : collectDirectTools(builderTool, player)) {
            if (isRitualSatchel(s)) {
                hasRitualSatchel = true;
            }
        }

        // 1. 检查是否持有彩虹粉笔 / 虚空粉笔（替代全部粉笔符文）
        Item rainbow = BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath("occultism", "chalk_rainbow"));
        Item voidChalk = BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath("occultism", "chalk_void"));
        for (ItemStack s : allAvailable) {
            if ((rainbow != Items.AIR && s.is(rainbow)) || (voidChalk != Items.AIR && s.is(voidChalk))) {
                return new OccultismChalkCheck(true, true, true, s.getHoverName().getString(), List.of(), neededChalks);
            }
        }

        // 2. 逐色检查对应粉笔剩余耐久
        List<String> missing = new ArrayList<>();
        for (Map.Entry<Item, Integer> req : neededChalks.entrySet()) {
            Item chalk = req.getKey();
            int usesNeeded = req.getValue();
            int availUses = 0;
            for (ItemStack s : allAvailable) {
                if (s.is(chalk)) {
                    int remaining = s.isDamageableItem()
                            ? Math.max(1, s.getMaxDamage() - s.getDamageValue())
                            : Integer.MAX_VALUE / 4;
                    availUses += remaining;
                }
            }
            if (availUses < usesNeeded) {
                missing.add(chalk.getDescription().getString());
            }
        }

        if (missing.isEmpty()) {
            String src = hasRitualSatchel ? "仪式挎包" : "对应颜色粉笔";
            return new OccultismChalkCheck(true, true, false, src, List.of(), neededChalks);
        }
        return new OccultismChalkCheck(true, false, false, "", List.copyOf(missing), neededChalks);
    }

    /**
     * 生存模式消耗神秘学粉笔耐久（优先消耗工具库内粉笔，再消耗玩家背包内粉笔；彩虹/虚空粉笔与挎包内粉笔自动适配）。
     */
    public static void consumeOccultismChalkDurability(
            Map<Item, Integer> requiredUses,
            ItemStack builderTool,
            Player player
    ) {
        if (requiredUses == null || requiredUses.isEmpty()) return;
        NonNullList<ItemStack> vault = loadVaultList(builderTool);
        boolean vaultModified = false;

        for (Map.Entry<Item, Integer> req : requiredUses.entrySet()) {
            Item chalk = req.getKey();
            int remaining = req.getValue();

            // 1. 先扣工具库内单支粉笔
            for (int i = 0; i < vault.size() && remaining > 0; i++) {
                ItemStack s = vault.get(i);
                if (!s.isEmpty() && s.is(chalk) && s.isDamageableItem()) {
                    int canUse = Math.max(0, s.getMaxDamage() - s.getDamageValue());
                    int take = Math.min(remaining, Math.max(1, canUse));
                    s.setDamageValue(s.getDamageValue() + take);
                    if (s.getDamageValue() >= s.getMaxDamage()) {
                        vault.set(i, ItemStack.EMPTY);
                    }
                    vaultModified = true;
                    remaining -= take;
                }
            }
            // 2. 再扣玩家背包内单支粉笔
            for (int i = 0; i < player.getInventory().getContainerSize() && remaining > 0; i++) {
                ItemStack s = player.getInventory().getItem(i);
                if (!s.isEmpty() && s.is(chalk) && s.isDamageableItem()) {
                    int canUse = Math.max(0, s.getMaxDamage() - s.getDamageValue());
                    int take = Math.min(remaining, Math.max(1, canUse));
                    s.setDamageValue(s.getDamageValue() + take);
                    if (s.getDamageValue() >= s.getMaxDamage()) {
                        player.getInventory().setItem(i, ItemStack.EMPTY);
                    }
                    remaining -= take;
                }
            }
            // 3. 若粉笔在仪式挎包内，扣除挎包内对应粉笔耐久
            if (remaining > 0) {
                for (ItemStack satchel : collectDirectTools(builderTool, player)) {
                    if (!isRitualSatchel(satchel) || remaining <= 0) continue;
                    IItemHandler handler = satchel.getCapability(Capabilities.ItemHandler.ITEM);
                    if (handler != null) {
                        for (int slot = 0; slot < handler.getSlots() && remaining > 0; slot++) {
                            ItemStack inner = handler.getStackInSlot(slot);
                            if (!inner.isEmpty() && inner.is(chalk) && inner.isDamageableItem()) {
                                int canUse = Math.max(0, inner.getMaxDamage() - inner.getDamageValue());
                                int take = Math.min(remaining, Math.max(1, canUse));
                                inner.setDamageValue(inner.getDamageValue() + take);
                                if (inner.getDamageValue() >= inner.getMaxDamage()) {
                                    handler.extractItem(slot, inner.getCount(), false);
                                }
                                remaining -= take;
                            }
                        }
                    }
                }
            }
        }
        if (vaultModified) {
            saveVaultList(builderTool, vault);
        }
    }

    private static List<ItemStack> collectDirectTools(ItemStack builderTool, @Nullable Player player) {
        List<ItemStack> out = new ArrayList<>();
        out.addAll(getVaultItems(builderTool));
        if (player != null) {
            for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
                ItemStack s = player.getInventory().getItem(i);
                if (!s.isEmpty()) out.add(s);
            }
        }
        return out;
    }

    private static List<ItemStack> collectAvailableToolsIncludingSatchels(ItemStack builderTool, @Nullable Player player) {
        List<ItemStack> direct = collectDirectTools(builderTool, player);
        List<ItemStack> all = new ArrayList<>(direct);
        for (ItemStack s : direct) {
            if (isRitualSatchel(s)) {
                extractSatchelContents(s, all);
            }
        }
        return all;
    }

    private static boolean isRitualSatchel(ItemStack stack) {
        if (stack.isEmpty()) return false;
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        String p = id.getPath().toLowerCase(Locale.ROOT);
        return "occultism".equals(id.getNamespace()) && (p.contains("ritual_satchel") || p.contains("satchel"));
    }

    private static void extractSatchelContents(ItemStack satchel, List<ItemStack> out) {
        try {
            IItemHandler handler = satchel.getCapability(Capabilities.ItemHandler.ITEM);
            if (handler != null) {
                for (int i = 0; i < handler.getSlots(); i++) {
                    ItemStack inner = handler.getStackInSlot(i);
                    if (!inner.isEmpty()) out.add(inner);
                }
                return;
            }
        } catch (Throwable ignored) {
            // fallback to container component
        }
        ItemContainerContents container = satchel.get(DataComponents.CONTAINER);
        if (container != null) {
            for (ItemStack inner : container.nonEmptyItems()) {
                if (!inner.isEmpty()) out.add(inner);
            }
        }
    }
}
