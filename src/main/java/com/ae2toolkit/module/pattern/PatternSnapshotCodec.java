package com.ae2toolkit.module.pattern;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/**
 * 样板审计条目（PatternEntrySnapshot）与依赖图查询结果（DependencyQueryResult）的二进制编解码器（接入 PagedSnapshotCodec）。
 */
public final class PatternSnapshotCodec {
    public static final String CHANNEL_PATTERN_ENTRIES = "pattern_entries";
    public static final String CHANNEL_PATTERN_DEPENDENCY = "pattern_dependency";

    private static final int MAX_STACKS = 96;
    private static final int MAX_TREE_NODES = 512;
    private static final int MAX_MISSING_PRODUCERS = 256;
    private static final int MAX_AFFECTED_KEYS = 64;
    private static final int MAX_AFFECTED_SLOTS = 16;
    private static final int MAX_CYCLES = 128;
    private static final int MAX_CYCLE_LEN = 32;

    private PatternSnapshotCodec() {
    }

    public static void encodeEntry(FriendlyByteBuf buf, PatternEntrySnapshot e) {
        encodeSlotRef(buf, e.slot());
        writeSafeUtf(buf, e.patternKey(), 192);
        buf.writeVarInt(e.type().ordinal());
        buf.writeBoolean(e.valid());
        writeSafeUtf(buf, e.invalidReasonCode(), 64);
        writeSafeUtf(buf, e.invalidDetail(), 256);
        writeSafeUtf(buf, e.rawSummary(), 256);

        int inCount = Math.min(MAX_STACKS, e.inputs().size());
        buf.writeVarInt(inCount);
        for (int i = 0; i < inCount; i++) {
            encodeStackRef(buf, e.inputs().get(i));
        }

        int outCount = Math.min(MAX_STACKS, e.outputs().size());
        buf.writeVarInt(outCount);
        for (int i = 0; i < outCount; i++) {
            encodeStackRef(buf, e.outputs().get(i));
        }

        writeSafeUtf(buf, e.contentHash(), 64);
    }

    public static PatternEntrySnapshot decodeEntry(FriendlyByteBuf buf) {
        PatternSlotRef slot = decodeSlotRef(buf);
        String patternKey = buf.readUtf(192);
        PatternType type = PatternType.byOrdinal(buf.readVarInt());
        boolean valid = buf.readBoolean();
        String invalidReasonCode = buf.readUtf(64);
        String invalidDetail = buf.readUtf(256);
        String rawSummary = buf.readUtf(256);

        int inCount = Math.min(MAX_STACKS, Math.max(0, buf.readVarInt()));
        List<PatternStackRef> inputs = new ArrayList<>(inCount);
        for (int i = 0; i < inCount; i++) {
            inputs.add(decodeStackRef(buf));
        }

        int outCount = Math.min(MAX_STACKS, Math.max(0, buf.readVarInt()));
        List<PatternStackRef> outputs = new ArrayList<>(outCount);
        for (int i = 0; i < outCount; i++) {
            outputs.add(decodeStackRef(buf));
        }

        String contentHash = buf.readUtf(64);
        return new PatternEntrySnapshot(
                slot,
                patternKey,
                type,
                valid,
                invalidReasonCode,
                invalidDetail,
                rawSummary,
                inputs,
                outputs,
                contentHash
        );
    }

    public static void encodeDependencyResult(FriendlyByteBuf buf, DependencyQueryResult r) {
        writeSafeUtf(buf, r.queryKey(), 192);
        buf.writeVarInt(r.maxDepth());
        buf.writeVarInt(r.totalPatterns());
        buf.writeVarInt(r.validPatterns());
        buf.writeVarInt(r.invalidPatterns());

        int upCount = Math.min(MAX_TREE_NODES, r.upstreamNodes().size());
        buf.writeVarInt(upCount);
        for (int i = 0; i < upCount; i++) {
            encodeTreeNode(buf, r.upstreamNodes().get(i));
        }

        int downCount = Math.min(MAX_TREE_NODES, r.downstreamNodes().size());
        buf.writeVarInt(downCount);
        for (int i = 0; i < downCount; i++) {
            encodeTreeNode(buf, r.downstreamNodes().get(i));
        }

        int missCount = Math.min(MAX_MISSING_PRODUCERS, r.missingProducers().size());
        buf.writeVarInt(missCount);
        for (int i = 0; i < missCount; i++) {
            encodeMissingProducer(buf, r.missingProducers().get(i));
        }

        int cycleCount = Math.min(MAX_CYCLES, r.cycles().size());
        buf.writeVarInt(cycleCount);
        for (int i = 0; i < cycleCount; i++) {
            List<String> chain = r.cycles().get(i);
            int len = Math.min(MAX_CYCLE_LEN, chain.size());
            buf.writeVarInt(len);
            for (int j = 0; j < len; j++) {
                writeSafeUtf(buf, chain.get(j), 192);
            }
        }
    }

