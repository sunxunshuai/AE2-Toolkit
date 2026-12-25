package com.ae2toolkit.module.craft;

import java.util.Locale;

/**
 * 规划书 §3.B 定义的 11 条合成卡单原因代码。
 */
public enum StuckReason {
    CHUNK_UNLOADED(Severity.CRITICAL),
    PROVIDER_OFFLINE(Severity.CRITICAL),
    PATTERN_INVALID(Severity.CRITICAL),
    NO_TARGET(Severity.HIGH),
    TARGET_FULL(Severity.HIGH),
    BLOCKING_LOCKED(Severity.HIGH),
    SEND_BUFFER_STUCK(Severity.HIGH),
    MISSING_INGREDIENT(Severity.HIGH),
    NO_RETURN(Severity.MEDIUM),
    MACHINE_IDLE(Severity.MEDIUM),
    UNKNOWN(Severity.INFO);

    private final Severity defaultSeverity;

    StuckReason(Severity defaultSeverity) {
        this.defaultSeverity = defaultSeverity;
    }

    public Severity getDefaultSeverity() {
        return this.defaultSeverity;
    }

    public String getTitleKey() {
        return "ae2toolkit.craft.reason." + name().toLowerCase(Locale.ROOT) + ".title";
    }

    public String getSuggestionKey() {
        return "ae2toolkit.craft.reason." + name().toLowerCase(Locale.ROOT) + ".suggestion";
    }

    public static StuckReason byOrdinal(int idx) {
        StuckReason[] values = values();
        return (idx >= 0 && idx < values.length) ? values[idx] : UNKNOWN;
    }
}
