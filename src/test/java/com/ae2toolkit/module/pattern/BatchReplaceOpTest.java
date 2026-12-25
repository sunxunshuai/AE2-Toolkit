package com.ae2toolkit.module.pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ae2toolkit.network.PagedSnapshotCodec;
import com.ae2toolkit.network.PagedSnapshotPayload;
import com.ae2toolkit.network.PatternActionPayload;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;

class BatchReplaceOpTest {

    private static final ResourceLocation OVERWORLD = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");
    private static final ResourceLocation NETHER = ResourceLocation.fromNamespaceAndPath("minecraft", "the_nether");

    private static PatternSlotRef slot(int x, int slotIdx, @Nullable Direction side) {
        return new PatternSlotRef(OVERWORLD, new BlockPos(x, 64, 0), side, slotIdx, "Provider #" + x, true, true);
    }

    /**
     * 内存仿真后端，记录每次备份与槽位写入的精确顺序，用于断言强事务性与“先备份后写入”。
     */
    private static final class FakeWorldBackend implements BatchReplaceOp.SlotBackend<String>, BatchReplaceOp.BackupSink<String> {
        final Map<String, BatchReplaceOp.SlotState<String>> slots = new LinkedHashMap<>();
        final Set<String> unloadedSlots = new HashSet<>();
        final Set<String> outOfRangeSlots = new HashSet<>();
        final Map<String, BatchReplaceOp.StoredBatch<String>> batches = new LinkedHashMap<>();
        final List<String> eventLog = new ArrayList<>();
        int writeCount = 0;

        void putSlot(PatternSlotRef ref, String payload, String hash) {
            this.slots.put(ref.slotKey(), new BatchReplaceOp.SlotState<>(payload, hash));
        }

        String getPayload(PatternSlotRef ref) {
            BatchReplaceOp.SlotState<String> state = this.slots.get(ref.slotKey());
            return state == null ? null : state.snapshot();
        }

        @Override
        public boolean isLoaded(PatternSlotRef slot) {
            return !this.unloadedSlots.contains(slot.slotKey());
        }

        @Override
        public boolean isInModifyRange(PatternSlotRef slot) {
            return !this.outOfRangeSlots.contains(slot.slotKey());
        }

        @Nullable
        @Override
        public BatchReplaceOp.SlotState<String> readSlot(PatternSlotRef slot) {
            return this.slots.get(slot.slotKey());
        }

        @Override
        public boolean writeSlot(PatternSlotRef slot, String newSnapshot) {
            this.writeCount++;
            this.eventLog.add("WRITE:" + slot.slotKey() + "=" + newSnapshot);
            this.slots.put(slot.slotKey(), new BatchReplaceOp.SlotState<>(newSnapshot, "hash:" + newSnapshot));
            return true;
        }

        @Override
        public void saveBackup(String batchId, List<BatchReplaceOp.BackupRecord<String>> records) {
            this.eventLog.add("BACKUP:" + batchId + ":" + records.size());
            this.batches.put(batchId, new BatchReplaceOp.StoredBatch<>(batchId, 7, false, List.copyOf(records)));
        }

        @Nullable
        @Override
        public BatchReplaceOp.StoredBatch<String> loadBatch(String batchId) {
            return this.batches.get(batchId);
        }

        @Override
        public void markUndone(String batchId) {
            BatchReplaceOp.StoredBatch<String> existing = this.batches.get(batchId);
            if (existing != null) {
                this.batches.put(batchId, new BatchReplaceOp.StoredBatch<>(
                        existing.batchId(), existing.gridId(), true, existing.records()
                ));
                this.eventLog.add("MARK_UNDONE:" + batchId);
            }
        }
    }

