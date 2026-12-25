package com.ae2toolkit.api;

import com.ae2toolkit.module.builder.BlueprintConfig;
import com.ae2toolkit.module.builder.MultiblockBlueprint;
import com.ae2toolkit.module.builder.MultiblockCatalog;
import com.ae2toolkit.module.builder.RequiredBuilderRegistry;
import com.ae2toolkit.module.craft.StuckAnalyzer;
import com.ae2toolkit.module.craft.StuckRule;
import com.ae2toolkit.module.health.BlockEntityProfiler;
import com.ae2toolkit.module.health.NodeMetrics;
import com.ae2toolkit.module.multiblock.MultiblockInspector;
import com.ae2toolkit.network.MachineDetailPayload;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import org.jetbrains.annotations.Nullable;

/**
 * AE2 Toolkit 官方开放扩展接口（面向第三方模组、整合包附属与 KubeJS 脚本）。
 *
 * <p>Official open extension API for AE2 Toolkit ({@code ae2toolkit}), enabling third-party mods,
 * modpacks, and KubeJS / datapacks to integrate seamlessly with:</p>
 * <ul>
 *   <li>ME Multiblock Builder (static &amp; parametric configurable blueprints, replacement whitelists,
 *       3D preview state transformers, required tools, pre-build validation, wireless AE auto-connect,
 *       post-build hooks, dismantle hooks, and read-only catalog queries)</li>
 *   <li>ME Diagnostic Tool &amp; Jade integration (custom multiblock inspectors, machine detail contributors,
 *       custom crafting stuck analysis rules, and read-only timing / multiblock query helpers)</li>
 * </ul>
 *
 * <p>All registration methods are thread-safe and may be called during {@code FMLCommonSetupEvent} or at runtime.
 * Full bilingual documentation (Chinese &amp; English) is provided in {@code docs/INTEGRATION_API.md}.</p>
 */
public final class Ae2ToolkitApi {
    private static final List<MultiblockBlueprintProvider> BLUEPRINT_PROVIDERS = new CopyOnWriteArrayList<>();
    private static final Map<ResourceLocation, ConfigurableBlueprintRegistration> CONFIGURABLE_BLUEPRINTS = new ConcurrentHashMap<>();
    private static final List<BlockReplacementProvider> REPLACEMENT_PROVIDERS = new CopyOnWriteArrayList<>();
    private static final List<PreviewStateTransformer> PREVIEW_TRANSFORMERS = new CopyOnWriteArrayList<>();
    private static final List<PreBuildValidator> PRE_BUILD_VALIDATORS = new CopyOnWriteArrayList<>();
    private static final List<RequiredToolRule> REQUIRED_TOOL_RULES = new CopyOnWriteArrayList<>();
    private static final List<WirelessAutoConnectHandler> WIRELESS_CONNECT_HANDLERS = new CopyOnWriteArrayList<>();
    private static final List<PostBuildHook> POST_BUILD_HOOKS = new CopyOnWriteArrayList<>();
    private static final List<DismantleHook> DISMANTLE_HOOKS = new CopyOnWriteArrayList<>();
    private static final List<MultiblockDiagnosticProvider> DIAGNOSTIC_PROVIDERS = new CopyOnWriteArrayList<>();
    private static final List<MachineDetailContributor> DETAIL_CONTRIBUTORS = new CopyOnWriteArrayList<>();

    // Dynamic JSON-backed registrations cleared on catalog reload (/reload)
    private static final Map<ResourceLocation, RequiredItemSpec> DYNAMIC_REQUIRED_ITEMS = new ConcurrentHashMap<>();
    private static final Map<ResourceLocation, BlockState> DYNAMIC_PREVIEW_AFTER = new ConcurrentHashMap<>();
    private static final Map<ResourceLocation, BlockState> DYNAMIC_PREVIEW_POWERED = new ConcurrentHashMap<>();

    // Static API preview block overrides (persisted across catalog reloads)
    private static final Map<ResourceLocation, BlockState> STATIC_PREVIEW_AFTER = new ConcurrentHashMap<>();
    private static final Map<ResourceLocation, BlockState> STATIC_PREVIEW_POWERED = new ConcurrentHashMap<>();

