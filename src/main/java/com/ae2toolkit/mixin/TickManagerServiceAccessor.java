package com.ae2toolkit.mixin;

import appeng.api.networking.IGridNode;
import appeng.me.service.TickManagerService;
import appeng.me.service.helpers.TickTracker;
import java.util.Map;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * L1 只读 Accessor：O(1) 读取 TickManagerService 内部 awake/sleeping 映射与 currentTick，
 * 避免调用 TickManagerService#getStatus 的 O(N) PriorityQueue 遍历。
 */
@Mixin(value = TickManagerService.class, remap = false)
public interface TickManagerServiceAccessor {
    @Accessor("awake")
    Map<IGridNode, TickTracker> ae2toolkit$getAwake();

    @Accessor("sleeping")
    Map<IGridNode, TickTracker> ae2toolkit$getSleeping();

    @Accessor("currentTick")
    long ae2toolkit$getCurrentTick();
}
