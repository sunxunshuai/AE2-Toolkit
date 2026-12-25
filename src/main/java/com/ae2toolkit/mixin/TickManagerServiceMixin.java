package com.ae2toolkit.mixin;

import appeng.api.networking.ticking.TickRateModulation;
import appeng.me.service.TickManagerService;
import appeng.me.service.helpers.TickTracker;
import com.ae2toolkit.module.health.IoCounters;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * L2 可选计时钩子：统计每个 IGridTickable 节点的真实 tick 耗时（全部 require = 0，仅调静态计数方法）。
 */
@Mixin(value = TickManagerService.class, remap = false)
public abstract class TickManagerServiceMixin {

    @Inject(method = "unsafeTickingRequest", at = @At("HEAD"), require = 0)
    private void ae2toolkit$onTickHead(TickTracker tt, int diff, CallbackInfoReturnable<TickRateModulation> cir) {
        IoCounters.onTickHead(tt.getNode());
    }

    @Inject(method = "unsafeTickingRequest", at = @At("RETURN"), require = 0)
    private void ae2toolkit$onTickReturn(TickTracker tt, int diff, CallbackInfoReturnable<TickRateModulation> cir) {
        IoCounters.onTickReturn(tt.getNode(), tt.getCurrentRate(), cir.getReturnValue());
    }
}