    @Test
    void parsesAndMatchesExactItemAndItemTagSpecs() {
        ResourceLocation iron = ResourceLocation.fromNamespaceAndPath("minecraft", "iron_ingot");
        ResourceLocation steel = ResourceLocation.fromNamespaceAndPath("mekanism", "ingot_steel");
        ResourceLocation gold = ResourceLocation.fromNamespaceAndPath("minecraft", "gold_ingot");
        ResourceLocation ironTag = ResourceLocation.fromNamespaceAndPath("c", "ingots/iron");

        // 1. 精确物品匹配（支持裸 ID 与 item: 前缀）
        Optional<BatchReplaceOp.SourceMatcher> exactBare = BatchReplaceOp.SourceMatcher.parse("minecraft:iron_ingot");
        Optional<BatchReplaceOp.SourceMatcher> exactPrefixed = BatchReplaceOp.SourceMatcher.parse("item:minecraft:iron_ingot");
        assertTrue(exactBare.isPresent());
        assertTrue(exactPrefixed.isPresent());
        assertEquals(BatchReplaceOp.SourceMatcher.Mode.EXACT_ITEM, exactBare.get().mode());
        assertEquals(exactBare.get(), exactPrefixed.get());
        assertTrue(exactBare.get().matchesItemId(iron, tag -> false));
        assertFalse(exactBare.get().matchesItemId(gold, tag -> true));

        // 2. 标签匹配（#c:ingots/iron）
        Optional<BatchReplaceOp.SourceMatcher> tagMatcher = BatchReplaceOp.SourceMatcher.parse("#c:ingots/iron");
        assertTrue(tagMatcher.isPresent());
        assertEquals(BatchReplaceOp.SourceMatcher.Mode.ITEM_TAG, tagMatcher.get().mode());
        assertEquals(ironTag, tagMatcher.get().id());

        Map<ResourceLocation, Set<ResourceLocation>> fakeTags = new HashMap<>();
        fakeTags.put(iron, Set.of(ironTag));
        fakeTags.put(steel, Set.of(ironTag));
        fakeTags.put(gold, Set.of());

        assertTrue(tagMatcher.get().matchesItemId(iron, tag -> fakeTags.get(iron).contains(tag)));
        assertTrue(tagMatcher.get().matchesItemId(steel, tag -> fakeTags.get(steel).contains(tag)));
        assertFalse(tagMatcher.get().matchesItemId(gold, tag -> fakeTags.get(gold).contains(tag)));

        // 3. 拒绝非法格式、空值、流体前缀以及带 # 的目标物品
        assertTrue(BatchReplaceOp.SourceMatcher.parse("").isEmpty());
        assertTrue(BatchReplaceOp.SourceMatcher.parse("fluid:minecraft:water").isEmpty());
        assertTrue(BatchReplaceOp.SourceMatcher.parse("BAD::ID").isEmpty());
        assertTrue(BatchReplaceOp.SourceMatcher.parseTargetItemId("#c:ingots/iron").isEmpty());
        assertTrue(BatchReplaceOp.SourceMatcher.parseTargetItemId("fluid:minecraft:lava").isEmpty());
        assertEquals(Optional.of(gold), BatchReplaceOp.SourceMatcher.parseTargetItemId("item:minecraft:gold_ingot"));
    }

    @Test
    void transactionalExecuteSavesBackupBeforeMutatingAnySlot() {
        FakeWorldBackend world = new FakeWorldBackend();
        PatternSlotRef s1 = slot(1, 0, Direction.NORTH);
        PatternSlotRef s2 = slot(2, 3, null);
        world.putSlot(s1, "pattern_A_old", "hash:pattern_A_old");
        world.putSlot(s2, "pattern_B_old", "hash:pattern_B_old");

        List<BatchReplaceOp.PlannedMutation<String>> mutations = List.of(
                new BatchReplaceOp.PlannedMutation<>(s1, "hash:pattern_A_old", "pattern_A_new", "hash:pattern_A_new"),
                new BatchReplaceOp.PlannedMutation<>(s2, "hash:pattern_B_old", "pattern_B_new", "hash:pattern_B_new")
        );

        BatchReplaceOp.ExecuteResult result = BatchReplaceOp.TransactionEngine.execute("batch001", mutations, world, world);
        assertTrue(result.success());
        assertEquals(BatchReplaceOp.ExecuteStatus.SUCCESS, result.status());
        assertEquals(2, result.replacedCount());
        assertNull(result.failedSlot());

        // 验证事件严格顺序：BACKUP 必须在第一次 WRITE 之前发生
        assertEquals(3, world.eventLog.size());
        assertEquals("BACKUP:batch001:2", world.eventLog.get(0));
        assertTrue(world.eventLog.get(1).startsWith("WRITE:"));
        assertTrue(world.eventLog.get(2).startsWith("WRITE:"));

        assertEquals("pattern_A_new", world.getPayload(s1));
        assertEquals("pattern_B_new", world.getPayload(s2));
        assertNotNull(world.loadBatch("batch001"));
    }

