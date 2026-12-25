package com.ae2toolkit.item;

import com.ae2toolkit.Ae2Toolkit;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * AE2 Toolkit 物品与创造模式标签页注册。
 */
public final class ModItems {
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(Ae2Toolkit.MOD_ID);
    public static final DeferredRegister<CreativeModeTab> CREATIVE_TABS =
            DeferredRegister.create(Registries.CREATIVE_MODE_TAB, Ae2Toolkit.MOD_ID);

    public static final DeferredItem<DiagnosticToolItem> DIAGNOSTIC_TOOL = ITEMS.register(
            "diagnostic_tool",
            () -> new DiagnosticToolItem(new Item.Properties().stacksTo(1))
    );

    public static final DeferredItem<MultiblockBuilderItem> MULTIBLOCK_BUILDER = ITEMS.register(
            "multiblock_builder",
            () -> new MultiblockBuilderItem(new Item.Properties().stacksTo(1))
    );

    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> AE2TOOLKIT_TAB = CREATIVE_TABS.register(
            "main",
            () -> CreativeModeTab.builder()
                    .title(Component.translatable("itemGroup.ae2toolkit"))
                    .icon(() -> DIAGNOSTIC_TOOL.get().getDefaultInstance())
                    .displayItems((params, output) -> {
                        output.accept(DIAGNOSTIC_TOOL.get());
                        output.accept(MULTIBLOCK_BUILDER.get());
                    })
                    .build()
    );

    private ModItems() {
    }

    public static void register(IEventBus modEventBus) {
        ITEMS.register(modEventBus);
        CREATIVE_TABS.register(modEventBus);
        modEventBus.addListener(ModItems::onBuildCreativeTab);
    }

    private static void onBuildCreativeTab(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.TOOLS_AND_UTILITIES) {
            event.accept(DIAGNOSTIC_TOOL.get());
            event.accept(MULTIBLOCK_BUILDER.get());
        }
    }
}
