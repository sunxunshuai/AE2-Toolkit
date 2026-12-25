package com.ae2toolkit.network;

import com.ae2toolkit.Ae2Toolkit;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * C2S 通用诊断请求载荷。
 * 客户端只传递意图与参数，服务端处理前必须通过 Permissions 与 GridRegistry 复核权限与网络存在性。
 */
public record RequestPayload(
        int requestId,
        RequestKind kind,
        int gridId,
        int page,
        String filter,
        String sortBy,
        boolean ascending
) implements CustomPacketPayload {

    public static final Type<RequestPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(Ae2Toolkit.MOD_ID, "request")
    );

    private static final StreamCodec<RegistryFriendlyByteBuf, RequestKind> KIND_CODEC =
            ByteBufCodecs.VAR_INT.map(
                    idx -> {
                        RequestKind[] values = RequestKind.values();
                        return (idx >= 0 && idx < values.length) ? values[idx] : RequestKind.GRID_LIST;
                    },
                    RequestKind::ordinal
            ).cast();

    public static final StreamCodec<RegistryFriendlyByteBuf, RequestPayload> STREAM_CODEC =
            new StreamCodec<>() {
                @Override
                public RequestPayload decode(RegistryFriendlyByteBuf buf) {
                    int requestId = buf.readVarInt();
                    RequestKind kind = KIND_CODEC.decode(buf);
                    int gridId = buf.readVarInt();
                    int page = buf.readVarInt();
                    String filter = buf.readUtf(256);
                    String sortBy = buf.readUtf(64);
                    boolean ascending = buf.readBoolean();
                    return new RequestPayload(requestId, kind, gridId, page, filter, sortBy, ascending);
                }

                @Override
                public void encode(RegistryFriendlyByteBuf buf, RequestPayload value) {
                    buf.writeVarInt(value.requestId);
                    KIND_CODEC.encode(buf, value.kind);
                    buf.writeVarInt(value.gridId);
                    buf.writeVarInt(value.page);
                    String f = value.filter == null ? "" : (value.filter.length() > 256 ? value.filter.substring(0, 256) : value.filter);
                    String s = value.sortBy == null ? "" : (value.sortBy.length() > 64 ? value.sortBy.substring(0, 64) : value.sortBy);
                    buf.writeUtf(f, 256);
                    buf.writeUtf(s, 64);
                    buf.writeBoolean(value.ascending);
                }
            };

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
