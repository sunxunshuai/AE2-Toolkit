package com.ae2toolkit.module.pattern;

import java.util.List;

/**
 * 批量原料替换预演（Dry-Run）的不可变汇总结果，用于下发给客户端预览与二次确认。
 */
public record DryRunPreview(
        String previewId,
        int gridId,
        ReplaceSpec spec,
        List<DryRunEntry> entries,
        int willReplaceCount,
        int skippedCount,
        int unchangedCount,
        int unloadedSkippedCount
) {
    public DryRunPreview {
        previewId = previewId == null ? "" : previewId;
        spec = spec == null ? new ReplaceSpec("", "", ReplaceScope.ALL_GRID, List.of()) : spec;
        entries = entries == null ? List.of() : List.copyOf(entries);
        willReplaceCount = Math.max(0, willReplaceCount);
        skippedCount = Math.max(0, skippedCount);
        unchangedCount = Math.max(0, unchangedCount);
        unloadedSkippedCount = Math.max(0, unloadedSkippedCount);
    }
}
