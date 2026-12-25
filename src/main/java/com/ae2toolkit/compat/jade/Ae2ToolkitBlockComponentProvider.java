package com.ae2toolkit.compat.jade;

import com.ae2toolkit.module.health.LagLevel;
import com.ae2toolkit.module.health.OscillationAnalyzer;
import java.util.Locale;
import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import snownee.jade.api.BlockAccessor;
import snownee.jade.api.IBlockComponentProvider;
import snownee.jade.api.ITooltip;
import snownee.jade.api.config.IPluginConfig;

/**
 * Jade 客户端悬停提示提供者：
 * - 直观展示「不卡 / 轻微 / 较卡 / 很卡 / 非常卡」卡顿评级；
 * - 展示真实耗时（µs/t、峰值、单 tick 占比）、AE2 待机耗电/IO/震荡、多方块整体状态及 P2P 信息。
 */
public final class Ae2ToolkitBlockComponentProvider implements IBlockComponentProvider {
    public static final Ae2ToolkitBlockComponentProvider INSTANCE = new Ae2ToolkitBlockComponentProvider();

    private static final double TICK_WARN_US = 50.0;
    private static final double TICK_DANGER_US = 200.0;
    private static final double OSC_WARN_SCORE = 2.0;

    private Ae2ToolkitBlockComponentProvider() {
    }

    @Override
    public ResourceLocation getUid() {
        return Ae2ToolkitJadePlugin.UID;
    }

