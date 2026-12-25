package com.ae2toolkit.core.grid;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/**
 * 单个 AE2 网络的不可变概要快照（不含任何对 IGrid/IGridNode/Level 的强引用）。
 */
public record GridSummary(
        int gridId,
        int nodeCount,
        int activeNodeCount,
        boolean hasController,
        @Nullable ResourceLocation primaryDimension,
        @Nullable BlockPos anchorPos,
        Set<ResourceLocation> dimensions,
        List<UUID> ownerUuids,
        List<String> ownerNames,
        double totalIdlePower
) {
    public GridSummary {
        dimensions = Set.copyOf(dimensions);
        ownerUuids = List.copyOf(ownerUuids);
        ownerNames = List.copyOf(ownerNames);
    }
}
