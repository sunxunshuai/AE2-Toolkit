package com.ae2toolkit.network;

import com.ae2toolkit.Ae2Toolkit;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * S2C：打开多方块构筑器界面并携带推荐锚点坐标。
 */
public record OpenBuilderScreenPayload(BlockPos suggestedOrigin) implements CustomPacketPayload {

    public static final Type<OpenBuilderScreenPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(Ae2Toolkit.MOD_ID, "open_builder_screen")
    );

    public static final StreamCodec<RegistryFriendlyByteBuf, OpenBuilderScreenPayload> STREAM_CODEC =
            new StreamCodec<>() {
                @Override
                public OpenBuilderScreenPayload decode(RegistryFriendlyByteBuf buf) {
                    return new OpenBuilderScreenPayload(buf.readBlockPos());
                }

                @Override
                public void encode(RegistryFriendlyByteBuf buf, OpenBuilderScreenPayload value) {
                    buf.writeBlockPos(value.suggestedOrigin);
                }
            };

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
