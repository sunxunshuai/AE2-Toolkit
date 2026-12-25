package com.ae2toolkit.module.craft;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/**
 * 卡单诊断结论携带的定位目标（支持单点高亮或供应器→目标连线高亮）。
 */
public record LocateTarget(
        ResourceLocation dimension,
        BlockPos pos,
        @Nullable Direction side,
        String label,
        int colorArgb,
        @Nullable BlockPos linkToPos,
        String linkToLabel
) {
    public static final int COLOR_PROVIDER = 0xFF4CC9F0;
    public static final int COLOR_TARGET = 0xFFF4A261;
    public static final int COLOR_DANGER = 0xFFE76F51;

    public LocateTarget(ResourceLocation dimension, BlockPos pos, @Nullable Direction side, String label, int colorArgb) {
        this(dimension, pos, side, label, colorArgb, null, "");
    }
}
