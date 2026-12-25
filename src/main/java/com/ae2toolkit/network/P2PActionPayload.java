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
 * C2S：P2P 面板操作载荷（预览频段连线 / 定位单个端点 / 重命名频段输入端 / 重命名单个端点）。
 * 服务端处理前必须重新校验权限（查看用 canView，重命名用 canModify + 距离限制）、gridId 与名称长度。
 */
public record P2PActionPayload(
        int gridId,
        Action action,
        short frequency,
        ResourceLocation dimension,
        BlockPos pos,
        @Nullable Direction side,
        String newName
) implements CustomPacketPayload {

    public static final int MAX_NAME_LENGTH = 32;
    private static final ResourceLocation OVERWORLD = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");

    public enum Action {
        PREVIEW_LINKS,
        LOCATE_ENDPOINT,
        RENAME_FREQUENCY,
        RENAME_ENDPOINT;

        public static Action byOrdinal(int idx) {
            Action[] values = values();
            return (idx >= 0 && idx < values.length) ? values[idx] : PREVIEW_LINKS;
        }
    }

    public P2PActionPayload {
        dimension = dimension == null ? OVERWORLD : dimension;
        pos = pos == null ? BlockPos.ZERO : pos.immutable();
        newName = newName == null ? "" : newName;
    }

    public static final Type<P2PActionPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(Ae2Toolkit.MOD_ID, "p2p_action")
    );

    public static final StreamCodec<RegistryFriendlyByteBuf, P2PActionPayload> STREAM_CODEC =
            new StreamCodec<>() {
                @Override
                public P2PActionPayload decode(RegistryFriendlyByteBuf buf) {
                    int gridId = buf.readVarInt();
                    Action action = Action.byOrdinal(buf.readVarInt());
                    short freq = buf.readShort();
                    ResourceLocation dim = buf.readResourceLocation();
                    BlockPos pos = buf.readBlockPos();
                    byte sideOrd = buf.readByte();
                    Direction[] dirs = Direction.values();
                    Direction side = (sideOrd >= 0 && sideOrd < dirs.length) ? dirs[sideOrd] : null;
                    String newName = buf.readUtf(64);
                    return new P2PActionPayload(gridId, action, freq, dim, pos, side, newName);
                }

                @Override
                public void encode(RegistryFriendlyByteBuf buf, P2PActionPayload value) {
                    buf.writeVarInt(value.gridId);
                    buf.writeVarInt(value.action.ordinal());
                    buf.writeShort(value.frequency);
                    buf.writeResourceLocation(value.dimension);
                    buf.writeBlockPos(value.pos);
                    buf.writeByte(value.side == null ? -1 : value.side.ordinal());
                    String nm = value.newName == null ? "" : (value.newName.length() > 64 ? value.newName.substring(0, 64) : value.newName);
                    buf.writeUtf(nm, 64);
                }
            };

    public static P2PActionPayload previewLinks(int gridId, short frequency) {
        return new P2PActionPayload(gridId, Action.PREVIEW_LINKS, frequency, OVERWORLD, BlockPos.ZERO, null, "");
    }

    public static P2PActionPayload locateEndpoint(int gridId, short frequency, ResourceLocation dim, BlockPos pos, @Nullable Direction side) {
        return new P2PActionPayload(gridId, Action.LOCATE_ENDPOINT, frequency, dim, pos, side, "");
    }

    public static P2PActionPayload renameFrequency(int gridId, short frequency, String newName) {
        return new P2PActionPayload(gridId, Action.RENAME_FREQUENCY, frequency, OVERWORLD, BlockPos.ZERO, null, newName);
    }

    public static P2PActionPayload renameEndpoint(int gridId, short frequency, ResourceLocation dim, BlockPos pos, @Nullable Direction side, String newName) {
        return new P2PActionPayload(gridId, Action.RENAME_ENDPOINT, frequency, dim, pos, side, newName);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
