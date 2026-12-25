package com.ae2toolkit.gametest;

import appeng.api.config.Settings;
import appeng.api.config.YesNo;
import appeng.api.crafting.IPatternDetails;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.ids.AEComponents;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.parts.PartHelper;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.api.util.AEColor;
import appeng.blockentity.crafting.PatternProviderBlockEntity;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import appeng.core.definitions.AEParts;
import appeng.crafting.pattern.EncodedCraftingPattern;
import appeng.parts.p2p.ItemP2PTunnelPart;
import appeng.parts.storagebus.StorageBusPart;
import appeng.util.SettingsFrom;
import appeng.api.features.GridLinkables;
import com.ae2toolkit.Ae2Toolkit;
import com.ae2toolkit.core.ae2access.Ae2CraftAccess;
import com.ae2toolkit.core.ae2access.Ae2GridAccess;
import com.ae2toolkit.core.ae2access.Ae2TickAccess;
import com.ae2toolkit.item.ModDataComponents;
import com.ae2toolkit.item.ModItems;
import com.ae2toolkit.item.MultiblockBuilderItem;
import com.ae2toolkit.module.builder.MultiblockBlueprint;
import com.ae2toolkit.module.builder.MultiblockBuilderService;
import com.ae2toolkit.module.builder.MultiblockCatalog;
import com.ae2toolkit.module.builder.RequiredBuilderRegistry;
import com.ae2toolkit.module.multiblock.MultiblockInspector;
import com.ae2toolkit.network.MachineDetailPayload;
import com.ae2toolkit.module.craft.Finding;
import com.ae2toolkit.module.craft.StuckAnalyzer;
import com.ae2toolkit.module.craft.StuckContext;
import com.ae2toolkit.module.craft.StuckReason;
import com.ae2toolkit.module.health.IoCounters;
import com.ae2toolkit.module.health.MixinHookStatus;
import com.ae2toolkit.module.health.NodeMetrics;
import com.ae2toolkit.module.health.TickCollector;
import com.ae2toolkit.module.p2p.P2PGroupSnapshot;
import com.ae2toolkit.module.p2p.P2PIssue;
import com.ae2toolkit.module.p2p.P2PScanner;
import com.ae2toolkit.module.pattern.PatternEntrySnapshot;
import com.ae2toolkit.module.pattern.PatternIndex;
import com.ae2toolkit.module.pattern.PatternValidator;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * AE2 Toolkit 核心诊断与审计能力的 NeoForge 1.21.1 自动化 GameTest 套件。
 * 使用模板 data/ae2toolkit/structure/empty_9x9.nbt（9x5x9，y=0 为石头地面，y=1..4 为空气）。
 */
@GameTestHolder(Ae2Toolkit.MOD_ID)
@PrefixGameTestTemplate(false)
public final class Ae2ToolkitGameTests {
    private static final String TEMPLATE_EMPTY_9X9 = "empty_9x9";
    private static final int DEFAULT_TIMEOUT_TICKS = 200;

    private static final BlockPos REL_ENERGY = new BlockPos(2, 1, 2);
    private static final BlockPos REL_CONTROLLER = new BlockPos(3, 1, 2);
    private static final BlockPos REL_DEVICE = new BlockPos(4, 1, 2);
    private static final BlockPos REL_TARGET = new BlockPos(5, 1, 2);

    private Ae2ToolkitGameTests() {
    }

    /**
     * 场景 1（target_full）：样板供应器面向已装满圆石的原版箱子 + 处理样板，
     * 应通过 Ae2CraftAccess.inspectPatternProvider + StuckAnalyzer 诊断出 TARGET_FULL。
     */
    @GameTest(template = TEMPLATE_EMPTY_9X9, timeoutTicks = DEFAULT_TIMEOUT_TICKS)
    public static void target_full(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos providerPos = setupBasicProviderWithChest(helper);

        // 将箱子 27 格全部填满圆石，使其无法再接收铁锭
        BlockPos chestPos = helper.absolutePos(REL_TARGET);
        ChestBlockEntity chest = requireChest(helper, chestPos);
        for (int slot = 0; slot < chest.getContainerSize(); slot++) {
            chest.setItem(slot, new ItemStack(Items.COBBLESTONE, 64));
        }

        PatternProviderBlockEntity providerBe = requirePatternProvider(helper, providerPos);
        ItemStack patternStack = encodeSimpleProcessingPattern(Items.IRON_INGOT, 1, Items.IRON_NUGGET, 9);
        providerBe.getLogic().getPatternInv().setItemDirect(0, patternStack);
        IPatternDetails details = PatternDetailsHelper.decodePattern(patternStack, level);
        helper.assertTrue(details != null, "Expected processing pattern to decode cleanly");

        helper.succeedWhen(() -> {
            IGridNode node = requireActiveNode(helper, providerBe.getMainNode().getNode());
            requireBootedGrid(helper, node);

            Optional<StuckContext.ProviderView> pvOpt =
                    Ae2CraftAccess.inspectPatternProvider(providerBe.getLogic(), details, false);
            helper.assertTrue(pvOpt.isPresent(), "Expected inspectPatternProvider to return ProviderView");

            StuckContext ctx = buildSingleProviderContext(
                    "Iron Nugget",
                    "minecraft:iron_ingot",
                    "Iron Ingot",
                    "minecraft:iron_nugget",
                    "Iron Nugget",
                    pvOpt.get(),
                    List.of()
            );
            List<Finding> findings = StuckAnalyzer.getInstance().analyze(ctx);
            helper.assertTrue(!findings.isEmpty(), "Expected StuckAnalyzer to emit at least one finding");
            helper.assertTrue(
                    findings.get(0).reason() == StuckReason.TARGET_FULL,
                    "Expected primary finding TARGET_FULL, got: " + findings.get(0).reason()
            );
        });
    }

