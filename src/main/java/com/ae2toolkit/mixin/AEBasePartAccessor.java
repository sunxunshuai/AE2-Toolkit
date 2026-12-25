package com.ae2toolkit.mixin;

import appeng.parts.AEBasePart;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * L1 Accessor：写入 AEBasePart 原生 customName 字段（用于 P2P 隧道重命名并由 AE2 原生持久化）。
 */
@Mixin(value = AEBasePart.class, remap = false)
public interface AEBasePartAccessor {
    @Accessor("customName")
    void ae2toolkit$setCustomName(@Nullable Component customName);
}
