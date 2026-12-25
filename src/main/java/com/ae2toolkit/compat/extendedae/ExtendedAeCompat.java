package com.ae2toolkit.compat.extendedae;

import appeng.api.networking.crafting.ICraftingProvider;
import com.ae2toolkit.Ae2Toolkit;
import com.ae2toolkit.module.craft.StuckContext;
import java.util.Optional;
import org.jetbrains.annotations.Nullable;

/**
 * ExtendedAE（extendedae）可选兼容入口：
 * - TileExPatternProvider / PartExPatternProvider 均实现 AE2 PatternProviderLogicHost，核心层已原生覆盖；
 * - TileAssemblerMatrixPattern（样板总成矩阵）直接实现 ICraftingProvider + PatternContainer，由本类提供只读体检适配；
 * - PartSpecialStorageBus 扫描计数由 mixins.ae2toolkit.compat.json 中 @Pseudo PartSpecialStorageBusMixin 覆盖。
 */
public final class ExtendedAeCompat {
    private static final String MATRIX_PATTERN_CLASS_NAME =
            "com.glodblock.github.extendedae.common.tileentities.matrix.TileAssemblerMatrixPattern";

    @Nullable
    private static final Class<?> MATRIX_PATTERN_CLASS = resolveClass(MATRIX_PATTERN_CLASS_NAME);

    private ExtendedAeCompat() {
    }

    /**
     * 初始化 ExtendedAE 兼容适配器（仅在 ModList.get().isLoaded("extendedae") 为 true 时调用）。
     */
    public static void init() {
        Ae2Toolkit.LOGGER.info(
                "[ae2toolkit] ExtendedAE compat enabled (AssemblerMatrix inspector={}, PartSpecialStorageBus mixin registered)",
                MATRIX_PATTERN_CLASS != null ? "ready" : "class-not-found"
        );
    }

    /**
     * 判断给定 ICraftingProvider 是否为 ExtendedAE 样板总成矩阵（TileAssemblerMatrixPattern）。
     */
    public static boolean isAssemblerMatrixPattern(@Nullable ICraftingProvider provider) {
        return provider != null && MATRIX_PATTERN_CLASS != null && MATRIX_PATTERN_CLASS.isInstance(provider);
    }

    /**
     * 读取 ExtendedAE 样板总成矩阵的只读多方块状态（成型/在线/忙碌/线程数/输出缓冲）。
     */
    public static Optional<AssemblerMatrixStatus> readAssemblerMatrixStatus(@Nullable ICraftingProvider provider) {
        if (!isAssemblerMatrixPattern(provider)) {
            return Optional.empty();
        }
        try {
            return AssemblerMatrixInspector.readStatus(provider);
        } catch (Throwable t) {
            Ae2Toolkit.LOGGER.debug("[ae2toolkit] Failed to read ExtendedAE Assembler Matrix status", t);
            return Optional.empty();
        }
    }

    /**
     * 将 ExtendedAE 样板总成矩阵（TileAssemblerMatrixPattern）转换为卡单诊断可用的只读 ProviderView。
     */
    public static Optional<StuckContext.ProviderView> inspectAssemblerMatrix(@Nullable ICraftingProvider provider) {
        if (!isAssemblerMatrixPattern(provider)) {
            return Optional.empty();
        }
        try {
            return AssemblerMatrixInspector.inspectAsProviderView(provider);
        } catch (Throwable t) {
            Ae2Toolkit.LOGGER.debug("[ae2toolkit] Failed to inspect ExtendedAE Assembler Matrix", t);
            return Optional.empty();
        }
    }

    /**
     * ExtendedAE 样板总成矩阵多方块只读快照。
     */
    public record AssemblerMatrixStatus(
            boolean formed,
            boolean nodeActive,
            boolean busy,
            int crafterCount,
            int totalThreads,
            int busyThreads,
            int speedCores,
            long bufferedOutputs,
            int congestedCrafters
    ) {
    }

    @Nullable
    private static Class<?> resolveClass(String name) {
        try {
            return Class.forName(name, false, ExtendedAeCompat.class.getClassLoader());
        } catch (Throwable ignored) {
            return null;
        }
    }
}
