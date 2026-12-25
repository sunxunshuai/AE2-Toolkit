package com.ae2toolkit.core.ae2access;

import appeng.api.crafting.IPatternDetails;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.ids.AEComponents;
import appeng.api.implementations.blockentities.PatternContainerGroup;
import appeng.api.inventories.InternalInventory;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.crafting.ICraftingProvider;
import appeng.api.networking.storage.IStorageService;
import appeng.api.parts.IPart;
import appeng.api.parts.IPartHost;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyType;
import appeng.api.stacks.GenericStack;
import appeng.api.stacks.KeyCounter;
import appeng.crafting.pattern.AECraftingPattern;
import appeng.crafting.pattern.AEProcessingPattern;
import appeng.crafting.pattern.AESmithingTablePattern;
import appeng.crafting.pattern.AEStonecuttingPattern;
import appeng.crafting.pattern.EncodedCraftingPattern;
import appeng.crafting.pattern.EncodedPatternItem;
import appeng.crafting.pattern.EncodedProcessingPattern;
import appeng.crafting.pattern.EncodedSmithingTablePattern;
import appeng.crafting.pattern.EncodedStonecuttingPattern;
import appeng.helpers.patternprovider.PatternContainer;
import appeng.helpers.patternprovider.PatternProviderLogic;
import appeng.helpers.patternprovider.PatternProviderLogicHost;
import appeng.items.misc.MissingContentItem;
import com.ae2toolkit.module.pattern.PatternEntrySnapshot;
import com.ae2toolkit.module.pattern.PatternSlotRef;
import com.ae2toolkit.module.pattern.PatternStackRef;
import com.ae2toolkit.module.pattern.PatternType;
import com.ae2toolkit.module.pattern.PatternValidator;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Nameable;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.SmithingRecipe;
import net.minecraft.world.item.crafting.StonecutterRecipe;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jetbrains.annotations.Nullable;

/**
 * 集中封装 AE2 样板供应器、PatternContainer、ICraftingProvider、样板解码/校验及网络库存快照的内部访问。
 * 所有方法仅允许在服务端主线程调用，采集结果均立即转为不可变快照，不保留任何实时 ItemStack / IGrid / BlockEntity 引用。
 * 真实签名核实记录见 docs/API_NOTES.md §2、§10、§12、§13。
 */
public final class Ae2PatternAccess {
    private static final char[] HEX_CHARS = "0123456789abcdef".toCharArray();

    private Ae2PatternAccess() {
    }

    /**
     * 单次扫描用的轻量去重上下文。
     * 若用于跨 tick 分片扫描，可启用 weakSafe=true，仅保留字符串定位键去重，不强引用任何游戏对象。
     */
    public static final class ScanDedupeContext {
        private final boolean weakSafe;
        @Nullable
        private final Set<Object> seenOwners;
        @Nullable
        private final Set<InternalInventory> seenInventories;
        @Nullable
        private final Set<ICraftingProvider> seenProviders;
        private final Set<String> seenProviderKeys = new HashSet<>();

        public ScanDedupeContext(boolean weakSafe) {
            this.weakSafe = weakSafe;
            if (weakSafe) {
                this.seenOwners = null;
                this.seenInventories = null;
                this.seenProviders = null;
            } else {
                this.seenOwners = Collections.newSetFromMap(new IdentityHashMap<>());
                this.seenInventories = Collections.newSetFromMap(new IdentityHashMap<>());
                this.seenProviders = Collections.newSetFromMap(new IdentityHashMap<>());
            }
        }

        boolean markOwner(Object owner) {
            return this.weakSafe || this.seenOwners.add(owner);
        }

        boolean markInventory(InternalInventory inv) {
            return this.weakSafe || this.seenInventories.add(inv);
        }

        boolean markProvider(ICraftingProvider provider) {
            return this.weakSafe || this.seenProviders.add(provider);
        }

        boolean markProviderKey(String providerKey) {
            return this.seenProviderKeys.add(providerKey);
        }
    }

    /**
     * 在服务端主线程完整扫描一个 ME 网络内的全部样板槽位与只读回退合成提供器。
     */
    public static List<PatternEntrySnapshot> scanGridPatterns(IGrid grid) {
        if (grid == null || grid.isEmpty()) {
            return List.of();
        }
        List<PatternEntrySnapshot> entries = new ArrayList<>();
        ScanDedupeContext dedupe = new ScanDedupeContext(false);
        try {
            for (IGridNode node : grid.getNodes()) {
                scanNodePatterns(node, dedupe, entries);
            }
        } catch (Throwable t) {
            Ae2GridAccess.warnOnce("pattern.scanGrid", "Failed to enumerate patterns from grid nodes", t);
        }
        entries.sort(PatternValidator.AUDIT_COMPARATOR);
        return entries;
    }

