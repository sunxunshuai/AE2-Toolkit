package com.ae2toolkit.module.health;

import java.util.Locale;
import java.util.Optional;

/**
 * 网络体检排行维度枚举。
 */
public enum RankMetric {
    AVG_TICK("tick", "ae2toolkit.metric.avg_tick"),
    MAX_TICK("max", "ae2toolkit.metric.max_tick"),
    FREQ("freq", "ae2toolkit.metric.freq"),
    OSCILLATION("osc", "ae2toolkit.metric.oscillation"),
    IO("io", "ae2toolkit.metric.io"),
    IDLE_POWER("power", "ae2toolkit.metric.idle_power");

    private final String cliName;
    private final String translationKey;

    RankMetric(String cliName, String translationKey) {
        this.cliName = cliName;
        this.translationKey = translationKey;
    }

    public String getCliName() {
        return this.cliName;
    }

    public String getTranslationKey() {
        return this.translationKey;
    }

    public String getDescriptionKey() {
        return this.translationKey + ".desc";
    }

    public static Optional<RankMetric> fromName(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        for (RankMetric metric : values()) {
            if (metric.cliName.equals(normalized) || metric.name().toLowerCase(Locale.ROOT).equals(normalized)) {
                return Optional.of(metric);
            }
        }
        return Optional.empty();
    }
}
