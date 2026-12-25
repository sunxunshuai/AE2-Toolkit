package com.ae2toolkit.config;

import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * AE2 Toolkit 服务端配置（ModConfigSpec，SERVER 类型）。
 * 所有配置项均提供安全默认值回退，便于单元测试与配置尚未加载阶段读取。
 */
public final class Ae2ToolkitConfig {
    public static final ModConfigSpec SPEC;

    public static final ModConfigSpec.IntValue SAMPLE_INTERVAL_TICKS;
    public static final ModConfigSpec.IntValue TICK_BUDGET_MICROS;
    public static final ModConfigSpec.IntValue STUCK_THRESHOLD_SECONDS;
    public static final ModConfigSpec.IntValue STUCK_NOTIFY_COOLDOWN_SECONDS;
    public static final ModConfigSpec.IntValue VIEW_OP_LEVEL;
    public static final ModConfigSpec.IntValue MODIFY_OP_LEVEL;
    public static final ModConfigSpec.IntValue MODIFY_MAX_DISTANCE;
    public static final ModConfigSpec.BooleanValue ALLOW_TEAM_VIEW;
    public static final ModConfigSpec.BooleanValue ALLOW_ALL_PLAYERS_VIEW;
    public static final ModConfigSpec.BooleanValue ENABLE_IO_COUNTERS;
    public static final ModConfigSpec.IntValue PAGE_SIZE;
    public static final ModConfigSpec.DoubleValue OSCILLATION_RATE_WEIGHT;
    public static final ModConfigSpec.DoubleValue OSCILLATION_SLEEP_WEIGHT;

    public static final int DEFAULT_SAMPLE_INTERVAL_TICKS = 20;
    public static final int DEFAULT_TICK_BUDGET_MICROS = 200;
    public static final int DEFAULT_STUCK_THRESHOLD_SECONDS = 60;
    public static final int DEFAULT_STUCK_NOTIFY_COOLDOWN_SECONDS = 300;
    public static final int DEFAULT_VIEW_OP_LEVEL = 2;
    public static final int DEFAULT_MODIFY_OP_LEVEL = 2;
    public static final int DEFAULT_MODIFY_MAX_DISTANCE = 128;
    public static final boolean DEFAULT_ALLOW_TEAM_VIEW = true;
    public static final boolean DEFAULT_ALLOW_ALL_PLAYERS_VIEW = false;
    public static final boolean DEFAULT_ENABLE_IO_COUNTERS = true;
    public static final int DEFAULT_PAGE_SIZE = 200;
    public static final double DEFAULT_OSCILLATION_RATE_WEIGHT = 1.0;
    public static final double DEFAULT_OSCILLATION_SLEEP_WEIGHT = 2.0;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();

        builder.comment("Sampling & performance budget settings / 采样与性能预算设置")
                .push("performance");

        SAMPLE_INTERVAL_TICKS = builder
                .comment(
                        "Sampling interval in server ticks (20 ticks = 1 second).",
                        "采样周期（服务端 tick，默认 20 tick = 1 秒）。"
                )
                .defineInRange("sampleIntervalTicks", DEFAULT_SAMPLE_INTERVAL_TICKS, 1, 1200);

        TICK_BUDGET_MICROS = builder
                .comment(
                        "Maximum execution budget per server tick in microseconds for AE2 Toolkit background work.",
                        "AE2 Toolkit 每服务端 tick 的最大分片执行预算（微秒，默认 200 µs = 0.2 ms）。"
                )
                .defineInRange("tickBudgetMicros", DEFAULT_TICK_BUDGET_MICROS, 20, 10000);

        ENABLE_IO_COUNTERS = builder
                .comment(
                        "Enable optional L2 Mixin IO and tick timing counters (disable to reduce hook overhead to zero).",
                        "是否启用可选 L2 Mixin IO 与耗时计数器（关闭后计数器立即返回，零额外开销）。"
                )
                .define("enableIoCounters", DEFAULT_ENABLE_IO_COUNTERS);

        OSCILLATION_RATE_WEIGHT = builder
                .comment(
                        "Weight for tick-rate direction reversals in oscillation score calculation.",
                        "震荡分计算中 tick 速率方向反转次数的权重。"
                )
                .defineInRange("oscillationRateWeight", DEFAULT_OSCILLATION_RATE_WEIGHT, 0.0, 100.0);

        OSCILLATION_SLEEP_WEIGHT = builder
                .comment(
                        "Weight for sleep/wake state transitions in oscillation score calculation.",
                        "震荡分计算中睡眠/唤醒状态切换次数的权重。"
                )
                .defineInRange("oscillationSleepWeight", DEFAULT_OSCILLATION_SLEEP_WEIGHT, 0.0, 100.0);

        builder.pop();

        builder.comment("Crafting stuck detection settings / 合成卡单诊断设置")
                .push("crafting");

        STUCK_THRESHOLD_SECONDS = builder
                .comment(
                        "Seconds with no crafting job progress before a CPU is flagged as stuck.",
                        "合成 CPU 进度无变化达到多少秒后判定为卡单（默认 60 秒）。"
                )
                .defineInRange("stuckThresholdSeconds", DEFAULT_STUCK_THRESHOLD_SECONDS, 5, 3600);

