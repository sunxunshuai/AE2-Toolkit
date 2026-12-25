package com.ae2toolkit.module.pattern;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/**
 * 样板所在供应器槽位的不可变定位引用。
 * slotIndex >= 0 表示可寻址的 InternalInventory 槽位；slotIndex == -1 表示只读回退的 ICraftingProvider。
 */
public record PatternSlotRef(
        ResourceLocation dimension,
        BlockPos pos,
        @Nullable Direction side,
        int slotIndex,
        String providerLabel,
        boolean chunkLoaded,
        boolean editable
) {
    private static final ResourceLocation OVERWORLD = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");

    public PatternSlotRef {
        dimension = dimension != null ? dimension : OVERWORLD;
        pos = pos != null ? pos.immutable() : BlockPos.ZERO;
        providerLabel = providerLabel != null ? providerLabel : "";
    }

    /**
     * 所属供应器定位键（dim|x,y,z|side）。
     */
    public String providerKey() {
        return dimension
                + "|" + pos.getX() + "," + pos.getY() + "," + pos.getZ()
                + "|" + (side == null ? "none" : side.getName());
    }

    /**
     * 唯一槽位定位键（dim|x,y,z|side|slot）。
     */
    public String slotKey() {
        return providerKey() + "|" + slotIndex;
    }
}