    /**
     * 扫描单个 IGridNode 持有的样板（供全量扫描与 TickBudget 分片扫描复用）。
     */
    public static void scanNodePatterns(
            @Nullable IGridNode node,
            ScanDedupeContext dedupe,
            List<PatternEntrySnapshot> out
    ) {
        if (node == null) {
            return;
        }
        try {
            Object owner = node.getOwner();
            if (owner == null) {
                return;
            }
            ServerLevel level = node.getLevel();
            if (level == null) {
                return;
            }
            BlockPos pos = Ae2GridAccess.getNodePosition(node).orElse(null);
            if (pos == null) {
                return;
            }
            Direction side = Ae2GridAccess.getNodeSide(node).orElse(null);
            ResourceLocation dim = level.dimension().location();
            boolean chunkLoaded = level.isLoaded(pos);
            String providerKey = dim + "|" + pos.getX() + "," + pos.getY() + "," + pos.getZ() + "|"
                    + (side == null ? "none" : side.getName());

            // 1. 优先识别 PatternProviderLogicHost（覆盖原版与 ExtendedAE 方块/面板样板供应器）
            if (owner instanceof PatternProviderLogicHost host) {
                if (!dedupe.markOwner(owner) || !dedupe.markProviderKey(providerKey)) {
                    return;
                }
                PatternProviderLogic logic = host.getLogic();
                if (logic == null) {
                    return;
                }
                dedupe.markProvider(logic);
                ICraftingProvider nodeService = node.getService(ICraftingProvider.class);
                if (nodeService != null) {
                    dedupe.markProvider(nodeService);
                }
                InternalInventory inv = logic.getPatternInv();
                if (inv == null || !dedupe.markInventory(inv)) {
                    return;
                }
                String label = resolveProviderLabel(owner, node, host);
                scanInventory(inv, level, dim, pos, side, label, chunkLoaded, out);
                return;
            }

            // 2. 识别其他 PatternContainer（覆盖 ExtendedAE TileAssemblerMatrixPattern 等附属容器）
            if (owner instanceof PatternContainer container) {
                if (!dedupe.markOwner(owner) || !dedupe.markProviderKey(providerKey)) {
                    return;
                }
                ICraftingProvider nodeService = node.getService(ICraftingProvider.class);
                if (nodeService != null) {
                    dedupe.markProvider(nodeService);
                }
                if (owner instanceof ICraftingProvider cp) {
                    dedupe.markProvider(cp);
                }
                InternalInventory inv = container.getTerminalPatternInventory();
                if (inv == null || !dedupe.markInventory(inv)) {
                    return;
                }
                String label = resolveProviderLabel(owner, node, container);
                scanInventory(inv, level, dim, pos, side, label, chunkLoaded, out);
                return;
            }

            // 3. 回退：未实现 PatternContainer 但暴露了 ICraftingProvider 的节点（只读，slotIndex = -1）
            ICraftingProvider provider = node.getService(ICraftingProvider.class);
            if (provider == null && owner instanceof ICraftingProvider cp) {
                provider = cp;
            }
            if (provider == null) {
                return;
            }
            List<IPatternDetails> available = provider.getAvailablePatterns();
            if (available == null || available.isEmpty()) {
                return;
            }
            if (!dedupe.markProvider(provider) || !dedupe.markProviderKey(providerKey + "|ro")) {
                return;
            }
            String label = resolveProviderLabel(owner, node, null);
            PatternSlotRef readOnlySlot = new PatternSlotRef(dim, pos, side, -1, label, chunkLoaded, false);
            int roIndex = 0;
            for (IPatternDetails details : available) {
                if (details == null) {
                    continue;
                }
                out.add(snapshotFromReadOnlyDetails(details, level, readOnlySlot, roIndex++));
            }
        } catch (Throwable t) {
            Ae2GridAccess.warnOnce("pattern.scanNode", "Failed to scan pattern node", t);
        }
    }

    /**
     * 按世界坐标与可选朝向定位样板容器的 InternalInventory（供 T17 批量替换与单槽核验复用）。
     */
    public static Optional<InternalInventory> findPatternInventory(
            @Nullable ServerLevel level,
            @Nullable BlockPos pos,
            @Nullable Direction side
    ) {
        if (level == null || pos == null || !level.isLoaded(pos)) {
            return Optional.empty();
        }
        try {
            BlockEntity be = level.getBlockEntity(pos);
            if (be == null) {
                return Optional.empty();
            }
            if (side != null && be instanceof IPartHost partHost) {
                IPart part = partHost.getPart(side);
                return extractInventoryFromTarget(part);
            }
            Optional<InternalInventory> beInv = extractInventoryFromTarget(be);
            if (beInv.isPresent()) {
                return beInv;
            }
            if (be instanceof IPartHost partHost) {
                IPart centerPart = partHost.getPart(null);
                return extractInventoryFromTarget(centerPart);
            }
        } catch (Throwable t) {
            Ae2GridAccess.warnOnce("pattern.findInventory", "Failed to locate InternalInventory at BlockPos", t);
        }
        return Optional.empty();
    }

