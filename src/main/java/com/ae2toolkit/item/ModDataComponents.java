package com.ae2toolkit.item;

import com.ae2toolkit.Ae2Toolkit;
import com.mojang.serialization.Codec;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.component.ItemContainerContents;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * AE2 Toolkit 物品 DataComponent 注册（AE2 网络链接坐标、当前选中的多方块蓝图 ID）。
 */
public final class ModDataComponents {
    public static final DeferredRegister<DataComponentType<?>> COMPONENTS =
            DeferredRegister.create(Registries.DATA_COMPONENT_TYPE, Ae2Toolkit.MOD_ID);

    public static final DeferredHolder<DataComponentType<?>, DataComponentType<GlobalPos>> LINKED_AE_POS =
            COMPONENTS.register("linked_ae_pos", () -> DataComponentType.<GlobalPos>builder()
                    .persistent(GlobalPos.CODEC)
                    .networkSynchronized(GlobalPos.STREAM_CODEC)
                    .build());

    public static final DeferredHolder<DataComponentType<?>, DataComponentType<ResourceLocation>> SELECTED_BLUEPRINT =
            COMPONENTS.register("selected_blueprint", () -> DataComponentType.<ResourceLocation>builder()
                    .persistent(ResourceLocation.CODEC)
                    .networkSynchronized(ResourceLocation.STREAM_CODEC)
                    .build());

    /**
     * 存放在 ME 多方块构筑器「搭建器工具库」中的各模组特定搭建器/成型工具（18 格）。
     */
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<ItemContainerContents>> STORED_BUILDERS =
            COMPONENTS.register("stored_builders", () -> DataComponentType.<ItemContainerContents>builder()
                    .persistent(ItemContainerContents.CODEC)
                    .networkSynchronized(ItemContainerContents.STREAM_CODEC)
                    .build());

    /**
     * 一键拆除回收目标偏好：true=优先回收至已链接 AE 网络，false=优先回收至玩家背包。
     */
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<Boolean>> DISMANTLE_TO_AE =
            COMPONENTS.register("dismantle_to_ae", () -> DataComponentType.<Boolean>builder()
                    .persistent(Codec.BOOL)
                    .networkSynchronized(ByteBufCodecs.BOOL)
                    .build());

    private ModDataComponents() {
    }

    public static void register(IEventBus modEventBus) {
        COMPONENTS.register(modEventBus);
    }
}
