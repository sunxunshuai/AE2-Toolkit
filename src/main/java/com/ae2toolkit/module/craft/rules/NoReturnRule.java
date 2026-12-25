package com.ae2toolkit.module.craft.rules;

import com.ae2toolkit.module.craft.Finding;
import com.ae2toolkit.module.craft.LocateTarget;
import com.ae2toolkit.module.craft.Severity;
import com.ae2toolkit.module.craft.StuckContext;
import com.ae2toolkit.module.craft.StuckContext.PendingPatternView;
import com.ae2toolkit.module.craft.StuckContext.ProviderView;
import com.ae2toolkit.module.craft.StuckContext.TargetView;
import com.ae2toolkit.module.craft.StuckContext.WaitingItemView;
import com.ae2toolkit.module.craft.StuckReason;
import com.ae2toolkit.module.craft.StuckRule;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.StringJoiner;
import net.minecraft.core.BlockPos;

/**
 * 规则：原料已推入机器或所有样板已下发，但超时后产物仍未回流至 ME 网络。
 */
public final class NoReturnRule implements StuckRule {

    @Override
    public Optional<Finding> check(StuckContext ctx) {
        if (ctx.stuckSeconds() < ctx.stuckThresholdSeconds() || ctx.waitingItems().isEmpty()) {
            return Optional.empty();
        }

        Set<LocateTarget> targets = new LinkedHashSet<>();
        String firstPattern = null;
        String firstProvider = null;
        String firstTarget = null;
        String firstEnergy = null;

        for (PendingPatternView pattern : ctx.pendingPatterns()) {
            for (ProviderView provider : pattern.providers()) {
                if (!provider.chunkLoaded() || !provider.nodeActive() || provider.sendBufferSize() != 0) {
                    continue;
                }
                for (TargetView target : provider.targets()) {
                    if (!target.chunkLoaded()
                            || !target.hasTarget()
                            || target.containsPatternInput()
                            || !target.acceptsAllInputsSimulated()) {
                        continue;
                    }
                    if (firstPattern == null) {
                        firstPattern = pattern.patternLabel();
                    }
                    if (firstProvider == null) {
                        firstProvider = provider.label() + " " + formatPos(provider.pos());
                    }
                    if (firstTarget == null) {
                        firstTarget = target.label() + " " + formatPos(target.pos());
                    }
                    if (firstEnergy == null && target.hasEnergyCapability()) {
                        firstEnergy = target.energyStored() + " / " + target.maxEnergyStored() + " FE";
                    }
                    targets.add(new LocateTarget(
                            provider.dimension(),
                            provider.pos(),
                            provider.side(),
                            provider.label(),
                            LocateTarget.COLOR_PROVIDER,
                            target.pos(),
                            target.label()
                    ));
                }
            }
        }

        boolean caseA = !targets.isEmpty();
        boolean caseB = ctx.pendingPatterns().isEmpty()
                && ctx.waitingItems().stream().noneMatch(MissingIngredientRule::isMissing);

        if (!caseA && !caseB) {
            return Optional.empty();
        }

        Map<String, String> evidence = new LinkedHashMap<>();
        evidence.put("item", formatWaiting(ctx.waitingItems()));
        evidence.put("stuckSeconds", ctx.stuckSeconds() + "s");
        evidence.put("mode", caseA ? "pushed_no_output" : "all_patterns_dispatched");
        if (firstPattern != null) {
            evidence.put("pattern", firstPattern);
        }
        if (firstProvider != null) {
            evidence.put("provider", firstProvider);
        }
        if (firstTarget != null) {
            evidence.put("target", firstTarget);
        }
        if (firstEnergy != null) {
            evidence.put("energy", firstEnergy);
        }

        return Optional.of(new Finding(
                StuckReason.NO_RETURN,
                Severity.MEDIUM,
                evidence,
                StuckReason.NO_RETURN.getSuggestionKey(),
                List.copyOf(targets)
        ));
    }

    private static String formatWaiting(List<WaitingItemView> items) {
        StringJoiner joiner = new StringJoiner(", ");
        int limit = Math.min(items.size(), 5);
        for (int i = 0; i < limit; i++) {
            WaitingItemView item = items.get(i);
            joiner.add(item.displayName() + " x" + item.waitingAmount());
        }
        if (items.size() > limit) {
            joiner.add("+" + (items.size() - limit));
        }
        return joiner.toString();
    }

    private static String formatPos(BlockPos pos) {
        return "(" + pos.getX() + ", " + pos.getY() + ", " + pos.getZ() + ")";
    }
}
