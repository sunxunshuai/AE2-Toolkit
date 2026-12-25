package com.ae2toolkit.core.ae2access;

import appeng.api.networking.GridFlags;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.parts.IPartHost;
import appeng.me.service.P2PService;
import appeng.parts.AEBasePart;
import appeng.parts.p2p.FEP2PTunnelPart;
import appeng.parts.p2p.FluidP2PTunnelPart;
import appeng.parts.p2p.ItemP2PTunnelPart;
import appeng.parts.p2p.LightP2PTunnelPart;
import appeng.parts.p2p.MEP2PTunnelPart;
import appeng.parts.p2p.P2PTunnelPart;
import appeng.parts.p2p.RedstoneP2PTunnelPart;
import com.google.common.collect.Multimap;
import com.ae2toolkit.mixin.AEBasePartAccessor;
import com.ae2toolkit.mixin.P2PServiceAccessor;
import com.ae2toolkit.module.p2p.P2PType;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jetbrains.annotations.Nullable;

/**
 * 集中封装 AE2 P2PService / P2PTunnelPart / AEBasePart.customName 的内部读写访问。
 * 真实签名核实记录见 docs/API_NOTES.md §11。
 */
public final class Ae2P2PAccess {
    private static volatile Field customNameField;
    private static volatile boolean customNameFieldResolved;

    private Ae2P2PAccess() {
    }

    /**
     * 枚举给定网络中的全部 P2P 隧道（包含无输入端的孤立输出端与未调谐隧道）。
     * 优先经 P2PServiceAccessor 读取 inputs/outputs，同时遍历 grid.getNodes() 兜底合并（跳过 ME P2P 无 REQUIRE_CHANNEL 的外侧节点）。
     */
    public static List<P2PTunnelPart<?>> collectAllTunnels(IGrid grid) {
        Set<P2PTunnelPart<?>> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        List<P2PTunnelPart<?>> result = new ArrayList<>();

        try {
            P2PService service = P2PService.get(grid);
            if (service instanceof P2PServiceAccessor acc) {
                if (acc.ae2toolkit$getInputs() != null) {
                    for (P2PTunnelPart<?> part : acc.ae2toolkit$getInputs().values()) {
                        if (part != null && seen.add(part)) {
                            result.add(part);
                        }
                    }
                }
                Multimap<Short, P2PTunnelPart<?>> outs = acc.ae2toolkit$getOutputs();
                if (outs != null) {
                    for (P2PTunnelPart<?> part : outs.values()) {
                        if (part != null && seen.add(part)) {
                            result.add(part);
                        }
                    }
                }
            }
        } catch (Throwable t) {
            Ae2GridAccess.warnOnce("p2p.serviceAccessor", "Failed to read P2PService inputs/outputs via accessor", t);
        }

        // 同时扫一遍 grid.getNodes()，捕获 P2PServiceAccessor 不可用时或 freq==0 未进入映射的隧道
        try {
            for (IGridNode node : grid.getNodes()) {
                if (node.getOwner() instanceof P2PTunnelPart<?> tunnel) {
                    // API_NOTES §11：ME P2P 挂载内外两节点，跳过外侧无 REQUIRE_CHANNEL 的节点避免重复计数
                    if (tunnel instanceof MEP2PTunnelPart && !node.hasFlag(GridFlags.REQUIRE_CHANNEL)) {
                        continue;
                    }
                    if (seen.add(tunnel)) {
                        result.add(tunnel);
                    }
                }
            }
        } catch (Throwable t) {
            Ae2GridAccess.warnOnce("p2p.scanNodes", "Failed to scan grid nodes for P2PTunnelPart", t);
        }

        return result;
    }