    /**
     * 场景 2（blocking_locked）：样板供应器开启阻挡模式（BLOCKING_MODE = YES），
     * 相邻箱子中已存在样板原料铁锭，应诊断出 BLOCKING_LOCKED。
     */
    @GameTest(template = TEMPLATE_EMPTY_9X9, timeoutTicks = DEFAULT_TIMEOUT_TICKS)
    public static void blocking_locked(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos providerPos = setupBasicProviderWithChest(helper);

        PatternProviderBlockEntity providerBe = requirePatternProvider(helper, providerPos);
        providerBe.getLogic().getConfigManager().putSetting(Settings.BLOCKING_MODE, YesNo.YES);

        ItemStack patternStack = encodeSimpleProcessingPattern(Items.IRON_INGOT, 1, Items.GOLD_INGOT, 1);
        providerBe.getLogic().getPatternInv().setItemDirect(0, patternStack);
        IPatternDetails details = PatternDetailsHelper.decodePattern(patternStack, level);
        helper.assertTrue(details != null, "Expected processing pattern to decode cleanly");

        // 箱子仅放 1 个铁锭（未满，但触发阻挡模式 containsPatternInput）
        ChestBlockEntity chest = requireChest(helper, helper.absolutePos(REL_TARGET));
        chest.setItem(0, new ItemStack(Items.IRON_INGOT, 1));

        helper.succeedWhen(() -> {
            IGridNode node = requireActiveNode(helper, providerBe.getMainNode().getNode());
            requireBootedGrid(helper, node);

            Optional<StuckContext.ProviderView> pvOpt =
                    Ae2CraftAccess.inspectPatternProvider(providerBe.getLogic(), details, false);
            helper.assertTrue(pvOpt.isPresent(), "Expected inspectPatternProvider to return ProviderView");
            helper.assertTrue(pvOpt.get().blockingMode(), "Expected ProviderView.blockingMode() == true");

            StuckContext ctx = buildSingleProviderContext(
                    "Gold Ingot",
                    "minecraft:iron_ingot",
                    "Iron Ingot",
                    "minecraft:gold_ingot",
                    "Gold Ingot",
                    pvOpt.get(),
                    List.of()
            );
            List<Finding> findings = StuckAnalyzer.getInstance().analyze(ctx);
            helper.assertTrue(!findings.isEmpty(), "Expected StuckAnalyzer to emit at least one finding");
            helper.assertTrue(
                    findings.get(0).reason() == StuckReason.BLOCKING_LOCKED,
                    "Expected primary finding BLOCKING_LOCKED, got: " + findings.get(0).reason()
            );
        });
    }

    /**
     * 场景 3（no_return）：样板供应器面向空箱子（模拟原料已被机器消耗）且 CPU 等待产物超时，
     * 应诊断出 NO_RETURN。
     */
    @GameTest(template = TEMPLATE_EMPTY_9X9, timeoutTicks = DEFAULT_TIMEOUT_TICKS)
    public static void no_return(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos providerPos = setupBasicProviderWithChest(helper);

        PatternProviderBlockEntity providerBe = requirePatternProvider(helper, providerPos);
        ItemStack patternStack = encodeSimpleProcessingPattern(Items.IRON_INGOT, 1, Items.GOLD_INGOT, 1);
        providerBe.getLogic().getPatternInv().setItemDirect(0, patternStack);
        IPatternDetails details = PatternDetailsHelper.decodePattern(patternStack, level);
        helper.assertTrue(details != null, "Expected processing pattern to decode cleanly");

        // 保持箱子完全为空（模拟机器已吃料但迟迟未回流产物）
        List<StuckContext.WaitingItemView> waiting = List.of(
                new StuckContext.WaitingItemView("minecraft:gold_ingot", "Gold Ingot", 1L, 0L, true, true)
        );

        helper.succeedWhen(() -> {
            IGridNode node = requireActiveNode(helper, providerBe.getMainNode().getNode());
            requireBootedGrid(helper, node);

            Optional<StuckContext.ProviderView> pvOpt =
                    Ae2CraftAccess.inspectPatternProvider(providerBe.getLogic(), details, false);
            helper.assertTrue(pvOpt.isPresent(), "Expected inspectPatternProvider to return ProviderView");

            StuckContext ctx = buildSingleProviderContext(
                    "Gold Ingot",
                    "minecraft:iron_ingot",
                    "Iron Ingot",
                    "minecraft:gold_ingot",
                    "Gold Ingot",
                    pvOpt.get(),
                    waiting
            );
            List<Finding> findings = StuckAnalyzer.getInstance().analyze(ctx);
            helper.assertTrue(!findings.isEmpty(), "Expected StuckAnalyzer to emit at least one finding");
            helper.assertTrue(
                    findings.get(0).reason() == StuckReason.NO_RETURN,
                    "Expected primary finding NO_RETURN, got: " + findings.get(0).reason()
            );
        });
    }