    private Ae2ToolkitApi() {
    }

    // =========================================================================
    // 1. Multiblock Builder — Blueprint & Configurable Registration
    // =========================================================================

    /**
     * 注册自定义多方块蓝图提供器（将在构筑器扫描/重建蓝图目录时被调用）。
     * Register a dynamic multiblock blueprint provider invoked whenever the catalog rebuilds.
     */
    public static void registerMultiblockProvider(MultiblockBlueprintProvider provider) {
        if (provider != null && !BLUEPRINT_PROVIDERS.contains(provider)) {
            BLUEPRINT_PROVIDERS.add(provider);
            MultiblockCatalog.invalidate();
        }
    }

    /**
     * 便捷注册单个通过 {@link MultiblockDefinition} 构建的自定义多方块结构，
     * 自动同步其合法替换组、必需工具需求与 3D 预览外观映射。
     * Register a single static multiblock created via {@link MultiblockDefinition}, automatically wiring
     * replacement groups, optional required tool rules, and preview state overrides.
     */
    public static void registerMultiblock(MultiblockDefinition definition) {
        if (definition == null) {
            return;
        }
        registerMultiblockProvider((level, sink) -> {
            MultiblockBlueprint bp = definition.toBlueprint();
            if (bp != null) {
                sink.accept(bp);
            }
        });
        if (!definition.replacementGroups().isEmpty()) {
            ResourceLocation targetId = definition.id();
            List<List<Block>> groups = definition.replacementGroups();
            registerReplacementPaletteProvider((bp, currentBlock) ->
                    targetId.equals(bp.id()) ? groups : List.of());
        }
        if (definition.requiredItemId() != null) {
            registerRequiredItem(definition.id(), definition.requiredItemId(), definition.requiredItemVaultOnly());
        }
        for (Map.Entry<ResourceLocation, BlockState> e : definition.previewAfterOverrides().entrySet()) {
            STATIC_PREVIEW_AFTER.put(e.getKey(), e.getValue());
        }
        for (Map.Entry<ResourceLocation, BlockState> e : definition.previewPoweredOverrides().entrySet()) {
            STATIC_PREVIEW_POWERED.put(e.getKey(), e.getValue());
        }
    }

