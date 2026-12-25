package com.ae2toolkit.module.craft;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ae2toolkit.network.PagedSnapshotCodec;
import com.ae2toolkit.network.PagedSnapshotPayload;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

class CraftSnapshotCodecTest {

    private static final ResourceLocation OVERWORLD = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");
    private static final ResourceLocation NETHER = ResourceLocation.fromNamespaceAndPath("minecraft", "the_nether");

    @Test
    void roundTripsBusyStuckCpuWithMultipleFindingsAndTargets() {
        Map<String, String> targetFullEvidence = new LinkedHashMap<>();
        targetFullEvidence.put("provider", "Furnace Provider");
        targetFullEvidence.put("target", "minecraft:furnace");
        targetFullEvidence.put("pattern", "Iron Ingot");

        LocateTarget linkedTarget = new LocateTarget(
                OVERWORLD,
                new BlockPos(10, 64, -20),
                Direction.NORTH,
                "Furnace Provider",
                LocateTarget.COLOR_PROVIDER,
                new BlockPos(10, 64, -21),
                "Blast Furnace"
        );
        LocateTarget singleTarget = new LocateTarget(
                NETHER,
                new BlockPos(-100, 72, 42),
                null,
                "Remote Provider",
                LocateTarget.COLOR_DANGER
        );

        Finding f1 = new Finding(
                StuckReason.TARGET_FULL,
                Severity.HIGH,
                targetFullEvidence,
                StuckReason.TARGET_FULL.getSuggestionKey(),
                List.of(linkedTarget, singleTarget)
        );

        Map<String, String> unknownEvidence = new LinkedHashMap<>();
        unknownEvidence.put("raw", "cpu=Main CPU, prog=12/64, stuck=95s");
        Finding f2 = new Finding(
                StuckReason.UNKNOWN,
                Severity.INFO,
                unknownEvidence,
                "ae2toolkit.craft.reason.unknown.suggestion",
                List.of()
        );

        CraftCpuSnapshot original = new CraftCpuSnapshot(
                "pos:minecraft:overworld@10,64,-20",
                "Main CPU",
                65_536L,
                8,
                true,
                true,
                95,
                ResourceLocation.fromNamespaceAndPath("minecraft", "iron_ingot"),
                "item.minecraft.iron_ingot",
                "Custom Iron",
                64L,
                12L,
                180L,
                false,
                List.of(f1, f2)
        );

        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            CraftSnapshotCodec.encode(buf, original);
            CraftCpuSnapshot decoded = CraftSnapshotCodec.decode(buf);
            assertEquals(0, buf.readableBytes());
            assertEquals(original, decoded);

            assertEquals(2, decoded.findings().size());
            Finding df1 = decoded.findings().get(0);
            assertEquals(StuckReason.TARGET_FULL, df1.reason());
            assertEquals(Severity.HIGH, df1.severity());
            assertEquals(List.of("provider", "target", "pattern"), new ArrayList<>(df1.evidence().keySet()));
            assertEquals("Furnace Provider", df1.evidence().get("provider"));

            assertEquals(2, df1.targets().size());
            LocateTarget dt0 = df1.targets().get(0);
            assertEquals(Direction.NORTH, dt0.side());
            assertEquals(new BlockPos(10, 64, -21), dt0.linkToPos());
            assertEquals("Blast Furnace", dt0.linkToLabel());

            LocateTarget dt1 = df1.targets().get(1);
            assertNull(dt1.side());
            assertNull(dt1.linkToPos());
            assertEquals("", dt1.linkToLabel());
        } finally {
            buf.release();
        }
    }

    @Test
    void roundTripsIdleDegradedCpuWithNoFindings() {
        CraftCpuSnapshot idle = new CraftCpuSnapshot(
                "cpu:123456",
                "CPU #2",
                16_384L,
                2,
                false,
                false,
                0,
                ResourceLocation.fromNamespaceAndPath("minecraft", "air"),
                "",
                "",
                0L,
                0L,
                0L,
                true,
                List.of()
        );

        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            CraftSnapshotCodec.encode(buf, idle);
            CraftCpuSnapshot decoded = CraftSnapshotCodec.decode(buf);
            assertEquals(idle, decoded);
            assertFalse(decoded.busy());
            assertFalse(decoded.stuck());
            assertTrue(decoded.degraded());
            assertTrue(decoded.findings().isEmpty());
        } finally {
            buf.release();
        }
    }

    @Test
    void integratesWithPagedSnapshotCodecAcrossMultiplePages() {
        List<CraftCpuSnapshot> input = new ArrayList<>();
        for (int i = 0; i < 15; i++) {
            boolean stuck = i < 5;
            List<Finding> findings = stuck
                    ? List.of(new Finding(
                            StuckReason.BLOCKING_LOCKED,
                            Severity.HIGH,
                            Map.of("provider", "Provider #" + i, "lock", "LOCK_UNTIL_RESULT"),
                            StuckReason.BLOCKING_LOCKED.getSuggestionKey(),
                            List.of(new LocateTarget(
                                    OVERWORLD,
                                    new BlockPos(i * 2, 70, i * 3),
                                    Direction.EAST,
                                    "Provider #" + i,
                                    LocateTarget.COLOR_PROVIDER,
                                    new BlockPos(i * 2 + 1, 70, i * 3),
                                    "Machine #" + i
                            ))
                    ))
                    : List.of();
            input.add(new CraftCpuSnapshot(
                    "pos:minecraft:overworld@" + (i * 4) + ",64,0",
                    "CPU #" + (i + 1),
                    65_536L * (i + 1),
                    4,
                    i < 10,
                    stuck,
                    stuck ? 120 - i * 10 : 0,
                    ResourceLocation.fromNamespaceAndPath("minecraft", "diamond"),
                    "item.minecraft.diamond",
                    "",
                    100L,
                    i * 5L,
                    200L,
                    false,
                    findings
            ));
        }

        // 用较小的页字节限制强制触发多页拆分
        List<PagedSnapshotPayload> pages = PagedSnapshotCodec.encodeAllPages(
                99,
                CraftSnapshotCodec.CHANNEL_CRAFT_CPUS,
                7,
                input,
                10,
                512,
                CraftSnapshotCodec::encode
        );

        assertTrue(pages.size() >= 3);
        List<CraftCpuSnapshot> decoded = new ArrayList<>();
        for (int i = 0; i < pages.size(); i++) {
            PagedSnapshotPayload page = pages.get(i);
            assertEquals(99, page.requestId());
            assertEquals(CraftSnapshotCodec.CHANNEL_CRAFT_CPUS, page.channel());
            assertEquals(7, page.gridId());
            assertEquals(i, page.page());
            assertEquals(pages.size(), page.totalPages());
            assertEquals(input.size(), page.totalItems());
            assertTrue(page.data().length <= 512);
            decoded.addAll(PagedSnapshotCodec.decodePage(page, CraftSnapshotCodec::decode));
        }
        assertEquals(input, decoded);
    }

    @Test
    void handlesEmptyCpuListInPagedSnapshotCodec() {
        List<PagedSnapshotPayload> pages = PagedSnapshotCodec.encodeAllPages(
                5,
                CraftSnapshotCodec.CHANNEL_CRAFT_CPUS,
                3,
                List.of(),
                200,
                PagedSnapshotPayload.SAFE_DATA_BYTES,
                CraftSnapshotCodec::encode
        );
        assertEquals(1, pages.size());
        assertEquals(0, pages.get(0).totalItems());
        assertTrue(PagedSnapshotCodec.decodePage(pages.get(0), CraftSnapshotCodec::decode).isEmpty());
    }
}