    private static Optional<InternalInventory> extractInventoryFromTarget(@Nullable Object target) {
        if (target instanceof PatternProviderLogicHost host) {
            PatternProviderLogic logic = host.getLogic();
            return logic != null ? Optional.ofNullable(logic.getPatternInv()) : Optional.empty();
        }
        if (target instanceof PatternContainer container) {
            return Optional.ofNullable(container.getTerminalPatternInventory());
        }
        return Optional.empty();
    }

    /**
     * 在服务端主线程对网络当前缓存库存拍取不可变快照（键格式为 type:id，如 item:minecraft:iron_ingot）。
     */
    public static Map<String, Long> snapshotNetworkStock(@Nullable IGrid grid) {
        if (grid == null || grid.isEmpty()) {
            return Map.of();
        }
        try {
            IStorageService storage = grid.getStorageService();
            if (storage == null) {
                return Map.of();
            }
            KeyCounter cached = storage.getCachedInventory();
            if (cached == null || cached.isEmpty()) {
                return Map.of();
            }
            Map<String, Long> stock = new HashMap<>(Math.max(16, cached.size()));
            for (Object2LongMap.Entry<AEKey> entry : cached) {
                AEKey key = entry.getKey();
                long amount = entry.getLongValue();
                if (key != null && amount > 0L) {
                    stock.merge(toQualifiedKey(key), amount, Long::sum);
                }
            }
            return Collections.unmodifiableMap(stock);
        } catch (Throwable t) {
            Ae2GridAccess.warnOnce("pattern.snapshotStock", "Failed to snapshot grid storage stock", t);
            return Map.of();
        }
    }

    /**
     * 计算网络样板结构的轻量指纹（无需解码样板），用于快速判定缓存是否需要刷新。
     */
    public static String computeGridFingerprint(@Nullable IGrid grid) {
        if (grid == null || grid.isEmpty()) {
            return "empty";
        }
        int providers = 0;
        int totalSlots = 0;
        int occupiedSlots = 0;
        long checksum = 17L;
        Set<InternalInventory> seenInv = Collections.newSetFromMap(new IdentityHashMap<>());
        try {
            for (IGridNode node : grid.getNodes()) {
                Object owner = node.getOwner();
                InternalInventory inv = null;
                if (owner instanceof PatternProviderLogicHost host && host.getLogic() != null) {
                    inv = host.getLogic().getPatternInv();
                } else if (owner instanceof PatternContainer container) {
                    inv = container.getTerminalPatternInventory();
                }
                if (inv != null && seenInv.add(inv)) {
                    providers++;
                    int size = inv.size();
                    totalSlots += size;
                    for (int i = 0; i < size; i++) {
                        ItemStack stack = inv.getStackInSlot(i);
                        if (!stack.isEmpty()) {
                            occupiedSlots++;
                            int itemHash = System.identityHashCode(stack.getItem());
                            int compHash = stack.getComponents().hashCode();
                            checksum = checksum * 31L + ((long) i << 24) ^ ((long) itemHash << 8) ^ compHash;
                        }
                    }
                }
            }
            IStorageService storage = grid.getStorageService();
            int stockTypes = (storage != null && storage.getCachedInventory() != null)
                    ? storage.getCachedInventory().size()
                    : 0;
            return providers + ":" + totalSlots + ":" + occupiedSlots + ":" + stockTypes + ":" + Long.toHexString(checksum);
        } catch (Throwable t) {
            Ae2GridAccess.warnOnce("pattern.fingerprint", "Failed to compute grid pattern fingerprint", t);
            return "err:" + System.nanoTime();
        }
    }

    /**
     * 检查并快照单个样板槽位内的 ItemStack（会立即复制并脱离实时栈引用）。
     */
    public static PatternEntrySnapshot inspectPatternStack(
            ItemStack liveStack,
            Level level,
            PatternSlotRef slot
    ) {
        ItemStack copy = liveStack.copy();
        String contentHash = computePatternContentHash(copy, level);
        IPatternDetails decoded = null;
        Throwable decodeError = null;
        try {
            decoded = PatternDetailsHelper.decodePattern(copy, level);
        } catch (Throwable t) {
            decodeError = t;
        }

        if (decoded != null) {
            PatternType type = classifyPatternType(decoded, copy);
            List<PatternStackRef> inputs = extractInputs(decoded);
            List<PatternStackRef> outputs = extractOutputs(decoded);
            String rawSummary = buildValidSummary(outputs, inputs);
            return new PatternEntrySnapshot(
                    slot,
                    slot.slotKey(),
                    type,
                    true,
                    PatternValidator.CODE_VALID,
                    "",
                    rawSummary,
                    inputs,
                    outputs,
                    contentHash
            );
        }

        // 解码失败：提取精确失效原因与原始编码摘要
        PatternType type = classifyPatternType(null, copy);
        InvalidDiagnosis diagnosis = diagnoseInvalidPattern(copy, level, decodeError);
        return new PatternEntrySnapshot(
                slot,
                slot.slotKey(),
                type,
                false,
                diagnosis.reasonCode(),
                diagnosis.detail(),
                diagnosis.rawSummary(),
                diagnosis.rawInputs(),
                diagnosis.rawOutputs(),
                contentHash
        );
    }

