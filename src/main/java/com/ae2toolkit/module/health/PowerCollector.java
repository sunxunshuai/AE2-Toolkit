package com.ae2toolkit.module.health;

import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.energy.IEnergyService;
import com.ae2toolkit.core.ae2access.Ae2GridAccess;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;

/**
 * 功耗采集器：汇总网络总功耗（IEnergyService）及按机器类型分组的空闲功耗。
 */
public final class PowerCollector {
    private PowerCollector() {
    }

    /**
     * 按机器类型汇总的空闲功耗条目（不可变快照）。
     */
    public record MachinePowerEntry(
            ResourceLocation itemId,
            String translationKey,
            int nodeCount,
            int activeCount,
            double totalIdlePower
    ) {
    }

    /**
     * 单个网络的功耗汇总快照。
     */
    public record GridPowerSummary(
            double avgPowerInjection,
            double avgPowerUsage,
            double storedPower,
            double maxStoredPower,
            double channelPowerUsage,
            double totalIdlePower,
            List<MachinePowerEntry> byMachineType
    ) {
        public GridPowerSummary {
            byMachineType = List.copyOf(byMachineType);
        }
    }

    /**
     * 在服务端主线程采集给定网络的功耗概况与按类型空闲功耗排行。
     */
    public static GridPowerSummary collect(IGrid grid) {
        IEnergyService energy = grid.getEnergyService();
        double avgInjection = energy.getAvgPowerInjection();
        double avgUsage = energy.getAvgPowerUsage();
        double stored = energy.getStoredPower();
        double maxStored = energy.getMaxStoredPower();
        double channelPower = energy.getChannelPowerUsage();

        final class Acc {
            final ResourceLocation itemId;
            final String translationKey;
            int count;
            int active;
            double idlePower;

            Acc(ResourceLocation itemId, String translationKey) {
                this.itemId = itemId;
                this.translationKey = translationKey;
            }
        }

        Map<ResourceLocation, Acc> grouped = new LinkedHashMap<>();
        double totalIdle = 0.0;

        for (IGridNode node : grid.getNodes()) {
            double idle = node.getIdlePowerUsage();
            totalIdle += idle;
            Item item = Ae2GridAccess.getNodeVisualItem(node);
            ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(item);
            Acc acc = grouped.computeIfAbsent(itemId, k -> new Acc(k, item.getDescriptionId()));
            acc.count++;
            if (node.isActive()) {
                acc.active++;
            }
            acc.idlePower += idle;
        }

        List<MachinePowerEntry> entries = new ArrayList<>(grouped.size());
        for (Acc acc : grouped.values()) {
            entries.add(new MachinePowerEntry(
                    acc.itemId,
                    acc.translationKey,
                    acc.count,
                    acc.active,
                    acc.idlePower
            ));
        }
        entries.sort(Comparator.comparingDouble(MachinePowerEntry::totalIdlePower).reversed());

        return new GridPowerSummary(
                avgInjection,
                avgUsage,
                stored,
                maxStored,
                channelPower,
                totalIdle,
                entries
        );
    }
}