    @Test
    void concurrentModificationAbortsEntireBatchWithZeroWrites() {
        FakeWorldBackend world = new FakeWorldBackend();
        PatternSlotRef s1 = slot(10, 0, Direction.EAST);
        PatternSlotRef s2 = slot(10, 1, Direction.EAST);
        PatternSlotRef s3 = slot(10, 2, Direction.EAST);
        world.putSlot(s1, "p1_orig", "hash:p1_orig");
        world.putSlot(s2, "p2_CHANGED_CONCURRENTLY", "hash:p2_CHANGED_CONCURRENTLY");
        world.putSlot(s3, "p3_orig", "hash:p3_orig");

        List<BatchReplaceOp.PlannedMutation<String>> mutations = List.of(
                new BatchReplaceOp.PlannedMutation<>(s1, "hash:p1_orig", "p1_new", "hash:p1_new"),
                new BatchReplaceOp.PlannedMutation<>(s2, "hash:p2_orig", "p2_new", "hash:p2_new"),
                new BatchReplaceOp.PlannedMutation<>(s3, "hash:p3_orig", "p3_new", "hash:p3_new")
        );

        BatchReplaceOp.ExecuteResult result = BatchReplaceOp.TransactionEngine.execute("batch002", mutations, world, world);
        assertFalse(result.success());
        assertEquals(BatchReplaceOp.ExecuteStatus.ABORTED_CONCURRENT_MODIFICATION, result.status());
        assertEquals(0, result.replacedCount());
        assertEquals(s2, result.failedSlot());

        // 零写入、零脏备份
        assertEquals(0, world.writeCount);
        assertTrue(world.eventLog.isEmpty());
        assertNull(world.loadBatch("batch002"));
        assertEquals("p1_orig", world.getPayload(s1));
        assertEquals("p2_CHANGED_CONCURRENTLY", world.getPayload(s2));
        assertEquals("p3_orig", world.getPayload(s3));
    }

    @Test
    void unloadedOrOutOfRangeSlotAbortsExecuteWithZeroWrites() {
        FakeWorldBackend world = new FakeWorldBackend();
        PatternSlotRef s1 = slot(20, 0, null);
        PatternSlotRef s2 = slot(21, 0, null);
        world.putSlot(s1, "p1", "hash:p1");
        world.putSlot(s2, "p2", "hash:p2");
        world.unloadedSlots.add(s2.slotKey());

        List<BatchReplaceOp.PlannedMutation<String>> mutations = List.of(
                new BatchReplaceOp.PlannedMutation<>(s1, "hash:p1", "p1_new", "hash:p1_new"),
                new BatchReplaceOp.PlannedMutation<>(s2, "hash:p2", "p2_new", "hash:p2_new")
        );

        BatchReplaceOp.ExecuteResult unloadedRes = BatchReplaceOp.TransactionEngine.execute("b_unloaded", mutations, world, world);
        assertEquals(BatchReplaceOp.ExecuteStatus.ABORTED_UNLOADED, unloadedRes.status());
        assertEquals(s2, unloadedRes.failedSlot());
        assertEquals(0, world.writeCount);

        world.unloadedSlots.clear();
        world.outOfRangeSlots.add(s2.slotKey());
        BatchReplaceOp.ExecuteResult rangeRes = BatchReplaceOp.TransactionEngine.execute("b_range", mutations, world, world);
        assertEquals(BatchReplaceOp.ExecuteStatus.ABORTED_OUT_OF_RANGE, rangeRes.status());
        assertEquals(s2, rangeRes.failedSlot());
        assertEquals(0, world.writeCount);
    }

