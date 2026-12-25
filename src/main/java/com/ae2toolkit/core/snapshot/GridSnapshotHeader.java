package com.ae2toolkit.core.snapshot;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;

/**
 * 单个网络的体检概要头信息（与分页 NodeSnapshot 配合下发）。
 */
public record GridSnapshotHeader(
        int gridId,
        int totalNodes,
        int activeNodes,
        double avgPowerUsage,
        double avgPowerInjection,
        double totalIdlePower,
        long capturedAtMillis,
        boolean tickHookAvailable,
        boolean ioHookAvailable,
        boolean ae2MonitorEnabled
) {
    public static final StreamCodec<FriendlyByteBuf, GridSnapshotHeader> STREAM_CODEC = new StreamCodec<>() {
        @Override
        public GridSnapshotHeader decode(FriendlyByteBuf buf) {
            return GridSnapshotHeader.decode(buf);
        }

        @Override
        public void encode(FriendlyByteBuf buf, GridSnapshotHeader value) {
            GridSnapshotHeader.encode(buf, value);
        }
    };

    public static void encode(FriendlyByteBuf buf, GridSnapshotHeader h) {
        buf.writeVarInt(h.gridId);
        buf.writeVarInt(h.totalNodes);
        buf.writeVarInt(h.activeNodes);
        buf.writeDouble(h.avgPowerUsage);
        buf.writeDouble(h.avgPowerInjection);
        buf.writeDouble(h.totalIdlePower);
        buf.writeVarLong(h.capturedAtMillis);
        buf.writeBoolean(h.tickHookAvailable);
        buf.writeBoolean(h.ioHookAvailable);
        buf.writeBoolean(h.ae2MonitorEnabled);
    }

    public static GridSnapshotHeader decode(FriendlyByteBuf buf) {
        return new GridSnapshotHeader(
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readDouble(),
                buf.readDouble(),
                buf.readDouble(),
                buf.readVarLong(),
                buf.readBoolean(),
                buf.readBoolean(),
                buf.readBoolean()
        );
    }
}
