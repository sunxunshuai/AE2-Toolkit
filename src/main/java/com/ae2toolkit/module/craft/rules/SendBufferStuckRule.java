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
 * 规则：样板供应器内部发送缓冲（sendList）积压且持续无法发空。
 */
public final class SendBufferStuckRule implements StuckRule {

    @Override
    public Optional<Finding> check(StuckContext ctx) {
        Set<LocateTarget> targets = new LinkedHashSet<>();
        String firstPattern = null;
        String firstProvider = null;
        String firstTarget = null;
        int maxBufferSize = 0;
        int affectedProviders = 0;

        boolean thresholdReached = ctx.stuckSeconds() >= ctx.stuckThresholdSeconds();

        for (PendingPatternView pattern : ctx.pendingPatterns()) {
            for (ProviderView provider : pattern.providers()) {
                if (!provider.chunkLoaded() || !provider.nodeActive()) {
                    continue;
                }
                boolean stuck = provider.sendBufferStuck()
                        || (provider.sendBufferSize() > 0 && thresholdReached);
                if (!stuck) {
                    continue;
                }

                affectedProviders++;
                maxBufferSize = Math.max(maxBufferSize, provider.sendBufferSize());
                if (firstPattern == null) {
                    firstPattern = pattern.patternLabel();
                }
                if (firstProvider == null) {
                    firstProvider = provider.label() + " " + formatPos(provider.pos());
                }

                TargetView linkTarget = pickPrimaryTarget(provider.targets());
                if (linkTarget != null) {
                    if (firstTarget == null) {
                        firstTarget = linkTarget.label() + " " + formatPos(linkTarget.pos());
                    }
                    targets.add(new LocateTarget(
                            provider.dimension(),
                            provider.pos(),
                            provider.side(),
                            provider.label(),
                            LocateTarget.COLOR_PROVIDER,
                            linkTarget.pos(),
                            linkTarget.label()
                    ));
                } else {
                    targets.add(new LocateTarget(
                            provider.dimension(),
                            provider.pos(),
                            provider.side(),
                            provider.label(),
                            LocateTarget.COLOR_PROVIDER
                    ));
                }
            }
        }

        if (affectedProviders == 0) {
            return Optional.empty();
        }

        Map<String, String> evidence = new LinkedHashMap<>();
        evidence.put("pattern", firstPattern);
        evidence.put("provider", firstProvider);
        if (firstTarget != null) {
            evidence.put("target", firstTarget);
        }
        evidence.put("sendBufferSize", String.valueOf(maxBufferSize));
        evidence.put("stuckSeconds", ctx.stuckSeconds() + "s");

        return Optional.of(new Finding(
                StuckReason.SEND_BUFFER_STUCK,
                Severity.HIGH,
                evidence,
                StuckReason.SEND_BUFFER_STUCK.getSuggestionKey(),
                List.copyOf(targets)
        ));
    }

    private static TargetView pickPrimaryTarget(List<TargetView> targets) {
        if (targets.isEmpty()) {
            return null;
        }
        for (TargetView target : targets) {
            if (target.chunkLoaded() && target.hasTarget()) {
                return target;
            }
        }
        return targets.get(0);
    }

    private static String formatPos(BlockPos pos) {
        return "(" + pos.getX() + ", " + pos.getY() + ", " + pos.getZ() + ")";
    }
}
