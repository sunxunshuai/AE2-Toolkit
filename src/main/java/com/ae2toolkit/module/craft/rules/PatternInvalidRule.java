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
 * 规则：待执行样板编码无效或已失效。
 */
public final class PatternInvalidRule implements StuckRule {

    @Override
    public Optional<Finding> check(StuckContext ctx) {
        Set<LocateTarget> targets = new LinkedHashSet<>();
        String firstPattern = null;
        String firstReason = null;
        String firstProvider = null;
        int invalidCount = 0;

        for (PendingPatternView pattern : ctx.pendingPatterns()) {
            if (!pattern.valid()) {
                invalidCount++;
                if (firstPattern == null) {
                    firstPattern = pattern.patternLabel();
                    firstReason = (pattern.invalidReason() == null || pattern.invalidReason().isBlank())
                            ? "unknown"
                            : pattern.invalidReason();
                }
                for (ProviderView provider : pattern.providers()) {
                    if (firstProvider == null) {
                        firstProvider = provider.label() + " " + formatPos(provider.pos());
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

        if (invalidCount == 0) {
            return Optional.empty();
        }

        Map<String, String> evidence = new LinkedHashMap<>();
        evidence.put("pattern", firstPattern);
        evidence.put("invalidReason", firstReason);
        evidence.put("invalidCount", String.valueOf(invalidCount));
        if (firstProvider != null) {
            evidence.put("provider", firstProvider);
        }

        return Optional.of(new Finding(
                StuckReason.PATTERN_INVALID,
                Severity.CRITICAL,
                evidence,
                StuckReason.PATTERN_INVALID.getSuggestionKey(),
                List.copyOf(targets)
        ));
    }

    private static String formatPos(BlockPos pos) {
        return "(" + pos.getX() + ", " + pos.getY() + ", " + pos.getZ() + ")";
    }
}
