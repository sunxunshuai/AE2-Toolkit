package com.ae2toolkit.module.p2p;

import appeng.api.networking.IGrid;
import appeng.parts.p2p.P2PTunnelPart;
import com.ae2toolkit.Ae2Toolkit;
import com.ae2toolkit.config.Ae2ToolkitConfig;
import com.ae2toolkit.core.ae2access.Ae2P2PAccess;
import com.ae2toolkit.core.grid.LocateService;
import com.ae2toolkit.core.perm.OpsAuditLog;
import com.ae2toolkit.core.perm.Permissions;
import com.ae2toolkit.core.snapshot.SnapshotSubscriptionManager;
import com.ae2toolkit.network.HighlightPayload;
import com.ae2toolkit.network.Ae2ToolkitNetwork;
import com.ae2toolkit.network.P2PActionPayload;
import com.ae2toolkit.network.PagedSnapshotCodec;
import com.ae2toolkit.network.PagedSnapshotPayload;
import com.ae2toolkit.network.RequestKind;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

/**
 * 服务端 P2P 隧道扫描器、频段分组与 C2S 操作处理器：
 * - 通过 Ae2P2PAccess 枚举网络内全部 P2P 隧道（含无输入端的孤立输出端与未调谐隧道）；
 * - 按频段汇总为不可变 P2PGroupSnapshot，自动检测 6 类常见问题并排序；
 * - 处理 C2S P2PActionPayload（连线预览、定位端点、重命名频段/端点），严格校验权限、距离并写入审计日志。
 */
public final class P2PScanner {
    private static final int COLOR_INPUT_HIGHLIGHT = 0xFF4CC9F0;
    private static final ResourceLocation OVERWORLD = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");

    private static final Comparator<P2PEndpointSnapshot> ENDPOINT_COMPARATOR = Comparator
            .comparing((P2PEndpointSnapshot e) -> e.dimension().toString())
            .thenComparingInt(e -> e.pos().getX())
            .thenComparingInt(e -> e.pos().getY())
            .thenComparingInt(e -> e.pos().getZ())
            .thenComparingInt(e -> e.side() == null ? -1 : e.side().ordinal());

    private static final P2PScanner INSTANCE = new P2PScanner();

    /**
     * 纯数据采集记录，便于无 AE2 运行时的单元测试直接验证分组与异常检测逻辑。
     */
    public record RawTunnel(
            short frequency,
            P2PType type,
            ResourceLocation iconItemId,
            P2PEndpointSnapshot endpoint
    ) {
    }

    private record GroupKey(short frequency, @Nullable P2PType unattunedType) {
        static GroupKey of(short frequency, P2PType type) {
            return frequency == 0 ? new GroupKey((short) 0, type) : new GroupKey(frequency, null);
        }
    }

    private P2PScanner() {
    }

    public static P2PScanner getInstance() {
        return INSTANCE;
    }

    /**
     * 向网络分发器注册 C2S P2P 操作处理器（在模组初始化时调用一次）。
     */
    public void registerNetworkHandlers() {
        Ae2ToolkitNetwork.setServerP2PActionHandler(this::handleP2PAction);
    }

