package com.ae2toolkit.module.pattern;

import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.ids.AEComponents;
import appeng.api.inventories.InternalInventory;
import appeng.api.networking.IGrid;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.crafting.pattern.EncodedCraftingPattern;
import appeng.crafting.pattern.EncodedProcessingPattern;
import appeng.crafting.pattern.EncodedSmithingTablePattern;
import appeng.crafting.pattern.EncodedStonecuttingPattern;
import com.ae2toolkit.Ae2Toolkit;
import com.ae2toolkit.config.Ae2ToolkitConfig;
import com.ae2toolkit.core.ae2access.Ae2PatternAccess;
import com.ae2toolkit.core.grid.GridRegistry;
import com.ae2toolkit.core.perm.OpsAuditLog;
import com.ae2toolkit.core.perm.Permissions;
import com.ae2toolkit.core.snapshot.SnapshotSubscriptionManager;
import com.ae2toolkit.network.PagedSnapshotCodec;
import com.ae2toolkit.network.PagedSnapshotPayload;
import com.ae2toolkit.network.PatternActionPayload;
import com.ae2toolkit.network.RequestKind;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.item.crafting.SmithingRecipe;
import net.minecraft.world.item.crafting.SmithingRecipeInput;
import net.minecraft.world.item.crafting.StonecutterRecipe;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

/**
 * 服务端样板批量原料替换与事务撤回协调器（T17）：
 * - 严格遵守安全边界：仅通过 {@link InternalInventory#setItemDirect} 改写样板编码数据，绝不增减玩家或网络物品；
 * - 强事务性：写入前全量核验所有 WILL_REPLACE 槽位区块加载、操作距离与内容哈希，任一不匹配即零写入中止；
 * - 先备份后写入：所有原始样板栈在首次写入前持久化至 {@link PatternBackupStore}；
 * - 可撤回且防复制：撤回前核验全部槽位仍为替换后的哈希，若已被外界改写/取走则零写入中止；
 * - 内存安全：预演缓存仅保存不可变记录与序列化 {@link CompoundTag}，绝不强引用 IGrid / BlockEntity / Level / 实时 ItemStack。
 */
public final class BatchReplaceOp {
    public static final String REASON_CHUNK_UNLOADED = "CHUNK_UNLOADED";
    public static final String REASON_RECIPE_NO_MATCH = "RECIPE_NO_MATCH";
    public static final String REASON_UNSUPPORTED_TYPE = "UNSUPPORTED_TYPE";
    public static final String REASON_READ_ONLY_SLOT = "READ_ONLY_SLOT";
    public static final String REASON_ENCODE_FAILED = "ENCODE_FAILED";
    public static final String REASON_OUT_OF_RANGE = "OUT_OF_RANGE";
    public static final String REASON_SLOT_MISSING = "SLOT_MISSING";
    public static final String REASON_SLOT_EMPTY = "SLOT_EMPTY";

    private static final int MAX_CACHED_PREVIEWS = 16;
    private static final long PREVIEW_TTL_MS = 5L * 60L * 1000L;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final BatchReplaceOp INSTANCE = new BatchReplaceOp();

    private final Map<String, CachedPreview> previewCache = new LinkedHashMap<>();

    private BatchReplaceOp() {
    }

    public static BatchReplaceOp getInstance() {
        return INSTANCE;
    }

    /**
     * 停服时清空全部内存预演缓存。
     */
    public synchronized void clearOnServerStop() {
        this.previewCache.clear();
    }

    /**
     * 返回当前存档已保存的样板替换备份批次概要列表（最新在前）。
     */
    public List<PatternBackupStore.BackupBatchSummary> listBackups(@Nullable MinecraftServer server) {
        if (server == null || server.overworld() == null) {
            return List.of();
        }
        return PatternBackupStore.get(server).listSummaries();
    }

    // ==================== 源原料匹配器（纯逻辑，支持独立单测） ====================

    /**
     * 源原料匹配规范：支持精确物品 ID（含可选 {@code item:} 前缀）与物品标签（{@code #namespace:path}）。
     */
    public record SourceMatcher(Mode mode, ResourceLocation id) {
        public enum Mode {
            EXACT_ITEM,
            ITEM_TAG
        }

        /**
         * 解析用户输入的源原料规范；不合法或流体前缀返回 {@link Optional#empty()}。
         */
        public static Optional<SourceMatcher> parse(@Nullable String rawSpec) {
            if (rawSpec == null) {
                return Optional.empty();
            }
            String trimmed = rawSpec.trim();
            if (trimmed.isEmpty()) {
                return Optional.empty();
            }
            if (trimmed.startsWith("#")) {
                String tagStr = trimmed.substring(1).trim();
                ResourceLocation tagId = ResourceLocation.tryParse(tagStr);
                return tagId == null ? Optional.empty() : Optional.of(new SourceMatcher(Mode.ITEM_TAG, tagId));
            }
            String normalized = stripItemPrefix(trimmed);
            if (normalized == null) {
                return Optional.empty();
            }
            ResourceLocation itemId = ResourceLocation.tryParse(normalized);
            return itemId == null ? Optional.empty() : Optional.of(new SourceMatcher(Mode.EXACT_ITEM, itemId));
        }

        /**
         * 解析目标物品 ID（允许可选 {@code item:} 前缀，拒绝标签与流体前缀）。
         */
        public static Optional<ResourceLocation> parseTargetItemId(@Nullable String rawTarget) {
            if (rawTarget == null) {
                return Optional.empty();
            }
            String trimmed = rawTarget.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                return Optional.empty();
            }
            String normalized = stripItemPrefix(trimmed);
            if (normalized == null) {
                return Optional.empty();
            }
            return Optional.ofNullable(ResourceLocation.tryParse(normalized));
        }

        /**
         * 纯逻辑物品匹配（供单元测试直接传入标签判定谓词）。
         */
        public boolean matchesItemId(@Nullable ResourceLocation candidateItemId, @Nullable Predicate<ResourceLocation> tagPredicate) {
            if (candidateItemId == null) {
                return false;
            }
            if (this.mode == Mode.EXACT_ITEM) {
                return this.id.equals(candidateItemId);
            }
            return tagPredicate != null && tagPredicate.test(this.id);
        }

        /**
         * 运行时物品匹配（使用 BuiltInRegistries 与 Item#builtInRegistryHolder#is(TagKey)）。
         */
        public boolean matchesItem(@Nullable Item item, @Nullable TagKey<Item> prebuiltTagKey) {
            if (item == null || item == Items.AIR) {
                return false;
            }
            if (this.mode == Mode.EXACT_ITEM) {
                return this.id.equals(BuiltInRegistries.ITEM.getKey(item));
            }
            TagKey<Item> key = prebuiltTagKey != null ? prebuiltTagKey : TagKey.create(Registries.ITEM, this.id);
            return item.builtInRegistryHolder().is(key);
        }

