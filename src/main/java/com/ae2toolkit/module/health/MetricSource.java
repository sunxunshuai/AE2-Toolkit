package com.ae2toolkit.module.health;

/**
 * 节点监控指标的数据来源（用于 UI 展示“精确 / 估算 / 不可用”）。
 */
public enum MetricSource {
    /**
     * 来自 AE2 内置 /ae2 tickmonitor（TickManagerService.MONITORING_ENABLED）统计。
     */
    AE2_TICK_MONITOR("ae2toolkit.source.ae2_monitor", true),
    /**
     * 来自 AE2 Toolkit 可选 L2 Mixin 钩子实时统计。
     */
    L2_MIXIN_TIMER("ae2toolkit.source.l2_hook", true),
    /**
     * 仅基于 TickTracker 当前速率的频率估算（不含精确耗时）。
     */
    TRACKER_RATE_ONLY("ae2toolkit.source.estimated", false),
    /**
     * 被动/无常驻 tick 设备（如能源元件、驱动器、存储单元等，实际 tick 耗时为 0）。
     */
    PASSIVE("ae2toolkit.source.passive", true),
    /**
     * 该节点无可采集数据或对应钩子未挂载/已关闭。
     */
    UNAVAILABLE("ae2toolkit.source.unavailable", false);

    private final String translationKey;
    private final boolean exact;

    MetricSource(String translationKey, boolean exact) {
        this.translationKey = translationKey;
        this.exact = exact;
    }

    public String getTranslationKey() {
        return this.translationKey;
    }

    public boolean isExact() {
        return this.exact;
    }
}
