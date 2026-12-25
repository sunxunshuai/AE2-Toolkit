package com.ae2toolkit.mixin.compat;

import com.ae2toolkit.module.health.MixinHookStatus;
import java.util.List;
import java.util.Set;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.fml.loading.moddiscovery.ModInfo;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/**
 * 可选模组兼容 Mixin 插件：
 * - 仅在对应可选模组（如 extendedae）存在时才应用兼容 Mixin；
 * - 未安装目标模组时静默跳过，零报错、零额外开销。
 */
public final class CompatMixinPlugin implements IMixinConfigPlugin {
    @Override
    public void onLoad(String mixinPackage) {
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (targetClassName == null || targetClassName.isBlank()) {
            return false;
        }
        if (targetClassName.startsWith("com.glodblock.github.extendedae.")) {
            return isModPresent("extendedae", targetClassName);
        }
        return isClassPresent(targetClassName);
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
        int lastDot = mixinClassName.lastIndexOf('.');
        String simpleName = lastDot >= 0 ? mixinClassName.substring(lastDot + 1) : mixinClassName;
        MixinHookStatus.markApplied(simpleName);
    }

    private static boolean isModPresent(String modId, String targetClassName) {
        try {
            ModList modList = ModList.get();
            if (modList != null) {
                return modList.isLoaded(modId);
            }
            LoadingModList loading = LoadingModList.get();
            if (loading != null) {
                return loading.getMods().stream()
                        .map(ModInfo::getModId)
                        .anyMatch(modId::equals);
            }
        } catch (Throwable ignored) {
            // 无 FML 环境时回退到类路径检测
        }
        return isClassPresent(targetClassName);
    }

    private static boolean isClassPresent(String className) {
        String resource = className.replace('.', '/') + ".class";
        ClassLoader cl = CompatMixinPlugin.class.getClassLoader();
        return cl != null && cl.getResource(resource) != null;
    }
}
