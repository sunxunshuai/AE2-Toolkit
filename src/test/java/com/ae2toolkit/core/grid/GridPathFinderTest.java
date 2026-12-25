package com.ae2toolkit.core.grid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

class GridPathFinderTest {
    private static final ResourceLocation OVERWORLD = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");
    private static final ResourceLocation NETHER = ResourceLocation.fromNamespaceAndPath("minecraft", "the_nether");

    private static final class TestNode {
        final GridPathFinder.DimPos dimPos;
        final List<TestNode> neighbors = new ArrayList<>();

        TestNode(ResourceLocation dim, int x, int y, int z) {
            this.dimPos = new GridPathFinder.DimPos(dim, new BlockPos(x, y, z));
        }
    }

    private static void connect(TestNode a, TestNode b) {
        a.neighbors.add(b);
        b.neighbors.add(a);
    }

    private static GridPathFinder.PathResult bfs(
            List<TestNode> roots,
            TestNode target,
            ResourceLocation targetDim,
            int maxPoints
    ) {
        return GridPathFinder.computeBfsPath(
                roots,
                target,
                targetDim,
                n -> n.neighbors,
                n -> n.dimPos,
                maxPoints
        );
    }

    @Test
    void linearChainReturnsFullOrderedPath() {
        TestNode n0 = new TestNode(OVERWORLD, 0, 64, 0);
        TestNode n1 = new TestNode(OVERWORLD, 1, 64, 0);
        TestNode n2 = new TestNode(OVERWORLD, 2, 64, 0);
        TestNode n3 = new TestNode(OVERWORLD, 3, 64, 0);
        connect(n0, n1);
        connect(n1, n2);
        connect(n2, n3);

        GridPathFinder.PathResult result = bfs(List.of(n0), n3, OVERWORLD, GridPathFinder.MAX_PATH_POINTS);

        assertTrue(result.targetFound());
        assertFalse(result.truncated());
        assertEquals(OVERWORLD, result.dimension());
        assertEquals(
                List.of(
                        new BlockPos(0, 64, 0),
                        new BlockPos(1, 64, 0),
                        new BlockPos(2, 64, 0),
                        new BlockPos(3, 64, 0)
                ),
                result.points()
        );
    }

    @Test
    void branchingGraphChoosesShortestPath() {
        TestNode root = new TestNode(OVERWORLD, 0, 64, 0);
        TestNode long1 = new TestNode(OVERWORLD, 0, 64, 1);
        TestNode long2 = new TestNode(OVERWORLD, 0, 64, 2);
        TestNode long3 = new TestNode(OVERWORLD, 1, 64, 2);
        TestNode short1 = new TestNode(OVERWORLD, 1, 64, 0);
        TestNode target = new TestNode(OVERWORLD, 2, 64, 0);

        // 先挂长路径，验证 BFS 仍选择更短路径
        connect(root, long1);
        connect(long1, long2);
        connect(long2, long3);
        connect(long3, target);

        connect(root, short1);
        connect(short1, target);

        GridPathFinder.PathResult result = bfs(List.of(root), target, OVERWORLD, GridPathFinder.MAX_PATH_POINTS);

        assertTrue(result.targetFound());
        assertFalse(result.truncated());
        assertEquals(
                List.of(
                        new BlockPos(0, 64, 0),
                        new BlockPos(1, 64, 0),
                        new BlockPos(2, 64, 0)
                ),
                result.points()
        );
    }

    @Test
    void multiSourceControllersPicksNearestController() {
        TestNode ctrlFar = new TestNode(OVERWORLD, 0, 64, 0);
        TestNode mid1 = new TestNode(OVERWORLD, 1, 64, 0);
        TestNode mid2 = new TestNode(OVERWORLD, 2, 64, 0);
        TestNode mid3 = new TestNode(OVERWORLD, 3, 64, 0);
        TestNode target = new TestNode(OVERWORLD, 4, 64, 0);
        TestNode ctrlNear = new TestNode(OVERWORLD, 4, 64, 1);

        connect(ctrlFar, mid1);
        connect(mid1, mid2);
        connect(mid2, mid3);
        connect(mid3, target);
        connect(ctrlNear, target);

        GridPathFinder.PathResult result =
                bfs(List.of(ctrlFar, ctrlNear), target, OVERWORLD, GridPathFinder.MAX_PATH_POINTS);

        assertTrue(result.targetFound());
        assertFalse(result.truncated());
        assertEquals(
                List.of(new BlockPos(4, 64, 1), new BlockPos(4, 64, 0)),
                result.points()
        );
    }

