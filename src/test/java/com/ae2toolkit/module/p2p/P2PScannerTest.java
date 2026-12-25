package com.ae2toolkit.module.p2p;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ae2toolkit.network.PagedSnapshotCodec;
import com.ae2toolkit.network.PagedSnapshotPayload;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

class P2PScannerTest {

    private static final ResourceLocation OVERWORLD = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");
    private static final ResourceLocation NETHER = ResourceLocation.fromNamespaceAndPath("minecraft", "the_nether");
    private static final ResourceLocation ME_ICON = ResourceLocation.fromNamespaceAndPath("ae2", "me_p2p_tunnel");
    private static final ResourceLocation ITEM_ICON = ResourceLocation.fromNamespaceAndPath("ae2", "item_p2p_tunnel");
    private static final ResourceLocation FE_ICON = ResourceLocation.fromNamespaceAndPath("ae2", "fe_p2p_tunnel");

    @Test
    void groupsNormalOneInputMultiOutputFormatsHexAndResolvesDisplayName() {
        short freq = (short) 0xA3F1;
        P2PEndpointSnapshot input = new P2PEndpointSnapshot(
                OVERWORLD, new BlockPos(10, 64, 20), Direction.NORTH, false, "Main Backbone", true, true, false
        );
        P2PEndpointSnapshot outB = new P2PEndpointSnapshot(
                OVERWORLD, new BlockPos(50, 64, 10), Direction.EAST, true, "Branch B", true, true, false
        );
        P2PEndpointSnapshot outA = new P2PEndpointSnapshot(
                OVERWORLD, new BlockPos(20, 64, 5), Direction.SOUTH, true, "Branch A", true, true, false
        );

        // 输出端输入顺序故意打乱，验证按维度/坐标/面排序
        List<P2PGroupSnapshot> groups = P2PScanner.groupTunnels(List.of(
                new P2PScanner.RawTunnel(freq, P2PType.ME, ME_ICON, outB),
                new P2PScanner.RawTunnel(freq, P2PType.ME, ME_ICON, input),
                new P2PScanner.RawTunnel(freq, P2PType.ME, ME_ICON, outA)
        ));

        assertEquals(1, groups.size());
        P2PGroupSnapshot group = groups.get(0);
        assertEquals(freq, group.frequency());
        assertEquals("A3F1", group.frequencyHex());
        assertEquals(P2PType.ME, group.p2pType());
        assertEquals("Main Backbone", group.displayName());
        assertEquals(input, group.input());
        assertEquals(List.of(outA, outB), group.outputs());
        assertTrue(group.issues().isEmpty());
        assertFalse(group.hasProblems());

        // 当输入端无名称时，回退取排序后首个非空输出端名称
        short fallbackFreq = (short) 0x0042;
        P2PEndpointSnapshot unnamedIn = new P2PEndpointSnapshot(
                OVERWORLD, new BlockPos(0, 64, 0), Direction.UP, false, "", true, true, false
        );
        P2PEndpointSnapshot namedOut = new P2PEndpointSnapshot(
                OVERWORLD, new BlockPos(5, 64, 0), Direction.DOWN, true, "Fallback Output", true, true, false
        );
        List<P2PGroupSnapshot> fallbackGroups = P2PScanner.groupTunnels(List.of(
                new P2PScanner.RawTunnel(fallbackFreq, P2PType.ITEM, ITEM_ICON, unnamedIn),
                new P2PScanner.RawTunnel(fallbackFreq, P2PType.ITEM, ITEM_ICON, namedOut)
        ));
        assertEquals(1, fallbackGroups.size());
        assertEquals("0042", fallbackGroups.get(0).frequencyHex());
        assertEquals("Fallback Output", fallbackGroups.get(0).displayName());

        // 未调谐（freq == 0）按类型分开，不互相混并
        P2PEndpointSnapshot unattunedMe = new P2PEndpointSnapshot(
                OVERWORLD, new BlockPos(1, 64, 1), Direction.NORTH, false, "", true, true, false
        );
        P2PEndpointSnapshot unattunedItem = new P2PEndpointSnapshot(
                OVERWORLD, new BlockPos(2, 64, 1), Direction.NORTH, false, "", true, true, false
        );
        List<P2PGroupSnapshot> unattunedGroups = P2PScanner.groupTunnels(List.of(
                new P2PScanner.RawTunnel((short) 0, P2PType.ITEM, ITEM_ICON, unattunedItem),
                new P2PScanner.RawTunnel((short) 0, P2PType.ME, ME_ICON, unattunedMe)
        ));
        assertEquals(2, unattunedGroups.size());
        assertEquals(P2PType.ME, unattunedGroups.get(0).p2pType());
        assertEquals(P2PType.ITEM, unattunedGroups.get(1).p2pType());
        assertEquals("0000", unattunedGroups.get(0).frequencyHex());
    }

