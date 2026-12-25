package com.ae2toolkit.module.craft;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/**
 * 合成 CPU 快照与卡单诊断结论的二进制编解码器（接入 PagedSnapshotCodec）。
 */
public final class CraftSnapshotCodec {
    public static final String CHANNEL_CRAFT_CPUS = "craft_cpus";

    private static final int MAX_FINDINGS = 32;
    private static final int MAX_EVIDENCE = 16;
    private static final int MAX_TARGETS = 16;

    private CraftSnapshotCodec() {
    }

    public static void encode(FriendlyByteBuf buf, CraftCpuSnapshot s) {
        writeSafeUtf(buf, s.cpuKey(), 128);
        writeSafeUtf(buf, s.cpuName(), 128);
        buf.writeVarLong(s.storageBytes());
        buf.writeVarInt(s.coProcessors());
        buf.writeBoolean(s.busy());
        buf.writeBoolean(s.stuck());
        buf.writeVarInt(s.stuckSeconds());
        buf.writeResourceLocation(s.outputItemId());
        writeSafeUtf(buf, s.outputNameKey(), 256);
        writeSafeUtf(buf, s.outputCustomLabel(), 128);
        buf.writeVarLong(s.totalItems());
        buf.writeVarLong(s.progress());
        buf.writeVarLong(s.elapsedSeconds());
        buf.writeBoolean(s.degraded());

        int fCount = Math.min(MAX_FINDINGS, s.findings().size());
        buf.writeVarInt(fCount);
        for (int i = 0; i < fCount; i++) {
            encodeFinding(buf, s.findings().get(i));
        }
    }

    public static CraftCpuSnapshot decode(FriendlyByteBuf buf) {
        String cpuKey = buf.readUtf(128);
        String cpuName = buf.readUtf(128);
        long storageBytes = buf.readVarLong();
        int coProcessors = buf.readVarInt();
        boolean busy = buf.readBoolean();
        boolean stuck = buf.readBoolean();
        int stuckSeconds = buf.readVarInt();
        ResourceLocation outputItemId = buf.readResourceLocation();
        String outputNameKey = buf.readUtf(256);
        String outputCustomLabel = buf.readUtf(128);
        long totalItems = buf.readVarLong();
        long progress = buf.readVarLong();
        long elapsedSeconds = buf.readVarLong();
        boolean degraded = buf.readBoolean();

        int fCount = Math.min(MAX_FINDINGS, Math.max(0, buf.readVarInt()));
        List<Finding> findings = new ArrayList<>(fCount);
        for (int i = 0; i < fCount; i++) {
            findings.add(decodeFinding(buf));
        }
        return new CraftCpuSnapshot(
                cpuKey, cpuName, storageBytes, coProcessors, busy, stuck, stuckSeconds,
                outputItemId, outputNameKey, outputCustomLabel, totalItems, progress, elapsedSeconds,
                degraded, findings
        );
    }

    private static void encodeFinding(FriendlyByteBuf buf, Finding f) {
        buf.writeVarInt(f.reason().ordinal());
        buf.writeVarInt(f.severity().ordinal());
        writeSafeUtf(buf, f.suggestionKey(), 256);

        int eCount = Math.min(MAX_EVIDENCE, f.evidence().size());
        buf.writeVarInt(eCount);
        int written = 0;
        for (Map.Entry<String, String> entry : f.evidence().entrySet()) {
            if (written >= eCount) {
                break;
            }
            writeSafeUtf(buf, entry.getKey(), 64);
            writeSafeUtf(buf, entry.getValue(), 256);
            written++;
        }

        int tCount = Math.min(MAX_TARGETS, f.targets().size());
        buf.writeVarInt(tCount);
        for (int i = 0; i < tCount; i++) {
            LocateTarget t = f.targets().get(i);
            buf.writeResourceLocation(t.dimension());
            buf.writeBlockPos(t.pos());
            buf.writeByte(t.side() == null ? -1 : t.side().ordinal());
            writeSafeUtf(buf, t.label(), 128);
            buf.writeInt(t.colorArgb());
            boolean hasLink = t.linkToPos() != null;
            buf.writeBoolean(hasLink);
            if (hasLink) {
                buf.writeBlockPos(t.linkToPos());
                writeSafeUtf(buf, t.linkToLabel(), 128);
            }
        }
    }

    private static void writeSafeUtf(FriendlyByteBuf buf, String value, int maxLen) {
        if (value == null || value.isEmpty()) {
            buf.writeUtf("", maxLen);
            return;
        }
        buf.writeUtf(value.length() > maxLen ? value.substring(0, maxLen) : value, maxLen);
    }

    private static Finding decodeFinding(FriendlyByteBuf buf) {
        StuckReason reason = StuckReason.byOrdinal(buf.readVarInt());
        Severity severity = Severity.byOrdinal(buf.readVarInt());
        String suggestionKey = buf.readUtf(256);

        int eCount = Math.min(MAX_EVIDENCE, Math.max(0, buf.readVarInt()));
        Map<String, String> evidence = new LinkedHashMap<>(eCount);
        for (int i = 0; i < eCount; i++) {
            String k = buf.readUtf(64);
            String v = buf.readUtf(256);
            evidence.put(k, v);
        }

        int tCount = Math.min(MAX_TARGETS, Math.max(0, buf.readVarInt()));
        List<LocateTarget> targets = new ArrayList<>(tCount);
        Direction[] dirs = Direction.values();
        for (int i = 0; i < tCount; i++) {
            ResourceLocation dim = buf.readResourceLocation();
            BlockPos pos = buf.readBlockPos();
            byte sideOrd = buf.readByte();
            Direction side = (sideOrd >= 0 && sideOrd < dirs.length) ? dirs[sideOrd] : null;
            String label = buf.readUtf(128);
            int color = buf.readInt();
            boolean hasLink = buf.readBoolean();
            BlockPos linkPos = null;
            String linkLabel = "";
            if (hasLink) {
                linkPos = buf.readBlockPos();
                linkLabel = buf.readUtf(128);
            }
            targets.add(new LocateTarget(dim, pos, side, label, color, linkPos, linkLabel));
        }

        return new Finding(reason, severity, evidence, suggestionKey, targets);
    }
}
