package com.ae2toolkit.module.craft;

import com.ae2toolkit.module.craft.rules.BlockingLockedRule;
import com.ae2toolkit.module.craft.rules.ChunkUnloadedRule;
import com.ae2toolkit.module.craft.rules.MachineIdleRule;
import com.ae2toolkit.module.craft.rules.MissingIngredientRule;
import com.ae2toolkit.module.craft.rules.NoReturnRule;
import com.ae2toolkit.module.craft.rules.NoTargetRule;
import com.ae2toolkit.module.craft.rules.PatternInvalidRule;
import com.ae2toolkit.module.craft.rules.ProviderOfflineRule;
import com.ae2toolkit.module.craft.rules.SendBufferStuckRule;
import com.ae2toolkit.module.craft.rules.TargetFullRule;
import com.ae2toolkit.module.craft.rules.UnknownFallbackRule;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 卡单诊断规则引擎：按可配置顺序执行规则，支持单次全量分析与按时间预算分片分析。
 */
public final class StuckAnalyzer {
    private static final Logger LOGGER = LoggerFactory.getLogger("ae2toolkit");

    public static final long DEFAULT_SLICE_BUDGET_NANOS = 2_000_000L; // 2 ms

    private static final StuckAnalyzer INSTANCE = new StuckAnalyzer(defaultRules());

    private volatile List<StuckRule> rules;
    private final List<StuckRule> customRules = new ArrayList<>();

    /**
     * 获取全局默认规则引擎单例（包含全部 11 条内置卡单规则）。
     */
    public static StuckAnalyzer getInstance() {
        return INSTANCE;
    }

    /**
     * 使用指定规则列表构造规则引擎（便于单元测试或自定义规则顺序）。
     */
    public StuckAnalyzer(List<StuckRule> rules) {
        Objects.requireNonNull(rules, "rules");
        this.rules = List.copyOf(rules);
    }

    /**
     * 注册自定义卡单诊断规则（插入在兜底规则 {@link UnknownFallbackRule} 之前执行）。
     */
    public synchronized void registerRule(StuckRule rule) {
        Objects.requireNonNull(rule, "rule");
        if (this.customRules.contains(rule)) {
            return;
        }
        this.customRules.add(rule);
        List<StuckRule> updated = new ArrayList<>(this.rules.size() + 1);
        boolean inserted = false;
        for (StuckRule existing : this.rules) {
            if (!inserted && isFallbackRule(existing)) {
                updated.add(rule);
                inserted = true;
            }
            updated.add(existing);
        }
        if (!inserted) {
            updated.add(rule);
        }
        this.rules = List.copyOf(updated);
    }

    /**
     * 清理通过开放 API 动态注册的自定义规则（仅供单元测试隔离使用）。
     */
    public synchronized void clearCustomRulesForTesting() {
        if (this.customRules.isEmpty()) {
            return;
        }
        List<StuckRule> cleaned = new ArrayList<>(this.rules.size());
        for (StuckRule r : this.rules) {
            if (!this.customRules.contains(r)) {
                cleaned.add(r);
            }
        }
        this.customRules.clear();
        this.rules = List.copyOf(cleaned);
    }

    /**
     * 按规则 ID 列表重新排列规则执行顺序；未在列表中出现的规则按原相对顺序排在后面。
     */
    public synchronized void setRuleOrder(List<String> orderedRuleIds) {
        if (orderedRuleIds == null || orderedRuleIds.isEmpty()) {
            return;
        }
        List<StuckRule> current = this.rules;
        Map<String, List<StuckRule>> byId = new LinkedHashMap<>();
        for (StuckRule rule : current) {
            byId.computeIfAbsent(rule.id(), k -> new ArrayList<>()).add(rule);
        }

        List<StuckRule> reordered = new ArrayList<>(current.size());
        for (String id : orderedRuleIds) {
            if (id == null) {
                continue;
            }
            List<StuckRule> matched = byId.remove(id);
            if (matched != null) {
                reordered.addAll(matched);
            }
        }
        for (List<StuckRule> remaining : byId.values()) {
            reordered.addAll(remaining);
        }
        this.rules = List.copyOf(reordered);
    }

    /**
     * 获取当前已注册规则的不可变列表。
     */
    public List<StuckRule> getRules() {
        return this.rules;
    }

