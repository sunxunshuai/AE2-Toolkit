package com.ae2toolkit.module.p2p;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/**
 * 单个 P2P 隧道端点的不可变快照。
 */
public record P2PEndpointSnapshot(
        ResourceLocation dimension,
        BlockPos pos,
        @Nullable Direction side,
        boolean output,
        String customName,
        boolean chunkLoaded,
        boolean active,
        boolean missingChannel
) {
    public P2PEndpointSnapshot {
        customName = customName == null ? "" : customName;
    }
}
