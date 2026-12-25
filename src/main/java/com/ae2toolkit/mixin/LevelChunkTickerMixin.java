package com.ae2toolkit.mixin;

import com.ae2toolkit.module.health.BlockEntityProfiler;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 通用 BlockEntity 服务端 tick 耗时监测钩子：
 * 覆盖所有通过原版 BlockEntityTicker 运转的机器（含非 AE2 模组机器、多方块控制器与非 IGridTickable 设备）。
 */
@Mixin(targets = "net.minecraft.world.level.chunk.LevelChunk$BoundTickingBlockEntity")
public abstract class LevelChunkTickerMixin {

    @Shadow
    @Final
    private BlockEntity blockEntity;

    @Inject(method = "tick", at = @At("HEAD"), require = 0)
    private void ae2toolkit$onBeTickHead(CallbackInfo ci) {
        BlockEntityProfiler.onTickHead(this.blockEntity);
    }

    @Inject(method = "tick", at = @At("RETURN"), require = 0)
    private void ae2toolkit$onBeTickReturn(CallbackInfo ci) {
        BlockEntityProfiler.onTickReturn(this.blockEntity);
    }
}
