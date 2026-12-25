package com.ae2toolkit.core.grid;

import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import com.ae2toolkit.Ae2Toolkit;
import com.ae2toolkit.core.ae2access.Ae2GridAccess;
import com.ae2toolkit.network.HighlightPayload;
import com.ae2toolkit.network.LocateNodePayload;
import com.ae2toolkit.network.Ae2ToolkitNetwork;
import java.util.Optional;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

/**
 * 服务端节点定位服务：
 * 核实节点归属并沿 ME 网络计算 BFS 路径，向请求玩家下发 HighlightPayload 及可点击复制坐标提示。
 * 严格运行在服务端主线程，禁止引用任何客户端类。
 */
public final class LocateService {
    public static final int DEFAULT_TARGET_COLOR = 0xFF4CC9F0;
    public static final int DEFAULT_PATH_COLOR = 0xFF7B68EE;

    private static final int MAX_LABEL_LENGTH = 128;

    private LocateService() {
    }

    /**
     * 向网络分发器注册 C2S 节点定位请求处理器。
     */
    public static void registerNetworkHandler() {
        Ae2ToolkitNetwork.setServerLocateHandler(LocateService::handleLocatePacket);
    }

    /**
     * 处理已通过权限与 gridId 校验的 C2S LocateNodePayload。
     */
    public static void handleLocatePacket(ServerPlayer player, LocateNodePayload request, IGrid verifiedGrid) {
        locateAndHighlight(
                player,
                request.gridId(),
                verifiedGrid,
                request.dimension(),
                request.pos(),
                request.side(),
                request.label()
        );
    }

    /**
     * 在服务端核实节点、计算从控制器/根节点到目标的 BFS 路径并推送世界高亮包与聊天反馈。
     *
     * @return 目标节点存在且已成功下发高亮包时返回 true，否则返回 false。
     */
    public static boolean locateAndHighlight(
            ServerPlayer player,
            int gridId,
            IGrid grid,
            ResourceLocation dim,
            BlockPos pos,
            @Nullable Direction side,
            String label
    ) {
        GridPathFinder.PathResult result = GridPathFinder.findPathToNode(grid, dim, pos, side);
        if (!result.targetFound()) {
            player.sendSystemMessage(
                    Component.translatable(
                            "ae2toolkit.locate.node_not_found",
                            pos.getX(),
                            pos.getY(),
                            pos.getZ(),
                            dim.toString()
                    ).withStyle(ChatFormatting.RED)
            );
            return false;
        }

        String resolvedLabel = resolveDisplayLabel(grid, dim, pos, side, label);
        BlockPos immutablePos = pos.immutable();

        HighlightPayload.Target target = new HighlightPayload.Target(
                dim,
                immutablePos,
                side,
                DEFAULT_TARGET_COLOR,
                resolvedLabel
        );
        HighlightPayload payload = HighlightPayload.singleTargetWithPath(
                target,
                result.dimension(),
                result.points(),
                DEFAULT_PATH_COLOR,
                result.truncated()
        );
        PacketDistributor.sendToPlayer(player, payload);

        String copyCoords = immutablePos.getX() + " " + immutablePos.getY() + " " + immutablePos.getZ();
        Component copyButton = Component.translatable("ae2toolkit.locate.copy_coords")
                .withStyle(style -> style
                        .withColor(ChatFormatting.AQUA)
                        .withUnderlined(true)
                        .withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, copyCoords))
                        .withHoverEvent(new HoverEvent(
                                HoverEvent.Action.SHOW_TEXT,
                                Component.translatable("ae2toolkit.locate.copy_coords_hover", copyCoords)
                        )));

        MutableComponent message = Component.translatable(
                "ae2toolkit.locate.highlighted",
                resolvedLabel,
                dim.toString(),
                immutablePos.getX(),
                immutablePos.getY(),
                immutablePos.getZ()
        ).withStyle(ChatFormatting.GREEN)
                .append(Component.literal(" "))
                .append(copyButton);
        player.sendSystemMessage(message);

        if (result.truncated()) {
            player.sendSystemMessage(
                    Component.translatable("ae2toolkit.locate.path_truncated", GridPathFinder.MAX_PATH_POINTS)
                            .withStyle(ChatFormatting.YELLOW)
            );
        }

        Ae2Toolkit.LOGGER.debug(
                "[ae2toolkit] Located node '{}' at {} ({}) in grid #{} for {} (pathPoints={}, truncated={})",
                resolvedLabel, immutablePos.toShortString(), dim, gridId,
                player.getGameProfile().getName(), result.points().size(), result.truncated()
        );
        return true;
    }

    private static String resolveDisplayLabel(
            IGrid grid,
            ResourceLocation dim,
            BlockPos pos,
            @Nullable Direction side,
            @Nullable String requestedLabel
    ) {
        if (requestedLabel != null && !requestedLabel.isBlank()) {
            return truncateLabel(requestedLabel.trim());
        }
        Optional<IGridNode> nodeOpt = GridPathFinder.locateNodeInGrid(grid, dim, pos, side);
        if (nodeOpt.isPresent()) {
            IGridNode node = nodeOpt.get();
            Optional<Component> customName = Ae2GridAccess.getNodeCustomName(node);
            if (customName.isPresent()) {
                String name = customName.get().getString().trim();
                if (!name.isEmpty()) {
                    return truncateLabel(name);
                }
            }
            Item visualItem = Ae2GridAccess.getNodeVisualItem(node);
            if (visualItem != Items.AIR) {
                String desc = visualItem.getDescription().getString().trim();
                if (!desc.isEmpty()) {
                    return truncateLabel(desc);
                }
            }
        }
        return pos.getX() + "," + pos.getY() + "," + pos.getZ();
    }

    private static String truncateLabel(String label) {
        return label.length() > MAX_LABEL_LENGTH ? label.substring(0, MAX_LABEL_LENGTH) : label;
    }
}
