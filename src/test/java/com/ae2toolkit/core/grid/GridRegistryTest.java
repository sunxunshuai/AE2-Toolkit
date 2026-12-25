package com.ae2toolkit.core.grid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import appeng.api.networking.IGrid;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

class GridRegistryTest {

    private static IGrid fakeGrid(AtomicBoolean emptyFlag) {
        return (IGrid) Proxy.newProxyInstance(
                IGrid.class.getClassLoader(),
                new Class<?>[] { IGrid.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "isEmpty" -> emptyFlag.get();
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    case "toString" -> "FakeGrid@" + System.identityHashCode(proxy);
                    default -> null;
                }
        );
    }

    @Test
    void assignsStableIdAndPurgesEmptyGrids() {
        AtomicBoolean emptyA = new AtomicBoolean(false);
        AtomicBoolean emptyB = new AtomicBoolean(false);
        List<IGrid> live = new ArrayList<>();
        IGrid gridA = fakeGrid(emptyA);
        IGrid gridB = fakeGrid(emptyB);
        live.add(gridA);
        live.add(gridB);

        GridRegistry registry = new GridRegistry(() -> List.copyOf(live));
        int idA1 = registry.getOrAssignId(gridA);
        int idA2 = registry.getOrAssignId(gridA);
        int idB = registry.getOrAssignId(gridB);

        assertEquals(idA1, idA2);
        assertTrue(idA1 != idB);
        assertEquals(2, registry.getTrackedGridCount());
        assertTrue(registry.getGridById(idA1).isPresent());

        // 模拟网络被拆除（置空并移出活跃列表）
        emptyA.set(true);
        live.remove(gridA);

        assertTrue(registry.getGridById(idA1).isEmpty());
        assertEquals(1, registry.getTrackedGridCount());
    }
}
