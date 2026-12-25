package com.ae2toolkit.module.craft;

import java.util.Optional;

/**
 * 卡单诊断规则接口：一个原因一个独立实现类，放于 com.ae2toolkit.module.craft.rules。
 */
@FunctionalInterface
public interface StuckRule {
    /**
     * 检查上下文是否命中该卡单原因；未命中返回 Optional.empty()。
     */
    Optional<Finding> check(StuckContext ctx);

    /**
     * 规则唯一标识符（默认类名，用于可配置顺序与日志）。
     */
    default String id() {
        return getClass().getSimpleName();
    }
}
