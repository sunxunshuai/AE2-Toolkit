package com.ae2toolkit.mixin;

import appeng.api.networking.IGridNode;
import appeng.api.networking.ticking.TickRateModulation;
import appeng.parts.automation.IOBusPart;
import com.ae2toolkit.module.health.IoCounters;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * L2 可选 IO 钩子：统计输入/输出总线（含 ExtendedAE 扩展总线）每次实际执行搬运的次数。
 */
@Mixin(value = IOBusPart.class, remap = false)
public abstract class IOBusPartMixin {

    @Inject(method = "tickingRequest", at = @At("RETURN"), require = 0)
    private void ae2toolkit$onBusTick(IGridNode node, int ticksSinceLastCall, CallbackInfoReturnable<TickRateModulation> cir) {
        IoCounters.hitIOBus(node, cir.getReturnValue());
    }
}