    /**
     * 识别 P2P 隧道类型。
     */
    public static P2PType classifyTunnel(P2PTunnelPart<?> tunnel) {
        if (tunnel instanceof MEP2PTunnelPart) {
            return P2PType.ME;
        }
        if (tunnel instanceof ItemP2PTunnelPart) {
            return P2PType.ITEM;
        }
        if (tunnel instanceof FluidP2PTunnelPart) {
            return P2PType.FLUID;
        }
        if (tunnel instanceof FEP2PTunnelPart) {
            return P2PType.FE;
        }
        if (tunnel instanceof RedstoneP2PTunnelPart) {
            return P2PType.REDSTONE;
        }
        if (tunnel instanceof LightP2PTunnelPart) {
            return P2PType.LIGHT;
        }
        return P2PType.OTHER;
    }

    /**
     * 读取隧道图标对应的注册物品 ID。
     */
    public static ResourceLocation getTunnelItemId(P2PTunnelPart<?> tunnel) {
        try {
            return BuiltInRegistries.ITEM.getKey(tunnel.getPartItem().asItem());
        } catch (Throwable t) {
            return ResourceLocation.fromNamespaceAndPath("minecraft", "barrier");
        }
    }

    /**
     * 判断 ME P2P（或其它 P2P）是否缺频道（包含载波侧缺频道与 ME P2P 外侧缺频道）。
     */
    public static boolean isTunnelMissingChannel(P2PTunnelPart<?> tunnel) {
        try {
            if (tunnel.isMissingChannel()) {
                return true;
            }
            if (tunnel instanceof MEP2PTunnelPart meTunnel) {
                IGridNode outer = meTunnel.getExternalFacingNode();
                if (outer != null && !outer.meetsChannelRequirements()) {
                    return true;
                }
            }
        } catch (Throwable t) {
            Ae2GridAccess.warnOnce("p2p.missingChannel", "Failed to check P2P channel state", t);
        }
        return false;
    }

    /**
     * 读取隧道原生自定义名称（可能为空字符串）。
     */
    public static String getNativeCustomName(P2PTunnelPart<?> tunnel) {
        try {
            Component custom = tunnel.getCustomName();
            return custom != null ? custom.getString() : "";
        } catch (Throwable t) {
            return "";
        }
    }

    /**
     * 将自定义名称写入 AEBasePart 原生 customName 字段并标记宿主存盘与同步。
     * 若 Accessor 与反射均不可用则返回 false，调用方可回退写入 P2PNameStore（SavedData）。
     */
    public static boolean setNativeCustomName(P2PTunnelPart<?> tunnel, @Nullable Component newName) {
        boolean written = false;
        try {
            if (tunnel instanceof AEBasePartAccessor acc) {
                acc.ae2toolkit$setCustomName(newName);
                written = true;
            } else {
                Field f = resolveCustomNameField();
                if (f != null) {
                    f.set(tunnel, newName);
                    written = true;
                }
            }
            if (written) {
                IPartHost host = tunnel.getHost();
                if (host != null) {
                    host.markForSave();
                    host.markForUpdate();
                }
            }
        } catch (Throwable t) {
            Ae2GridAccess.warnOnce("p2p.setCustomName", "Failed to write AEBasePart#customName natively", t);
            return false;
        }
        return written;
    }

    /**
     * 读取隧道所在的 BlockPos 与维度。
     */
    @Nullable
    public static BlockPos getTunnelPos(P2PTunnelPart<?> tunnel) {
        BlockEntity be = tunnel.getBlockEntity();
        return be != null ? be.getBlockPos().immutable() : null;
    }

    @Nullable
    public static Level getTunnelLevel(P2PTunnelPart<?> tunnel) {
        BlockEntity be = tunnel.getBlockEntity();
        return be != null ? be.getLevel() : null;
    }

    @Nullable
    public static Direction getTunnelSide(P2PTunnelPart<?> tunnel) {
        return tunnel.getSide();
    }

    @Nullable
    private static Field resolveCustomNameField() {
        if (!customNameFieldResolved) {
            try {
                Field f = AEBasePart.class.getDeclaredField("customName");
                f.setAccessible(true);
                customNameField = f;
            } catch (Throwable t) {
                Ae2GridAccess.warnOnce("p2p.reflect.customName", "Failed to locate AEBasePart#customName", t);
            } finally {
                customNameFieldResolved = true;
            }
        }
        return customNameField;
    }
}
