package com.ae2toolkit.core.grid;

import appeng.api.networking.IGrid;
import appeng.api.networking.IGridConnection;
import appeng.api.networking.IGridNode;
import appeng.blockentity.networking.ControllerBlockEntity;
import com.ae2toolkit.core.ae2access.Ae2GridAccess;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import org.jetbrains.annotations.Nullable;

/**
 * 服务端 AE2 网络 BFS 路径计算器：
 * 从控制器集合（无控制器时取 grid.getPivot() 或首个节点）沿 IGridNode#getConnections() 做广度优先搜索，
 * 合并同一方块内的多个 Part 节点，路径上限 512 点，超出则截断并标记 truncated=true。
 */
public final class GridPathFinder {
    public static final int MAX_PATH_POINTS = 512;
    private static final ResourceLocation UNKNOWN_DIM = ResourceLocation.fromNamespaceAndPath("minecraft", "unknown");

    /**
     * 不可变 BFS 路径计算结果。
     */
    public record PathResult(
            ResourceLocation dimension,
            List<BlockPos> points,
            boolean truncated,
            boolean targetFound
    ) {
        public PathResult {
            points = List.copyOf(points);
        }
    }

    /**
     * 节点位置二元组（供纯算法层解耦 AE2 对象，便于 JUnit 单元测试）。
     */
    public record DimPos(ResourceLocation dimension, BlockPos pos) {
    }

    private GridPathFinder() {
    }

    /**
     * 在服务端主线程查找目标节点并计算从控制器/根节点到目标的最短方块路径。
     */
    public static PathResult findPathToNode(
            IGrid grid,
            ResourceLocation targetDimension,
            BlockPos targetPos,
            @Nullable Direction targetSide
    ) {
        IGridNode targetNode = locateNodeInGrid(grid, targetDimension, targetPos, targetSide).orElse(null);
        if (targetNode == null) {
            return new PathResult(targetDimension, List.of(), false, false);
        }

        List<IGridNode> roots = collectRootNodes(grid);
        if (roots.isEmpty()) {
            return new PathResult(targetDimension, List.of(targetPos.immutable()), false, true);
        }

        return computeBfsPath(
                roots,
                targetNode,
                targetDimension,
                node -> {
                    List<IGridNode> neighbors = new ArrayList<>();
                    for (IGridConnection conn : node.getConnections()) {
                        IGridNode other = conn.getOtherSide(node);
                        if (other != null) {
                            neighbors.add(other);
                        }
                    }
                    return neighbors;
                },
                node -> {
                    ServerLevel level = node.getLevel();
                    ResourceLocation dim = level != null ? level.dimension().location() : UNKNOWN_DIM;
                    BlockPos pos = Ae2GridAccess.getNodePosition(node).orElse(null);
                    return pos != null ? new DimPos(dim, pos.immutable()) : null;
                },
                MAX_PATH_POINTS
        );
    }

    /**
     * 在给定网络中精确核实是否存在位于 (dimension, pos[, side]) 的节点。
     */
    public static Optional<IGridNode> locateNodeInGrid(
            IGrid grid,
            ResourceLocation targetDimension,
            BlockPos targetPos,
            @Nullable Direction targetSide
    ) {
        IGridNode fallbackMatch = null;
        for (IGridNode node : grid.getNodes()) {
            ServerLevel level = node.getLevel();
            if (level == null || !level.dimension().location().equals(targetDimension)) {
                continue;
            }
            Optional<BlockPos> posOpt = Ae2GridAccess.getNodePosition(node);
            if (posOpt.isEmpty() || !posOpt.get().equals(targetPos)) {
                continue;
            }
            if (targetSide != null) {
                Direction nodeSide = Ae2GridAccess.getNodeSide(node).orElse(null);
                if (targetSide == nodeSide) {
                    return Optional.of(node);
                }
                if (fallbackMatch == null) {
                    fallbackMatch = node;
                }
            } else {
                return Optional.of(node);
            }
        }
        return Optional.ofNullable(fallbackMatch);
    }

