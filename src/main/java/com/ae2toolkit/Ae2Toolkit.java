package com.ae2toolkit;

import com.ae2toolkit.command.Ae2ToolkitCommand;
import com.ae2toolkit.compat.CompatBootstrap;
import com.ae2toolkit.config.Ae2ToolkitClientConfig;
import com.ae2toolkit.config.Ae2ToolkitConfig;
import com.ae2toolkit.core.budget.TickBudget;
import com.ae2toolkit.core.grid.GridRegistry;
import com.ae2toolkit.core.grid.LocateService;
import com.ae2toolkit.core.snapshot.SnapshotSubscriptionManager;
import com.ae2toolkit.debug.StressNetworkBuilder;
import com.ae2toolkit.item.ModDataComponents;
import com.ae2toolkit.item.ModItems;
import com.ae2toolkit.item.MultiblockBuilderItem;
import com.ae2toolkit.menu.ModMenus;
import com.ae2toolkit.module.builder.MultiblockBuilderService;
import com.ae2toolkit.module.builder.MultiblockCatalog;
import com.ae2toolkit.module.builder.MultiblockDismantleService;
import com.ae2toolkit.module.craft.CraftWatcher;
import com.ae2toolkit.module.health.BlockEntityProfiler;
import com.ae2toolkit.module.health.IoCounters;
import com.ae2toolkit.module.health.MachineInspector;
import com.ae2toolkit.module.health.MixinHookStatus;
import com.ae2toolkit.module.health.ReportSessionManager;
import com.ae2toolkit.module.health.TickCollector;
import com.ae2toolkit.module.p2p.P2PScanner;
import com.ae2toolkit.module.pattern.BatchReplaceOp;
import com.ae2toolkit.module.pattern.PatternIndex;
import com.ae2toolkit.network.Ae2ToolkitNetwork;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * AE2 Toolkit（AE2 通用工具箱）模组入口类。
 */
@Mod(Ae2Toolkit.MOD_ID)
public final class Ae2Toolkit {
    public static final String MOD_ID = "ae2toolkit";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    public Ae2Toolkit(IEventBus modEventBus, ModContainer modContainer) {
        LOGGER.info("[ae2toolkit] AE2 Toolkit initializing (NeoForge 1.21.1 / AE2 diagnostic suite)");

        // 1. 物品、数据组件、容器菜单、创造模式标签页与服务端配置注册
        ModDataComponents.register(modEventBus);
        ModItems.register(modEventBus);
        ModMenus.register(modEventBus);
        modEventBus.addListener(this::onCommonSetup);
        modContainer.registerConfig(ModConfig.Type.SERVER, Ae2ToolkitConfig.SPEC);
        modContainer.registerConfig(ModConfig.Type.CLIENT, Ae2ToolkitClientConfig.SPEC);
        modEventBus.addListener(this::onConfigLoading);
        modEventBus.addListener(this::onConfigReloading);

        // 2. 网络载荷与服务端处理器注册
        modEventBus.addListener(Ae2ToolkitNetwork::registerPayloads);
        SnapshotSubscriptionManager.getInstance().registerNetworkHandlers();
        LocateService.registerNetworkHandler();
        CraftWatcher.getInstance().registerNetworkHandlers();
        P2PScanner.getInstance().registerNetworkHandlers();
        Ae2ToolkitNetwork.setServerPatternActionHandler(BatchReplaceOp.getInstance()::handleAction);
        MachineInspector.registerNetworkHandler();
        MultiblockBuilderService.registerNetworkHandler();
        MultiblockDismantleService.registerNetworkHandler();

        // 2.5 可选附属兼容（全部以 ModList.get().isLoaded 隔离）
        CompatBootstrap.init(modEventBus);

        // 3. 绑定自检指标与高频需求联动
        Ae2ToolkitCommand.setSelfStatsSuppliers(
                IoCounters::getTrackedNodeCount,
                SnapshotSubscriptionManager.getInstance()::getActiveSubscriptionCount
        );
        TickCollector.getInstance().setHighDemandSupplier(() ->
                SnapshotSubscriptionManager.getInstance().hasActiveSubscribers()
                        || ReportSessionManager.getInstance().hasActiveReports()
        );

        // 4. 服务端生命周期与命令事件
        NeoForge.EVENT_BUS.addListener(this::onRegisterCommands);
        NeoForge.EVENT_BUS.addListener(this::onServerStarting);
        NeoForge.EVENT_BUS.addListener(this::onServerTickPost);
        NeoForge.EVENT_BUS.addListener(this::onPlayerLoggedOut);
        NeoForge.EVENT_BUS.addListener(this::onServerStopping);
    }

    private void onCommonSetup(FMLCommonSetupEvent event) {
        event.enqueueWork(MultiblockBuilderItem::registerGridLinkable);
    }

    private void onConfigLoading(ModConfigEvent.Loading event) {
        if (event.getConfig().getSpec() == Ae2ToolkitConfig.SPEC) {
            IoCounters.setEnabled(Ae2ToolkitConfig.isEnableIoCounters());
        }
    }

    private void onConfigReloading(ModConfigEvent.Reloading event) {
        if (event.getConfig().getSpec() == Ae2ToolkitConfig.SPEC) {
            IoCounters.setEnabled(Ae2ToolkitConfig.isEnableIoCounters());
            LOGGER.info("[ae2toolkit] Config reloaded: enableIoCounters={}", IoCounters.isEnabled());
        }
    }

    private void onRegisterCommands(RegisterCommandsEvent event) {
        Ae2ToolkitCommand.register(event.getDispatcher());
    }

    private void onServerStarting(ServerStartingEvent event) {
        IoCounters.setEnabled(Ae2ToolkitConfig.isEnableIoCounters());
        MixinHookStatus.logStartupSummaryOnce();
        TickBudget budget = TickBudget.getInstance();
        TickCollector.getInstance().registerOnBudget(budget);
        SnapshotSubscriptionManager.getInstance().onServerStarting(event.getServer(), budget);
        ReportSessionManager.getInstance().onServerStarting(event.getServer(), budget);
        CraftWatcher.getInstance().onServerStarting(event.getServer(), budget);
    }

    private void onServerTickPost(ServerTickEvent.Post event) {
        TickBudget.getInstance().onServerTickPost();
    }

    private void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() != null) {
            SnapshotSubscriptionManager.getInstance().onPlayerLoggedOut(event.getEntity().getUUID());
        }
    }

    private void onServerStopping(ServerStoppingEvent event) {
        TickBudget.getInstance().resetOnServerStop();
        TickCollector.getInstance().clearOnServerStop();
        SnapshotSubscriptionManager.getInstance().clearOnServerStop();
        ReportSessionManager.getInstance().clearOnServerStop();
        CraftWatcher.getInstance().clearOnServerStop();
        PatternIndex.getInstance().clearOnServerStop();
        BatchReplaceOp.getInstance().clearOnServerStop();
        StressNetworkBuilder.clearOnServerStop();
        IoCounters.clearOnServerStop();
        BlockEntityProfiler.clearOnServerStop();
        MultiblockCatalog.invalidate();
        GridRegistry.getInstance().clearOnServerStop();
    }
}
