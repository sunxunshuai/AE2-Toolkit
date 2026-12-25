package com.ae2toolkit.module.craft.rules;

import com.ae2toolkit.module.craft.Finding;
import com.ae2toolkit.module.craft.LocateTarget;
import com.ae2toolkit.module.craft.Severity;
import com.ae2toolkit.module.craft.StuckContext;
import com.ae2toolkit.module.craft.StuckContext.PendingPatternView;
import com.ae2toolkit.module.craft.StuckContext.ProviderView;
import com.ae2toolkit.module.craft.StuckContext.StackView;
import com.ae2toolkit.module.craft.StuckContext.TargetView;
import com.ae2toolkit.module.craft.StuckReason;
import com.ae2toolkit.module.craft.StuckRule;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.StringJoiner;
import net.minecraft.core.BlockPos;

/**
 * 规则：样板供应器面向的所有非合成机目标容器在模拟写入时均拒绝接收原料（目标已满或槽位过滤不匹配）。
 */
public final class TargetFullRule implements StuckRule {

    @Override
    public Optional<Finding> check(StuckContext ctx) {
        Set<LocateTarget> targets = new LinkedHashSet<>();
        String firstPattern = null;
        String firstProvider = null;
        String firstTarget = null;
        String firstInputs = null;
        int fullTargetCount = 0;

        for (PendingPatternView pattern : ctx.pendingPatterns()) {
            if (!pattern.supportsExternalPush()) {
                continue;
            }
            for (ProviderView provider : pattern.providers()) {
                if (!provider.chunkLoaded() || !provider.nodeActive()) {
                    continue;
                }

                boolean hasCraftingMachine = false;
                List<TargetView> externalTargets = new ArrayList<>();
                for (TargetView target : provider.targets()) {
                    if (!target.chunkLoaded() || !target.hasTarget()) {
                        continue;
                    }
                    if (target.isCraftingMachine()) {
                        hasCraftingMachine = true;
                        break;
                    }
                    externalTargets.add(target);
                }

                if (hasCraftingMachine || externalTargets.isEmpty()) {
                    continue;
                }

                boolean anyAccepts = externalTargets.stream().anyMatch(TargetView::acceptsAllInputsSimulated);
                if (anyAccepts) {
                    continue;
                }

                for (TargetView fullTarget : externalTargets) {
                    fullTargetCount++;
                    if (firstPattern == null) {
                        firstPattern = pattern.patternLabel();
                        firstInputs = formatStacks(pattern.inputs());
                    }
                    if (firstProvider == null) {
                        firstProvider = provider.label() + " " + formatPos(provider.pos());
                    }
                    if (firstTarget == null) {
                        firstTarget = fullTarget.label() + " " + formatPos(fullTarget.pos());
                    }
                    targets.add(new LocateTarget(
                            provider.dimension(),
                            provider.pos(),
                            provider.side(),
                            provider.label(),
                            LocateTarget.COLOR_PROVIDER,
                            fullTarget.pos(),
                            fullTarget.label()
                    ));
                }
            }
        }

        if (fullTargetCount == 0) {
            return Optional.empty();
        }

        Map<String, String> evidence = new LinkedHashMap<>();
        evidence.put("pattern", firstPattern);
        evidence.put("provider", firstProvider);
        evidence.put("target", firstTarget);
        evidence.put("fullTargetCount", String.valueOf(fullTargetCount));
        if (firstInputs != null && !firstInputs.isEmpty()) {
            evidence.put("inputs", firstInputs);
        }

        return Optional.of(new Finding(
                StuckReason.TARGET_FULL,
                Severity.HIGH,
                evidence,
                StuckReason.TARGET_FULL.getSuggestionKey(),
                List.copyOf(targets)
        ));
    }

    private static String formatStacks(List<StackView> stacks) {
        if (stacks.isEmpty()) {
            return "";
        }
        StringJoiner joiner = new StringJoiner(", ");
        int limit = Math.min(stacks.size(), 4);
        for (int i = 0; i < limit; i++) {
            StackView stack = stacks.get(i);
            joiner.add(stack.displayName() + " x" + stack.amount());
        }
        if (stacks.size() > limit) {
            joiner.add("+" + (stacks.size() - limit));
        }
        return joiner.toString();
    }

    private static String formatPos(BlockPos pos) {
        return "(" + pos.getX() + ", " + pos.getY() + ", " + pos.getZ() + ")";
    }
}
