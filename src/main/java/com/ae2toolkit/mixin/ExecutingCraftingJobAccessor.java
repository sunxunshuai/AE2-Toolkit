package com.ae2toolkit.mixin;

import appeng.api.crafting.IPatternDetails;
import appeng.crafting.execution.ExecutingCraftingJob;
import appeng.crafting.inv.ListCraftingInventory;
import java.util.Map;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * L1 只读 Accessor：读取 ExecutingCraftingJob 的未完成任务表、等待物品与下单玩家 ID。
 */
@Mixin(value = ExecutingCraftingJob.class, remap = false)
public interface ExecutingCraftingJobAccessor {
    @Accessor("waitingFor")
    ListCraftingInventory ae2toolkit$getWaitingFor();

    @Accessor("tasks")
    Map<IPatternDetails, ?> ae2toolkit$getTasks();

    @Accessor("remainingAmount")
    long ae2toolkit$getRemainingAmount();

    @Accessor("playerId")
    @Nullable
    Integer ae2toolkit$getPlayerId();

    @Accessor("suspended")
    boolean ae2toolkit$isSuspended();
}