    @Test
    void detectsAllSixIssuesAndSortsProblemsBeforeHealthyGroups() {
        List<P2PScanner.RawTunnel> raw = new ArrayList<>();

        // 1. NO_INPUT（只有输出端）
        raw.add(new P2PScanner.RawTunnel(
                (short) 0x1001, P2PType.ITEM, ITEM_ICON,
                new P2PEndpointSnapshot(OVERWORLD, new BlockPos(1, 64, 0), Direction.NORTH, true, "Orphan", true, true, false)
        ));

        // 2. NO_OUTPUT（只有输入端）
        raw.add(new P2PScanner.RawTunnel(
                (short) 0x1002, P2PType.FE, FE_ICON,
                new P2PEndpointSnapshot(OVERWORLD, new BlockPos(2, 64, 0), Direction.SOUTH, false, "Lonely FE", true, true, false)
        ));

        // 3. INPUT_UNLOADED + OUTPUT_UNLOADED + ME_P2P_NO_CHANNEL + CROSS_DIMENSION
        raw.add(new P2PScanner.RawTunnel(
                (short) 0xF003, P2PType.ME, ME_ICON,
                new P2PEndpointSnapshot(OVERWORLD, new BlockPos(3, 64, 0), Direction.EAST, false, "Broken ME", false, false, true)
        ));
        raw.add(new P2PScanner.RawTunnel(
                (short) 0xF003, P2PType.ME, ME_ICON,
                new P2PEndpointSnapshot(NETHER, new BlockPos(30, 70, 0), Direction.WEST, true, "", false, false, false)
        ));

        // 4. 仅 CROSS_DIMENSION（不算 hasProblems，应排在问题组之后）且非 ME 缺频道不触发 ME_P2P_NO_CHANNEL
        raw.add(new P2PScanner.RawTunnel(
                (short) 0x0004, P2PType.ITEM, ITEM_ICON,
                new P2PEndpointSnapshot(OVERWORLD, new BlockPos(4, 64, 0), Direction.UP, false, "CrossDim OK", true, true, true)
        ));
        raw.add(new P2PScanner.RawTunnel(
                (short) 0x0004, P2PType.ITEM, ITEM_ICON,
                new P2PEndpointSnapshot(NETHER, new BlockPos(40, 64, 0), Direction.DOWN, true, "", true, true, false)
        ));

        // 5. 健康 ME 组（应排在问题组之后、且按 P2PType.ordinal() 排在健康 ITEM 组之前）
        raw.add(new P2PScanner.RawTunnel(
                (short) 0x0010, P2PType.ME, ME_ICON,
                new P2PEndpointSnapshot(OVERWORLD, new BlockPos(5, 64, 0), Direction.NORTH, false, "Healthy ME", true, true, false)
        ));
        raw.add(new P2PScanner.RawTunnel(
                (short) 0x0010, P2PType.ME, ME_ICON,
                new P2PEndpointSnapshot(OVERWORLD, new BlockPos(6, 64, 0), Direction.SOUTH, true, "", true, true, false)
        ));

        List<P2PGroupSnapshot> groups = P2PScanner.groupTunnels(raw);
        assertEquals(5, groups.size());

        // 前 3 个均含问题，按 P2PType.ordinal() 排序：ME (0xF003) -> ITEM (0x1001) -> FE (0x1002)
        P2PGroupSnapshot brokenMe = groups.get(0);
        assertEquals("F003", brokenMe.frequencyHex());
        assertTrue(brokenMe.hasProblems());
        assertTrue(brokenMe.issues().contains(P2PIssue.INPUT_UNLOADED));
        assertTrue(brokenMe.issues().contains(P2PIssue.OUTPUT_UNLOADED));
        assertTrue(brokenMe.issues().contains(P2PIssue.ME_P2P_NO_CHANNEL));
        assertTrue(brokenMe.issues().contains(P2PIssue.CROSS_DIMENSION));
        assertFalse(brokenMe.issues().contains(P2PIssue.NO_INPUT));
        assertFalse(brokenMe.issues().contains(P2PIssue.NO_OUTPUT));

        P2PGroupSnapshot noInput = groups.get(1);
        assertEquals("1001", noInput.frequencyHex());
        assertNull(noInput.input());
        assertEquals(List.of(P2PIssue.NO_INPUT), noInput.issues());

        P2PGroupSnapshot noOutput = groups.get(2);
        assertEquals("1002", noOutput.frequencyHex());
        assertNotNull(noOutput.input());
        assertTrue(noOutput.outputs().isEmpty());
        assertEquals(List.of(P2PIssue.NO_OUTPUT), noOutput.issues());

        // 后 2 个无问题（CROSS_DIMENSION 仅提示信息）：ME (0x0010) -> ITEM (0x0004)
        P2PGroupSnapshot healthyMe = groups.get(3);
        assertEquals("0010", healthyMe.frequencyHex());
        assertFalse(healthyMe.hasProblems());
        assertTrue(healthyMe.issues().isEmpty());

        P2PGroupSnapshot crossDimItem = groups.get(4);
        assertEquals("0004", crossDimItem.frequencyHex());
        assertFalse(crossDimItem.hasProblems());
        assertEquals(List.of(P2PIssue.CROSS_DIMENSION), crossDimItem.issues());
        assertFalse(crossDimItem.issues().contains(P2PIssue.ME_P2P_NO_CHANNEL));
    }

