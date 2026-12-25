package com.ae2toolkit.network;

/**
 * 诊断仪界面顶部的四大功能标签页枚举。
 */
public enum DiagnosticTab {
    HEALTH,
    CRAFT,
    P2P,
    PATTERN;

    public static DiagnosticTab byOrdinal(int idx) {
        DiagnosticTab[] values = values();
        return (idx >= 0 && idx < values.length) ? values[idx] : HEALTH;
    }
}
