package com.ae2toolkit.config;

import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * AE2 Toolkit 客户端配置（ModConfigSpec，CLIENT 类型）：
 * 保存 UI 风格、世界投影透明度、投影信息浮窗位置、搭建完成自动清投影及 3D 预览偏好。
 */
public final class Ae2ToolkitClientConfig {
    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.ConfigValue<String> UI_THEME;
    public static final ModConfigSpec.IntValue PROJECTION_OPACITY;
    public static final ModConfigSpec.BooleanValue AUTO_CLEAR_PROJECTION_ON_BUILD;
    public static final ModConfigSpec.BooleanValue SHOW_PROJECTION_HUD;
    public static final ModConfigSpec.DoubleValue PROJECTION_HUD_X_RATIO;
    public static final ModConfigSpec.DoubleValue PROJECTION_HUD_Y_RATIO;
    public static final ModConfigSpec.BooleanValue SHOW_PROJECTION_OUTLINES;
    public static final ModConfigSpec.BooleanValue PREVIEW_AUTO_SPIN;
    public static final ModConfigSpec.BooleanValue PREVIEW_HOVER_TOOLTIP;

    public static final String DEFAULT_UI_THEME = "obsidian_mono";
    public static final int DEFAULT_PROJECTION_OPACITY = 75;
    public static final int MIN_PROJECTION_OPACITY = 10;
    public static final int MAX_PROJECTION_OPACITY = 100;
    public static final boolean DEFAULT_AUTO_CLEAR_PROJECTION = true;
    public static final boolean DEFAULT_SHOW_PROJECTION_HUD = true;
    public static final double DEFAULT_HUD_X_RATIO = 1.0;
    public static final double DEFAULT_HUD_Y_RATIO = 0.02;
    public static final boolean DEFAULT_SHOW_PROJECTION_OUTLINES = true;
    public static final boolean DEFAULT_PREVIEW_AUTO_SPIN = true;
    public static final boolean DEFAULT_PREVIEW_HOVER_TOOLTIP = true;