    /**
     * 计算样板 ItemStack 的确定性内容哈希（SHA-256 前 32 位小写十六进制，供缓存与 T17 事务一致性校验复用）。
     */
    public static String computePatternContentHash(ItemStack stack, @Nullable Level level) {
        try {
            StringBuilder canonical = new StringBuilder(128);
            ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(stack.getItem());
            canonical.append("item=").append(itemId).append(";count=").append(stack.getCount()).append(';');
            if (level != null) {
                Tag saved = stack.saveOptional(level.registryAccess());
                appendCanonicalTag(saved, canonical);
            } else {
                canonical.append(stack.getComponents());
            }
            return sha256Hex32(canonical.toString());
        } catch (Throwable t) {
            Ae2GridAccess.warnOnce("pattern.contentHash", "Failed to compute deterministic pattern contentHash", t);
            return sha256Hex32(stack.getItem() + ":" + stack.getComponents());
        }
    }

    /**
     * 将 AEKeyType 归一化为简短前缀（item / fluid / 完整 typeId）。
     */
    public static String normalizeKeyType(@Nullable AEKeyType type) {
        if (type == null) {
            return "item";
        }
        if (type == AEKeyType.items()) {
            return "item";
        }
        if (type == AEKeyType.fluids()) {
            return "fluid";
        }
        return type.getId().toString();
    }

    /**
     * 将 AEKey 转为规范化全限定键（如 item:minecraft:iron_ingot、fluid:minecraft:water）。
     */
    public static String toQualifiedKey(AEKey key) {
        return normalizeKeyType(key.getType()) + ":" + key.getId();
    }

    private static void scanInventory(
            InternalInventory inv,
            ServerLevel level,
            ResourceLocation dim,
            BlockPos pos,
            @Nullable Direction side,
            String providerLabel,
            boolean chunkLoaded,
            List<PatternEntrySnapshot> out
    ) {
        int size = inv.size();
        for (int slotIdx = 0; slotIdx < size; slotIdx++) {
            ItemStack liveStack = inv.getStackInSlot(slotIdx);
            if (liveStack == null || liveStack.isEmpty()) {
                continue;
            }
            if (!isPatternCandidate(liveStack)) {
                continue;
            }
            PatternSlotRef slotRef = new PatternSlotRef(dim, pos, side, slotIdx, providerLabel, chunkLoaded, true);
            out.add(inspectPatternStack(liveStack, level, slotRef));
        }
    }

    private static boolean isPatternCandidate(ItemStack stack) {
        if (PatternDetailsHelper.isEncodedPattern(stack)) {
            return true;
        }
        if (stack.getItem() instanceof EncodedPatternItem<?>) {
            return true;
        }
        return stack.has(AEComponents.ENCODED_CRAFTING_PATTERN)
                || stack.has(AEComponents.ENCODED_PROCESSING_PATTERN)
                || stack.has(AEComponents.ENCODED_STONECUTTING_PATTERN)
                || stack.has(AEComponents.ENCODED_SMITHING_TABLE_PATTERN);
    }

    private static PatternEntrySnapshot snapshotFromReadOnlyDetails(
            IPatternDetails details,
            Level level,
            PatternSlotRef slotRef,
            int roIndex
    ) {
        AEItemKey def = details.getDefinition();
        ItemStack defStack = def != null ? def.toStack() : ItemStack.EMPTY;
        PatternType type = classifyPatternType(details, defStack);
        List<PatternStackRef> inputs = extractInputs(details);
        List<PatternStackRef> outputs = extractOutputs(details);
        String contentHash = defStack.isEmpty()
                ? sha256Hex32("ro:" + type + ":" + inputs + ":" + outputs)
                : computePatternContentHash(defStack, level);
        String patternKey = slotRef.providerKey() + "|ro|" + roIndex + "|" + contentHash.substring(0, Math.min(8, contentHash.length()));
        return new PatternEntrySnapshot(
                slotRef,
                patternKey,
                type,
                true,
                PatternValidator.CODE_VALID,
                "",
                buildValidSummary(outputs, inputs),
                inputs,
                outputs,
                contentHash
        );
    }

    private static PatternType classifyPatternType(@Nullable IPatternDetails details, ItemStack stack) {
        if (details instanceof AECraftingPattern) {
            return PatternType.CRAFTING;
        }
        if (details instanceof AEProcessingPattern) {
            return PatternType.PROCESSING;
        }
        if (details instanceof AEStonecuttingPattern) {
            return PatternType.STONECUTTING;
        }
        if (details instanceof AESmithingTablePattern) {
            return PatternType.SMITHING;
        }
        if (!stack.isEmpty()) {
            if (stack.has(AEComponents.ENCODED_CRAFTING_PATTERN)) {
                return PatternType.CRAFTING;
            }
            if (stack.has(AEComponents.ENCODED_PROCESSING_PATTERN)) {
                return PatternType.PROCESSING;
            }
            if (stack.has(AEComponents.ENCODED_STONECUTTING_PATTERN)) {
                return PatternType.STONECUTTING;
            }
            if (stack.has(AEComponents.ENCODED_SMITHING_TABLE_PATTERN)) {
                return PatternType.SMITHING;
            }
            ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(stack.getItem());
            String path = itemId.getPath();
            if (path.contains("crafting_pattern")) {
                return PatternType.CRAFTING;
            }
            if (path.contains("processing_pattern")) {
                return PatternType.PROCESSING;
            }
            if (path.contains("stonecutting_pattern")) {
                return PatternType.STONECUTTING;
            }
            if (path.contains("smithing_table_pattern")) {
                return PatternType.SMITHING;
            }
        }
        return PatternType.OTHER;
    }

