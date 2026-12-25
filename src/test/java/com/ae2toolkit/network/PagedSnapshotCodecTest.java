package com.ae2toolkit.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class PagedSnapshotCodecTest {

    @Test
    void splitsByItemLimitAndByteLimitAndRoundTrips() {
        List<String> input = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            input.add("node-" + i + "-" + "x".repeat(40));
        }

        // 每页最多 20 条、最多 400 字节 -> 应由字节上限拆成多页
        List<PagedSnapshotPayload> pages = PagedSnapshotCodec.encodeAllPages(
                42,
                "health",
                7,
                input,
                20,
                400,
                (buf, s) -> buf.writeUtf(s)
        );

        assertTrue(pages.size() > 3);
        List<String> decoded = new ArrayList<>();
        for (int i = 0; i < pages.size(); i++) {
            PagedSnapshotPayload p = pages.get(i);
            assertEquals(42, p.requestId());
            assertEquals("health", p.channel());
            assertEquals(7, p.gridId());
            assertEquals(i, p.page());
            assertEquals(pages.size(), p.totalPages());
            assertEquals(input.size(), p.totalItems());
            assertTrue(p.data().length <= 400);
            decoded.addAll(PagedSnapshotCodec.decodePage(p, buf -> buf.readUtf()));
        }
        assertEquals(input, decoded);
    }

    @Test
    void handlesEmptyListAsSingleEmptyPage() {
        List<PagedSnapshotPayload> pages = PagedSnapshotCodec.encodeAllPages(
                1, "health", 2, List.of(), 200, PagedSnapshotPayload.SAFE_DATA_BYTES,
                (buf, s) -> buf.writeUtf((String) s)
        );
        assertEquals(1, pages.size());
        assertEquals(0, pages.get(0).totalItems());
        assertEquals(0, pages.get(0).itemCountInPage());
        assertTrue(PagedSnapshotCodec.decodePage(pages.get(0), buf -> buf.readUtf()).isEmpty());
    }
}