    /**
     * 通用多源 BFS 路径重建算法（与 AE2 解耦，可直接用于单元测试）。
     * - 合并相邻同方块节点（例如同一线缆方块内的多个 Part）；
     * - 若网络跨维度（量子桥等），保留进入目标维度后的连续段；
     * - 超过 maxPoints 时截断并设置 truncated = true。
     */
    public static <N> PathResult computeBfsPath(
            List<N> roots,
            N target,
            ResourceLocation targetDimension,
            Function<N, Iterable<N>> neighborFn,
            Function<N, @Nullable DimPos> posFn,
            int maxPoints
    ) {
        if (roots.isEmpty() || target == null) {
            return new PathResult(targetDimension, List.of(), false, false);
        }

        int cap = Math.max(1, maxPoints);
        Map<N, N> parent = new IdentityHashMap<>();
        Set<N> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        Deque<N> queue = new ArrayDeque<>();

        for (N root : roots) {
            if (root != null && visited.add(root)) {
                queue.addLast(root);
            }
        }

        boolean reached = false;
        while (!queue.isEmpty()) {
            N cur = queue.pollFirst();
            if (cur == target || cur.equals(target)) {
                target = cur;
                reached = true;
                break;
            }
            Iterable<N> neighbors = neighborFn.apply(cur);
            if (neighbors == null) {
                continue;
            }
            for (N next : neighbors) {
                if (next != null && visited.add(next)) {
                    parent.put(next, cur);
                    queue.addLast(next);
                }
            }
        }

        if (!reached) {
            DimPos targetPos = posFn.apply(target);
            List<BlockPos> single = targetPos != null ? List.of(targetPos.pos().immutable()) : List.of();
            return new PathResult(targetDimension, single, false, true);
        }

        // 回溯节点链：root -> ... -> target
        List<N> nodeChain = new ArrayList<>();
        for (N cur = target; cur != null; cur = parent.get(cur)) {
            nodeChain.add(cur);
        }
        Collections.reverse(nodeChain);

        // 过滤到目标维度的末尾连续段，并合并同一方块内的多个 Part
        List<DimPos> dimPoints = new ArrayList<>(nodeChain.size());
        for (N n : nodeChain) {
            DimPos dp = posFn.apply(n);
            if (dp != null) {
                dimPoints.add(dp);
            }
        }

        int startIndex = 0;
        for (int i = dimPoints.size() - 1; i >= 0; i--) {
            if (!dimPoints.get(i).dimension().equals(targetDimension)) {
                startIndex = i + 1;
                break;
            }
        }

        List<BlockPos> collapsed = new ArrayList<>();
        BlockPos lastPos = null;
        for (int i = startIndex; i < dimPoints.size(); i++) {
            DimPos dp = dimPoints.get(i);
            if (!dp.dimension().equals(targetDimension)) {
                continue;
            }
            BlockPos bp = dp.pos().immutable();
            if (!bp.equals(lastPos)) {
                collapsed.add(bp);
                lastPos = bp;
            }
        }

        boolean truncated = false;
        if (collapsed.size() > cap) {
            truncated = true;
            // 保留前 cap-1 个点并确保目标末尾或直接按规范截断前 cap 点（此处保留前 cap 点）
            collapsed = new ArrayList<>(collapsed.subList(0, cap));
        }

        return new PathResult(targetDimension, collapsed, truncated, true);
    }

    private static List<IGridNode> collectRootNodes(IGrid grid) {
        List<IGridNode> controllers = new ArrayList<>();
        for (IGridNode node : grid.getMachineNodes(ControllerBlockEntity.class)) {
            controllers.add(node);
        }
        if (!controllers.isEmpty()) {
            return controllers;
        }
        IGridNode pivot = grid.getPivot();
        if (pivot != null) {
            return List.of(pivot);
        }
        for (IGridNode node : grid.getNodes()) {
            return List.of(node);
        }
        return List.of();
    }
}
