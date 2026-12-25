package com.ae2toolkit.module.pattern;

import java.util.List;

/**
 * 样板批量原料替换的不可变规则描述。
 * sourceSpec 支持精确物品 ID（如 {@code minecraft:iron_ingot}、{@code item:minecraft:iron_ingot}）或物品标签（如 {@code #c:ingots/iron}）。
 */
public record ReplaceSpec(
        String sourceSpec,
        String targetItemId,
        ReplaceScope scope,
        List<String> selectedSlotKeys
) {
    public ReplaceSpec {
        sourceSpec = sourceSpec == null ? "" : sourceSpec.trim();
        targetItemId = targetItemId == null ? "" : targetItemId.trim();
        scope = scope == null ? ReplaceScope.ALL_GRID : scope;
        selectedSlotKeys = selectedSlotKeys == null ? List.of() : List.copyOf(selectedSlotKeys);
    }
}
