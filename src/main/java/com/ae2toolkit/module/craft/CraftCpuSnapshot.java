package com.ae2toolkit.module.craft;

import java.util.List;
import net.minecraft.resources.ResourceLocation;

/**
 * 单个合成 CPU 及其卡单诊断结果的不可变网络快照。
 */
public record CraftCpuSnapshot(
        String cpuKey,
        String cpuName,
        long storageBytes,
        int coProcessors,
        boolean busy,
        boolean stuck,
        int stuckSeconds,
        ResourceLocation outputItemId,
        String outputNameKey,
        String outputCustomLabel,
        long totalItems,
        long progress,
        long elapsedSeconds,
        boolean degraded,
        List<Finding> findings
) {
    public CraftCpuSnapshot {
        cpuKey = cpuKey == null ? "" : cpuKey;
        cpuName = cpuName == null ? "" : cpuName;
        outputNameKey = outputNameKey == null ? "" : outputNameKey;
        outputCustomLabel = outputCustomLabel == null ? "" : outputCustomLabel;
        findings = findings == null ? List.of() : List.copyOf(findings);
    }
}
