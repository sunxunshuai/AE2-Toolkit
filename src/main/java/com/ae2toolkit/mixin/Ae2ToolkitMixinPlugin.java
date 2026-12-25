package com.ae2toolkit.mixin;

import com.ae2toolkit.module.health.MixinHookStatus;
import java.util.List;
import java.util.Set;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/**
 * Mixin 配置插件：在每个 Mixin 成功应用到目标类时向 MixinHookStatus 登记，
 * 用于启动日志汇总和 UI 缺失钩子降级提示。
 */
public final class Ae2ToolkitMixinPlugin implements IMixinConfigPlugin {
    @Override
    public void onLoad(String mixinPackage) {
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return true;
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
}
