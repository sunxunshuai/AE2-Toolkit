package com.ae2toolkit.module.pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

class PatternSnapshotCodecTest {

    private static final ResourceLocation OVERWORLD = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");
    private static final ResourceLocation NETHER = ResourceLocation.fromNamespaceAndPath("minecraft", "the_nether");

    @Test
    void roundTripsValidInvalidAndReadOnlyPatternEntries() {
        PatternEntrySnapshot validProcessing = new PatternEntrySnapshot(
                new PatternSlotRef(OVERWORLD, new BlockPos(12, 64, -30), Direction.EAST, 5, "Smelter Provider", true, true),
                "minecraft:overworld|12,64,-30|east|5",
                PatternType.PROCESSING,
                true,
                "",
                "",
                "Iron Ingot x2 (2 in / 1 out)",
                List.of(
                        new PatternStackRef("item", "minecraft:raw_iron", "Raw Iron", 2),
                        new PatternStackRef("fluid", "minecraft:lava", "Lava", 250)
                ),
                List.of(new PatternStackRef("item", "minecraft:iron_ingot", "Iron Ingot", 2)),
                "0123456789abcdef0123456789abcdef"
        );

        PatternEntrySnapshot invalidCrafting = new PatternEntrySnapshot(
                new PatternSlotRef(NETHER, new BlockPos(-100, 40, 88), null, 0, "Matrix Pattern", false, true),
                "minecraft:the_nether|-100,40,88|none|0",
                PatternType.CRAFTING,
                false,
                PatternValidator.CODE_RECIPE_NOT_FOUND,
                "removedmod:super_gear",
                "recipe=removedmod:super_gear -> MISSING(removedmod:super_gear)",
                List.of(new PatternStackRef("item", "minecraft:iron_ingot", "Iron Ingot", 4)),
                List.of(),
                "fedcba9876543210fedcba9876543210"
        );

        PatternEntrySnapshot readOnlyFallback = new PatternEntrySnapshot(
                new PatternSlotRef(OVERWORLD, new BlockPos(0, 70, 0), Direction.UP, -1, "Custom Crafter", true, false),
                "minecraft:overworld|0,70,0|up|ro|0|deadbeef",
                PatternType.OTHER,
                true,
                "",
                "",
                "Special Output",
                List.of(new PatternStackRef("item", "minecraft:diamond", "Diamond", 1)),
                List.of(new PatternStackRef("item", "minecraft:emerald", "Emerald", 1)),
                "deadbeefdeadbeefdeadbeefdeadbeef"
        );

        List<PatternEntrySnapshot> all = List.of(validProcessing, invalidCrafting, readOnlyFallback);

        // 单条 FriendlyByteBuf 精确往返
        for (PatternEntrySnapshot original : all) {
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
            try {
                PatternSnapshotCodec.encodeEntry(buf, original);
                PatternEntrySnapshot decoded = PatternSnapshotCodec.decodeEntry(buf);
                assertEquals(0, buf.readableBytes());
                assertEquals(original, decoded);
            } finally {
                buf.release();
            }
        }

        // 通过 PagedSnapshotCodec 多页拆分并重组
        List<PatternEntrySnapshot> many = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            many.add(all.get(i % all.size()));
        }
        List<PagedSnapshotPayload> pages = PagedSnapshotCodec.encodeAllPages(
                42,
                PatternSnapshotCodec.CHANNEL_PATTERN_ENTRIES,
                3,
                many,
                5,
                512,
                PatternSnapshotCodec::encodeEntry
        );
        assertTrue(pages.size() >= 3);

