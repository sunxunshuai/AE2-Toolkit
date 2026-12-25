package com.ae2toolkit.compat.ae2wtlib;

import com.ae2toolkit.Ae2Toolkit;
import java.lang.reflect.Method;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * AE2 Wireless Terminals Library（ae2wtlib）可选兼容入口：
 * - 检测并登记 ae2wtlib 存在状态，不强耦合其嵌套 jar-in-jar API（de.mari_023.ae2wtlib_api）；
 * - 通过一次性缓存反射提供安全的通用无线终端识别辅助方法，版本变化时自动降级返回 false。
 */
public final class Ae2WtLibCompat {
    private static volatile boolean initialized = false;
    private static volatile boolean apiResolved = false;
    @Nullable
    private static volatile Object apiInstance;
    @Nullable
    private static volatile Method isUniversalTerminalMethod;

    private Ae2WtLibCompat() {
    }

    /**
     * 初始化 AE2wtlib 兼容检测（仅在 ModList.get().isLoaded("ae2wtlib") 为 true 时调用）。
     */
    public static void init() {
        initialized = true;
        resolveApi();
        Ae2Toolkit.LOGGER.info(
                "[ae2toolkit] AE2wtlib compat enabled (universal terminal helper={})",
                isUniversalTerminalMethod != null ? "ready" : "stub"
        );
    }

    public static boolean isInitialized() {
        return initialized;
    }

    /**
     * 判断给定物品是否为 AE2wtlib 通用无线终端（WUT）；API 不可用时安全返回 false。
     */
    public static boolean isUniversalTerminal(@Nullable ItemStack stack) {
        if (!initialized || stack == null || stack.isEmpty()) {
            return false;
        }
        Method m = isUniversalTerminalMethod;
        Object inst = apiInstance;
        if (m == null || inst == null) {
            return false;
        }
        try {
            Object res = m.invoke(inst, stack.getItem());
            return Boolean.TRUE.equals(res);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void resolveApi() {
        if (apiResolved) {
            return;
        }
        synchronized (Ae2WtLibCompat.class) {
            if (apiResolved) {
                return;
            }
            try {
                Class<?> implClass = Class.forName(
                        "de.mari_023.ae2wtlib.AE2wtlibAPIImplementation",
                        false,
                        Ae2WtLibCompat.class.getClassLoader()
                );
                Object instance = implClass.getDeclaredConstructor().newInstance();
                Method method = implClass.getMethod("isUniversalTerminal", Item.class);
                apiInstance = instance;
                isUniversalTerminalMethod = method;
            } catch (Throwable t) {
                Ae2Toolkit.LOGGER.debug("[ae2toolkit] AE2wtlib API reflection helper unavailable; running in detection stub mode", t);
            } finally {
                apiResolved = true;
            }
        }
    }
}
