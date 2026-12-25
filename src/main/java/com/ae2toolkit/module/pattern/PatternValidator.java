package com.ae2toolkit.module.pattern;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import org.jetbrains.annotations.Nullable;

/**
 * 纯逻辑样板校验辅助类：分类异常原因、汇总有效/失效统计、排序与关键字筛选（无 Minecraft 世界依赖，便于单元测试）。
 */
public final class PatternValidator {
    public static final String CODE_VALID = "";
    public static final String CODE_MISSING_CONTENT = "MISSING_CONTENT";
    public static final String CODE_RECIPE_NOT_FOUND = "RECIPE_NOT_FOUND";
    public static final String CODE_RECIPE_MISMATCH = "RECIPE_MISMATCH";
    public static final String CODE_EMPTY_RESULT = "EMPTY_RESULT";
    public static final String CODE_MISSING_COMPONENT = "MISSING_COMPONENT";
    public static final String CODE_DECODE_EXCEPTION = "DECODE_EXCEPTION";
    public static final String CODE_DECODE_NULL = "DECODE_NULL";

    private static final Set<String> KNOWN_CODES = Set.of(
            CODE_MISSING_CONTENT,
            CODE_RECIPE_NOT_FOUND,
            CODE_RECIPE_MISMATCH,
            CODE_EMPTY_RESULT,
            CODE_MISSING_COMPONENT,
            CODE_DECODE_EXCEPTION,
            CODE_DECODE_NULL
    );

    /**
     * 审计默认排序：失效样板优先，其次按供应器名称、维度、坐标、朝向与槽位号排序。
     */
    public static final Comparator<PatternEntrySnapshot> AUDIT_COMPARATOR = Comparator
            .comparing(PatternEntrySnapshot::valid)
            .thenComparing(e -> e.slot().providerLabel(), String.CASE_INSENSITIVE_ORDER)
            .thenComparing(e -> e.slot().dimension().toString())
            .thenComparingInt(e -> e.slot().pos().getX())
            .thenComparingInt(e -> e.slot().pos().getY())
            .thenComparingInt(e -> e.slot().pos().getZ())
            .thenComparingInt(e -> e.slot().side() == null ? -1 : e.slot().side().ordinal())
            .thenComparingInt(e -> e.slot().slotIndex());

    /**
     * 校验统计汇总。
     */
    public record ValidationSummary(
            int totalPatterns,
            int validPatterns,
            int invalidPatterns,
            Map<String, Integer> invalidReasonCounts
    ) {
        public ValidationSummary {
            invalidReasonCounts = invalidReasonCounts == null ? Map.of() : Map.copyOf(invalidReasonCounts);
        }
    }

    private PatternValidator() {
    }

    /**
     * 统计样板集合中的总数、有效数、失效数以及各失效原因计数。
     */
    public static ValidationSummary summarize(@Nullable List<PatternEntrySnapshot> entries) {
        if (entries == null || entries.isEmpty()) {
            return new ValidationSummary(0, 0, 0, Map.of());
        }
        int valid = 0;
        int invalid = 0;
        Map<String, Integer> reasons = new LinkedHashMap<>();
        for (PatternEntrySnapshot entry : entries) {
            if (entry == null) {
                continue;
            }
            if (entry.valid()) {
                valid++;
            } else {
                invalid++;
                String code = entry.invalidReasonCode().isBlank() ? CODE_DECODE_NULL : entry.invalidReasonCode();
                reasons.merge(code, 1, Integer::sum);
            }
        }
        return new ValidationSummary(valid + invalid, valid, invalid, reasons);
    }

    /**
     * 将失效原因码映射为语言键 ae2toolkit.pattern.invalid.*。
     */
    public static String translationKeyForReason(@Nullable String reasonCode) {
        if (reasonCode == null || reasonCode.isBlank()) {
            return "ae2toolkit.pattern.invalid.unknown";
        }
        String normalized = reasonCode.trim().toUpperCase(Locale.ROOT);
        if (KNOWN_CODES.contains(normalized)) {
            return "ae2toolkit.pattern.invalid." + normalized.toLowerCase(Locale.ROOT);
        }
        return "ae2toolkit.pattern.invalid.unknown";
    }

