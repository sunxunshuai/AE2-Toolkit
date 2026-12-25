package com.ae2toolkit.module.craft.rules;

import com.ae2toolkit.module.craft.Finding;
import com.ae2toolkit.module.craft.Severity;
import com.ae2toolkit.module.craft.StuckContext;
import com.ae2toolkit.module.craft.StuckReason;
import com.ae2toolkit.module.craft.StuckRule;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 兜底规则：当所有前置规则均未命中时，输出 UNKNOWN 结论并附带原始调试摘要。
 */
public final class UnknownFallbackRule implements StuckRule {

    @Override
    public Optional<Finding> check(StuckContext ctx) {
        Map<String, String> evidence = new LinkedHashMap<>();
        String cpu = (ctx.cpuName() == null || ctx.cpuName().isBlank()) ? ctx.cpuKey() : ctx.cpuName();
        evidence.put("cpu", cpu);
        evidence.put("output", ctx.outputLabel());
        evidence.put("stuckSeconds", ctx.stuckSeconds() + "s");
        evidence.put("progress", ctx.progress() + " / " + ctx.totalItems());
        evidence.put("suspended", String.valueOf(ctx.jobSuspended()));
        evidence.put("cantStoreItems", String.valueOf(ctx.cantStoreItems()));
        evidence.put("degraded", ctx.degraded()
                ? (ctx.degradedNote().isBlank() ? "true" : ctx.degradedNote())
                : "false");
        evidence.put("raw", ctx.rawDebugSummary());

        return Optional.of(new Finding(
                StuckReason.UNKNOWN,
                Severity.INFO,
                evidence,
                StuckReason.UNKNOWN.getSuggestionKey(),
                List.of()
        ));
    }
}
