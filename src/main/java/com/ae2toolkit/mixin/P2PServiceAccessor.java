package com.ae2toolkit.mixin;

import appeng.me.service.P2PService;
import appeng.parts.p2p.P2PTunnelPart;
import com.google.common.collect.Multimap;
import java.util.HashMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * L1 只读 Accessor：读取 P2PService 内部 inputs / outputs 映射（避免公共 getOutputs 隐藏孤立输出端）。
 */
@Mixin(value = P2PService.class, remap = false)
public interface P2PServiceAccessor {
    @Accessor("inputs")
    HashMap<Short, P2PTunnelPart<?>> ae2toolkit$getInputs();

    @Accessor("outputs")
    Multimap<Short, P2PTunnelPart<?>> ae2toolkit$getOutputs();
}