    /**
     * 根据解码过程中抛出的异常信息归类为标准失效原因码。
     */
    public static String classifyException(@Nullable Throwable cause) {
        if (cause == null) {
            return CODE_DECODE_NULL;
        }
        String msg = cause.getMessage();
        if (msg == null || msg.isBlank()) {
            return CODE_DECODE_EXCEPTION;
        }
        String lower = msg.toLowerCase(Locale.ROOT);
        if (lower.contains("missing content")) {
            return CODE_MISSING_CONTENT;
        }
        if (lower.contains("unknown recipe")) {
            return CODE_RECIPE_NOT_FOUND;
        }
        if (lower.contains("no longer matches") || lower.contains("non-vanilla smithing recipe")) {
            return CODE_RECIPE_MISMATCH;
        }
        if (lower.contains("empty item stack result") || lower.contains("primary") && lower.contains("null")) {
            return CODE_EMPTY_RESULT;
        }
        if (lower.contains("does not encode")) {
            return CODE_MISSING_COMPONENT;
        }
        return CODE_DECODE_EXCEPTION;
    }

    /**
     * 按关键字过滤样板列表（支持 invalid/valid、样板类型、失效原因码、物品/流体 ID 与显示名、供应器名及坐标）。
     */
    public static List<PatternEntrySnapshot> filterEntries(
            @Nullable List<PatternEntrySnapshot> entries,
            @Nullable String filter
    ) {
        if (entries == null || entries.isEmpty()) {
            return List.of();
        }
        if (filter == null || filter.isBlank()) {
            return entries;
        }
        String query = filter.trim().toLowerCase(Locale.ROOT);
        List<PatternEntrySnapshot> result = new ArrayList<>();
        for (PatternEntrySnapshot entry : entries) {
            if (entry != null && matchesFilter(entry, query)) {
                result.add(entry);
            }
        }
        return result;
    }

    private static boolean matchesFilter(PatternEntrySnapshot entry, String query) {
        if ("invalid".equals(query) || "broken".equals(query) || "error".equals(query)) {
            return !entry.valid();
        }
        if ("valid".equals(query) || "ok".equals(query)) {
            return entry.valid();
        }
        if (entry.type().name().toLowerCase(Locale.ROOT).contains(query)) {
            return true;
        }
        if (!entry.valid()) {
            if (entry.invalidReasonCode().toLowerCase(Locale.ROOT).contains(query)
                    || entry.invalidDetail().toLowerCase(Locale.ROOT).contains(query)) {
                return true;
            }
        }
        if (entry.rawSummary().toLowerCase(Locale.ROOT).contains(query)) {
            return true;
        }
        if (entry.patternKey().toLowerCase(Locale.ROOT).contains(query)) {
            return true;
        }
        PatternSlotRef slot = entry.slot();
        if (slot != null) {
            if (slot.providerLabel().toLowerCase(Locale.ROOT).contains(query)
                    || slot.dimension().toString().toLowerCase(Locale.ROOT).contains(query)) {
                return true;
            }
            BlockPos pos = slot.pos();
            String commaCoords = pos.getX() + "," + pos.getY() + "," + pos.getZ();
            String spaceCoords = pos.getX() + " " + pos.getY() + " " + pos.getZ();
            if (commaCoords.contains(query) || spaceCoords.contains(query)) {
                return true;
            }
        }
        for (PatternStackRef out : entry.outputs()) {
            if (matchesStack(out, query)) {
                return true;
            }
        }
        for (PatternStackRef in : entry.inputs()) {
            if (matchesStack(in, query)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesStack(PatternStackRef stack, String query) {
        return stack.qualifiedKey().toLowerCase(Locale.ROOT).contains(query)
                || stack.keyId().toLowerCase(Locale.ROOT).contains(query)
                || stack.displayName().toLowerCase(Locale.ROOT).contains(query);
    }
}
