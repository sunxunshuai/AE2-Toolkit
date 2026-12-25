package com.ae2toolkit.client;

import com.ae2toolkit.Ae2Toolkit;
import com.ae2toolkit.client.render.MultiblockBuilderItemRenderer;
import com.ae2toolkit.client.render.MultiblockProjectionManager;
import com.ae2toolkit.client.render.WorldHighlighter;
import com.ae2toolkit.client.screen.BuilderVaultScreen;
import com.ae2toolkit.client.screen.DiagnosticScreen;
import com.ae2toolkit.client.screen.DiagnosticTheme;
import com.ae2toolkit.client.screen.DismantleConfirmScreen;
import com.ae2toolkit.client.screen.GridListScreen;
import com.ae2toolkit.client.screen.MachineDetailScreen;
import com.ae2toolkit.client.screen.MultiblockBuilderScreen;
import com.ae2toolkit.config.Ae2ToolkitClientConfig;
import com.ae2toolkit.item.ModItems;
import com.ae2toolkit.menu.ModMenus;
import com.ae2toolkit.core.grid.GridSummary;
import com.ae2toolkit.core.snapshot.GridSnapshotHeader;
import com.ae2toolkit.core.snapshot.GridSummaryCodec;
import com.ae2toolkit.core.snapshot.NodeSnapshot;
import com.ae2toolkit.module.builder.MultiblockCatalog;
import com.ae2toolkit.module.craft.CraftCpuSnapshot;
import com.ae2toolkit.module.craft.CraftSnapshotCodec;
import com.ae2toolkit.module.p2p.P2PGroupSnapshot;
import com.ae2toolkit.module.p2p.P2PSnapshotCodec;
import com.ae2toolkit.module.pattern.BatchReplaceCodec;
import com.ae2toolkit.module.pattern.DependencyQueryResult;
import com.ae2toolkit.module.pattern.DryRunPreview;
import com.ae2toolkit.module.pattern.PatternEntrySnapshot;
import com.ae2toolkit.module.pattern.PatternSnapshotCodec;
import com.ae2toolkit.network.BuilderStockPayload;
import com.ae2toolkit.network.MachineDetailPayload;
import com.ae2toolkit.network.Ae2ToolkitNetwork;
import com.ae2toolkit.network.OpenBuilderScreenPayload;
import com.ae2toolkit.network.OpenDiagnosticScreenPayload;
import com.ae2toolkit.network.PagedSnapshotCodec;
import com.ae2toolkit.network.PagedSnapshotPayload;
import com.ae2toolkit.network.RequestKind;
import com.ae2toolkit.network.RequestPayload;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/**
 * 客户端专属入口（严格通过 Dist.CLIENT 隔离，专用服绝不加载本类）。
 */
@EventBusSubscriber(modid = Ae2Toolkit.MOD_ID, value = Dist.CLIENT)
public final class Ae2ToolkitClient {
    private static final AtomicInteger REQUEST_ID_GEN = new AtomicInteger(1);
    private static final Map<RequestKind, Integer> LATEST_REQUEST_ID = new EnumMap<>(RequestKind.class);

    private static volatile @Nullable GridSnapshotHeader latestHealthHeader;
    private static volatile int latestHealthNodesGridId = -1;
    private static volatile List<NodeSnapshot> latestHealthNodes = Collections.emptyList();
    private static volatile int latestHealthPage = 0;
    private static volatile int latestHealthTotalPages = 1;
    private static volatile int latestHealthTotalItems = 0;
    private static volatile List<GridSummary> latestGridList = Collections.emptyList();
    private static volatile int latestCraftGridId = -1;
    private static volatile List<CraftCpuSnapshot> latestCraftCpus = Collections.emptyList();
    private static volatile int latestP2PGridId = -1;
    private static volatile List<P2PGroupSnapshot> latestP2PGroups = Collections.emptyList();
    private static volatile int latestPatternGridId = -1;
    private static volatile List<PatternEntrySnapshot> latestPatternEntries = Collections.emptyList();
    private static volatile int latestPatternPage = 0;
    private static volatile int latestPatternTotalPages = 1;
    private static volatile int latestPatternTotalItems = 0;
    private static volatile int latestPatternDepGridId = -1;
    private static volatile @Nullable DependencyQueryResult latestPatternDependency;
    private static volatile int latestPatternPreviewGridId = -1;
    private static volatile @Nullable DryRunPreview latestPatternPreview;
    private static volatile boolean debugEchoNextSnapshot = false;
    private static final Map<String, List<NodeSnapshot>> HEALTH_GROUP_MEMBERS = new ConcurrentHashMap<>();

