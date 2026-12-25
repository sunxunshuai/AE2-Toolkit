package com.ae2toolkit.module.builder;

import appeng.api.config.Actionable;
import appeng.api.implementations.blockentities.IWirelessAccessPoint;
import appeng.api.networking.IGrid;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.storage.MEStorage;
import com.ae2toolkit.api.Ae2ToolkitApi;
import com.ae2toolkit.core.grid.GridRegistry;
import com.ae2toolkit.core.perm.Permissions;
import com.ae2toolkit.item.ModDataComponents;
import com.ae2toolkit.item.MultiblockBuilderItem;
import com.ae2toolkit.menu.BuilderVaultMenu;
import com.ae2toolkit.network.BuilderActionPayload;
import com.ae2toolkit.network.BuilderStockPayload;
import com.ae2toolkit.network.Ae2ToolkitNetwork;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

/**
 * 多方块构筑器服务端核心服务：
 * - 解析构筑器绑定的 AE2 网络（兼容无线访问点与任意 ME 方块）；
 * - 实时统计 AE2 网络 + 玩家背包材料库存；
 * - 一键从 AE2 网络直接取货并安全放置多方块（支持回滚、缺料提示、创造模式免耗材）。
 */
public final class MultiblockBuilderService {
    private static final double MAX_BUILD_DISTANCE = 128.0;

    private MultiblockBuilderService() {
    }

    public static void registerNetworkHandler() {
        Ae2ToolkitNetwork.setServerBuilderActionHandler(MultiblockBuilderService::handleAction);
    }

    private static void handleAction(ServerPlayer player, BuilderActionPayload payload) {
        ItemStack tool = findHeldBuilder(player);
        if (tool.isEmpty()) {
            return;
        }
        ServerLevel level = player.serverLevel();
        switch (payload.action()) {
            case SELECT_BLUEPRINT -> {
                tool.set(ModDataComponents.SELECTED_BLUEPRINT.get(), payload.blueprintId());
                sendStockSnapshot(player, tool, payload.blueprintId(), payload.configParams(), payload.blockOverrides(), payload.posOverrides());
            }
            case QUERY_STOCK -> sendStockSnapshot(player, tool, payload.blueprintId(), payload.configParams(), payload.blockOverrides(), payload.posOverrides());
            case BUILD_STRUCTURE -> executeBuild(player, level, tool, payload);
            case OPEN_VAULT -> openBuilderVault(player);
        }
    }

    private static void openBuilderVault(ServerPlayer player) {
        net.minecraft.world.InteractionHand hand =
                (player.getMainHandItem().getItem() instanceof MultiblockBuilderItem)
                        ? net.minecraft.world.InteractionHand.MAIN_HAND
                        : net.minecraft.world.InteractionHand.OFF_HAND;
        if (!(player.getItemInHand(hand).getItem() instanceof MultiblockBuilderItem)) {
            return;
        }
        boolean offhand = hand == net.minecraft.world.InteractionHand.OFF_HAND;
        player.openMenu(
                new net.minecraft.world.SimpleMenuProvider(
                        (containerId, playerInv, p) -> new BuilderVaultMenu(containerId, playerInv, hand),
                        Component.translatable("ae2toolkit.builder.vault.title")
                ),
                buf -> buf.writeBoolean(offhand)
        );
    }

    public static void sendStockSnapshot(ServerPlayer player, ItemStack tool, ResourceLocation blueprintId) {
        sendStockSnapshot(player, tool, blueprintId, Map.of(), Map.of());
    }

    public static void sendStockSnapshot(ServerPlayer player, ItemStack tool, ResourceLocation blueprintId, Map<String, Integer> configParams) {
        sendStockSnapshot(player, tool, blueprintId, configParams, Map.of());
    }

    public static void sendStockSnapshot(
            ServerPlayer player,
            ItemStack tool,
            ResourceLocation blueprintId,
            Map<String, Integer> configParams,
            Map<ResourceLocation, ResourceLocation> blockOverrides
    ) {
        sendStockSnapshot(player, tool, blueprintId, configParams, blockOverrides, Map.of());
    }

    public static void sendStockSnapshot(
            ServerPlayer player,
            ItemStack tool,
            ResourceLocation blueprintId,
            Map<String, Integer> configParams,
            Map<ResourceLocation, ResourceLocation> blockOverrides,
            Map<BlockPos, ResourceLocation> posOverrides
    ) {
        sendStockSnapshot(player, tool, blueprintId, configParams, blockOverrides, posOverrides, false);
    }

    public static void sendStockSnapshot(
            ServerPlayer player,
            ItemStack tool,
            ResourceLocation blueprintId,
            Map<String, Integer> configParams,
            Map<ResourceLocation, ResourceLocation> blockOverrides,
            Map<BlockPos, ResourceLocation> posOverrides,
            boolean buildCompleted
    ) {
        ServerLevel level = player.serverLevel();
        MultiblockBlueprint bp = MultiblockCatalog.resolve(
                blueprintId, configParams, blockOverrides, posOverrides, level, level.getServer().getResourceManager()
        );
        EffectiveAeLink aeLink = resolveEffectiveAeLink(player, tool);
        GlobalPos linkedPos = aeLink.pos();
        IGrid grid = aeLink.grid();

        boolean linked = linkedPos != null;
        boolean online = grid != null && !grid.isEmpty();
        String summary = linkedPos == null
                ? ""
                : (aeLink.viaScepter() ? "[世界权柄] " : "")
                + linkedPos.dimension().location().getPath() + " (" + linkedPos.pos().toShortString() + ")";

        Map<ResourceLocation, Long> stockMap = new LinkedHashMap<>();
        if (bp != null) {
            MEStorage aeStorage = online ? grid.getStorageService().getInventory() : null;
            for (Item item : bp.materialCounts().keySet()) {
                long total = countInPlayerInventory(player.getInventory(), item);
                if (aeStorage != null) {
                    total += aeStorage.getAvailableStacks().get(AEItemKey.of(item));
                }
                stockMap.put(BuiltInRegistries.ITEM.getKey(item), total);
            }
        }

        PacketDistributor.sendToPlayer(player, new BuilderStockPayload(
                blueprintId, linked, online, summary, stockMap, buildCompleted
        ));
    }

