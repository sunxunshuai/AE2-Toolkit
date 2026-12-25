package com.ae2toolkit.core.snapshot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ae2toolkit.module.health.MetricSource;
import com.ae2toolkit.network.PagedSnapshotCodec;
import com.ae2toolkit.network.PagedSnapshotPayload;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

class NodeSnapshotCodecTest {

    @Test
    void nodeSnapshotAndHeaderRoundTrip() {
        NodeSnapshot original = new NodeSnapshot(
                ResourceLocation.fromNamespaceAndPath("ae2", "storage_bus"),
                "item.ae2.storage_bus",
                ResourceLocation.fromNamespaceAndPath("minecraft", "overworld"),
                new BlockPos(123, 64, -456),
                null,
                "Vault Bus",
                true,
                false,
                125.5,
                640.25,
                4.0,
                6.0,
                32.5,
                1.0,
                MetricSource.AE2_TICK_MONITOR,
                MetricSource.L2_MIXIN_TIMER
        );

        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            NodeSnapshot.STREAM_CODEC.encode(buf, original);
            NodeSnapshot decoded = NodeSnapshot.STREAM_CODEC.decode(buf);
            assertEquals(original, decoded);
            assertNull(decoded.side());
        } finally {
            buf.release();
        }
    }

    @Test
    void largeNodeListPaginatesUnder512KbLimit() {
        List<NodeSnapshot> nodes = new ArrayList<>();
        for (int i = 0; i < 450; i++) {
            nodes.add(new NodeSnapshot(
                    ResourceLocation.fromNamespaceAndPath("ae2", "import_bus"),
                    "item.ae2.import_bus",
                    ResourceLocation.fromNamespaceAndPath("minecraft", "overworld"),
                    new BlockPos(i, 70, i),
                    Direction.UP,
                    "Bus-" + i,
                    true,
                    true,
                    12.3,
                    45.6,
                    2.0,
                    0.0,
                    3.0,
                    1.0,
                    MetricSource.L2_MIXIN_TIMER,
                    MetricSource.L2_MIXIN_TIMER
            ));
        }

        List<PagedSnapshotPayload> pages = PagedSnapshotCodec.encodeAllPages(
                99,
                GridSummaryCodec.CHANNEL_HEALTH_NODES,
                3,
                nodes,
                200,
                PagedSnapshotPayload.SAFE_DATA_BYTES,
                NodeSnapshot::encode
        );

        assertEquals(3, pages.size());
        List<NodeSnapshot> reassembled = new ArrayList<>();
        for (PagedSnapshotPayload page : pages) {
            assertTrue(page.data().length <= PagedSnapshotPayload.MAX_PAYLOAD_BYTES);
            reassembled.addAll(PagedSnapshotCodec.decodePage(page, NodeSnapshot::decode));
        }
        assertEquals(nodes, reassembled);
    }
}
