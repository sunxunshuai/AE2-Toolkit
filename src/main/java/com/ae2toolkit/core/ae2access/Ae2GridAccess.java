package com.ae2toolkit.core.ae2access;

import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.parts.IPart;
import appeng.api.stacks.AEItemKey;
import appeng.blockentity.networking.ControllerBlockEntity;
import appeng.hooks.ticking.TickHandler;
import appeng.me.Grid;
import appeng.me.InWorldGridNode;
import appeng.parts.AEBasePart;
import com.ae2toolkit.Ae2Toolkit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jetbrains.annotations.Nullable;

/**
 * 集中封装对 AE2 内部类（非 appeng.api）的只读访问。
 * 所有内部类调用均做异常捕获，单种失败仅记录一次警告并返回空结果/Optional.empty()。
 * 真实签名核实记录见 docs/API_NOTES.md。
 */
public final class Ae2GridAccess {
    private static final Set<String> WARNED_KEYS = ConcurrentHashMap.newKeySet();

    private Ae2GridAccess() {
    }

    /**
     * 枚举服务端当前所有非空 IGrid（必须在服务端主线程调用）。
     * 来源：appeng.hooks.ticking.TickHandler#getGridList（docs/API_NOTES.md §1）。
     */
    public static List<IGrid> getAllActiveGrids() {
        try {
            Set<Grid> grids = TickHandler.instance().getGridList();
            if (grids.isEmpty()) {
                return Collections.emptyList();
            }
            List<IGrid> result = new ArrayList<>(grids.size());
            for (Grid grid : grids) {
                if (grid != null && !grid.isEmpty()) {
                    result.add(grid);
                }
            }
            return result;
        } catch (Throwable t) {
            warnOnce("tickhandler.getGridList", "Failed to read active AE2 grids from TickHandler#getGridList", t);
            return Collections.emptyList();
        }
    }

    /**
     * 获取 AE2 内部会话级 Grid 序列号（appeng.me.Grid#getSerialNumber）。
     */
    public static OptionalInt getGridSerialNumber(IGrid grid) {
        try {
            if (grid instanceof Grid concreteGrid) {
                return OptionalInt.of(concreteGrid.getSerialNumber());
            }
        } catch (Throwable t) {
            warnOnce("grid.getSerialNumber", "Failed to read Grid#getSerialNumber", t);
        }
        return OptionalInt.empty();
    }

    /**
     * 解析节点的方块坐标（支持 InWorldGridNode、BlockEntity、AEBasePart）。
     */
    public static Optional<BlockPos> getNodePosition(IGridNode node) {
        try {
            if (node instanceof InWorldGridNode inWorld) {
                BlockPos pos = inWorld.getLocation();
                if (pos != null) {
                    return Optional.of(pos);
                }
            }
            Object owner = node.getOwner();
            if (owner instanceof BlockEntity be) {
                return Optional.of(be.getBlockPos());
            }
            if (owner instanceof AEBasePart part) {
                BlockEntity be = part.getBlockEntity();
                if (be != null) {
                    return Optional.of(be.getBlockPos());
                }
            }
        } catch (Throwable t) {
            warnOnce("node.getPosition", "Failed to resolve BlockPos for IGridNode", t);
        }
        return Optional.empty();
    }

    /**
     * 解析节点所属的 Part 朝向面（非 Part 或线缆中心返回 Optional.empty()）。
     */
    public static Optional<Direction> getNodeSide(IGridNode node) {
        try {
            if (node.getOwner() instanceof AEBasePart part) {
                return Optional.ofNullable(part.getSide());
            }
        } catch (Throwable t) {
            warnOnce("part.getSide", "Failed to resolve Direction for AEBasePart", t);
        }
        return Optional.empty();
    }

    /**
     * 获取节点自定义名称（若为 AEBasePart 且有自定义名称）。
     */
    public static Optional<Component> getNodeCustomName(IGridNode node) {
        try {
            if (node.getOwner() instanceof AEBasePart part) {
                return Optional.ofNullable(part.getCustomName());
            }
        } catch (Throwable t) {
            warnOnce("part.getCustomName", "Failed to read customName for AEBasePart", t);
        }
        return Optional.empty();
    }

    /**
     * 判断节点是否为 ME 控制器（ControllerBlockEntity）。
     */
    public static boolean isController(IGridNode node) {
        try {
            return node.getOwner() instanceof ControllerBlockEntity;
        } catch (Throwable t) {
            warnOnce("node.isController", "Failed to check ControllerBlockEntity", t);
            return false;
        }
    }

    /**
     * 查找网络内任意一个控制器节点的位置。
     */
    public static Optional<BlockPos> findAnyControllerPos(IGrid grid) {
        try {
            for (IGridNode node : grid.getMachineNodes(ControllerBlockEntity.class)) {
                Optional<BlockPos> pos = getNodePosition(node);
                if (pos.isPresent()) {
                    return pos;
                }
            }
        } catch (Throwable t) {
            warnOnce("grid.findController", "Failed to inspect ControllerBlockEntity nodes", t);
        }
        return Optional.empty();
    }

    /**
     * 解析节点对应的物品图标表示（优先 IGridNode#getVisualRepresentation，其次 IPart / BlockEntity）。
     */
    public static Item getNodeVisualItem(IGridNode node) {
        AEItemKey visual = node.getVisualRepresentation();
        if (visual != null) {
            return visual.getItem();
        }
        Object owner = node.getOwner();
        if (owner instanceof IPart part) {
            return part.getPartItem().asItem();
        }
        if (owner instanceof BlockEntity be) {
            return be.getBlockState().getBlock().asItem();
        }
        return Items.AIR;
    }

    /**
     * 安全获取节点所属的 IGrid（已销毁节点调用 getGrid() 会抛 IllegalStateException）。
     */
    @Nullable
    public static IGrid getGridSafely(IGridNode node) {
        try {
            return node.getGrid();
        } catch (IllegalStateException ignored) {
            return null;
        }
    }

    public static void warnOnce(String key, String message, Throwable cause) {
        if (WARNED_KEYS.add(key)) {
            Ae2Toolkit.LOGGER.warn("[ae2toolkit] {} (further identical warnings suppressed)", message, cause);
        }
    }
}
