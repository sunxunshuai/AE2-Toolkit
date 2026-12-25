package com.ae2toolkit.module.pattern;

/**
 * 样板输入或输出栈的不可变快照（脱离 AEKey / ItemStack 运行时引用，支持物品、流体及任意附属 AEKeyType）。
 */
public record PatternStackRef(
        String keyType,
        String keyId,
        String displayName,
        long amount
) {
    public PatternStackRef {
        keyType = (keyType == null || keyType.isBlank()) ? "item" : keyType;
        keyId = keyId != null ? keyId : "";
        displayName = (displayName == null || displayName.isBlank()) ? keyId : displayName;
        amount = Math.max(0L, amount);
    }

    /**
     * 规范化全限定键，例如 item:minecraft:iron_ingot 或 fluid:minecraft:water。
     */
    public String qualifiedKey() {
        return keyType + ":" + keyId;
    }
}