    public static DependencyQueryResult decodeDependencyResult(FriendlyByteBuf buf) {
        String queryKey = buf.readUtf(192);
        int maxDepth = buf.readVarInt();
        int totalPatterns = buf.readVarInt();
        int validPatterns = buf.readVarInt();
        int invalidPatterns = buf.readVarInt();

        int upCount = Math.min(MAX_TREE_NODES, Math.max(0, buf.readVarInt()));
        List<DependencyTreeNode> upstream = new ArrayList<>(upCount);
        for (int i = 0; i < upCount; i++) {
            upstream.add(decodeTreeNode(buf));
        }

        int downCount = Math.min(MAX_TREE_NODES, Math.max(0, buf.readVarInt()));
        List<DependencyTreeNode> downstream = new ArrayList<>(downCount);
        for (int i = 0; i < downCount; i++) {
            downstream.add(decodeTreeNode(buf));
        }

        int missCount = Math.min(MAX_MISSING_PRODUCERS, Math.max(0, buf.readVarInt()));
        List<MissingProducerEntry> missing = new ArrayList<>(missCount);
        for (int i = 0; i < missCount; i++) {
            missing.add(decodeMissingProducer(buf));
        }

        int cycleCount = Math.min(MAX_CYCLES, Math.max(0, buf.readVarInt()));
        List<List<String>> cycles = new ArrayList<>(cycleCount);
        for (int i = 0; i < cycleCount; i++) {
            int len = Math.min(MAX_CYCLE_LEN, Math.max(0, buf.readVarInt()));
            List<String> chain = new ArrayList<>(len);
            for (int j = 0; j < len; j++) {
                chain.add(buf.readUtf(192));
            }
            cycles.add(chain);
        }

        return new DependencyQueryResult(
                queryKey,
                maxDepth,
                totalPatterns,
                validPatterns,
                invalidPatterns,
                upstream,
                downstream,
                missing,
                cycles
        );
    }

    public static void encodeSlotRef(FriendlyByteBuf buf, PatternSlotRef s) {
        buf.writeResourceLocation(s.dimension());
        buf.writeBlockPos(s.pos());
        buf.writeByte(s.side() == null ? -1 : s.side().ordinal());
        buf.writeVarInt(s.slotIndex());
        writeSafeUtf(buf, s.providerLabel(), 128);
        buf.writeBoolean(s.chunkLoaded());
        buf.writeBoolean(s.editable());
    }

    public static PatternSlotRef decodeSlotRef(FriendlyByteBuf buf) {
        ResourceLocation dim = buf.readResourceLocation();
        BlockPos pos = buf.readBlockPos();
        byte sideOrd = buf.readByte();
        Direction[] dirs = Direction.values();
        Direction side = (sideOrd >= 0 && sideOrd < dirs.length) ? dirs[sideOrd] : null;
        int slotIndex = buf.readVarInt();
        String providerLabel = buf.readUtf(128);
        boolean chunkLoaded = buf.readBoolean();
        boolean editable = buf.readBoolean();
        return new PatternSlotRef(dim, pos, side, slotIndex, providerLabel, chunkLoaded, editable);
    }

    private static void encodeStackRef(FriendlyByteBuf buf, PatternStackRef s) {
        writeSafeUtf(buf, s.keyType(), 64);
        writeSafeUtf(buf, s.keyId(), 160);
        writeSafeUtf(buf, s.displayName(), 128);
        buf.writeVarLong(s.amount());
    }

