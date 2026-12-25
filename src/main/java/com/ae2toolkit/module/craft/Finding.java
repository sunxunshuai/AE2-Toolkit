package com.ae2toolkit.module.craft;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 单条卡单诊断规则的不可变结论。
 */
public record Finding(
        StuckReason reason,
        Severity severity,
        Map<String, String> evidence,
        String suggestionKey,
        List<LocateTarget> targets
) {
    public Finding {
        evidence = evidence == null
                ? Collections.emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(evidence));
        suggestionKey = (suggestionKey == null || suggestionKey.isBlank())
                ? reason.getSuggestionKey()
                : suggestionKey;
        targets = targets == null ? List.of() : List.copyOf(targets);
    }
}
