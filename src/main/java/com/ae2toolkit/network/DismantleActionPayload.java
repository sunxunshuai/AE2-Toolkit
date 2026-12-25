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
import net.minecraft.world.level.block.Rotation;

/**
 * C2S：多方块一键拆除请求（扫描投影范围 / 扫描世界坐标 / 切换回收到AE或背包 / 执行一键拆除）。
 */
public record DismantleActionPayload(
        Action action,
        ResourceLocation blueprintId,
        BlockPos anchorPos,
        Rotation rotation,
        boolean recycleToAe,
        Map<String, Integer> configParams,
        Map<ResourceLocation, ResourceLocation> blockOverrides,
        List<BlockPos> targetPositions
) implements CustomPacketPayload {

    public static final int MAX_DISMANTLE_POSITIONS = 32_768;

    public enum Action {
        SCAN_AT_POS,
        SCAN_PROJECTION,
        EXECUTE_DISMANTLE,
        SET_RECYCLE_TO_AE;

        public static Action byOrdinal(int ord) {
            Action[] all = values();
            return (ord >= 0 && ord < all.length) ? all[ord] : SCAN_AT_POS;
        }
    }

    public static final Type<DismantleActionPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(Ae2Toolkit.MOD_ID, "dismantle_action")
    );

    public static final StreamCodec<RegistryFriendlyByteBuf, DismantleActionPayload> STREAM_CODEC =
            new StreamCodec<>() {
                @Override
                public DismantleActionPayload decode(RegistryFriendlyByteBuf buf) {
                    Action action = Action.byOrdinal(buf.readVarInt());
                    ResourceLocation id = buf.readResourceLocation();
                    BlockPos anchor = buf.readBlockPos();
                    Rotation[] rots = Rotation.values();
                    int rOrd = buf.readVarInt();
                    Rotation rot = (rOrd >= 0 && rOrd < rots.length) ? rots[rOrd] : Rotation.NONE;
                    boolean toAe = buf.readBoolean();

                    int cfgSize = Math.min(32, Math.max(0, buf.readVarInt()));
                    Map<String, Integer> cfg = new LinkedHashMap<>(cfgSize);
                    for (int i = 0; i < cfgSize; i++) {
                        cfg.put(buf.readUtf(64), buf.readVarInt());
                    }

                    int ovSize = Math.min(32, Math.max(0, buf.readVarInt()));
                    Map<ResourceLocation, ResourceLocation> overrides = new LinkedHashMap<>(ovSize);
                    for (int i = 0; i < ovSize; i++) {
                        overrides.put(buf.readResourceLocation(), buf.readResourceLocation());
                    }

                    int posCount = Math.min(MAX_DISMANTLE_POSITIONS, Math.max(0, buf.readVarInt()));
                    List<BlockPos> positions = new ArrayList<>(posCount);
                    for (int i = 0; i < posCount; i++) {
                        positions.add(buf.readBlockPos());
                    }
                    return new DismantleActionPayload(
                            action, id, anchor, rot, toAe,
                            Map.copyOf(cfg), Map.copyOf(overrides), List.copyOf(positions)
                    );
                }

                @Override
                public void encode(RegistryFriendlyByteBuf buf, DismantleActionPayload v) {
                    buf.writeVarInt(v.action.ordinal());
                    buf.writeResourceLocation(v.blueprintId);
                    buf.writeBlockPos(v.anchorPos);
                    buf.writeVarInt(v.rotation.ordinal());
                    buf.writeBoolean(v.recycleToAe);

                    Map<String, Integer> cfg = v.configParams == null ? Map.of() : v.configParams;
                    int cfgCount = Math.min(32, cfg.size());
                    buf.writeVarInt(cfgCount);
                    int w = 0;
                    for (Map.Entry<String, Integer> e : cfg.entrySet()) {
                        if (w++ >= cfgCount) break;
                        String k = e.getKey() == null ? "" : e.getKey();
                        buf.writeUtf(k.length() > 64 ? k.substring(0, 64) : k, 64);
                        buf.writeVarInt(e.getValue() == null ? 0 : e.getValue());
                    }

                    Map<ResourceLocation, ResourceLocation> ov = v.blockOverrides == null ? Map.of() : v.blockOverrides;
                    int ovCount = Math.min(32, ov.size());
                    buf.writeVarInt(ovCount);
                    w = 0;
                    for (Map.Entry<ResourceLocation, ResourceLocation> e : ov.entrySet()) {
                        if (w++ >= ovCount) break;
                        buf.writeResourceLocation(e.getKey());
                        buf.writeResourceLocation(e.getValue());
                    }

                    List<BlockPos> posList = v.targetPositions == null ? List.of() : v.targetPositions;
                    int pCount = Math.min(MAX_DISMANTLE_POSITIONS, posList.size());
                    buf.writeVarInt(pCount);
                    for (int i = 0; i < pCount; i++) {
                        buf.writeBlockPos(posList.get(i));
                    }
                }
            };

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
