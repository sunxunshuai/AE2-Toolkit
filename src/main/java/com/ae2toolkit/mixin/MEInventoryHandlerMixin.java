package com.ae2toolkit.mixin;

import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEKey;
import appeng.me.storage.MEInventoryHandler;
import com.ae2toolkit.module.health.IoCounters;
import com.ae2toolkit.module.health.IoKind;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * L2 可选 IO 钩子：统计已绑定存储总线的真实插入与提取次数（仅 Actionable.MODULATE 且移动量 > 0）。
 */
@Mixin(value = MEInventoryHandler.class, remap = false)
public abstract class MEInventoryHandlerMixin {

    @Inject(method = "insert", at = @At("RETURN"), require = 0)
    private void ae2toolkit$onInsert(AEKey what, long amount, Actionable mode, IActionSource source, CallbackInfoReturnable<Long> cir) {
        IoCounters.hitStorageHandler((MEInventoryHandler) (Object) this, mode, cir.getReturnValueJ(), IoKind.STORAGE_BUS_INSERT);
    }

    @Inject(method = "extract", at = @At("RETURN"), require = 0)
    private void ae2toolkit$onExtract(AEKey what, long amount, Actionable mode, IActionSource source, CallbackInfoReturnable<Long> cir) {
        IoCounters.hitStorageHandler((MEInventoryHandler) (Object) this, mode, cir.getReturnValueJ(), IoKind.STORAGE_BUS_EXTRACT);
    }
}