    @Override
    public void appendTooltip(ITooltip tooltip, BlockAccessor accessor, IPluginConfig config) {
        CompoundTag data = accessor.getServerData();
        if (data == null || !data.getBoolean(Ae2ToolkitBlockDataProvider.KEY_HAS_DATA)) {
            return;
        }

        boolean isAe2 = data.getBoolean(Ae2ToolkitBlockDataProvider.KEY_IS_AE2);
        boolean hasTick = data.getBoolean(Ae2ToolkitBlockDataProvider.KEY_HAS_TICK);
        boolean passive = data.getBoolean(Ae2ToolkitBlockDataProvider.KEY_PASSIVE);
        double avgUs = data.getDouble(Ae2ToolkitBlockDataProvider.KEY_AVG_US);
        double maxUs = data.getDouble(Ae2ToolkitBlockDataProvider.KEY_MAX_US);
        double osc = data.getDouble(Ae2ToolkitBlockDataProvider.KEY_OSC);
        double ioPerSec = data.getDouble(Ae2ToolkitBlockDataProvider.KEY_IO_PER_SEC);
        double idlePower = data.getDouble(Ae2ToolkitBlockDataProvider.KEY_IDLE_POWER);
        boolean active = data.getBoolean(Ae2ToolkitBlockDataProvider.KEY_NODE_ACTIVE);
        LagLevel lagLevel = LagLevel.byOrdinal(data.getInt(Ae2ToolkitBlockDataProvider.KEY_LAG_LEVEL));

        // 1. 最直观的卡顿评级 + 耗时主行
        Component badge = Component.literal("[").withStyle(ChatFormatting.DARK_GRAY)
                .append(lagLevel.toColoredBadge())
                .append(Component.literal("]").withStyle(ChatFormatting.DARK_GRAY));

        if (hasTick) {
            Component avgComp = Component.literal(LagLevel.formatMicros(avgUs) + "/t")
                    .withStyle(colorForTickMicros(avgUs));
            MutableComponent line = Component.translatable("ae2toolkit.jade.perf_line", badge, avgComp)
                    .withStyle(ChatFormatting.GRAY);
            if (maxUs >= 15.0) {
                line.append(Component.literal(" · ").withStyle(ChatFormatting.DARK_GRAY))
                        .append(Component.translatable("ae2toolkit.jade.peak_short", LagLevel.formatMicros(maxUs))
                                .withStyle(maxUs >= 1000.0 ? ChatFormatting.RED : ChatFormatting.GRAY));
            }
            double pct = LagLevel.percentOfTick(avgUs);
            if (pct >= 0.4) {
                line.append(Component.literal(String.format(Locale.ROOT, " (%.1f%%)", pct))
                        .withStyle(pct >= 2.0 ? ChatFormatting.RED : ChatFormatting.YELLOW));
            }
            tooltip.add(line);
        } else if (passive) {
            MutableComponent line = Component.translatable("ae2toolkit.jade.perf_passive", badge)
                    .withStyle(ChatFormatting.GRAY);
            if (isAe2 && idlePower > 0.0) {
                line.append(Component.literal(" · ").withStyle(ChatFormatting.DARK_GRAY))
                        .append(Component.literal(String.format(Locale.ROOT, "%.1f AE/t", idlePower))
                                .withStyle(ChatFormatting.WHITE));
            }
            tooltip.add(line);
        }

        // 2. AE2 网络状态 / 功耗 / 传输 / 震荡
        if (isAe2) {
            if (!active) {
                tooltip.add(Component.translatable("ae2toolkit.jade.node_offline")
                        .withStyle(ChatFormatting.RED));
            } else if (hasTick || ioPerSec > 0.1 || osc >= 1.0) {
                MutableComponent detail = Component.literal("ME: ").withStyle(ChatFormatting.DARK_GRAY);
                boolean added = false;
                if (idlePower > 0.0) {
                    detail.append(Component.literal(String.format(Locale.ROOT, "%.1f AE/t", idlePower))
                            .withStyle(ChatFormatting.WHITE));
                    added = true;
                }
                if (ioPerSec > 0.05) {
                    if (added) detail.append(Component.literal(" | ").withStyle(ChatFormatting.DARK_GRAY));
                    detail.append(Component.translatable("ae2toolkit.jade.io_short", String.format(Locale.ROOT, "%.1f/s", ioPerSec))
                            .withStyle(ChatFormatting.WHITE));
                    added = true;
                }
                if (osc >= 1.0) {
                    if (added) detail.append(Component.literal(" | ").withStyle(ChatFormatting.DARK_GRAY));
                    detail.append(Component.translatable(
                            "ae2toolkit.jade.osc_short",
                            Component.literal(String.format(Locale.ROOT, "%.1f", osc)).withStyle(colorForOscillation(osc))
                    ).withStyle(ChatFormatting.GRAY));
                    added = true;
                }
                if (added) {
                    tooltip.add(detail);
                }
            }
        }

        // 3. 多方块结构整体信息
        if (data.getBoolean(Ae2ToolkitBlockDataProvider.KEY_HAS_MB)) {
            String mbName = data.getString(Ae2ToolkitBlockDataProvider.KEY_MB_NAME);
            boolean mbFormed = data.getBoolean(Ae2ToolkitBlockDataProvider.KEY_MB_FORMED);
            String mbExtra = data.getString(Ae2ToolkitBlockDataProvider.KEY_MB_EXTRA);
            double mbAvgUs = data.getDouble(Ae2ToolkitBlockDataProvider.KEY_MB_AVG_US);
            LagLevel mbLag = LagLevel.byOrdinal(data.getInt(Ae2ToolkitBlockDataProvider.KEY_MB_LAG_LEVEL));

            MutableComponent mbLine = Component.translatable(
                    "ae2toolkit.jade.multiblock_line",
                    Component.literal(mbName).withStyle(ChatFormatting.WHITE),
                    Component.literal(mbExtra.isBlank() ? (mbFormed ? "已成型" : "未成型") : mbExtra)
                            .withStyle(mbFormed ? ChatFormatting.GRAY : ChatFormatting.YELLOW)
            ).withStyle(ChatFormatting.GRAY);
            if (mbAvgUs > 0.0) {
                mbLine.append(Component.literal(" · ").withStyle(ChatFormatting.DARK_GRAY))
                        .append(mbLag.toColoredBadge())
                        .append(Component.literal(" " + LagLevel.formatMicros(mbAvgUs) + "/t").withStyle(ChatFormatting.GRAY));
            }
            tooltip.add(mbLine);
        }

        // 4. P2P 信息
        String p2pName = data.getString(Ae2ToolkitBlockDataProvider.KEY_P2P_NAME);
        String p2pFreq = data.getString(Ae2ToolkitBlockDataProvider.KEY_P2P_FREQ);
        if (!p2pName.isBlank() && !p2pFreq.isBlank()) {
            tooltip.add(Component.translatable(
                    "ae2toolkit.jade.p2p_named_freq",
                    Component.literal(p2pName).withStyle(ChatFormatting.WHITE),
                    Component.literal(p2pFreq).withStyle(ChatFormatting.YELLOW)
            ).withStyle(ChatFormatting.GRAY));
        } else if (!p2pName.isBlank()) {
            tooltip.add(Component.translatable(
                    "ae2toolkit.jade.p2p_named",
                    Component.literal(p2pName).withStyle(ChatFormatting.WHITE)
            ).withStyle(ChatFormatting.GRAY));
        } else if (!p2pFreq.isBlank()) {
            tooltip.add(Component.translatable(
                    "ae2toolkit.jade.p2p_freq",
                    Component.literal(p2pFreq).withStyle(ChatFormatting.YELLOW)
            ).withStyle(ChatFormatting.GRAY));
        }
    }

    static ChatFormatting colorForTickMicros(double avgUs) {
        if (avgUs >= TICK_DANGER_US) {
            return ChatFormatting.RED;
        }
        if (avgUs >= TICK_WARN_US) {
            return ChatFormatting.YELLOW;
        }
        return ChatFormatting.GREEN;
    }

    static ChatFormatting colorForOscillation(double osc) {
        if (osc >= OscillationAnalyzer.DEFAULT_PROBLEM_THRESHOLD) {
            return ChatFormatting.RED;
        }
        if (osc >= OSC_WARN_SCORE) {
            return ChatFormatting.YELLOW;
        }
        return ChatFormatting.GREEN;
    }
}
