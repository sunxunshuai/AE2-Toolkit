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
 * 规则：启发式检测到目标机器具备 FE 能量能力但当前电量为 0，可能因断电停机导致卡单。
 */
public final class MachineIdleRule implements StuckRule {

    @Override
    public Optional<Finding> check(StuckContext ctx) {
        Set<LocateTarget> targets = new LinkedHashSet<>();
        String firstPattern = null;
        String firstProvider = null;
        String firstTarget = null;
        String firstEnergy = null;
        int idleMachineCount = 0;

        for (PendingPatternView pattern : ctx.pendingPatterns()) {
            for (ProviderView provider : pattern.providers()) {
                for (TargetView target : provider.targets()) {
                    if (!target.chunkLoaded()
                            || !target.hasTarget()
                            || !target.hasEnergyCapability()
                            || target.energyStored() > 0) {
                        continue;
                    }

                    idleMachineCount++;
                    if (firstPattern == null) {
                        firstPattern = pattern.patternLabel();
                    }
                    if (firstProvider == null) {
                        firstProvider = provider.label() + " " + formatPos(provider.pos());
                    }
                    if (firstTarget == null) {
                        firstTarget = target.label() + " " + formatPos(target.pos());
                        firstEnergy = Math.max(0, target.energyStored()) + " / " + target.maxEnergyStored() + " FE";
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

        if (idleMachineCount == 0) {
            return Optional.empty();
        }

        Map<String, String> evidence = new LinkedHashMap<>();
        evidence.put("pattern", firstPattern);
        evidence.put("provider", firstProvider);
        evidence.put("target", firstTarget);
        evidence.put("energy", firstEnergy);
        evidence.put("idleMachineCount", String.valueOf(idleMachineCount));

        return Optional.of(new Finding(
                StuckReason.MACHINE_IDLE,
                Severity.MEDIUM,
                evidence,
                StuckReason.MACHINE_IDLE.getSuggestionKey(),
                List.copyOf(targets)
        ));
    }

    private static String formatPos(BlockPos pos) {
        return "(" + pos.getX() + ", " + pos.getY() + ", " + pos.getZ() + ")";
    }
}