        STUCK_NOTIFY_COOLDOWN_SECONDS = builder
                .comment(
                        "Cooldown in seconds between repeated stuck alerts for the same CPU and root cause.",
                        "同一 CPU 与同一卡单原因的聊天提示冷却时间（秒，默认 300 秒）。"
                )
                .defineInRange("stuckNotifyCooldownSeconds", DEFAULT_STUCK_NOTIFY_COOLDOWN_SECONDS, 10, 7200);

        builder.pop();

        builder.comment("Permission & security settings / 权限与安全设置")
                .push("permissions");

        VIEW_OP_LEVEL = builder
                .comment(
                        "Minimum OP permission level required to view all server grids and run global reports.",
                        "查看全服所有网络与运行全服诊断报告所需的最低 OP 等级（默认 2）。"
                )
                .defineInRange("viewOpLevel", DEFAULT_VIEW_OP_LEVEL, 0, 4);

        MODIFY_OP_LEVEL = builder
                .comment(
                        "Minimum OP permission level required to perform modification operations on any grid.",
                        "对任意网络执行修改类操作（如 P2P 重命名、样板批量替换）所需的最低 OP 等级（默认 2）。"
                )
                .defineInRange("modifyOpLevel", DEFAULT_MODIFY_OP_LEVEL, 0, 4);

        MODIFY_MAX_DISTANCE = builder
                .comment(
                        "Maximum distance in blocks for non-OP players to perform modification operations (0 = unlimited).",
                        "非 OP 玩家执行修改类操作的最大距离（方块数，0 表示不限制，默认 128）。"
                )
                .defineInRange("modifyMaxDistance", DEFAULT_MODIFY_MAX_DISTANCE, 0, 10000);

        ALLOW_TEAM_VIEW = builder
                .comment(
                        "Allow players in the same FTB Teams party to view each other's ME networks (read-only).",
                        "是否允许 FTB Teams 同队成员互相查看（只读）对方的 ME 网络与 Jade 提示（默认开启）。"
                )
                .define("allowTeamView", DEFAULT_ALLOW_TEAM_VIEW);

        ALLOW_ALL_PLAYERS_VIEW = builder
                .comment(
                        "Allow all players on the server to view any ME network (read-only; modify still requires owner or OP).",
                        "是否允许全服所有玩家只读查看任意 ME 网络（修改类操作仍需所有者或 OP，默认关闭）。"
                )
                .define("allowAllPlayersView", DEFAULT_ALLOW_ALL_PLAYERS_VIEW);

        builder.pop();

        builder.comment("Network snapshot synchronization settings / 快照同步与分页设置")
                .push("network");

        PAGE_SIZE = builder
                .comment(
                        "Maximum number of entries per snapshot page sent to clients.",
                        "服务端下发给客户端的快照单页最大条目数（默认 200）。"
                )
                .defineInRange("pageSize", DEFAULT_PAGE_SIZE, 10, 500);

        builder.pop();

        SPEC = builder.build();
    }

    private Ae2ToolkitConfig() {
    }

    public static int getSampleIntervalTicks() {
        return safeGet(SAMPLE_INTERVAL_TICKS, DEFAULT_SAMPLE_INTERVAL_TICKS);
    }

    public static int getTickBudgetMicros() {
        return safeGet(TICK_BUDGET_MICROS, DEFAULT_TICK_BUDGET_MICROS);
    }

    public static int getStuckThresholdSeconds() {
        return safeGet(STUCK_THRESHOLD_SECONDS, DEFAULT_STUCK_THRESHOLD_SECONDS);
    }

    public static int getStuckNotifyCooldownSeconds() {
        return safeGet(STUCK_NOTIFY_COOLDOWN_SECONDS, DEFAULT_STUCK_NOTIFY_COOLDOWN_SECONDS);
    }

    public static int getViewOpLevel() {
        return safeGet(VIEW_OP_LEVEL, DEFAULT_VIEW_OP_LEVEL);
    }

    public static int getModifyOpLevel() {
        return safeGet(MODIFY_OP_LEVEL, DEFAULT_MODIFY_OP_LEVEL);
    }

    public static int getModifyMaxDistance() {
        return safeGet(MODIFY_MAX_DISTANCE, DEFAULT_MODIFY_MAX_DISTANCE);
    }

    public static boolean isAllowTeamView() {
        return safeGet(ALLOW_TEAM_VIEW, DEFAULT_ALLOW_TEAM_VIEW);
    }

    public static boolean isAllowAllPlayersView() {
        return safeGet(ALLOW_ALL_PLAYERS_VIEW, DEFAULT_ALLOW_ALL_PLAYERS_VIEW);
    }

    public static boolean isEnableIoCounters() {
        return safeGet(ENABLE_IO_COUNTERS, DEFAULT_ENABLE_IO_COUNTERS);
    }

    public static int getPageSize() {
        return safeGet(PAGE_SIZE, DEFAULT_PAGE_SIZE);
    }

    public static double getOscillationRateWeight() {
        return safeGet(OSCILLATION_RATE_WEIGHT, DEFAULT_OSCILLATION_RATE_WEIGHT);
    }

    public static double getOscillationSleepWeight() {
        return safeGet(OSCILLATION_SLEEP_WEIGHT, DEFAULT_OSCILLATION_SLEEP_WEIGHT);
    }

    private static <T> T safeGet(ModConfigSpec.ConfigValue<T> value, T fallback) {
        try {
            return SPEC.isLoaded() ? value.get() : fallback;
        } catch (IllegalStateException ignored) {
            return fallback;
        }
    }
}
