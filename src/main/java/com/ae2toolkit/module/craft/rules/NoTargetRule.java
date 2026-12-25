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
 * 规则：需要对外推送的样板供应器周围没有任何有效目标容器或机器。
 */
public final class NoTargetRule implements StuckRule {

    @Override
    public Optional<Finding> check(StuckContext ctx) {
        Set<LocateTarget> targets = new LinkedHashSet<>();
        String firstPattern = null;
        String firstProvider = null;
        int checkedSides = 0;
        int affectedProviders = 0;

        for (PendingPatternView pattern : ctx.pendingPatterns()) {
            if (!pattern.supportsExternalPush()) {
                continue;
            }
            for (ProviderView provider : pattern.providers()) {
                if (!provider.chunkLoaded() || !provider.nodeActive()) {
                    continue;
                }

                List<TargetView> providerTargets = provider.targets();
                boolean noTarget;
                if (providerTargets.isEmpty()) {
                    noTarget = true;
                } else {
                    boolean allLoaded = providerTargets.stream().allMatch(TargetView::chunkLoaded);
                    boolean noneHasTarget = providerTargets.stream().noneMatch(TargetView::hasTarget);
                    noTarget = allLoaded && noneHasTarget;
                }

                if (!noTarget) {
                    continue;
                }

                affectedProviders++;
                if (firstPattern == null) {
                    firstPattern = pattern.patternLabel();
                }
                if (firstProvider == null) {
                    firstProvider = provider.label() + " " + formatPos(provider.pos());
                    checkedSides = providerTargets.size();
                }
                targets.add(new LocateTarget(
                        provider.dimension(),
                        provider.pos(),
                        provider.side(),
                        provider.label(),
                        LocateTarget.COLOR_PROVIDER
                ));
            }
        }

        if (affectedProviders == 0) {
            return Optional.empty();
        }

        Map<String, String> evidence = new LinkedHashMap<>();
        evidence.put("pattern", firstPattern);
        evidence.put("provider", firstProvider);
        evidence.put("checkedSides", String.valueOf(checkedSides));
        evidence.put("affectedProviders", String.valueOf(affectedProviders));

        return Optional.of(new Finding(
                StuckReason.NO_TARGET,
                Severity.HIGH,
                evidence,
                StuckReason.NO_TARGET.getSuggestionKey(),
                List.copyOf(targets)
        ));
    }

    private static String formatPos(BlockPos pos) {
        return "(" + pos.getX() + ", " + pos.getY() + ", " + pos.getZ() + ")";
    }
}
