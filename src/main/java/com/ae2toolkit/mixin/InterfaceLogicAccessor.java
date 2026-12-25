package com.ae2toolkit.mixin;

import appeng.api.networking.IManagedGridNode;
import appeng.helpers.InterfaceLogic;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * L1 只读 Accessor：读取 InterfaceLogic 的 mainNode。
 */
@Mixin(value = InterfaceLogic.class, remap = false)
public interface InterfaceLogicAccessor {
    @Accessor("mainNode")
    IManagedGridNode ae2toolkit$getMainNode();
}
