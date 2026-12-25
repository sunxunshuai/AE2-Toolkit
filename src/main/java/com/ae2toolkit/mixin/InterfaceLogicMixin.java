package com.ae2toolkit.mixin;

import appeng.helpers.InterfaceLogic;
import com.ae2toolkit.module.health.IoCounters;
import com.ae2toolkit.module.health.IoKind;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * L2 可选 IO 钩子：统计 ME 接口（含 ExtendedAE 扩展接口）实际发生搬运的次数。
 */
@Mixin(value = InterfaceLogic.class, remap = false)
public abstract class InterfaceLogicMixin {

    @Inject(method = "updateStorage", at = @At("RETURN"), require = 0)
    private void ae2toolkit$onUpdateStorage(CallbackInfoReturnable<Boolean> cir) {
        IoCounters.hitManagedNode(((InterfaceLogicAccessor) this).ae2toolkit$getMainNode(), cir.getReturnValueZ(), IoKind.INTERFACE_TRANSFER);
    }
}
