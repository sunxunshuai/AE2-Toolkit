package com.ae2toolkit.item;

import appeng.api.features.GridLinkables;
import appeng.api.features.IGridLinkableHandler;
import appeng.api.ids.AEComponents;
import appeng.api.implementations.blockentities.IWirelessAccessPoint;
import appeng.api.networking.GridHelper;
import appeng.api.networking.IGrid;
import com.ae2toolkit.core.grid.GridRegistry;
import com.ae2toolkit.core.perm.Permissions;
import com.ae2toolkit.module.builder.MultiblockDismantleService;
import com.ae2toolkit.network.OpenBuilderScreenPayload;
import java.util.List;
import java.util.Optional;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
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
 * 「ME 多方块构筑器」物品：
 * - 自动匹配整合包内全部多方块机器，提供黑白像素风 UI 预览、所属模组展示与世界全息投影；
 * - 支持放入 AE2 无线访问点槽位绑定（GridLinkables）或潜行右键任意 ME 网络方块直接链接 AE；
 * - 构建时直接从链接的 ME 网络自动取货放置。
 */
public class MultiblockBuilderItem extends Item {

    public static final IGridLinkableHandler LINKABLE_HANDLER = new IGridLinkableHandler() {
        @Override
        public boolean canLink(ItemStack stack) {
            return stack.getItem() instanceof MultiblockBuilderItem;
        }

        @Override
        public void link(ItemStack itemStack, GlobalPos pos) {
            itemStack.set(ModDataComponents.LINKED_AE_POS.get(), pos);
            itemStack.set(AEComponents.WIRELESS_LINK_TARGET, pos);
        }

        @Override
        public void unlink(ItemStack itemStack) {
            itemStack.remove(ModDataComponents.LINKED_AE_POS.get());
            itemStack.remove(AEComponents.WIRELESS_LINK_TARGET);
        }
    };

    public static GlobalPos getLinkedPos(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        GlobalPos aePos = stack.get(AEComponents.WIRELESS_LINK_TARGET);
        if (aePos != null) {
            return aePos;
        }
        return stack.get(ModDataComponents.LINKED_AE_POS.get());
    }

    public MultiblockBuilderItem(Properties properties) {
        super(properties);
    }

    public static void registerGridLinkable() {
        GridLinkables.register(ModItems.MULTIBLOCK_BUILDER.get(), LINKABLE_HANDLER);
    }

    @Override
    public InteractionResult onItemUseFirst(ItemStack stack, UseOnContext context) {
        Player player = context.getPlayer();
        if (player == null) {
            return InteractionResult.PASS;
        }
        Level level = context.getLevel();
        BlockPos clickedPos = context.getClickedPos();

        BlockEntity clickedBe = level.getBlockEntity(clickedPos);

        // Shift + 右键 ME 无线访问点 -> 快捷链接 AE 网络（仅允许通过无线访问点链接）
        if (context.isSecondaryUseActive()) {
            if (clickedBe instanceof IWirelessAccessPoint) {
                if (!level.isClientSide() && level instanceof ServerLevel serverLevel && player instanceof ServerPlayer serverPlayer) {
                    Optional<IGrid> gridOpt = GridRegistry.getInstance().findGridAt(serverLevel, clickedPos, context.getClickedFace());
                    if (gridOpt.isPresent() && !Permissions.canView(serverPlayer, gridOpt.get())) {
                        serverPlayer.displayClientMessage(Component.translatable("ae2toolkit.command.no_permission")
                                .withStyle(ChatFormatting.RED), true);
                        return InteractionResult.FAIL;
                    }
                    GlobalPos gPos = GlobalPos.of(serverLevel.dimension(), clickedPos.immutable());
                    LINKABLE_HANDLER.link(stack, gPos);
                    serverLevel.playSound(null, clickedPos, SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 0.7F, 1.3F);
                    serverPlayer.displayClientMessage(Component.translatable(
                            "ae2toolkit.builder.msg.ae_linked",
                            serverLevel.dimension().location().getPath(),
                            clickedPos.toShortString()
                    ).withStyle(ChatFormatting.WHITE), true);
                }
                return InteractionResult.sidedSuccess(level.isClientSide());
            } else if (GridHelper.getNodeHost(level, clickedPos) != null) {
                if (!level.isClientSide() && player instanceof ServerPlayer serverPlayer) {
                    serverPlayer.displayClientMessage(Component.translatable("ae2toolkit.builder.msg.wap_only")
                            .withStyle(ChatFormatting.RED), true);
                }
                return InteractionResult.sidedSuccess(level.isClientSide());
            }
        }

        // 普通右键 ME 无线访问点时放行，方便玩家直接打开无线访问点界面并将构筑器放入绑定槽位
        if (!context.isSecondaryUseActive() && clickedBe instanceof IWirelessAccessPoint) {
            return InteractionResult.PASS;
        }

        // 普通右键已识别的多方块控制器或无控制器多方块组件 -> 自动打开「一键拆除确认页面」；
        // Shift+右键普通方块 或 普通右键非多方块地形 -> 打开多方块构筑器界面
        if (!level.isClientSide() && level instanceof ServerLevel serverLevel && player instanceof ServerPlayer serverPlayer) {
            if (!context.isSecondaryUseActive()
                    && MultiblockDismantleService.tryOpenDismantleAtPos(serverPlayer, serverLevel, stack, clickedPos)) {
                return InteractionResult.sidedSuccess(false);
            }
            BlockPos anchorPos = context.getClickedFace() != null
                    ? clickedPos.relative(context.getClickedFace())
                    : clickedPos.above();
            PacketDistributor.sendToPlayer(serverPlayer, new OpenBuilderScreenPayload(anchorPos));
        }
        return InteractionResult.sidedSuccess(level.isClientSide());
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (!level.isClientSide() && player instanceof ServerPlayer serverPlayer) {
            BlockPos ahead = player.blockPosition().relative(player.getDirection(), 4);
            PacketDistributor.sendToPlayer(serverPlayer, new OpenBuilderScreenPayload(ahead));
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        GlobalPos linked = getLinkedPos(stack);
        if (linked != null) {
            tooltip.add(Component.translatable(
                    "ae2toolkit.builder.tooltip.linked",
                    linked.dimension().location().getPath(),
                    linked.pos().toShortString()
            ).withStyle(ChatFormatting.WHITE));
        } else {
            tooltip.add(Component.translatable("ae2toolkit.builder.tooltip.unlinked")
                    .withStyle(ChatFormatting.GRAY));
        }
        tooltip.add(Component.translatable("ae2toolkit.builder.tooltip.use")
                .withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("ae2toolkit.builder.tooltip.link_hint")
                .withStyle(ChatFormatting.DARK_GRAY));
    }
}
