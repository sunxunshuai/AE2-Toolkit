package com.ae2toolkit.core.snapshot;

import com.ae2toolkit.module.health.MetricSource;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/**
 * 单个 AE2 节点（或聚合后的多方块/同类单方块集群）的不可变体检快照。
 * 不含任何 AE2/Level/BlockEntity 引用，可安全跨线程与网络序列化。
 */
public record NodeSnapshot(
        ResourceLocation itemId,
        String nameTranslationKey,
        ResourceLocation dimension,
        BlockPos pos,
        @Nullable Direction side,
        String customName,
        boolean active,
        boolean chunkLoaded,
        double avgTickMicros,
        double maxTickMicros,
        double ticksPerSecond,
        double oscillationScore,
        double ioPerSecond,
        double idlePower,
        MetricSource tickSource,
        MetricSource ioSource,
        byte groupKind,
        String groupKey,
        String groupLabel,
        int groupCount,
        int groupActiveCount
) {
    public static final byte GROUP_SINGLE = 0;
    public static final byte GROUP_MULTIBLOCK = 1;
    public static final byte GROUP_SIMPLE_CLUSTER = 2;

    /**
     * 向后兼容的 16 参构造器（单节点，无聚合）。
     */
    public NodeSnapshot(
            ResourceLocation itemId,
            String nameTranslationKey,
            ResourceLocation dimension,
            BlockPos pos,
            @Nullable Direction side,
            String customName,
            boolean active,
            boolean chunkLoaded,
            double avgTickMicros,
            double maxTickMicros,
            double ticksPerSecond,
            double oscillationScore,
            double ioPerSecond,
            double idlePower,
            MetricSource tickSource,
            MetricSource ioSource
    ) {
        this(
                itemId, nameTranslationKey, dimension, pos, side, customName, active, chunkLoaded,
                avgTickMicros, maxTickMicros, ticksPerSecond, oscillationScore, ioPerSecond, idlePower,
                tickSource, ioSource,
                GROUP_SINGLE, "", "", 1, active ? 1 : 0
        );
    }

    public boolean isGrouped() {
        return this.groupKind != GROUP_SINGLE && this.groupKey != null && !this.groupKey.isEmpty() && this.groupCount > 1;
    }

    public boolean isMultiblockGroup() {
        return this.groupKind == GROUP_MULTIBLOCK;
    }

    public boolean isSimpleClusterGroup() {
        return this.groupKind == GROUP_SIMPLE_CLUSTER;
    }

    public static final StreamCodec<FriendlyByteBuf, NodeSnapshot> STREAM_CODEC = new StreamCodec<>() {
        @Override
        public NodeSnapshot decode(FriendlyByteBuf buf) {
            return NodeSnapshot.decode(buf);
        }

        @Override
        public void encode(FriendlyByteBuf buf, NodeSnapshot value) {
            NodeSnapshot.encode(buf, value);
        }
    };

    public static void encode(FriendlyByteBuf buf, NodeSnapshot s) {
        buf.writeResourceLocation(s.itemId);
        writeSafeUtf(buf, s.nameTranslationKey, 256);
        buf.writeResourceLocation(s.dimension);
        buf.writeBlockPos(s.pos);
        buf.writeByte(s.side == null ? -1 : s.side.ordinal());
        writeSafeUtf(buf, s.customName, 128);
        buf.writeBoolean(s.active);
        buf.writeBoolean(s.chunkLoaded);
        buf.writeDouble(s.avgTickMicros);
        buf.writeDouble(s.maxTickMicros);
        buf.writeDouble(s.ticksPerSecond);
        buf.writeDouble(s.oscillationScore);
        buf.writeDouble(s.ioPerSecond);
        buf.writeDouble(s.idlePower);
        buf.writeByte(s.tickSource.ordinal());
        buf.writeByte(s.ioSource.ordinal());
        buf.writeByte(s.groupKind);
        writeSafeUtf(buf, s.groupKey, 160);
        writeSafeUtf(buf, s.groupLabel, 128);
        buf.writeVarInt(Math.max(1, s.groupCount));
        buf.writeVarInt(Math.max(0, s.groupActiveCount));
    }

    private static void writeSafeUtf(FriendlyByteBuf buf, @Nullable String value, int maxLen) {
        if (value == null || value.isEmpty()) {
            buf.writeUtf("", maxLen);
            return;
        }
        buf.writeUtf(value.length() > maxLen ? value.substring(0, maxLen) : value, maxLen);
    }

    public static NodeSnapshot decode(FriendlyByteBuf buf) {
        ResourceLocation itemId = buf.readResourceLocation();
        String nameKey = buf.readUtf(256);
        ResourceLocation dim = buf.readResourceLocation();
        BlockPos pos = buf.readBlockPos();
        byte sideOrd = buf.readByte();
        Direction[] dirs = Direction.values();
        Direction side = (sideOrd >= 0 && sideOrd < dirs.length) ? dirs[sideOrd] : null;
        String customName = buf.readUtf(128);
        boolean active = buf.readBoolean();
        boolean chunkLoaded = buf.readBoolean();
        double avgTick = buf.readDouble();
        double maxTick = buf.readDouble();
        double tps = buf.readDouble();
        double osc = buf.readDouble();
        double io = buf.readDouble();
        double idle = buf.readDouble();
        MetricSource[] sources = MetricSource.values();
        int tickSrcOrd = buf.readUnsignedByte();
        int ioSrcOrd = buf.readUnsignedByte();
        MetricSource tickSource = tickSrcOrd < sources.length ? sources[tickSrcOrd] : MetricSource.UNAVAILABLE;
        MetricSource ioSource = ioSrcOrd < sources.length ? sources[ioSrcOrd] : MetricSource.UNAVAILABLE;
        byte groupKind = buf.readByte();
        String groupKey = buf.readUtf(160);
        String groupLabel = buf.readUtf(128);
        int groupCount = Math.max(1, buf.readVarInt());
        int groupActiveCount = Math.max(0, buf.readVarInt());
        return new NodeSnapshot(
                itemId, nameKey, dim, pos, side, customName, active, chunkLoaded,
                avgTick, maxTick, tps, osc, io, idle, tickSource, ioSource,
                groupKind, groupKey, groupLabel, groupCount, groupActiveCount
        );
    }
}
