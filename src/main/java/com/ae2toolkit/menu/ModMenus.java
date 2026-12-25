package com.ae2toolkit.menu;

import com.ae2toolkit.Ae2Toolkit;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.inventory.MenuType;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * AE2 Toolkit 服务端/客户端容器菜单注册（多方块搭建器工具库）。
 */
public final class ModMenus {
    public static final DeferredRegister<MenuType<?>> MENUS =
            DeferredRegister.create(Registries.MENU, Ae2Toolkit.MOD_ID);

    public static final DeferredHolder<MenuType<?>, MenuType<BuilderVaultMenu>> BUILDER_VAULT =
            MENUS.register("builder_vault", () -> IMenuTypeExtension.create(BuilderVaultMenu::fromNetwork));

    private ModMenus() {
    }

    public static void register(IEventBus modEventBus) {
        MENUS.register(modEventBus);
    }
}
