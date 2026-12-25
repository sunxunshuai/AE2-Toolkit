package com.ae2toolkit.module.pattern;

/**
 * 样板批量原料替换的作用范围。
 */
public enum ReplaceScope {
    ALL_GRID("ae2toolkit.pattern.scope.all"),
    DEPENDENCY_RESULT("ae2toolkit.pattern.scope.dependency"),
    SELECTED_SLOTS("ae2toolkit.pattern.scope.selected");

    private final String translationKey;

    ReplaceScope(String translationKey) {
        this.translationKey = translationKey;
    }

    public String getTranslationKey() {
        return this.translationKey;
    }

    public static ReplaceScope byOrdinal(int idx) {
        ReplaceScope[] values = values();
        return (idx >= 0 && idx < values.length) ? values[idx] : ALL_GRID;
    }
}
