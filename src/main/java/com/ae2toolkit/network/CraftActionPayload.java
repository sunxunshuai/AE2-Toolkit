package com.ae2toolkit.network;

import com.ae2toolkit.Ae2Toolkit;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * C2S：合成卡单诊断页操作包（立即重新诊断 / 定位某条诊断结论并画出供应器→目标连线）。
 * 服务端处理前必须重新校验权限与 gridId。
 */
public record CraftActionPayload(
        int gridId,
        String cpuKey,
        Action action,
        int findingIndex
) implements CustomPacketPayload {

    public enum Action {
        REDIAGNOSE,
        LOCATE_FINDING;

        public static Action byOrdinal(int idx) {
            Action[] values = values();
            return (idx >= 0 && idx < values.length) ? values[idx] : REDIAGNOSE;
        }
    }

    public static final Type<CraftActionPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(Ae2Toolkit.MOD_ID, "craft_action")
    );

    public static final StreamCodec<RegistryFriendlyByteBuf, CraftActionPayload> STREAM_CODEC =
            new StreamCodec<>() {
                @Override
                public CraftActionPayload decode(RegistryFriendlyByteBuf buf) {
                    int gridId = buf.readVarInt();
                    String cpuKey = buf.readUtf(128);
                    Action action = Action.byOrdinal(buf.readVarInt());
                    int findingIndex = buf.readVarInt();
                    return new CraftActionPayload(gridId, cpuKey, action, findingIndex);
                }

                @Override
                public void encode(RegistryFriendlyByteBuf buf, CraftActionPayload value) {
                    buf.writeVarInt(value.gridId);
                    String key = value.cpuKey == null ? "" : (value.cpuKey.length() > 128 ? value.cpuKey.substring(0, 128) : value.cpuKey);
                    buf.writeUtf(key, 128);
                    buf.writeVarInt(value.action.ordinal());
                    buf.writeVarInt(value.findingIndex);
                }
            };

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
