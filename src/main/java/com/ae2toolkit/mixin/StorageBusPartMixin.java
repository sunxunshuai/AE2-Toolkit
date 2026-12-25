package com.ae2toolkit.mixin;

import appeng.api.networking.IGridNode;
import appeng.api.networking.ticking.TickRateModulation;
import appeng.api.storage.IStorageMounts;
import appeng.parts.storagebus.StorageBusPart;
import com.ae2toolkit.module.health.IoCounters;
import com.ae2toolkit.module.health.IoKind;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * L2 可选 IO 钩子：统计存储总线扫描并在挂载库存时弱绑定其 MEInventoryHandler。
 */
@Mixin(value = StorageBusPart.class, remap = false)
public abstract class StorageBusPartMixin {

    @Inject(method = "tickingRequest", at = @At("HEAD"), require = 0)
    private void ae2toolkit$onStorageBusScan(IGridNode node, int ticksSinceLastCall, CallbackInfoReturnable<TickRateModulation> cir) {
        IoCounters.hitNode(node, IoKind.STORAGE_BUS_SCAN);
    }

    @Inject(method = "mountInventories", at = @At("HEAD"), require = 0)
    private void ae2toolkit$onMountInventories(IStorageMounts mounts, CallbackInfo ci) {
        IoCounters.bindStorageBus((StorageBusPart) (Object) this);
    }
}
