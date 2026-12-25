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
 * C2S：请求服务端刷新或打开指定坐标机器的单机诊断详情（或原地定位）。
 */
public record RequestMachineDetailPayload(
        ResourceLocation dimension,
        BlockPos pos,
        @Nullable Direction side,
        boolean locateOnly
) implements CustomPacketPayload {

    public static final Type<RequestMachineDetailPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(Ae2Toolkit.MOD_ID, "request_machine_detail")
    );

    public static final StreamCodec<RegistryFriendlyByteBuf, RequestMachineDetailPayload> STREAM_CODEC =
            new StreamCodec<>() {
                @Override
                public RequestMachineDetailPayload decode(RegistryFriendlyByteBuf buf) {
                    ResourceLocation dim = buf.readResourceLocation();
                    BlockPos pos = buf.readBlockPos();
                    byte sideOrd = buf.readByte();
                    Direction[] dirs = Direction.values();
                    Direction side = (sideOrd >= 0 && sideOrd < dirs.length) ? dirs[sideOrd] : null;
                    boolean locateOnly = buf.readBoolean();
                    return new RequestMachineDetailPayload(dim, pos, side, locateOnly);
                }

                @Override
                public void encode(RegistryFriendlyByteBuf buf, RequestMachineDetailPayload value) {
                    buf.writeResourceLocation(value.dimension);
                    buf.writeBlockPos(value.pos);
                    buf.writeByte(value.side == null ? -1 : value.side.ordinal());
                    buf.writeBoolean(value.locateOnly);
                }
            };

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
