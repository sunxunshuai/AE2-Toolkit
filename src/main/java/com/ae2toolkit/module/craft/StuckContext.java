package com.ae2toolkit.module.craft;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/**
 * 卡单规则引擎的纯只读上下文快照（不含任何 AE2/Level/BlockEntity 强引用，可直接用于 JUnit 假实现测试）。
 */
public record StuckContext(
        int gridId,
        String cpuKey,
        String cpuName,
        String outputLabel,
        long totalItems,
        long progress,
        long remainingAmount,
        int stuckSeconds,
        int stuckThresholdSeconds,
        boolean jobSuspended,
        boolean cantStoreItems,
        boolean degraded,
        String degradedNote,
        List<PendingPatternView> pendingPatterns,
        List<WaitingItemView> waitingItems,
        String rawDebugSummary
) {
    public StuckContext {
        pendingPatterns = pendingPatterns == null ? List.of() : List.copyOf(pendingPatterns);
        waitingItems = waitingItems == null ? List.of() : List.copyOf(waitingItems);
        degradedNote = degradedNote == null ? "" : degradedNote;
        rawDebugSummary = rawDebugSummary == null ? "" : rawDebugSummary;
    }

    /**
     * 物品/流体数量视图（解耦 AEKey）。
     */
    public record StackView(
            String keyId,
            String displayName,
            long amount
    ) {
    }

    /**
     * CPU 当前等待回流的物品视图（含网络存储查询结果）。
     */
    public record WaitingItemView(
            String keyId,
            String displayName,
            long waitingAmount,
            long networkStored,
            boolean hasCraftablePattern,
            boolean hasPendingTask
    ) {
    }

    /**
     * 未完成样板视图及其所属的所有供应器状态。
     */
    public record PendingPatternView(
            String patternLabel,
            List<StackView> inputs,
            List<StackView> outputs,
            long remainingTasks,
            boolean valid,
            @Nullable String invalidReason,
            boolean supportsExternalPush,
            List<ProviderView> providers
    ) {
        public PendingPatternView {
            inputs = inputs == null ? List.of() : List.copyOf(inputs);
            outputs = outputs == null ? List.of() : List.copyOf(outputs);
            providers = providers == null ? List.of() : List.copyOf(providers);
        }
    }

    /**
     * 样板供应器只读状态视图。
     */
    public record ProviderView(
            ResourceLocation dimension,
            BlockPos pos,
            @Nullable Direction side,
            String label,
            boolean chunkLoaded,
            boolean nodeActive,
            boolean blockingMode,
            String lockReason,
            int sendBufferSize,
            boolean sendBufferStuck,
            List<TargetView> targets
    ) {
        public ProviderView {
            lockReason = lockReason == null ? "NONE" : lockReason;
            targets = targets == null ? List.of() : List.copyOf(targets);
        }
    }

    /**
     * 供应器单个朝向推送目标的只读/模拟状态视图。
     */
    public record TargetView(
            ResourceLocation dimension,
            BlockPos pos,
            Direction pushSide,
            String label,
            boolean chunkLoaded,
            boolean hasTarget,
            boolean isCraftingMachine,
            boolean acceptsAllInputsSimulated,
            boolean containsPatternInput,
            boolean hasEnergyCapability,
            int energyStored,
            int maxEnergyStored
    ) {
    }
}
