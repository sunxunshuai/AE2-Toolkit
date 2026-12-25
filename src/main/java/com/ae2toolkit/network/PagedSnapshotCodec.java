package com.ae2toolkit.network;

import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Function;
import net.minecraft.network.FriendlyByteBuf;

/**
 * 泛型分页快照编解码工具：按 maxItemsPerPage 与 maxBytesPerPage 自动拆分，确保单包绝不超过 512 KB。
 */
public final class PagedSnapshotCodec {
    private PagedSnapshotCodec() {
    }

    /**
     * 将任意条目列表编码为 1..N 个分页载荷。
     */
    public static <T> List<PagedSnapshotPayload> encodeAllPages(
            int requestId,
            String channel,
            int gridId,
            List<T> items,
            int maxItemsPerPage,
            int maxBytesPerPage,
            BiConsumer<FriendlyByteBuf, T> itemEncoder
    ) {
        int safeItemsPerPage = Math.max(1, maxItemsPerPage);
        int safeMaxBytes = Math.max(256, Math.min(maxBytesPerPage, PagedSnapshotPayload.SAFE_DATA_BYTES));

        if (items.isEmpty()) {
            return List.of(new PagedSnapshotPayload(
                    requestId, channel, gridId, 0, 1, 0, 0, new byte[0]
            ));
        }

        List<byte[]> serializedItems = new ArrayList<>(items.size());
        for (T item : items) {
            FriendlyByteBuf tmp = new FriendlyByteBuf(Unpooled.buffer());
            try {
                itemEncoder.accept(tmp, item);
                byte[] bytes = new byte[tmp.readableBytes()];
                tmp.readBytes(bytes);
                if (bytes.length > safeMaxBytes) {
                    throw new IllegalArgumentException(
                            "Single snapshot entry exceeds page byte budget: " + bytes.length + " > " + safeMaxBytes
                    );
                }
                serializedItems.add(bytes);
            } finally {
                tmp.release();
            }
        }

        List<PageChunk> chunks = new ArrayList<>();
        FriendlyByteBuf pageBuf = new FriendlyByteBuf(Unpooled.buffer());
        int countInPage = 0;

        try {
            for (byte[] entryBytes : serializedItems) {
                if (countInPage > 0 && (countInPage >= safeItemsPerPage
                        || pageBuf.readableBytes() + entryBytes.length > safeMaxBytes)) {
                    chunks.add(flushPage(pageBuf, countInPage));
                    pageBuf.clear();
                    countInPage = 0;
                }
                pageBuf.writeBytes(entryBytes);
                countInPage++;
            }
            if (countInPage > 0) {
                chunks.add(flushPage(pageBuf, countInPage));
            }
        } finally {
            pageBuf.release();
        }

        int totalPages = chunks.size();
        int totalItems = items.size();
        List<PagedSnapshotPayload> result = new ArrayList<>(totalPages);
        for (int i = 0; i < totalPages; i++) {
            PageChunk chunk = chunks.get(i);
            result.add(new PagedSnapshotPayload(
                    requestId, channel, gridId, i, totalPages, totalItems, chunk.itemCount(), chunk.bytes()
            ));
        }
        return result;
    }

    private static PageChunk flushPage(FriendlyByteBuf pageBuf, int countInPage) {
        byte[] out = new byte[pageBuf.readableBytes()];
        pageBuf.readBytes(out);
        return new PageChunk(out, countInPage);
    }

    private record PageChunk(byte[] bytes, int itemCount) {
    }

    /**
     * 解码单个分页载荷中的条目列表。
     */
    public static <T> List<T> decodePage(PagedSnapshotPayload payload, Function<FriendlyByteBuf, T> itemDecoder) {
        if (payload.itemCountInPage() <= 0 || payload.data().length == 0) {
            return Collections.emptyList();
        }
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(payload.data()));
        try {
            List<T> out = new ArrayList<>(payload.itemCountInPage());
            for (int i = 0; i < payload.itemCountInPage(); i++) {
                out.add(itemDecoder.apply(buf));
            }
            return out;
        } finally {
            buf.release();
        }
    }
}
