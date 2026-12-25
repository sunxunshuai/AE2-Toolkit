package com.ae2toolkit.module.p2p;

import java.util.Locale;

/**
 * P2P 频段问题标记枚举。
 */
public enum P2PIssue {
    NO_INPUT(0xFFE76F51),
    NO_OUTPUT(0xFFF4A261),
    INPUT_UNLOADED(0xFFE76F51),
    OUTPUT_UNLOADED(0xFFE9C46A),
    ME_P2P_NO_CHANNEL(0xFFE76F51),
    CROSS_DIMENSION(0xFF4CC9F0);

    private final int colorArgb;

    P2PIssue(int colorArgb) {
        this.colorArgb = colorArgb;
    }

    public int getColorArgb() {
        return this.colorArgb;
    }

    public String getTranslationKey() {
        return "ae2toolkit.p2p.issue." + name().toLowerCase(Locale.ROOT);
    }

    public static P2PIssue byOrdinal(int idx) {
        P2PIssue[] values = values();
        return (idx >= 0 && idx < values.length) ? values[idx] : NO_INPUT;
    }
}
