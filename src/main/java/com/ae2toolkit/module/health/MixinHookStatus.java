package com.ae2toolkit.module.health;

import com.ae2toolkit.Ae2Toolkit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 记录 L1/L2 Mixin 钩子的实际挂载状态，启动时统一汇总日志并在 UI 中标注缺失指标。
 */
public final class MixinHookStatus {
    public static final String HOOK_TICK_TIMER = "TickManagerServiceMixin";
    public static final String HOOK_TICK_ACCESSOR = "TickManagerServiceAccessor";
    public static final String HOOK_STORAGE_BUS = "StorageBusPartMixin";
    public static final String HOOK_ME_INV_HANDLER = "MEInventoryHandlerMixin";
    public static final String HOOK_INTERFACE_LOGIC = "InterfaceLogicMixin";
    public static final String HOOK_INTERFACE_ACCESSOR = "InterfaceLogicAccessor";
    public static final String HOOK_IO_BUS = "IOBusPartMixin";
    public static final String HOOK_PATTERN_PROVIDER = "PatternProviderLogicMixin";
    public static final String HOOK_PATTERN_PROVIDER_ACCESSOR = "PatternProviderLogicAccessor";
    public static final String HOOK_BE_TICKER = "LevelChunkTickerMixin";

    private static final Map<String, String> EXPECTED_HOOKS = new LinkedHashMap<>();
    private static final Set<String> APPLIED_HOOKS = ConcurrentHashMap.newKeySet();
    private static volatile boolean loggedOnce = false;

    static {
        EXPECTED_HOOKS.put(HOOK_TICK_TIMER, "TickManagerService#unsafeTickingRequest (per-node tick timing)");
        EXPECTED_HOOKS.put(HOOK_TICK_ACCESSOR, "TickManagerService#awake/sleeping/currentTick (O(1) tracker read)");
        EXPECTED_HOOKS.put(HOOK_STORAGE_BUS, "StorageBusPart#tickingRequest/mountInventories (storage bus scan)");
        EXPECTED_HOOKS.put(HOOK_ME_INV_HANDLER, "MEInventoryHandler#insert/extract (storage bus IO)");
        EXPECTED_HOOKS.put(HOOK_INTERFACE_LOGIC, "InterfaceLogic#updateStorage (interface transfers)");
        EXPECTED_HOOKS.put(HOOK_INTERFACE_ACCESSOR, "InterfaceLogic#mainNode");
        EXPECTED_HOOKS.put(HOOK_IO_BUS, "IOBusPart#tickingRequest (import/export bus work)");
        EXPECTED_HOOKS.put(HOOK_PATTERN_PROVIDER, "PatternProviderLogic#pushPattern/sendStacksOut (pattern pushes)");
        EXPECTED_HOOKS.put(HOOK_PATTERN_PROVIDER_ACCESSOR, "PatternProviderLogic#mainNode");
        EXPECTED_HOOKS.put(HOOK_BE_TICKER, "LevelChunk$BoundTickingBlockEntity#tick (universal machine tick timing)");
    }

    private MixinHookStatus() {
    }

    /**
     * 由 Ae2ToolkitMixinPlugin#postApply 在目标类完成字节码增强后登记。
     */
    public static void markApplied(String mixinSimpleName) {
        if (mixinSimpleName != null && !mixinSimpleName.isEmpty()) {
            APPLIED_HOOKS.add(mixinSimpleName);
        }
    }

    public static boolean isApplied(String mixinSimpleName) {
        return APPLIED_HOOKS.contains(mixinSimpleName);
    }

    public static boolean isTickTimerAvailable() {
        return isApplied(HOOK_TICK_TIMER);
    }

    public static boolean isBlockEntityTimerAvailable() {
        return isApplied(HOOK_BE_TICKER);
    }

    public static boolean isAnyIoHookAvailable() {
        return isApplied(HOOK_STORAGE_BUS)
                || isApplied(HOOK_ME_INV_HANDLER)
                || isApplied(HOOK_INTERFACE_LOGIC)
                || isApplied(HOOK_IO_BUS)
                || isApplied(HOOK_PATTERN_PROVIDER);
    }

    public static List<String> getLoadedHooks() {
        List<String> loaded = new ArrayList<>();
        for (String name : EXPECTED_HOOKS.keySet()) {
            if (APPLIED_HOOKS.contains(name)) {
                loaded.add(name);
            }
        }
        return Collections.unmodifiableList(loaded);
    }

    public static List<String> getMissingHooks() {
        List<String> missing = new ArrayList<>();
        for (String name : EXPECTED_HOOKS.keySet()) {
            if (!APPLIED_HOOKS.contains(name)) {
                missing.add(name);
            }
        }
        return Collections.unmodifiableList(missing);
    }

    /**
     * 服务端启动时打印一次钩子挂载汇总日志。
     */
    public static void logStartupSummaryOnce() {
        if (loggedOnce) {
            return;
        }
        loggedOnce = true;
        List<String> loaded = getLoadedHooks();
        List<String> missing = getMissingHooks();
        Ae2Toolkit.LOGGER.info(
                "[ae2toolkit] Mixin hook summary: {}/{} loaded ({}); missing: {}",
                loaded.size(),
                EXPECTED_HOOKS.size(),
                loaded.isEmpty() ? "none" : String.join(", ", loaded),
                missing.isEmpty() ? "none" : String.join(", ", missing)
        );
    }
}