    public static final KeyMapping KEY_CLEAR_GUIDES = new KeyMapping(
            "key.ae2toolkit.clear_guides",
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_X,
            "key.categories.ae2toolkit"
    );
    public static final KeyMapping KEY_ROTATE_PROJECTION = new KeyMapping(
            "key.ae2toolkit.rotate_projection",
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_R,
            "key.categories.ae2toolkit"
    );

    @SubscribeEvent
    public static void onRegisterKeyMappings(RegisterKeyMappingsEvent event) {
        event.register(KEY_CLEAR_GUIDES);
        event.register(KEY_ROTATE_PROJECTION);
    }

    @SubscribeEvent
    public static void onRegisterMenuScreens(RegisterMenuScreensEvent event) {
        event.register(ModMenus.BUILDER_VAULT.get(), BuilderVaultScreen::new);
    }

    @SubscribeEvent
    public static void onRegisterAdditionalModels(ModelEvent.RegisterAdditional event) {
        event.register(MultiblockBuilderItemRenderer.BASE_MODEL);
        event.register(MultiblockBuilderItemRenderer.HOLO_MODEL);
    }

    @SubscribeEvent
    public static void onModelsBaked(ModelEvent.BakingCompleted event) {
        MultiblockProjectionManager.getInstance().invalidateMesh();
    }

    @SubscribeEvent
    public static void onRegisterClientExtensions(RegisterClientExtensionsEvent event) {
        event.registerItem(new IClientItemExtensions() {
            @Override
            public net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer getCustomRenderer() {
                return MultiblockBuilderItemRenderer.getInstance();
            }
        }, ModItems.MULTIBLOCK_BUILDER.get());
    }

    private Ae2ToolkitClient() {
    }

    @SubscribeEvent
    public static void onClientConfigLoading(ModConfigEvent.Loading event) {
        if (event.getConfig().getSpec() == Ae2ToolkitClientConfig.SPEC) {
            DiagnosticTheme.applyThemeById(Ae2ToolkitClientConfig.getUiTheme());
            MultiblockProjectionManager.getInstance().reloadOpacityFromConfig();
        }
    }

    @SubscribeEvent
    public static void onClientConfigReloading(ModConfigEvent.Reloading event) {
        if (event.getConfig().getSpec() == Ae2ToolkitClientConfig.SPEC) {
            DiagnosticTheme.applyThemeById(Ae2ToolkitClientConfig.getUiTheme());
            MultiblockProjectionManager.getInstance().reloadOpacityFromConfig();
        }
    }

    @SubscribeEvent
    public static void onClientSetup(FMLClientSetupEvent event) {
        DiagnosticTheme.applyThemeById(Ae2ToolkitClientConfig.getUiTheme());
        MultiblockProjectionManager.getInstance().reloadOpacityFromConfig();
        Ae2ToolkitNetwork.setClientSnapshotReceiver(Ae2ToolkitClient::onReceiveSnapshot);
        Ae2ToolkitNetwork.setClientOpenScreenReceiver(Ae2ToolkitClient::onOpenScreen);
        Ae2ToolkitNetwork.setClientHighlightReceiver(payload -> WorldHighlighter.getInstance().applyPayload(payload));
        Ae2ToolkitNetwork.setClientMachineDetailReceiver(Ae2ToolkitClient::onReceiveMachineDetail);
        Ae2ToolkitNetwork.setClientOpenBuilderReceiver(payload ->
                Minecraft.getInstance().setScreen(new MultiblockBuilderScreen(payload.suggestedOrigin())));
        Ae2ToolkitNetwork.setClientBuilderStockReceiver(Ae2ToolkitClient::onReceiveBuilderStock);
        Ae2ToolkitNetwork.setClientOpenDismantleReceiver(payload ->
                Minecraft.getInstance().setScreen(new DismantleConfirmScreen(payload)));
        Ae2Toolkit.LOGGER.debug("[ae2toolkit] Client receivers registered");
    }

