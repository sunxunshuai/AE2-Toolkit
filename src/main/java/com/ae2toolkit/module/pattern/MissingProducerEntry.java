package com.ae2toolkit.module.pattern;

import java.util.List;

/**
 * 缺失合成前置记录：某输入物既无任何有效样板产出，网络库存又 ≤ 0。
 */
public record MissingProducerEntry(
        String qualifiedKey,
        String displayName,
        long networkStored,
        List<String> affectedPatternKeys,
        List<PatternSlotRef> affectedSlots
) {
    public MissingProducerEntry {
        qualifiedKey = qualifiedKey != null ? qualifiedKey : "";
        displayName = (displayName == null || displayName.isBlank()) ? qualifiedKey : displayName;
        networkStored = Math.max(0L, networkStored);
        affectedPatternKeys = affectedPatternKeys == null ? List.of() : List.copyOf(affectedPatternKeys);
        affectedSlots = affectedSlots == null ? List.of() : List.copyOf(affectedSlots);
    }
}
