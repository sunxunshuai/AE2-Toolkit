package com.ae2toolkit.module.pattern;

import java.util.Locale;

/**
 * 单条样板槽位的批量替换预演（Dry-Run）结果。
 */
public record DryRunEntry(
        PatternSlotRef slot,
        String patternKey,
        Status status,
        String reasonCode,
        String reasonDetail,
        String beforeSummary,
        String afterSummary,
        String expectedContentHash
) {
    public enum Status {
        WILL_REPLACE,
        SKIPPED,
        UNCHANGED;

        public String getTranslationKey() {
            return "ae2toolkit.pattern.replace.status." + name().toLowerCase(Locale.ROOT);
        }

        public static Status byOrdinal(int idx) {
            Status[] values = values();
            return (idx >= 0 && idx < values.length) ? values[idx] : SKIPPED;
        }
    }

    public DryRunEntry {
        patternKey = patternKey == null ? "" : patternKey;
        status = status == null ? Status.SKIPPED : status;
        reasonCode = reasonCode == null ? "" : reasonCode;
        reasonDetail = reasonDetail == null ? "" : reasonDetail;
        beforeSummary = beforeSummary == null ? "" : beforeSummary;
        afterSummary = afterSummary == null ? "" : afterSummary;
        expectedContentHash = expectedContentHash == null ? "" : expectedContentHash;
    }
}
