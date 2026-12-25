package com.ae2toolkit.network;

import appeng.api.networking.IGrid;
import com.ae2toolkit.Ae2Toolkit;
import com.ae2toolkit.core.grid.GridRegistry;
import com.ae2toolkit.core.perm.Permissions;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import org.jetbrains.annotations.Nullable;

/**
 * AE2 Toolkit 网络协议注册与权限复核分发器（NeoForge 1.21.1 CustomPacketPayload）。
 * 客户端接收逻辑通过回调注入，避免公共代码引用任何客户端类。
 */
public final class Ae2ToolkitNetwork {
    private static final String PROTOCOL_VERSION = "1";

    /**
     * 服务端已通过权限校验的请求处理器。
     */
    @FunctionalInterface
    public interface ServerRequestHandler {
        void handle(ServerPlayer player, RequestPayload request, @Nullable IGrid verifiedGrid);
    }

    /**
     * 服务端已通过权限校验的节点定位请求处理器。
     */
    @FunctionalInterface
    public interface ServerLocateHandler {
        void handle(ServerPlayer player, LocateNodePayload request, IGrid verifiedGrid);
    }

    /**
     * 服务端已通过权限校验的合成诊断操作处理器。
     */
    @FunctionalInterface
    public interface ServerCraftActionHandler {
        void handle(ServerPlayer player, CraftActionPayload request, IGrid verifiedGrid);
    }

    /**
     * 服务端已通过基础查看权限校验的 P2P 操作处理器（修改类操作在处理器内再复核 canModify）。
     */
    @FunctionalInterface
    public interface ServerP2PActionHandler {
        void handle(ServerPlayer player, P2PActionPayload request, IGrid verifiedGrid);
    }

    /**
     * 服务端已通过基础查看权限校验的样板审计/替换操作处理器（修改类操作在处理器内再复核 canModify）。
     */
    @FunctionalInterface
    public interface ServerPatternActionHandler {
        void handle(ServerPlayer player, PatternActionPayload request, IGrid verifiedGrid);
    }

    @FunctionalInterface
    public interface ServerMachineDetailHandler {
        void handle(ServerPlayer player, RequestMachineDetailPayload request);
    }

    @FunctionalInterface
    public interface ServerBuilderActionHandler {
        void handle(ServerPlayer player, BuilderActionPayload request);
    }

    @FunctionalInterface
    public interface ServerDismantleActionHandler {
        void handle(ServerPlayer player, DismantleActionPayload request);
    }

    private static final Map<RequestKind, ServerRequestHandler> SERVER_HANDLERS = new EnumMap<>(RequestKind.class);
    private static volatile @Nullable ServerLocateHandler serverLocateHandler;
    private static volatile @Nullable ServerCraftActionHandler serverCraftActionHandler;
    private static volatile @Nullable ServerP2PActionHandler serverP2PActionHandler;
    private static volatile @Nullable ServerPatternActionHandler serverPatternActionHandler;
    private static volatile @Nullable ServerMachineDetailHandler serverMachineDetailHandler;
    private static volatile @Nullable ServerBuilderActionHandler serverBuilderActionHandler;
    private static volatile @Nullable ServerDismantleActionHandler serverDismantleActionHandler;
    private static volatile Consumer<PagedSnapshotPayload> clientSnapshotReceiver = payload -> {
    };
    private static volatile Consumer<OpenDiagnosticScreenPayload> clientOpenScreenReceiver = payload -> {
    };
    private static volatile Consumer<HighlightPayload> clientHighlightReceiver = payload -> {
    };
    private static volatile Consumer<MachineDetailPayload> clientMachineDetailReceiver = payload -> {
    };
    private static volatile Consumer<OpenBuilderScreenPayload> clientOpenBuilderReceiver = payload -> {
    };
    private static volatile Consumer<BuilderStockPayload> clientBuilderStockReceiver = payload -> {
    };
    private static volatile Consumer<OpenDismantleScreenPayload> clientOpenDismantleReceiver = payload -> {
    };

    private Ae2ToolkitNetwork() {
    }