    @Test
    void sameBlockMultiplePartsCollapseToSingleBlockPos() {
        TestNode ctrl = new TestNode(OVERWORLD, 0, 64, 0);
        TestNode cableCenter = new TestNode(OVERWORLD, 1, 64, 0);
        TestNode partNorth = new TestNode(OVERWORLD, 1, 64, 0);
        TestNode partEast = new TestNode(OVERWORLD, 1, 64, 0);
        TestNode target = new TestNode(OVERWORLD, 2, 64, 0);

        connect(ctrl, cableCenter);
        connect(cableCenter, partNorth);
        connect(partNorth, partEast);
        connect(partEast, target);

        GridPathFinder.PathResult result = bfs(List.of(ctrl), target, OVERWORLD, GridPathFinder.MAX_PATH_POINTS);

        assertTrue(result.targetFound());
        assertFalse(result.truncated());
        assertEquals(
                List.of(
                        new BlockPos(0, 64, 0),
                        new BlockPos(1, 64, 0),
                        new BlockPos(2, 64, 0)
                ),
                result.points()
        );
    }

    @Test
    void crossDimensionBridgeRetainsTrailingSegmentInTargetDimension() {
        TestNode ctrlOverworld = new TestNode(OVERWORLD, 0, 64, 0);
        TestNode ringOverworld = new TestNode(OVERWORLD, 1, 64, 0);
        TestNode ringNether = new TestNode(NETHER, 10, 64, 0);
        TestNode cableNether = new TestNode(NETHER, 11, 64, 0);
        TestNode targetNether = new TestNode(NETHER, 12, 64, 0);

        connect(ctrlOverworld, ringOverworld);
        connect(ringOverworld, ringNether);
        connect(ringNether, cableNether);
        connect(cableNether, targetNether);

        GridPathFinder.PathResult result = bfs(List.of(ctrlOverworld), targetNether, NETHER, GridPathFinder.MAX_PATH_POINTS);

        assertTrue(result.targetFound());
        assertFalse(result.truncated());
        assertEquals(NETHER, result.dimension());
        assertEquals(
                List.of(
                        new BlockPos(10, 64, 0),
                        new BlockPos(11, 64, 0),
                        new BlockPos(12, 64, 0)
                ),
                result.points()
        );
    }

    @Test
    void unreachableTargetReturnsSingleTargetPointWithoutCrashing() {
        TestNode root = new TestNode(OVERWORLD, 0, 64, 0);
        TestNode neighbor = new TestNode(OVERWORLD, 1, 64, 0);
        TestNode isolatedTarget = new TestNode(OVERWORLD, 50, 64, 50);
        connect(root, neighbor);

        GridPathFinder.PathResult result = bfs(List.of(root), isolatedTarget, OVERWORLD, GridPathFinder.MAX_PATH_POINTS);

        assertTrue(result.targetFound());
        assertFalse(result.truncated());
        assertEquals(List.of(new BlockPos(50, 64, 50)), result.points());
    }

    @Test
    void pathLongerThanMaxPointsTruncatesAndSetsTruncatedFlag() {
        int totalNodes = 600;
        List<TestNode> chain = new ArrayList<>(totalNodes);
        for (int i = 0; i < totalNodes; i++) {
            TestNode node = new TestNode(OVERWORLD, i, 64, 0);
            if (i > 0) {
                connect(chain.get(i - 1), node);
            }
            chain.add(node);
        }

        GridPathFinder.PathResult result = bfs(
                List.of(chain.get(0)),
                chain.get(totalNodes - 1),
                OVERWORLD,
                GridPathFinder.MAX_PATH_POINTS
        );

        assertTrue(result.targetFound());
        assertTrue(result.truncated());
        assertEquals(GridPathFinder.MAX_PATH_POINTS, result.points().size());
        assertEquals(new BlockPos(0, 64, 0), result.points().get(0));
        assertEquals(new BlockPos(GridPathFinder.MAX_PATH_POINTS - 1, 64, 0), result.points().get(result.points().size() - 1));
    }
}
