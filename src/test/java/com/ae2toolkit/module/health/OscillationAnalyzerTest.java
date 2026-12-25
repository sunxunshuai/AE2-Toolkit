package com.ae2toolkit.module.health;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class OscillationAnalyzerTest {

    @Test
    void stableNodeHasZeroOscillationScore() {
        NodeMetrics metrics = new NodeMetrics();
        for (int sec = 1; sec <= 20; sec++) {
            metrics.recordRateSample(sec, 20, false);
        }
        NodeMetrics.WindowSummary summary = metrics.summarize(20, 60, false, false, false);
        double score = OscillationAnalyzer.computeScore(summary.rateReversals(), summary.sleepWakeToggles(), 1.0, 2.0);
        assertEquals(0.0, score, 1e-6);
        assertFalse(OscillationAnalyzer.isOscillating(score));
    }

    @Test
    void singleStepMutationDoesNotCountAsOscillation() {
        NodeMetrics metrics = new NodeMetrics();
        // 先稳定在 5，然后一次性跳变到 40 并保持稳定
        for (int sec = 1; sec <= 10; sec++) {
            metrics.recordRateSample(sec, 5, false);
        }
        for (int sec = 11; sec <= 25; sec++) {
            metrics.recordRateSample(sec, 40, false);
        }
        NodeMetrics.WindowSummary summary = metrics.summarize(25, 60, false, false, false);
        double score = OscillationAnalyzer.computeScore(summary.rateReversals(), summary.sleepWakeToggles(), 1.0, 2.0);
        assertEquals(0, summary.rateReversals());
        assertEquals(0, summary.sleepWakeToggles());
        assertEquals(0.0, score, 1e-6);
    }

    @Test
    void periodicStockFluctuationProducesHighOscillationScore() {
        NodeMetrics metrics = new NodeMetrics();
        // 周期性有货/无货：速率在 5 与 40 之间反复横跳
        for (int sec = 1; sec <= 12; sec++) {
            int rate = (sec % 2 == 0) ? 40 : 5;
            metrics.recordRateSample(sec, rate, false);
        }
        NodeMetrics.WindowSummary summary = metrics.summarize(12, 60, false, false, false);
        double score = OscillationAnalyzer.computeScore(summary.rateReversals(), summary.sleepWakeToggles(), 1.0, 2.0);
        assertTrue(summary.rateReversals() >= 8, "Expected frequent reversals, got " + summary.rateReversals());
        assertTrue(OscillationAnalyzer.isOscillating(score));
    }

    @Test
    void sleepWakeTogglingContributesWeightedScore() {
        NodeMetrics metrics = new NodeMetrics();
        for (int sec = 1; sec <= 8; sec++) {
            metrics.recordRateSample(sec, 20, sec % 2 == 0);
        }
        NodeMetrics.WindowSummary summary = metrics.summarize(8, 60, false, false, false);
        assertEquals(7, summary.sleepWakeToggles());
        double score = OscillationAnalyzer.computeScore(summary.rateReversals(), summary.sleepWakeToggles(), 1.0, 2.0);
        assertEquals(14.0, score, 1e-6);
        assertTrue(OscillationAnalyzer.isOscillating(score));
    }
}