    private static void executeBuild(ServerPlayer player, ServerLevel level, ItemStack tool, BuilderActionPayload payload) {
        if (!player.mayBuild() || player.isSpectator()) {
            return;
        }
        MultiblockBlueprint bp = MultiblockCatalog.resolve(
                payload.blueprintId(), payload.configParams(), payload.blockOverrides(), payload.posOverrides(),
                level, level.getServer().getResourceManager()
        );
        if (bp == null) {
            player.displayClientMessage(Component.translatable("ae2toolkit.builder.msg.unknown_blueprint")
                    .withStyle(ChatFormatting.RED), true);
            return;
        }

        // 1. 检测特定搭建器需求（轮椅多方块常规仅展示，必须放入工具库才能走轮椅原生逻辑；沉浸工程需工程师锤）
        RequiredBuilderRegistry.CheckResult reqCheck = RequiredBuilderRegistry.check(bp, tool, player);
        if (reqCheck.requirement() != null && !reqCheck.satisfied()) {
            String msgKey = reqCheck.requirement().vaultOnly()
                    ? "ae2toolkit.builder.msg.lunyi_vault_required"
                    : "ae2toolkit.builder.msg.need_specific_builder";
            player.displayClientMessage(Component.translatable(msgKey, reqCheck.requirement().displayName())
                    .withStyle(ChatFormatting.RED), false);
            return;
        }

        // 1.5 AE2 轮椅多方块：完全交由工具库中的轮椅原生搭建器逻辑执行！
        if (reqCheck.requirement() != null && reqCheck.requirement().nativeDelegate()) {
            boolean lunyiBuilt = executeLunyiNativeBuild(player, level, tool, bp, reqCheck, payload.origin(), payload.rotation());
            sendStockSnapshot(player, tool, payload.blueprintId(), payload.configParams(),
                    payload.blockOverrides(), payload.posOverrides(), lunyiBuilt);
            return;
        }

        BlockPos origin = payload.origin();
        if (player.blockPosition().distSqr(origin) > MAX_BUILD_DISTANCE * MAX_BUILD_DISTANCE) {
            player.displayClientMessage(Component.translatable("ae2toolkit.builder.msg.too_far")
                    .withStyle(ChatFormatting.RED), true);
            return;
        }

        // 1.8 第三方模组建造前置校验器（可在扣除材料或放置方块前拦截并给出原因）
        for (Ae2ToolkitApi.PreBuildValidator validator : Ae2ToolkitApi.getPreBuildValidators()) {
            try {
                Ae2ToolkitApi.ValidationResult res = validator.validate(
                        level, player, tool, bp, origin, payload.rotation()
                );
                if (res != null && !res.allowed()) {
                    Component msg = res.denyMessage() != null
                            ? res.denyMessage()
                            : Component.translatable("ae2toolkit.builder.msg.denied_by_validator");
                    player.displayClientMessage(msg.copy().withStyle(ChatFormatting.RED), false);
                    return;
                }
            } catch (Throwable ignored) {
                // ignore broken third-party pre-build validator
            }
        }

        boolean creative = player.isCreative() && player.getAbilities().instabuild;

        // 2. 神秘学（Occultism）五芒星阵粉笔检查（对应粉笔 / 仪式挎包 / 彩虹粉笔）
        RequiredBuilderRegistry.OccultismChalkCheck chalkCheck = RequiredBuilderRegistry.OccultismChalkCheck.NONE;
        if (!creative) {
            chalkCheck = RequiredBuilderRegistry.checkOccultismChalks(bp, tool, player);
            if (chalkCheck.hasChalkGlyphs() && !chalkCheck.satisfied()) {
                String missing = String.join("、", chalkCheck.missingChalkNames());
                player.displayClientMessage(Component.translatable("ae2toolkit.builder.msg.need_occultism_chalk", missing)
                        .withStyle(ChatFormatting.RED), false);
                return;
            }
        }

        List<MultiblockBlueprint.BlockEntry> rotated = bp.rotatedBlocks(payload.rotation());
        List<BlockPos> allWorldPositions = new ArrayList<>(rotated.size());
        List<MultiblockBlueprint.BlockEntry> toPlace = new ArrayList<>();
        List<MultiblockBlueprint.BlockEntry> toReorient = new ArrayList<>();
        Map<BlockPos, BlockState> originalStatesForRollback = new LinkedHashMap<>();
        Map<Item, Integer> needed = new LinkedHashMap<>();

        for (MultiblockBlueprint.BlockEntry entry : rotated) {
            BlockPos worldPos = origin.offset(entry.relPos());
            allWorldPositions.add(worldPos);
            if (!level.isInWorldBounds(worldPos) || !level.isLoaded(worldPos)) {
                player.displayClientMessage(Component.translatable("ae2toolkit.builder.msg.unloaded", worldPos.toShortString())
                        .withStyle(ChatFormatting.RED), true);
                return;
            }
            BlockState targetState = sanitizeStateForPlacement(entry.state());
            BlockState existing = level.getBlockState(worldPos);
            if (existing.getBlock() == targetState.getBlock()) {
                if (MultiblockBlueprint.matchesStructuralState(existing, targetState)) {
                    continue; // 方块类型与朝向/几何状态均正确，跳过
                }
                // 同种方块已存在但朝向/楼梯/半砖状态不对：原地免耗材修正状态
                toReorient.add(new MultiblockBlueprint.BlockEntry(worldPos, targetState));
                originalStatesForRollback.put(worldPos, existing);
                continue;
            }
            if (!existing.isAir() && !existing.canBeReplaced()) {
                player.displayClientMessage(Component.translatable("ae2toolkit.builder.msg.blocked", worldPos.toShortString())
                        .withStyle(ChatFormatting.RED), true);
                return;
            }
            toPlace.add(new MultiblockBlueprint.BlockEntry(worldPos, targetState));
            Block block = entry.state().getBlock();
            Item item = block.asItem();
            if (item != Items.AIR) {
                needed.merge(item, 1, Integer::sum);
            } else if (!creative && !RequiredBuilderRegistry.isOccultismChalkGlyph(block)) {
                // 严格生存扣材：绝不允许跳过无对应物品的特殊方块实现免费白嫖！
                player.displayClientMessage(Component.translatable(
                        "ae2toolkit.builder.msg.no_item_block_survival",
                        block.getName().getString()
                ).withStyle(ChatFormatting.RED), false);
                return;
            }
        }

        if (toPlace.isEmpty() && toReorient.isEmpty()) {
            // 即便所有方块都已摆好，仍主动尝试触发一次自动成型与无线 AE 自动连接（兼容世界权柄 / 闪电科技连接卡）
            tryAutoFormPlacedMultiblock(level, player, tool, bp, allWorldPositions, origin, payload.rotation());
            triggerWirelessAeAutoConnectAndHooks(level, player, tool, bp, origin, payload.rotation(), List.of(), allWorldPositions);
            player.displayClientMessage(Component.translatable("ae2toolkit.builder.msg.already_complete")
                    .withStyle(ChatFormatting.GREEN), true);
            sendStockSnapshot(player, tool, payload.blueprintId(), payload.configParams(),
                    payload.blockOverrides(), payload.posOverrides(), true);
            return;
        }

        MEStorage aeStorage = null;
        IActionSource source = IActionSource.ofPlayer(player);

        if (!creative) {
            IGrid grid = resolveEffectiveAeLink(player, tool).grid();
            if (grid != null && !grid.isEmpty()) {
                aeStorage = grid.getStorageService().getInventory();
            }

            // 先模拟校验 AE 网络 + 背包库存是否足够
            List<String> missingList = new ArrayList<>();
            for (Map.Entry<Item, Integer> req : needed.entrySet()) {
                Item item = req.getKey();
                int reqCount = req.getValue();
                long avail = countInPlayerInventory(player.getInventory(), item);
                if (aeStorage != null) {
                    avail += aeStorage.extract(AEItemKey.of(item), reqCount, Actionable.SIMULATE, source);
                }
                if (avail < reqCount) {
                    missingList.add(item.getDescription().getString() + " ×" + (reqCount - avail));
                }
            }
            if (!missingList.isEmpty()) {
                String preview = String.join(", ", missingList.subList(0, Math.min(3, missingList.size())));
                if (missingList.size() > 3) {
                    preview += " ...";
                }
                player.displayClientMessage(Component.translatable("ae2toolkit.builder.msg.missing_materials", preview)
                        .withStyle(ChatFormatting.RED), false);
                sendStockSnapshot(player, tool, payload.blueprintId(), payload.configParams(), payload.blockOverrides(), payload.posOverrides());
                return;
            }
        }

        // 真正扣除材料（优先从 AE 网络取货，不足再从背包补齐）
        Map<Item, Long> extractedFromAe = new LinkedHashMap<>();
        Map<Item, Integer> extractedFromInv = new LinkedHashMap<>();
        if (!creative) {
            for (Map.Entry<Item, Integer> req : needed.entrySet()) {
                Item item = req.getKey();
                long remaining = req.getValue();
                if (aeStorage != null && remaining > 0) {
                    long taken = aeStorage.extract(AEItemKey.of(item), remaining, Actionable.MODULATE, source);
                    if (taken > 0) {
                        extractedFromAe.put(item, taken);
                        remaining -= taken;
                    }
                }
                if (remaining > 0) {
                    int takenInv = consumeFromPlayerInventory(player.getInventory(), item, (int) remaining);
                    if (takenInv > 0) {
                        extractedFromInv.put(item, takenInv);
                        remaining -= takenInv;
                    }
                }
                if (remaining > 0) {
                    // 并发变化导致不足，完整退还已扣材料
                    refundMaterials(player, aeStorage, source, extractedFromAe, extractedFromInv);
                    player.displayClientMessage(Component.translatable("ae2toolkit.builder.msg.missing_materials",
                            item.getDescription().getString()).withStyle(ChatFormatting.RED), true);
                    return;
                }
            }
        }

        // 三级顺序：先实体支撑方块（0），再楼梯/半砖/梯子/玻璃板/活板门等附着或异形块（1），最后主控方块（2），同级自下而上
        // 使用 UPDATE_CLIENTS | UPDATE_KNOWN_SHAPE 保留蓝图精确朝向/楼梯拐角/连接态，并防止梯子等附着块在搭建中途脱落！
        toPlace.sort(java.util.Comparator
                .comparingInt((MultiblockBlueprint.BlockEntry e) -> placementTier(e.state()))
                .thenComparingInt(e -> e.relPos().getY())
                .thenComparingInt(e -> e.relPos().getZ())
                .thenComparingInt(e -> e.relPos().getX()));
        toReorient.sort(java.util.Comparator
                .comparingInt((MultiblockBlueprint.BlockEntry e) -> placementTier(e.state()))
                .thenComparingInt(e -> e.relPos().getY()));

        // 放置方块与原地修正朝向（失败时完整回滚）
        int exactFlags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
        List<BlockPos> placedPositions = new ArrayList<>(toPlace.size() + toReorient.size());
        List<BlockPos> newlyPlacedPositions = new ArrayList<>(toPlace.size());
        List<BlockPos> reorientedPositions = new ArrayList<>(toReorient.size());
        try {
            for (MultiblockBlueprint.BlockEntry entry : toPlace) {
                if (!level.setBlock(entry.relPos(), entry.state(), exactFlags)) {
                    throw new IllegalStateException("setBlock failed at " + entry.relPos());
                }
                newlyPlacedPositions.add(entry.relPos());
                placedPositions.add(entry.relPos());
            }
            for (MultiblockBlueprint.BlockEntry entry : toReorient) {
                if (!level.setBlock(entry.relPos(), entry.state(), exactFlags)) {
                    throw new IllegalStateException("reorient setBlock failed at " + entry.relPos());
                }
                reorientedPositions.add(entry.relPos());
                placedPositions.add(entry.relPos());
            }
        } catch (Throwable t) {
            for (int i = reorientedPositions.size() - 1; i >= 0; i--) {
                BlockPos rp = reorientedPositions.get(i);
                BlockState orig = originalStatesForRollback.get(rp);
                if (orig != null) {
                    level.setBlock(rp, orig, exactFlags);
                }
            }
            for (int i = newlyPlacedPositions.size() - 1; i >= 0; i--) {
                level.removeBlock(newlyPlacedPositions.get(i), false);
            }
            if (!creative) {
                refundMaterials(player, aeStorage, source, extractedFromAe, extractedFromInv);
            }
            player.displayClientMessage(Component.translatable("ae2toolkit.builder.msg.build_failed")
                    .withStyle(ChatFormatting.RED), true);
            return;
        }

        // 所有方块均已就位后，主动向主控方块与周边广播 neighborChanged（不触发 updateShape 破坏精确楼梯/附着态）
        int notified = 0;
        for (BlockPos pos : placedPositions) {
            BlockState st = level.getBlockState(pos);
            if (isLikelyControllerBlock(st.getBlock()) || notified < 64) {
                level.updateNeighborsAt(pos, st.getBlock());
                notified++;
            }
        }

        // 放置后自动触发多方块成型（传入全部结构坐标 + 工具库绑定状态，确保成型不失败）
        tryAutoFormPlacedMultiblock(level, player, tool, bp, allWorldPositions, origin, payload.rotation());
        // 自动触发轮椅「世界权柄」、闪电科技「频率连接卡」AE 自动入网与第三方开放 API PostBuildHook
        triggerWirelessAeAutoConnectAndHooks(level, player, tool, bp, origin, payload.rotation(), placedPositions, allWorldPositions);

        // 若放置了神秘学粉笔符文（非彩虹/虚空粉笔），按实际绘制数扣除粉笔耐久
        if (!creative && chalkCheck.hasChalkGlyphs() && !chalkCheck.unlimitedTool()) {
            RequiredBuilderRegistry.consumeOccultismChalkDurability(chalkCheck.requiredChalkUses(), tool, player);
        }

        level.playSound(null, origin, SoundEvents.BEACON_ACTIVATE, SoundSource.BLOCKS, 0.85F, 1.15F);
        player.displayClientMessage(Component.translatable(
                "ae2toolkit.builder.msg.built_success", bp.displayName(), placedPositions.size()
        ).withStyle(ChatFormatting.WHITE), true);
        sendStockSnapshot(player, tool, payload.blueprintId(), payload.configParams(),
                payload.blockOverrides(), payload.posOverrides(), true);
    }

