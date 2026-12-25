package com.ae2toolkit.core.snapshot;

import com.ae2toolkit.core.grid.GridSummary;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/**
 * GridSummary 的网络编解码工具（用于 GRID_LIST 分页通道）。
 */
public final class GridSummaryCodec {
    public static final String CHANNEL_GRID_LIST = "grid_list";
    public static final String CHANNEL_HEALTH_HEADER = "health_header";
    public static final String CHANNEL_HEALTH_NODES = "health_nodes";
    public static final String CHANNEL_HEALTH_GROUP_MEMBERS = "health_group_members";

    private GridSummaryCodec() {
    }

    public static void encode(FriendlyByteBuf buf, GridSummary s) {
        buf.writeVarInt(s.gridId());
        buf.writeVarInt(s.nodeCount());
        buf.writeVarInt(s.activeNodeCount());
        buf.writeBoolean(s.hasController());
        buf.writeBoolean(s.primaryDimension() != null);
        if (s.primaryDimension() != null) {
            buf.writeResourceLocation(s.primaryDimension());
        }
        buf.writeBoolean(s.anchorPos() != null);
        if (s.anchorPos() != null) {
            buf.writeBlockPos(s.anchorPos());
        }
        buf.writeVarInt(s.dimensions().size());
        for (ResourceLocation dim : s.dimensions()) {
            buf.writeResourceLocation(dim);
        }
        buf.writeVarInt(s.ownerUuids().size());
        for (UUID uuid : s.ownerUuids()) {
            buf.writeUUID(uuid);
        }
        buf.writeVarInt(s.ownerNames().size());
        for (String name : s.ownerNames()) {
            String safe = name == null ? "" : (name.length() > 64 ? name.substring(0, 64) : name);
            buf.writeUtf(safe, 64);
        }
        buf.writeDouble(s.totalIdlePower());
    }

    public static GridSummary decode(FriendlyByteBuf buf) {
        int gridId = buf.readVarInt();
        int nodeCount = buf.readVarInt();
        int activeNodeCount = buf.readVarInt();
        boolean hasController = buf.readBoolean();
        ResourceLocation primaryDim = buf.readBoolean() ? buf.readResourceLocation() : null;
        BlockPos anchorPos = buf.readBoolean() ? buf.readBlockPos() : null;

        int dimCount = buf.readVarInt();
        Set<ResourceLocation> dims = new LinkedHashSet<>(dimCount);
        for (int i = 0; i < dimCount; i++) {
            dims.add(buf.readResourceLocation());
        }

        int uuidCount = buf.readVarInt();
        List<UUID> uuids = new ArrayList<>(uuidCount);
        for (int i = 0; i < uuidCount; i++) {
            uuids.add(buf.readUUID());
        }

        int nameCount = buf.readVarInt();
        List<String> names = new ArrayList<>(nameCount);
        for (int i = 0; i < nameCount; i++) {
            names.add(buf.readUtf(64));
        }

        double idlePower = buf.readDouble();
        return new GridSummary(
                gridId, nodeCount, activeNodeCount, hasController,
                primaryDim, anchorPos, dims, uuids, names, idlePower
        );
    }
}
