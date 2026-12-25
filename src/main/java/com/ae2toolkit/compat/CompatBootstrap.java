package com.ae2toolkit.compat;

import appeng.api.networking.crafting.ICraftingProvider;
import com.ae2toolkit.Ae2Toolkit;
import com.ae2toolkit.compat.ae2wtlib.Ae2WtLibCompat;
import com.ae2toolkit.compat.extendedae.ExtendedAeCompat;
import com.ae2toolkit.compat.neoecoae.NeoEcoAeCompat;
import com.ae2toolkit.module.craft.StuckContext;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import org.jetbrains.annotations.Nullable;

/**
 * 可选附属模组兼容引导器（AGENTS.md Rule 9 严格隔离边界）：
 * - 本类不直接导入任何可选模组类（ExtendedAE / NeoEcoAE / Jade / AE2wtlib）；
 * - 仅在 ModList.get().isLoaded(modid) 为 true 时才触达对应子包入口；
 * - 每个兼容初始化包裹 try/catch (Throwable)，版本不匹配时记录告警并平滑降级，绝不阻断启动。
 */
public final class CompatBootstrap {
    public static final String MOD_EXTENDED_AE = "extendedae";
    public static final String MOD_EXTENDED_AE_PLUS = "extendedae_plus";
    public static final String MOD_NEO_ECO_AE = "neoecoae";
    public static final String MOD_JADE = "jade";
    public static final String MOD_AE2_WTLIB = "ae2wtlib";

    private static final Set<String> ACTIVE_COMPAT_MODS = ConcurrentHashMap.newKeySet();
    private static volatile boolean initialized = false;

    private CompatBootstrap() {
    }

    /**
     * 在模组构造阶段调用，按已加载的可选模组初始化对应适配层。
     */
    public static void init(@Nullable IEventBus modEventBus) {
        if (initialized) {
            return;
        }
        initialized = true;

        if (isModLoaded(MOD_EXTENDED_AE)) {
            try {
                ExtendedAeCompat.init();
                ACTIVE_COMPAT_MODS.add(MOD_EXTENDED_AE);
            } catch (Throwable t) {
                Ae2Toolkit.LOGGER.warn("[ae2toolkit] ExtendedAE compat initialization failed; degrading gracefully", t);
            }
        }

        if (isModLoaded(MOD_EXTENDED_AE_PLUS)) {
            // ExtendedAE Plus 样板供应器复用 AE2 PatternProviderLogicHost / ICraftingProvider，无需额外入侵
            ACTIVE_COMPAT_MODS.add(MOD_EXTENDED_AE_PLUS);
        }

        if (isModLoaded(MOD_NEO_ECO_AE)) {
            try {
                NeoEcoAeCompat.init();
                ACTIVE_COMPAT_MODS.add(MOD_NEO_ECO_AE);
            } catch (Throwable t) {
                Ae2Toolkit.LOGGER.warn("[ae2toolkit] NeoEcoAE compat initialization failed; degrading gracefully", t);
            }
        }

        if (isModLoaded(MOD_AE2_WTLIB)) {
            try {
                Ae2WtLibCompat.init();
                ACTIVE_COMPAT_MODS.add(MOD_AE2_WTLIB);
            } catch (Throwable t) {
                Ae2Toolkit.LOGGER.warn("[ae2toolkit] AE2wtlib compat initialization failed; degrading gracefully", t);
            }
        }

        if (isModLoaded(MOD_JADE)) {
            // Jade 自行通过 @WailaPlugin 注解扫描加载 Ae2ToolkitJadePlugin，此处仅登记状态不触碰 Jade 类
            ACTIVE_COMPAT_MODS.add(MOD_JADE);
        }

        List<String> sorted = new ArrayList<>(ACTIVE_COMPAT_MODS);
        Collections.sort(sorted);
        Ae2Toolkit.LOGGER.info(
                "[ae2toolkit] Optional compat modules active: {}",
                sorted.isEmpty() ? "none" : String.join(", ", sorted)
        );
    }

    /**
     * 返回当前已成功启用的可选兼容模组 ID 不可变集合（供自检命令与测试查询）。
     */
    public static Set<String> getActiveCompatMods() {
        List<String> sorted = new ArrayList<>(ACTIVE_COMPAT_MODS);
        Collections.sort(sorted);
        return Collections.unmodifiableSet(new LinkedHashSet<>(sorted));
    }

    /**
     * 检查指定可选模组的兼容模块是否已激活。
     */
    public static boolean isCompatActive(String modId) {
        return modId != null && ACTIVE_COMPAT_MODS.contains(modId);
    }

    /**
     * 供核心合成诊断逻辑调用的可选 ICraftingProvider 扩展检查入口（例如 ExtendedAE 样板总成矩阵）。
     * 未加载对应可选模组时零开销返回 Optional.empty()，不触发任何可选类加载。
     */
    public static Optional<StuckContext.ProviderView> inspectOptionalProvider(@Nullable ICraftingProvider provider) {
        if (provider == null) {
            return Optional.empty();
        }
        if (isCompatActive(MOD_EXTENDED_AE)) {
            try {
                Optional<StuckContext.ProviderView> matrixView = ExtendedAeCompat.inspectAssemblerMatrix(provider);
                if (matrixView.isPresent()) {
                    return matrixView;
                }
            } catch (Throwable t) {
                Ae2Toolkit.LOGGER.debug("[ae2toolkit] Optional ExtendedAE provider inspection failed", t);
            }
        }
        return Optional.empty();
    }

    /**
     * 安全检测指定模组是否已由 NeoForge 加载（在无 ModList 的纯 JUnit 环境下安全返回 false）。
     */
    static boolean isModLoaded(String modId) {
        if (modId == null || modId.isBlank()) {
            return false;
        }
        try {
            ModList modList = ModList.get();
            return modList != null && modList.isLoaded(modId);
        } catch (Throwable ignored) {
            return false;
        }
    }
}