    @Test
    void undoRestoresExactOriginalAndAbortsCleanlyOnExternalModification() {
        FakeWorldBackend world = new FakeWorldBackend();
        PatternSlotRef s1 = slot(30, 0, Direction.SOUTH);
        PatternSlotRef s2 = slot(30, 1, Direction.SOUTH);
        world.putSlot(s1, "orig_slot_1", "hash:orig_slot_1");
        world.putSlot(s2, "orig_slot_2", "hash:orig_slot_2");

        List<BatchReplaceOp.PlannedMutation<String>> mutations = List.of(
                new BatchReplaceOp.PlannedMutation<>(s1, "hash:orig_slot_1", "new_slot_1", "hash:new_slot_1"),
                new BatchReplaceOp.PlannedMutation<>(s2, "hash:orig_slot_2", "new_slot_2", "hash:new_slot_2")
        );
        assertTrue(BatchReplaceOp.TransactionEngine.execute("b_undo_ok", mutations, world, world).success());

        // 1. 若有外部玩家篡改其中 1 个槽位，撤回必须整体零写入中止（绝不覆盖他人样板或刷物品）
        world.putSlot(s2, "someone_elses_pattern", "hash:someone_elses_pattern");
        int writesBeforeAbort = world.writeCount;
        BatchReplaceOp.UndoResult aborted = BatchReplaceOp.TransactionEngine.undo("b_undo_ok", world, world);
        assertFalse(aborted.success());
        assertEquals(BatchReplaceOp.UndoStatus.ABORTED_MODIFIED_EXTERNALLY, aborted.status());
        assertEquals(s2, aborted.failedSlot());
        assertEquals(writesBeforeAbort, world.writeCount);
        assertEquals("new_slot_1", world.getPayload(s1));
        assertEquals("someone_elses_pattern", world.getPayload(s2));

        // 2. 当所有槽位匹配 replacedHash 时，撤回精准还原全部原始数据并标记已撤回
        world.putSlot(s2, "new_slot_2", "hash:new_slot_2");
        BatchReplaceOp.UndoResult restored = BatchReplaceOp.TransactionEngine.undo("b_undo_ok", world, world);
        assertTrue(restored.success());
        assertEquals(BatchReplaceOp.UndoStatus.SUCCESS, restored.status());
        assertEquals(2, restored.restoredCount());
        assertEquals("orig_slot_1", world.getPayload(s1));
        assertEquals("orig_slot_2", world.getPayload(s2));

        // 3. 重复撤回必须被拒绝，零写入
        int writesAfterUndo = world.writeCount;
        BatchReplaceOp.UndoResult duplicate = BatchReplaceOp.TransactionEngine.undo("b_undo_ok", world, world);
        assertFalse(duplicate.success());
        assertEquals(BatchReplaceOp.UndoStatus.ALREADY_UNDONE, duplicate.status());
        assertEquals(writesAfterUndo, world.writeCount);
    }

    @Test
    void roundTripsDryRunPreviewThroughBatchReplaceCodecAndPagedSnapshotCodec() {
        PatternSlotRef s1 = new PatternSlotRef(OVERWORLD, new BlockPos(12, 65, -40), Direction.WEST, 2, "Smelter #1", true, true);
        PatternSlotRef s2 = new PatternSlotRef(NETHER, new BlockPos(-80, 50, 90), null, 7, "Matrix #2", false, true);

        DryRunPreview original = new DryRunPreview(
                "a1b2c3d4",
                5,
                new ReplaceSpec("#c:ingots/iron", "minecraft:iron_ingot", ReplaceScope.SELECTED_SLOTS, List.of(s1.slotKey(), s2.slotKey())),
                List.of(
                        new DryRunEntry(
                                s1,
                                s1.slotKey(),
                                DryRunEntry.Status.WILL_REPLACE,
                                "",
                                "",
                                "mod:iron_ingotx2 -> minecraft:iron_platex2",
                                "minecraft:iron_ingotx2 -> minecraft:iron_platex2",
                                "0123456789abcdef0123456789abcdef"
                        ),
                        new DryRunEntry(
                                s2,
                                s2.slotKey(),
                                DryRunEntry.Status.SKIPPED,
                                BatchReplaceOp.REASON_CHUNK_UNLOADED,
                                "minecraft:the_nether (-80,50,90)",
                                "Iron Gear",
                                "",
                                "fedcba9876543210fedcba9876543210"
                        )
                ),
                1,
                1,
                14,
                1
        );

        List<PagedSnapshotPayload> pages = PagedSnapshotCodec.encodeAllPages(
                99,
                BatchReplaceCodec.CHANNEL_PATTERN_REPLACE_PREVIEW,
                5,
                List.of(original),
                1,
                PagedSnapshotPayload.SAFE_DATA_BYTES,
                BatchReplaceCodec::encodePreview
        );
        assertEquals(1, pages.size());
        PagedSnapshotPayload payload = pages.get(0);
        assertEquals(BatchReplaceCodec.CHANNEL_PATTERN_REPLACE_PREVIEW, payload.channel());
        assertEquals(5, payload.gridId());

        List<DryRunPreview> decodedList = PagedSnapshotCodec.decodePage(payload, BatchReplaceCodec::decodePreview);
        assertEquals(1, decodedList.size());
        assertEquals(original, decodedList.get(0));
    }