    /**
     * AE2 轮椅多方块 100% 走轮椅模组原生逻辑：
     * 从工具库取出对应的轮椅一键搭建器，同步无线访问点链接后直接调用其原生 useOn() 执行校验、扣材、放置与成型！
     */
    private static boolean executeLunyiNativeBuild(
            ServerPlayer player,
            ServerLevel level,
            ItemStack builderTool,
            MultiblockBlueprint bp,
            RequiredBuilderRegistry.CheckResult reqCheck,
            BlockPos origin,
            net.minecraft.world.level.block.Rotation rotation
    ) {
        if (reqCheck.vaultSlotIndex() < 0 || reqCheck.matchedStack().isEmpty()) {
            return false;
        }
        var vault = RequiredBuilderRegistry.loadVaultList(builderTool);
        ItemStack lunyiStack = vault.get(reqCheck.vaultSlotIndex()).copy();
        if (lunyiStack.isEmpty()) {
            return false;
        }

        // 若轮椅搭建器自身尚未绑定 AE 无线访问点，则同步构筑器或世界权柄的无线访问点坐标供其取货
        EffectiveAeLink eff = resolveEffectiveAeLink(player, builderTool);
        GlobalPos wapPos = eff.pos();
        if (wapPos != null && eff.grid() != null) {
            try {
                Class<?> scepterCls = Class.forName("com.dianzhong.lunyi.item.GoldenScepterItem");
                Object curLink = scepterCls.getMethod("getAeLinkPos", ItemStack.class).invoke(null, lunyiStack);
                if (curLink == null) {
                    lunyiStack.set(appeng.api.ids.AEComponents.WIRELESS_LINK_TARGET, wapPos);
                }
            } catch (Throwable ignored) {
                // keep existing link on lunyi tool
            }
        }

        // 计算与当前预览锚点对应的轮椅入口地面方块坐标（支持轮椅自身的 entrance(clicked, UP) 逻辑）
        BlockPos entranceFloor = origin.below();
        try {
            Class<?> planCls = Class.forName("com.dianzhong.lunyi.item.BuilderPlan");
            String methodName = switch (bp.specialKind()) {
                case "lunyi_prism" -> "prism";
                case "lunyi_armillary" -> "armillary";
                default -> "globe";
            };
            net.minecraft.core.Direction facing = player.getDirection();
            Object plan = planCls.getMethod(methodName, net.minecraft.core.Direction.class).invoke(null, facing);
            if (plan != null && plan.getClass().getMethod("blocks").invoke(plan) instanceof List<?> cells && !cells.isEmpty()) {
                int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
                for (Object gb : cells) {
                    BlockPos off = (BlockPos) gb.getClass().getMethod("offset").invoke(gb);
                    if (off.getX() < minX) minX = off.getX();
                    if (off.getY() < minY) minY = off.getY();
                    if (off.getZ() < minZ) minZ = off.getZ();
                }
                BlockPos entranceTarget = origin.offset(-minX, -minY, -minZ);
                entranceFloor = entranceTarget.below();
            }
        } catch (Throwable ignored) {
            // fallback to origin.below()
        }

        net.minecraft.world.InteractionHand hand =
                (player.getMainHandItem() == builderTool)
                        ? net.minecraft.world.InteractionHand.MAIN_HAND
                        : net.minecraft.world.InteractionHand.OFF_HAND;
        ItemStack savedBuilder = player.getItemInHand(hand);
        BlockState beforeAtEntrance = level.getBlockState(entranceFloor.above());
        boolean builtSuccess = false;
        try {
            player.setItemInHand(hand, lunyiStack);
            net.minecraft.world.phys.BlockHitResult hit = new net.minecraft.world.phys.BlockHitResult(
                    net.minecraft.world.phys.Vec3.atCenterOf(entranceFloor),
                    net.minecraft.core.Direction.UP,
                    entranceFloor,
                    false
            );
            var res = lunyiStack.useOn(new net.minecraft.world.item.context.UseOnContext(player, hand, hit));
            BlockState afterAtEntrance = level.getBlockState(entranceFloor.above());
            builtSuccess = res.consumesAction() && (!afterAtEntrance.isAir() && afterAtEntrance != beforeAtEntrance);
        } finally {
            ItemStack updatedLunyi = player.getItemInHand(hand).copy();
            player.setItemInHand(hand, savedBuilder);
            vault.set(reqCheck.vaultSlotIndex(), updatedLunyi);
            RequiredBuilderRegistry.saveVaultList(savedBuilder, vault);
        }
        return builtSuccess;
    }