        List<PatternEntrySnapshot> reassembled = new ArrayList<>();
        for (int i = 0; i < pages.size(); i++) {
            PagedSnapshotPayload page = pages.get(i);
            assertEquals(42, page.requestId());
            assertEquals(PatternSnapshotCodec.CHANNEL_PATTERN_ENTRIES, page.channel());
            assertEquals(3, page.gridId());
            assertEquals(i, page.page());
            assertEquals(pages.size(), page.totalPages());
            assertEquals(many.size(), page.totalItems());
            assertTrue(page.data().length <= 512);
            reassembled.addAll(PagedSnapshotCodec.decodePage(page, PatternSnapshotCodec::decodeEntry));
        }
        assertEquals(many, reassembled);
    }

    @Test
    void roundTripsDependencyQueryResultThroughPagedSnapshotCodec() {
        PatternSlotRef patSlot = new PatternSlotRef(
                OVERWORLD, new BlockPos(4, 65, -8), Direction.SOUTH, 3, "Assembler #1", true, true
        );
        PatternSlotRef blockSlot = new PatternSlotRef(
                NETHER, new BlockPos(16, 70, 22), null, 7, "Blast Provider", true, true
        );

        DependencyQueryResult original = new DependencyQueryResult(
                "item:minecraft:iron_ingot",
                3,
                120,
                117,
                3,
                List.of(
                        new DependencyTreeNode(0, -1, DependencyTreeNode.NodeKind.ITEM, "item:minecraft:iron_ingot", "Iron Ingot", 0L, null, false, 640L, false),
                        new DependencyTreeNode(1, 0, DependencyTreeNode.NodeKind.PATTERN, patSlot.slotKey(), "Iron Gear", 4L, patSlot, false, 0L, false),
                        new DependencyTreeNode(1, 1, DependencyTreeNode.NodeKind.ITEM, "item:test:iron_gear", "Iron Gear", 1L, null, true, 0L, false)
                ),
                List.of(
                        new DependencyTreeNode(0, -1, DependencyTreeNode.NodeKind.ITEM, "item:minecraft:iron_ingot", "Iron Ingot", 0L, null, false, 640L, false),
                        new DependencyTreeNode(1, 0, DependencyTreeNode.NodeKind.PATTERN, blockSlot.slotKey(), "Iron Ingot", 1L, blockSlot, false, 0L, false),
                        new DependencyTreeNode(1, 1, DependencyTreeNode.NodeKind.ITEM, "item:minecraft:raw_iron", "Raw Iron", 1L, null, false, 0L, true)
                ),
                List.of(
                        new MissingProducerEntry(
                                "item:minecraft:raw_iron",
                                "Raw Iron",
                                0L,
                                List.of(blockSlot.slotKey()),
                                List.of(blockSlot)
                        )
                ),
                List.of(
                        List.of("item:test:a", "item:test:b", "item:test:a"),
                        List.of("item:test:x", "item:test:y", "item:test:z", "item:test:x")
                )
        );

        List<PagedSnapshotPayload> pages = PagedSnapshotCodec.encodeAllPages(
                88,
                PatternSnapshotCodec.CHANNEL_PATTERN_DEPENDENCY,
                9,
                List.of(original),
                1,
                PagedSnapshotPayload.SAFE_DATA_BYTES,
                PatternSnapshotCodec::encodeDependencyResult
        );
        assertEquals(1, pages.size());
        PagedSnapshotPayload payload = pages.get(0);
        assertEquals(PatternSnapshotCodec.CHANNEL_PATTERN_DEPENDENCY, payload.channel());
        assertEquals(9, payload.gridId());

        List<DependencyQueryResult> decodedList = PagedSnapshotCodec.decodePage(
                payload,
                PatternSnapshotCodec::decodeDependencyResult
        );
        assertEquals(1, decodedList.size());
        DependencyQueryResult decoded = decodedList.get(0);
        assertEquals(original, decoded);

        assertNull(decoded.upstreamNodes().get(0).slotRef());
        assertNotNull(decoded.upstreamNodes().get(1).slotRef());
        assertTrue(decoded.upstreamNodes().get(2).cycle());
        assertTrue(decoded.downstreamNodes().get(2).missingProducer());
        assertNull(decoded.missingProducers().get(0).affectedSlots().get(0).side());
        assertEquals(2, decoded.cycles().size());
    }

    @Test
    void safelyTruncatesOverlongStringsWithoutEncoderException() {
        String huge = "x".repeat(600);
        PatternEntrySnapshot oversized = new PatternEntrySnapshot(
                new PatternSlotRef(OVERWORLD, new BlockPos(1, 2, 3), Direction.WEST, 0, huge, true, true),
                huge,
                PatternType.SMITHING,
                false,
                huge,
                huge,
                huge,
                List.of(new PatternStackRef("item", huge, huge, 1)),
                List.of(),
                huge
        );

        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            PatternSnapshotCodec.encodeEntry(buf, oversized);
            PatternEntrySnapshot decoded = PatternSnapshotCodec.decodeEntry(buf);
            assertEquals(0, buf.readableBytes());
            assertFalse(decoded.valid());
            assertTrue(decoded.invalidDetail().length() <= 256);
            assertTrue(decoded.rawSummary().length() <= 256);
            assertTrue(decoded.slot().providerLabel().length() <= 128);
        } finally {
            buf.release();
        }
    }
}