    private static List<PatternStackRef> extractInputs(IPatternDetails details) {
        IPatternDetails.IInput[] rawInputs = details.getInputs();
        if (rawInputs == null || rawInputs.length == 0) {
            return List.of();
        }
        Map<String, PatternStackRef> merged = new LinkedHashMap<>();
        for (IPatternDetails.IInput input : rawInputs) {
            if (input == null) {
                continue;
            }
            GenericStack[] possible = input.getPossibleInputs();
            if (possible == null || possible.length == 0 || possible[0] == null || possible[0].what() == null) {
                continue;
            }
            GenericStack primary = possible[0];
            long unitAmt = Math.max(1L, primary.amount());
            long mult = Math.max(1L, input.getMultiplier());
            long total = safeMultiply(unitAmt, mult);
            mergeStackRef(merged, toStackRef(primary.what(), total));
        }
        return new ArrayList<>(merged.values());
    }

    private static List<PatternStackRef> extractOutputs(IPatternDetails details) {
        List<GenericStack> rawOutputs = details.getOutputs();
        if (rawOutputs == null || rawOutputs.isEmpty()) {
            return List.of();
        }
        Map<String, PatternStackRef> merged = new LinkedHashMap<>();
        for (GenericStack out : rawOutputs) {
            if (out == null || out.what() == null) {
                continue;
            }
            mergeStackRef(merged, toStackRef(out.what(), Math.max(1L, out.amount())));
        }
        return new ArrayList<>(merged.values());
    }

    private static PatternStackRef toStackRef(AEKey key, long amount) {
        String keyType = normalizeKeyType(key.getType());
        String keyId = key.getId().toString();
        String displayName;
        try {
            Component comp = key.getDisplayName();
            displayName = (comp != null && !comp.getString().isBlank()) ? comp.getString() : keyId;
        } catch (Throwable ignored) {
            displayName = keyId;
        }
        return new PatternStackRef(keyType, keyId, displayName, amount);
    }

    private static void mergeStackRef(Map<String, PatternStackRef> merged, PatternStackRef ref) {
        String qk = ref.qualifiedKey();
        PatternStackRef existing = merged.get(qk);
        if (existing == null) {
            merged.put(qk, ref);
        } else {
            merged.put(qk, new PatternStackRef(
                    existing.keyType(),
                    existing.keyId(),
                    existing.displayName(),
                    safeAdd(existing.amount(), ref.amount())
            ));
        }
    }

    private record InvalidDiagnosis(
            String reasonCode,
            String detail,
            String rawSummary,
            List<PatternStackRef> rawInputs,
            List<PatternStackRef> rawOutputs
    ) {
    }

