package com.ae2toolkit.network;

import com.ae2toolkit.Ae2Toolkit;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * S2C：同步多方块构筑器当前链接的 AE 网络状态、所选蓝图各材料的实时库存（AE 网络 + 背包总和），
 * 以及本次建造是否已全部成功（供客户端按设置自动关闭投影；缺料/失败时始终为 false）。
 */
public record BuilderStockPayload(
        ResourceLocation blueprintId,
        boolean aeLinked,
        boolean aeOnline,
        String linkSummary,
        Map<ResourceLocation, Long> stockByItem,
        boolean buildCompleted
) implements CustomPacketPayload {

    public BuilderStockPayload(
            ResourceLocation blueprintId,
            boolean aeLinked,
            boolean aeOnline,
            String linkSummary,
            Map<ResourceLocation, Long> stockByItem
    ) {
        this(blueprintId, aeLinked, aeOnline, linkSummary, stockByItem, false);
    }

    public static final Type<BuilderStockPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(Ae2Toolkit.MOD_ID, "builder_stock")
    );

    public static final StreamCodec<RegistryFriendlyByteBuf, BuilderStockPayload> STREAM_CODEC =
            new StreamCodec<>() {
                @Override
                public BuilderStockPayload decode(RegistryFriendlyByteBuf buf) {
                    ResourceLocation bpId = buf.readResourceLocation();
                    boolean linked = buf.readBoolean();
                    boolean online = buf.readBoolean();
                    String summary = buf.readUtf(128);
                    int size = Math.min(512, buf.readVarInt());
                    Map<ResourceLocation, Long> map = new LinkedHashMap<>(size);
                    for (int i = 0; i < size; i++) {
                        ResourceLocation itemId = buf.readResourceLocation();
                        long count = buf.readVarLong();
                        map.put(itemId, count);
                    }
                    boolean completed = buf.readBoolean();
                    return new BuilderStockPayload(bpId, linked, online, summary, Map.copyOf(map), completed);
                }

                @Override
                public void encode(RegistryFriendlyByteBuf buf, BuilderStockPayload v) {
                    buf.writeResourceLocation(v.blueprintId);
                    buf.writeBoolean(v.aeLinked);
                    buf.writeBoolean(v.aeOnline);
                    String sum = v.linkSummary == null ? "" : v.linkSummary;
                    buf.writeUtf(sum.length() > 128 ? sum.substring(0, 128) : sum, 128);
                    Map<ResourceLocation, Long> map = v.stockByItem == null ? Map.of() : v.stockByItem;
                    int size = Math.min(512, map.size());
                    buf.writeVarInt(size);
                    int written = 0;
                    for (Map.Entry<ResourceLocation, Long> e : map.entrySet()) {
                        if (written++ >= size) break;
                        buf.writeResourceLocation(e.getKey());
                        buf.writeVarLong(Math.max(0L, e.getValue()));
                    }
                    buf.writeBoolean(v.buildCompleted);
                }
            };

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
