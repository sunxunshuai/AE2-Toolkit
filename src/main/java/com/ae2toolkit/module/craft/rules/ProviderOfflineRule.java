package com.ae2toolkit.module.craft.rules;

import com.ae2toolkit.module.craft.Finding;
import com.ae2toolkit.module.craft.LocateTarget;
import com.ae2toolkit.module.craft.Severity;
import com.ae2toolkit.module.craft.StuckContext;
import com.ae2toolkit.module.craft.StuckContext.PendingPatternView;
import com.ae2toolkit.module.craft.StuckContext.ProviderView;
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
 * 规则：已加载的样板供应器节点离线（缺频道、断网或无电）。
 */
public final class ProviderOfflineRule implements StuckRule {

    @Override
    public Optional<Finding> check(StuckContext ctx) {
        Set<LocateTarget> targets = new LinkedHashSet<>();
        String firstPattern = null;
        String firstProvider = null;
        String firstDimension = null;
        int offlineCount = 0;

        for (PendingPatternView pattern : ctx.pendingPatterns()) {
            for (ProviderView provider : pattern.providers()) {
                if (provider.chunkLoaded() && !provider.nodeActive()) {
                    offlineCount++;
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
                }
            }
        }

        if (offlineCount == 0) {
            return Optional.empty();
        }

        Map<String, String> evidence = new LinkedHashMap<>();
        evidence.put("pattern", firstPattern);
        evidence.put("provider", firstProvider);
        evidence.put("dimension", firstDimension);
        evidence.put("offlineCount", String.valueOf(offlineCount));

        return Optional.of(new Finding(
                StuckReason.PROVIDER_OFFLINE,
                Severity.CRITICAL,
                evidence,
                StuckReason.PROVIDER_OFFLINE.getSuggestionKey(),
                List.copyOf(targets)
        ));
    }

    private static String formatPos(BlockPos pos) {
        return "(" + pos.getX() + ", " + pos.getY() + ", " + pos.getZ() + ")";
    }
}