    /**
     * 纯函数分组逻辑：将原始 P2P 隧道列表按频段归组、计算 6 类问题标记并按异常优先排序。
     * 未调谐隧道（frequency == 0）按 (0, type) 分组，避免不同类型未调谐隧道互相混并；
     * 非零频段按 frequency 分组（与 AE2 P2PService 一致）。
     */
    public static List<P2PGroupSnapshot> groupTunnels(List<RawTunnel> tunnels) {
        if (tunnels == null || tunnels.isEmpty()) {
            return List.of();
        }

        Map<GroupKey, List<RawTunnel>> buckets = new LinkedHashMap<>();
        for (RawTunnel tunnel : tunnels) {
            if (tunnel == null || tunnel.endpoint() == null) {
                continue;
            }
            P2PType type = tunnel.type() == null ? P2PType.OTHER : tunnel.type();
            GroupKey key = GroupKey.of(tunnel.frequency(), type);
            buckets.computeIfAbsent(key, k -> new ArrayList<>()).add(tunnel);
        }

        List<P2PGroupSnapshot> groups = new ArrayList<>(buckets.size());
        for (Map.Entry<GroupKey, List<RawTunnel>> entry : buckets.entrySet()) {
            List<RawTunnel> members = entry.getValue();
            short frequency = entry.getKey().frequency();

            RawTunnel primaryInputTunnel = null;
            List<P2PEndpointSnapshot> outputs = new ArrayList<>();

            for (RawTunnel raw : members) {
                P2PEndpointSnapshot ep = raw.endpoint();
                if (!ep.output()) {
                    if (primaryInputTunnel == null) {
                        primaryInputTunnel = raw;
                    }
                } else {
                    outputs.add(ep);
                }
            }

            outputs.sort(ENDPOINT_COMPARATOR);

            RawTunnel representative = primaryInputTunnel != null ? primaryInputTunnel : members.get(0);
            P2PType groupType = representative.type() == null ? P2PType.OTHER : representative.type();
            ResourceLocation iconItemId = representative.iconItemId() != null
                    ? representative.iconItemId()
                    : ResourceLocation.fromNamespaceAndPath("minecraft", "barrier");
            P2PEndpointSnapshot input = primaryInputTunnel != null ? primaryInputTunnel.endpoint() : null;

            String displayName = resolveDisplayName(input, outputs);
            List<P2PIssue> issues = computeIssues(groupType, input, outputs);

            groups.add(new P2PGroupSnapshot(
                    frequency,
                    groupType,
                    iconItemId,
                    displayName,
                    input,
                    outputs,
                    issues
            ));
        }

        groups.sort((a, b) -> {
            int cmp = Boolean.compare(b.hasProblems(), a.hasProblems());
            if (cmp != 0) {
                return cmp;
            }
            cmp = Integer.compare(a.p2pType().ordinal(), b.p2pType().ordinal());
            if (cmp != 0) {
                return cmp;
            }
            return Integer.compare(a.frequency() & 0xFFFF, b.frequency() & 0xFFFF);
        });
        return groups;
    }

    /**
     * 按关键字过滤 P2P 分组（忽略大小写，匹配十六进制频段、显示名称、类型名、端点名及坐标）。
     */
    public static List<P2PGroupSnapshot> filterGroups(List<P2PGroupSnapshot> groups, @Nullable String filter) {
        if (groups == null || groups.isEmpty()) {
            return List.of();
        }
        if (filter == null || filter.isBlank()) {
            return groups;
        }
        String query = filter.trim().toLowerCase(Locale.ROOT);
        List<P2PGroupSnapshot> filtered = new ArrayList<>();
        for (P2PGroupSnapshot group : groups) {
            if (matchesGroup(group, query)) {
                filtered.add(group);
            }
        }
        return filtered;
    }