    private static InvalidDiagnosis diagnoseInvalidPattern(
            ItemStack stack,
            Level level,
            @Nullable Throwable decodeError
    ) {
        // 1. 优先检查 AE2 四种标准编码组件，即使 EncodedPatternItem.decode 吞掉了异常也能精确归因
        EncodedCraftingPattern ecp = stack.get(AEComponents.ENCODED_CRAFTING_PATTERN);
        if (ecp != null) {
            List<PatternStackRef> rawIn = extractRawItemStacks(ecp.inputs());
            List<PatternStackRef> rawOut = ecp.result().isEmpty() ? List.of() : extractRawItemStacks(List.of(ecp.result()));
            String summary = "recipe=" + ecp.recipeId() + " -> " + describeItemStack(ecp.result());
            if (ecp.containsMissingContent()) {
                return new InvalidDiagnosis(
                        PatternValidator.CODE_MISSING_CONTENT,
                        collectMissingContentDetailsFromItems(ecp.inputs(), ecp.result()),
                        summary,
                        rawIn,
                        rawOut
                );
            }
            Optional<RecipeHolder<?>> recipeOpt = level.getRecipeManager().byKey(ecp.recipeId());
            if (recipeOpt.isEmpty()) {
                return new InvalidDiagnosis(
                        PatternValidator.CODE_RECIPE_NOT_FOUND,
                        ecp.recipeId().toString(),
                        summary,
                        rawIn,
                        rawOut
                );
            }
            if (!(recipeOpt.get().value() instanceof CraftingRecipe)) {
                return new InvalidDiagnosis(
                        PatternValidator.CODE_RECIPE_MISMATCH,
                        "Non-crafting recipe: " + ecp.recipeId(),
                        summary,
                        rawIn,
                        rawOut
                );
            }
            Throwable exact = probeExactFailure(() -> new AECraftingPattern(AEItemKey.of(stack), level), decodeError);
            return new InvalidDiagnosis(
                    exact != null ? PatternValidator.classifyException(exact) : PatternValidator.CODE_RECIPE_MISMATCH,
                    formatThrowableDetail(exact, ecp.recipeId().toString()),
                    summary,
                    rawIn,
                    rawOut
            );
        }

        EncodedProcessingPattern epp = stack.get(AEComponents.ENCODED_PROCESSING_PATTERN);
        if (epp != null) {
            List<PatternStackRef> rawIn = extractRawGenericStacks(epp.sparseInputs());
            List<PatternStackRef> rawOut = extractRawGenericStacks(epp.sparseOutputs());
            String summary = buildRawProcessingSummary(epp.sparseInputs(), epp.sparseOutputs());
            if (epp.containsMissingContent()) {
                return new InvalidDiagnosis(
                        PatternValidator.CODE_MISSING_CONTENT,
                        collectMissingContentDetailsFromGenerics(epp.sparseInputs(), epp.sparseOutputs()),
                        summary,
                        rawIn,
                        rawOut
                );
            }
            Throwable exact = probeExactFailure(() -> new AEProcessingPattern(AEItemKey.of(stack)), decodeError);
            return new InvalidDiagnosis(
                    exact != null ? PatternValidator.classifyException(exact) : PatternValidator.CODE_DECODE_NULL,
                    formatThrowableDetail(exact, summary),
                    summary,
                    rawIn,
                    rawOut
            );
        }

        EncodedStonecuttingPattern esp = stack.get(AEComponents.ENCODED_STONECUTTING_PATTERN);
        if (esp != null) {
            List<PatternStackRef> rawIn = extractRawItemStacks(List.of(esp.input()));
            List<PatternStackRef> rawOut = extractRawItemStacks(List.of(esp.output()));
            String summary = "stonecutting=" + esp.recipeId() + " " + describeItemStack(esp.input()) + " -> " + describeItemStack(esp.output());
            if (esp.containsMissingContent()) {
                return new InvalidDiagnosis(
                        PatternValidator.CODE_MISSING_CONTENT,
                        collectMissingContentDetailsFromItems(List.of(esp.input()), esp.output()),
                        summary,
                        rawIn,
                        rawOut
                );
            }
            Optional<RecipeHolder<?>> recipeOpt = level.getRecipeManager().byKey(esp.recipeId());
            if (recipeOpt.isEmpty()) {
                return new InvalidDiagnosis(
                        PatternValidator.CODE_RECIPE_NOT_FOUND,
                        esp.recipeId().toString(),
                        summary,
                        rawIn,
                        rawOut
                );
            }
            if (!(recipeOpt.get().value() instanceof StonecutterRecipe)) {
                return new InvalidDiagnosis(
                        PatternValidator.CODE_RECIPE_MISMATCH,
                        "Non-stonecutting recipe: " + esp.recipeId(),
                        summary,
                        rawIn,
                        rawOut
                );
            }
            Throwable exact = probeExactFailure(() -> new AEStonecuttingPattern(AEItemKey.of(stack), level), decodeError);
            return new InvalidDiagnosis(
                    exact != null ? PatternValidator.classifyException(exact) : PatternValidator.CODE_RECIPE_MISMATCH,
                    formatThrowableDetail(exact, esp.recipeId().toString()),
                    summary,
                    rawIn,
                    rawOut
            );
        }

        EncodedSmithingTablePattern estp = stack.get(AEComponents.ENCODED_SMITHING_TABLE_PATTERN);
        if (estp != null) {
            List<ItemStack> inItems = List.of(estp.template(), estp.base(), estp.addition());
            List<PatternStackRef> rawIn = extractRawItemStacks(inItems);
            List<PatternStackRef> rawOut = extractRawItemStacks(List.of(estp.resultItem()));
            String summary = "smithing=" + estp.recipeId() + " -> " + describeItemStack(estp.resultItem());
            if (estp.containsMissingContent()) {
                return new InvalidDiagnosis(
                        PatternValidator.CODE_MISSING_CONTENT,
                        collectMissingContentDetailsFromItems(inItems, estp.resultItem()),
                        summary,
                        rawIn,
                        rawOut
                );
            }
            Optional<RecipeHolder<?>> recipeOpt = level.getRecipeManager().byKey(estp.recipeId());
            if (recipeOpt.isEmpty()) {
                return new InvalidDiagnosis(
                        PatternValidator.CODE_RECIPE_NOT_FOUND,
                        estp.recipeId().toString(),
                        summary,
                        rawIn,
                        rawOut
                );
            }
            if (!(recipeOpt.get().value() instanceof SmithingRecipe)) {
                return new InvalidDiagnosis(
                        PatternValidator.CODE_RECIPE_MISMATCH,
                        "Non-smithing recipe: " + estp.recipeId(),
                        summary,
                        rawIn,
                        rawOut
                );
            }
            Throwable exact = probeExactFailure(() -> new AESmithingTablePattern(AEItemKey.of(stack), level), decodeError);
            return new InvalidDiagnosis(
                    exact != null ? PatternValidator.classifyException(exact) : PatternValidator.CODE_RECIPE_MISMATCH,
                    formatThrowableDetail(exact, estp.recipeId().toString()),
                    summary,
                    rawIn,
                    rawOut
            );
        }

        String itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        if (decodeError != null) {
            return new InvalidDiagnosis(
                    PatternValidator.classifyException(decodeError),
                    formatThrowableDetail(decodeError, itemId),
                    itemId,
                    List.of(),
                    List.of()
            );
        }
        String code = stack.getItem() instanceof EncodedPatternItem<?>
                ? PatternValidator.CODE_MISSING_COMPONENT
                : PatternValidator.CODE_DECODE_NULL;
        return new InvalidDiagnosis(code, itemId, itemId, List.of(), List.of());
    }

