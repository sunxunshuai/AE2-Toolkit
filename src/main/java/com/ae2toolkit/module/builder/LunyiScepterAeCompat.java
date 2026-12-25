package com.ae2toolkit.module.builder;

import java.lang.reflect.Method;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.fml.ModList;
import org.jetbrains.annotations.Nullable;

/**
 * AE2 轮椅模组「世界权柄」(ae2_lunyi:golden_scepter) AE 网络链接兼容层（纯反射隔离）：
 * 1. 自动识别玩家背包或构筑器工具库中已绑定 AE 网络的「世界权柄」，直接复用其跨维度无线 AE 网络链接进行材料查询、建造取货与一键拆除回收；
 * 2. 若「世界权柄」开启了 AE 自动连接，在构筑器放置完多方块后自动对放置的 AE 节点触发世界权柄无线入网。
 */
public final class LunyiScepterAeCompat {
    private static final ResourceLocation GOLDEN_SCEPTER_ID =
            ResourceLocation.fromNamespaceAndPath("ae2_lunyi", "golden_scepter");

    public record ScepterLink(ItemStack scepterStack, GlobalPos aePos, boolean fromVault) {
    }

    private LunyiScepterAeCompat() {
    }

    public static boolean isLoaded() {
        try {
            ModList list = ModList.get();
            return list != null && list.isLoaded("ae2_lunyi");
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 在构筑器工具库与玩家背包中查找已绑定 AE 网络的「世界权柄」。
     */
    @Nullable
    public static ScepterLink findLinkedScepter(@Nullable Player player, @Nullable ItemStack builderTool) {
        if (!isLoaded()) {
            return null;
        }
        // 1. 优先检查多方块构筑器「工具库」
        if (builderTool != null && !builderTool.isEmpty()) {
            for (ItemStack s : RequiredBuilderRegistry.loadVaultList(builderTool)) {
                GlobalPos gp = readScepterAeLinkPos(s);
                if (gp != null) {
                    return new ScepterLink(s, gp, true);
                }
            }
        }
        // 2. 再检查玩家主手/副手与整个背包
        if (player != null) {
            GlobalPos off = readScepterAeLinkPos(player.getOffhandItem());
            if (off != null) {
                return new ScepterLink(player.getOffhandItem(), off, false);
            }
            Inventory inv = player.getInventory();
            for (int i = 0; i < inv.getContainerSize(); i++) {
                ItemStack s = inv.getItem(i);
                GlobalPos gp = readScepterAeLinkPos(s);
                if (gp != null) {
                    return new ScepterLink(s, gp, false);
                }
            }
        }
        return null;
    }

    /**
     * 反射读取「世界权柄」上绑定的 AE 无线访问点坐标（GoldenScepterItem.getAeLinkPos）。
     */
    @Nullable
    public static GlobalPos readScepterAeLinkPos(@Nullable ItemStack stack) {
        if (!isLoaded() || stack == null || stack.isEmpty()) {
            return null;
        }
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (!GOLDEN_SCEPTER_ID.equals(id)) {
            return null;
        }
        try {
            Class<?> scepterCls = Class.forName("com.dianzhong.lunyi.item.GoldenScepterItem");
            Object res = scepterCls.getMethod("getAeLinkPos", ItemStack.class).invoke(null, stack);
            if (res instanceof GlobalPos gp) {
                return gp;
            }
        } catch (Throwable ignored) {
            // ignore
        }
        return null;
    }

    /**
     * 若玩家持有/存放了已开启 AE 自动连接的「世界权柄」，在多方块建造完毕后自动将新放置的 AE 节点无线接入网络。
     */
    public static int tryAutoConnectPlacedAeBlocks(
            ServerPlayer player,
            ServerLevel level,
            ItemStack builderTool,
            List<BlockPos> placedPositions
    ) {
        return tryAutoConnectPlacedAeBlocks(player, level, builderTool, placedPositions, null);
    }

    public static int tryAutoConnectPlacedAeBlocks(
            ServerPlayer player,
            ServerLevel level,
            ItemStack builderTool,
            List<BlockPos> placedPositions,
            @Nullable List<BlockPos> allStructurePositions
    ) {
        if (!isLoaded()) {
            return 0;
        }
        java.util.Set<BlockPos> targets = new java.util.LinkedHashSet<>();
        if (placedPositions != null) targets.addAll(placedPositions);
        if (allStructurePositions != null) targets.addAll(allStructurePositions);
        if (targets.isEmpty()) {
            return 0;
        }
        ScepterLink link = findLinkedScepter(player, builderTool);
        if (link == null) {
            return 0;
        }
        try {
            Class<?> scepterCls = Class.forName("com.dianzhong.lunyi.item.GoldenScepterItem");
            Object targetObj = scepterCls.getMethod("getAutoConnectTarget", Player.class, ItemStack.class)
                    .invoke(null, player, link.scepterStack());
            if (!(targetObj instanceof GlobalPos targetPos)) {
                return 0;
            }
            Class<?> aeCompatCls = Class.forName("com.dianzhong.lunyi.compat.ae2.Ae2Compat");
            Method isPotential = aeCompatCls.getMethod("isPotentialAeBlock", net.minecraft.world.level.Level.class, BlockPos.class);
            Method queueSilent = aeCompatCls.getMethod("queueAutoConnectBlockSilent", ServerLevel.class, BlockPos.class, GlobalPos.class);

            int connected = 0;
            int scanned = 0;
            for (BlockPos pos : targets) {
                if (++scanned > 4096 || connected >= 256) break;
                if (!level.isLoaded(pos)) continue;
                if (Boolean.TRUE.equals(isPotential.invoke(null, level, pos))) {
                    queueSilent.invoke(null, level, pos, targetPos);
                    connected++;
                }
            }
            return connected;
        } catch (Throwable ignored) {
            return 0;
        }
    }
}