    /**
     * 清理用户输入的 P2P 名称：剔除控制字符（含换行、回车、制表符）并去除首尾空白。
     */
    public static String sanitizeName(@Nullable String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (!Character.isISOControl(c)) {
                sb.append(c);
            }
        }
        return sb.toString().trim();
    }

    /**
     * 在服务端主线程扫描指定 ME 网络中的全部 P2P 隧道并生成分组快照。
     */
    public List<P2PGroupSnapshot> scanGrid(IGrid grid, @Nullable MinecraftServer server) {
        if (grid == null || grid.isEmpty()) {
            return List.of();
        }
        List<P2PTunnelPart<?>> tunnels = Ae2P2PAccess.collectAllTunnels(grid);
        if (tunnels.isEmpty()) {
            return List.of();
        }

        P2PNameStore nameStore = resolveNameStore(server);
        List<RawTunnel> rawList = new ArrayList<>(tunnels.size());

        for (P2PTunnelPart<?> tunnel : tunnels) {
            BlockPos pos = Ae2P2PAccess.getTunnelPos(tunnel);
            if (pos == null) {
                continue;
            }
            Level level = Ae2P2PAccess.getTunnelLevel(tunnel);
            ResourceLocation dim = level != null ? level.dimension().location() : OVERWORLD;
            Direction side = Ae2P2PAccess.getTunnelSide(tunnel);
            boolean chunkLoaded = level != null && level.isLoaded(pos);

            boolean active = false;
            try {
                active = tunnel.isActive();
            } catch (Throwable t) {
                Ae2Toolkit.LOGGER.debug("[ae2toolkit] Failed to read P2P isActive at {}", pos, t);
            }

            boolean missingChannel = Ae2P2PAccess.isTunnelMissingChannel(tunnel);
            boolean output = tunnel.isOutput();
            short frequency = tunnel.getFrequency();
            P2PType type = Ae2P2PAccess.classifyTunnel(tunnel);
            ResourceLocation iconId = Ae2P2PAccess.getTunnelItemId(tunnel);

            String customName = resolveTunnelName(tunnel, dim, pos, side, nameStore);
            P2PEndpointSnapshot endpoint = new P2PEndpointSnapshot(
                    dim, pos, side, output, customName, chunkLoaded, active, missingChannel
            );
            rawList.add(new RawTunnel(frequency, type, iconId, endpoint));
        }

        return groupTunnels(rawList);
    }

    /**
     * 扫描指定网络、按可选过滤词筛选、分页编码并将指定页 P2P 快照发送给玩家。
     */
    public void sendP2PSnapshotsToPlayer(
            ServerPlayer player,
            int requestId,
            int gridId,
            IGrid grid,
            int page,
            @Nullable String filter
    ) {
        List<P2PGroupSnapshot> allGroups = scanGrid(grid, player.getServer());
        List<P2PGroupSnapshot> filtered = filterGroups(allGroups, filter);
        int pageSize = Ae2ToolkitConfig.getPageSize();
        List<PagedSnapshotPayload> pages = PagedSnapshotCodec.encodeAllPages(
                requestId,
                P2PSnapshotCodec.CHANNEL_P2P_GROUPS,
                gridId,
                filtered,
                pageSize,
                PagedSnapshotPayload.SAFE_DATA_BYTES,
                P2PSnapshotCodec::encode
        );
        int targetPage = Math.max(0, Math.min(page, pages.size() - 1));
        PacketDistributor.sendToPlayer(player, pages.get(targetPage));
    }

    /**
     * 处理已通过基础查看权限与 gridId 校验的 C2S P2PActionPayload。
     */
    public void handleP2PAction(ServerPlayer player, P2PActionPayload payload, IGrid verifiedGrid) {
        switch (payload.action()) {
            case PREVIEW_LINKS -> handlePreviewLinks(player, payload, verifiedGrid);
            case LOCATE_ENDPOINT -> LocateService.locateAndHighlight(
                    player,
                    payload.gridId(),
                    verifiedGrid,
                    payload.dimension(),
                    payload.pos(),
                    payload.side(),
                    ""
            );
            case RENAME_FREQUENCY, RENAME_ENDPOINT -> handleRename(player, payload, verifiedGrid);
        }
    }

    private void handlePreviewLinks(ServerPlayer player, P2PActionPayload payload, IGrid verifiedGrid) {
        List<P2PGroupSnapshot> groups = scanGrid(verifiedGrid, player.getServer());
        P2PGroupSnapshot matched = null;
        for (P2PGroupSnapshot g : groups) {
            if (g.frequency() == payload.frequency()) {
                matched = g;
                break;
            }
        }
        if (matched == null) {
            player.sendSystemMessage(
                    Component.translatable(
                            "ae2toolkit.p2p.action.group_not_found",
                            P2PGroupSnapshot.formatFrequencyHex(payload.frequency())
                    ).withStyle(ChatFormatting.RED)
            );
            return;
        }

        int typeColor = matched.p2pType().getColorArgb();
        String freqTag = "#" + matched.frequencyHex();
        List<HighlightPayload.Target> targets = new ArrayList<>();

        P2PEndpointSnapshot input = matched.input();
        if (input != null) {
            String inputLabel = input.customName().isEmpty()
                    ? "IN " + freqTag
                    : input.customName() + " (" + freqTag + ")";
            targets.add(new HighlightPayload.Target(
                    input.dimension(),
                    input.pos(),
                    input.side(),
                    COLOR_INPUT_HIGHLIGHT,
                    inputLabel
            ));
        }

        for (P2PEndpointSnapshot out : matched.outputs()) {
            if (targets.size() >= HighlightPayload.MAX_TARGETS) {
                break;
            }
            String outLabel = out.customName().isEmpty()
                    ? "OUT " + freqTag
                    : out.customName() + " (" + freqTag + ")";
            targets.add(new HighlightPayload.Target(
                    out.dimension(),
                    out.pos(),
                    out.side(),
                    typeColor,
                    outLabel
            ));
        }

        List<HighlightPayload.Link> links = new ArrayList<>();
        if (input != null && !matched.outputs().isEmpty()) {
            List<BlockPos> sameDimOutputs = new ArrayList<>();
            for (P2PEndpointSnapshot out : matched.outputs()) {
                if (sameDimOutputs.size() >= HighlightPayload.MAX_LINK_ENDPOINTS) {
                    break;
                }
                if (out.dimension().equals(input.dimension())) {
                    sameDimOutputs.add(out.pos());
                }
            }
            if (!sameDimOutputs.isEmpty()) {
                links.add(new HighlightPayload.Link(
                        input.dimension(),
                        input.pos(),
                        sameDimOutputs,
                        typeColor,
                        true
                ));
            }
        }

        ResourceLocation pathDim = input != null
                ? input.dimension()
                : (!matched.outputs().isEmpty()
                        ? matched.outputs().get(0).dimension()
                        : player.serverLevel().dimension().location());

        HighlightPayload highlight = new HighlightPayload(
                HighlightPayload.Action.SET,
                targets,
                pathDim,
                List.of(),
                typeColor,
                false,
                links,
                HighlightPayload.DEFAULT_DURATION_SECONDS
        );
        PacketDistributor.sendToPlayer(player, highlight);

        player.sendSystemMessage(
                Component.translatable(
                        "ae2toolkit.p2p.action.previewing",
                        matched.frequencyHex(),
                        matched.outputs().size()
                ).withStyle(ChatFormatting.GREEN)
        );

        Ae2Toolkit.LOGGER.debug(
                "[ae2toolkit] Previewed P2P group #{} (targets={}, links={}) in grid #{} for {}",
                matched.frequencyHex(), targets.size(), links.size(), payload.gridId(), player.getGameProfile().getName()
        );
    }

    private void handleRename(ServerPlayer player, P2PActionPayload payload, IGrid verifiedGrid) {
        // 1. 服务端重新校验修改权限
        if (!Permissions.canModify(player, verifiedGrid)) {
            player.sendSystemMessage(
                    Component.translatable("ae2toolkit.p2p.action.rename_denied").withStyle(ChatFormatting.RED)
            );
            return;
        }

        // 2. 清理控制字符与校验长度
        String sanitized = sanitizeName(payload.newName());
        if (sanitized.length() > P2PActionPayload.MAX_NAME_LENGTH) {
            player.sendSystemMessage(
                    Component.translatable("ae2toolkit.p2p.action.name_too_long", P2PActionPayload.MAX_NAME_LENGTH)
                            .withStyle(ChatFormatting.RED)
            );
            return;
        }

        // 3. 在目标网络中查找真实存活的 P2P 隧道端点
        List<P2PTunnelPart<?>> tunnels = Ae2P2PAccess.collectAllTunnels(verifiedGrid);
        P2PTunnelPart<?> target = null;
        if (payload.action() == P2PActionPayload.Action.RENAME_FREQUENCY) {
            for (P2PTunnelPart<?> candidate : tunnels) {
                if (candidate.getFrequency() == payload.frequency() && !candidate.isOutput()) {
                    target = candidate;
                    break;
                }
            }
            if (target == null) {
                player.sendSystemMessage(
                        Component.translatable(
                                "ae2toolkit.p2p.action.no_input_to_rename",
                                P2PGroupSnapshot.formatFrequencyHex(payload.frequency())
                        ).withStyle(ChatFormatting.RED)
                );
                return;
            }
        } else {
            for (P2PTunnelPart<?> candidate : tunnels) {
                BlockPos pos = Ae2P2PAccess.getTunnelPos(candidate);
                Level level = Ae2P2PAccess.getTunnelLevel(candidate);
                Direction side = Ae2P2PAccess.getTunnelSide(candidate);
                if (pos == null || level == null) {
                    continue;
                }
                if (level.dimension().location().equals(payload.dimension())
                        && pos.equals(payload.pos())
                        && Objects.equals(side, payload.side())) {
                    target = candidate;
                    break;
                }
            }
            if (target == null) {
                player.sendSystemMessage(
                        Component.translatable("ae2toolkit.p2p.action.endpoint_not_found").withStyle(ChatFormatting.RED)
                );
                return;
            }
        }

        // 4. 非 OP 玩家距离与维度限制校验
        BlockPos targetPos = Ae2P2PAccess.getTunnelPos(target);
        Level targetLevel = Ae2P2PAccess.getTunnelLevel(target);
        Direction targetSide = Ae2P2PAccess.getTunnelSide(target);
        if (targetPos == null || !(targetLevel instanceof ServerLevel targetServerLevel)) {
            if (!player.hasPermissions(Ae2ToolkitConfig.getModifyOpLevel())
                    && Ae2ToolkitConfig.getModifyMaxDistance() > 0) {
                player.sendSystemMessage(
                        Component.translatable("ae2toolkit.p2p.action.too_far", Ae2ToolkitConfig.getModifyMaxDistance())
                                .withStyle(ChatFormatting.RED)
                );
                return;
            }
        } else if (!Permissions.isWithinModifyRange(player, targetServerLevel, targetPos)) {
            player.sendSystemMessage(
                    Component.translatable("ae2toolkit.p2p.action.too_far", Ae2ToolkitConfig.getModifyMaxDistance())
                            .withStyle(ChatFormatting.RED)
            );
            return;
        }

        ResourceLocation dim = targetLevel != null ? targetLevel.dimension().location() : payload.dimension();
        P2PNameStore nameStore = resolveNameStore(player.getServer());
        String oldName = targetPos != null
                ? resolveTunnelName(target, dim, targetPos, targetSide, nameStore)
                : Ae2P2PAccess.getNativeCustomName(target);

        // 5. 写入原生 customName 并同步写入 P2PNameStore 持久化
        boolean nativeWritten = Ae2P2PAccess.setNativeCustomName(
                target,
                sanitized.isEmpty() ? null : Component.literal(sanitized)
        );
        if (nameStore != null && targetPos != null) {
            nameStore.setName(dim, targetPos, targetSide, sanitized);
        }

        // 6. 写入修改类操作审计日志（logs/ae2toolkit-ops.log）
        String freqHex = P2PGroupSnapshot.formatFrequencyHex(target.getFrequency());
        OpsAuditLog.record(
                player,
                payload.action().name(),
                payload.gridId(),
                String.format(
                        "freq=%s dim=%s pos=%s side=%s old='%s' new='%s' nativeWritten=%s",
                        freqHex,
                        dim,
                        targetPos != null ? targetPos.toShortString() : "unknown",
                        targetSide == null ? "none" : targetSide.getName(),
                        oldName,
                        sanitized,
                        nativeWritten
                )
        );

        // 7. 反馈提示并立即刷新客户端 P2P 快照
        Component displayValue = sanitized.isEmpty()
                ? Component.translatable("ae2toolkit.p2p.action.name_cleared")
                : Component.literal(sanitized);
        player.sendSystemMessage(
                Component.translatable("ae2toolkit.p2p.action.renamed", freqHex, displayValue)
                        .withStyle(ChatFormatting.GREEN)
        );
        sendP2PSnapshotsToPlayer(player, 0, payload.gridId(), verifiedGrid, 0, "");
        SnapshotSubscriptionManager.getInstance().notifyGridSubscribers(payload.gridId(), RequestKind.P2P_SNAPSHOT);
    }

    private static String resolveDisplayName(@Nullable P2PEndpointSnapshot input, List<P2PEndpointSnapshot> outputs) {
        if (input != null && !input.customName().isBlank()) {
            return input.customName().trim();
        }
        for (P2PEndpointSnapshot out : outputs) {
            if (!out.customName().isBlank()) {
                return out.customName().trim();
            }
        }
        return "";
    }

    private static List<P2PIssue> computeIssues(
            P2PType groupType,
            @Nullable P2PEndpointSnapshot input,
            List<P2PEndpointSnapshot> outputs
    ) {
        List<P2PIssue> issues = new ArrayList<>();
        if (input == null) {
            issues.add(P2PIssue.NO_INPUT);
        }
        if (outputs.isEmpty()) {
            issues.add(P2PIssue.NO_OUTPUT);
        }
        if (input != null && !input.chunkLoaded()) {
            issues.add(P2PIssue.INPUT_UNLOADED);
        }

        boolean anyOutputUnloaded = false;
        boolean anyMissingChannel = input != null && input.missingChannel();
        Set<ResourceLocation> dimensions = new HashSet<>();
        if (input != null) {
            dimensions.add(input.dimension());
        }
        for (P2PEndpointSnapshot out : outputs) {
            if (!out.chunkLoaded()) {
                anyOutputUnloaded = true;
            }
            if (out.missingChannel()) {
                anyMissingChannel = true;
            }
            dimensions.add(out.dimension());
        }

        if (anyOutputUnloaded) {
            issues.add(P2PIssue.OUTPUT_UNLOADED);
        }
        if (groupType == P2PType.ME && anyMissingChannel) {
            issues.add(P2PIssue.ME_P2P_NO_CHANNEL);
        }
        if (dimensions.size() > 1) {
            issues.add(P2PIssue.CROSS_DIMENSION);
        }
        return issues;
    }

    private static boolean matchesGroup(P2PGroupSnapshot group, String query) {
        String hex = group.frequencyHex().toLowerCase(Locale.ROOT);
        if (hex.contains(query) || ("#" + hex).contains(query)) {
            return true;
        }
        if (!group.displayName().isEmpty() && group.displayName().toLowerCase(Locale.ROOT).contains(query)) {
            return true;
        }
        if (group.p2pType().name().toLowerCase(Locale.ROOT).contains(query)) {
            return true;
        }
        if (group.input() != null && matchesEndpoint(group.input(), query)) {
            return true;
        }
        for (P2PEndpointSnapshot out : group.outputs()) {
            if (matchesEndpoint(out, query)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesEndpoint(P2PEndpointSnapshot ep, String query) {
        if (!ep.customName().isEmpty() && ep.customName().toLowerCase(Locale.ROOT).contains(query)) {
            return true;
        }
        if (ep.dimension().toString().toLowerCase(Locale.ROOT).contains(query)) {
            return true;
        }
        BlockPos pos = ep.pos();
        String commaCoords = pos.getX() + "," + pos.getY() + "," + pos.getZ();
        if (commaCoords.contains(query)) {
            return true;
        }
        String spaceCoords = pos.getX() + " " + pos.getY() + " " + pos.getZ();
        return spaceCoords.contains(query);
    }

    private static String resolveTunnelName(
            P2PTunnelPart<?> tunnel,
            ResourceLocation dim,
            BlockPos pos,
            @Nullable Direction side,
            @Nullable P2PNameStore nameStore
    ) {
        String nativeName = Ae2P2PAccess.getNativeCustomName(tunnel).trim();
        if (!nativeName.isEmpty()) {
            return nativeName;
        }
        if (nameStore != null) {
            return nameStore.getName(dim, pos, side).orElse("");
        }
        return "";
    }

    @Nullable
    private static P2PNameStore resolveNameStore(@Nullable MinecraftServer server) {
        if (server == null || server.overworld() == null) {
            return null;
        }
        try {
            return P2PNameStore.get(server);
        } catch (Throwable t) {
            Ae2Toolkit.LOGGER.debug("[ae2toolkit] Failed to access P2PNameStore", t);
            return null;
        }
    }
}