    /**
     * 场景 4（storage_bus_heavy）：连接存储总线到非空原版箱子，验证 TickCollector 与 IoCounters
     * 成功采集该存储总线节点指标，且在 IO 计数启用时记录存储总线扫描计数。
     */
    @GameTest(template = TEMPLATE_EMPTY_9X9, timeoutTicks = DEFAULT_TIMEOUT_TICKS)
    public static void storage_bus_heavy(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        IoCounters.setEnabled(true);

        placeEnergyAndController(helper);
        BlockPos cablePos = helper.absolutePos(REL_DEVICE);
        BlockPos chestPos = helper.absolutePos(REL_TARGET);

        PartHelper.setPart(level, cablePos, null, null, AEParts.GLASS_CABLE.item(AEColor.TRANSPARENT));
        StorageBusPart storageBus = PartHelper.setPart(
                level, cablePos, Direction.EAST, null, AEParts.STORAGE_BUS.asItem()
        );
        helper.assertTrue(storageBus != null, "Expected StorageBusPart to be placed on cable");

        level.setBlockAndUpdate(chestPos, Blocks.CHEST.defaultBlockState());
        ChestBlockEntity chest = requireChest(helper, chestPos);
        chest.setItem(0, new ItemStack(Items.DIAMOND, 16));

        helper.succeedWhen(() -> {
            IGridNode sbNode = requireActiveNode(helper, storageBus.getGridNode());
            IGrid grid = requireBootedGrid(helper, sbNode);

            // 主动唤醒一次存储总线，确保在 GameTest 窗口内触发 tickingRequest
            grid.getTickManager().alertDevice(sbNode);

            long nowSec = System.currentTimeMillis() / 1000L;
            TickCollector.getInstance().sampleSingleNode(grid, sbNode, nowSec, Ae2TickAccess.isAe2TickMonitoringEnabled());

            NodeMetrics metrics = IoCounters.getMetricsIfPresent(sbNode);
            helper.assertTrue(metrics != null, "Expected IoCounters/TickCollector to record NodeMetrics for StorageBus");
            helper.assertTrue(
                    metrics.getLastSampledSecond() > 0L,
                    "Expected TickCollector to record a rate sample for StorageBus"
            );

            boolean ioHooksActive = IoCounters.isEnabled() && MixinHookStatus.isAnyIoHookAvailable();
            if (ioHooksActive) {
                NodeMetrics.WindowSummary summary = metrics.summarize(
                        nowSec,
                        NodeMetrics.WINDOW_SECONDS,
                        Ae2TickAccess.isAe2TickMonitoringEnabled(),
                        MixinHookStatus.isTickTimerAvailable(),
                        true
                );
                helper.assertTrue(
                        summary.scanIoTotal() > 0L,
                        "Waiting for StorageBusPartMixin to record at least one STORAGE_BUS_SCAN"
                );
            }
        });
    }

    /**
     * 场景 5（p2p_no_input）：在 ME 网络中放置一个已调谐为输出端但无对应输入端的 P2P 隧道，
     * 应由 P2PScanner 扫描并报告 P2PIssue.NO_INPUT。
     */
    @GameTest(template = TEMPLATE_EMPTY_9X9, timeoutTicks = DEFAULT_TIMEOUT_TICKS)
    public static void p2p_no_input(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        placeEnergyAndController(helper);

        BlockPos cablePos = helper.absolutePos(REL_DEVICE);
        PartHelper.setPart(level, cablePos, null, null, AEParts.GLASS_CABLE.item(AEColor.TRANSPARENT));
        ItemP2PTunnelPart outputOnlyTunnel = PartHelper.setPart(
                level, cablePos, Direction.EAST, null, AEParts.ITEM_P2P_TUNNEL.asItem()
        );
        helper.assertTrue(outputOnlyTunnel != null, "Expected ItemP2PTunnelPart to be placed");

        short testFreq = 0x4242;
        DataComponentMap freqData = DataComponentMap.builder()
                .set(AEComponents.EXPORTED_P2P_FREQUENCY, testFreq)
                .build();
        outputOnlyTunnel.importSettings(SettingsFrom.MEMORY_CARD, freqData, null);

        helper.succeedWhen(() -> {
            IGridNode node = requireActiveNode(helper, outputOnlyTunnel.getGridNode());
            IGrid grid = requireBootedGrid(helper, node);

            List<P2PGroupSnapshot> groups = P2PScanner.getInstance().scanGrid(grid, level.getServer());
            P2PGroupSnapshot matched = null;
            for (P2PGroupSnapshot group : groups) {
                if (group.frequency() == testFreq) {
                    matched = group;
                    break;
                }
            }
            helper.assertTrue(matched != null, "Expected P2PScanner to find group for frequency 0x4242");
            helper.assertTrue(matched.input() == null, "Expected orphan output group to have null input");
            helper.assertTrue(!matched.outputs().isEmpty(), "Expected orphan output group to contain the output tunnel");
            helper.assertTrue(
                    matched.issues().contains(P2PIssue.NO_INPUT),
                    "Expected P2PIssue.NO_INPUT in group issues, got: " + matched.issues()
            );
        });
    }

    /**
     * 场景 6（pattern_invalid）：样板供应器内放入引用不存在配方（ae2toolkit:deleted_recipe）的合成样板，
     * 应由 PatternIndex.forceRefresh 检出失效样板并归因为 PatternValidator.CODE_RECIPE_NOT_FOUND。
     */
    @GameTest(template = TEMPLATE_EMPTY_9X9, timeoutTicks = DEFAULT_TIMEOUT_TICKS)
    public static void pattern_invalid(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        placeEnergyAndController(helper);

        BlockPos providerPos = helper.absolutePos(REL_DEVICE);
        level.setBlockAndUpdate(providerPos, AEBlocks.PATTERN_PROVIDER.block().defaultBlockState());
        PatternProviderBlockEntity providerBe = requirePatternProvider(helper, providerPos);

        // 构造引用不存在配方 ae2toolkit:deleted_recipe 的编码合成样板
        ItemStack invalidPattern = AEItems.CRAFTING_PATTERN.stack();
        List<ItemStack> craftingInputs = new ArrayList<>(9);
        for (int i = 0; i < 9; i++) {
            craftingInputs.add(i == 0 ? new ItemStack(Items.OAK_PLANKS, 1) : ItemStack.EMPTY);
        }
        invalidPattern.set(
                AEComponents.ENCODED_CRAFTING_PATTERN,
                new EncodedCraftingPattern(
                        craftingInputs,
                        new ItemStack(Items.STICK, 4),
                        ResourceLocation.fromNamespaceAndPath(Ae2Toolkit.MOD_ID, "deleted_recipe"),
                        false,
                        false
                )
        );
        providerBe.getLogic().getPatternInv().setItemDirect(0, invalidPattern);

        helper.succeedWhen(() -> {
            IGridNode node = requireActiveNode(helper, providerBe.getMainNode().getNode());
            IGrid grid = requireBootedGrid(helper, node);

            PatternIndex.GridPatternSnapshot snapshot = PatternIndex.getInstance().forceRefresh(1, grid);
            PatternEntrySnapshot matchedInvalid = null;
            for (PatternEntrySnapshot entry : snapshot.entries()) {
                if (!entry.valid() && PatternValidator.CODE_RECIPE_NOT_FOUND.equals(entry.invalidReasonCode())) {
                    matchedInvalid = entry;
                    break;
                }
            }
            helper.assertTrue(
                    matchedInvalid != null,
                    "Expected PatternIndex to detect invalid pattern with reason " + PatternValidator.CODE_RECIPE_NOT_FOUND
                            + ", entries=" + snapshot.entries().size()
            );
        });
    }

