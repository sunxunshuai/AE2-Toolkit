package com.ae2toolkit.module.builder;

import java.lang.reflect.Method;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.fml.ModList;
import org.jetbrains.annotations.Nullable;

/**
 * AE2 闪电科技（{@code ae2lt}）超载频率连接卡自动连接 AE 网络与无线能源兼容层（纯反射隔离，零静态 import）：
 * <ul>
 *   <li>自动识别玩家背包 / Curios / 终端 / 构筑器「工具库」中已开启自动连接的闪电科技频率卡；</li>
 *   <li>由于构筑器批量放置方块不触发原版 {@code EntityPlaceEvent}，在多方块放置并成型后主动调用
 *       {@code WirelessLinkRegistry.queueClusterTopologyChange}、{@code queuePlacedBlockAutoConnect}
 *       以及 {@code WirelessEnergyAdmissions.placed}，实现与手放方块完全一致的自动无线入网体验！</li>
 * </ul>
 */
public final class Ae2LtFrequencyCardCompat {

    private Ae2LtFrequencyCardCompat() {
    }

    public static boolean isLoaded() {
        try {
            ModList list = ModList.get();
            return list != null && list.isLoaded("ae2lt");
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 在构筑器放置完多方块结构后，触发闪电科技频率卡（AE 网络 + 无线能源）自动连接。
     *
     * @return 成功提交至闪电科技无线连接队列的 AE 节点数量
     */
    public static int tryAutoConnectPlacedBlocks(
            ServerPlayer player,
            ServerLevel level,
            ItemStack builderTool,
            List<BlockPos> placedPositions,
            @Nullable List<BlockPos> allStructurePositions
    ) {
        if (!isLoaded() || player == null || level == null || player.isFakePlayer()) {
            return 0;
        }
        Set<BlockPos> targets = new LinkedHashSet<>();
        if (placedPositions != null) {
            targets.addAll(placedPositions);
        }
        if (allStructurePositions != null) {
            targets.addAll(allStructurePositions);
        }
        if (targets.isEmpty()) {
            return 0;
        }

        try {
            Class<?> cardItemCls = Class.forName("com.moakiee.ae2lt.item.OverloadedFrequencyCardItem");
            Method findAeCard = cardItemCls.getMethod("findAutoConnectCard", Player.class);
            Method findEnergyCard = cardItemCls.getMethod("findAutoConnectEnergyCard", Player.class);
            Method getData = cardItemCls.getMethod("getData", ItemStack.class);

            int aeFreqId = extractFreqIdFromOptional(findAeCard.invoke(null, player), getData);
            int energyFreqId = extractFreqIdFromOptional(findEnergyCard.invoke(null, player), getData);

            // 若玩家身上未直接携带，则继续检查构筑器「工具库」中存放的闪电科技连接卡
            if ((aeFreqId <= 0 || energyFreqId <= 0) && builderTool != null && !builderTool.isEmpty()) {
                for (ItemStack vaultStack : RequiredBuilderRegistry.loadVaultList(builderTool)) {
                    if (vaultStack.isEmpty() || !cardItemCls.isInstance(vaultStack.getItem())) {
                        continue;
                    }
                    Object data = getData.invoke(null, vaultStack);
                    if (data == null) continue;
                    // 校验所有者权限（与闪电科技原生规则一致）
                    Object ownerOpt = data.getClass().getMethod("ownerUuid").invoke(data);
                    if (ownerOpt instanceof Optional<?> opt && opt.isPresent()
                            && opt.get() instanceof UUID ownerUuid && !ownerUuid.equals(player.getUUID())) {
                        continue;
                    }
                    int fid = ((Number) data.getClass().getMethod("frequencyId").invoke(data)).intValue();
                    if (fid <= 0) continue;
                    if (aeFreqId <= 0 && Boolean.TRUE.equals(data.getClass().getMethod("autoConnect").invoke(data))) {
                        aeFreqId = fid;
                    }
                    if (energyFreqId <= 0 && Boolean.TRUE.equals(data.getClass().getMethod("autoConnectEnergy").invoke(data))) {
                        energyFreqId = fid;
                    }
                    if (aeFreqId > 0 && energyFreqId > 0) break;
                }
            }

            if (aeFreqId <= 0 && energyFreqId <= 0) {
                return 0;
            }

            Class<?> regCls = Class.forName("com.moakiee.ae2lt.grid.wirelesslink.WirelessLinkRegistry");
            Object registry = regCls.getMethod("get").invoke(null);
            if (registry == null) {
                return 0;
            }
            Method isPotential = regCls.getMethod("isPotentialLinkTarget", ServerLevel.class, BlockPos.class);
            Method queueTopology = regCls.getMethod("queueClusterTopologyChange", ServerLevel.class, BlockPos.class);
            Method queueAuto = regCls.getMethod("queuePlacedBlockAutoConnect",
                    ServerPlayer.class, ServerLevel.class, BlockPos.class, int.class);

            Method energyPlaced = null;
            if (energyFreqId > 0) {
                try {
                    Class<?> energyCls = Class.forName("com.moakiee.ae2lt.logic.energy.WirelessEnergyAdmissions");
                    energyPlaced = energyCls.getMethod("placed",
                            ServerPlayer.class, ServerLevel.class, BlockPos.class, int.class);
                } catch (Throwable ignored) {
                    // older ae2lt without wireless energy admissions
                }
            }

            int queuedAe = 0;
            int scanned = 0;
            for (BlockPos pos : targets) {
                if (++scanned > 4096) break;
                if (!level.isLoaded(pos)) continue;
                if (Boolean.TRUE.equals(isPotential.invoke(registry, level, pos))) {
                    queueTopology.invoke(registry, level, pos);
                    if (aeFreqId > 0) {
                        queueAuto.invoke(registry, player, level, pos, aeFreqId);
                        queuedAe++;
                    }
                }
                if (energyPlaced != null && energyFreqId > 0) {
                    try {
                        energyPlaced.invoke(null, player, level, pos, energyFreqId);
                    } catch (Throwable ignored) {
                        // ignore non-energy block
                    }
                }
            }
            return queuedAe;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static int extractFreqIdFromOptional(@Nullable Object optObj, Method getData) {
        try {
            if (optObj instanceof Optional<?> opt && opt.isPresent() && opt.get() instanceof ItemStack card && !card.isEmpty()) {
                Object data = getData.invoke(null, card);
                if (data != null) {
                    return ((Number) data.getClass().getMethod("frequencyId").invoke(data)).intValue();
                }
            }
        } catch (Throwable ignored) {
            // ignore
        }
        return -1;
    }
}
