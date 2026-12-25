package com.ae2toolkit.compat.jade;

import com.ae2toolkit.Ae2Toolkit;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import snownee.jade.api.IWailaClientRegistration;
import snownee.jade.api.IWailaCommonRegistration;
import snownee.jade.api.IWailaPlugin;
import snownee.jade.api.WailaPlugin;

/**
 * Jade（jade）可选集成插件：
 * - 仅由 Jade 自身通过 NeoForge @WailaPlugin 注解扫描加载；
 * - AE2 Toolkit 非 Jade 代码绝不直接引用本类，因此未安装 Jade 时零 ClassNotFoundException 风险。
 */
@WailaPlugin
public final class Ae2ToolkitJadePlugin implements IWailaPlugin {
    public static final ResourceLocation UID =
            ResourceLocation.fromNamespaceAndPath(Ae2Toolkit.MOD_ID, "node_diagnostics");

    @Override
    public void register(IWailaCommonRegistration registration) {
        registration.registerBlockDataProvider(Ae2ToolkitBlockDataProvider.INSTANCE, BlockEntity.class);
    }

    @Override
    public void registerClient(IWailaClientRegistration registration) {
        registration.registerBlockComponent(Ae2ToolkitBlockComponentProvider.INSTANCE, Block.class);
    }
}
