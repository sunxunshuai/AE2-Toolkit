package com.ae2toolkit.module.pattern;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import org.jetbrains.annotations.Nullable;

/**
 * 服务端样板批量替换备份持久化存储（SavedData，存档位于主世界 data/ae2toolkit_pattern_backups.dat）。
 * 在每次批量替换写入任何槽位之前保存原始样板 ItemStack 的完整 NBT、原始哈希与替换后哈希，
 * 供 {@code /ae2toolkit pattern undo <batchId>} 与 UI 撤回按槽位严格核验后原样恢复。
 */
public final class PatternBackupStore extends SavedData {
    public static final String DATA_NAME = "ae2toolkit_pattern_backups";
    public static final int MAX_BATCHES = 32;

    private static final ResourceLocation OVERWORLD = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");

    private static final String TAG_BATCHES = "batches";
    private static final String TAG_BATCH_ID = "batchId";
    private static final String TAG_GRID_ID = "gridId";
    private static final String TAG_CREATED_AT = "createdAt";
    private static final String TAG_ACTOR_NAME = "actorName";
    private static final String TAG_ACTOR_UUID = "actorUuid";
    private static final String TAG_SOURCE_SPEC = "sourceSpec";
    private static final String TAG_TARGET_ITEM = "targetItemId";
    private static final String TAG_UNDONE = "undone";
    private static final String TAG_UNDONE_AT = "undoneAt";
    private static final String TAG_SLOTS = "slots";

    private static final String TAG_DIM = "dim";
    private static final String TAG_X = "x";
    private static final String TAG_Y = "y";
    private static final String TAG_Z = "z";
    private static final String TAG_SIDE = "side";
    private static final String TAG_SLOT_INDEX = "slotIndex";
    private static final String TAG_PROVIDER_LABEL = "providerLabel";
    private static final String TAG_ORIGINAL_STACK = "originalStack";
    private static final String TAG_ORIGINAL_HASH = "originalHash";
    private static final String TAG_REPLACED_HASH = "replacedHash";

    private static final SavedData.Factory<PatternBackupStore> FACTORY =
            new SavedData.Factory<>(PatternBackupStore::new, PatternBackupStore::load, null);

    /**
     * 单个被替换槽位的备份快照（不持有任何实时 ItemStack/BlockEntity/Level 引用）。
     */
    public record BackupSlot(
            ResourceLocation dimension,
            BlockPos pos,
            @Nullable Direction side,
            int slotIndex,
            String providerLabel,
            CompoundTag originalStackTag,
            String originalHash,
            String replacedHash
    ) {
        public BackupSlot {
            dimension = dimension == null ? OVERWORLD : dimension;
            pos = pos == null ? BlockPos.ZERO : pos.immutable();
            providerLabel = providerLabel == null ? "" : providerLabel;
            originalStackTag = originalStackTag == null ? new CompoundTag() : originalStackTag.copy();
            originalHash = originalHash == null ? "" : originalHash;
            replacedHash = replacedHash == null ? "" : replacedHash;
        }

        /**
         * 返回原始样板 NBT 的独立深拷贝，防止调用方误改备份记录。
         */
        public CompoundTag originalStackTagCopy() {
            return this.originalStackTag.copy();
        }

        /**
         * 构造对应的槽位定位引用。
         */
        public PatternSlotRef toSlotRef(boolean chunkLoaded) {
            return new PatternSlotRef(
                    this.dimension,
                    this.pos,
                    this.side,
                    this.slotIndex,
                    this.providerLabel,
                    chunkLoaded,
                    this.slotIndex >= 0
            );
        }
    }

    /**
     * 单次批量替换操作的完整备份批次。
     */
    public record BackupBatch(
            String batchId,
            int gridId,
            long createdAtMillis,
            String actorName,
            @Nullable UUID actorUuid,
            String sourceSpec,
            String targetItemId,
            boolean undone,
            long undoneAtMillis,
            List<BackupSlot> slots
    ) {
        public BackupBatch {
            batchId = batchId == null ? "" : batchId;
            actorName = actorName == null ? "" : actorName;
            sourceSpec = sourceSpec == null ? "" : sourceSpec;
            targetItemId = targetItemId == null ? "" : targetItemId;
            slots = slots == null ? List.of() : List.copyOf(slots);
        }

        public BackupBatch withUndone(long timestampMillis) {
            return new BackupBatch(
                    this.batchId,
                    this.gridId,
                    this.createdAtMillis,
                    this.actorName,
                    this.actorUuid,
                    this.sourceSpec,
                    this.targetItemId,
                    true,
                    timestampMillis,
                    this.slots
            );
        }

        public BackupBatchSummary toSummary() {
            return new BackupBatchSummary(
                    this.batchId,
                    this.gridId,
                    this.createdAtMillis,
                    this.actorName,
                    this.sourceSpec,
                    this.targetItemId,
                    this.slots.size(),
                    this.undone
            );
        }
    }