    @Test
    void groupsFiftyFrequenciesWithinPerformanceBudget() {
        P2PType[] types = P2PType.values();
        List<P2PScanner.RawTunnel> tunnels = new ArrayList<>(150);
        for (int i = 0; i < 50; i++) {
            short freq = (short) (0x2000 + i);
            P2PType type = types[i % types.length];
            tunnels.add(new P2PScanner.RawTunnel(
                    freq,
                    type,
                    ME_ICON,
                    new P2PEndpointSnapshot(OVERWORLD, new BlockPos(i * 4, 64, 0), Direction.NORTH, false, "Group " + i, true, true, false)
            ));
            tunnels.add(new P2PScanner.RawTunnel(
                    freq,
                    type,
                    ME_ICON,
                    new P2PEndpointSnapshot(OVERWORLD, new BlockPos(i * 4, 64, 10), Direction.SOUTH, true, "", true, true, false)
            ));
            tunnels.add(new P2PScanner.RawTunnel(
                    freq,
                    type,
                    ME_ICON,
                    new P2PEndpointSnapshot(i % 5 == 0 ? NETHER : OVERWORLD, new BlockPos(i * 4, 64, 20), Direction.EAST, true, "", i % 7 != 0, true, false)
            ));
        }

        // 预热 JIT，再计时 50 频段（150 端点）完整归组与异常检测
        P2PScanner.groupTunnels(tunnels);

        long startNanos = System.nanoTime();
        List<P2PGroupSnapshot> result = P2PScanner.groupTunnels(tunnels);
        long elapsedNanos = System.nanoTime() - startNanos;

        assertEquals(50, result.size());
        // 目标 < 5 ms，为 CI 环境抖动预留 < 50 ms 上限
        assertTrue(
                elapsedNanos < 50_000_000L,
                "Expected grouping 50 frequencies (150 endpoints) in < 50 ms, took " + (elapsedNanos / 1_000_000.0) + " ms"
        );
    }

    @Test
    void roundTripsP2PSnapshotCodecAndPagedSnapshotCodec() {
        P2PGroupSnapshot orphanAllIssues = new P2PGroupSnapshot(
                (short) 0xBEEF,
                P2PType.ME,
                ME_ICON,
                "Orphan Link",
                null,
                List.of(
                        new P2PEndpointSnapshot(OVERWORLD, new BlockPos(-12, 70, 34), Direction.WEST, true, "Out 1", false, false, true),
                        new P2PEndpointSnapshot(NETHER, new BlockPos(100, 32, -88), null, true, "Out 2", true, true, false)
                ),
                List.of(P2PIssue.values())
        );

        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            P2PSnapshotCodec.encode(buf, orphanAllIssues);
            P2PGroupSnapshot decoded = P2PSnapshotCodec.decode(buf);
            assertEquals(0, buf.readableBytes());
            assertEquals(orphanAllIssues, decoded);
            assertNull(decoded.input());
            assertNull(decoded.outputs().get(1).side());
        } finally {
            buf.release();
        }

        // 分页编码多组并验证重组一致性
        List<P2PGroupSnapshot> many = new ArrayList<>();
        for (int i = 0; i < 18; i++) {
            P2PEndpointSnapshot in = new P2PEndpointSnapshot(
                    OVERWORLD, new BlockPos(i, 64, 0), Direction.NORTH, false, "In " + i, true, true, false
            );
            P2PEndpointSnapshot out = new P2PEndpointSnapshot(
                    OVERWORLD, new BlockPos(i, 64, 16), Direction.SOUTH, true, "Out " + i, true, true, false
            );
            many.add(new P2PGroupSnapshot(
                    (short) (0x3000 + i),
                    P2PType.byOrdinal(i % P2PType.values().length),
                    ITEM_ICON,
                    "In " + i,
                    in,
                    List.of(out),
                    i % 3 == 0 ? List.of(P2PIssue.CROSS_DIMENSION) : List.of()
            ));
        }

