package com.ae2toolkit.module.p2p;

import java.util.Locale;

/**
 * P2P 隧道类型枚举（含默认连线颜色与本地化键）。
 */
public enum P2PType {
    ME(0xFF7B68EE),
    ITEM(0xFF4CC9F0),
    FLUID(0xFF3A86FF),
    FE(0xFFF4A261),
    REDSTONE(0xFFE76F51),
    LIGHT(0xFFE9C46A),
    OTHER(0xFFA8B3C5);

    private final int colorArgb;

    P2PType(int colorArgb) {
        this.colorArgb = colorArgb;
    }

    public int getColorArgb() {
        return this.colorArgb;
    }

    public String getTranslationKey() {
        return "ae2toolkit.p2p.type." + name().toLowerCase(Locale.ROOT);
    }

    public static P2PType byOrdinal(int idx) {
        P2PType[] values = values();
        return (idx >= 0 && idx < values.length) ? values[idx] : OTHER;
    }
}