    /**
     * 场景 7（multiblock_builder_e2e）：玩家视角端到端校验多方块构筑器：
     * - 校验物品注册、AE2 无线链接处理器（GridLinkables）与合成配方加载；
     * - 校验 MultiblockCatalog 在真实 ServerLevel 中自动扫描出中文分类多方块；
     * - 校验蓝图四向旋转、表面剔除、构筑前/构筑后/通电三态 BlockState 变换无异常。
     */
    @GameTest(template = TEMPLATE_EMPTY_9X9, timeoutTicks = DEFAULT_TIMEOUT_TICKS)
    public static void multiblock_builder_e2e(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();

        // 1. 校验物品、AE2 无线访问点链接注册与双向组件同步、合成配方加载
        var linkHandler = GridLinkables.get(ModItems.MULTIBLOCK_BUILDER.get());
        helper.assertTrue(linkHandler != null, "Expected MultiblockBuilderItem to be registered with AE2 GridLinkables");
        ItemStack builderStack = ModItems.MULTIBLOCK_BUILDER.get().getDefaultInstance();
        helper.assertTrue(linkHandler.canLink(builderStack), "Expected canLink(builderStack) == true");
        var testGlobalPos = net.minecraft.core.GlobalPos.of(level.dimension(), helper.absolutePos(REL_CONTROLLER));
        linkHandler.link(builderStack, testGlobalPos);
        helper.assertTrue(testGlobalPos.equals(MultiblockBuilderItem.getLinkedPos(builderStack)),
                "Expected getLinkedPos to return linked WAP/ME pos");
        helper.assertTrue(testGlobalPos.equals(builderStack.get(AEComponents.WIRELESS_LINK_TARGET)),
                "Expected AEComponents.WIRELESS_LINK_TARGET to be synced for WAP/wireless addons");
        linkHandler.unlink(builderStack);
        helper.assertTrue(MultiblockBuilderItem.getLinkedPos(builderStack) == null, "Expected unlink to clear linked pos");

        // 1.5 校验搭建器工具库 DataComponent 存取 + 严格仅允许无线访问点链接 AE 网络
        builderStack.set(
                ModDataComponents.STORED_BUILDERS.get(),
                net.minecraft.world.item.component.ItemContainerContents.fromItems(List.of(new ItemStack(Items.IRON_PICKAXE)))
        );
        helper.assertTrue(RequiredBuilderRegistry.countVaultItems(builderStack) == 1,
                "Expected Builder Vault to persist 1 stored tool");

        // 放置普通 ME 控制器与 ME 无线访问点，校验非无线访问点禁止调用 AE 网络，仅活跃无线访问点放行
        placeEnergyAndController(helper);
        BlockPos wapPos = helper.absolutePos(REL_DEVICE);
        level.setBlockAndUpdate(wapPos, AEBlocks.WIRELESS_ACCESS_POINT.block().defaultBlockState());
        helper.assertTrue(
                level.getBlockEntity(helper.absolutePos(REL_CONTROLLER)) != null
                        && !(level.getBlockEntity(helper.absolutePos(REL_CONTROLLER)) instanceof appeng.api.implementations.blockentities.IWirelessAccessPoint),
                "Controller must not be treated as a Wireless Access Point"
        );
        helper.assertTrue(
                level.getBlockEntity(wapPos) instanceof appeng.api.implementations.blockentities.IWirelessAccessPoint,
                "Expected WirelessAccessPointBlockEntity at wapPos"
        );

        helper.assertTrue(
                level.getRecipeManager().byKey(ResourceLocation.fromNamespaceAndPath(Ae2Toolkit.MOD_ID, "multiblock_builder")).isPresent(),
                "Expected ae2toolkit:multiblock_builder crafting recipe to load cleanly"
        );
        helper.assertTrue(
                level.getRecipeManager().byKey(ResourceLocation.fromNamespaceAndPath(Ae2Toolkit.MOD_ID, "diagnostic_tool")).isPresent(),
                "Expected ae2toolkit:diagnostic_tool crafting recipe to load cleanly"
        );

        // 2. 校验多方块目录发现、中文模组名、可自定义 AE2 合成 CPU 折叠模板动态生成
        MultiblockCatalog.invalidate();
        List<MultiblockBlueprint> all = MultiblockCatalog.getAll(level, level.getServer().getResourceManager());
        helper.assertTrue(!all.isEmpty(), "Expected MultiblockCatalog to discover at least AE2 builtin multiblocks");

        MultiblockBlueprint ae2Controller = null;
        MultiblockBlueprint ae2Cpu = null;
        for (MultiblockBlueprint bp : all) {
            if ("ae2".equals(bp.modId())) {
                helper.assertTrue("应用能源2".equals(bp.modName()), "Expected Chinese mod name for ae2, got: " + bp.modName());
                if (bp.id().getPath().contains("controller")) ae2Controller = bp;
                if ("crafting_cpu".equals(bp.id().getPath())) ae2Cpu = bp;
            }
        }
        helper.assertTrue(ae2Controller != null, "Expected AE2 controller blueprint in catalog");
        helper.assertTrue(ae2Cpu != null && ae2Cpu.isConfigurable(), "Expected folded configurable AE2 crafting_cpu blueprint");

        // 动态定制 4x2x3 AE2 合成 CPU（含不同存储等级 + 并行 + 监控）
        MultiblockBlueprint customCpu = MultiblockCatalog.resolve(
                ae2Cpu.id(),
                java.util.Map.of("sx", 4, "sy", 2, "sz", 3, "storage", 2, "co_count", 10, "monitor", 1),
                level, level.getServer().getResourceManager()
        );
        helper.assertTrue(customCpu != null && customCpu.totalBlocks() == 24
                        && customCpu.sizeX() == 4 && customCpu.sizeY() == 2 && customCpu.sizeZ() == 3,
                "Expected customized AE2 CPU 4x2x3 = 24 blocks");

        // 3. 校验四向旋转、表面剔除、构筑前/构筑后/通电状态变换及放置前未成型状态清洗
        for (net.minecraft.world.level.block.Rotation rot : net.minecraft.world.level.block.Rotation.values()) {
            List<MultiblockBlueprint.BlockEntry> rotated = ae2Controller.rotatedBlocks(rot);
            helper.assertTrue(rotated.size() == ae2Controller.totalBlocks(), "Rotation changed block count");
            List<MultiblockBlueprint.BlockEntry> surface = ae2Controller.rotatedSurfaceBlocks(rot);
            helper.assertTrue(!surface.isEmpty() && surface.size() <= rotated.size(), "Invalid rotated surface blocks");
        }

        net.minecraft.world.level.block.state.BlockState rawCtrl = AEBlocks.CONTROLLER.block().defaultBlockState();
        net.minecraft.world.level.block.state.BlockState beforeSt =
                MultiblockBlueprint.transformStateForPreview(rawCtrl, MultiblockBlueprint.PreviewMode.BEFORE_BUILD);
        net.minecraft.world.level.block.state.BlockState afterSt =
                MultiblockBlueprint.transformStateForPreview(rawCtrl, MultiblockBlueprint.PreviewMode.AFTER_BUILD);
        net.minecraft.world.level.block.state.BlockState poweredSt =
                MultiblockBlueprint.transformStateForPreview(rawCtrl, MultiblockBlueprint.PreviewMode.POWERED);
        helper.assertTrue(beforeSt != null && afterSt != null && poweredSt != null, "Preview state transforms must not be null");
        helper.assertTrue(
                !poweredSt.equals(beforeSt) || poweredSt.getProperties().isEmpty(),
                "Expected AE2 Controller powered preview state to switch to online/powered visual state"
        );
        // 校验放置前清洗：将已成型/已激活状态还原为未成型原始态
        net.minecraft.world.level.block.state.BlockState formedCpuPart =
                MultiblockBlueprint.transformStateForPreview(AEBlocks.CRAFTING_STORAGE_64K.block().defaultBlockState(),
                        MultiblockBlueprint.PreviewMode.POWERED);
        net.minecraft.world.level.block.state.BlockState sanitized =
                MultiblockBuilderService.sanitizeStateForPlacement(formedCpuPart);
        helper.assertTrue(sanitized.equals(AEBlocks.CRAFTING_STORAGE_64K.block().defaultBlockState()),
                "Expected sanitizeStateForPlacement to reset formed/powered flags before placing");

        // 4. 校验楼梯/半砖/梯子/AE2 方向方块（未重写 Block.rotate 的 AEBaseEntityBlock）在四向旋转与结构比对下的精确性
        net.minecraft.world.level.block.state.BlockState stairState = net.minecraft.world.level.block.Blocks.POLISHED_DEEPSLATE_STAIRS
                .defaultBlockState()
                .setValue(net.minecraft.world.level.block.StairBlock.FACING, net.minecraft.core.Direction.SOUTH)
                .setValue(net.minecraft.world.level.block.StairBlock.HALF, net.minecraft.world.level.block.state.properties.Half.TOP)
                .setValue(net.minecraft.world.level.block.StairBlock.SHAPE, net.minecraft.world.level.block.state.properties.StairsShape.OUTER_LEFT);
        net.minecraft.world.level.block.state.BlockState rotStair90 =
                MultiblockBlueprint.rotateBlockState(stairState, net.minecraft.world.level.block.Rotation.CLOCKWISE_90);
        helper.assertTrue(rotStair90.getValue(net.minecraft.world.level.block.StairBlock.FACING) == net.minecraft.core.Direction.WEST
                        && rotStair90.getValue(net.minecraft.world.level.block.StairBlock.HALF) == net.minecraft.world.level.block.state.properties.Half.TOP
                        && rotStair90.getValue(net.minecraft.world.level.block.StairBlock.SHAPE) == net.minecraft.world.level.block.state.properties.StairsShape.OUTER_LEFT,
                "Expected stair facing/half/shape to rotate cleanly");
        helper.assertFalse(MultiblockBlueprint.matchesStructuralState(
                net.minecraft.world.level.block.Blocks.POLISHED_DEEPSLATE_STAIRS.defaultBlockState(), stairState),
                "Default stair state must not match top/south/outer_left stair state");

        net.minecraft.world.level.block.state.BlockState topSlab = net.minecraft.world.level.block.Blocks.SMOOTH_STONE_SLAB
                .defaultBlockState()
                .setValue(net.minecraft.world.level.block.SlabBlock.TYPE, net.minecraft.world.level.block.state.properties.SlabType.TOP);
        helper.assertFalse(MultiblockBlueprint.matchesStructuralState(
                net.minecraft.world.level.block.Blocks.SMOOTH_STONE_SLAB.defaultBlockState(), topSlab),
                "Bottom slab must not match top slab");

        // AE2 CraftingMonitorBlock 继承 AEBaseEntityBlock（未重写 Block.rotate），验证属性旋转兜底生效！
        net.minecraft.world.level.block.state.BlockState monitorNorth =
                MultiblockBlueprint.withFacing(AEBlocks.CRAFTING_MONITOR.block().defaultBlockState(), net.minecraft.core.Direction.NORTH);
        net.minecraft.world.level.block.state.BlockState monitorEast =
                MultiblockBlueprint.rotateBlockState(monitorNorth, net.minecraft.world.level.block.Rotation.CLOCKWISE_90);
        net.minecraft.world.level.block.state.BlockState monitorSouth =
                MultiblockBlueprint.rotateBlockState(monitorNorth, net.minecraft.world.level.block.Rotation.CLOCKWISE_180);
        helper.assertTrue(MultiblockBlueprint.matchesStructuralState(
                monitorEast, MultiblockBlueprint.withFacing(AEBlocks.CRAFTING_MONITOR.block().defaultBlockState(), net.minecraft.core.Direction.EAST)),
                "Expected AE2 CraftingMonitor facing to rotate NORTH -> EAST");
        helper.assertTrue(MultiblockBlueprint.matchesStructuralState(
                monitorSouth, MultiblockBlueprint.withFacing(AEBlocks.CRAFTING_MONITOR.block().defaultBlockState(), net.minecraft.core.Direction.SOUTH)),
                "Expected AE2 CraftingMonitor facing to rotate NORTH -> SOUTH");
        // 运行态 formed/powered 不应破坏结构一致判定
        helper.assertTrue(MultiblockBlueprint.matchesStructuralState(
                formedCpuPart, AEBlocks.CRAFTING_STORAGE_64K.block().defaultBlockState()),
                "Runtime formed/powered flags must not break structural state match");

        // 5. 校验 JSON 属性解析（同时支持 [prop=val] 与 properties/states JSON 对象）
        net.minecraft.world.level.block.state.BlockState parsedBracket =
                com.ae2toolkit.module.builder.PackMultiblockDiscovery.parseBlockStateWithProperties(
                        "minecraft:polished_deepslate_stairs[facing=south,half=top,shape=outer_left]");
        helper.assertTrue(parsedBracket != null && MultiblockBlueprint.matchesStructuralState(parsedBracket, stairState),
                "Expected bracketed stair properties to parse accurately");
        com.google.gson.JsonObject stairObj = com.google.gson.JsonParser.parseString(
                "{\"block\":\"minecraft:polished_deepslate_stairs\",\"state\":{\"facing\":\"south\",\"half\":\"top\",\"shape\":\"outer_left\"}}"
        ).getAsJsonObject();
        net.minecraft.world.level.block.state.BlockState parsedObj =
                com.ae2toolkit.module.builder.PackMultiblockDiscovery.parseFlexibleBlockSpec(stairObj, new java.util.ArrayList<>());
        helper.assertTrue(parsedObj != null && MultiblockBlueprint.matchesStructuralState(parsedObj, stairState),
                "Expected JSON state-object stair properties to parse accurately");

        // 6. 校验使用 UPDATE_CLIENTS | UPDATE_KNOWN_SHAPE 放置精确楼梯与北向梯子不会丢状态或脱落
        BlockPos exactBase = helper.absolutePos(new BlockPos(2, 1, 2));
        int exactFlags = net.minecraft.world.level.block.Block.UPDATE_CLIENTS | net.minecraft.world.level.block.Block.UPDATE_KNOWN_SHAPE;
        level.setBlock(exactBase.offset(0, 0, 1), net.minecraft.world.level.block.Blocks.SMOOTH_STONE.defaultBlockState(), exactFlags);
        level.setBlock(exactBase.offset(0, 0, 0), net.minecraft.world.level.block.Blocks.LADDER.defaultBlockState()
                .setValue(net.minecraft.world.level.block.LadderBlock.FACING, net.minecraft.core.Direction.NORTH), exactFlags);
        level.setBlock(exactBase.offset(1, 0, 0), stairState, exactFlags);
        level.setBlock(exactBase.offset(2, 0, 0), topSlab, exactFlags);
        helper.assertTrue(level.getBlockState(exactBase.offset(0, 0, 0)).is(net.minecraft.world.level.block.Blocks.LADDER)
                        && level.getBlockState(exactBase.offset(0, 0, 0)).getValue(net.minecraft.world.level.block.LadderBlock.FACING) == net.minecraft.core.Direction.NORTH,
                "Expected north-facing ladder to survive placement on south wall");
        helper.assertTrue(MultiblockBlueprint.matchesStructuralState(level.getBlockState(exactBase.offset(1, 0, 0)), stairState),
                "Expected placed stair to keep exact facing/half/shape");
        helper.assertTrue(MultiblockBlueprint.matchesStructuralState(level.getBlockState(exactBase.offset(2, 0, 0)), topSlab),
                "Expected placed top slab to keep TOP type");

        helper.succeed();
    }