    @Test
    void roundTripsPatternBackupStoreNbtAndEnforcesRetentionLimit() {
        PatternBackupStore store = new PatternBackupStore();
        UUID actorId = UUID.randomUUID();
        CompoundTag fakeStack = new CompoundTag();
        fakeStack.putString("id", "ae2:processing_pattern");
        fakeStack.putInt("count", 1);

        PatternBackupStore.BackupSlot slotA = new PatternBackupStore.BackupSlot(
                OVERWORLD, new BlockPos(1, 64, -2), Direction.UP, 4, "Provider A", fakeStack, "origHashA", "newHashA"
        );
        PatternBackupStore.BackupSlot slotB = new PatternBackupStore.BackupSlot(
                NETHER, new BlockPos(9, 70, 12), null, 0, "Matrix B", fakeStack, "origHashB", "newHashB"
        );

        store.putBatch(new PatternBackupStore.BackupBatch(
                "batch_alpha",
                3,
                1_700_000_000_000L,
                "Steve",
                actorId,
                "#c:ingots/copper",
                "minecraft:copper_ingot",
                false,
                0L,
                List.of(slotA, slotB)
        ));
        assertTrue(store.markUndone("batch_alpha", 1_700_000_005_000L));

        CompoundTag saved = store.save(new CompoundTag(), null);
        PatternBackupStore reloaded = PatternBackupStore.load(saved, null);

        Optional<PatternBackupStore.BackupBatch> batchOpt = reloaded.getBatch("batch_alpha");
        assertTrue(batchOpt.isPresent());
        PatternBackupStore.BackupBatch batch = batchOpt.get();
        assertEquals(3, batch.gridId());
        assertEquals("Steve", batch.actorName());
        assertEquals(actorId, batch.actorUuid());
        assertTrue(batch.undone());
        assertEquals(1_700_000_005_000L, batch.undoneAtMillis());
        assertEquals(2, batch.slots().size());
        assertEquals(Direction.UP, batch.slots().get(0).side());
        assertNull(batch.slots().get(1).side());
        assertEquals("ae2:processing_pattern", batch.slots().get(0).originalStackTagCopy().getString("id"));
        assertEquals("origHashA", batch.slots().get(0).originalHash());
        assertEquals("newHashB", batch.slots().get(1).replacedHash());

        // 超出 MAX_BATCHES 时自动淘汰最早批次，并按最新在前列出
        for (int i = 0; i < PatternBackupStore.MAX_BATCHES + 5; i++) {
            reloaded.putBatch(new PatternBackupStore.BackupBatch(
                    "b_" + i, 1, 1000L + i, "Tester", null, "a", "b", false, 0L, List.of()
            ));
        }
        assertEquals(PatternBackupStore.MAX_BATCHES, reloaded.size());
        assertTrue(reloaded.getBatch("batch_alpha").isEmpty());
        assertEquals("b_" + (PatternBackupStore.MAX_BATCHES + 4), reloaded.listSummaries().get(0).batchId());
    }

    @Test
    void roundTripsPatternActionPayloadFactoriesAndBufferCodec() {
        List<PatternActionPayload> samples = List.of(
                PatternActionPayload.refreshIndex(4, 2, "invalid"),
                PatternActionPayload.queryDependency(4, "item:minecraft:iron_ingot", 5),
                PatternActionPayload.dryRunReplace(
                        4, "#c:planks", "minecraft:oak_planks", ReplaceScope.DEPENDENCY_RESULT,
                        List.of("minecraft:overworld|0,64,0|north|0", "minecraft:overworld|0,64,0|north|1")
                ),
                PatternActionPayload.executeReplace(4, "a1b2c3d4"),
                PatternActionPayload.undoReplace(4, "deadbeef")
        );

        for (PatternActionPayload original : samples) {
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
            try {
                PatternActionPayload.encodeToBuf(buf, original);
                PatternActionPayload decoded = PatternActionPayload.decodeFromBuf(buf);
                assertEquals(0, buf.readableBytes());
                assertEquals(original, decoded);
            } finally {
                buf.release();
            }
        }
    }
}
