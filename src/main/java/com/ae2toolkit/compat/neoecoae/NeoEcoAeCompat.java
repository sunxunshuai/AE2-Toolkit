package com.ae2toolkit.compat.neoecoae;

import com.ae2toolkit.Ae2Toolkit;
import com.ae2toolkit.module.craft.CraftCpuAdapter;

/**
 * NeoEcoAE（neoecoae）可选兼容入口：
 * 向 CraftCpuAdapter.Registry 注册 NeoEcoCraftCpuAdapter，使卡单诊断支持 ECOCraftingCPU。
 */
public final class NeoEcoAeCompat {
    private NeoEcoAeCompat() {
    }

    /**
     * 初始化 NeoEcoAE 兼容适配器（仅在 ModList.get().isLoaded("neoecoae") 为 true 时调用）。
     */
    public static void init() {
        CraftCpuAdapter.Registry.register(NeoEcoCraftCpuAdapter.INSTANCE);
        Ae2Toolkit.LOGGER.info("[ae2toolkit] NeoEcoAE compat enabled (NeoEcoCraftCpuAdapter registered)");
    }
}