    /**
     * 场景 8（multiblock_cpu_nbt_folded）：在真实世界中搭建一座混合规格的 2×2×2 AE2 合成 CPU
     * （1k + 64k 合成存储 + 并行处理单元 + 合成监控器），验证 MultiblockInspector 能读取全部 NBT
     * 并自动按方块类型折叠汇总，不刷屏展示。
     */
    @GameTest(template = TEMPLATE_EMPTY_9X9, timeoutTicks = DEFAULT_TIMEOUT_TICKS)
    public static void multiblock_cpu_nbt_folded(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        placeEnergyAndController(helper);

        // 搭建紧贴控制器的 2×2×2 混合规格合成 CPU（共 8 块）
        BlockPos base = helper.absolutePos(new BlockPos(3, 1, 3));
        level.setBlockAndUpdate(base.offset(0, 0, 0), AEBlocks.CRAFTING_STORAGE_1K.block().defaultBlockState());
        level.setBlockAndUpdate(base.offset(1, 0, 0), AEBlocks.CRAFTING_STORAGE_64K.block().defaultBlockState());
        level.setBlockAndUpdate(base.offset(0, 0, 1), AEBlocks.CRAFTING_STORAGE_64K.block().defaultBlockState());
        level.setBlockAndUpdate(base.offset(1, 0, 1), AEBlocks.CRAFTING_STORAGE_64K.block().defaultBlockState());
        level.setBlockAndUpdate(base.offset(0, 1, 0), AEBlocks.CRAFTING_ACCELERATOR.block().defaultBlockState());
        level.setBlockAndUpdate(base.offset(1, 1, 0), AEBlocks.CRAFTING_ACCELERATOR.block().defaultBlockState());
        level.setBlockAndUpdate(base.offset(0, 1, 1), AEBlocks.CRAFTING_ACCELERATOR.block().defaultBlockState());
        level.setBlockAndUpdate(base.offset(1, 1, 1), AEBlocks.CRAFTING_MONITOR.block().defaultBlockState());

        helper.succeedWhen(() -> {
            var be = level.getBlockEntity(base);
            helper.assertTrue(be != null, "Expected CraftingBlockEntity");
            long nowSec = System.currentTimeMillis() / 1000L;
            var mbOpt = MultiblockInspector.inspect(be, null, nowSec);
            helper.assertTrue(mbOpt.isPresent() && mbOpt.get().formed(), "Waiting for 2x2x2 AE2 Crafting CPU to form");

            List<MachineDetailPayload.DetailSection> sections =
                    MultiblockInspector.buildNbtSections(level, base, be, mbOpt.get());
            helper.assertTrue(sections.size() >= 2, "Expected composition + full NBT sections, got " + sections.size());
            helper.assertTrue("多方块方块组成".equals(sections.get(0).title()),
                    "Expected first section to be folded multiblock composition");
            // 4 种不同方块（1k/64k/并行/监控）应被折叠成 4 行而不是 8 行！
            helper.assertTrue(sections.get(0).lines().size() == 4,
                    "Expected 8 blocks to fold into 4 distinct types, got: " + sections.get(0).lines().size());
            boolean hasCurrentNbt = sections.stream().anyMatch(s -> s.title().contains("当前方块 NBT") && !s.lines().isEmpty());
            helper.assertTrue(hasCurrentNbt, "Expected full BlockEntity NBT section");
        });
    }