        List<PagedSnapshotPayload> pages = PagedSnapshotCodec.encodeAllPages(
                77,
                P2PSnapshotCodec.CHANNEL_P2P_GROUPS,
                4,
                many,
                8,
                512,
                P2PSnapshotCodec::encode
        );
        assertTrue(pages.size() >= 3);

        List<P2PGroupSnapshot> reassembled = new ArrayList<>();
        for (int i = 0; i < pages.size(); i++) {
            PagedSnapshotPayload page = pages.get(i);
            assertEquals(77, page.requestId());
            assertEquals(P2PSnapshotCodec.CHANNEL_P2P_GROUPS, page.channel());
            assertEquals(4, page.gridId());
            assertEquals(i, page.page());
            assertEquals(pages.size(), page.totalPages());
            assertEquals(many.size(), page.totalItems());
            assertTrue(page.data().length <= 512);
            reassembled.addAll(PagedSnapshotCodec.decodePage(page, P2PSnapshotCodec::decode));
        }
        assertEquals(many, reassembled);
    }

    @Test
    void roundTripsP2PNameStoreNbtSaveAndLoad() {
        BlockPos posA = new BlockPos(12, 65, -30);
        BlockPos posB = new BlockPos(-5, 100, 88);

        assertEquals("minecraft:overworld|12,65,-30|north", P2PNameStore.keyOf(OVERWORLD, posA, Direction.NORTH));
        assertEquals("minecraft:the_nether|-5,100,88|none", P2PNameStore.keyOf(NETHER, posB, null));

        P2PNameStore store = new P2PNameStore();
        assertFalse(store.isDirty());

        store.setName(OVERWORLD, posA, Direction.NORTH, "  Ore Processing  ");
        store.setName(NETHER, posB, null, "Blaze Farm");
        assertTrue(store.isDirty());
        assertEquals(Optional.of("Ore Processing"), store.getName(OVERWORLD, posA, Direction.NORTH));
        assertEquals(Optional.of("Blaze Farm"), store.getName(NETHER, posB, null));

        // 更新已有键
        store.setName(OVERWORLD, posA, Direction.NORTH, "Main Bus");
        assertEquals(Optional.of("Main Bus"), store.getName(OVERWORLD, posA, Direction.NORTH));

        // 空白字符串删除键
        store.setName(NETHER, posB, null, "   ");
        assertEquals(Optional.empty(), store.getName(NETHER, posB, null));

        Map<String, String> snap = store.snapshotAll();
        assertEquals(1, snap.size());
        assertThrows(UnsupportedOperationException.class, () -> snap.put("x", "y"));

        // NBT save/load 往返
        CompoundTag saved = store.save(new CompoundTag(), null);
        P2PNameStore reloaded = P2PNameStore.load(saved, null);
        assertFalse(reloaded.isDirty());
        assertEquals(Optional.of("Main Bus"), reloaded.getName(OVERWORLD, posA, Direction.NORTH));
        assertEquals(Optional.empty(), reloaded.getName(NETHER, posB, null));
        assertEquals(store.snapshotAll(), reloaded.snapshotAll());
    }

    @Test
    void filtersGroupsAndSanitizesNames() {
        assertEquals("Clean Name", P2PScanner.sanitizeName("  Clean\n\r\t Name\u0007  "));
        assertEquals("", P2PScanner.sanitizeName(" \n\t "));

        P2PEndpointSnapshot in = new P2PEndpointSnapshot(
                OVERWORLD, new BlockPos(123, 64, -45), Direction.NORTH, false, "Smeltery Feed", true, true, false
        );
        P2PGroupSnapshot group = new P2PGroupSnapshot(
                (short) 0xCAFE, P2PType.FLUID, ITEM_ICON, "Smeltery Feed", in, List.of(), List.of(P2PIssue.NO_OUTPUT)
        );
        List<P2PGroupSnapshot> all = List.of(group);

        assertEquals(1, P2PScanner.filterGroups(all, "cafe").size());
        assertEquals(1, P2PScanner.filterGroups(all, "#CAFE").size());
        assertEquals(1, P2PScanner.filterGroups(all, "smeltery").size());
        assertEquals(1, P2PScanner.filterGroups(all, "fluid").size());
        assertEquals(1, P2PScanner.filterGroups(all, "123,64,-45").size());
        assertEquals(0, P2PScanner.filterGroups(all, "nonexistent").size());
    }
}
