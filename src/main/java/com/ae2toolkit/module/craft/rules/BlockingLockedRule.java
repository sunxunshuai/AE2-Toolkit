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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.BlockPos;

/**
 * 规则：样板供应器因阻挡模式（目标内仍含原料）或锁定合成模式（等待红石/产物）而拒绝推送。
 */
public final class BlockingLockedRule implements StuckRule {

    @Override
    public Optional<Finding> check(StuckContext ctx) {
        Set<LocateTarget> targets = new LinkedHashSet<>();
        String firstPattern = null;
        String firstProvider = null;
        String firstTarget = null;
        String firstLockReason = null;
        boolean anyBlockingHit = false;
        int affectedProviders = 0;

        for (PendingPatternView pattern : ctx.pendingPatterns()) {
            for (ProviderView provider : pattern.providers()) {
                if (!provider.chunkLoaded() || !provider.nodeActive()) {
                    continue;
                }

                List<TargetView> blockingTargets = new ArrayList<>();
                if (provider.blockingMode()) {
                    for (TargetView target : provider.targets()) {
                        if (target.chunkLoaded() && target.hasTarget() && target.containsPatternInput()) {
                            blockingTargets.add(target);
                        }
                    }
                }

                boolean lockedByMode = !provider.lockReason().isBlank()
                        && !"NONE".equalsIgnoreCase(provider.lockReason());

                if (blockingTargets.isEmpty() && !lockedByMode) {
                    continue;
                }

                affectedProviders++;
                if (!blockingTargets.isEmpty()) {
                    anyBlockingHit = true;
                }
                if (firstPattern == null) {
                    firstPattern = pattern.patternLabel();
                }
                if (firstProvider == null) {
                    firstProvider = provider.label() + " " + formatPos(provider.pos());
                }
                if (firstLockReason == null) {
                    firstLockReason = provider.lockReason();
                }

                if (!blockingTargets.isEmpty()) {
                    for (TargetView blocked : blockingTargets) {
                        if (firstTarget == null) {
                            firstTarget = blocked.label() + " " + formatPos(blocked.pos());
                        }
                        targets.add(new LocateTarget(
                                provider.dimension(),
                                provider.pos(),
                                provider.side(),
                                provider.label(),
                                LocateTarget.COLOR_PROVIDER,
                                blocked.pos(),
                                blocked.label()
                        ));
                    }
                } else {
                    TargetView primaryTarget = pickPrimaryTarget(provider.targets());
                    if (primaryTarget != null) {
                        if (firstTarget == null) {
                            firstTarget = primaryTarget.label() + " " + formatPos(primaryTarget.pos());
                        }
                        targets.add(new LocateTarget(
                                provider.dimension(),
                                provider.pos(),
                                provider.side(),
                                provider.label(),
                                LocateTarget.COLOR_PROVIDER,
                                primaryTarget.pos(),
                                primaryTarget.label()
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
        evidence.put("blockingMode", String.valueOf(anyBlockingHit));
        evidence.put("lockReason", firstLockReason);

        return Optional.of(new Finding(
                StuckReason.BLOCKING_LOCKED,
                Severity.HIGH,
                evidence,
                StuckReason.BLOCKING_LOCKED.getSuggestionKey(),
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