    /**
     * 同步执行全部规则并返回按严重程度排序的诊断结论列表。
     */
    public List<Finding> analyze(StuckContext ctx) {
        Objects.requireNonNull(ctx, "ctx");
        SlicedAnalysis analysis = startSlicedAnalysis(ctx);
        while (analysis.step(Long.MAX_VALUE)) {
            // 单次大预算通常一轮即可完成
        }
        return analysis.getResult();
    }

    /**
     * 启动一次可分片执行的卡单诊断，便于挂载到 TickBudget 分帧执行。
     */
    public SlicedAnalysis startSlicedAnalysis(StuckContext ctx) {
        Objects.requireNonNull(ctx, "ctx");
        List<StuckRule> snapshot = this.rules;
        List<StuckRule> primary = new ArrayList<>(snapshot.size());
        StuckRule fallback = null;
        for (StuckRule rule : snapshot) {
            if (isFallbackRule(rule)) {
                if (fallback == null) {
                    fallback = rule;
                }
            } else {
                primary.add(rule);
            }
        }
        return new SlicedAnalysis(ctx, List.copyOf(primary), fallback);
    }

    private static List<StuckRule> defaultRules() {
        return List.of(
                new ChunkUnloadedRule(),
                new ProviderOfflineRule(),
                new PatternInvalidRule(),
                new SendBufferStuckRule(),
                new BlockingLockedRule(),
                new NoTargetRule(),
                new TargetFullRule(),
                new MissingIngredientRule(),
                new NoReturnRule(),
                new MachineIdleRule(),
                new UnknownFallbackRule()
        );
    }

    private static boolean isFallbackRule(StuckRule rule) {
        return rule instanceof UnknownFallbackRule;
    }

    private static Optional<Finding> evaluateSafely(StuckRule rule, StuckContext ctx) {
        try {
            Optional<Finding> result = rule.check(ctx);
            return result == null ? Optional.empty() : result;
        } catch (RuntimeException e) {
            LOGGER.warn("[ae2toolkit] StuckRule '{}' threw an exception during analysis", rule.id(), e);
            return Optional.empty();
        }
    }

    /**
     * 可分片执行的单次诊断会话。
     */
    public static final class SlicedAnalysis {
        private final StuckContext ctx;
        private final List<StuckRule> primaryRules;
        @Nullable
        private final StuckRule fallbackRule;

        private final List<Finding> collected = new ArrayList<>();
        private int nextIndex;
        private boolean done;
        private List<Finding> finalResult = List.of();

        private SlicedAnalysis(StuckContext ctx, List<StuckRule> primaryRules, @Nullable StuckRule fallbackRule) {
            this.ctx = ctx;
            this.primaryRules = primaryRules;
            this.fallbackRule = fallbackRule;
        }

        /**
         * 执行规则直至全部完成或超出 budgetNanos。每次调用至少执行 1 条规则以保证前进。
         *
         * @return 若仍有剩余规则待执行则返回 true，全部完成返回 false
         */
        public boolean step(long budgetNanos) {
            if (this.done) {
                return false;
            }
            long startNanos = System.nanoTime();
            long effectiveBudget = Math.max(0L, budgetNanos);
            int executed = 0;

            while (this.nextIndex < this.primaryRules.size()) {
                StuckRule rule = this.primaryRules.get(this.nextIndex++);
                evaluateSafely(rule, this.ctx).ifPresent(this.collected::add);
                executed++;

                if (this.nextIndex < this.primaryRules.size()
                        && (System.nanoTime() - startNanos) >= effectiveBudget) {
                    return true;
                }
            }

            if (this.collected.isEmpty() && this.fallbackRule != null) {
                if (executed > 0 && (System.nanoTime() - startNanos) >= effectiveBudget) {
                    return true;
                }
                evaluateSafely(this.fallbackRule, this.ctx).ifPresent(this.collected::add);
            }

            this.collected.sort(Comparator.comparingInt(finding -> finding.severity().getRank()));
            this.finalResult = List.copyOf(this.collected);
            this.done = true;
            return false;
        }

        /**
         * 是否已完成所有规则评估与结果排序。
         */
        public boolean isDone() {
            return this.done;
        }

        /**
         * 获取最终排序后的诊断结论（完成前返回空列表）。
         */
        public List<Finding> getResult() {
            return this.finalResult;
        }
    }
}