    /**
     * 场景 9（open_api_end_to_end）：验证 AE2 Toolkit 开放 Java & JSON 扩展接口：
     * - 可配置参数多方块注册与动态 resolve；
     * - JSON 蓝图 requiredItem / previewAfter / previewPowered 解析；
     * - 3D 预览状态变换器与必需工具规则调度。
     */
    @GameTest(template = TEMPLATE_EMPTY_9X9, timeoutTicks = DEFAULT_TIMEOUT_TICKS)
    public static void open_api_end_to_end(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        var rm = level.getServer().getResourceManager();
        com.ae2toolkit.api.Ae2ToolkitApi.clearAllForTesting();
        try {
            // 1. 注册可配置多方块并校验参数解析与只读目录查询
            ResourceLocation paramId = ResourceLocation.fromNamespaceAndPath("ae2toolkit", "gametest_param_tower");
            var schema = List.of(com.ae2toolkit.module.builder.BlueprintConfig.ParamDef.intRange("height", "Height", 2, 1, 5, 1));
            com.ae2toolkit.api.Ae2ToolkitApi.registerConfigurableMultiblock(paramId, schema, cfg -> {
                int h = cfg.getOrDefault("height", 2);
                List<MultiblockBlueprint.BlockEntry> entries = new ArrayList<>();
                for (int y = 0; y < h; y++) {
                    entries.add(new MultiblockBlueprint.BlockEntry(new BlockPos(0, y, 0), Blocks.IRON_BLOCK.defaultBlockState()));
                }
                return new MultiblockBlueprint(
                        paramId, "ae2toolkit", "AE2 Toolkit", "Test Tower",
                        new ItemStack(Items.IRON_BLOCK), "", entries, schema, cfg
                );
            });
            var defBp = com.ae2toolkit.api.Ae2ToolkitApi.findBlueprint(paramId, level, rm);
            helper.assertTrue(defBp.isPresent() && defBp.get().totalBlocks() == 2, "Expected default height=2 tower");
            var tallBp = com.ae2toolkit.api.Ae2ToolkitApi.resolveBlueprint(paramId, java.util.Map.of("height", 4), null, null, level, rm);
            helper.assertTrue(tallBp.isPresent() && tallBp.get().totalBlocks() == 4, "Expected custom height=4 tower");

            // 2. 验证 JSON 蓝图 requiredItem / previewAfter / previewPowered
            String json = """
                    {
                      "id": "ae2toolkit:gametest_json_forge",
                      "modId": "ae2toolkit",
                      "name": "JSON Forge",
                      "requiredItem": {"item": "minecraft:stick", "vaultOnly": false},
                      "previewAfter": {"minecraft:iron_block": "minecraft:gold_block"},
                      "previewPowered": {"minecraft:iron_block": "minecraft:diamond_block"},
                      "keys": {"I": "minecraft:iron_block"},
                      "layers": [["I"]]
                    }
                    """;
            var parsed = com.ae2toolkit.module.builder.PackMultiblockDiscovery.parseAe2ToolkitJsonBlueprint(
                    ResourceLocation.fromNamespaceAndPath("ae2toolkit", "ae2toolkit/multiblocks/gametest_json_forge.json"),
                    com.google.gson.JsonParser.parseString(json).getAsJsonObject()
            );
            helper.assertTrue(parsed != null && parsed.totalBlocks() == 1, "Expected JSON blueprint to parse");
            var req = RequiredBuilderRegistry.requirementFor(parsed);
            helper.assertTrue(req != null && req.requiredItemId().equals(ResourceLocation.fromNamespaceAndPath("minecraft", "stick")),
                    "Expected JSON requiredItem to register in RequiredBuilderRegistry");
            var afterState = MultiblockBlueprint.transformStateForPreview(
                    Blocks.IRON_BLOCK.defaultBlockState(), MultiblockBlueprint.PreviewMode.AFTER_BUILD);
            var poweredState = MultiblockBlueprint.transformStateForPreview(
                    Blocks.IRON_BLOCK.defaultBlockState(), MultiblockBlueprint.PreviewMode.POWERED);
            helper.assertTrue(afterState.is(Blocks.GOLD_BLOCK), "Expected previewAfter override to gold_block");
            helper.assertTrue(poweredState.is(Blocks.DIAMOND_BLOCK), "Expected previewPowered override to diamond_block");

            // 3. 验证自定义 PreviewStateTransformer 优先级
            com.ae2toolkit.api.Ae2ToolkitApi.registerBlockStatePreviewTransformer((cur, mode) ->
                    (mode == MultiblockBlueprint.PreviewMode.POWERED && cur.is(Blocks.DIAMOND_BLOCK))
                            ? Blocks.EMERALD_BLOCK.defaultBlockState()
                            : cur);
            var customPowered = MultiblockBlueprint.transformStateForPreview(
                    Blocks.IRON_BLOCK.defaultBlockState(), MultiblockBlueprint.PreviewMode.POWERED);
            helper.assertTrue(customPowered.is(Blocks.EMERALD_BLOCK), "Expected custom PreviewStateTransformer to apply");

            helper.succeed();
        } finally {
            com.ae2toolkit.api.Ae2ToolkitApi.clearAllForTesting();
        }
    }