    private static void onReceiveBuilderStock(BuilderStockPayload payload) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof MultiblockBuilderScreen builderScreen) {
            builderScreen.onStockUpdated(payload);
        }
        if (payload.buildCompleted() && Ae2ToolkitClientConfig.isAutoClearProjectionOnBuild()) {
            MultiblockProjectionManager proj = MultiblockProjectionManager.getInstance();
            if (proj.isActive()) {
                proj.clear();
                if (mc.player != null) {
                    mc.player.displayClientMessage(
                            Component.translatable("ae2toolkit.builder.msg.auto_cleared_projection")
                                    .withStyle(ChatFormatting.GRAY),
                            true
                    );
                }
            }
        }
    }

    private static void onReceiveMachineDetail(MachineDetailPayload payload) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof MachineDetailScreen detailScreen && detailScreen.matchesTarget(payload)) {
            detailScreen.updateData(payload);
        } else {
            mc.setScreen(new MachineDetailScreen(payload));
        }
    }

    public static List<NodeSnapshot> getHealthGroupMembers(int gridId, String groupKey) {
        if (groupKey == null || groupKey.isEmpty()) {
            return List.of();
        }
        return HEALTH_GROUP_MEMBERS.getOrDefault(gridId + "|" + groupKey, List.of());
    }

    private static void onOpenScreen(OpenDiagnosticScreenPayload payload) {
        Minecraft mc = Minecraft.getInstance();
        if (payload.openGridList() || payload.gridId() < 0) {
            mc.setScreen(new GridListScreen());
        } else {
            mc.setScreen(new DiagnosticScreen(payload.gridId(), payload.initialTab(), payload.selectedKey()));
        }
    }

    /**
     * 发送分页快照请求到服务端。
     */
    public static int sendRequest(RequestKind kind, int gridId, int page, String filter, String sortBy, boolean ascending) {
        int id = REQUEST_ID_GEN.getAndIncrement();
        synchronized (LATEST_REQUEST_ID) {
            LATEST_REQUEST_ID.put(kind, id);
        }
        PacketDistributor.sendToServer(new RequestPayload(id, kind, gridId, page, filter, sortBy, ascending));
        return id;
    }

    private static boolean isStaleResponse(RequestKind kind, int responseRequestId) {
        if (responseRequestId <= 0) {
            // requestId == 0 表示服务端操作后主动推送的最新快照，始终放行
            return false;
        }
        synchronized (LATEST_REQUEST_ID) {
            Integer latest = LATEST_REQUEST_ID.get(kind);
            return latest != null && responseRequestId < latest;
        }
    }

    private static void onReceiveSnapshot(PagedSnapshotPayload payload) {
        switch (payload.channel()) {
            case GridSummaryCodec.CHANNEL_HEALTH_HEADER -> {
                if (isStaleResponse(RequestKind.HEALTH_SNAPSHOT, payload.requestId())) {
                    return;
                }
                List<GridSnapshotHeader> list = PagedSnapshotCodec.decodePage(payload, GridSnapshotHeader::decode);
                if (!list.isEmpty()) {
                    GridSnapshotHeader incoming = list.get(0);
                    if (latestHealthNodesGridId != incoming.gridId()) {
                        latestHealthNodes = Collections.emptyList();
                        latestHealthNodesGridId = -1;
                    }
                    latestHealthHeader = incoming;
                    if (Minecraft.getInstance().screen instanceof DiagnosticScreen screen
                            && screen.getGridId() == incoming.gridId()) {
                        screen.onSnapshotUpdated();
                    }
                }
            }
            case GridSummaryCodec.CHANNEL_HEALTH_NODES -> {
                if (isStaleResponse(RequestKind.HEALTH_SNAPSHOT, payload.requestId())) {
                    return;
                }
                latestHealthNodesGridId = payload.gridId();
                latestHealthNodes = List.copyOf(PagedSnapshotCodec.decodePage(payload, NodeSnapshot::decode));
                latestHealthPage = payload.page();
                latestHealthTotalPages = payload.totalPages();
                latestHealthTotalItems = payload.totalItems();
                if (Minecraft.getInstance().screen instanceof DiagnosticScreen screen
                        && screen.getGridId() == payload.gridId()) {
                    screen.onSnapshotUpdated();
                }
                Ae2Toolkit.LOGGER.debug(
                        "[ae2toolkit] Received health snapshot grid={} page={}/{} items={}/{}",
                        payload.gridId(), payload.page() + 1, payload.totalPages(),
                        latestHealthNodes.size(), payload.totalItems()
                );
                if (debugEchoNextSnapshot) {
                    debugEchoNextSnapshot = false;
                    Minecraft mc = Minecraft.getInstance();
                    if (mc.player != null) {
                        mc.player.displayClientMessage(
                                Component.translatable(
                                        "ae2toolkit.client.debug.snapshot_received",
                                        payload.gridId(),
                                        payload.page() + 1,
                                        payload.totalPages(),
                                        latestHealthNodes.size(),
                                        payload.totalItems()
                                ).withStyle(ChatFormatting.GREEN),
                                false
                        );
                    }
                }
            }
            case GridSummaryCodec.CHANNEL_HEALTH_GROUP_MEMBERS -> {
                List<NodeSnapshot> members = List.copyOf(PagedSnapshotCodec.decodePage(payload, NodeSnapshot::decode));
                if (!members.isEmpty()) {
                    String gKey = members.get(0).groupKey();
                    if (gKey != null && !gKey.isEmpty()) {
                        HEALTH_GROUP_MEMBERS.put(payload.gridId() + "|" + gKey, members);
                    }
                }
                if (Minecraft.getInstance().screen instanceof DiagnosticScreen screen
                        && screen.getGridId() == payload.gridId()) {
                    screen.onSnapshotUpdated();
                }
            }
            case GridSummaryCodec.CHANNEL_GRID_LIST -> {
                if (isStaleResponse(RequestKind.GRID_LIST, payload.requestId())) {
                    return;
                }
                latestGridList = List.copyOf(PagedSnapshotCodec.decodePage(payload, GridSummaryCodec::decode));
                if (Minecraft.getInstance().screen instanceof GridListScreen screen) {
                    screen.onGridListUpdated();
                }
                Ae2Toolkit.LOGGER.debug("[ae2toolkit] Received grid list snapshot count={}", latestGridList.size());
            }
            case CraftSnapshotCodec.CHANNEL_CRAFT_CPUS -> {
                if (isStaleResponse(RequestKind.CRAFT_SNAPSHOT, payload.requestId())) {
                    return;
                }
                latestCraftGridId = payload.gridId();
                latestCraftCpus = List.copyOf(PagedSnapshotCodec.decodePage(payload, CraftSnapshotCodec::decode));
                if (Minecraft.getInstance().screen instanceof DiagnosticScreen screen
                        && screen.getGridId() == payload.gridId()) {
                    screen.onCraftSnapshotUpdated(latestCraftCpus);
                }
                Ae2Toolkit.LOGGER.debug("[ae2toolkit] Received craft snapshot grid={} cpus={}", payload.gridId(), latestCraftCpus.size());
            }
            case P2PSnapshotCodec.CHANNEL_P2P_GROUPS -> {
                if (isStaleResponse(RequestKind.P2P_SNAPSHOT, payload.requestId())) {
                    return;
                }
                latestP2PGridId = payload.gridId();
                latestP2PGroups = List.copyOf(PagedSnapshotCodec.decodePage(payload, P2PSnapshotCodec::decode));
                if (Minecraft.getInstance().screen instanceof DiagnosticScreen screen
                        && screen.getGridId() == payload.gridId()) {
                    screen.onP2PSnapshotUpdated(latestP2PGroups);
                }
                Ae2Toolkit.LOGGER.debug("[ae2toolkit] Received P2P snapshot grid={} groups={}", payload.gridId(), latestP2PGroups.size());
            }
            case PatternSnapshotCodec.CHANNEL_PATTERN_ENTRIES -> {
                if (isStaleResponse(RequestKind.PATTERN_SNAPSHOT, payload.requestId())) {
                    return;
                }
                latestPatternGridId = payload.gridId();
                latestPatternEntries = List.copyOf(PagedSnapshotCodec.decodePage(payload, PatternSnapshotCodec::decodeEntry));
                latestPatternPage = payload.page();
                latestPatternTotalPages = payload.totalPages();
                latestPatternTotalItems = payload.totalItems();
                if (Minecraft.getInstance().screen instanceof DiagnosticScreen screen
                        && screen.getGridId() == payload.gridId()) {
                    screen.onPatternEntriesUpdated(
                            latestPatternEntries, latestPatternPage, latestPatternTotalPages, latestPatternTotalItems
                    );
                }
                Ae2Toolkit.LOGGER.debug(
                        "[ae2toolkit] Received pattern snapshot grid={} page={}/{} entries={}/{}",
                        payload.gridId(), payload.page() + 1, payload.totalPages(),
                        latestPatternEntries.size(), payload.totalItems()
                );
            }
            case PatternSnapshotCodec.CHANNEL_PATTERN_DEPENDENCY -> {
                List<DependencyQueryResult> results = PagedSnapshotCodec.decodePage(payload, PatternSnapshotCodec::decodeDependencyResult);
                if (!results.isEmpty()) {
                    latestPatternDepGridId = payload.gridId();
                    latestPatternDependency = results.get(0);
                    if (Minecraft.getInstance().screen instanceof DiagnosticScreen screen
                            && screen.getGridId() == payload.gridId()) {
                        screen.onPatternDependencyUpdated(latestPatternDependency);
                    }
                    Ae2Toolkit.LOGGER.debug("[ae2toolkit] Received pattern dependency result grid={} key='{}'",
                            payload.gridId(), latestPatternDependency.queryKey());
                }
            }
            case BatchReplaceCodec.CHANNEL_PATTERN_REPLACE_PREVIEW -> {
                List<DryRunPreview> previews = PagedSnapshotCodec.decodePage(payload, BatchReplaceCodec::decodePreview);
                if (!previews.isEmpty()) {
                    latestPatternPreviewGridId = payload.gridId();
                    latestPatternPreview = previews.get(0);
                    if (Minecraft.getInstance().screen instanceof DiagnosticScreen screen
                            && screen.getGridId() == payload.gridId()) {
                        screen.onPatternReplacePreviewUpdated(latestPatternPreview);
                    }
                    Ae2Toolkit.LOGGER.debug("[ae2toolkit] Received pattern replace preview grid={} id={} replace={}",
                            payload.gridId(), latestPatternPreview.previewId(), latestPatternPreview.willReplaceCount());
                }
            }
            default -> Ae2Toolkit.LOGGER.debug("[ae2toolkit] Ignored unknown snapshot channel={}", payload.channel());
        }
    }

    @Nullable
    public static GridSnapshotHeader getLatestHealthHeader() {
        return latestHealthHeader;
    }

    public static int getLatestHealthNodesGridId() {
        return latestHealthNodesGridId;
    }

    public static List<NodeSnapshot> getLatestHealthNodes() {
        return latestHealthNodes;
    }

    public static int getLatestHealthPage() {
        return latestHealthPage;
    }

    public static int getLatestHealthTotalPages() {
        return latestHealthTotalPages;
    }

    public static int getLatestHealthTotalItems() {
        return latestHealthTotalItems;
    }

    public static List<GridSummary> getLatestGridList() {
        return latestGridList;
    }

    public static int getLatestCraftGridId() {
        return latestCraftGridId;
    }

    public static List<CraftCpuSnapshot> getLatestCraftCpus() {
        return latestCraftCpus;
    }

    public static int getLatestP2PGridId() {
        return latestP2PGridId;
    }

    public static List<P2PGroupSnapshot> getLatestP2PGroups() {
        return latestP2PGroups;
    }

    public static int getLatestPatternGridId() {
        return latestPatternGridId;
    }

    public static List<PatternEntrySnapshot> getLatestPatternEntries() {
        return latestPatternEntries;
    }

    public static int getLatestPatternPage() {
        return latestPatternPage;
    }

    public static int getLatestPatternTotalPages() {
        return latestPatternTotalPages;
    }

    public static int getLatestPatternTotalItems() {
        return latestPatternTotalItems;
    }

    public static int getLatestPatternDepGridId() {
        return latestPatternDepGridId;
    }

    @Nullable
    public static DependencyQueryResult getLatestPatternDependency() {
        return latestPatternDependency;
    }

    public static int getLatestPatternPreviewGridId() {
        return latestPatternPreviewGridId;
    }

    @Nullable
    public static DryRunPreview getLatestPatternPreview() {
        return latestPatternPreview;
    }

    @SubscribeEvent
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        WorldHighlighter.getInstance().onRenderLevel(event);
        MultiblockProjectionManager.getInstance().onRenderLevel(event);
    }

    @SubscribeEvent
    public static void onClientTickPost(ClientTickEvent.Post event) {
        String clearKeyName = KEY_CLEAR_GUIDES.getTranslatedKeyMessage().getString();
        String rotateKeyName = KEY_ROTATE_PROJECTION.getTranslatedKeyMessage().getString();
        WorldHighlighter.setClearKeyHint(clearKeyName);
        MultiblockProjectionManager.getInstance().setKeyHints(clearKeyName, rotateKeyName);
        WorldHighlighter.getInstance().onClientTick(event);
        while (KEY_CLEAR_GUIDES.consumeClick()) {
            boolean clearedAny = false;
            if (WorldHighlighter.getInstance().isActive()) {
                WorldHighlighter.getInstance().clear();
                clearedAny = true;
            }
            if (MultiblockProjectionManager.getInstance().isActive()) {
                MultiblockProjectionManager.getInstance().clear();
                clearedAny = true;
            }
            if (clearedAny) {
                Minecraft mc = Minecraft.getInstance();
                if (mc.player != null) {
                    mc.player.displayClientMessage(
                            Component.translatable("ae2toolkit.highlight.cleared").withStyle(ChatFormatting.GRAY),
                            true
                    );
                }
            }
        }
        while (KEY_ROTATE_PROJECTION.consumeClick()) {
            if (MultiblockProjectionManager.getInstance().isActive()) {
                MultiblockProjectionManager.getInstance().rotateClockwise();
                Minecraft mc = Minecraft.getInstance();
                if (mc.player != null) {
                    mc.player.displayClientMessage(
                            Component.translatable("ae2toolkit.builder.msg.rotated").withStyle(ChatFormatting.WHITE),
                            true
                    );
                }
            }
        }
    }

    @SubscribeEvent
    public static void onMouseScrolling(InputEvent.MouseScrollingEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen != null || mc.player == null || mc.level == null) {
            return;
        }
        MultiblockProjectionManager proj = MultiblockProjectionManager.getInstance();
        if (!proj.isActive()) {
            return;
        }
        // 按住 Alt 键 + 鼠标滚轮：沿玩家当前 3D 视角朝向（东南西北/上下）微调投影位置（加按 Shift 每次移动 5 格）
        if (!Screen.hasAltDown()) {
            return;
        }
        double delta = event.getScrollDeltaY();
        if (delta == 0.0) {
            return;
        }
        event.setCanceled(true);
        Direction lookDir = Direction.orderedByNearest(mc.player)[0];
        Direction moveDir = delta > 0.0 ? lookDir : lookDir.getOpposite();
        int step = Screen.hasShiftDown() ? 5 : 1;
        BlockPos newPos = proj.nudgeOrigin(
                moveDir.getStepX() * step,
                moveDir.getStepY() * step,
                moveDir.getStepZ() * step
        );
        if (newPos != null) {
            String dirLabel = switch (moveDir) {
                case NORTH -> "北(-Z)";
                case SOUTH -> "南(+Z)";
                case WEST -> "西(-X)";
                case EAST -> "东(+X)";
                case UP -> "上(+Y)";
                case DOWN -> "下(-Y)";
            };
            mc.player.displayClientMessage(Component.translatable(
                    "ae2toolkit.builder.msg.nudged",
                    dirLabel,
                    step,
                    newPos.toShortString()
            ).withStyle(ChatFormatting.WHITE), true);
        }
    }

    @SubscribeEvent
    public static void onRenderGuiPost(RenderGuiEvent.Post event) {
        WorldHighlighter.getInstance().onRenderGui(event);
        MultiblockProjectionManager.getInstance().onRenderGui(event);
    }

    @SubscribeEvent
    public static void onClientLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        WorldHighlighter.getInstance().onDisconnect();
        MultiblockProjectionManager.getInstance().clear();
        MultiblockCatalog.invalidate();
        synchronized (LATEST_REQUEST_ID) {
            LATEST_REQUEST_ID.clear();
        }
        latestHealthHeader = null;
        latestHealthNodesGridId = -1;
        latestHealthNodes = Collections.emptyList();
        HEALTH_GROUP_MEMBERS.clear();
        latestGridList = Collections.emptyList();
        latestCraftGridId = -1;
        latestCraftCpus = Collections.emptyList();
        latestP2PGridId = -1;
        latestP2PGroups = Collections.emptyList();
        latestPatternGridId = -1;
        latestPatternEntries = Collections.emptyList();
        latestPatternPage = 0;
        latestPatternTotalPages = 1;
        latestPatternTotalItems = 0;
        latestPatternDepGridId = -1;
        latestPatternDependency = null;
        latestPatternPreviewGridId = -1;
        latestPatternPreview = null;
    }

    @SubscribeEvent
    public static void onRegisterClientCommands(RegisterClientCommandsEvent event) {
        event.getDispatcher().register(
                Commands.literal("ae2toolkit_client")
                        .then(Commands.literal("ping")
                                .then(Commands.argument("gridId", IntegerArgumentType.integer(0))
                                        .executes(ctx -> {
                                            int gridId = IntegerArgumentType.getInteger(ctx, "gridId");
                                            debugEchoNextSnapshot = true;
                                            sendRequest(RequestKind.HEALTH_SNAPSHOT, gridId, 0, "", "tick", false);
                                            return 1;
                                        })))
                        .then(Commands.literal("clear")
                                .executes(ctx -> {
                                    WorldHighlighter.getInstance().clear();
                                    Minecraft mc = Minecraft.getInstance();
                                    if (mc.player != null) {
                                        mc.player.displayClientMessage(
                                                Component.translatable("ae2toolkit.highlight.cleared").withStyle(ChatFormatting.GRAY),
                                                true
                                        );
                                    }
                                    return 1;
                                }))
                        .then(Commands.literal("unsub")
                                .executes(ctx -> {
                                    sendRequest(RequestKind.UNSUBSCRIBE, -1, 0, "", "", false);
                                    return 1;
                                }))
        );
    }
}
