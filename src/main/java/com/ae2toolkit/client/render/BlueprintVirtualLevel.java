package com.ae2toolkit.client.render;

import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import org.jetbrains.annotations.Nullable;

/**
 * 轻量虚拟蓝图世界（BlockAndTintGetter）：
 * 供 3D 预览与世界投影在编译网格时调用 BakedModel.getModelData(...)，
 * 让高级AE 量子计算机、扩展AE 组装矩阵、闪电科技天枢/矩阵、引力科技约束玻璃与框架等所有连接纹理（CTM）正确拼接显示！
 */
public final class BlueprintVirtualLevel implements BlockAndTintGetter {
    private final Map<BlockPos, BlockState> blocks;
    private final int minY;
    private final int height;
    private final @Nullable BlockAndTintGetter delegate;
    private final @Nullable BlockPos tintAnchor;

    public BlueprintVirtualLevel(Map<BlockPos, BlockState> blocks, int minY, int height, @Nullable BlockAndTintGetter delegate) {
        this(blocks, minY, height, delegate, null);
    }

    public BlueprintVirtualLevel(
            Map<BlockPos, BlockState> blocks,
            int minY,
            int height,
            @Nullable BlockAndTintGetter delegate,
            @Nullable BlockPos tintAnchor
    ) {
        this.blocks = blocks;
        this.minY = minY;
        this.height = Math.max(16, height);
        this.delegate = delegate;
        this.tintAnchor = tintAnchor != null ? tintAnchor.immutable() : null;
    }

    @Override
    public float getShade(Direction direction, boolean shade) {
        if (!shade) {
            return 1.0F;
        }
        return switch (direction) {
            case DOWN -> 0.65F;
            case UP -> 1.0F;
            case NORTH, SOUTH -> 0.90F;
            case WEST, EAST -> 0.78F;
        };
    }

    @Override
    public LevelLightEngine getLightEngine() {
        return this.delegate != null ? this.delegate.getLightEngine() : null;
    }

    @Override
    public int getBrightness(LightLayer lightType, BlockPos blockPos) {
        return 15;
    }

    @Override
    public int getRawBrightness(BlockPos blockPos, int amount) {
        return 15;
    }

    @Override
    public int getBlockTint(BlockPos blockPos, ColorResolver colorResolver) {
        if (this.delegate != null) {
            try {
                return this.delegate.getBlockTint(this.tintAnchor != null ? this.tintAnchor : blockPos, colorResolver);
            } catch (Throwable ignored) {
                // fallback white
            }
        }
        return 0xFFFFFFFF;
    }

    @Override
    @Nullable
    public BlockEntity getBlockEntity(BlockPos pos) {
        return null;
    }

    @Override
    public BlockState getBlockState(BlockPos pos) {
        BlockState st = this.blocks.get(pos);
        return st != null ? st : Blocks.AIR.defaultBlockState();
    }

    @Override
    public FluidState getFluidState(BlockPos pos) {
        BlockState st = this.blocks.get(pos);
        return st != null ? st.getFluidState() : Fluids.EMPTY.defaultFluidState();
    }

    @Override
    public int getHeight() {
        return this.height;
    }

    @Override
    public int getMinBuildHeight() {
        return this.minY;
    }
}
