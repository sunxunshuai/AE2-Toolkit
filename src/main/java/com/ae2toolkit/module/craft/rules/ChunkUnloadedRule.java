package com.ae2toolkit.module.craft.rules;

import com.ae2toolkit.module.craft.Finding;
import com.ae2toolkit.module.craft.LocateTarget;
import com.ae2toolkit.module.craft.Severity;
import com.ae2toolkit.module.craft.StuckContext;
import com.ae2toolkit.module.craft.StuckContext.PendingPatternView;
import com.ae2toolkit.module.craft.StuckContext.ProviderView;
import com.ae2toolkit.module.craft.StuckContext.TargetView;
import com.ae2toolkit.module.craft.StuckReason;
import com.ae2toolkit.module.craft.StuckRule;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.BlockPos;

/**
 * 规则：样板供应器或目标机器所在区块未加载导致合成卡单。
 */
public final class ChunkUnloadedRule implements StuckRule {

    @Override
    public Optional<Finding> check(StuckContext ctx) {
        Set<LocateTarget> targets = new LinkedHashSet<>();
        String firstPattern = null;
        String firstProvider = null;
        String firstUnloadedTarget = null;
        String firstDimension = null;
        int unloadedCount = 0;

        for (PendingPatternView pattern : ctx.pendingPatterns()) {
            for (ProviderView provider : pattern.providers()) {
                if (!provider.chunkLoaded()) {
                    unloadedCount++;
                    if (firstPattern == null) {
                        firstPattern = pattern.patternLabel();
                    }
                    if (firstProvider == null) {
                        firstProvider = provider.label() + " " + formatPos(provider.pos());
                        firstDimension = provider.dimension().toString();
                    }
                    targets.add(new LocateTarget(
                            provider.dimension(),
                            provider.pos(),
                            provider.side(),
                            provider.label(),
                            LocateTarget.COLOR_DANGER
                    ));
                    for (TargetView target : provider.targets()) {
                        if (!target.chunkLoaded()) {
                            unloadedCount++;
                            if (firstUnloadedTarget == null) {
                                firstUnloadedTarget = target.label() + " " + formatPos(target.pos());
                            }
                            targets.add(new LocateTarget(
                                    target.dimension(),
                                    target.pos(),
                                    target.pushSide(),
                                    target.label(),
                                    LocateTarget.COLOR_DANGER
                            ));
                        }
                    }
                } else {
                    for (TargetView target : provider.targets()) {
                        if (!target.chunkLoaded()) {
                            unloadedCount++;
                            if (firstPattern == null) {
                                firstPattern = pattern.patternLabel();
                            }
                            if (firstProvider == null) {
                                firstProvider = provider.label() + " " + formatPos(provider.pos());
                                firstDimension = provider.dimension().toString();
                            }
                            if (firstUnloadedTarget == null) {
                                firstUnloadedTarget = target.label() + " " + formatPos(target.pos());
                            }
                            targets.add(new LocateTarget(
                                    provider.dimension(),
                                    provider.pos(),
                                    provider.side(),
                                    provider.label(),
                                    LocateTarget.COLOR_DANGER,
                                    target.pos(),
                                    target.label()
                            ));
                        }
                    }
                }
            }
        }

        if (unloadedCount == 0) {
            return Optional.empty();
        }

        Map<String, String> evidence = new LinkedHashMap<>();
        if (firstPattern != null) {
            evidence.put("pattern", firstPattern);
        }
        if (firstProvider != null) {
            evidence.put("provider", firstProvider);
        }
        if (firstUnloadedTarget != null) {
            evidence.put("target", firstUnloadedTarget);
        }
        if (firstDimension != null) {
            evidence.put("dimension", firstDimension);
        }
        evidence.put("unloadedCount", String.valueOf(unloadedCount));

        return Optional.of(new Finding(
                StuckReason.CHUNK_UNLOADED,
                Severity.CRITICAL,
                evidence,
                StuckReason.CHUNK_UNLOADED.getSuggestionKey(),
                List.copyOf(targets)
        ));
    }

    private static String formatPos(BlockPos pos) {
        return "(" + pos.getX() + ", " + pos.getY() + ", " + pos.getZ() + ")";
    }
}