    @Nullable
    private static Throwable probeExactFailure(Runnable ctor, @Nullable Throwable fallback) {
        if (fallback != null) {
            return fallback;
        }
        try {
            ctor.run();
            return null;
        } catch (Throwable t) {
            return t;
        }
    }

    private static String formatThrowableDetail(@Nullable Throwable t, String fallback) {
        if (t == null) {
            return fallback;
        }
        String msg = t.getMessage();
        if (msg == null || msg.isBlank()) {
            return t.getClass().getSimpleName();
        }
        return msg;
    }

    private static List<PatternStackRef> extractRawItemStacks(List<ItemStack> stacks) {
        Map<String, PatternStackRef> merged = new LinkedHashMap<>();
        for (ItemStack s : stacks) {
            if (s == null || s.isEmpty()) {
                continue;
            }
            if (s.getItem() instanceof MissingContentItem missingItem) {
                MissingContentItem.BrokenStackInfo info = missingItem.getBrokenStackInfo(s);
                if (info != null) {
                    String type = normalizeKeyType(info.keyType());
                    String id = info.displayName().getString();
                    mergeStackRef(merged, new PatternStackRef(type, id, id, Math.max(1L, info.amount())));
                    continue;
                }
            }
            ResourceLocation id = BuiltInRegistries.ITEM.getKey(s.getItem());
            String name = s.getHoverName().getString();
            mergeStackRef(merged, new PatternStackRef("item", id.toString(), name, Math.max(1L, s.getCount())));
        }
        return new ArrayList<>(merged.values());
    }

    private static List<PatternStackRef> extractRawGenericStacks(List<GenericStack> stacks) {
        Map<String, PatternStackRef> merged = new LinkedHashMap<>();
        for (GenericStack gs : stacks) {
            if (gs == null || gs.what() == null) {
                continue;
            }
            if (gs.what() instanceof AEItemKey itemKey
                    && itemKey.getReadOnlyStack().getItem() instanceof MissingContentItem missingItem) {
                MissingContentItem.BrokenStackInfo info = missingItem.getBrokenStackInfo(itemKey.getReadOnlyStack());
                if (info != null) {
                    String type = normalizeKeyType(info.keyType());
                    String id = info.displayName().getString();
                    mergeStackRef(merged, new PatternStackRef(type, id, id, Math.max(1L, info.amount())));
                    continue;
                }
            }
            mergeStackRef(merged, toStackRef(gs.what(), Math.max(1L, gs.amount())));
        }
        return new ArrayList<>(merged.values());
    }

    private static String collectMissingContentDetailsFromItems(List<ItemStack> inputs, ItemStack output) {
        List<String> missing = new ArrayList<>();
        for (ItemStack s : inputs) {
            appendMissingItemId(s, missing);
        }
        appendMissingItemId(output, missing);
        return missing.isEmpty() ? "missing_content" : String.join(", ", missing);
    }

    private static String collectMissingContentDetailsFromGenerics(List<GenericStack> inputs, List<GenericStack> outputs) {
        List<String> missing = new ArrayList<>();
        for (GenericStack gs : inputs) {
            if (gs != null && gs.what() instanceof AEItemKey itemKey) {
                appendMissingItemId(itemKey.getReadOnlyStack(), missing);
            }
        }
        for (GenericStack gs : outputs) {
            if (gs != null && gs.what() instanceof AEItemKey itemKey) {
                appendMissingItemId(itemKey.getReadOnlyStack(), missing);
            }
        }
        return missing.isEmpty() ? "missing_content" : String.join(", ", missing);
    }

    private static void appendMissingItemId(@Nullable ItemStack stack, List<String> out) {
        if (stack == null || stack.isEmpty()) {
            return;
        }
        if (stack.getItem() instanceof MissingContentItem missingItem) {
            MissingContentItem.BrokenStackInfo info = missingItem.getBrokenStackInfo(stack);
            String label = info != null ? info.displayName().getString() : "ae2:missing_content";
            if (!out.contains(label)) {
                out.add(label);
            }
        }
    }