    // 单元测试 / 配置未加载前的内存兜底值
    private static volatile String runtimeTheme = DEFAULT_UI_THEME;
    private static volatile int runtimeOpacity = DEFAULT_PROJECTION_OPACITY;
    private static volatile boolean runtimeAutoClear = DEFAULT_AUTO_CLEAR_PROJECTION;
    private static volatile boolean runtimeShowHud = DEFAULT_SHOW_PROJECTION_HUD;
    private static volatile double runtimeHudX = DEFAULT_HUD_X_RATIO;
    private static volatile double runtimeHudY = DEFAULT_HUD_Y_RATIO;
    private static volatile boolean runtimeShowOutlines = DEFAULT_SHOW_PROJECTION_OUTLINES;
    private static volatile boolean runtimeAutoSpin = DEFAULT_PREVIEW_AUTO_SPIN;
    private static volatile boolean runtimeHoverTooltip = DEFAULT_PREVIEW_HOVER_TOOLTIP;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        builder.comment("Client UI & Multiblock Projection Settings / 客户端界面与多方块投影设置")
                .push("ui");
        UI_THEME = builder
                .comment(
                        "Active UI color theme for AE2 Toolkit Diagnostic & Multiblock Builder screens.",
                        "Available values: obsidian_mono, frost_light, fluix_deep, emerald_crt, amber_forge, crimson_core"
                )
                .define("uiTheme", DEFAULT_UI_THEME);
        PROJECTION_OPACITY = builder
                .comment("World multiblock projection opacity percentage (10 - 100).")
                .defineInRange("projectionOpacity", DEFAULT_PROJECTION_OPACITY, MIN_PROJECTION_OPACITY, MAX_PROJECTION_OPACITY);
        AUTO_CLEAR_PROJECTION_ON_BUILD = builder
                .comment("Automatically clear active world projection when multiblock build completes (kept on missing materials/failure).")
                .define("autoClearProjectionOnBuild", DEFAULT_AUTO_CLEAR_PROJECTION);
        SHOW_PROJECTION_HUD = builder
                .comment("Show floating world projection info card HUD.")
                .define("showProjectionHud", DEFAULT_SHOW_PROJECTION_HUD);
        PROJECTION_HUD_X_RATIO = builder
                .comment("Normalized horizontal position (0.0 = left, 1.0 = right) of the projection HUD card.")
                .defineInRange("projectionHudXRatio", DEFAULT_HUD_X_RATIO, 0.0, 1.0);
        PROJECTION_HUD_Y_RATIO = builder
                .comment("Normalized vertical position (0.0 = top, 1.0 = bottom) of the projection HUD card.")
                .defineInRange("projectionHudYRatio", DEFAULT_HUD_Y_RATIO, 0.0, 1.0);
        SHOW_PROJECTION_OUTLINES = builder
                .comment("Show bounding box and blocked-block warning outlines on world projection.")
                .define("showProjectionOutlines", DEFAULT_SHOW_PROJECTION_OUTLINES);
        PREVIEW_AUTO_SPIN = builder
                .comment("Enable 3D preview auto-rotation by default when opening Multiblock Builder.")
                .define("previewAutoSpin", DEFAULT_PREVIEW_AUTO_SPIN);
        PREVIEW_HOVER_TOOLTIP = builder
                .comment("Show floating block icon & name card when hovering blocks in 3D preview.")
                .define("previewHoverTooltip", DEFAULT_PREVIEW_HOVER_TOOLTIP);
        builder.pop();
        SPEC = builder.build();
    }

    private Ae2ToolkitClientConfig() {
    }

    public static String getUiTheme() {
        try {
            if (SPEC.isLoaded()) return UI_THEME.get();
        } catch (IllegalStateException ignored) {}
        return runtimeTheme;
    }

    public static void setUiTheme(String themeId) {
        if (themeId == null || themeId.isBlank()) return;
        runtimeTheme = themeId;
        try {
            if (SPEC.isLoaded()) {
                UI_THEME.set(themeId);
                SPEC.save();
            }
        } catch (Throwable ignored) {}
    }

    public static int getProjectionOpacity() {
        try {
            if (SPEC.isLoaded()) return clampOpacity(PROJECTION_OPACITY.get());
        } catch (IllegalStateException ignored) {}
        return clampOpacity(runtimeOpacity);
    }

    public static void setProjectionOpacity(int percent) {
        int clamped = clampOpacity(percent);
        runtimeOpacity = clamped;
        try {
            if (SPEC.isLoaded()) {
                PROJECTION_OPACITY.set(clamped);
                SPEC.save();
            }
        } catch (Throwable ignored) {}
    }

    public static boolean isAutoClearProjectionOnBuild() {
        try {
            if (SPEC.isLoaded()) return AUTO_CLEAR_PROJECTION_ON_BUILD.get();
        } catch (IllegalStateException ignored) {}
        return runtimeAutoClear;
    }

    public static void setAutoClearProjectionOnBuild(boolean enabled) {
        runtimeAutoClear = enabled;
        try {
            if (SPEC.isLoaded()) {
                AUTO_CLEAR_PROJECTION_ON_BUILD.set(enabled);
                SPEC.save();
            }
        } catch (Throwable ignored) {}
    }

    public static boolean isShowProjectionHud() {
        try {
            if (SPEC.isLoaded()) return SHOW_PROJECTION_HUD.get();
        } catch (IllegalStateException ignored) {}
        return runtimeShowHud;
    }

    public static void setShowProjectionHud(boolean enabled) {
        runtimeShowHud = enabled;
        try {
            if (SPEC.isLoaded()) {
                SHOW_PROJECTION_HUD.set(enabled);
                SPEC.save();
            }
        } catch (Throwable ignored) {}
    }

    public static double getProjectionHudXRatio() {
        try {
            if (SPEC.isLoaded()) return clampRatio(PROJECTION_HUD_X_RATIO.get());
        } catch (IllegalStateException ignored) {}
        return clampRatio(runtimeHudX);
    }

    public static double getProjectionHudYRatio() {
        try {
            if (SPEC.isLoaded()) return clampRatio(PROJECTION_HUD_Y_RATIO.get());
        } catch (IllegalStateException ignored) {}
        return clampRatio(runtimeHudY);
    }

    public static void setProjectionHudPosition(double xRatio, double yRatio) {
        double cx = clampRatio(xRatio);
        double cy = clampRatio(yRatio);
        runtimeHudX = cx;
        runtimeHudY = cy;
        try {
            if (SPEC.isLoaded()) {
                PROJECTION_HUD_X_RATIO.set(cx);
                PROJECTION_HUD_Y_RATIO.set(cy);
                SPEC.save();
            }
        } catch (Throwable ignored) {}
    }

    public static void resetProjectionHudPosition() {
        setProjectionHudPosition(DEFAULT_HUD_X_RATIO, DEFAULT_HUD_Y_RATIO);
    }

    public static boolean isShowProjectionOutlines() {
        try {
            if (SPEC.isLoaded()) return SHOW_PROJECTION_OUTLINES.get();
        } catch (IllegalStateException ignored) {}
        return runtimeShowOutlines;
    }

    public static void setShowProjectionOutlines(boolean enabled) {
        runtimeShowOutlines = enabled;
        try {
            if (SPEC.isLoaded()) {
                SHOW_PROJECTION_OUTLINES.set(enabled);
                SPEC.save();
            }
        } catch (Throwable ignored) {}
    }

    public static boolean isPreviewAutoSpin() {
        try {
            if (SPEC.isLoaded()) return PREVIEW_AUTO_SPIN.get();
        } catch (IllegalStateException ignored) {}
        return runtimeAutoSpin;
    }

    public static void setPreviewAutoSpin(boolean enabled) {
        runtimeAutoSpin = enabled;
        try {
            if (SPEC.isLoaded()) {
                PREVIEW_AUTO_SPIN.set(enabled);
                SPEC.save();
            }
        } catch (Throwable ignored) {}
    }

    public static boolean isPreviewHoverTooltip() {
        try {
            if (SPEC.isLoaded()) return PREVIEW_HOVER_TOOLTIP.get();
        } catch (IllegalStateException ignored) {}
        return runtimeHoverTooltip;
    }

    public static void setPreviewHoverTooltip(boolean enabled) {
        runtimeHoverTooltip = enabled;
        try {
            if (SPEC.isLoaded()) {
                PREVIEW_HOVER_TOOLTIP.set(enabled);
                SPEC.save();
            }
        } catch (Throwable ignored) {}
    }

    public static void resetAllToDefaults() {
        setUiTheme(DEFAULT_UI_THEME);
        setProjectionOpacity(DEFAULT_PROJECTION_OPACITY);
        setAutoClearProjectionOnBuild(DEFAULT_AUTO_CLEAR_PROJECTION);
        setShowProjectionHud(DEFAULT_SHOW_PROJECTION_HUD);
        resetProjectionHudPosition();
        setShowProjectionOutlines(DEFAULT_SHOW_PROJECTION_OUTLINES);
        setPreviewAutoSpin(DEFAULT_PREVIEW_AUTO_SPIN);
        setPreviewHoverTooltip(DEFAULT_PREVIEW_HOVER_TOOLTIP);
    }

    public static int clampOpacity(int percent) {
        return Math.max(MIN_PROJECTION_OPACITY, Math.min(MAX_PROJECTION_OPACITY, percent));
    }

    public static double clampRatio(double ratio) {
        if (Double.isNaN(ratio) || Double.isInfinite(ratio)) return 0.0;
        return Math.max(0.0, Math.min(1.0, ratio));
    }
}
