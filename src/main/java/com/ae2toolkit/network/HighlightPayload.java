package com.ae2toolkit.network;

import com.ae2toolkit.Ae2Toolkit;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/**
 * S2C：通用世界高亮、BFS 路径与端点连线载荷（T08 定位、T12 卡单、T14 P2P 共用）。
 */
public record HighlightPayload(
        Action action,
        List<Target> targets,
        ResourceLocation pathDimension,
        List<BlockPos> path,
        int pathColorArgb,
        boolean pathTruncated,
        List<Link> links,
        int durationSeconds
) implements CustomPacketPayload {

    public static final int DEFAULT_DURATION_SECONDS = 30;
    public static final int MAX_TARGETS = 64;
    public static final int MAX_PATH_POINTS = 512;
    public static final int MAX_LINKS = 64;
    public static final int MAX_LINK_ENDPOINTS = 128;

    private static final ResourceLocation OVERWORLD = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");

    public enum Action {
        SET,
        ADD,
        CLEAR;

        public static Action byOrdinal(int idx) {
            Action[] values = values();
            return (idx >= 0 && idx < values.length) ? values[idx] : SET;
        }
    }

    public record Target(
            ResourceLocation dimension,
            BlockPos pos,
            @Nullable Direction side,
            int colorArgb,
            String label
    ) {
    }

    public record Link(
            ResourceLocation dimension,
            BlockPos from,
            List<BlockPos> to,
            int colorArgb,
            boolean dashedForUnloaded
    ) {
        public Link {
            to = List.copyOf(to);
        }
    }

    public HighlightPayload {
        targets = List.copyOf(targets);
        pathDimension = pathDimension == null ? OVERWORLD : pathDimension;
        path = List.copyOf(path);
        links = List.copyOf(links);
        durationSeconds = Math.max(1, Math.min(300, durationSeconds));
    }

    public static final Type<HighlightPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(Ae2Toolkit.MOD_ID, "highlight")
    );

    public static final StreamCodec<RegistryFriendlyByteBuf, HighlightPayload> STREAM_CODEC =
            new StreamCodec<>() {
                @Override
                public HighlightPayload decode(RegistryFriendlyByteBuf buf) {
                    Action action = Action.byOrdinal(buf.readVarInt());
                    int targetCount = Math.min(MAX_TARGETS, Math.max(0, buf.readVarInt()));
                    List<Target> targets = new ArrayList<>(targetCount);
                    Direction[] dirs = Direction.values();
                    for (int i = 0; i < targetCount; i++) {
                        ResourceLocation dim = buf.readResourceLocation();
                        BlockPos pos = buf.readBlockPos();
                        byte sideOrd = buf.readByte();
                        Direction side = (sideOrd >= 0 && sideOrd < dirs.length) ? dirs[sideOrd] : null;
                        int color = buf.readInt();
                        String label = buf.readUtf(128);
                        targets.add(new Target(dim, pos, side, color, label));
                    }

                    ResourceLocation pathDim = buf.readResourceLocation();
                    int pathCount = Math.min(MAX_PATH_POINTS, Math.max(0, buf.readVarInt()));
                    List<BlockPos> path = new ArrayList<>(pathCount);
                    for (int i = 0; i < pathCount; i++) {
                        path.add(buf.readBlockPos());
                    }
                    int pathColor = buf.readInt();
                    boolean pathTruncated = buf.readBoolean();

                    int linkCount = Math.min(MAX_LINKS, Math.max(0, buf.readVarInt()));
                    List<Link> links = new ArrayList<>(linkCount);
                    for (int i = 0; i < linkCount; i++) {
                        ResourceLocation linkDim = buf.readResourceLocation();
                        BlockPos from = buf.readBlockPos();
                        int toCount = Math.min(MAX_LINK_ENDPOINTS, Math.max(0, buf.readVarInt()));
                        List<BlockPos> toList = new ArrayList<>(toCount);
                        for (int j = 0; j < toCount; j++) {
                            toList.add(buf.readBlockPos());
                        }
                        int linkColor = buf.readInt();
                        boolean dashed = buf.readBoolean();
                        links.add(new Link(linkDim, from, toList, linkColor, dashed));
                    }
                    int duration = buf.readVarInt();
                    return new HighlightPayload(action, targets, pathDim, path, pathColor, pathTruncated, links, duration);
                }

                @Override
                public void encode(RegistryFriendlyByteBuf buf, HighlightPayload value) {
                    buf.writeVarInt(value.action.ordinal());
                    int tCount = Math.min(MAX_TARGETS, value.targets.size());
                    buf.writeVarInt(tCount);
                    for (int i = 0; i < tCount; i++) {
                        Target t = value.targets.get(i);
                        buf.writeResourceLocation(t.dimension());
                        buf.writeBlockPos(t.pos());
                        buf.writeByte(t.side() == null ? -1 : t.side().ordinal());
                        buf.writeInt(t.colorArgb());
                        String lbl = t.label() == null ? "" : (t.label().length() > 128 ? t.label().substring(0, 128) : t.label());
                        buf.writeUtf(lbl, 128);
                    }

                    buf.writeResourceLocation(value.pathDimension);
                    int pCount = Math.min(MAX_PATH_POINTS, value.path.size());
                    buf.writeVarInt(pCount);
                    for (int i = 0; i < pCount; i++) {
                        buf.writeBlockPos(value.path.get(i));
                    }
                    buf.writeInt(value.pathColorArgb);
                    buf.writeBoolean(value.pathTruncated);

                    int lCount = Math.min(MAX_LINKS, value.links.size());
                    buf.writeVarInt(lCount);
                    for (int i = 0; i < lCount; i++) {
                        Link l = value.links.get(i);
                        buf.writeResourceLocation(l.dimension());
                        buf.writeBlockPos(l.from());
                        int toCount = Math.min(MAX_LINK_ENDPOINTS, l.to().size());
                        buf.writeVarInt(toCount);
                        for (int j = 0; j < toCount; j++) {
                            buf.writeBlockPos(l.to().get(j));
                        }
                        buf.writeInt(l.colorArgb());
                        buf.writeBoolean(l.dashedForUnloaded());
                    }
                    buf.writeVarInt(value.durationSeconds);
                }
            };

    public static HighlightPayload singleTargetWithPath(
            Target target,
            ResourceLocation pathDim,
            List<BlockPos> path,
            int pathColorArgb,
            boolean pathTruncated
    ) {
        return new HighlightPayload(
                Action.SET,
                List.of(target),
                pathDim,
                path,
                pathColorArgb,
                pathTruncated,
                List.of(),
                DEFAULT_DURATION_SECONDS
        );
    }

    public static HighlightPayload clearAll() {
        return new HighlightPayload(Action.CLEAR, List.of(), OVERWORLD, List.of(), 0, false, List.of(), 1);
    }

    public static HighlightPayload clear() {
        return clearAll();
    }

    public static HighlightPayload setTargets(List<Target> targets, int durationSeconds) {
        return new HighlightPayload(Action.SET, targets, OVERWORLD, List.of(), 0, false, List.of(), durationSeconds);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
