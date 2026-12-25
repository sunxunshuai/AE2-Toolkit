package com.ae2toolkit.network;

import com.ae2toolkit.Ae2Toolkit;
import com.ae2toolkit.module.pattern.DependencyGraph;
import com.ae2toolkit.module.pattern.ReplaceScope;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * C2S：样板审计与批量替换操作载荷（刷新索引 / 依赖图查询 / 批量替换预演 / 执行替换 / 撤回替换）。
 * 服务端处理前必须重新校验权限（查看用 canView，修改类操作复核 canModify 与距离限制）、gridId 与参数边界。
 */
public record PatternActionPayload(
        int gridId,
        Action action,
        int page,
        int maxDepth,
        String primaryArg,
        String secondaryArg,
        ReplaceScope scope,
        List<String> slotKeys
) implements CustomPacketPayload {

    public static final int MAX_ARG_LENGTH = 256;
    public static final int MAX_SLOT_KEYS = 512;
    public static final int MAX_SLOT_KEY_LENGTH = 192;

    public enum Action {
        REFRESH_INDEX,
        QUERY_DEPENDENCY,
        DRY_RUN_REPLACE,
        EXECUTE_REPLACE,
        UNDO_REPLACE;

        public static Action byOrdinal(int idx) {
            Action[] values = values();
            return (idx >= 0 && idx < values.length) ? values[idx] : REFRESH_INDEX;
        }
    }

    public PatternActionPayload {
        action = action == null ? Action.REFRESH_INDEX : action;
        page = Math.max(0, page);
        primaryArg = primaryArg == null ? "" : primaryArg;
        secondaryArg = secondaryArg == null ? "" : secondaryArg;
        scope = scope == null ? ReplaceScope.ALL_GRID : scope;
        if (slotKeys == null || slotKeys.isEmpty()) {
            slotKeys = List.of();
        } else if (slotKeys.size() > MAX_SLOT_KEYS) {
            slotKeys = List.copyOf(slotKeys.subList(0, MAX_SLOT_KEYS));
        } else {
            slotKeys = List.copyOf(slotKeys);
        }
    }

    public static final Type<PatternActionPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(Ae2Toolkit.MOD_ID, "pattern_action")
    );

    public static final StreamCodec<RegistryFriendlyByteBuf, PatternActionPayload> STREAM_CODEC =
            new StreamCodec<>() {
                @Override
                public PatternActionPayload decode(RegistryFriendlyByteBuf buf) {
                    return decodeFromBuf(buf);
                }

                @Override
                public void encode(RegistryFriendlyByteBuf buf, PatternActionPayload value) {
                    encodeToBuf(buf, value);
                }
            };

    public static PatternActionPayload decodeFromBuf(FriendlyByteBuf buf) {
        int gridId = buf.readVarInt();
        Action action = Action.byOrdinal(buf.readVarInt());
        int page = buf.readVarInt();
        int maxDepth = buf.readVarInt();
        String primaryArg = buf.readUtf(MAX_ARG_LENGTH);
        String secondaryArg = buf.readUtf(MAX_ARG_LENGTH);
        ReplaceScope scope = ReplaceScope.byOrdinal(buf.readVarInt());
        int keyCount = Math.min(MAX_SLOT_KEYS, Math.max(0, buf.readVarInt()));
        List<String> slotKeys = new ArrayList<>(keyCount);
        for (int i = 0; i < keyCount; i++) {
            slotKeys.add(buf.readUtf(MAX_SLOT_KEY_LENGTH));
        }
        return new PatternActionPayload(
                gridId, action, page, maxDepth, primaryArg, secondaryArg, scope, slotKeys
        );
    }

    public static void encodeToBuf(FriendlyByteBuf buf, PatternActionPayload value) {
        buf.writeVarInt(value.gridId);
        buf.writeVarInt(value.action.ordinal());
        buf.writeVarInt(value.page);
        buf.writeVarInt(value.maxDepth);
        writeSafeUtf(buf, value.primaryArg, MAX_ARG_LENGTH);
        writeSafeUtf(buf, value.secondaryArg, MAX_ARG_LENGTH);
        buf.writeVarInt(value.scope.ordinal());
        int keyCount = Math.min(MAX_SLOT_KEYS, value.slotKeys.size());
        buf.writeVarInt(keyCount);
        for (int i = 0; i < keyCount; i++) {
            writeSafeUtf(buf, value.slotKeys.get(i), MAX_SLOT_KEY_LENGTH);
        }
    }

    public static PatternActionPayload refreshIndex(int gridId, int page, String filter) {
        return new PatternActionPayload(
                gridId,
                Action.REFRESH_INDEX,
                Math.max(0, page),
                DependencyGraph.DEFAULT_MAX_DEPTH,
                filter == null ? "" : filter,
                "",
                ReplaceScope.ALL_GRID,
                List.of()
        );
    }

    public static PatternActionPayload queryDependency(int gridId, String targetKey, int maxDepth) {
        return new PatternActionPayload(
                gridId,
                Action.QUERY_DEPENDENCY,
                0,
                maxDepth,
                targetKey == null ? "" : targetKey,
                "",
                ReplaceScope.ALL_GRID,
                List.of()
        );
    }

    public static PatternActionPayload dryRunReplace(
            int gridId,
            String sourceSpec,
            String targetItemId,
            ReplaceScope scope,
            List<String> slotKeys
    ) {
        return new PatternActionPayload(
                gridId,
                Action.DRY_RUN_REPLACE,
                0,
                DependencyGraph.DEFAULT_MAX_DEPTH,
                sourceSpec == null ? "" : sourceSpec,
                targetItemId == null ? "" : targetItemId,
                scope == null ? ReplaceScope.ALL_GRID : scope,
                slotKeys == null ? List.of() : slotKeys
        );
    }

    public static PatternActionPayload executeReplace(int gridId, String previewId) {
        return new PatternActionPayload(
                gridId,
                Action.EXECUTE_REPLACE,
                0,
                DependencyGraph.DEFAULT_MAX_DEPTH,
                previewId == null ? "" : previewId,
                "",
                ReplaceScope.ALL_GRID,
                List.of()
        );
    }

    public static PatternActionPayload undoReplace(int gridId, String batchId) {
        return new PatternActionPayload(
                gridId,
                Action.UNDO_REPLACE,
                0,
                DependencyGraph.DEFAULT_MAX_DEPTH,
                batchId == null ? "" : batchId,
                "",
                ReplaceScope.ALL_GRID,
                List.of()
        );
    }

    private static void writeSafeUtf(FriendlyByteBuf buf, String value, int maxLen) {
        if (value == null || value.isEmpty()) {
            buf.writeUtf("", maxLen);
            return;
        }
        String trimmed = value.length() > maxLen ? value.substring(0, maxLen) : value;
        buf.writeUtf(trimmed, maxLen);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
