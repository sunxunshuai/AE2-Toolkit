package com.ae2toolkit.network;

import com.ae2toolkit.Ae2Toolkit;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/**
 * S2C：向客户端推送单台被右键检测机器的完整诊断详情（兼容 AE2 节点、非 AE2 机器与多方块）。
 */
public record MachineDetailPayload(
        ResourceLocation blockId,
        ResourceLocation itemId,
        String modName,
        String displayName,
        ResourceLocation dimension,
        BlockPos pos,
        @Nullable Direction side,
        boolean hasTick,
        boolean passive,
        double avgTickMicros,
        double maxTickMicros,
        double ticksPerSecond,
        int lagLevelOrdinal,
        boolean isAe2,
        int gridId,
        boolean nodeActive,
        double idlePower,
        double ioPerSecond,
        double oscillationScore,
        String p2pInfo,
        boolean hasMultiblock,
        String multiblockName,
        boolean multiblockFormed,
        String multiblockExtra,
        double multiblockAvgUs,
        int multiblockLagOrdinal,
        boolean hasEnergy,
        long energyStored,
        long energyCapacity,
        boolean hasItems,
        int itemSlotsUsed,
        int itemSlotsTotal,
        boolean hasFluid,
        long fluidStored,
        long fluidCapacity,
        String fluidName,
        List<String> extraLines,
        List<DetailSection> nbtSections
) implements CustomPacketPayload {

    /**
     * 可折叠的多方块组成 / 完整 NBT 分组数据（客户端默认折叠，点击展开查看明细）。
     */
    public record DetailSection(
            String title,
            String summary,
            List<String> lines
    ) {
    }

    public static final Type<MachineDetailPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(Ae2Toolkit.MOD_ID, "machine_detail")
    );

    public static final StreamCodec<RegistryFriendlyByteBuf, MachineDetailPayload> STREAM_CODEC =
            new StreamCodec<>() {
                @Override
                public MachineDetailPayload decode(RegistryFriendlyByteBuf buf) {
                    ResourceLocation blockId = buf.readResourceLocation();
                    ResourceLocation itemId = buf.readResourceLocation();
                    String modName = buf.readUtf(64);
                    String displayName = buf.readUtf(128);
                    ResourceLocation dimension = buf.readResourceLocation();
                    BlockPos pos = buf.readBlockPos();
                    byte sideOrd = buf.readByte();
                    Direction[] dirs = Direction.values();
                    Direction side = (sideOrd >= 0 && sideOrd < dirs.length) ? dirs[sideOrd] : null;

                    boolean hasTick = buf.readBoolean();
                    boolean passive = buf.readBoolean();
                    double avgTick = buf.readDouble();
                    double maxTick = buf.readDouble();
                    double tps = buf.readDouble();
                    int lagOrd = buf.readVarInt();

                    boolean isAe2 = buf.readBoolean();
                    int gridId = buf.readVarInt();
                    boolean nodeActive = buf.readBoolean();
                    double idlePower = buf.readDouble();
                    double ioPerSec = buf.readDouble();
                    double osc = buf.readDouble();
                    String p2pInfo = buf.readUtf(128);

                    boolean hasMb = buf.readBoolean();
                    String mbName = buf.readUtf(128);
                    boolean mbFormed = buf.readBoolean();
                    String mbExtra = buf.readUtf(128);
                    double mbAvgUs = buf.readDouble();
                    int mbLagOrd = buf.readVarInt();

                    boolean hasEnergy = buf.readBoolean();
                    long energyStored = buf.readVarLong();
                    long energyCapacity = buf.readVarLong();

                    boolean hasItems = buf.readBoolean();
                    int slotsUsed = buf.readVarInt();
                    int slotsTotal = buf.readVarInt();

                    boolean hasFluid = buf.readBoolean();
                    long fluidStored = buf.readVarLong();
                    long fluidCapacity = buf.readVarLong();
                    String fluidName = buf.readUtf(128);

                    int extraCount = Math.min(16, buf.readVarInt());
                    List<String> extraLines = new ArrayList<>(extraCount);
                    for (int i = 0; i < extraCount; i++) {
                        extraLines.add(buf.readUtf(200));
                    }

                    int secCount = Math.min(24, Math.max(0, buf.readVarInt()));
                    List<DetailSection> nbtSections = new ArrayList<>(secCount);
                    for (int i = 0; i < secCount; i++) {
                        String title = buf.readUtf(128);
                        String summary = buf.readUtf(160);
                        int lineCount = Math.min(180, Math.max(0, buf.readVarInt()));
                        List<String> lines = new ArrayList<>(lineCount);
                        for (int j = 0; j < lineCount; j++) {
                            lines.add(buf.readUtf(240));
                        }
                        nbtSections.add(new DetailSection(title, summary, List.copyOf(lines)));
                    }

                    return new MachineDetailPayload(
                            blockId, itemId, modName, displayName, dimension, pos, side,
                            hasTick, passive, avgTick, maxTick, tps, lagOrd,
                            isAe2, gridId, nodeActive, idlePower, ioPerSec, osc, p2pInfo,
                            hasMb, mbName, mbFormed, mbExtra, mbAvgUs, mbLagOrd,
                            hasEnergy, energyStored, energyCapacity,
                            hasItems, slotsUsed, slotsTotal,
                            hasFluid, fluidStored, fluidCapacity, fluidName,
                            List.copyOf(extraLines),
                            List.copyOf(nbtSections)
                    );
                }

                @Override
                public void encode(RegistryFriendlyByteBuf buf, MachineDetailPayload v) {
                    buf.writeResourceLocation(v.blockId);
                    buf.writeResourceLocation(v.itemId);
                    writeSafe(buf, v.modName, 64);
                    writeSafe(buf, v.displayName, 128);
                    buf.writeResourceLocation(v.dimension);
                    buf.writeBlockPos(v.pos);
                    buf.writeByte(v.side == null ? -1 : v.side.ordinal());

                    buf.writeBoolean(v.hasTick);
                    buf.writeBoolean(v.passive);
                    buf.writeDouble(v.avgTickMicros);
                    buf.writeDouble(v.maxTickMicros);
                    buf.writeDouble(v.ticksPerSecond);
                    buf.writeVarInt(v.lagLevelOrdinal);

                    buf.writeBoolean(v.isAe2);
                    buf.writeVarInt(v.gridId);
                    buf.writeBoolean(v.nodeActive);
                    buf.writeDouble(v.idlePower);
                    buf.writeDouble(v.ioPerSecond);
                    buf.writeDouble(v.oscillationScore);
                    writeSafe(buf, v.p2pInfo, 128);

                    buf.writeBoolean(v.hasMultiblock);
                    writeSafe(buf, v.multiblockName, 128);
                    buf.writeBoolean(v.multiblockFormed);
                    writeSafe(buf, v.multiblockExtra, 128);
                    buf.writeDouble(v.multiblockAvgUs);
                    buf.writeVarInt(v.multiblockLagOrdinal);

                    buf.writeBoolean(v.hasEnergy);
                    buf.writeVarLong(Math.max(0L, v.energyStored));
                    buf.writeVarLong(Math.max(0L, v.energyCapacity));

                    buf.writeBoolean(v.hasItems);
                    buf.writeVarInt(Math.max(0, v.itemSlotsUsed));
                    buf.writeVarInt(Math.max(0, v.itemSlotsTotal));

                    buf.writeBoolean(v.hasFluid);
                    buf.writeVarLong(Math.max(0L, v.fluidStored));
                    buf.writeVarLong(Math.max(0L, v.fluidCapacity));
                    writeSafe(buf, v.fluidName, 128);

                    List<String> extras = v.extraLines == null ? List.of() : v.extraLines;
                    int count = Math.min(16, extras.size());
                    buf.writeVarInt(count);
                    for (int i = 0; i < count; i++) {
                        writeSafe(buf, extras.get(i), 200);
                    }

                    List<DetailSection> secs = v.nbtSections == null ? List.of() : v.nbtSections;
                    int secCount = Math.min(24, secs.size());
                    buf.writeVarInt(secCount);
                    for (int i = 0; i < secCount; i++) {
                        DetailSection sec = secs.get(i);
                        writeSafe(buf, sec.title(), 128);
                        writeSafe(buf, sec.summary(), 160);
                        List<String> lines = sec.lines() == null ? List.of() : sec.lines();
                        int lineCount = Math.min(180, lines.size());
                        buf.writeVarInt(lineCount);
                        for (int j = 0; j < lineCount; j++) {
                            writeSafe(buf, lines.get(j), 240);
                        }
                    }
                }
            };

    private static void writeSafe(RegistryFriendlyByteBuf buf, @Nullable String s, int maxLen) {
        if (s == null || s.isEmpty()) {
            buf.writeUtf("", maxLen);
            return;
        }
        buf.writeUtf(s.length() > maxLen ? s.substring(0, maxLen) : s, maxLen);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