    /**
     * 严格保证放置进世界的是「未成型（构筑前）」的原始方块状态，防止误放已成型态导致结构无法识别与成型！
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    public static BlockState sanitizeStateForPlacement(BlockState state) {
        if (state == null || state.isAir()) {
            return state;
        }
        BlockState out = state;
        for (var prop : out.getProperties()) {
            String name = prop.getName().toLowerCase(java.util.Locale.ROOT);
            try {
                if (prop instanceof net.minecraft.world.level.block.state.properties.BooleanProperty bp) {
                    if (name.equals("formed") || name.equals("assembled") || name.equals("machine_assembled")
                            || name.equals("used") || name.equals("addon_used")
                            || name.equals("active") || name.equals("complete") || name.equals("multiblock")
                            || name.equals("multiblocked") || name.equals("powered") || name.equals("lit")
                            || name.equals("working") || name.equals("online") || name.equals("running")
                            || name.equals("energized") || name.equals("crafting") || name.equals("busy")) {
                        out = out.setValue(bp, false);
                    }
                } else if (prop instanceof net.minecraft.world.level.block.state.properties.IntegerProperty ip
                        && name.equals("phase")) {
                    if (ip.getPossibleValues().contains(0)) {
                        out = out.setValue(ip, 0);
                    }
                }
            } catch (Throwable ignored) {
                // keep original
            }
        }
        return out;
    }

    private static void tryAutoFormPlacedMultiblock(
            ServerLevel level,
            ServerPlayer player,
            ItemStack builderTool,
            MultiblockBlueprint bp,
            List<BlockPos> placedPositions,
            BlockPos origin,
            net.minecraft.world.level.block.Rotation rotation
    ) {
        if (placedPositions.isEmpty()) {
            return;
        }
        String kind = bp.specialKind();

        // 1. 奥瑞科技（Oritech）自动成型（若默认朝向不匹配则自动校准主控朝向并触发 initMultiblock）
        if ("oritech".equals(kind) || "oritech".equals(bp.modId())) {
            try {
                Class<?> ctrlIface = Class.forName("rearth.oritech.util.MultiblockMachineController");
                java.lang.reflect.Method initMethod = ctrlIface.getMethod("initMultiblock", BlockState.class);
                java.lang.reflect.Method animMethod = ctrlIface.getMethod("triggerSetupAnimation");
                for (BlockPos pos : placedPositions) {
                    BlockEntity be = level.getBlockEntity(pos);
                    if (be != null && ctrlIface.isInstance(be)) {
                        BlockState st = level.getBlockState(pos);
                        boolean formed = Boolean.TRUE.equals(initMethod.invoke(be, st));
                        if (!formed) {
                            net.minecraft.world.level.block.state.properties.DirectionProperty facingProp = findFacingProperty(st);
                            if (facingProp != null) {
                                for (net.minecraft.core.Direction dir : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                                    if (!facingProp.getPossibleValues().contains(dir)) continue;
                                    BlockState candidate = st.setValue(facingProp, dir);
                                    level.setBlock(pos, candidate, Block.UPDATE_ALL);
                                    BlockEntity refreshed = level.getBlockEntity(pos);
                                    if (refreshed != null && ctrlIface.isInstance(refreshed)
                                            && Boolean.TRUE.equals(initMethod.invoke(refreshed, candidate))) {
                                        be = refreshed;
                                        formed = true;
                                        break;
                                    }
                                }
                                if (!formed) {
                                    level.setBlock(pos, st, Block.UPDATE_ALL);
                                }
                            }
                        }
                        if (formed) {
                            try {
                                animMethod.invoke(be);
                            } catch (Throwable ignored) {
                                // ignore animation failure
                            }
                            be.setChanged();
                        }
                    }
                }
            } catch (Throwable ignored) {
                // ignore if oritech not present
            }
            return;
        }

        // 2. AE2 轮椅（星渊仪 / 星霓穹仪 / 日晷浑天仪）自动绑定与成型接管
        if ("lunyi_armillary".equals(kind)) {
            try {
                Class<?> keystoneCls = Class.forName("com.dianzhong.lunyi.block.ArmillaryKeystoneBlock");
                java.lang.reflect.Method tryForm = keystoneCls.getMethod("tryFormNow", net.minecraft.world.level.Level.class, BlockPos.class);
                for (BlockPos pos : placedPositions) {
                    if (keystoneCls.isInstance(level.getBlockState(pos).getBlock())) {
                        tryForm.invoke(null, level, pos);
                        break;
                    }
                }
            } catch (Throwable ignored) {
                // ignore
            }
            return;
        }
        if ("lunyi_prism".equals(kind)) {
            try {
                GlobalPos linkedPos = MultiblockBuilderItem.getLinkedPos(builderTool);
                Class<?> coreCls = Class.forName("com.dianzhong.lunyi.block.PrismCoreBlock$Core");
                java.lang.reflect.Method bindMethod = coreCls.getMethod("bind", GlobalPos.class);
                for (BlockPos pos : placedPositions) {
                    BlockEntity be = level.getBlockEntity(pos);
                    if (be != null && coreCls.isInstance(be)) {
                        if (linkedPos != null) {
                            bindMethod.invoke(be, linkedPos);
                        }
                        level.updateNeighborsAt(pos, level.getBlockState(pos).getBlock());
                        break;
                    }
                }
            } catch (Throwable ignored) {
                // ignore
            }
            return;
        }
        if ("lunyi_globe".equals(kind)) {
            for (BlockPos pos : placedPositions) {
                BlockState st = level.getBlockState(pos);
                ResourceLocation bid = BuiltInRegistries.BLOCK.getKey(st.getBlock());
                if ("astral_projector".equals(bid.getPath())) {
                    level.updateNeighborsAt(pos, st.getBlock());
                    break;
                }
            }
            return;
        }

        // 2.4 高级 AE 量子计算机 / AE2 量子环与环子量：立即触发集群重算（updateMultiBlock），确保放置即刻成型！
        if ("advanced_ae_quantum".equals(kind) || "ae2_quantum".equals(kind)
                || "advanced_ae".equals(bp.modId()) || "extendedae".equals(bp.modId()) || "ae2".equals(bp.modId())) {
            for (BlockPos pos : placedPositions) {
                BlockEntity be = level.getBlockEntity(pos);
                if (be == null) continue;
                try {
                    java.lang.reflect.Method upd = be.getClass().getMethod("updateMultiBlock", BlockPos.class);
                    upd.invoke(be, pos);
                    break;
                } catch (Throwable ignored) {
                    // try next block entity
                }
            }
            int limit = Math.min(placedPositions.size(), 64);
            for (int i = 0; i < limit; i++) {
                BlockPos pos = placedPositions.get(i);
                level.updateNeighborsAt(pos, level.getBlockState(pos).getBlock());
            }
            return;
        }

        // 2.5 万象构序 / ECO / 闪电科技 / 引力科技 / AE2更多机器 / AE2时空：优先触发所有主控与端口邻居更新及原生刷新，确保立即成型
        if ("omni_fabrication".equals(kind) || "neoecoae".equals(kind)
                || "ae2lt_matrix".equals(kind) || "ae2lt_tianshu".equals(kind)
                || "ae2_gvt_fusion".equals(kind) || "ae2_gvt_hub".equals(kind)
                || "ae2mm_factory".equals(kind) || "ae2ts".equals(kind)) {
            java.lang.reflect.Method ae2mmRefresh = null;
            Class<?> ae2mmCtrlBeCls = null;
            if ("ae2mm_factory".equals(kind)) {
                try {
                    ae2mmCtrlBeCls = Class.forName("com.appliedmoremachines.FactoryControllerBlockEntity");
                    Class<?> fsHelper = Class.forName("com.appliedmoremachines.factory.FactoryStructures");
                    ae2mmRefresh = fsHelper.getMethod("refresh", ae2mmCtrlBeCls);
                } catch (Throwable ignored) {
                    // ignore if ae2mm absent
                }
            }
            int nonControllerNotified = 0;
            for (BlockPos pos : placedPositions) {
                BlockState st = level.getBlockState(pos);
                boolean isCtrl = isLikelyControllerBlock(st.getBlock());
                if (isCtrl || nonControllerNotified < 96) {
                    level.updateNeighborsAt(pos, st.getBlock());
                    if (!isCtrl) nonControllerNotified++;
                }
                if (ae2mmRefresh != null && ae2mmCtrlBeCls != null && isCtrl) {
                    BlockEntity be = level.getBlockEntity(pos);
                    if (ae2mmCtrlBeCls.isInstance(be)) {
                        try {
                            ae2mmRefresh.invoke(null, be);
                        } catch (Throwable ignored) {
                            // ignore
                        }
                    }
                }
            }
            return;
        }

        // 3. 龙之进化（Draconic Evolution）龙之能量核心：自动成型 3×3 高级稳定器环、设置等级并立即激活能量核心！
        if (kind.startsWith("de_energy_core:")) {
            try {
                int targetTier = Integer.parseInt(kind.substring("de_energy_core:".length()));
                Class<?> tileCoreCls = Class.forName("com.brandon3055.draconicevolution.blocks.tileentity.TileEnergyCore");
                Class<?> tileStabCls = Class.forName("com.brandon3055.draconicevolution.blocks.tileentity.TileEnergyCoreStabilizer");
                java.lang.reflect.Method stabOnPlaced = tileStabCls.getMethod("onPlaced");

                // 3a. T5~T8 先触发每个 3×3 稳定器环成型（将外圈 8 块合并为高级稳定器环）
                if (targetTier >= 5) {
                    for (BlockPos pos : placedPositions) {
                        BlockEntity be = level.getBlockEntity(pos);
                        if (be != null && tileStabCls.isInstance(be)) {
                            stabOnPlaced.invoke(be);
                        }
                    }
                }

                // 3b. 设置能量核心目标等级、执行完整结构与稳定器校验，并立即激活核心
                java.lang.reflect.Field tierField = tileCoreCls.getField("tier");
                java.lang.reflect.Field activeField = tileCoreCls.getField("active");
                java.lang.reflect.Method setByte = tierField.getType().getMethod("set", int.class);
                java.lang.reflect.Method getBool = activeField.getType().getMethod("get");
                java.lang.reflect.Method validateMethod = tileCoreCls.getMethod("validateStructure");
                java.lang.reflect.Method toggleActivation = tileCoreCls.getMethod("toggleActivation");

                for (BlockPos pos : placedPositions) {
                    BlockEntity be = level.getBlockEntity(pos);
                    if (be != null && tileCoreCls.isInstance(be)) {
                        boolean alreadyActive = Boolean.TRUE.equals(getBool.invoke(activeField.get(be)));
                        if (!alreadyActive) {
                            setByte.invoke(tierField.get(be), targetTier);
                            boolean valid = Boolean.TRUE.equals(validateMethod.invoke(be));
                            if (valid && !Boolean.TRUE.equals(getBool.invoke(activeField.get(be)))) {
                                toggleActivation.invoke(be);
                            }
                        }
                        be.setChanged();
                        break;
                    }
                }
            } catch (Throwable t) {
                com.ae2toolkit.Ae2Toolkit.LOGGER.debug("[ae2toolkit] DE Energy Core auto-activate skipped: {}", t.toString());
            }
            return;
        }

        // 3.5 龙之进化（Draconic Evolution）神龙反应堆：自动将全部稳定器与注入器朝向校准指向反应堆核心并完成结构初始化
        if ("de_reactor".equals(kind)) {
            try {
                Class<?> coreCls = Class.forName("com.brandon3055.draconicevolution.blocks.reactor.tileentity.TileReactorCore");
                Class<?> compCls = Class.forName("com.brandon3055.draconicevolution.blocks.reactor.tileentity.TileReactorComponent");
                BlockPos corePos = null;
                BlockEntity coreBe = null;
                for (BlockPos pos : placedPositions) {
                    BlockEntity be = level.getBlockEntity(pos);
                    if (be != null && coreCls.isInstance(be)) {
                        corePos = pos;
                        coreBe = be;
                        break;
                    }
                }
                if (corePos != null && coreBe != null) {
                    java.lang.reflect.Field facingField = compCls.getField("facing");
                    java.lang.reflect.Method setEnum = facingField.getType().getMethod("set", Enum.class);
                    java.lang.reflect.Method onPlaced = compCls.getMethod("onPlaced");
                    for (BlockPos pos : placedPositions) {
                        if (pos.equals(corePos)) continue;
                        BlockEntity be = level.getBlockEntity(pos);
                        if (be != null && compCls.isInstance(be)) {
                            BlockPos delta = corePos.subtract(pos);
                            net.minecraft.core.Direction dirToCore =
                                    net.minecraft.core.Direction.getNearest(delta.getX(), delta.getY(), delta.getZ());
                            setEnum.invoke(facingField.get(be), dirToCore);
                            onPlaced.invoke(be);
                            be.setChanged();
                        }
                    }
                    coreCls.getMethod("attemptInitialization").invoke(coreBe);
                    coreBe.setChanged();
                }
            } catch (Throwable t) {
                com.ae2toolkit.Ae2Toolkit.LOGGER.debug("[ae2toolkit] DE Reactor auto-init skipped: {}", t.toString());
            }
            return;
        }

        // 4. 沉浸工程（Immersive Engineering）自动尝试成型（支持 UnionMultiblock 如「挖掘机-斗轮」逐个展开子结构成型，以及全 6 方向触发）
        if (kind.startsWith("ie:")) {
            try {
                ResourceLocation uniqueName = ResourceLocation.tryParse(kind.substring(3));
                if (uniqueName != null) {
                    Class<?> handlerCls = Class.forName("blusunrize.immersiveengineering.api.multiblocks.MultiblockHandler");
                    Object mb = handlerCls.getMethod("getByUniqueName", ResourceLocation.class).invoke(null, uniqueName);
                    if (mb != null) {
                        List<Object> targets = new ArrayList<>();
                        if (mb.getClass().getName().endsWith("UnionMultiblock")) {
                            try {
                                java.lang.reflect.Field partsField = mb.getClass().getDeclaredField("parts");
                                partsField.setAccessible(true);
                                if (partsField.get(mb) instanceof List<?> parts) {
                                    for (Object part : parts) {
                                        Object subMb = part.getClass().getMethod("multiblock").invoke(part);
                                        if (subMb != null) {
                                            targets.add(subMb);
                                        }
                                    }
                                }
                            } catch (Throwable ignored) {
                                // fall through
                            }
                        }
                        if (targets.isEmpty()) {
                            targets.add(mb);
                        }
                        net.minecraft.core.Direction[] tryDirs = {
                                net.minecraft.core.Direction.NORTH,
                                net.minecraft.core.Direction.SOUTH,
                                net.minecraft.core.Direction.EAST,
                                net.minecraft.core.Direction.WEST,
                                net.minecraft.core.Direction.UP,
                                net.minecraft.core.Direction.DOWN
                        };
                        for (Object targetMb : targets) {
                            java.lang.reflect.Method isTrigger = targetMb.getClass().getMethod(
                                    "isBlockTrigger", BlockState.class, net.minecraft.core.Direction.class, net.minecraft.world.level.Level.class);
                            java.lang.reflect.Method createStruct = targetMb.getClass().getMethod(
                                    "createStructure", net.minecraft.world.level.Level.class, BlockPos.class,
                                    net.minecraft.core.Direction.class, net.minecraft.world.entity.player.Player.class);
                            outer:
                            for (BlockPos pos : placedPositions) {
                                BlockState st = level.getBlockState(pos);
                                if (st.isAir()) continue;
                                for (net.minecraft.core.Direction dir : tryDirs) {
                                    if (Boolean.TRUE.equals(isTrigger.invoke(targetMb, st, dir, level))) {
                                        if (Boolean.TRUE.equals(createStruct.invoke(targetMb, level, pos, dir, player))) {
                                            break outer;
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
                // 若未自动匹配触发面，玩家仍可用工程师锤手动敲击成型
            }
        }
    }

    private static int placementTier(BlockState state) {
        Block block = state.getBlock();
        if (isLikelyControllerBlock(block)) {
            return 2;
        }
        if (!state.canOcclude()
                || block instanceof net.minecraft.world.level.block.StairBlock
                || block instanceof net.minecraft.world.level.block.SlabBlock
                || block instanceof net.minecraft.world.level.block.TrapDoorBlock
                || block instanceof net.minecraft.world.level.block.LadderBlock) {
            return 1;
        }
        return 0;
    }

    private static boolean isLikelyControllerBlock(Block block) {
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
        if (id == null) return false;
        String p = id.getPath();
        return p.contains("controller") || p.contains("core") || p.contains("master") || p.contains("keystone")
                || p.contains("access_port") || p.contains("twin_star_hub");
    }

    private static void triggerWirelessAeAutoConnectAndHooks(
            ServerLevel level,
            ServerPlayer player,
            ItemStack builderTool,
            MultiblockBlueprint bp,
            BlockPos origin,
            net.minecraft.world.level.block.Rotation rotation,
            List<BlockPos> placedPositions,
            List<BlockPos> allWorldPositions
    ) {
        LunyiScepterAeCompat.tryAutoConnectPlacedAeBlocks(player, level, builderTool, placedPositions, allWorldPositions);
        Ae2LtFrequencyCardCompat.tryAutoConnectPlacedBlocks(player, level, builderTool, placedPositions, allWorldPositions);
        for (Ae2ToolkitApi.WirelessAutoConnectHandler handler : Ae2ToolkitApi.getWirelessAutoConnectHandlers()) {
            try {
                handler.tryAutoConnect(level, player, builderTool, bp, placedPositions, allWorldPositions);
            } catch (Throwable ignored) {
                // ignore broken third-party wireless auto-connect handler
            }
        }
        for (Ae2ToolkitApi.PostBuildHook hook : Ae2ToolkitApi.getPostBuildHooks()) {
            try {
                hook.onMultiblockBuilt(level, player, builderTool, bp, origin, rotation, placedPositions, allWorldPositions);
            } catch (Throwable ignored) {
                // ignore broken third-party post-build hook
            }
        }
    }

    @Nullable
    private static net.minecraft.world.level.block.state.properties.DirectionProperty findFacingProperty(BlockState state) {
        for (var prop : state.getProperties()) {
            if (prop instanceof net.minecraft.world.level.block.state.properties.DirectionProperty dp
                    && prop.getName().toLowerCase(java.util.Locale.ROOT).contains("facing")) {
                return dp;
            }
        }
        return null;
    }

    private static void refundMaterials(
            ServerPlayer player,
            @Nullable MEStorage aeStorage,
            IActionSource source,
            Map<Item, Long> fromAe,
            Map<Item, Integer> fromInv
    ) {
        for (Map.Entry<Item, Long> e : fromAe.entrySet()) {
            long amt = e.getValue();
            if (aeStorage != null) {
                long inserted = aeStorage.insert(AEItemKey.of(e.getKey()), amt, Actionable.MODULATE, source);
                amt -= inserted;
            }
            if (amt > 0) {
                giveBackToPlayer(player, e.getKey(), (int) amt);
            }
        }
        for (Map.Entry<Item, Integer> e : fromInv.entrySet()) {
            giveBackToPlayer(player, e.getKey(), e.getValue());
        }
    }

    private static void giveBackToPlayer(ServerPlayer player, Item item, int count) {
        int remaining = count;
        int maxStack = Math.max(1, item.getDefaultMaxStackSize());
        while (remaining > 0) {
            int chunk = Math.min(remaining, maxStack);
            ItemStack stack = new ItemStack(item, chunk);
            if (!player.getInventory().add(stack)) {
                player.drop(stack, false);
            }
            remaining -= chunk;
        }
    }

    public record EffectiveAeLink(@Nullable GlobalPos pos, @Nullable IGrid grid, boolean viaScepter) {
    }

    /**
     * 解析构筑器实际生效的 AE 网络链接：
     * 1. 优先使用构筑器自身绑定的 ME 无线访问点；
     * 2. 若自身未绑定或离线，自动适配轮椅模组「世界权柄」(ae2_lunyi:golden_scepter) 绑定的跨维度 AE 网络（兼容工具库与背包）！
     */
    public static EffectiveAeLink resolveEffectiveAeLink(ServerPlayer player, ItemStack builderTool) {
        GlobalPos ownPos = MultiblockBuilderItem.getLinkedPos(builderTool);
        IGrid ownGrid = resolveLinkedGrid(player, ownPos);
        if (ownGrid != null) {
            return new EffectiveAeLink(ownPos, ownGrid, false);
        }
        LunyiScepterAeCompat.ScepterLink scepterLink = LunyiScepterAeCompat.findLinkedScepter(player, builderTool);
        if (scepterLink != null) {
            IGrid scepterGrid = resolveLinkedGrid(player, scepterLink.aePos());
            if (scepterGrid != null) {
                return new EffectiveAeLink(scepterLink.aePos(), scepterGrid, true);
            }
            if (ownPos == null) {
                return new EffectiveAeLink(scepterLink.aePos(), null, true);
            }
        }
        return new EffectiveAeLink(ownPos, null, false);
    }

