package com.ae2toolkit.mixin;

import appeng.api.crafting.IPatternDetails;
import appeng.api.stacks.KeyCounter;
import appeng.helpers.patternprovider.PatternProviderLogic;
import com.ae2toolkit.module.health.IoCounters;
import com.ae2toolkit.module.health.IoKind;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * L2 可选 IO 钩子：统计样板供应器（含 ExtendedAE 扩展供应器）推送材料与刷出待发缓冲的次数。
 */
@Mixin(value = PatternProviderLogic.class, remap = false)
public abstract class PatternProviderLogicMixin {

    @Inject(method = "pushPattern", at = @At("RETURN"), require = 0)
    private void ae2toolkit$onPushPattern(IPatternDetails patternDetails, KeyCounter[] inputHolder, CallbackInfoReturnable<Boolean> cir) {
        IoCounters.hitManagedNode(((PatternProviderLogicAccessor) this).ae2toolkit$getMainNode(), cir.getReturnValueZ(), IoKind.PATTERN_PUSH);
    }

    @Inject(method = "sendStacksOut", at = @At("RETURN"), require = 0)
    private void ae2toolkit$onSendStacksOut(CallbackInfoReturnable<Boolean> cir) {
        IoCounters.hitManagedNode(((PatternProviderLogicAccessor) this).ae2toolkit$getMainNode(), cir.getReturnValueZ(), IoKind.PATTERN_PUSH);
    }
}