    /**
     * 在 RegisterPayloadHandlersEvent 中注册所有 C2S / S2C 载荷。
     */
    public static void registerPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar(PROTOCOL_VERSION);
        registrar.playToServer(
                RequestPayload.TYPE,
                RequestPayload.STREAM_CODEC,
                Ae2ToolkitNetwork::handleRequestOnServer
        );
        registrar.playToServer(
                LocateNodePayload.TYPE,
                LocateNodePayload.STREAM_CODEC,
                Ae2ToolkitNetwork::handleLocateOnServer
        );
        registrar.playToServer(
                CraftActionPayload.TYPE,
                CraftActionPayload.STREAM_CODEC,
                Ae2ToolkitNetwork::handleCraftActionOnServer
        );
        registrar.playToServer(
                P2PActionPayload.TYPE,
                P2PActionPayload.STREAM_CODEC,
                Ae2ToolkitNetwork::handleP2PActionOnServer
        );
        registrar.playToServer(
                PatternActionPayload.TYPE,
                PatternActionPayload.STREAM_CODEC,
                Ae2ToolkitNetwork::handlePatternActionOnServer
        );
        registrar.playToServer(
                RequestMachineDetailPayload.TYPE,
                RequestMachineDetailPayload.STREAM_CODEC,
                Ae2ToolkitNetwork::handleMachineDetailOnServer
        );
        registrar.playToServer(
                BuilderActionPayload.TYPE,
                BuilderActionPayload.STREAM_CODEC,
                Ae2ToolkitNetwork::handleBuilderActionOnServer
        );
        registrar.playToServer(
                DismantleActionPayload.TYPE,
                DismantleActionPayload.STREAM_CODEC,
                Ae2ToolkitNetwork::handleDismantleActionOnServer
        );
        registrar.playToClient(
                PagedSnapshotPayload.TYPE,
                PagedSnapshotPayload.STREAM_CODEC,
                Ae2ToolkitNetwork::handleSnapshotOnClient
        );
        registrar.playToClient(
                OpenDiagnosticScreenPayload.TYPE,
                OpenDiagnosticScreenPayload.STREAM_CODEC,
                Ae2ToolkitNetwork::handleOpenScreenOnClient
        );
        registrar.playToClient(
                HighlightPayload.TYPE,
                HighlightPayload.STREAM_CODEC,
                Ae2ToolkitNetwork::handleHighlightOnClient
        );
        registrar.playToClient(
                MachineDetailPayload.TYPE,
                MachineDetailPayload.STREAM_CODEC,
                Ae2ToolkitNetwork::handleMachineDetailOnClient
        );
        registrar.playToClient(
                OpenBuilderScreenPayload.TYPE,
                OpenBuilderScreenPayload.STREAM_CODEC,
                Ae2ToolkitNetwork::handleOpenBuilderOnClient
        );
        registrar.playToClient(
                BuilderStockPayload.TYPE,
                BuilderStockPayload.STREAM_CODEC,
                Ae2ToolkitNetwork::handleBuilderStockOnClient
        );
        registrar.playToClient(
                OpenDismantleScreenPayload.TYPE,
                OpenDismantleScreenPayload.STREAM_CODEC,
                Ae2ToolkitNetwork::handleOpenDismantleOnClient
        );
        Ae2Toolkit.LOGGER.debug("[ae2toolkit] Registered network payloads (protocol v{})", PROTOCOL_VERSION);
    }

    /**
     * 注册服务端请求处理器（由各功能模块在初始化时绑定）。
     */
    public static void registerServerHandler(RequestKind kind, ServerRequestHandler handler) {
        SERVER_HANDLERS.put(kind, handler);
    }

    /**
     * 注册服务端节点定位处理器。
     */
    public static void setServerLocateHandler(ServerLocateHandler handler) {
        serverLocateHandler = handler;
    }

    /**
     * 注册服务端合成诊断操作处理器。
     */
    public static void setServerCraftActionHandler(ServerCraftActionHandler handler) {
        serverCraftActionHandler = handler;
    }

    /**
     * 注册服务端 P2P 操作处理器。
     */
    public static void setServerP2PActionHandler(ServerP2PActionHandler handler) {
        serverP2PActionHandler = handler;
    }

    /**
     * 注册服务端样板审计/替换操作处理器。
     */
    public static void setServerPatternActionHandler(ServerPatternActionHandler handler) {
        serverPatternActionHandler = handler;
    }

    public static void setServerMachineDetailHandler(ServerMachineDetailHandler handler) {
        serverMachineDetailHandler = handler;
    }

    public static void setServerBuilderActionHandler(ServerBuilderActionHandler handler) {
        serverBuilderActionHandler = handler;
    }

    public static void setServerDismantleActionHandler(ServerDismantleActionHandler handler) {
        serverDismantleActionHandler = handler;
    }

    /**
     * 由客户端入口（Dist.CLIENT）注册 S2C 快照接收回调。
     */
    public static void setClientSnapshotReceiver(Consumer<PagedSnapshotPayload> receiver) {
        clientSnapshotReceiver = receiver != null ? receiver : payload -> {
        };
    }

    /**
     * 由客户端入口（Dist.CLIENT）注册 S2C 打开界面回调。
     */
    public static void setClientOpenScreenReceiver(Consumer<OpenDiagnosticScreenPayload> receiver) {
        clientOpenScreenReceiver = receiver != null ? receiver : payload -> {
        };
    }

    /**
     * 由客户端入口（Dist.CLIENT）注册 S2C 世界高亮回调。
     */
    public static void setClientHighlightReceiver(Consumer<HighlightPayload> receiver) {
        clientHighlightReceiver = receiver != null ? receiver : payload -> {
        };
    }

    public static void setClientMachineDetailReceiver(Consumer<MachineDetailPayload> receiver) {
        clientMachineDetailReceiver = receiver != null ? receiver : payload -> {
        };
    }

    public static void setClientOpenBuilderReceiver(Consumer<OpenBuilderScreenPayload> receiver) {
        clientOpenBuilderReceiver = receiver != null ? receiver : payload -> {
        };
    }

    public static void setClientBuilderStockReceiver(Consumer<BuilderStockPayload> receiver) {
        clientBuilderStockReceiver = receiver != null ? receiver : payload -> {
        };
    }

    public static void setClientOpenDismantleReceiver(Consumer<OpenDismantleScreenPayload> receiver) {
        clientOpenDismantleReceiver = receiver != null ? receiver : payload -> {
        };
    }

    private static void handleRequestOnServer(RequestPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            if (payload.page() < 0) {
                Ae2Toolkit.LOGGER.debug("[ae2toolkit] Rejected invalid negative page from {}", player.getGameProfile().getName());
                return;
            }

            // 权限与网络存在性复核钩子：绝不信任客户端传入的 gridId
            IGrid verifiedGrid = null;
            if (payload.kind() != RequestKind.GRID_LIST && payload.kind() != RequestKind.UNSUBSCRIBE) {
                if (payload.gridId() < 0) {
                    if (!Permissions.canViewAll(player)) {
                        player.sendSystemMessage(Component.translatable("ae2toolkit.command.no_permission"));
                        return;
                    }
                } else {
                    Optional<IGrid> gridOpt = GridRegistry.getInstance().getGridById(payload.gridId());
                    if (gridOpt.isEmpty()) {
                        player.sendSystemMessage(Component.translatable("ae2toolkit.network.grid_not_found", payload.gridId()));
                        return;
                    }
                    IGrid grid = gridOpt.get();
                    if (!Permissions.canView(player, grid)) {
                        player.sendSystemMessage(Component.translatable("ae2toolkit.command.no_permission"));
                        return;
                    }
                    verifiedGrid = grid;
                }
            }

            ServerRequestHandler handler = SERVER_HANDLERS.get(payload.kind());
            if (handler != null) {
                handler.handle(player, payload, verifiedGrid);
            } else {
                Ae2Toolkit.LOGGER.debug("[ae2toolkit] No handler registered yet for RequestKind={}", payload.kind());
            }
        });
    }

    private static void handleLocateOnServer(LocateNodePayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            Optional<IGrid> gridOpt = GridRegistry.getInstance().getGridById(payload.gridId());
            if (gridOpt.isEmpty()) {
                player.sendSystemMessage(Component.translatable("ae2toolkit.network.grid_not_found", payload.gridId()));
                return;
            }
            IGrid grid = gridOpt.get();
            if (!Permissions.canView(player, grid)) {
                player.sendSystemMessage(Component.translatable("ae2toolkit.command.no_permission"));
                return;
            }
            ServerLocateHandler handler = serverLocateHandler;
            if (handler != null) {
                handler.handle(player, payload, grid);
            }
        });
    }

    private static void handleCraftActionOnServer(CraftActionPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            Optional<IGrid> gridOpt = GridRegistry.getInstance().getGridById(payload.gridId());
            if (gridOpt.isEmpty()) {
                player.sendSystemMessage(Component.translatable("ae2toolkit.network.grid_not_found", payload.gridId()));
                return;
            }
            IGrid grid = gridOpt.get();
            if (!Permissions.canView(player, grid)) {
                player.sendSystemMessage(Component.translatable("ae2toolkit.command.no_permission"));
                return;
            }
            ServerCraftActionHandler handler = serverCraftActionHandler;
            if (handler != null) {
                handler.handle(player, payload, grid);
            }
        });
    }

    private static void handleP2PActionOnServer(P2PActionPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            Optional<IGrid> gridOpt = GridRegistry.getInstance().getGridById(payload.gridId());
            if (gridOpt.isEmpty()) {
                player.sendSystemMessage(Component.translatable("ae2toolkit.network.grid_not_found", payload.gridId()));
                return;
            }
            IGrid grid = gridOpt.get();
            if (!Permissions.canView(player, grid)) {
                player.sendSystemMessage(Component.translatable("ae2toolkit.command.no_permission"));
                return;
            }
            ServerP2PActionHandler handler = serverP2PActionHandler;
            if (handler != null) {
                handler.handle(player, payload, grid);
            }
        });
    }

    private static void handlePatternActionOnServer(PatternActionPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            Optional<IGrid> gridOpt = GridRegistry.getInstance().getGridById(payload.gridId());
            if (gridOpt.isEmpty()) {
                player.sendSystemMessage(Component.translatable("ae2toolkit.network.grid_not_found", payload.gridId()));
                return;
            }
            IGrid grid = gridOpt.get();
            if (!Permissions.canView(player, grid)) {
                player.sendSystemMessage(Component.translatable("ae2toolkit.command.no_permission"));
                return;
            }
            ServerPatternActionHandler handler = serverPatternActionHandler;
            if (handler != null) {
                handler.handle(player, payload, grid);
            }
        });
    }

    private static void handleSnapshotOnClient(PagedSnapshotPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> clientSnapshotReceiver.accept(payload));
    }

    private static void handleOpenScreenOnClient(OpenDiagnosticScreenPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> clientOpenScreenReceiver.accept(payload));
    }

    private static void handleHighlightOnClient(HighlightPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> clientHighlightReceiver.accept(payload));
    }

    private static void handleMachineDetailOnServer(RequestMachineDetailPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            ServerMachineDetailHandler handler = serverMachineDetailHandler;
            if (handler != null) {
                handler.handle(player, payload);
            }
        });
    }

    private static void handleMachineDetailOnClient(MachineDetailPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> clientMachineDetailReceiver.accept(payload));
    }

    private static void handleBuilderActionOnServer(BuilderActionPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            ServerBuilderActionHandler handler = serverBuilderActionHandler;
            if (handler != null) {
                handler.handle(player, payload);
            }
        });
    }

    private static void handleOpenBuilderOnClient(OpenBuilderScreenPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> clientOpenBuilderReceiver.accept(payload));
    }

    private static void handleBuilderStockOnClient(BuilderStockPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> clientBuilderStockReceiver.accept(payload));
    }

    private static void handleDismantleActionOnServer(DismantleActionPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            ServerDismantleActionHandler handler = serverDismantleActionHandler;
            if (handler != null) {
                handler.handle(player, payload);
            }
        });
    }

    private static void handleOpenDismantleOnClient(OpenDismantleScreenPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> clientOpenDismantleReceiver.accept(payload));
    }
}