    private static String describeItemStack(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return "<empty>";
        }
        if (stack.getItem() instanceof MissingContentItem missingItem) {
            MissingContentItem.BrokenStackInfo info = missingItem.getBrokenStackInfo(stack);
            if (info != null) {
                return "MISSING(" + info.displayName().getString() + ")";
            }
            return "MISSING";
        }
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return stack.getCount() > 1 ? id + "x" + stack.getCount() : id.toString();
    }

    private static String buildRawProcessingSummary(List<GenericStack> inputs, List<GenericStack> outputs) {
        String inStr = summarizeGenericList(inputs, 3);
        String outStr = summarizeGenericList(outputs, 2);
        return inStr + " -> " + outStr;
    }

    private static String summarizeGenericList(List<GenericStack> list, int limit) {
        List<String> parts = new ArrayList<>();
        int count = 0;
        for (GenericStack gs : list) {
            if (gs == null || gs.what() == null) {
                continue;
            }
            count++;
            if (parts.size() < limit) {
                if (gs.what() instanceof AEItemKey itemKey
                        && itemKey.getReadOnlyStack().getItem() instanceof MissingContentItem missingItem) {
                    MissingContentItem.BrokenStackInfo info = missingItem.getBrokenStackInfo(itemKey.getReadOnlyStack());
                    parts.add("MISSING(" + (info != null ? info.displayName().getString() : "?") + ")");
                } else {
                    parts.add(gs.what().getId() + (gs.amount() > 1L ? "x" + gs.amount() : ""));
                }
            }
        }
        if (parts.isEmpty()) {
            return "<empty>";
        }
        if (count > limit) {
            parts.add("+" + (count - limit));
        }
        return String.join(", ", parts);
    }

    private static String buildValidSummary(List<PatternStackRef> outputs, List<PatternStackRef> inputs) {
        String outPart = outputs.isEmpty()
                ? "<none>"
                : outputs.get(0).displayName() + (outputs.get(0).amount() > 1L ? " x" + outputs.get(0).amount() : "");
        return outPart + " (" + inputs.size() + " in / " + outputs.size() + " out)";
    }

    private static String resolveProviderLabel(
            Object owner,
            IGridNode node,
            @Nullable PatternContainer container
    ) {
        try {
            if (container != null) {
                PatternContainerGroup group = container.getTerminalGroup();
                if (group != null && group.name() != null && !group.name().getString().isBlank()) {
                    return group.name().getString();
                }
            }
            if (owner instanceof Nameable nameable) {
                Component custom = nameable.getCustomName();
                if (custom != null && !custom.getString().isBlank()) {
                    return custom.getString();
                }
                Component display = nameable.getDisplayName();
                if (display != null && !display.getString().isBlank()) {
                    return display.getString();
                }
            }
            Optional<Component> partName = Ae2GridAccess.getNodeCustomName(node);
            if (partName.isPresent() && !partName.get().getString().isBlank()) {
                return partName.get().getString();
            }
            AEItemKey visual = node.getVisualRepresentation();
            if (visual != null && visual.getDisplayName() != null) {
                return visual.getDisplayName().getString();
            }
        } catch (Throwable ignored) {
        }
        return owner.getClass().getSimpleName();
    }

    private static void appendCanonicalTag(@Nullable Tag tag, StringBuilder sb) {
        if (tag == null) {
            sb.append("null");
            return;
        }
        if (tag instanceof CompoundTag compound) {
            sb.append('{');
            TreeSet<String> sortedKeys = new TreeSet<>(compound.getAllKeys());
            boolean first = true;
            for (String key : sortedKeys) {
                if (!first) {
                    sb.append(',');
                }
                first = false;
                sb.append(key).append('=');
                appendCanonicalTag(compound.get(key), sb);
            }
            sb.append('}');
        } else if (tag instanceof ListTag list) {
            sb.append('[');
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) {
                    sb.append(',');
                }
                appendCanonicalTag(list.get(i), sb);
            }
            sb.append(']');
        } else {
            sb.append(tag.getId()).append(':').append(tag.getAsString());
        }
    }

    private static String sha256Hex32(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(text.getBytes(StandardCharsets.UTF_8));
            char[] hex = new char[32];
            for (int i = 0; i < 16; i++) {
                int v = digest[i] & 0xFF;
                hex[i * 2] = HEX_CHARS[v >>> 4];
                hex[i * 2 + 1] = HEX_CHARS[v & 0x0F];
            }
            return new String(hex);
        } catch (Throwable t) {
            return Integer.toHexString(text.hashCode());
        }
    }

    private static long safeMultiply(long a, long b) {
        try {
            return Math.multiplyExact(a, b);
        } catch (ArithmeticException ignored) {
            return Long.MAX_VALUE;
        }
    }

    private static long safeAdd(long a, long b) {
        try {
            return Math.addExact(a, b);
        } catch (ArithmeticException ignored) {
            return Long.MAX_VALUE;
        }
    }
}
