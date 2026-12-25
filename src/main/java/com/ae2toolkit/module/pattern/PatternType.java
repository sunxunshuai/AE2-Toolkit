package com.ae2toolkit.module.pattern;

import java.util.Locale;

/**
 * AE2 样板类型枚举（含本地化键与安全序号解码）。
 */
public enum PatternType {
    CRAFTING,
    PROCESSING,
    STONECUTTING,
    SMITHING,
    OTHER;

    public String getTranslationKey() {
        return "ae2toolkit.pattern.type." + name().toLowerCase(Locale.ROOT);
    }

    public static PatternType byOrdinal(int idx) {
        PatternType[] values = values();
        return (idx >= 0 && idx < values.length) ? values[idx] : OTHER;
    }
}
