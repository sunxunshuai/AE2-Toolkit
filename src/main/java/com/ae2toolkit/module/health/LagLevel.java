package com.ae2toolkit.module.health;

import java.util.Locale;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;

/**
 * 面向玩家的直观卡顿等级评估（不卡 / 轻微 / 较卡 / 很卡 / 非常卡）。
 * 同时用于 Jade 悬停提示、单机详情页与网络体检面板。
 */
public enum LagLevel {
    NOT_LAGGING("ae2toolkit.lag.not_lagging", "ae2toolkit.lag.advice.not_lagging", ChatFormatting.GREEN, 0),
    SLIGHT("ae2toolkit.lag.slight", "ae2toolkit.lag.advice.slight", ChatFormatting.AQUA, 1),
    MODERATE("ae2toolkit.lag.moderate", "ae2toolkit.lag.advice.moderate", ChatFormatting.YELLOW, 2),
    LAGGY("ae2toolkit.lag.laggy", "ae2toolkit.lag.advice.laggy", ChatFormatting.GOLD, 3),
    VERY_LAGGY("ae2toolkit.lag.very_laggy", "ae2toolkit.lag.advice.very_laggy", ChatFormatting.RED, 4);

    // 单个服务器 tick 满载上限为 50,000 µs (50 ms)
    public static final double FULL_TICK_MICROS = 50_000.0;

    private final String translationKey;
    private final String adviceKey;
    private final ChatFormatting jadeColor;
    private final int severity;

    LagLevel(String translationKey, String adviceKey, ChatFormatting jadeColor, int severity) {
        this.translationKey = translationKey;
        this.adviceKey = adviceKey;
        this.jadeColor = jadeColor;
        this.severity = severity;
    }

    public String getTranslationKey() {
        return this.translationKey;
    }

    public String getAdviceKey() {
        return this.adviceKey;
    }

    public ChatFormatting getJadeColor() {
        return this.jadeColor;
    }

    public int getSeverity() {
        return this.severity;
    }

    public boolean isBoldInJade() {
        return this == VERY_LAGGY || this == LAGGY;
    }

    public Component toColoredBadge() {
        if (isBoldInJade()) {
            return Component.translatable(this.translationKey).withStyle(this.jadeColor, ChatFormatting.BOLD);
        }
        return Component.translatable(this.translationKey).withStyle(this.jadeColor);
    }

    /**
     * 按平均耗时（µs/t）、峰值耗时（µs）与震荡分评估单机卡顿等级。
     */
    public static LagLevel evaluate(double avgMicros, double maxMicros, double oscillationScore) {
        if (avgMicros >= 500.0 || maxMicros >= 2500.0 || oscillationScore >= 25.0) {
            return VERY_LAGGY;
        }
        if (avgMicros >= 200.0 || maxMicros >= 1000.0 || oscillationScore >= 12.0) {
            return LAGGY;
        }
        if (avgMicros >= 75.0 || maxMicros >= 400.0 || oscillationScore >= 6.0) {
            return MODERATE;
        }
        if (avgMicros >= 25.0 || maxMicros >= 150.0 || oscillationScore >= 3.0) {
            return SLIGHT;
        }
        return NOT_LAGGING;
    }

    /**
     * 按多方块/聚合设备总耗时评估卡顿等级（考虑多个成员总和）。
     */
    public static LagLevel evaluateGroup(double totalAvgMicros, double maxSingleMicros, double maxOsc) {
        if (totalAvgMicros >= 1200.0 || maxSingleMicros >= 2500.0 || maxOsc >= 25.0) {
            return VERY_LAGGY;
        }
        if (totalAvgMicros >= 450.0 || maxSingleMicros >= 1000.0 || maxOsc >= 12.0) {
            return LAGGY;
        }
        if (totalAvgMicros >= 150.0 || maxSingleMicros >= 400.0 || maxOsc >= 6.0) {
            return MODERATE;
        }
        if (totalAvgMicros >= 45.0 || maxSingleMicros >= 150.0 || maxOsc >= 3.0) {
            return SLIGHT;
        }
        return NOT_LAGGING;
    }

    public static LagLevel byOrdinal(int ord) {
        LagLevel[] all = values();
        return (ord >= 0 && ord < all.length) ? all[ord] : NOT_LAGGING;
    }

    /**
     * 将微秒格式化为易读字符串（<1000 µs 显示 µs，>=1000 µs 自动切换为 ms）。
     */
    public static String formatMicros(double micros) {
        if (micros <= 0.0) {
            return "0.0 µs";
        }
        if (micros >= 1000.0) {
            return String.format(Locale.ROOT, "%.2f ms", micros / 1000.0);
        }
        if (micros >= 100.0) {
            return String.format(Locale.ROOT, "%.0f µs", micros);
        }
        return String.format(Locale.ROOT, "%.1f µs", micros);
    }

    /**
     * 计算占单服务器 tick (50 ms) 的百分比。
     */
    public static double percentOfTick(double avgMicros) {
        if (avgMicros <= 0.0) {
            return 0.0;
        }
        return (avgMicros / FULL_TICK_MICROS) * 100.0;
    }
}
