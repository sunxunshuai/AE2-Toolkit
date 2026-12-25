package com.ae2toolkit.module.p2p;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/**
 * P2PGroupSnapshot 的分页二进制编解码器（接入 PagedSnapshotCodec）。
 */
public final class P2PSnapshotCodec {
    public static final String CHANNEL_P2P_GROUPS = "p2p_groups";

    private static final int MAX_OUTPUTS = 256;
    private static final int MAX_ISSUES = 16;

    private P2PSnapshotCodec() {
    }

    public static void encode(FriendlyByteBuf buf, P2PGroupSnapshot g) {
        buf.writeShort(g.frequency());
        buf.writeVarInt(g.p2pType().ordinal());
        buf.writeResourceLocation(g.iconItemId());
        writeSafeUtf(buf, g.displayName(), 64);

        boolean hasInput = g.input() != null;
        buf.writeBoolean(hasInput);
        if (hasInput) {
            encodeEndpoint(buf, g.input());
        }

        int outCount = Math.min(MAX_OUTPUTS, g.outputs().size());
        buf.writeVarInt(outCount);
        for (int i = 0; i < outCount; i++) {
            encodeEndpoint(buf, g.outputs().get(i));
        }

        int issueCount = Math.min(MAX_ISSUES, g.issues().size());
        buf.writeVarInt(issueCount);
        for (int i = 0; i < issueCount; i++) {
            buf.writeVarInt(g.issues().get(i).ordinal());
        }
    }

    public static P2PGroupSnapshot decode(FriendlyByteBuf buf) {
        short freq = buf.readShort();
        P2PType type = P2PType.byOrdinal(buf.readVarInt());
        ResourceLocation iconId = buf.readResourceLocation();
        String name = buf.readUtf(64);

        P2PEndpointSnapshot input = buf.readBoolean() ? decodeEndpoint(buf) : null;

        int outCount = Math.min(MAX_OUTPUTS, Math.max(0, buf.readVarInt()));
        List<P2PEndpointSnapshot> outputs = new ArrayList<>(outCount);
        for (int i = 0; i < outCount; i++) {
            outputs.add(decodeEndpoint(buf));
        }

        int issueCount = Math.min(MAX_ISSUES, Math.max(0, buf.readVarInt()));
        List<P2PIssue> issues = new ArrayList<>(issueCount);
        for (int i = 0; i < issueCount; i++) {
            issues.add(P2PIssue.byOrdinal(buf.readVarInt()));
        }

        return new P2PGroupSnapshot(freq, type, iconId, name, input, outputs, issues);
    }

    private static void encodeEndpoint(FriendlyByteBuf buf, P2PEndpointSnapshot e) {
        buf.writeResourceLocation(e.dimension());
        buf.writeBlockPos(e.pos());
        buf.writeByte(e.side() == null ? -1 : e.side().ordinal());
        buf.writeBoolean(e.output());
        writeSafeUtf(buf, e.customName(), 64);
        buf.writeBoolean(e.chunkLoaded());
        buf.writeBoolean(e.active());
        buf.writeBoolean(e.missingChannel());
    }

    private static void writeSafeUtf(FriendlyByteBuf buf, String value, int maxLen) {
        if (value == null || value.isEmpty()) {
            buf.writeUtf("", maxLen);
            return;
        }
        buf.writeUtf(value.length() > maxLen ? value.substring(0, maxLen) : value, maxLen);
    }

    private static P2PEndpointSnapshot decodeEndpoint(FriendlyByteBuf buf) {
        ResourceLocation dim = buf.readResourceLocation();
        BlockPos pos = buf.readBlockPos();
        byte sideOrd = buf.readByte();
        Direction[] dirs = Direction.values();
        Direction side = (sideOrd >= 0 && sideOrd < dirs.length) ? dirs[sideOrd] : null;
        boolean output = buf.readBoolean();
        String customName = buf.readUtf(64);
        boolean chunkLoaded = buf.readBoolean();
        boolean active = buf.readBoolean();
        boolean missingChannel = buf.readBoolean();
        return new P2PEndpointSnapshot(dim, pos, side, output, customName, chunkLoaded, active, missingChannel);
    }
}