    /**
     * 注册支持交互式参数配置的多方块蓝图（将在构筑器内展示滑块/枚举/开关控件，实时重生成 3D 预览与材料清单）。
     * Register a parametric configurable multiblock blueprint with interactive UI parameters.
     */
    public static void registerConfigurableMultiblock(
            ResourceLocation id,
            List<BlueprintConfig.ParamDef> schema,
            ConfigurableBlueprintGenerator generator
    ) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(schema, "schema");
        Objects.requireNonNull(generator, "generator");
        CONFIGURABLE_BLUEPRINTS.put(id, new ConfigurableBlueprintRegistration(id, List.copyOf(schema), generator));
        MultiblockCatalog.invalidate();
    }

    /**
     * 注册自定义方块替换白名单提供器（用于在构筑器 3D 预览中右键合法替换同类方块/外壳/仓口）。
     * Register a block replacement whitelist provider for right-click block swapping in 3D preview.
     */
    public static void registerReplacementPaletteProvider(BlockReplacementProvider provider) {
        if (provider != null && !REPLACEMENT_PROVIDERS.contains(provider)) {
            REPLACEMENT_PROVIDERS.add(provider);
        }
    }

    /**
     * 注册 3D 预览方块状态变换器（用于自定义「构筑后」与「通电效果」模式下的视觉方块状态）。
     * Register a 3D preview BlockState transformer for {@code AFTER_BUILD} and {@code POWERED} preview modes.
     */
    public static void registerBlockStatePreviewTransformer(PreviewStateTransformer transformer) {
        if (transformer != null && !PREVIEW_TRANSFORMERS.contains(transformer)) {
            PREVIEW_TRANSFORMERS.add(transformer);
        }
    }

    /**
     * 注册单方块在指定预览模式下的直接状态映射（与原方块兼容的朝向等属性会自动继承）。
     * Register a direct block-to-state override for a given preview mode (compatible properties such as facing are preserved).
     */
    public static void registerPreviewBlockOverride(
            ResourceLocation sourceBlockId,
            MultiblockBlueprint.PreviewMode mode,
            BlockState targetState
    ) {
        if (sourceBlockId == null || mode == null || mode == MultiblockBlueprint.PreviewMode.BEFORE_BUILD || targetState == null || targetState.isAir()) {
            return;
        }
        if (mode == MultiblockBlueprint.PreviewMode.AFTER_BUILD) {
            STATIC_PREVIEW_AFTER.put(sourceBlockId, targetState);
        } else if (mode == MultiblockBlueprint.PreviewMode.POWERED) {
            STATIC_PREVIEW_POWERED.put(sourceBlockId, targetState);
        }
    }

    // =========================================================================
    // 2. Multiblock Builder — Build Validation, Tools, Wireless & Dismantle Hooks
    // =========================================================================

    /**
     * 注册建造前置校验器（可在扣除材料与放置方块前拦截并给出自定义提示，如权限领地/维度/进度限制）。
     * Register a pre-build validator invoked before materials are consumed or blocks are placed.
     */
    public static void registerPreBuildValidator(PreBuildValidator validator) {
        if (validator != null && !PRE_BUILD_VALIDATORS.contains(validator)) {
            PRE_BUILD_VALIDATORS.add(validator);
        }
    }

    /**
     * 注册特定多方块所需工具规则（例如要求玩家在构筑器「工具库」或背包中携带指定模组扳手/搭建器）。
     * Register a custom required-tool rule for multiblocks.
     */
    public static void registerRequiredToolRule(RequiredToolRule rule) {
        if (rule != null && !REQUIRED_TOOL_RULES.contains(rule)) {
            REQUIRED_TOOL_RULES.add(rule);
        }
    }

    /**
     * 便捷方法：为指定蓝图 ID 声明建造所需工具物品。
     * Convenience helper to declare a required tool item for a specific blueprint ID.
     */
    public static void registerRequiredItem(ResourceLocation blueprintId, ResourceLocation itemId, boolean vaultOnly) {
        if (blueprintId == null || itemId == null) {
            return;
        }
        registerRequiredToolRule(bp -> {
            if (!blueprintId.equals(bp.id())) {
                return Optional.empty();
            }
            return resolveRequirement(itemId, vaultOnly);
        });
    }

    /**
     * 注册无线 AE 自动连网处理器（在多方块建造完成后自动尝试绑定无线连接器/频段卡/权柄等）。
     * Register a custom wireless AE auto-connect handler invoked after multiblock placement.
     */
    public static void registerWirelessAutoConnectHandler(WirelessAutoConnectHandler handler) {
        if (handler != null && !WIRELESS_CONNECT_HANDLERS.contains(handler)) {
            WIRELESS_CONNECT_HANDLERS.add(handler);
        }
    }

    /**
     * 注册多方块放置完成后的后置回调（可用于自定义自动成型、初始化控制器 NBT、触发方块更新等）。
     * Register a post-build hook invoked after multiblock placement finishes.
     */
    public static void registerPostBuildHook(PostBuildHook hook) {
        if (hook != null && !POST_BUILD_HOOKS.contains(hook)) {
            POST_BUILD_HOOKS.add(hook);
        }
    }

    /**
     * 注册一键拆除前置拦截与后置回调（可用于保护特定方块、清理多方块附属缓存或统计日志）。
     * Register a dismantle pre-check and post-dismantle callback hook.
     */
    public static void registerDismantleHook(DismantleHook hook) {
        if (hook != null && !DISMANTLE_HOOKS.contains(hook)) {
            DISMANTLE_HOOKS.add(hook);
        }
    }

    // =========================================================================
    // 3. Multiblock Builder — Read-Only Catalog Query API
    // =========================================================================

    /**
     * 只读查询当前所有已发现和注册的多方块蓝图列表。
     * Read-only query returning all discovered and registered multiblock blueprints.
     */
    public static List<MultiblockBlueprint> getAllBlueprints(@Nullable Level level, @Nullable ResourceManager resourceManager) {
        return MultiblockCatalog.getAll(level, resourceManager);
    }

    /**
     * 按蓝图 ID 只读查询单个默认多方块蓝图。
     * Read-only lookup for a blueprint by its {@link ResourceLocation} ID.
     */
    public static Optional<MultiblockBlueprint> findBlueprint(
            ResourceLocation id,
            @Nullable Level level,
            @Nullable ResourceManager resourceManager
    ) {
        if (id == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(MultiblockCatalog.getById(id, level, resourceManager));
    }

    /**
     * 解析指定蓝图 ID，并应用可选的参数配置、按类型替换表与按单格坐标替换表。
     * Resolve a blueprint by ID with optional parametric configuration and block/position overrides.
     */
    public static Optional<MultiblockBlueprint> resolveBlueprint(
            ResourceLocation id,
            @Nullable Map<String, Integer> configParams,
            @Nullable Map<ResourceLocation, ResourceLocation> blockOverrides,
            @Nullable Map<BlockPos, ResourceLocation> posOverrides,
            @Nullable Level level,
            @Nullable ResourceManager resourceManager
    ) {
        if (id == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(MultiblockCatalog.resolve(
                id, configParams, blockOverrides, posOverrides, level, resourceManager
        ));
    }

    /**
     * 主动失效构筑器蓝图缓存，下次打开构筑器界面或建造时将重新采集所有蓝图。
     * Invalidate the multiblock blueprint catalog cache so it rebuilds on next access.
     */
    public static void invalidateCatalog() {
        MultiblockCatalog.invalidate();
    }

    // =========================================================================
    // 4. Diagnostics, Jade & Crafting Stuck Extensibility
    // =========================================================================

    /**
     * 注册自定义多方块诊断器（接入 ME 诊断仪右键详情、网络体检聚合与 Jade 多方块性能展示）。
     * Register a custom multiblock diagnostic inspector for the ME Diagnostic Tool and Jade.
     */
    public static void registerMultiblockDiagnosticProvider(MultiblockDiagnosticProvider provider) {
        if (provider != null && !DIAGNOSTIC_PROVIDERS.contains(provider)) {
            DIAGNOSTIC_PROVIDERS.add(provider);
        }
    }

    /**
     * 注册单机诊断详情贡献器（向 ME 诊断仪 {@code MachineDetailScreen} 追加自定义总览行或可折叠 NBT/状态分组）。
     * Register a machine detail contributor appending custom lines or collapsible sections to the detail screen.
     */
    public static void registerMachineDetailContributor(MachineDetailContributor contributor) {
        if (contributor != null && !DETAIL_CONTRIBUTORS.contains(contributor)) {
            DETAIL_CONTRIBUTORS.add(contributor);
        }
    }

    /**
     * 注册自定义 AE2 自动合成卡单诊断规则（自动插入在内置兜底规则 {@code UnknownFallbackRule} 之前执行）。
     * Register a custom crafting-stuck diagnostic rule (executed before the built-in fallback rule).
     */
    public static void registerCraftingStuckRule(StuckRule rule) {
        if (rule != null) {
            StuckAnalyzer.getInstance().registerRule(rule);
        }
    }

    /**
     * 只读便捷查询：使用 AE2 Toolkit 的多方块识别引擎检测任意方块实体是否属于已知多方块结构。
     * Read-only helper to inspect whether a {@link BlockEntity} belongs to any recognized multiblock.
     */
    public static Optional<MultiblockInspector.MultiblockInfo> inspectMultiblock(@Nullable BlockEntity blockEntity) {
        if (blockEntity == null) {
            return Optional.empty();
        }
        return MultiblockInspector.inspect(blockEntity, null, System.currentTimeMillis() / 1000L);
    }

    /**
     * 只读便捷查询：获取任意被剖析方块实体最近时间窗口内的服务端 Tick 耗时汇总。
     * Read-only helper returning recent server-side tick timing metrics for a profiled {@link BlockEntity}.
     */
    public static Optional<NodeMetrics.WindowSummary> getMachineTimingSummary(@Nullable BlockEntity blockEntity) {
        if (blockEntity == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(BlockEntityProfiler.summarizeIfTracked(blockEntity, System.currentTimeMillis() / 1000L));
    }

    /**
     * 清理所有运行期动态注册项（仅供单元测试隔离使用）。
     * Clear all dynamically registered API entries (for unit-test isolation only).
     */
    public static void clearAllForTesting() {
        BLUEPRINT_PROVIDERS.clear();
        CONFIGURABLE_BLUEPRINTS.clear();
        REPLACEMENT_PROVIDERS.clear();
        PREVIEW_TRANSFORMERS.clear();
        PRE_BUILD_VALIDATORS.clear();
        REQUIRED_TOOL_RULES.clear();
        WIRELESS_CONNECT_HANDLERS.clear();
        POST_BUILD_HOOKS.clear();
        DISMANTLE_HOOKS.clear();
        DIAGNOSTIC_PROVIDERS.clear();
        DETAIL_CONTRIBUTORS.clear();
        DYNAMIC_REQUIRED_ITEMS.clear();
        DYNAMIC_PREVIEW_AFTER.clear();
        DYNAMIC_PREVIEW_POWERED.clear();
        STATIC_PREVIEW_AFTER.clear();
        STATIC_PREVIEW_POWERED.clear();
        StuckAnalyzer.getInstance().clearCustomRulesForTesting();
        MultiblockCatalog.invalidate();
    }

    // =========================================================================
    // Internal dispatch & JSON-backed registration helpers (for AE2 Toolkit core)
    // =========================================================================

    public static void registerDynamicRequiredItem(ResourceLocation blueprintId, ResourceLocation itemId, boolean vaultOnly) {
        if (blueprintId != null && itemId != null) {
            DYNAMIC_REQUIRED_ITEMS.put(blueprintId, new RequiredItemSpec(itemId, vaultOnly));
        }
    }

    public static void registerDynamicPreviewOverride(
            ResourceLocation sourceBlockId,
            MultiblockBlueprint.PreviewMode mode,
            BlockState targetState
    ) {
        if (sourceBlockId == null || mode == null || targetState == null || targetState.isAir()) {
            return;
        }
        if (mode == MultiblockBlueprint.PreviewMode.AFTER_BUILD) {
            DYNAMIC_PREVIEW_AFTER.put(sourceBlockId, targetState);
        } else if (mode == MultiblockBlueprint.PreviewMode.POWERED) {
            DYNAMIC_PREVIEW_POWERED.put(sourceBlockId, targetState);
        }
    }

    public static void clearDynamicJsonRegistries() {
        DYNAMIC_REQUIRED_ITEMS.clear();
        DYNAMIC_PREVIEW_AFTER.clear();
        DYNAMIC_PREVIEW_POWERED.clear();
    }

    @Nullable
    public static RequiredBuilderRegistry.Requirement getDynamicRequiredItem(ResourceLocation blueprintId) {
        if (blueprintId == null) {
            return null;
        }
        RequiredItemSpec spec = DYNAMIC_REQUIRED_ITEMS.get(blueprintId);
        if (spec == null) {
            return null;
        }
        return resolveRequirement(spec.itemId(), spec.vaultOnly()).orElse(null);
    }

    private static Optional<RequiredBuilderRegistry.Requirement> resolveRequirement(ResourceLocation itemId, boolean vaultOnly) {
        Item item = BuiltInRegistries.ITEM.get(itemId);
        if (item == null || item == Items.AIR) {
            return Optional.empty();
        }
        String name = item.getDescription().getString();
        if (name == null || name.isBlank()) {
            name = itemId.toString();
        }
        return Optional.of(new RequiredBuilderRegistry.Requirement(itemId, name, vaultOnly, false));
    }

    /**
     * 应用数据驱动 JSON / Java API 声明的单方块预览映射与自定义 {@link PreviewStateTransformer}。
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    public static BlockState applyPreviewOverridesAndTransformers(
            BlockState originalState,
            BlockState currentState,
            MultiblockBlueprint.PreviewMode mode
    ) {
        BlockState result = currentState;
        ResourceLocation origId = BuiltInRegistries.BLOCK.getKey(originalState.getBlock());
        if (origId != null) {
            BlockState mapped = null;
            if (mode == MultiblockBlueprint.PreviewMode.POWERED) {
                mapped = STATIC_PREVIEW_POWERED.getOrDefault(origId, DYNAMIC_PREVIEW_POWERED.get(origId));
                if (mapped == null) {
                    mapped = STATIC_PREVIEW_AFTER.getOrDefault(origId, DYNAMIC_PREVIEW_AFTER.get(origId));
                }
            } else if (mode == MultiblockBlueprint.PreviewMode.AFTER_BUILD) {
                mapped = STATIC_PREVIEW_AFTER.getOrDefault(origId, DYNAMIC_PREVIEW_AFTER.get(origId));
            }
            if (mapped != null && !mapped.isAir()) {
                BlockState merged = mapped;
                // 保留与目标方块兼容的朝向/几何属性（除非目标显式指定不同值且原状态非默认）
                for (Property prop : originalState.getProperties()) {
                    if (merged.hasProperty(prop) && prop.getValueClass() == net.minecraft.core.Direction.class) {
                        try {
                            if (merged.getValue(prop).equals(merged.getBlock().defaultBlockState().getValue(prop))) {
                                merged = merged.setValue(prop, originalState.getValue(prop));
                            }
                        } catch (Throwable ignored) {
                            // keep mapped value
                        }
                    }
                }
                result = merged;
            }
        }
        for (PreviewStateTransformer transformer : PREVIEW_TRANSFORMERS) {
            try {
                BlockState next = transformer.transform(result, mode);
                if (next != null && !next.isAir()) {
                    result = next;
                }
            } catch (Throwable ignored) {
                // ignore broken third-party preview transformer
            }
        }
        return result;
    }

    public static List<MultiblockBlueprintProvider> getBlueprintProviders() {
        return Collections.unmodifiableList(BLUEPRINT_PROVIDERS);
    }

    public static Map<ResourceLocation, ConfigurableBlueprintRegistration> getConfigurableBlueprints() {
        return Collections.unmodifiableMap(CONFIGURABLE_BLUEPRINTS);
    }

    public static List<BlockReplacementProvider> getReplacementProviders() {
        return Collections.unmodifiableList(REPLACEMENT_PROVIDERS);
    }

    public static List<PreviewStateTransformer> getPreviewTransformers() {
        return Collections.unmodifiableList(PREVIEW_TRANSFORMERS);
    }

    public static List<PreBuildValidator> getPreBuildValidators() {
        return Collections.unmodifiableList(PRE_BUILD_VALIDATORS);
    }

    public static List<RequiredToolRule> getRequiredToolRules() {
        return Collections.unmodifiableList(REQUIRED_TOOL_RULES);
    }

    public static List<WirelessAutoConnectHandler> getWirelessAutoConnectHandlers() {
        return Collections.unmodifiableList(WIRELESS_CONNECT_HANDLERS);
    }

    public static List<PostBuildHook> getPostBuildHooks() {
        return Collections.unmodifiableList(POST_BUILD_HOOKS);
    }

    public static List<DismantleHook> getDismantleHooks() {
        return Collections.unmodifiableList(DISMANTLE_HOOKS);
    }

    public static List<MultiblockDiagnosticProvider> getDiagnosticProviders() {
        return Collections.unmodifiableList(DIAGNOSTIC_PROVIDERS);
    }

    public static List<MachineDetailContributor> getDetailContributors() {
        return Collections.unmodifiableList(DETAIL_CONTRIBUTORS);
    }

    // =========================================================================
    // Public API Types & Functional Interfaces
    // =========================================================================

    private record RequiredItemSpec(ResourceLocation itemId, boolean vaultOnly) {
    }

    public record ConfigurableBlueprintRegistration(
            ResourceLocation id,
            List<BlueprintConfig.ParamDef> schema,
            ConfigurableBlueprintGenerator generator
    ) {
    }

    /**
     * 校验结果：用于建造前置校验与一键拆除前置拦截。
     */
    public record ValidationResult(boolean allowed, @Nullable Component denyMessage) {
        private static final ValidationResult ALLOWED = new ValidationResult(true, null);

        public static ValidationResult allow() {
            return ALLOWED;
        }

        public static ValidationResult deny(@Nullable Component message) {
            return new ValidationResult(false, message);
        }

        public static ValidationResult deny(String plainMessage) {
            return new ValidationResult(false, plainMessage != null ? Component.literal(plainMessage) : null);
        }
    }

    /**
     * 多方块蓝图提供器接口。
     */
    @FunctionalInterface
    public interface MultiblockBlueprintProvider {
        void collectBlueprints(@Nullable Level level, java.util.function.Consumer<MultiblockBlueprint> sink);
    }

    /**
     * 可配置参数多方块生成器接口。
     */
    @FunctionalInterface
    public interface ConfigurableBlueprintGenerator {
        @Nullable MultiblockBlueprint generate(Map<String, Integer> config);
    }

    /**
     * 合法替换方块组提供器接口：返回若干可互换的方块组，每组内任意方块可在构筑前 3D 预览中右键互换。
     */
    @FunctionalInterface
    public interface BlockReplacementProvider {
        List<List<Block>> getReplacementGroups(MultiblockBlueprint blueprint, Block currentBlock);
    }

    /**
     * 3D 预览方块状态变换器接口（用于自定义「构筑后」与「通电效果」模式下的视觉方块状态）。
     */
    @FunctionalInterface
    public interface PreviewStateTransformer {
        @Nullable BlockState transform(BlockState currentState, MultiblockBlueprint.PreviewMode mode);
    }

    /**
     * 多方块建造前置校验器接口（返回 {@link ValidationResult#deny} 可取消建造且不扣任何材料）。
     */
    @FunctionalInterface
    public interface PreBuildValidator {
        ValidationResult validate(
                ServerLevel level,
                ServerPlayer player,
                ItemStack builderTool,
                MultiblockBlueprint blueprint,
                BlockPos origin,
                Rotation rotation
        );
    }

    /**
     * 特定多方块所需工具规则接口。
     */
    @FunctionalInterface
    public interface RequiredToolRule {
        Optional<RequiredBuilderRegistry.Requirement> requirementFor(MultiblockBlueprint blueprint);
    }

    /**
     * 无线 AE 自动连网处理器接口（返回成功连接的方块数量）。
     */
    @FunctionalInterface
    public interface WirelessAutoConnectHandler {
        int tryAutoConnect(
                ServerLevel level,
                ServerPlayer player,
                ItemStack builderTool,
                MultiblockBlueprint blueprint,
                List<BlockPos> placedPositions,
                List<BlockPos> allStructurePositions
        );
    }

    /**
     * 多方块构筑完成后的后置钩子接口。
     */
    @FunctionalInterface
    public interface PostBuildHook {
        void onMultiblockBuilt(
                ServerLevel level,
                ServerPlayer player,
                ItemStack builderTool,
                MultiblockBlueprint blueprint,
                BlockPos origin,
                Rotation rotation,
                List<BlockPos> placedPositions,
                List<BlockPos> allStructurePositions
        );
    }

    /**
     * 多方块一键拆除前置拦截与后置通知接口。
     */
    public interface DismantleHook {
        default ValidationResult allowDismantle(
                ServerLevel level,
                ServerPlayer player,
                ItemStack builderTool,
                List<BlockPos> targetPositions
        ) {
            return ValidationResult.allow();
        }

        default void onDismantled(
                ServerLevel level,
                ServerPlayer player,
                ItemStack builderTool,
                List<BlockPos> removedPositions,
                boolean recycledToAe
        ) {
        }
    }

    /**
     * 自定义多方块诊断识别接口（返回 {@link MultiblockInspector.MultiblockInfo} 后将自动接管诊断仪详情与 Jade 提示）。
     */
    @FunctionalInterface
    public interface MultiblockDiagnosticProvider {
        Optional<MultiblockInspector.MultiblockInfo> inspect(
                BlockEntity blockEntity,
                long nowSecond
        );
    }

    /**
     * 诊断仪单机详情扩展接口（可向总览页附加信息行，或向「组成 & NBT」页追加自定义折叠分组）。
     */
    @FunctionalInterface
    public interface MachineDetailContributor {
        void contribute(
                ServerLevel level,
                BlockPos pos,
                @Nullable BlockEntity blockEntity,
                @Nullable MultiblockInspector.MultiblockInfo multiblockInfo,
                List<String> extraOverviewLines,
                List<MachineDetailPayload.DetailSection> extraSections
        );
    }
}
