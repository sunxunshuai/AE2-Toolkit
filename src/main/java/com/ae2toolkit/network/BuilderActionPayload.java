package com.ae2toolkit.network;

import com.ae2toolkit.Ae2Toolkit;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Rotation;

/**
 * C2S：多方块构筑器操作（查询 AE 库存 / 选中蓝图 / 从链接的 AE 网络直接取货构建多方块），
 * 附带可自定义蓝图参数（如 ECO 长度、AE2 CPU 尺寸与存储/并行、物质构筑井样板仓配置等）。
 */
public record BuilderActionPayload(
        Action action,
        ResourceLocation blueprintId,
        BlockPos origin,
        Rotation rotation,
        Map<String, Integer> configParams,
        Map<ResourceLocation, ResourceLocation> blockOverrides,
        Map<BlockPos, ResourceLocation> posOverrides
) implements CustomPacketPayload {

    public BuilderActionPayload(Action action, ResourceLocation blueprintId, BlockPos origin, Rotation rotation) {
        this(action, blueprintId, origin, rotation, Map.of(), Map.of(), Map.of());
    }

    public BuilderActionPayload(
            Action action,
            ResourceLocation blueprintId,
            BlockPos origin,
            Rotation rotation,
            Map<String, Integer> configParams
    ) {
        this(action, blueprintId, origin, rotation, configParams, Map.of(), Map.of());
    }

    public BuilderActionPayload(
            Action action,
            ResourceLocation blueprintId,
            BlockPos origin,
            Rotation rotation,
            Map<String, Integer> configParams,
            Map<ResourceLocation, ResourceLocation> blockOverrides
    ) {
        this(action, blueprintId, origin, rotation, configParams, blockOverrides, Map.of());
    }

    public enum Action {
        QUERY_STOCK,
        SELECT_BLUEPRINT,
        BUILD_STRUCTURE,
        OPEN_VAULT;

        public static Action byOrdinal(int ord) {
            Action[] all = values();
            return (ord >= 0 && ord < all.length) ? all[ord] : QUERY_STOCK;
        }
    }

    public static final Type<BuilderActionPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(Ae2Toolkit.MOD_ID, "builder_action")
    );

    public static final StreamCodec<RegistryFriendlyByteBuf, BuilderActionPayload> STREAM_CODEC =
            new StreamCodec<>() {
                @Override
                public BuilderActionPayload decode(RegistryFriendlyByteBuf buf) {
                    Action action = Action.byOrdinal(buf.readVarInt());
                    ResourceLocation id = buf.readResourceLocation();
                    BlockPos pos = buf.readBlockPos();
                    Rotation[] rots = Rotation.values();
                    int rOrd = buf.readVarInt();
                    Rotation rot = (rOrd >= 0 && rOrd < rots.length) ? rots[rOrd] : Rotation.NONE;
                    int cfgSize = Math.min(32, Math.max(0, buf.readVarInt()));
                    Map<String, Integer> cfg = new LinkedHashMap<>(cfgSize);
                    for (int i = 0; i < cfgSize; i++) {
                        String k = buf.readUtf(64);
                        int v = buf.readVarInt();
                        cfg.put(k, v);
                    }
                    int ovSize = Math.min(32, Math.max(0, buf.readVarInt()));
                    Map<ResourceLocation, ResourceLocation> overrides = new LinkedHashMap<>(ovSize);
                    for (int i = 0; i < ovSize; i++) {
                        ResourceLocation orig = buf.readResourceLocation();
                        ResourceLocation rep = buf.readResourceLocation();
                        overrides.put(orig, rep);
                    }
                    int posOvSize = Math.min(512, Math.max(0, buf.readVarInt()));
                    Map<BlockPos, ResourceLocation> posOverrides = new LinkedHashMap<>(posOvSize);
                    for (int i = 0; i < posOvSize; i++) {
                        BlockPos bp = buf.readBlockPos();
                        ResourceLocation rep = buf.readResourceLocation();
                        posOverrides.put(bp, rep);
                    }
                    return new BuilderActionPayload(action, id, pos, rot, Map.copyOf(cfg), Map.copyOf(overrides), Map.copyOf(posOverrides));
                }

                @Override
                public void encode(RegistryFriendlyByteBuf buf, BuilderActionPayload v) {
                    buf.writeVarInt(v.action.ordinal());
                    buf.writeResourceLocation(v.blueprintId);
                    buf.writeBlockPos(v.origin);
                    buf.writeVarInt(v.rotation.ordinal());
                    Map<String, Integer> cfg = v.configParams == null ? Map.of() : v.configParams;
                    int count = Math.min(32, cfg.size());
                    buf.writeVarInt(count);
                    int written = 0;
                    for (Map.Entry<String, Integer> e : cfg.entrySet()) {
                        if (written++ >= count) break;
                        String k = e.getKey() == null ? "" : e.getKey();
                        buf.writeUtf(k.length() > 64 ? k.substring(0, 64) : k, 64);
                        buf.writeVarInt(e.getValue() == null ? 0 : e.getValue());
                    }
                    Map<ResourceLocation, ResourceLocation> ov = v.blockOverrides == null ? Map.of() : v.blockOverrides;
                    int ovCount = Math.min(32, ov.size());
                    buf.writeVarInt(ovCount);
                    int ovWritten = 0;
                    for (Map.Entry<ResourceLocation, ResourceLocation> e : ov.entrySet()) {
                        if (ovWritten++ >= ovCount) break;
                        buf.writeResourceLocation(e.getKey());
                        buf.writeResourceLocation(e.getValue());
                    }
                    Map<BlockPos, ResourceLocation> pov = v.posOverrides == null ? Map.of() : v.posOverrides;
                    int povCount = Math.min(512, pov.size());
                    buf.writeVarInt(povCount);
                    int povWritten = 0;
                    for (Map.Entry<BlockPos, ResourceLocation> e : pov.entrySet()) {
                        if (povWritten++ >= povCount) break;
                        buf.writeBlockPos(e.getKey());
                        buf.writeResourceLocation(e.getValue());
                    }
                }
            };

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
