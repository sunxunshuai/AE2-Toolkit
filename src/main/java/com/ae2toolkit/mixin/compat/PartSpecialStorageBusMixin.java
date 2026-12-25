package com.ae2toolkit.mixin.compat;

import appeng.api.networking.IGridNode;
import appeng.api.networking.ticking.TickRateModulation;
import com.ae2toolkit.module.health.IoCounters;
import com.ae2toolkit.module.health.IoKind;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * ExtendedAE 可选 L2 IO 钩子：
 * PartSpecialStorageBus（Mod / Tag / Precise 存储总线）直接继承 UpgradeablePart 而非 StorageBusPart，
 * 此处以 @Pseudo + require = 0 补齐存储总线扫描计数，不改变任何原有逻辑。
 */
@Pseudo
@Mixin(targets = "com.glodblock.github.extendedae.common.parts.base.PartSpecialStorageBus", remap = false)
public abstract class PartSpecialStorageBusMixin {

    @Inject(method = "tickingRequest", at = @At("HEAD"), require = 0)
    private void ae2toolkit$onSpecialStorageBusScan(
            IGridNode node,
            int ticksSinceLastCall,
            CallbackInfoReturnable<TickRateModulation> cir
    ) {
        IoCounters.hitNode(node, IoKind.STORAGE_BUS_SCAN);
    }
}