        @Nullable
        private static String stripItemPrefix(String input) {
            String lower = input.toLowerCase(Locale.ROOT);
            if (lower.startsWith("fluid:")) {
                return null;
            }
            if (lower.startsWith("item:")) {
                String rest = input.substring(5).trim();
                return rest.isEmpty() ? null : rest;
            }
            return input;
        }
    }

    // ==================== 可测试的事务执行引擎 ====================

    /**
     * 槽位实时快照与哈希对。
     */
    public record SlotState<T>(T snapshot, String contentHash) {
    }

    /**
     * 单槽待执行替换计划（不含实时游戏对象引用）。
     */
    public record PlannedMutation<T>(
            PatternSlotRef slot,
            String expectedOriginalHash,
            T replacementSnapshot,
            String replacementHash
    ) {
    }

    /**
     * 单槽备份记录。
     */
    public record BackupRecord<T>(
            PatternSlotRef slot,
            T originalSnapshot,
            String originalHash,
            String replacedHash
    ) {
    }

    /**
     * 已持久化批次的内存抽象。
     */
    public record StoredBatch<T>(
            String batchId,
            int gridId,
            boolean undone,
            List<BackupRecord<T>> records
    ) {
    }

    /**
     * 槽位读写后端接口（生产环境对接 ServerLevel + InternalInventory，单元测试对接内存 Fake）。
     */
    public interface SlotBackend<T> {
        boolean isLoaded(PatternSlotRef slot);

        boolean isInModifyRange(PatternSlotRef slot);

        @Nullable
        SlotState<T> readSlot(PatternSlotRef slot);

        boolean writeSlot(PatternSlotRef slot, T newSnapshot);
    }

    /**
     * 备份读写持久化接口（生产环境对接 PatternBackupStore，单元测试对接内存 Fake）。
     */
    public interface BackupSink<T> {
        void saveBackup(String batchId, List<BackupRecord<T>> records);

        @Nullable
        StoredBatch<T> loadBatch(String batchId);

        void markUndone(String batchId);
    }

    public enum ExecuteStatus {
        SUCCESS,
        EMPTY,
        ABORTED_UNLOADED,
        ABORTED_OUT_OF_RANGE,
        ABORTED_SLOT_MISSING,
        ABORTED_CONCURRENT_MODIFICATION,
        ABORTED_BACKUP_FAILED,
        ABORTED_WRITE_FAILED
    }

    public record ExecuteResult(
            ExecuteStatus status,
            String batchId,
            int replacedCount,
            @Nullable PatternSlotRef failedSlot
    ) {
        public boolean success() {
            return this.status == ExecuteStatus.SUCCESS;
        }
    }

    public enum UndoStatus {
        SUCCESS,
        DENIED,
        NOT_FOUND,
        ALREADY_UNDONE,
        ABORTED_UNLOADED,
        ABORTED_OUT_OF_RANGE,
        ABORTED_SLOT_MISSING,
        ABORTED_MODIFIED_EXTERNALLY,
        FAILED
    }

    public record UndoResult(
            UndoStatus status,
            String batchId,
            int gridId,
            int restoredCount,
            @Nullable PatternSlotRef failedSlot
    ) {
        public boolean success() {
            return this.status == UndoStatus.SUCCESS;
        }
    }

    /**
     * 强事务批量替换与撤回引擎：
     * - Execute：阶段1全量预检（零写入）-> 阶段2写备份 -> 阶段3逐槽写入（若异常尽力回滚）；
     * - Undo：阶段1全量核验当前内容哈希 == replacedHash（零写入）-> 阶段2原样恢复 -> 阶段3标记已撤回。
     */
    public static final class TransactionEngine {
        private TransactionEngine() {
        }

        public static <T> ExecuteResult execute(
                String batchId,
                List<PlannedMutation<T>> mutations,
                SlotBackend<T> backend,
                BackupSink<T> backupSink
        ) {
            if (mutations == null || mutations.isEmpty()) {
                return new ExecuteResult(ExecuteStatus.EMPTY, batchId, 0, null);
            }

            // Phase 1: 全量预检（零写入）
            List<BackupRecord<T>> backupRecords = new ArrayList<>(mutations.size());
            for (PlannedMutation<T> m : mutations) {
                PatternSlotRef slot = m.slot();
                if (!backend.isLoaded(slot)) {
                    return new ExecuteResult(ExecuteStatus.ABORTED_UNLOADED, batchId, 0, slot);
                }
                if (!backend.isInModifyRange(slot)) {
                    return new ExecuteResult(ExecuteStatus.ABORTED_OUT_OF_RANGE, batchId, 0, slot);
                }
                SlotState<T> live = backend.readSlot(slot);
                if (live == null) {
                    return new ExecuteResult(ExecuteStatus.ABORTED_SLOT_MISSING, batchId, 0, slot);
                }
                if (!Objects.equals(live.contentHash(), m.expectedOriginalHash())) {
                    return new ExecuteResult(ExecuteStatus.ABORTED_CONCURRENT_MODIFICATION, batchId, 0, slot);
                }
                backupRecords.add(new BackupRecord<>(slot, live.snapshot(), live.contentHash(), m.replacementHash()));
            }

            // Phase 2: 写入任意槽位前，先持久化全部原始备份
            try {
                backupSink.saveBackup(batchId, backupRecords);
            } catch (Throwable t) {
                Ae2Toolkit.LOGGER.error("[ae2toolkit] Failed to persist pattern backup batch {}, aborting with zero writes", batchId, t);
                return new ExecuteResult(ExecuteStatus.ABORTED_BACKUP_FAILED, batchId, 0, null);
            }

            // Phase 3: 逐槽写入编码数据；如发生意外失败则尽力回滚已写入槽位
            int written = 0;
            for (int i = 0; i < mutations.size(); i++) {
                PlannedMutation<T> m = mutations.get(i);
                boolean ok = false;
                try {
                    ok = backend.writeSlot(m.slot(), m.replacementSnapshot());
                } catch (Throwable t) {
                    Ae2Toolkit.LOGGER.error("[ae2toolkit] Unexpected write error at slot {}", m.slot().slotKey(), t);
                }
                if (!ok) {
                    for (int j = written - 1; j >= 0; j--) {
                        BackupRecord<T> orig = backupRecords.get(j);
                        try {
                            backend.writeSlot(orig.slot(), orig.originalSnapshot());
                        } catch (Throwable rollbackErr) {
                            Ae2Toolkit.LOGGER.error("[ae2toolkit] Rollback failed at slot {}", orig.slot().slotKey(), rollbackErr);
                        }
                    }
                    backupSink.markUndone(batchId);
                    return new ExecuteResult(ExecuteStatus.ABORTED_WRITE_FAILED, batchId, 0, m.slot());
                }
                written++;
            }

            return new ExecuteResult(ExecuteStatus.SUCCESS, batchId, written, null);
        }

        public static <T> UndoResult undo(
                String batchId,
                SlotBackend<T> backend,
                BackupSink<T> backupSink
        ) {
            StoredBatch<T> batch = backupSink.loadBatch(batchId);
            if (batch == null) {
                return new UndoResult(UndoStatus.NOT_FOUND, batchId, -1, 0, null);
            }
            if (batch.undone()) {
                return new UndoResult(UndoStatus.ALREADY_UNDONE, batchId, batch.gridId(), 0, null);
            }

            // Phase 1: 撤回前全量核验（确保无外界改写/取走，杜绝覆盖或刷物品）
            for (BackupRecord<T> rec : batch.records()) {
                PatternSlotRef slot = rec.slot();
                if (!backend.isLoaded(slot)) {
                    return new UndoResult(UndoStatus.ABORTED_UNLOADED, batchId, batch.gridId(), 0, slot);
                }
                if (!backend.isInModifyRange(slot)) {
                    return new UndoResult(UndoStatus.ABORTED_OUT_OF_RANGE, batchId, batch.gridId(), 0, slot);
                }
                SlotState<T> live = backend.readSlot(slot);
                if (live == null) {
                    return new UndoResult(UndoStatus.ABORTED_SLOT_MISSING, batchId, batch.gridId(), 0, slot);
                }
                if (!Objects.equals(live.contentHash(), rec.replacedHash())) {
                    return new UndoResult(UndoStatus.ABORTED_MODIFIED_EXTERNALLY, batchId, batch.gridId(), 0, slot);
                }
            }

            // Phase 2: 逐槽按备份原样恢复
            int restored = 0;
            for (BackupRecord<T> rec : batch.records()) {
                boolean ok = false;
                try {
                    ok = backend.writeSlot(rec.slot(), rec.originalSnapshot());
                } catch (Throwable t) {
                    Ae2Toolkit.LOGGER.error("[ae2toolkit] Unexpected undo write error at slot {}", rec.slot().slotKey(), t);
                }
                if (!ok) {
                    return new UndoResult(UndoStatus.FAILED, batchId, batch.gridId(), restored, rec.slot());
                }
                restored++;
            }

            // Phase 3: 标记批次已撤回
            backupSink.markUndone(batchId);
            return new UndoResult(UndoStatus.SUCCESS, batchId, batch.gridId(), restored, null);
        }
    }

    // ==================== C2S 动作分发入口 ====================

    /**
     * 处理已通过基础查看权限与 gridId 校验的 C2S {@link PatternActionPayload}。
     */
    public void handleAction(ServerPlayer player, PatternActionPayload payload, IGrid verifiedGrid) {
        switch (payload.action()) {
            case REFRESH_INDEX -> {
                SnapshotSubscriptionManager.getInstance().updatePatternSubscription(
                        player, payload.gridId(), payload.page(), payload.primaryArg()
                );
                PatternIndex.getInstance().refreshAndSendPatternSnapshotsToPlayer(
                        player,
                        0,
                        payload.gridId(),
                        verifiedGrid,
                        payload.page(),
                        payload.primaryArg()
                );
            }
            case QUERY_DEPENDENCY -> PatternIndex.getInstance().queryDependencyAsync(
                    player,
                    0,
                    payload.gridId(),
                    verifiedGrid,
                    payload.primaryArg(),
                    payload.maxDepth(),
                    true
            );
            case DRY_RUN_REPLACE -> handleDryRun(player, payload, verifiedGrid);
            case EXECUTE_REPLACE -> handleExecute(player, payload, verifiedGrid);
            case UNDO_REPLACE -> {
                MinecraftServer server = player.getServer();
                if (server != null) {
                    undo(server, player, player.createCommandSourceStack(), payload.primaryArg());
                }
            }
        }
    }

    // ==================== Dry-Run 预演 ====================

    private void handleDryRun(ServerPlayer player, PatternActionPayload payload, IGrid verifiedGrid) {
        if (!Permissions.canModify(player, verifiedGrid)) {
            player.sendSystemMessage(
                    Component.translatable("ae2toolkit.pattern.replace.denied").withStyle(ChatFormatting.RED)
            );
            return;
        }
        MinecraftServer server = player.getServer();
        if (server == null) {
            return;
        }

        ReplaceSpec spec = new ReplaceSpec(
                payload.primaryArg(),
                payload.secondaryArg(),
                payload.scope(),
                payload.slotKeys()
        );

        Optional<SourceMatcher> matcherOpt = SourceMatcher.parse(spec.sourceSpec());
        if (matcherOpt.isEmpty()) {
            player.sendSystemMessage(
                    Component.translatable("ae2toolkit.pattern.replace.invalid_source", spec.sourceSpec())
                            .withStyle(ChatFormatting.RED)
            );
            return;
        }
        Optional<ResourceLocation> targetIdOpt = SourceMatcher.parseTargetItemId(spec.targetItemId());
        if (targetIdOpt.isEmpty()) {
            player.sendSystemMessage(
                    Component.translatable("ae2toolkit.pattern.replace.invalid_target", spec.targetItemId())
                            .withStyle(ChatFormatting.RED)
            );
            return;
        }
        Item targetItem = BuiltInRegistries.ITEM.getOptional(targetIdOpt.get()).orElse(Items.AIR);
        if (targetItem == Items.AIR) {
            player.sendSystemMessage(
                    Component.translatable("ae2toolkit.pattern.replace.invalid_target", spec.targetItemId())
                            .withStyle(ChatFormatting.RED)
            );
            return;
        }

        SourceMatcher matcher = matcherOpt.get();
        TagKey<Item> prebuiltTag = matcher.mode() == SourceMatcher.Mode.ITEM_TAG
                ? TagKey.create(Registries.ITEM, matcher.id())
                : null;

        // 强制刷新以保证预演基于最新样板状态
        PatternIndex.GridPatternSnapshot snapshot = PatternIndex.getInstance().forceRefresh(payload.gridId(), verifiedGrid);
        Set<String> scopeFilterKeys = (spec.scope() == ReplaceScope.ALL_GRID)
                ? null
                : new HashSet<>(spec.selectedSlotKeys());

        List<DryRunEntry> allEntries = new ArrayList<>();
        List<PlannedMutation<CompoundTag>> plannedMutations = new ArrayList<>();
        int willReplace = 0;
        int skipped = 0;
        int unchanged = 0;
        int unloadedSkipped = 0;

        for (PatternEntrySnapshot entry : snapshot.entries()) {
            if (scopeFilterKeys != null) {
                String slotKey = entry.slot() != null ? entry.slot().slotKey() : "";
                if (!scopeFilterKeys.contains(slotKey) && !scopeFilterKeys.contains(entry.patternKey())) {
                    continue;
                }
            }

            Evaluation eval = evaluateEntry(server, player, entry, matcher, prebuiltTag, targetItem);
            allEntries.add(eval.entry());
            switch (eval.entry().status()) {
                case WILL_REPLACE -> {
                    willReplace++;
                    if (eval.mutation() != null) {
                        plannedMutations.add(eval.mutation());
                    }
                }
                case SKIPPED -> {
                    skipped++;
                    if (REASON_CHUNK_UNLOADED.equals(eval.entry().reasonCode())) {
                        unloadedSkipped++;
                    }
                }
                case UNCHANGED -> unchanged++;
            }
        }

        // 预演列表排序：WILL_REPLACE 优先，其次 SKIPPED，最后 UNCHANGED；保留全部变更与跳过项
        allEntries.sort(Comparator.comparingInt((DryRunEntry e) -> e.status().ordinal()));
        List<DryRunEntry> wireEntries = allEntries.size() > BatchReplaceCodec.MAX_PREVIEW_ENTRIES
                ? List.copyOf(allEntries.subList(0, BatchReplaceCodec.MAX_PREVIEW_ENTRIES))
                : List.copyOf(allEntries);

        String previewId = generateShortId();
        DryRunPreview preview = new DryRunPreview(
                previewId,
                payload.gridId(),
                spec,
                wireEntries,
                willReplace,
                skipped,
                unchanged,
                unloadedSkipped
        );

        putCachedPreview(new CachedPreview(
                previewId,
                payload.gridId(),
                player.getUUID(),
                System.currentTimeMillis(),
                spec,
                List.copyOf(plannedMutations)
        ));

        List<PagedSnapshotPayload> pages = PagedSnapshotCodec.encodeAllPages(
                0,
                BatchReplaceCodec.CHANNEL_PATTERN_REPLACE_PREVIEW,
                payload.gridId(),
                List.of(preview),
                1,
                PagedSnapshotPayload.SAFE_DATA_BYTES,
                BatchReplaceCodec::encodePreview
        );
        PacketDistributor.sendToPlayer(player, pages.get(0));

        Ae2Toolkit.LOGGER.debug(
                "[ae2toolkit] Dry-run {} on grid #{}: source='{}' target='{}' scope={} willReplace={} skipped={} unloaded={} unchanged={}",
                previewId, payload.gridId(), spec.sourceSpec(), spec.targetItemId(), spec.scope(),
                willReplace, skipped, unloadedSkipped, unchanged
        );
    }

    private record Evaluation(DryRunEntry entry, @Nullable PlannedMutation<CompoundTag> mutation) {
    }

    private Evaluation evaluateEntry(
            MinecraftServer server,
            ServerPlayer player,
            PatternEntrySnapshot entry,
            SourceMatcher matcher,
            @Nullable TagKey<Item> prebuiltTag,
            Item targetItem
    ) {
        PatternSlotRef slot = entry.slot();
        String beforeFallback = entry.displayLabel();

        if (slot == null || !slot.editable() || slot.slotIndex() < 0) {
            if (snapshotInputsMayMatch(entry, matcher, prebuiltTag, targetItem)) {
                return new Evaluation(new DryRunEntry(
                        slot,
                        entry.patternKey(),
                        DryRunEntry.Status.SKIPPED,
                        REASON_READ_ONLY_SLOT,
                        slot != null ? slot.providerLabel() : "",
                        beforeFallback,
                        "",
                        entry.contentHash()
                ), null);
            }
            return new Evaluation(unchangedEntry(entry, beforeFallback, entry.contentHash()), null);
        }

        ServerLevel level = resolveLevel(server, slot.dimension());
        if (!slot.chunkLoaded() || level == null || !level.isLoaded(slot.pos())) {
            return new Evaluation(new DryRunEntry(
                    slot,
                    entry.patternKey(),
                    DryRunEntry.Status.SKIPPED,
                    REASON_CHUNK_UNLOADED,
                    formatPos(slot.dimension(), slot.pos()),
                    beforeFallback,
                    "",
                    entry.contentHash()
            ), null);
        }

        Optional<InternalInventory> invOpt = Ae2PatternAccess.findPatternInventory(level, slot.pos(), slot.side());
        if (invOpt.isEmpty() || slot.slotIndex() >= invOpt.get().size()) {
            return new Evaluation(new DryRunEntry(
                    slot,
                    entry.patternKey(),
                    DryRunEntry.Status.SKIPPED,
                    REASON_SLOT_MISSING,
                    slot.slotKey(),
                    beforeFallback,
                    "",
                    entry.contentHash()
            ), null);
        }

        ItemStack liveStack = invOpt.get().getStackInSlot(slot.slotIndex());
        if (liveStack == null || liveStack.isEmpty()) {
            return new Evaluation(new DryRunEntry(
                    slot,
                    entry.patternKey(),
                    DryRunEntry.Status.SKIPPED,
                    REASON_SLOT_EMPTY,
                    slot.slotKey(),
                    beforeFallback,
                    "",
                    entry.contentHash()
            ), null);
        }

        ItemStack copy = liveStack.copy();
        String currentHash = Ae2PatternAccess.computePatternContentHash(copy, level);

        // 1. 处理样板（Processing Pattern）
        EncodedProcessingPattern epp = copy.get(AEComponents.ENCODED_PROCESSING_PATTERN);
        if (epp != null) {
            return evaluateProcessing(player, level, entry, slot, epp, currentHash, matcher, prebuiltTag, targetItem);
        }

        // 2. 合成样板（Crafting Pattern）
        EncodedCraftingPattern ecp = copy.get(AEComponents.ENCODED_CRAFTING_PATTERN);
        if (ecp != null) {
            return evaluateCrafting(player, level, entry, slot, ecp, currentHash, matcher, prebuiltTag, targetItem);
        }

        // 3. 切石机样板（Stonecutting Pattern）
        EncodedStonecuttingPattern esp = copy.get(AEComponents.ENCODED_STONECUTTING_PATTERN);
        if (esp != null) {
            return evaluateStonecutting(player, level, entry, slot, esp, currentHash, matcher, prebuiltTag, targetItem);
        }

        // 4. 锻造台样板（Smithing Pattern）
        EncodedSmithingTablePattern estp = copy.get(AEComponents.ENCODED_SMITHING_TABLE_PATTERN);
        if (estp != null) {
            return evaluateSmithing(player, level, entry, slot, estp, currentHash, matcher, prebuiltTag, targetItem);
        }

        // 5. 其他未知/第三方样板类型
        if (snapshotInputsMayMatch(entry, matcher, prebuiltTag, targetItem)) {
            return new Evaluation(new DryRunEntry(
                    slot,
                    entry.patternKey(),
                    DryRunEntry.Status.SKIPPED,
                    REASON_UNSUPPORTED_TYPE,
                    BuiltInRegistries.ITEM.getKey(copy.getItem()).toString(),
                    beforeFallback,
                    "",
                    currentHash
            ), null);
        }
        return new Evaluation(unchangedEntry(entry, beforeFallback, currentHash), null);
    }

    private Evaluation evaluateProcessing(
            ServerPlayer player,
            ServerLevel level,
            PatternEntrySnapshot entry,
            PatternSlotRef slot,
            EncodedProcessingPattern epp,
            String currentHash,
            SourceMatcher matcher,
            @Nullable TagKey<Item> prebuiltTag,
            Item targetItem
    ) {
        List<GenericStack> oldInputs = epp.sparseInputs();
        List<GenericStack> newInputs = new ArrayList<>(oldInputs.size());
        AEItemKey targetKey = AEItemKey.of(targetItem);
        boolean changed = false;

        for (GenericStack gs : oldInputs) {
            if (gs != null && gs.what() instanceof AEItemKey itemKey) {
                Item item = itemKey.getItem();
                if (item != targetItem && matcher.matchesItem(item, prebuiltTag)) {
                    newInputs.add(new GenericStack(targetKey, gs.amount()));
                    changed = true;
                    continue;
                }
            }
            newInputs.add(gs);
        }

        String beforeSummary = summarizeProcessing(oldInputs, epp.sparseOutputs());
        if (!changed) {
            return new Evaluation(unchangedEntry(entry, beforeSummary, currentHash), null);
        }
        if (!Permissions.isWithinModifyRange(player, level, slot.pos())) {
            return new Evaluation(outOfRangeEntry(entry, slot, beforeSummary, currentHash), null);
        }

        List<GenericStack> outputsCopy = new ArrayList<>(epp.sparseOutputs());
        if (outputsCopy.isEmpty() || outputsCopy.get(0) == null) {
            return new Evaluation(encodeFailedEntry(entry, slot, beforeSummary, currentHash, "Primary output is empty"), null);
        }

        try {
            ItemStack encoded = PatternDetailsHelper.encodeProcessingPattern(newInputs, outputsCopy);
            if (encoded.isEmpty() || PatternDetailsHelper.decodePattern(encoded, level) == null) {
                return new Evaluation(encodeFailedEntry(entry, slot, beforeSummary, currentHash, "Decoded null after re-encode"), null);
            }
            String afterSummary = summarizeProcessing(newInputs, outputsCopy);
            return buildWillReplace(level, entry, slot, currentHash, encoded, beforeSummary, afterSummary);
        } catch (Throwable t) {
            return new Evaluation(encodeFailedEntry(entry, slot, beforeSummary, currentHash, safeMessage(t)), null);
        }
    }

    private Evaluation evaluateCrafting(
            ServerPlayer player,
            ServerLevel level,
            PatternEntrySnapshot entry,
            PatternSlotRef slot,
            EncodedCraftingPattern ecp,
            String currentHash,
            SourceMatcher matcher,
            @Nullable TagKey<Item> prebuiltTag,
            Item targetItem
    ) {
        ItemStack[] newInputs = new ItemStack[9];
        List<ItemStack> oldInputs = ecp.inputs();
        boolean changed = false;
        for (int i = 0; i < 9; i++) {
            ItemStack orig = (i < oldInputs.size() && oldInputs.get(i) != null) ? oldInputs.get(i) : ItemStack.EMPTY;
            if (!orig.isEmpty() && orig.getItem() != targetItem && matcher.matchesItem(orig.getItem(), prebuiltTag)) {
                newInputs[i] = new ItemStack(targetItem, 1);
                changed = true;
            } else {
                newInputs[i] = orig.isEmpty() ? ItemStack.EMPTY : orig.copy();
            }
        }

        String beforeSummary = summarizeItems(oldInputs, ecp.result());
        if (!changed) {
            return new Evaluation(unchangedEntry(entry, beforeSummary, currentHash), null);
        }
        if (!Permissions.isWithinModifyRange(player, level, slot.pos())) {
            return new Evaluation(outOfRangeEntry(entry, slot, beforeSummary, currentHash), null);
        }

        NonNullList<ItemStack> grid = NonNullList.withSize(9, ItemStack.EMPTY);
        for (int i = 0; i < 9; i++) {
            grid.set(i, newInputs[i]);
        }
        CraftingInput craftingInput = CraftingInput.of(3, 3, grid);
        Optional<RecipeHolder<CraftingRecipe>> recipeOpt = findMatchingCraftingRecipe(level, ecp.recipeId(), craftingInput);
        if (recipeOpt.isEmpty()) {
            return new Evaluation(new DryRunEntry(
                    slot,
                    entry.patternKey(),
                    DryRunEntry.Status.SKIPPED,
                    REASON_RECIPE_NO_MATCH,
                    ecp.recipeId().toString(),
                    beforeSummary,
                    "",
                    currentHash
            ), null);
        }

        RecipeHolder<CraftingRecipe> recipe = recipeOpt.get();
        ItemStack assembled = recipe.value().assemble(craftingInput, level.registryAccess());
        if (assembled.isEmpty()) {
            return new Evaluation(new DryRunEntry(
                    slot,
                    entry.patternKey(),
                    DryRunEntry.Status.SKIPPED,
                    REASON_RECIPE_NO_MATCH,
                    recipe.id().toString(),
                    beforeSummary,
                    "",
                    currentHash
            ), null);
        }

        try {
            ItemStack encoded = PatternDetailsHelper.encodeCraftingPattern(
                    recipe, newInputs, assembled, ecp.canSubstitute(), ecp.canSubstituteFluids()
            );
            if (encoded.isEmpty() || PatternDetailsHelper.decodePattern(encoded, level) == null) {
                return new Evaluation(encodeFailedEntry(entry, slot, beforeSummary, currentHash, "Decoded null after re-encode"), null);
            }
            String afterSummary = summarizeItems(List.of(newInputs), assembled);
            return buildWillReplace(level, entry, slot, currentHash, encoded, beforeSummary, afterSummary);
        } catch (Throwable t) {
            return new Evaluation(encodeFailedEntry(entry, slot, beforeSummary, currentHash, safeMessage(t)), null);
        }
    }

    private Evaluation evaluateStonecutting(
            ServerPlayer player,
            ServerLevel level,
            PatternEntrySnapshot entry,
            PatternSlotRef slot,
            EncodedStonecuttingPattern esp,
            String currentHash,
            SourceMatcher matcher,
            @Nullable TagKey<Item> prebuiltTag,
            Item targetItem
    ) {
        ItemStack origIn = esp.input();
        String beforeSummary = describeStack(origIn) + " -> " + describeStack(esp.output());
        if (origIn.isEmpty() || origIn.getItem() == targetItem || !matcher.matchesItem(origIn.getItem(), prebuiltTag)) {
            return new Evaluation(unchangedEntry(entry, beforeSummary, currentHash), null);
        }
        if (!Permissions.isWithinModifyRange(player, level, slot.pos())) {
            return new Evaluation(outOfRangeEntry(entry, slot, beforeSummary, currentHash), null);
        }

        ItemStack newInput = new ItemStack(targetItem, 1);
        SingleRecipeInput singleInput = new SingleRecipeInput(newInput);
        Optional<RecipeHolder<StonecutterRecipe>> recipeOpt = findMatchingStonecuttingRecipe(
                level, esp.recipeId(), singleInput, esp.output()
        );
        if (recipeOpt.isEmpty()) {
            return new Evaluation(new DryRunEntry(
                    slot,
                    entry.patternKey(),
                    DryRunEntry.Status.SKIPPED,
                    REASON_RECIPE_NO_MATCH,
                    esp.recipeId().toString(),
                    beforeSummary,
                    "",
                    currentHash
            ), null);
        }

        RecipeHolder<StonecutterRecipe> recipe = recipeOpt.get();
        ItemStack assembled = recipe.value().assemble(singleInput, level.registryAccess());
        AEItemKey inKey = AEItemKey.of(newInput);
        AEItemKey outKey = AEItemKey.of(assembled);
        if (assembled.isEmpty() || inKey == null || outKey == null) {
            return new Evaluation(new DryRunEntry(
                    slot,
                    entry.patternKey(),
                    DryRunEntry.Status.SKIPPED,
                    REASON_RECIPE_NO_MATCH,
                    recipe.id().toString(),
                    beforeSummary,
                    "",
                    currentHash
            ), null);
        }

        try {
            ItemStack encoded = PatternDetailsHelper.encodeStonecuttingPattern(recipe, inKey, outKey, esp.canSubstitute());
            if (encoded.isEmpty() || PatternDetailsHelper.decodePattern(encoded, level) == null) {
                return new Evaluation(encodeFailedEntry(entry, slot, beforeSummary, currentHash, "Decoded null after re-encode"), null);
            }
            String afterSummary = describeStack(newInput) + " -> " + describeStack(assembled);
            return buildWillReplace(level, entry, slot, currentHash, encoded, beforeSummary, afterSummary);
        } catch (Throwable t) {
            return new Evaluation(encodeFailedEntry(entry, slot, beforeSummary, currentHash, safeMessage(t)), null);
        }
    }

    private Evaluation evaluateSmithing(
            ServerPlayer player,
            ServerLevel level,
            PatternEntrySnapshot entry,
            PatternSlotRef slot,
            EncodedSmithingTablePattern estp,
            String currentHash,
            SourceMatcher matcher,
            @Nullable TagKey<Item> prebuiltTag,
            Item targetItem
    ) {
        ItemStack oldTemplate = estp.template();
        ItemStack oldBase = estp.base();
        ItemStack oldAddition = estp.addition();

        ItemStack newTemplate = replaceSingleIfMatches(oldTemplate, matcher, prebuiltTag, targetItem);
        ItemStack newBase = replaceSingleIfMatches(oldBase, matcher, prebuiltTag, targetItem);
        ItemStack newAddition = replaceSingleIfMatches(oldAddition, matcher, prebuiltTag, targetItem);

        boolean changed = (newTemplate != oldTemplate) || (newBase != oldBase) || (newAddition != oldAddition);
        String beforeSummary = summarizeItems(List.of(oldTemplate, oldBase, oldAddition), estp.resultItem());
        if (!changed) {
            return new Evaluation(unchangedEntry(entry, beforeSummary, currentHash), null);
        }
        if (!Permissions.isWithinModifyRange(player, level, slot.pos())) {
            return new Evaluation(outOfRangeEntry(entry, slot, beforeSummary, currentHash), null);
        }

        SmithingRecipeInput smithingInput = new SmithingRecipeInput(newTemplate, newBase, newAddition);
        Optional<RecipeHolder<SmithingRecipe>> recipeOpt = findMatchingSmithingRecipe(level, estp.recipeId(), smithingInput);
        if (recipeOpt.isEmpty()) {
            return new Evaluation(new DryRunEntry(
                    slot,
                    entry.patternKey(),
                    DryRunEntry.Status.SKIPPED,
                    REASON_RECIPE_NO_MATCH,
                    estp.recipeId().toString(),
                    beforeSummary,
                    "",
                    currentHash
            ), null);
        }

        RecipeHolder<SmithingRecipe> recipe = recipeOpt.get();
        ItemStack assembled = recipe.value().assemble(smithingInput, level.registryAccess());
        AEItemKey tKey = AEItemKey.of(newTemplate);
        AEItemKey bKey = AEItemKey.of(newBase);
        AEItemKey aKey = AEItemKey.of(newAddition);
        AEItemKey oKey = AEItemKey.of(assembled);
        if (assembled.isEmpty() || tKey == null || bKey == null || aKey == null || oKey == null) {
            return new Evaluation(new DryRunEntry(
                    slot,
                    entry.patternKey(),
                    DryRunEntry.Status.SKIPPED,
                    REASON_RECIPE_NO_MATCH,
                    recipe.id().toString(),
                    beforeSummary,
                    "",
                    currentHash
            ), null);
        }

        try {
            ItemStack encoded = PatternDetailsHelper.encodeSmithingTablePattern(
                    recipe, tKey, bKey, aKey, oKey, estp.canSubstitute()
            );
            if (encoded.isEmpty() || PatternDetailsHelper.decodePattern(encoded, level) == null) {
                return new Evaluation(encodeFailedEntry(entry, slot, beforeSummary, currentHash, "Decoded null after re-encode"), null);
            }
            String afterSummary = summarizeItems(List.of(newTemplate, newBase, newAddition), assembled);
            return buildWillReplace(level, entry, slot, currentHash, encoded, beforeSummary, afterSummary);
        } catch (Throwable t) {
            return new Evaluation(encodeFailedEntry(entry, slot, beforeSummary, currentHash, safeMessage(t)), null);
        }
    }

    private Evaluation buildWillReplace(
            ServerLevel level,
            PatternEntrySnapshot entry,
            PatternSlotRef slot,
            String originalHash,
            ItemStack encodedReplacement,
            String beforeSummary,
            String afterSummary
    ) {
        String replacedHash = Ae2PatternAccess.computePatternContentHash(encodedReplacement, level);
        CompoundTag replacementTag = saveStackToTag(encodedReplacement, level);
        DryRunEntry dryEntry = new DryRunEntry(
                slot,
                entry.patternKey(),
                DryRunEntry.Status.WILL_REPLACE,
                "",
                "",
                beforeSummary,
                afterSummary,
                originalHash
        );
        PlannedMutation<CompoundTag> mutation = new PlannedMutation<>(slot, originalHash, replacementTag, replacedHash);
        return new Evaluation(dryEntry, mutation);
    }

    // ==================== 事务执行（Execute） ====================

    private void handleExecute(ServerPlayer player, PatternActionPayload payload, IGrid verifiedGrid) {
        if (!Permissions.canModify(player, verifiedGrid)) {
            player.sendSystemMessage(
                    Component.translatable("ae2toolkit.pattern.replace.denied").withStyle(ChatFormatting.RED)
            );
            return;
        }
        MinecraftServer server = player.getServer();
        if (server == null) {
            return;
        }

        String previewId = payload.primaryArg().trim();
        CachedPreview cached = getValidCachedPreview(previewId);
        if (cached == null || cached.gridId() != payload.gridId()) {
            player.sendSystemMessage(
                    Component.translatable("ae2toolkit.pattern.replace.preview_expired").withStyle(ChatFormatting.RED)
            );
            return;
        }
        if (!cached.ownerPlayerUuid().equals(player.getUUID())
                && !player.hasPermissions(Ae2ToolkitConfig.getModifyOpLevel())) {
            player.sendSystemMessage(
                    Component.translatable("ae2toolkit.pattern.replace.denied").withStyle(ChatFormatting.RED)
            );
            return;
        }
        if (cached.mutations().isEmpty()) {
            removeCachedPreview(previewId);
            player.sendSystemMessage(
                    Component.translatable("ae2toolkit.pattern.replace.nothing_to_do").withStyle(ChatFormatting.YELLOW)
            );
            return;
        }

        String batchId = generateShortId();
        ServerSlotBackend backend = new ServerSlotBackend(server, player);
        PatternBackupStore store = PatternBackupStore.get(server);
        ServerBackupSink sink = new ServerBackupSink(
                store,
                payload.gridId(),
                player.getGameProfile().getName(),
                player.getUUID(),
                cached.spec().sourceSpec(),
                cached.spec().targetItemId()
        );

        ExecuteResult result = TransactionEngine.execute(batchId, cached.mutations(), backend, sink);
        if (!result.success()) {
            String failedLoc = result.failedSlot() != null
                    ? formatPos(result.failedSlot().dimension(), result.failedSlot().pos()) + " #" + result.failedSlot().slotIndex()
                    : "-";
            Component errorMsg = switch (result.status()) {
                case ABORTED_UNLOADED -> Component.translatable("ae2toolkit.pattern.replace.abort_unloaded", failedLoc);
                case ABORTED_OUT_OF_RANGE -> Component.translatable(
                        "ae2toolkit.pattern.replace.abort_out_of_range", Ae2ToolkitConfig.getModifyMaxDistance(), failedLoc
                );
                case ABORTED_CONCURRENT_MODIFICATION, ABORTED_SLOT_MISSING ->
                        Component.translatable("ae2toolkit.pattern.replace.abort_conflict", failedLoc);
                default -> Component.translatable("ae2toolkit.pattern.replace.abort_failed", result.status().name());
            };
            player.sendSystemMessage(errorMsg.copy().withStyle(ChatFormatting.RED));
            Ae2Toolkit.LOGGER.debug(
                    "[ae2toolkit] Batch replace {} aborted on grid #{} (status={}, slot={})",
                    batchId, payload.gridId(), result.status(), failedLoc
            );
            return;
        }

        // 成功：消费预演缓存、写审计日志、失效并刷新样板索引、发送带可点击 Undo 按钮的反馈
        removeCachedPreview(previewId);
        PatternIndex.getInstance().invalidate(verifiedGrid);

        OpsAuditLog.record(
                player,
                "PATTERN_BATCH_REPLACE",
                payload.gridId(),
                String.format(
                        "batchId=%s count=%d scope=%s source='%s' target='%s'",
                        batchId,
                        result.replacedCount(),
                        cached.spec().scope().name(),
                        cached.spec().sourceSpec(),
                        cached.spec().targetItemId()
                )
        );

        String undoCmd = "/ae2toolkit pattern undo " + batchId;
        MutableComponent undoBtn = Component.translatable("ae2toolkit.pattern.replace.undo_button")
                .withStyle(style -> style
                        .withColor(ChatFormatting.YELLOW)
                        .withUnderlined(true)
                        .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, undoCmd))
                        .withHoverEvent(new HoverEvent(
                                HoverEvent.Action.SHOW_TEXT,
                                Component.translatable("ae2toolkit.pattern.replace.undo_hint", undoCmd)
                        )));

        MutableComponent feedback = Component.translatable(
                "ae2toolkit.pattern.replace.executed",
                result.replacedCount(),
                batchId
        ).withStyle(ChatFormatting.GREEN).append(Component.literal(" ")).append(undoBtn);
        player.sendSystemMessage(feedback);

        PatternIndex.getInstance().forceRefresh(payload.gridId(), verifiedGrid);
        SnapshotSubscriptionManager.getInstance().notifyGridSubscribers(payload.gridId(), RequestKind.PATTERN_SNAPSHOT);
        if (SnapshotSubscriptionManager.getInstance().getActiveSubscriptionCount() == 0) {
            PatternIndex.getInstance().sendPatternSnapshotsToPlayer(player, 0, payload.gridId(), verifiedGrid, 0, "");
        }
    }

    // ==================== 事务撤回（Undo） ====================

    /**
     * 执行指定批次的样板替换撤回（供 C2S {@code UNDO_REPLACE} 与 {@code /ae2toolkit pattern undo <batchId>} 共用）。
     */
    public UndoResult undo(
            MinecraftServer server,
            @Nullable ServerPlayer player,
            CommandSourceStack source,
            String batchId
    ) {
        String trimmedId = batchId == null ? "" : batchId.trim();
        if (trimmedId.isEmpty()) {
            source.sendFailure(Component.translatable("ae2toolkit.pattern.undo.not_found", ""));
            return new UndoResult(UndoStatus.NOT_FOUND, "", -1, 0, null);
        }

        PatternBackupStore store = PatternBackupStore.get(server);
        Optional<PatternBackupStore.BackupBatch> batchOpt = store.getBatch(trimmedId);
        if (batchOpt.isEmpty()) {
            source.sendFailure(Component.translatable("ae2toolkit.pattern.undo.not_found", trimmedId));
            return new UndoResult(UndoStatus.NOT_FOUND, trimmedId, -1, 0, null);
        }

        PatternBackupStore.BackupBatch batch = batchOpt.get();
        if (!canUndoBatch(server, player, source, batch)) {
            source.sendFailure(Component.translatable("ae2toolkit.pattern.undo.denied"));
            return new UndoResult(UndoStatus.DENIED, trimmedId, batch.gridId(), 0, null);
        }

        ServerSlotBackend backend = new ServerSlotBackend(server, player);
        ServerBackupSink sink = new ServerBackupSink(store, batch.gridId(), "", null, "", "");
        UndoResult result = TransactionEngine.undo(trimmedId, backend, sink);

        if (!result.success()) {
            String failedLoc = result.failedSlot() != null
                    ? formatPos(result.failedSlot().dimension(), result.failedSlot().pos()) + " #" + result.failedSlot().slotIndex()
                    : "-";
            Component err = switch (result.status()) {
                case ALREADY_UNDONE -> Component.translatable("ae2toolkit.pattern.undo.already_undone", trimmedId);
                case ABORTED_UNLOADED -> Component.translatable("ae2toolkit.pattern.undo.abort_unloaded", failedLoc);
                case ABORTED_OUT_OF_RANGE -> Component.translatable(
                        "ae2toolkit.pattern.undo.abort_out_of_range", failedLoc, Ae2ToolkitConfig.getModifyMaxDistance()
                );
                case ABORTED_MODIFIED_EXTERNALLY, ABORTED_SLOT_MISSING ->
                        Component.translatable("ae2toolkit.pattern.undo.abort_modified", failedLoc);
                default -> Component.translatable("ae2toolkit.pattern.undo.failed", result.status().name());
            };
            source.sendFailure(err);
            return result;
        }

        PatternIndex.getInstance().invalidateAll();
        OpsAuditLog.record(
                player,
                "PATTERN_BATCH_UNDO",
                batch.gridId(),
                String.format("batchId=%s restored=%d", trimmedId, result.restoredCount())
        );

        source.sendSuccess(
                () -> Component.translatable("ae2toolkit.pattern.undo.success", trimmedId, result.restoredCount())
                        .withStyle(ChatFormatting.GREEN),
                false
        );

        Optional<IGrid> liveGrid = GridRegistry.getInstance().getGridById(batch.gridId());
        if (liveGrid.isPresent()) {
            PatternIndex.getInstance().forceRefresh(batch.gridId(), liveGrid.get());
            SnapshotSubscriptionManager.getInstance().notifyGridSubscribers(batch.gridId(), RequestKind.PATTERN_SNAPSHOT);
            if (player != null && Permissions.canView(player, liveGrid.get())
                    && SnapshotSubscriptionManager.getInstance().getActiveSubscriptionCount() == 0) {
                PatternIndex.getInstance().sendPatternSnapshotsToPlayer(
                        player, 0, batch.gridId(), liveGrid.get(), 0, ""
                );
            }
        }
        return result;
    }

    private static boolean canUndoBatch(
            MinecraftServer server,
            @Nullable ServerPlayer player,
            CommandSourceStack source,
            PatternBackupStore.BackupBatch batch
    ) {
        int opLevel = Ae2ToolkitConfig.getModifyOpLevel();
        if (player == null) {
            return source != null && source.hasPermission(opLevel);
        }
        if (player.hasPermissions(opLevel)) {
            return true;
        }
        Optional<IGrid> gridOpt = GridRegistry.getInstance().getGridById(batch.gridId());
        if (gridOpt.isPresent()) {
            return Permissions.canModify(player, gridOpt.get());
        }
        // 重启后 gridId 可能变化：逐槽位通过世界坐标反查所属网络并复核 canModify
        if (batch.slots().isEmpty()) {
            return false;
        }
        for (PatternBackupStore.BackupSlot slot : batch.slots()) {
            ServerLevel level = resolveLevel(server, slot.dimension());
            if (level == null || !level.isLoaded(slot.pos())) {
                return false;
            }
            Optional<IGrid> slotGrid = GridRegistry.getInstance().findGridAt(level, slot.pos(), slot.side());
            if (slotGrid.isEmpty() || !Permissions.canModify(player, slotGrid.get())) {
                return false;
            }
        }
        return true;
    }

    // ==================== 服务端后端适配器 ====================

    private static final class ServerSlotBackend implements SlotBackend<CompoundTag> {
        private final MinecraftServer server;
        @Nullable
        private final ServerPlayer actor;

        private ServerSlotBackend(MinecraftServer server, @Nullable ServerPlayer actor) {
            this.server = server;
            this.actor = actor;
        }

        @Override
        public boolean isLoaded(PatternSlotRef slot) {
            ServerLevel level = resolveLevel(this.server, slot.dimension());
            return level != null && level.isLoaded(slot.pos());
        }

        @Override
        public boolean isInModifyRange(PatternSlotRef slot) {
            if (this.actor == null) {
                return true;
            }
            ServerLevel level = resolveLevel(this.server, slot.dimension());
            return level != null && Permissions.isWithinModifyRange(this.actor, level, slot.pos());
        }

        @Nullable
        @Override
        public SlotState<CompoundTag> readSlot(PatternSlotRef slot) {
            ServerLevel level = resolveLevel(this.server, slot.dimension());
            if (level == null || !level.isLoaded(slot.pos())) {
                return null;
            }
            Optional<InternalInventory> invOpt = Ae2PatternAccess.findPatternInventory(level, slot.pos(), slot.side());
            if (invOpt.isEmpty() || slot.slotIndex() < 0 || slot.slotIndex() >= invOpt.get().size()) {
                return null;
            }
            ItemStack live = invOpt.get().getStackInSlot(slot.slotIndex());
            if (live == null || live.isEmpty()) {
                return null;
            }
            ItemStack copy = live.copy();
            String hash = Ae2PatternAccess.computePatternContentHash(copy, level);
            CompoundTag tag = saveStackToTag(copy, level);
            return new SlotState<>(tag, hash);
        }

        @Override
        public boolean writeSlot(PatternSlotRef slot, CompoundTag newSnapshot) {
            ServerLevel level = resolveLevel(this.server, slot.dimension());
            if (level == null || !level.isLoaded(slot.pos())) {
                return false;
            }
            Optional<InternalInventory> invOpt = Ae2PatternAccess.findPatternInventory(level, slot.pos(), slot.side());
            if (invOpt.isEmpty() || slot.slotIndex() < 0 || slot.slotIndex() >= invOpt.get().size()) {
                return false;
            }
            ItemStack parsed = ItemStack.parseOptional(level.registryAccess(), newSnapshot.copy());
            if (parsed.isEmpty()) {
                return false;
            }
            invOpt.get().setItemDirect(slot.slotIndex(), parsed);
            return true;
        }
    }

    private static final class ServerBackupSink implements BackupSink<CompoundTag> {
        private final PatternBackupStore store;
        private final int gridId;
        private final String actorName;
        @Nullable
        private final UUID actorUuid;
        private final String sourceSpec;
        private final String targetItemId;

        private ServerBackupSink(
                PatternBackupStore store,
                int gridId,
                String actorName,
                @Nullable UUID actorUuid,
                String sourceSpec,
                String targetItemId
        ) {
            this.store = store;
            this.gridId = gridId;
            this.actorName = actorName;
            this.actorUuid = actorUuid;
            this.sourceSpec = sourceSpec;
            this.targetItemId = targetItemId;
        }

        @Override
        public void saveBackup(String batchId, List<BackupRecord<CompoundTag>> records) {
            List<PatternBackupStore.BackupSlot> slots = new ArrayList<>(records.size());
            for (BackupRecord<CompoundTag> rec : records) {
                PatternSlotRef ref = rec.slot();
                slots.add(new PatternBackupStore.BackupSlot(
                        ref.dimension(),
                        ref.pos(),
                        ref.side(),
                        ref.slotIndex(),
                        ref.providerLabel(),
                        rec.originalSnapshot(),
                        rec.originalHash(),
                        rec.replacedHash()
                ));
            }
            this.store.putBatch(new PatternBackupStore.BackupBatch(
                    batchId,
                    this.gridId,
                    System.currentTimeMillis(),
                    this.actorName,
                    this.actorUuid,
                    this.sourceSpec,
                    this.targetItemId,
                    false,
                    0L,
                    slots
            ));
        }

        @Nullable
        @Override
        public StoredBatch<CompoundTag> loadBatch(String batchId) {
            Optional<PatternBackupStore.BackupBatch> opt = this.store.getBatch(batchId);
            if (opt.isEmpty()) {
                return null;
            }
            PatternBackupStore.BackupBatch batch = opt.get();
            List<BackupRecord<CompoundTag>> records = new ArrayList<>(batch.slots().size());
            for (PatternBackupStore.BackupSlot slot : batch.slots()) {
                records.add(new BackupRecord<>(
                        slot.toSlotRef(true),
                        slot.originalStackTagCopy(),
                        slot.originalHash(),
                        slot.replacedHash()
                ));
            }
            return new StoredBatch<>(batch.batchId(), batch.gridId(), batch.undone(), records);
        }

        @Override
        public void markUndone(String batchId) {
            this.store.markUndone(batchId, System.currentTimeMillis());
        }
    }

    // ==================== 有界预演缓存（零强引用） ====================

    private record CachedPreview(
            String previewId,
            int gridId,
            UUID ownerPlayerUuid,
            long createdAtMillis,
            ReplaceSpec spec,
            List<PlannedMutation<CompoundTag>> mutations
    ) {
    }

    private synchronized void putCachedPreview(CachedPreview preview) {
        purgeExpiredPreviewsLocked(System.currentTimeMillis());
        this.previewCache.remove(preview.previewId());
        this.previewCache.put(preview.previewId(), preview);
        while (this.previewCache.size() > MAX_CACHED_PREVIEWS) {
            Iterator<String> it = this.previewCache.keySet().iterator();
            if (it.hasNext()) {
                it.next();
                it.remove();
            } else {
                break;
            }
        }
    }

    @Nullable
    private synchronized CachedPreview getValidCachedPreview(String previewId) {
        long now = System.currentTimeMillis();
        purgeExpiredPreviewsLocked(now);
        if (previewId.isEmpty()) {
            return null;
        }
        return this.previewCache.get(previewId);
    }

    private synchronized void removeCachedPreview(String previewId) {
        this.previewCache.remove(previewId);
    }

    private void purgeExpiredPreviewsLocked(long now) {
        this.previewCache.entrySet().removeIf(e -> (now - e.getValue().createdAtMillis()) > PREVIEW_TTL_MS);
    }

    // ==================== 配方查找与辅助方法 ====================

    @SuppressWarnings("unchecked")
    private static Optional<RecipeHolder<CraftingRecipe>> findMatchingCraftingRecipe(
            Level level,
            ResourceLocation preferredId,
            CraftingInput craftingInput
    ) {
        Optional<RecipeHolder<?>> preferred = level.getRecipeManager().byKey(preferredId);
        if (preferred.isPresent()
                && preferred.get().value() instanceof CraftingRecipe recipe
                && recipe.matches(craftingInput, level)) {
            return Optional.of((RecipeHolder<CraftingRecipe>) preferred.get());
        }
        return level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, craftingInput, level);
    }

    @SuppressWarnings("unchecked")
    private static Optional<RecipeHolder<StonecutterRecipe>> findMatchingStonecuttingRecipe(
            Level level,
            ResourceLocation preferredId,
            SingleRecipeInput singleInput,
            ItemStack expectedOutput
    ) {
        Optional<RecipeHolder<?>> preferred = level.getRecipeManager().byKey(preferredId);
        if (preferred.isPresent()
                && preferred.get().value() instanceof StonecutterRecipe sr
                && sr.matches(singleInput, level)) {
            return Optional.of((RecipeHolder<StonecutterRecipe>) preferred.get());
        }
        for (RecipeHolder<StonecutterRecipe> holder : level.getRecipeManager().getRecipesFor(RecipeType.STONECUTTING, singleInput, level)) {
            ItemStack assembled = holder.value().assemble(singleInput, level.registryAccess());
            if (!assembled.isEmpty() && !expectedOutput.isEmpty() && assembled.is(expectedOutput.getItem())) {
                return Optional.of(holder);
            }
        }
        return Optional.empty();
    }

    @SuppressWarnings("unchecked")
    private static Optional<RecipeHolder<SmithingRecipe>> findMatchingSmithingRecipe(
            Level level,
            ResourceLocation preferredId,
            SmithingRecipeInput smithingInput
    ) {
        Optional<RecipeHolder<?>> preferred = level.getRecipeManager().byKey(preferredId);
        if (preferred.isPresent()
                && preferred.get().value() instanceof SmithingRecipe sr
                && sr.matches(smithingInput, level)) {
            return Optional.of((RecipeHolder<SmithingRecipe>) preferred.get());
        }
        return level.getRecipeManager().getRecipeFor(RecipeType.SMITHING, smithingInput, level);
    }

    private static ItemStack replaceSingleIfMatches(
            ItemStack original,
            SourceMatcher matcher,
            @Nullable TagKey<Item> prebuiltTag,
            Item targetItem
    ) {
        if (original == null || original.isEmpty()) {
            return original == null ? ItemStack.EMPTY : original;
        }
        if (original.getItem() != targetItem && matcher.matchesItem(original.getItem(), prebuiltTag)) {
            return new ItemStack(targetItem, 1);
        }
        return original;
    }

    private static boolean snapshotInputsMayMatch(
            PatternEntrySnapshot entry,
            SourceMatcher matcher,
            @Nullable TagKey<Item> prebuiltTag,
            Item targetItem
    ) {
        for (PatternStackRef in : entry.inputs()) {
            if (!"item".equals(in.keyType())) {
                continue;
            }
            ResourceLocation id = ResourceLocation.tryParse(in.keyId());
            if (id == null) {
                continue;
            }
            Item item = BuiltInRegistries.ITEM.getOptional(id).orElse(Items.AIR);
            if (item != Items.AIR && item != targetItem && matcher.matchesItem(item, prebuiltTag)) {
                return true;
            }
        }
        return false;
    }

    private static CompoundTag saveStackToTag(ItemStack stack, Level level) {
        Tag saved = stack.saveOptional(level.registryAccess());
        return saved instanceof CompoundTag c ? c.copy() : new CompoundTag();
    }

    @Nullable
    private static ServerLevel resolveLevel(@Nullable MinecraftServer server, @Nullable ResourceLocation dim) {
        if (server == null || dim == null) {
            return null;
        }
        ResourceKey<Level> key = ResourceKey.create(Registries.DIMENSION, dim);
        return server.getLevel(key);
    }

    private static DryRunEntry unchangedEntry(PatternEntrySnapshot entry, String summary, String hash) {
        return new DryRunEntry(
                entry.slot(),
                entry.patternKey(),
                DryRunEntry.Status.UNCHANGED,
                "",
                "",
                summary,
                summary,
                hash
        );
    }

    private static DryRunEntry outOfRangeEntry(
            PatternEntrySnapshot entry,
            PatternSlotRef slot,
            String beforeSummary,
            String hash
    ) {
        return new DryRunEntry(
                slot,
                entry.patternKey(),
                DryRunEntry.Status.SKIPPED,
                REASON_OUT_OF_RANGE,
                String.valueOf(Ae2ToolkitConfig.getModifyMaxDistance()),
                beforeSummary,
                "",
                hash
        );
    }

    private static DryRunEntry encodeFailedEntry(
            PatternEntrySnapshot entry,
            PatternSlotRef slot,
            String beforeSummary,
            String hash,
            String detail
    ) {
        return new DryRunEntry(
                slot,
                entry.patternKey(),
                DryRunEntry.Status.SKIPPED,
                REASON_ENCODE_FAILED,
                detail,
                beforeSummary,
                "",
                hash
        );
    }

    private static String summarizeProcessing(List<GenericStack> inputs, List<GenericStack> outputs) {
        return summarizeGenerics(inputs, 3) + " -> " + summarizeGenerics(outputs, 2);
    }

    private static String summarizeGenerics(List<GenericStack> list, int limit) {
        List<String> parts = new ArrayList<>();
        int count = 0;
        for (GenericStack gs : list) {
            if (gs == null || gs.what() == null) {
                continue;
            }
            count++;
            if (parts.size() < limit) {
                parts.add(gs.what().getId() + (gs.amount() > 1L ? "x" + gs.amount() : ""));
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

    private static String summarizeItems(List<ItemStack> inputs, ItemStack output) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (ItemStack s : inputs) {
            if (s == null || s.isEmpty()) {
                continue;
            }
            String id = BuiltInRegistries.ITEM.getKey(s.getItem()).toString();
            counts.merge(id, Math.max(1, s.getCount()), Integer::sum);
        }
        List<String> parts = new ArrayList<>();
        int shown = 0;
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            if (shown < 3) {
                parts.add(e.getValue() > 1 ? e.getKey() + "x" + e.getValue() : e.getKey());
            }
            shown++;
        }
        if (counts.size() > 3) {
            parts.add("+" + (counts.size() - 3));
        }
        String inStr = parts.isEmpty() ? "<empty>" : String.join(", ", parts);
        return inStr + " -> " + describeStack(output);
    }

    private static String describeStack(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return "<empty>";
        }
        String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        return stack.getCount() > 1 ? id + "x" + stack.getCount() : id;
    }

    private static String formatPos(ResourceLocation dim, BlockPos pos) {
        return dim + " (" + pos.getX() + "," + pos.getY() + "," + pos.getZ() + ")";
    }

    private static String safeMessage(@Nullable Throwable t) {
        if (t == null) {
            return "";
        }
        String msg = t.getMessage();
        return (msg == null || msg.isBlank()) ? t.getClass().getSimpleName() : msg;
    }

    private static String generateShortId() {
        byte[] bytes = new byte[4];
        RANDOM.nextBytes(bytes);
        StringBuilder sb = new StringBuilder(8);
        for (byte b : bytes) {
            sb.append(String.format(Locale.ROOT, "%02x", b & 0xFF));
        }
        return sb.toString();
    }
}