    // ---- 公共辅助方法 ----

    private static void placeEnergyAndController(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        level.setBlockAndUpdate(
                helper.absolutePos(REL_ENERGY),
                AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState()
        );
        level.setBlockAndUpdate(
                helper.absolutePos(REL_CONTROLLER),
                AEBlocks.CONTROLLER.block().defaultBlockState()
        );
    }

    private static BlockPos setupBasicProviderWithChest(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        placeEnergyAndController(helper);
        BlockPos providerPos = helper.absolutePos(REL_DEVICE);
        BlockPos chestPos = helper.absolutePos(REL_TARGET);
        level.setBlockAndUpdate(providerPos, AEBlocks.PATTERN_PROVIDER.block().defaultBlockState());
        level.setBlockAndUpdate(chestPos, Blocks.CHEST.defaultBlockState());
        return providerPos;
    }

    private static PatternProviderBlockEntity requirePatternProvider(GameTestHelper helper, BlockPos pos) {
        if (helper.getLevel().getBlockEntity(pos) instanceof PatternProviderBlockEntity be) {
            return be;
        }
        helper.fail("Expected PatternProviderBlockEntity at " + pos.toShortString());
        throw new IllegalStateException("Unreachable");
    }

    private static ChestBlockEntity requireChest(GameTestHelper helper, BlockPos pos) {
        if (helper.getLevel().getBlockEntity(pos) instanceof ChestBlockEntity chest) {
            return chest;
        }
        helper.fail("Expected ChestBlockEntity at " + pos.toShortString());
        throw new IllegalStateException("Unreachable");
    }

