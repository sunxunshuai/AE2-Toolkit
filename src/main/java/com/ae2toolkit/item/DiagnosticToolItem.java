package com.ae2toolkit.item;

import appeng.api.networking.GridHelper;
import com.ae2toolkit.module.health.MachineInspector;
import com.ae2toolkit.network.HighlightPayload;
import com.ae2toolkit.network.MachineDetailPayload;
import com.ae2toolkit.network.OpenDiagnosticScreenPayload;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 「ME 诊断仪」物品：
 * - 右键任意机器/AE2 方块/多方块部件：直接打开该机器的单机诊断详情页面（支持一键进入所属 ME 网络总览）；
 * - Shift + 右键空气或方块：打开当前玩家可访问的所有 ME 网络列表；
 * - 快捷清除指引线：右键空气可发送清除高亮包，配合客户端快捷键与界面按钮随时主动消除指引线。
 */
public class DiagnosticToolItem extends Item {
    public DiagnosticToolItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult onItemUseFirst(ItemStack stack, UseOnContext context) {
        Player player = context.getPlayer();
        if (player == null) {
            return InteractionResult.PASS;
        }
        Level level = context.getLevel();
        if (context.isSecondaryUseActive()) {
            if (!level.isClientSide() && player instanceof ServerPlayer serverPlayer) {
                PacketDistributor.sendToPlayer(serverPlayer, OpenDiagnosticScreenPayload.forGridList());
            }
            return InteractionResult.sidedSuccess(level.isClientSide());
        }

        BlockPos pos = context.getClickedPos();
        BlockEntity be = level.getBlockEntity(pos);
        boolean isAe2 = GridHelper.getNodeHost(level, pos) != null;
        if (be == null && !isAe2) {
            return InteractionResult.PASS;
        }

        if (!level.isClientSide() && level instanceof ServerLevel serverLevel && player instanceof ServerPlayer serverPlayer) {
            MachineDetailPayload detail = MachineInspector.inspect(
                    serverPlayer,
                    serverLevel,
                    pos,
                    context.getClickedFace(),
                    context.getClickLocation()
            );
            if (detail != null) {
                PacketDistributor.sendToPlayer(serverPlayer, detail);
            } else {
                serverPlayer.displayClientMessage(
                        Component.translatable("ae2toolkit.item.diagnostic_tool.no_grid").withStyle(ChatFormatting.YELLOW),
                        true
                );
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide());
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (player.isShiftKeyDown()) {
            if (!level.isClientSide() && player instanceof ServerPlayer serverPlayer) {
                PacketDistributor.sendToPlayer(serverPlayer, OpenDiagnosticScreenPayload.forGridList());
            }
            return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
        }
        // 右键空气：主动清除当前世界中的指引线与高亮
        if (!level.isClientSide() && player instanceof ServerPlayer serverPlayer) {
            PacketDistributor.sendToPlayer(serverPlayer, HighlightPayload.clear());
            serverPlayer.displayClientMessage(
                    Component.translatable("ae2toolkit.highlight.cleared").withStyle(ChatFormatting.GRAY),
                    true
            );
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltipComponents, TooltipFlag tooltipFlag) {
        tooltipComponents.add(Component.translatable("ae2toolkit.item.diagnostic_tool.tooltip.block")
                .withStyle(ChatFormatting.WHITE));
        tooltipComponents.add(Component.translatable("ae2toolkit.item.diagnostic_tool.tooltip.air")
                .withStyle(ChatFormatting.GRAY));
        tooltipComponents.add(Component.translatable("ae2toolkit.item.diagnostic_tool.tooltip.clear")
                .withStyle(ChatFormatting.DARK_GRAY));
    }
}
