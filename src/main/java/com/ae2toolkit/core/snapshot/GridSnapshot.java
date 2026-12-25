package com.ae2toolkit.core.snapshot;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;

/**
 * 单个网络的完整体检快照（概要头 + 排行节点列表）。
 */
public record GridSnapshot(
        GridSnapshotHeader header,
        List<NodeSnapshot> nodes
) {
    public GridSnapshot {
        nodes = List.copyOf(nodes);
    }

    public static final StreamCodec<FriendlyByteBuf, GridSnapshot> STREAM_CODEC = new StreamCodec<>() {
        @Override
        public GridSnapshot decode(FriendlyByteBuf buf) {
            GridSnapshotHeader header = GridSnapshotHeader.decode(buf);
            int size = buf.readVarInt();
            List<NodeSnapshot> list = new ArrayList<>(size);
            for (int i = 0; i < size; i++) {
                list.add(NodeSnapshot.decode(buf));
            }
            return new GridSnapshot(header, list);
        }

        @Override
        public void encode(FriendlyByteBuf buf, GridSnapshot value) {
            GridSnapshotHeader.encode(buf, value.header);
            buf.writeVarInt(value.nodes.size());
            for (NodeSnapshot node : value.nodes) {
                NodeSnapshot.encode(buf, node);
            }
        }
    };
}
