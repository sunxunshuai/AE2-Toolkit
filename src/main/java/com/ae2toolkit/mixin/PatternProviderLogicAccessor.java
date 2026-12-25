package com.ae2toolkit.mixin;

import appeng.api.networking.IManagedGridNode;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.helpers.patternprovider.PatternProviderLogic;
import appeng.helpers.patternprovider.PatternProviderLogicHost;
import java.util.List;
import java.util.Set;
import net.minecraft.core.Direction;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * L1 只读 Accessor：读取 PatternProviderLogic 内部只读状态（全部用于卡单诊断与 IO 归属）。
 */
@Mixin(value = PatternProviderLogic.class, remap = false)
public interface PatternProviderLogicAccessor {
    @Accessor("mainNode")
    IManagedGridNode ae2toolkit$getMainNode();

    @Accessor("host")
    PatternProviderLogicHost ae2toolkit$getHost();

    @Accessor("actionSource")
    IActionSource ae2toolkit$getActionSource();

    @Accessor("patternInputs")
    Set<AEKey> ae2toolkit$getPatternInputs();

    @Accessor("sendList")
    List<GenericStack> ae2toolkit$getSendList();

    @Accessor("sendDirection")
    @Nullable
    Direction ae2toolkit$getSendDirection();
}
