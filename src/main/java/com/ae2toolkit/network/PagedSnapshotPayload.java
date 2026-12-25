package com.ae2toolkit.network;

import com.ae2toolkit.Ae2Toolkit;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * S2C 通用分页快照载荷（严格限制单包字节数 ≤ 512 KB）。
 */
public record PagedSnapshotPayload(
        int requestId,
        String channel,
        int gridId,
        int page,
        int totalPages,
        int totalItems,
        int itemCountInPage,
        byte[] data
) implements CustomPacketPayload {

    /**
     * 单包最大负载字节数（512 KB，AGENTS.md 规则 11）。
     */
    public static final int MAX_PAYLOAD_BYTES = 512 * 1024;
    /**
     * 留给包头元数据的安全余量，避免接近 512 KB 上限。
     */
    public static final int SAFE_DATA_BYTES = MAX_PAYLOAD_BYTES - 4096;

    public static final Type<PagedSnapshotPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(Ae2Toolkit.MOD_ID, "paged_snapshot")
    );

    public static final StreamCodec<RegistryFriendlyByteBuf, PagedSnapshotPayload> STREAM_CODEC =
            new StreamCodec<>() {
                @Override
                public PagedSnapshotPayload decode(RegistryFriendlyByteBuf buf) {
                    int requestId = buf.readVarInt();
                    String channel = buf.readUtf(64);
                    int gridId = buf.readVarInt();
                    int page = buf.readVarInt();
                    int totalPages = buf.readVarInt();
                    int totalItems = buf.readVarInt();
                    int itemCountInPage = buf.readVarInt();
                    byte[] data = buf.readByteArray(MAX_PAYLOAD_BYTES);
                    return new PagedSnapshotPayload(
                            requestId, channel, gridId, page, totalPages, totalItems, itemCountInPage, data
                    );
                }

                @Override
                public void encode(RegistryFriendlyByteBuf buf, PagedSnapshotPayload value) {
                    if (value.data.length > MAX_PAYLOAD_BYTES) {
                        throw new IllegalArgumentException(
                                "PagedSnapshotPayload data exceeds 512 KB limit: " + value.data.length
                        );
                    }
                    buf.writeVarInt(value.requestId);
                    buf.writeUtf(value.channel == null ? "" : value.channel, 64);
                    buf.writeVarInt(value.gridId);
                    buf.writeVarInt(value.page);
                    buf.writeVarInt(value.totalPages);
                    buf.writeVarInt(value.totalItems);
                    buf.writeVarInt(value.itemCountInPage);
                    buf.writeByteArray(value.data);
                }
            };

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