    /**
     * 备份批次的轻量只读概要（供 {@code /ae2toolkit pattern backups} 等命令展示）。
     */
    public record BackupBatchSummary(
            String batchId,
            int gridId,
            long createdAtMillis,
            String actorName,
            String sourceSpec,
            String targetItemId,
            int slotCount,
            boolean undone
    ) {
    }

    private final Map<String, BackupBatch> batches = new LinkedHashMap<>();

    public PatternBackupStore() {
    }

    /**
     * 获取当前服务端主世界对应的 PatternBackupStore 实例（按需懒加载创建）。
     */
    public static PatternBackupStore get(MinecraftServer server) {
        Objects.requireNonNull(server, "server");
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, DATA_NAME);
    }

    /**
     * 写入一个备份批次（超出 MAX_BATCHES 时自动淘汰最早的批次）并标记脏盘。
     */
    public synchronized void putBatch(BackupBatch batch) {
        Objects.requireNonNull(batch, "batch");
        if (batch.batchId().isBlank()) {
            throw new IllegalArgumentException("batchId must not be blank");
        }
        this.batches.remove(batch.batchId());
        this.batches.put(batch.batchId(), batch);
        while (this.batches.size() > MAX_BATCHES) {
            Iterator<String> it = this.batches.keySet().iterator();
            if (it.hasNext()) {
                it.next();
                it.remove();
            } else {
                break;
            }
        }
        setDirty();
    }

    /**
     * 按 batchId 查询备份批次。
     */
    public synchronized Optional<BackupBatch> getBatch(@Nullable String batchId) {
        if (batchId == null || batchId.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(this.batches.get(batchId.trim()));
    }

    /**
     * 将指定批次标记为已撤回并标记脏盘。
     */
    public synchronized boolean markUndone(@Nullable String batchId, long undoneAtMillis) {
        if (batchId == null || batchId.isBlank()) {
            return false;
        }
        String key = batchId.trim();
        BackupBatch existing = this.batches.get(key);
        if (existing == null) {
            return false;
        }
        if (!existing.undone()) {
            this.batches.put(key, existing.withUndone(undoneAtMillis));
            setDirty();
        }
        return true;
    }

    /**
     * 按时间倒序（最新在前）返回全部已保存批次的概要列表。
     */
    public synchronized List<BackupBatchSummary> listSummaries() {
        if (this.batches.isEmpty()) {
            return List.of();
        }
        List<BackupBatchSummary> summaries = new ArrayList<>(this.batches.size());
        for (BackupBatch batch : this.batches.values()) {
            summaries.add(batch.toSummary());
        }
        Collections.reverse(summaries);
        return List.copyOf(summaries);
    }

    public synchronized int size() {
        return this.batches.size();
    }

    @Override
    public synchronized CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag batchList = new ListTag();
        for (BackupBatch batch : this.batches.values()) {
            CompoundTag bTag = new CompoundTag();
            bTag.putString(TAG_BATCH_ID, batch.batchId());
            bTag.putInt(TAG_GRID_ID, batch.gridId());
            bTag.putLong(TAG_CREATED_AT, batch.createdAtMillis());
            bTag.putString(TAG_ACTOR_NAME, batch.actorName());
            if (batch.actorUuid() != null) {
                bTag.putString(TAG_ACTOR_UUID, batch.actorUuid().toString());
            }
            bTag.putString(TAG_SOURCE_SPEC, batch.sourceSpec());
            bTag.putString(TAG_TARGET_ITEM, batch.targetItemId());
            bTag.putBoolean(TAG_UNDONE, batch.undone());
            bTag.putLong(TAG_UNDONE_AT, batch.undoneAtMillis());

            ListTag slotList = new ListTag();
            for (BackupSlot slot : batch.slots()) {
                CompoundTag sTag = new CompoundTag();
                sTag.putString(TAG_DIM, slot.dimension().toString());
                sTag.putInt(TAG_X, slot.pos().getX());
                sTag.putInt(TAG_Y, slot.pos().getY());
                sTag.putInt(TAG_Z, slot.pos().getZ());
                sTag.putByte(TAG_SIDE, (byte) (slot.side() == null ? -1 : slot.side().ordinal()));
                sTag.putInt(TAG_SLOT_INDEX, slot.slotIndex());
                sTag.putString(TAG_PROVIDER_LABEL, slot.providerLabel());
                sTag.put(TAG_ORIGINAL_STACK, slot.originalStackTagCopy());
                sTag.putString(TAG_ORIGINAL_HASH, slot.originalHash());
                sTag.putString(TAG_REPLACED_HASH, slot.replacedHash());
                slotList.add(sTag);
            }
            bTag.put(TAG_SLOTS, slotList);
            batchList.add(bTag);
        }
        tag.put(TAG_BATCHES, batchList);
        return tag;
    }

    /**
     * 从 NBT 反序列化 PatternBackupStore。
     */
    public static PatternBackupStore load(CompoundTag tag, HolderLookup.Provider registries) {
        PatternBackupStore store = new PatternBackupStore();
        if (tag == null || !tag.contains(TAG_BATCHES, Tag.TAG_LIST)) {
            return store;
        }
        ListTag batchList = tag.getList(TAG_BATCHES, Tag.TAG_COMPOUND);
        Direction[] directions = Direction.values();
        for (int i = 0; i < batchList.size(); i++) {
            CompoundTag bTag = batchList.getCompound(i);
            String batchId = bTag.getString(TAG_BATCH_ID).trim();
            if (batchId.isEmpty()) {
                continue;
            }
            int gridId = bTag.getInt(TAG_GRID_ID);
            long createdAt = bTag.getLong(TAG_CREATED_AT);
            String actorName = bTag.getString(TAG_ACTOR_NAME);
            UUID actorUuid = parseUuidSafely(bTag.getString(TAG_ACTOR_UUID));
            String sourceSpec = bTag.getString(TAG_SOURCE_SPEC);
            String targetItemId = bTag.getString(TAG_TARGET_ITEM);
            boolean undone = bTag.getBoolean(TAG_UNDONE);
            long undoneAt = bTag.getLong(TAG_UNDONE_AT);

            ListTag slotList = bTag.getList(TAG_SLOTS, Tag.TAG_COMPOUND);
            List<BackupSlot> slots = new ArrayList<>(slotList.size());
            for (int j = 0; j < slotList.size(); j++) {
                CompoundTag sTag = slotList.getCompound(j);
                ResourceLocation dim = ResourceLocation.tryParse(sTag.getString(TAG_DIM));
                if (dim == null) {
                    dim = OVERWORLD;
                }
                BlockPos pos = new BlockPos(sTag.getInt(TAG_X), sTag.getInt(TAG_Y), sTag.getInt(TAG_Z));
                byte sideOrd = sTag.getByte(TAG_SIDE);
                Direction side = (sideOrd >= 0 && sideOrd < directions.length) ? directions[sideOrd] : null;
                int slotIndex = sTag.getInt(TAG_SLOT_INDEX);
                String providerLabel = sTag.getString(TAG_PROVIDER_LABEL);
                CompoundTag stackTag = sTag.contains(TAG_ORIGINAL_STACK, Tag.TAG_COMPOUND)
                        ? sTag.getCompound(TAG_ORIGINAL_STACK).copy()
                        : new CompoundTag();
                String originalHash = sTag.getString(TAG_ORIGINAL_HASH);
                String replacedHash = sTag.getString(TAG_REPLACED_HASH);
                slots.add(new BackupSlot(dim, pos, side, slotIndex, providerLabel, stackTag, originalHash, replacedHash));
            }
            store.batches.put(batchId, new BackupBatch(
                    batchId, gridId, createdAt, actorName, actorUuid, sourceSpec, targetItemId, undone, undoneAt, slots
            ));
        }
        return store;
    }

    @Nullable
    private static UUID parseUuidSafely(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }
}
