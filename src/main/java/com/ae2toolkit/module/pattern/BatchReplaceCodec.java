package com.ae2toolkit.module.pattern;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;

/**
 * 批量替换预演结果（DryRunPreview）的二进制编解码器（接入 PagedSnapshotCodec）。
 */
public final class BatchReplaceCodec {
    public static final String CHANNEL_PATTERN_REPLACE_PREVIEW = "pattern_replace_preview";

    public static final int MAX_PREVIEW_ENTRIES = 512;
    public static final int MAX_SELECTED_SLOT_KEYS = 512;

    private BatchReplaceCodec() {
    }

    /**
     * 将 DryRunPreview 编码到字节缓冲区（带长度上限保护，防止单包超限）。
     */
    public static void encodePreview(FriendlyByteBuf buf, DryRunPreview preview) {
        writeSafeUtf(buf, preview.previewId(), 64);
        buf.writeVarInt(preview.gridId());

        ReplaceSpec spec = preview.spec();
        writeSafeUtf(buf, spec.sourceSpec(), 256);
        writeSafeUtf(buf, spec.targetItemId(), 256);
        buf.writeVarInt(spec.scope().ordinal());

        int slotKeyCount = Math.min(MAX_SELECTED_SLOT_KEYS, spec.selectedSlotKeys().size());
        buf.writeVarInt(slotKeyCount);
        for (int i = 0; i < slotKeyCount; i++) {
            writeSafeUtf(buf, spec.selectedSlotKeys().get(i), 192);
        }

        buf.writeVarInt(preview.willReplaceCount());
        buf.writeVarInt(preview.skippedCount());
        buf.writeVarInt(preview.unchangedCount());
        buf.writeVarInt(preview.unloadedSkippedCount());

        int entryCount = Math.min(MAX_PREVIEW_ENTRIES, preview.entries().size());
        buf.writeVarInt(entryCount);
        for (int i = 0; i < entryCount; i++) {
            encodeEntry(buf, preview.entries().get(i));
        }
    }

    /**
     * 从字节缓冲区解码 DryRunPreview。
     */
    public static DryRunPreview decodePreview(FriendlyByteBuf buf) {
        String previewId = buf.readUtf(64);
        int gridId = buf.readVarInt();

        String sourceSpec = buf.readUtf(256);
        String targetItemId = buf.readUtf(256);
        ReplaceScope scope = ReplaceScope.byOrdinal(buf.readVarInt());

        int slotKeyCount = Math.min(MAX_SELECTED_SLOT_KEYS, Math.max(0, buf.readVarInt()));
        List<String> selectedSlotKeys = new ArrayList<>(slotKeyCount);
        for (int i = 0; i < slotKeyCount; i++) {
            selectedSlotKeys.add(buf.readUtf(192));
        }
        ReplaceSpec spec = new ReplaceSpec(sourceSpec, targetItemId, scope, selectedSlotKeys);

        int willReplaceCount = buf.readVarInt();
        int skippedCount = buf.readVarInt();
        int unchangedCount = buf.readVarInt();
        int unloadedSkippedCount = buf.readVarInt();

        int entryCount = Math.min(MAX_PREVIEW_ENTRIES, Math.max(0, buf.readVarInt()));
        List<DryRunEntry> entries = new ArrayList<>(entryCount);
        for (int i = 0; i < entryCount; i++) {
            entries.add(decodeEntry(buf));
        }

        return new DryRunPreview(
                previewId,
                gridId,
                spec,
                entries,
                willReplaceCount,
                skippedCount,
                unchangedCount,
                unloadedSkippedCount
        );
    }

    private static void encodeEntry(FriendlyByteBuf buf, DryRunEntry entry) {
        boolean hasSlot = entry.slot() != null;
        buf.writeBoolean(hasSlot);
        if (hasSlot) {
            PatternSnapshotCodec.encodeSlotRef(buf, entry.slot());
        }
        writeSafeUtf(buf, entry.patternKey(), 192);
        buf.writeVarInt(entry.status().ordinal());
        writeSafeUtf(buf, entry.reasonCode(), 64);
        writeSafeUtf(buf, entry.reasonDetail(), 256);
        writeSafeUtf(buf, entry.beforeSummary(), 256);
        writeSafeUtf(buf, entry.afterSummary(), 256);
        writeSafeUtf(buf, entry.expectedContentHash(), 64);
    }

    private static DryRunEntry decodeEntry(FriendlyByteBuf buf) {
        PatternSlotRef slot = buf.readBoolean() ? PatternSnapshotCodec.decodeSlotRef(buf) : null;
        String patternKey = buf.readUtf(192);
        DryRunEntry.Status status = DryRunEntry.Status.byOrdinal(buf.readVarInt());
        String reasonCode = buf.readUtf(64);
        String reasonDetail = buf.readUtf(256);
        String beforeSummary = buf.readUtf(256);
        String afterSummary = buf.readUtf(256);
        String expectedContentHash = buf.readUtf(64);
        return new DryRunEntry(
                slot,
                patternKey,
                status,
                reasonCode,
                reasonDetail,
                beforeSummary,
                afterSummary,
                expectedContentHash
        );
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