    private static PatternStackRef decodeStackRef(FriendlyByteBuf buf) {
        String keyType = buf.readUtf(64);
        String keyId = buf.readUtf(160);
        String displayName = buf.readUtf(128);
        long amount = buf.readVarLong();
        return new PatternStackRef(keyType, keyId, displayName, amount);
    }

    private static void encodeTreeNode(FriendlyByteBuf buf, DependencyTreeNode n) {
        buf.writeVarInt(n.depth());
        buf.writeVarInt(n.parentIndex());
        buf.writeVarInt(n.nodeKind().ordinal());
        writeSafeUtf(buf, n.key(), 192);
        writeSafeUtf(buf, n.label(), 160);
        buf.writeVarLong(n.amount());
        boolean hasSlot = n.slotRef() != null;
        buf.writeBoolean(hasSlot);
        if (hasSlot) {
            encodeSlotRef(buf, n.slotRef());
        }
        buf.writeBoolean(n.cycle());
        buf.writeVarLong(n.networkStored());
        buf.writeBoolean(n.missingProducer());
    }

    private static DependencyTreeNode decodeTreeNode(FriendlyByteBuf buf) {
        int depth = buf.readVarInt();
        int parentIndex = buf.readVarInt();
        DependencyTreeNode.NodeKind kind = DependencyTreeNode.NodeKind.byOrdinal(buf.readVarInt());
        String key = buf.readUtf(192);
        String label = buf.readUtf(160);
        long amount = buf.readVarLong();
        PatternSlotRef slotRef = buf.readBoolean() ? decodeSlotRef(buf) : null;
        boolean cycle = buf.readBoolean();
        long networkStored = buf.readVarLong();
        boolean missingProducer = buf.readBoolean();
        return new DependencyTreeNode(
                depth,
                parentIndex,
                kind,
                key,
                label,
                amount,
                slotRef,
                cycle,
                networkStored,
                missingProducer
        );
    }

    private static void encodeMissingProducer(FriendlyByteBuf buf, MissingProducerEntry m) {
        writeSafeUtf(buf, m.qualifiedKey(), 192);
        writeSafeUtf(buf, m.displayName(), 128);
        buf.writeVarLong(m.networkStored());

        int keyCount = Math.min(MAX_AFFECTED_KEYS, m.affectedPatternKeys().size());
        buf.writeVarInt(keyCount);
        for (int i = 0; i < keyCount; i++) {
            writeSafeUtf(buf, m.affectedPatternKeys().get(i), 192);
        }

        int slotCount = Math.min(MAX_AFFECTED_SLOTS, m.affectedSlots().size());
        buf.writeVarInt(slotCount);
        for (int i = 0; i < slotCount; i++) {
            encodeSlotRef(buf, m.affectedSlots().get(i));
        }
    }

    private static MissingProducerEntry decodeMissingProducer(FriendlyByteBuf buf) {
        String qualifiedKey = buf.readUtf(192);
        String displayName = buf.readUtf(128);
        long networkStored = buf.readVarLong();

        int keyCount = Math.min(MAX_AFFECTED_KEYS, Math.max(0, buf.readVarInt()));
        List<String> keys = new ArrayList<>(keyCount);
        for (int i = 0; i < keyCount; i++) {
            keys.add(buf.readUtf(192));
        }

        int slotCount = Math.min(MAX_AFFECTED_SLOTS, Math.max(0, buf.readVarInt()));
        List<PatternSlotRef> slots = new ArrayList<>(slotCount);
        for (int i = 0; i < slotCount; i++) {
            slots.add(decodeSlotRef(buf));
        }

        return new MissingProducerEntry(qualifiedKey, displayName, networkStored, keys, slots);
    }

    private static void writeSafeUtf(FriendlyByteBuf buf, String value, int maxLen) {
        if (value == null || value.isEmpty()) {
            buf.writeUtf("", maxLen);
            return;
        }
        String trimmed = value.length() > maxLen ? value.substring(0, maxLen) : value;
        buf.writeUtf(trimmed, maxLen);
    }
}