    private static IGridNode requireActiveNode(GameTestHelper helper, IGridNode node) {
        helper.assertTrue(node != null, "Waiting for AE2 IGridNode creation");
        helper.assertTrue(node.isActive(), "Waiting for AE2 IGridNode to become active");
        return node;
    }

    private static IGrid requireBootedGrid(GameTestHelper helper, IGridNode node) {
        IGrid grid = Ae2GridAccess.getGridSafely(node);
        helper.assertTrue(grid != null && !grid.isEmpty(), "Waiting for non-empty AE2 IGrid");
        helper.assertTrue(
                !grid.getPathingService().isNetworkBooting(),
                "Waiting for AE2 grid pathing service to finish booting"
        );
        return grid;
    }

    private static ItemStack encodeSimpleProcessingPattern(
            net.minecraft.world.item.Item inputItem,
            long inputAmount,
            net.minecraft.world.item.Item outputItem,
            long outputAmount
    ) {
        return PatternDetailsHelper.encodeProcessingPattern(
                List.of(new GenericStack(AEItemKey.of(inputItem), inputAmount)),
                List.of(new GenericStack(AEItemKey.of(outputItem), outputAmount))
        );
    }

    private static StuckContext buildSingleProviderContext(
            String outputLabel,
            String inputKeyId,
            String inputDisplayName,
            String outputKeyId,
            String outputDisplayName,
            StuckContext.ProviderView providerView,
            List<StuckContext.WaitingItemView> waitingItems
    ) {
        StuckContext.PendingPatternView pending = new StuckContext.PendingPatternView(
                outputLabel,
                List.of(new StuckContext.StackView(inputKeyId, inputDisplayName, 1L)),
                List.of(new StuckContext.StackView(outputKeyId, outputDisplayName, 1L)),
                1L,
                true,
                null,
                true,
                List.of(providerView)
        );
        return new StuckContext(
                1,
                "gametest-cpu",
                "GameTest CPU",
                outputLabel,
                1L,
                0L,
                1L,
                60,
                30,
                false,
                false,
                false,
                "",
                List.of(pending),
                waitingItems,
                "gametest"
        );
    }
}
