package com.ae2toolkit.network;

import com.ae2toolkit.Ae2Toolkit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * S2C：打开「多方块一键拆除确认」界面，展示识别到的结构名称、尺寸、待回收方块列表及 AE 网络状态。
 */
public record OpenDismantleScreenPayload(
        String structureName,
        String modName,
        String dimensionsText,
        BlockPos anchorPos,
        List<BlockPos> positions,
        Map<ResourceLocation, Integer> itemCounts,
        boolean aeLinked,
        boolean aeOnline,
        boolean recycleToAe
) implements CustomPacketPayload {

    public static final Type<OpenDismantleScreenPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(Ae2Toolkit.MOD_ID, "open_dismantle_screen")
    );

    public static final StreamCodec<RegistryFriendlyByteBuf, OpenDismantleScreenPayload> STREAM_CODEC =
            new StreamCodec<>() {
                @Override
                public OpenDismantleScreenPayload decode(RegistryFriendlyByteBuf buf) {
                    String name = buf.readUtf(128);
                    String mod = buf.readUtf(96);
                    String dim = buf.readUtf(48);
                    BlockPos anchor = buf.readBlockPos();

                    int posCount = Math.min(DismantleActionPayload.MAX_DISMANTLE_POSITIONS, Math.max(0, buf.readVarInt()));
                    List<BlockPos> positions = new ArrayList<>(posCount);
                    for (int i = 0; i < posCount; i++) {
                        positions.add(buf.readBlockPos());
                    }

                    int itemSize = Math.min(512, Math.max(0, buf.readVarInt()));
                    Map<ResourceLocation, Integer> counts = new LinkedHashMap<>(itemSize);
                    for (int i = 0; i < itemSize; i++) {
                        counts.put(buf.readResourceLocation(), buf.readVarInt());
                    }

                    boolean linked = buf.readBoolean();
                    boolean online = buf.readBoolean();
                    boolean toAe = buf.readBoolean();
                    return new OpenDismantleScreenPayload(
                            name, mod, dim, anchor, List.copyOf(positions), Map.copyOf(counts), linked, online, toAe
                    );
                }

                @Override
                public void encode(RegistryFriendlyByteBuf buf, OpenDismantleScreenPayload v) {
                    buf.writeUtf(v.structureName == null ? "" : v.structureName, 128);
                    buf.writeUtf(v.modName == null ? "" : v.modName, 96);
                    buf.writeUtf(v.dimensionsText == null ? "" : v.dimensionsText, 48);
                    buf.writeBlockPos(v.anchorPos);

                    List<BlockPos> posList = v.positions == null ? List.of() : v.positions;
                    int pCount = Math.min(DismantleActionPayload.MAX_DISMANTLE_POSITIONS, posList.size());
                    buf.writeVarInt(pCount);
                    for (int i = 0; i < pCount; i++) {
                        buf.writeBlockPos(posList.get(i));
                    }

                    Map<ResourceLocation, Integer> counts = v.itemCounts == null ? Map.of() : v.itemCounts;
                    int cCount = Math.min(512, counts.size());
                    buf.writeVarInt(cCount);
                    int w = 0;
                    for (Map.Entry<ResourceLocation, Integer> e : counts.entrySet()) {
                        if (w++ >= cCount) break;
                        buf.writeResourceLocation(e.getKey());
                        buf.writeVarInt(e.getValue() == null ? 0 : e.getValue());
                    }

                    buf.writeBoolean(v.aeLinked);
                    buf.writeBoolean(v.aeOnline);
                    buf.writeBoolean(v.recycleToAe);
                }
            };

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
