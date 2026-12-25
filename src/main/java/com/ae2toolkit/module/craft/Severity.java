package com.ae2toolkit.module.craft;

/**
 * 卡单诊断结论的严重程度等级（数值越小优先级越高）。
 */
public enum Severity {
    CRITICAL(0, 0xFFE76F51),
    HIGH(1, 0xFFF4A261),
    MEDIUM(2, 0xFFE9C46A),
    LOW(3, 0xFF4CC9F0),
    INFO(4, 0xFF8D99AE);

    private final int rank;
    private final int colorArgb;

    Severity(int rank, int colorArgb) {
        this.rank = rank;
        this.colorArgb = colorArgb;
    }

    public int getRank() {
        return this.rank;
    }

    public int getColorArgb() {
        return this.colorArgb;
    }

    public String getTranslationKey() {
        return "ae2toolkit.craft.severity." + name().toLowerCase(java.util.Locale.ROOT);
    }

    public static Severity byOrdinal(int idx) {
        Severity[] values = values();
        return (idx >= 0 && idx < values.length) ? values[idx] : INFO;
    }
}