    /**
     * 严格仅允许通过已加载且在线的「ME 无线访问点」(IWirelessAccessPoint) 读取 AE 网络材料！
     * 未通过无线访问点链接的坐标一律返回 null，禁止调用 AE 网络库存。
     */
    @Nullable
    public static IGrid resolveLinkedGrid(ServerPlayer player, @Nullable GlobalPos linkedPos) {
        if (linkedPos == null) {
            return null;
        }
        MinecraftServer server = player.getServer();
        if (server == null) {
            return null;
        }
        ServerLevel targetLevel = server.getLevel(linkedPos.dimension());
        if (targetLevel == null || !targetLevel.isLoaded(linkedPos.pos())) {
            return null;
        }
        BlockEntity be = targetLevel.getBlockEntity(linkedPos.pos());
        if (be instanceof IWirelessAccessPoint wap) {
            if (!wap.isActive()) {
                return null;
            }
            IGrid g = wap.getGrid();
            if (g != null && !g.isEmpty() && Permissions.canView(player, g)) {
                return g;
            }
        }
        return null;
    }

    private static long countInPlayerInventory(Inventory inv, Item item) {
        long count = 0L;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (!s.isEmpty() && s.is(item)) {
                count += s.getCount();
            }
        }
        return count;
    }

    private static int consumeFromPlayerInventory(Inventory inv, Item item, int amount) {
        int remaining = amount;
        for (int i = 0; i < inv.getContainerSize() && remaining > 0; i++) {
            ItemStack s = inv.getItem(i);
            if (!s.isEmpty() && s.is(item)) {
                int take = Math.min(remaining, s.getCount());
                s.shrink(take);
                remaining -= take;
            }
        }
        return amount - remaining;
    }

    private static ItemStack findHeldBuilder(ServerPlayer player) {
        if (player.getMainHandItem().getItem() instanceof MultiblockBuilderItem) {
            return player.getMainHandItem();
        }
        if (player.getOffhandItem().getItem() instanceof MultiblockBuilderItem) {
            return player.getOffhandItem();
        }
        return ItemStack.EMPTY;
    }
}
