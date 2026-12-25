package com.ae2toolkit.module.pattern;

import java.util.List;
import org.jetbrains.annotations.Nullable;

/**
 * 单个样板槽位的不可变审计快照。
 */
public record PatternEntrySnapshot(
        PatternSlotRef slot,
        String patternKey,
        PatternType type,
        boolean valid,
        String invalidReasonCode,
        String invalidDetail,
        String rawSummary,
        List<PatternStackRef> inputs,
        List<PatternStackRef> outputs,
        String contentHash
) {
    public PatternEntrySnapshot {
        type = type != null ? type : PatternType.OTHER;
        patternKey = (patternKey == null || patternKey.isBlank())
                ? (slot != null ? slot.slotKey() : "")
                : patternKey;
        invalidReasonCode = invalidReasonCode != null ? invalidReasonCode : "";
        invalidDetail = invalidDetail != null ? invalidDetail : "";
        rawSummary = rawSummary != null ? rawSummary : "";
        inputs = inputs == null ? List.of() : List.copyOf(inputs);
        outputs = outputs == null ? List.of() : List.copyOf(outputs);
        contentHash = contentHash != null ? contentHash : "";
    }

    @Nullable
    public PatternStackRef primaryOutput() {
        return outputs.isEmpty() ? null : outputs.get(0);
    }

    /**
     * 用于列表与依赖树展示的简明标签。
     */
    public String displayLabel() {
        PatternStackRef primary = primaryOutput();
        if (valid && primary != null) {
            return primary.amount() > 1L
                    ? primary.displayName() + " x" + primary.amount()
                    : primary.displayName();
        }
        if (!rawSummary.isBlank()) {
            return rawSummary;
        }
        if (!invalidReasonCode.isBlank()) {
            return invalidReasonCode;
        }
        return patternKey;
    }
}
