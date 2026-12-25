package com.ae2toolkit.network;

import com.ae2toolkit.Ae2Toolkit;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/**
 * C2S：客户端请求定位某个网络中的指定节点。
 * 服务端处理前必须重新校验权限、gridId 及该节点在网络中的真实存在性。
 */
public record LocateNodePayload(
        int gridId,
        ResourceLocation dimension,
        BlockPos pos,
        @Nullable Direction side,
        String label
) implements CustomPacketPayload {

    public static final Type<LocateNodePayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(Ae2Toolkit.MOD_ID, "locate_node")
    );

    public static final StreamCodec<RegistryFriendlyByteBuf, LocateNodePayload> STREAM_CODEC =
            new StreamCodec<>() {
                @Override
                public LocateNodePayload decode(RegistryFriendlyByteBuf buf) {
                    int gridId = buf.readVarInt();
                    ResourceLocation dim = buf.readResourceLocation();
                    BlockPos pos = buf.readBlockPos();
                    byte sideOrd = buf.readByte();
                    Direction[] dirs = Direction.values();
                    Direction side = (sideOrd >= 0 && sideOrd < dirs.length) ? dirs[sideOrd] : null;
                    String label = buf.readUtf(128);
                    return new LocateNodePayload(gridId, dim, pos, side, label);
                }

                @Override
                public void encode(RegistryFriendlyByteBuf buf, LocateNodePayload value) {
                    buf.writeVarInt(value.gridId);
                    buf.writeResourceLocation(value.dimension);
                    buf.writeBlockPos(value.pos);
                    buf.writeByte(value.side == null ? -1 : value.side.ordinal());
                    String lbl = value.label == null ? "" : (value.label.length() > 128 ? value.label.substring(0, 128) : value.label);
                    buf.writeUtf(lbl, 128);
                }
            };

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
