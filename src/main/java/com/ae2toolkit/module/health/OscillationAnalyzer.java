package com.ae2toolkit.module.health;

import com.ae2toolkit.config.Ae2ToolkitConfig;

/**
 * 节点震荡分计算器：
 * score = 窗口内速率方向反转次数 × w1 + 睡眠/唤醒切换次数 × w2。
 * 稳定节点与单次速率突变得分均为 0；周期性有货/无货或频繁休眠唤醒节点得分显著升高。
 */
public final class OscillationAnalyzer {
    public static final double DEFAULT_PROBLEM_THRESHOLD = 4.0;

    private OscillationAnalyzer() {
    }

    /**
     * 使用当前服务端配置权重计算震荡分。
     */
    public static double computeScore(NodeMetrics.WindowSummary summary) {
        if (summary == null) {
            return 0.0;
        }
        return computeScore(
                summary.rateReversals(),
                summary.sleepWakeToggles(),
                Ae2ToolkitConfig.getOscillationRateWeight(),
                Ae2ToolkitConfig.getOscillationSleepWeight()
        );
    }

    /**
     * 使用显式权重计算震荡分（便于单元测试）。
     */
    public static double computeScore(
            int rateReversals,
            int sleepWakeToggles,
            double rateWeight,
            double sleepWeight
    ) {
        int safeReversals = Math.max(0, rateReversals);
        int safeToggles = Math.max(0, sleepWakeToggles);
        return safeReversals * Math.max(0.0, rateWeight) + safeToggles * Math.max(0.0, sleepWeight);
    }

    /**
     * 判断震荡分是否达到需要告警的问题阈值。
     */
    public static boolean isOscillating(double score) {
        return score >= DEFAULT_PROBLEM_THRESHOLD;
    }
}
