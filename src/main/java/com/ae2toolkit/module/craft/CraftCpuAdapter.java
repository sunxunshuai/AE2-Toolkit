package com.ae2toolkit.module.craft;

import appeng.api.crafting.IPatternDetails;
import appeng.api.networking.IGrid;
import appeng.api.networking.crafting.ICraftingCPU;
import appeng.api.stacks.AEKey;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.jetbrains.annotations.Nullable;

/**
 * 合成 CPU 读取适配器接口：
 * 默认由 AE2 原版 CraftingCPUCluster 适配器提供；T18 NeoEcoAE 兼容可通过 register() 挂载 ECOCraftingCPU 适配器。
 */
public interface CraftCpuAdapter {

    /**
     * 从合成 CPU 读取到的只读执行状态。
     */
    record CpuInspection(
            boolean suspended,
            boolean cantStoreItems,
            long lastModifiedOnTick,
            long remainingAmount,
            @Nullable Integer playerId,
            @Nullable UUID craftingLinkId,
            Map<AEKey, Long> waitingFor,
            Map<IPatternDetails, Long> pendingTasks,
            @Nullable ServerLevel level,
            @Nullable BlockPos anchorPos,
            boolean degraded,
            String degradedNote
    ) {
        public CpuInspection {
            waitingFor = waitingFor == null ? Map.of() : Map.copyOf(waitingFor);
            pendingTasks = pendingTasks == null ? Map.of() : Map.copyOf(pendingTasks);
            degradedNote = degradedNote == null ? "" : degradedNote;
        }
    }

    /**
     * 判断本适配器是否支持读取给定 CPU。
     */
    boolean supports(ICraftingCPU cpu);

    /**
     * 采集 CPU 当前执行详情（仅在服务端主线程调用）。
     */
    Optional<CpuInspection> inspect(ICraftingCPU cpu, IGrid grid);

    /**
     * 适配器注册中心（按注册顺序匹配，后注册的扩展适配器可优先插入）。
     */
    final class Registry {
        private static final List<CraftCpuAdapter> ADAPTERS = new CopyOnWriteArrayList<>();

        private Registry() {
        }

        public static void register(CraftCpuAdapter adapter) {
            if (adapter != null && !ADAPTERS.contains(adapter)) {
                ADAPTERS.add(adapter);
            }
        }

        public static Optional<CpuInspection> inspectAny(ICraftingCPU cpu, IGrid grid) {
            for (CraftCpuAdapter adapter : ADAPTERS) {
                if (adapter.supports(cpu)) {
                    Optional<CpuInspection> res = adapter.inspect(cpu, grid);
                    if (res.isPresent()) {
                        return res;
                    }
                }
            }
            return Optional.empty();
        }
    }
}
