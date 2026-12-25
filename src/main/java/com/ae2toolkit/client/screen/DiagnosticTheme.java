package com.ae2toolkit.client.screen;

import com.ae2toolkit.config.Ae2ToolkitClientConfig;
import com.ae2toolkit.module.health.LagLevel;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import org.jetbrains.annotations.Nullable;

/**
 * AE2 Toolkit 客户端界面主题配色与像素级绘制辅助工具：
 * 支持 6 套高对比精致配色风格（曜石极简 / 雪原白昼 / 量子深蓝 / 翡翠终端 / 琥珀工坊 / 绯红核心），
 * 可在诊断仪与多方块构筑器顶栏实时热切换并持久化至客户端配置。
 */
public final class DiagnosticTheme {

    public enum UiTheme {
        OBSIDIAN_MONO("obsidian_mono", "ae2toolkit.ui.theme.obsidian_mono", false),
        FROST_LIGHT("frost_light", "ae2toolkit.ui.theme.frost_light", true),
        FLUIX_DEEP("fluix_deep", "ae2toolkit.ui.theme.fluix_deep", false),
        EMERALD_CRT("emerald_crt", "ae2toolkit.ui.theme.emerald_crt", false),
        AMBER_FORGE("amber_forge", "ae2toolkit.ui.theme.amber_forge", false),
        CRIMSON_CORE("crimson_core", "ae2toolkit.ui.theme.crimson_core", false);

        private final String id;
        private final String translationKey;
        private final boolean lightMode;

        UiTheme(String id, String translationKey, boolean lightMode) {
            this.id = id;
            this.translationKey = translationKey;
            this.lightMode = lightMode;
        }

        public String id() {
            return this.id;
        }

        public String translationKey() {
            return this.translationKey;
        }

        public boolean isLightMode() {
            return this.lightMode;
        }

        public Component displayName() {
            return Component.translatable(this.translationKey);
        }

        public static UiTheme byId(@Nullable String id) {
            if (id == null || id.isBlank()) {
                return OBSIDIAN_MONO;
            }
            String norm = id.trim().toLowerCase(Locale.ROOT);
            for (UiTheme t : values()) {
                if (t.id.equals(norm)) {
                    return t;
                }
            }
            return OBSIDIAN_MONO;
        }
    }

    private static volatile UiTheme currentTheme = UiTheme.OBSIDIAN_MONO;

    // ===== 背景与面板色（随当前主题动态更新） =====
    public static int BG_DEEP = 0xF2080808;
    public static int BG_PANEL = 0xFF101010;
    public static int BG_HEADER = 0xFF161616;
    public static int BG_CONTROL = 0xFF0C0C0C;
    public static int BG_TOAST = 0xF6141414;
    public static int PREVIEW_BG = 0xFF0A0A0A;
    public static int HUD_BG = 0xDF0A0A0A;

    // ===== 表格行色 =====
    public static int ROW_EVEN = 0xFF0E0E0E;
    public static int ROW_ODD = 0xFF141414;
    public static int ROW_HOVER = 0xFF232323;
    public static int ROW_SELECTED = 0xFF282828;
    public static int ROW_PROBLEM = 0xFF1E1E1E;
    public static int ROW_PROBLEM_HOVER = 0xFF2C2C2C;
    public static int ROW_GROUP = 0xFF181818;
    public static int ROW_GROUP_HOVER = 0xFF262626;
    public static int ROW_CHILD = 0xFF0B0B0B;

    // ===== 边框与分隔线 =====
    public static int BORDER_SHADOW = 0xFF000000;
    public static int BORDER_OUTER = 0xFF565656;
    public static int BORDER_INNER = 0xFF2A2A2A;
    public static int BORDER_FOCUS = 0xFFFFFFFF;
    public static int WINDOW_INNER_BORDER = 0xFF1B1B1B;
    public static int CORNER_ACCENT = 0xFFFFFFFF;

    // ===== 强调色 =====
    public static int ACCENT_CYAN = 0xFFFFFFFF;
    public static int ACCENT_CYAN_DIM = 0xFF262626;
    public static int ACCENT_FLUIX = 0xFFD4D4D4;
    public static int ACCENT_FLUIX_DIM = 0xFF1F1F1F;

    // ===== 状态语义色 =====
    public static int STATUS_OK = 0xFFB8B8B8;
    public static int STATUS_WARN = 0xFFE2E2E2;
    public static int STATUS_DANGER = 0xFFFFFFFF;

    // ===== 文本色 =====
    public static int TEXT_PRIMARY = 0xFFF5F5F5;
    public static int TEXT_SECONDARY = 0xFFB4B4B4;
    public static int TEXT_HEADER = 0xFFE0E0E0;
    public static int TEXT_MUTED = 0xFF707070;
    public static int TEXT_INVERTED = 0xFF080808;
    public static int TEXT_EMPHASIS = 0xFFFFFFFF;

    // ===== 按钮与滚动条 =====
    public static int BTN_BG = 0xFF161616;
    public static int BTN_BG_HOVER = 0xFF262626;
    public static int BTN_BG_ACTIVE = 0xFF222222;
    public static int BTN_BG_INVERTED = 0xFFF2F2F2;
    public static int BTN_BG_DISABLED = 0xFF0E0E0E;
    public static int BTN_TOP_HIGHLIGHT = 0xFF202020;
    public static int BTN_TOP_HIGHLIGHT_HOVER = 0xFF3A3A3A;

    public static int SCROLL_TRACK = 0xFF0B0B0B;
    public static int SCROLL_THUMB = 0xFF4A4A4A;
    public static int SCROLL_THUMB_HOVER = 0xFFB8B8B8;
    public static int PROGRESS_FILL = 0xFFEFEFEF;

    static {
        applyTheme(UiTheme.OBSIDIAN_MONO);
    }

    private DiagnosticTheme() {
    }

    public static UiTheme getCurrentTheme() {
        return currentTheme;
    }

    public static void applyThemeById(@Nullable String themeId) {
        applyTheme(UiTheme.byId(themeId));
    }

    public static UiTheme cycleTheme(int delta) {
        UiTheme[] all = UiTheme.values();
        int idx = (currentTheme.ordinal() + delta) % all.length;
        if (idx < 0) idx += all.length;
        UiTheme next = all[idx];
        applyTheme(next);
        Ae2ToolkitClientConfig.setUiTheme(next.id());
        return next;
    }

    public static Component getThemeButtonLabel() {
        return Component.translatable("ae2toolkit.ui.theme_btn", currentTheme.displayName());
    }

    public static void applyTheme(UiTheme theme) {
        UiTheme t = theme != null ? theme : UiTheme.OBSIDIAN_MONO;
        currentTheme = t;
        switch (t) {
            case OBSIDIAN_MONO -> {
                BG_DEEP = 0xF2080808;
                BG_PANEL = 0xFF101010;
                BG_HEADER = 0xFF161616;
                BG_CONTROL = 0xFF0C0C0C;
                BG_TOAST = 0xF6141414;
                PREVIEW_BG = 0xFF0A0A0A;
                HUD_BG = 0xDF0A0A0A;

                ROW_EVEN = 0xFF0E0E0E;
                ROW_ODD = 0xFF141414;
                ROW_HOVER = 0xFF232323;
                ROW_SELECTED = 0xFF282828;
                ROW_PROBLEM = 0xFF1E1E1E;
                ROW_PROBLEM_HOVER = 0xFF2C2C2C;
                ROW_GROUP = 0xFF181818;
                ROW_GROUP_HOVER = 0xFF262626;
                ROW_CHILD = 0xFF0B0B0B;

                BORDER_SHADOW = 0xFF000000;
                BORDER_OUTER = 0xFF565656;
                BORDER_INNER = 0xFF2A2A2A;
                BORDER_FOCUS = 0xFFFFFFFF;
                WINDOW_INNER_BORDER = 0xFF1B1B1B;
                CORNER_ACCENT = 0xFFFFFFFF;

                ACCENT_CYAN = 0xFFFFFFFF;
                ACCENT_CYAN_DIM = 0xFF262626;
                ACCENT_FLUIX = 0xFFD4D4D4;
                ACCENT_FLUIX_DIM = 0xFF1F1F1F;

                STATUS_OK = 0xFFB8B8B8;
                STATUS_WARN = 0xFFE2E2E2;
                STATUS_DANGER = 0xFFFFFFFF;

                TEXT_PRIMARY = 0xFFF5F5F5;
                TEXT_SECONDARY = 0xFFB4B4B4;
                TEXT_HEADER = 0xFFE0E0E0;
                TEXT_MUTED = 0xFF707070;
                TEXT_INVERTED = 0xFF080808;
                TEXT_EMPHASIS = 0xFFFFFFFF;

                BTN_BG = 0xFF161616;
                BTN_BG_HOVER = 0xFF262626;
                BTN_BG_ACTIVE = 0xFF222222;
                BTN_BG_INVERTED = 0xFFF2F2F2;
                BTN_BG_DISABLED = 0xFF0E0E0E;
                BTN_TOP_HIGHLIGHT = 0xFF202020;
                BTN_TOP_HIGHLIGHT_HOVER = 0xFF3A3A3A;

                SCROLL_TRACK = 0xFF0B0B0B;
                SCROLL_THUMB = 0xFF4A4A4A;
                SCROLL_THUMB_HOVER = 0xFFB8B8B8;
                PROGRESS_FILL = 0xFFEFEFEF;
            }
            case FROST_LIGHT -> {
                BG_DEEP = 0xF5EEF2F7;
                BG_PANEL = 0xFFF8FAFC;
                BG_HEADER = 0xFFE2E8F0;
                BG_CONTROL = 0xFFFFFFFF;
                BG_TOAST = 0xF8FFFFFF;
                PREVIEW_BG = 0xFFDCE4EE;
                HUD_BG = 0xE8F1F5F9;

                ROW_EVEN = 0xFFF8FAFC;
                ROW_ODD = 0xFFF0F4F8;
                ROW_HOVER = 0xFFDBEAFE;
                ROW_SELECTED = 0xFFBFDBFE;
                ROW_PROBLEM = 0xFFFEE2E2;
                ROW_PROBLEM_HOVER = 0xFFFECACA;
                ROW_GROUP = 0xFFE6EDF5;
                ROW_GROUP_HOVER = 0xFFD5E3F4;
                ROW_CHILD = 0xFFFCFDFE;

                BORDER_SHADOW = 0xFF94A3B8;
                BORDER_OUTER = 0xFF64748B;
                BORDER_INNER = 0xFFCBD5E1;
                BORDER_FOCUS = 0xFF1D4ED8;
                WINDOW_INNER_BORDER = 0xFFFFFFFF;
                CORNER_ACCENT = 0xFF1E40AF;

                ACCENT_CYAN = 0xFF1D4ED8;
                ACCENT_CYAN_DIM = 0xFFDBEAFE;
                ACCENT_FLUIX = 0xFF6D28D9;
                ACCENT_FLUIX_DIM = 0xFFEDE9FE;

                STATUS_OK = 0xFF15803D;
                STATUS_WARN = 0xFFB45309;
                STATUS_DANGER = 0xFFB91C1C;

                TEXT_PRIMARY = 0xFF0F172A;
                TEXT_SECONDARY = 0xFF334155;
                TEXT_HEADER = 0xFF1E293B;
                TEXT_MUTED = 0xFF64748B;
                TEXT_INVERTED = 0xFFFFFFFF;
                TEXT_EMPHASIS = 0xFF0F172A;

                BTN_BG = 0xFFE8EEF5;
                BTN_BG_HOVER = 0xFFD5E2F2;
                BTN_BG_ACTIVE = 0xFFCBD9EC;
                BTN_BG_INVERTED = 0xFF1E3A8A;
                BTN_BG_DISABLED = 0xFFF1F5F9;
                BTN_TOP_HIGHLIGHT = 0xFFFFFFFF;
                BTN_TOP_HIGHLIGHT_HOVER = 0xFFEFF6FF;

                SCROLL_TRACK = 0xFFE2E8F0;
                SCROLL_THUMB = 0xFF94A3B8;
                SCROLL_THUMB_HOVER = 0xFF475569;
                PROGRESS_FILL = 0xFF2563EB;
            }
            case FLUIX_DEEP -> {
                BG_DEEP = 0xF20B1020;
                BG_PANEL = 0xFF11182C;
                BG_HEADER = 0xFF192340;
                BG_CONTROL = 0xFF0E1426;
                BG_TOAST = 0xF616203B;
                PREVIEW_BG = 0xFF090E1C;
                HUD_BG = 0xE00C1326;

                ROW_EVEN = 0xFF10172B;
                ROW_ODD = 0xFF151E36;
                ROW_HOVER = 0xFF233158;
                ROW_SELECTED = 0xFF2A3B6A;
                ROW_PROBLEM = 0xFF2D1B38;
                ROW_PROBLEM_HOVER = 0xFF3D244C;
                ROW_GROUP = 0xFF1A2542;
                ROW_GROUP_HOVER = 0xFF27375F;
                ROW_CHILD = 0xFF0C1222;

                BORDER_SHADOW = 0xFF04060D;
                BORDER_OUTER = 0xFF4E6299;
                BORDER_INNER = 0xFF28365C;
                BORDER_FOCUS = 0xFF7DD3FC;
                WINDOW_INNER_BORDER = 0xFF1C294A;
                CORNER_ACCENT = 0xFFA78BFA;

                ACCENT_CYAN = 0xFF38BDF8;
                ACCENT_CYAN_DIM = 0xFF172C4A;
                ACCENT_FLUIX = 0xFFC084FC;
                ACCENT_FLUIX_DIM = 0xFF2B1E4A;

                STATUS_OK = 0xFF6EE7B7;
                STATUS_WARN = 0xFFFDE047;
                STATUS_DANGER = 0xFFFCA5A5;

                TEXT_PRIMARY = 0xFFF1F5F9;
                TEXT_SECONDARY = 0xFFB8C7E0;
                TEXT_HEADER = 0xFFE2ECFF;
                TEXT_MUTED = 0xFF6E82AD;
                TEXT_INVERTED = 0xFF080D1A;
                TEXT_EMPHASIS = 0xFF7DD3FC;

                BTN_BG = 0xFF192440;
                BTN_BG_HOVER = 0xFF273861;
                BTN_BG_ACTIVE = 0xFF213154;
                BTN_BG_INVERTED = 0xFF7DD3FC;
                BTN_BG_DISABLED = 0xFF0F1526;
                BTN_TOP_HIGHLIGHT = 0xFF27365E;
                BTN_TOP_HIGHLIGHT_HOVER = 0xFF3A4F85;

                SCROLL_TRACK = 0xFF0B1121;
                SCROLL_THUMB = 0xFF3D5082;
                SCROLL_THUMB_HOVER = 0xFF7DD3FC;
                PROGRESS_FILL = 0xFF38BDF8;
            }
            case EMERALD_CRT -> {
                BG_DEEP = 0xF206120D;
                BG_PANEL = 0xFF0B1C15;
                BG_HEADER = 0xFF10281E;
                BG_CONTROL = 0xFF081610;
                BG_TOAST = 0xF60E241B;
                PREVIEW_BG = 0xFF06110C;
                HUD_BG = 0xE0081610;

                ROW_EVEN = 0xFF0A1913;
                ROW_ODD = 0xFF0F221A;
                ROW_HOVER = 0xFF18382B;
                ROW_SELECTED = 0xFF1E4736;
                ROW_PROBLEM = 0xFF262014;
                ROW_PROBLEM_HOVER = 0xFF362D1A;
                ROW_GROUP = 0xFF122B20;
                ROW_GROUP_HOVER = 0xFF1B3F2F;
                ROW_CHILD = 0xFF07130E;

                BORDER_SHADOW = 0xFF020805;
                BORDER_OUTER = 0xFF2D6E52;
                BORDER_INNER = 0xFF1B4533;
                BORDER_FOCUS = 0xFF34D399;
                WINDOW_INNER_BORDER = 0xFF123023;
                CORNER_ACCENT = 0xFF34D399;

                ACCENT_CYAN = 0xFF34D399;
                ACCENT_CYAN_DIM = 0xFF133627;
                ACCENT_FLUIX = 0xFF6EE7B7;
                ACCENT_FLUIX_DIM = 0xFF102D21;

                STATUS_OK = 0xFF4ADE80;
                STATUS_WARN = 0xFFFACC15;
                STATUS_DANGER = 0xFFF87171;

                TEXT_PRIMARY = 0xFFECFDF5;
                TEXT_SECONDARY = 0xFFA7D9C4;
                TEXT_HEADER = 0xFFD1FAE5;
                TEXT_MUTED = 0xFF5A8F79;
                TEXT_INVERTED = 0xFF04140D;
                TEXT_EMPHASIS = 0xFF6EE7B7;

                BTN_BG = 0xFF10281E;
                BTN_BG_HOVER = 0xFF193E2E;
                BTN_BG_ACTIVE = 0xFF163628;
                BTN_BG_INVERTED = 0xFF34D399;
                BTN_BG_DISABLED = 0xFF0A1812;
                BTN_TOP_HIGHLIGHT = 0xFF193C2D;
                BTN_TOP_HIGHLIGHT_HOVER = 0xFF285C46;

                SCROLL_TRACK = 0xFF07140E;
                SCROLL_THUMB = 0xFF265C45;
                SCROLL_THUMB_HOVER = 0xFF34D399;
                PROGRESS_FILL = 0xFF34D399;
            }
            case AMBER_FORGE -> {
                BG_DEEP = 0xF214100B;
                BG_PANEL = 0xFF1C1710;
                BG_HEADER = 0xFF272016;
                BG_CONTROL = 0xFF16120C;
                BG_TOAST = 0xF6241D14;
                PREVIEW_BG = 0xFF120E09;
                HUD_BG = 0xE016110B;

                ROW_EVEN = 0xFF1A150E;
                ROW_ODD = 0xFF211B13;
                ROW_HOVER = 0xFF362B1D;
                ROW_SELECTED = 0xFF423421;
                ROW_PROBLEM = 0xFF341A16;
                ROW_PROBLEM_HOVER = 0xFF46231D;
                ROW_GROUP = 0xFF292117;
                ROW_GROUP_HOVER = 0xFF3B2F20;
                ROW_CHILD = 0xFF14100B;

                BORDER_SHADOW = 0xFF080604;
                BORDER_OUTER = 0xFF8C6834;
                BORDER_INNER = 0xFF473720;
                BORDER_FOCUS = 0xFFFBBF24;
                WINDOW_INNER_BORDER = 0xFF2E2417;
                CORNER_ACCENT = 0xFFF59E0B;

                ACCENT_CYAN = 0xFFFBBF24;
                ACCENT_CYAN_DIM = 0xFF3B2B14;
                ACCENT_FLUIX = 0xFFFB923C;
                ACCENT_FLUIX_DIM = 0xFF382214;

                STATUS_OK = 0xFFA3E635;
                STATUS_WARN = 0xFFFBBF24;
                STATUS_DANGER = 0xFFF87171;

                TEXT_PRIMARY = 0xFFFEFCE8;
                TEXT_SECONDARY = 0xFFD6C4A3;
                TEXT_HEADER = 0xFFFDE68A;
                TEXT_MUTED = 0xFF8C7B60;
                TEXT_INVERTED = 0xFF140F08;
                TEXT_EMPHASIS = 0xFFFCD34D;

                BTN_BG = 0xFF261F15;
                BTN_BG_HOVER = 0xFF3A2F1F;
                BTN_BG_ACTIVE = 0xFF33291B;
                BTN_BG_INVERTED = 0xFFFBBF24;
                BTN_BG_DISABLED = 0xFF18140E;
                BTN_TOP_HIGHLIGHT = 0xFF382D1E;
                BTN_TOP_HIGHLIGHT_HOVER = 0xFF54432C;

                SCROLL_TRACK = 0xFF14100B;
                SCROLL_THUMB = 0xFF6E532B;
                SCROLL_THUMB_HOVER = 0xFFFBBF24;
                PROGRESS_FILL = 0xFFF59E0B;
            }
            case CRIMSON_CORE -> {
                BG_DEEP = 0xF214090C;
                BG_PANEL = 0xFF1D0E12;
                BG_HEADER = 0xFF2A141A;
                BG_CONTROL = 0xFF160B0E;
                BG_TOAST = 0xF6261217;
                PREVIEW_BG = 0xFF11070A;
                HUD_BG = 0xE0180B0F;

                ROW_EVEN = 0xFF1B0D11;
                ROW_ODD = 0xFF231116;
                ROW_HOVER = 0xFF3B1C25;
                ROW_SELECTED = 0xFF4A222E;
                ROW_PROBLEM = 0xFF3E151E;
                ROW_PROBLEM_HOVER = 0xFF521C28;
                ROW_GROUP = 0xFF2B141B;
                ROW_GROUP_HOVER = 0xFF3F1E28;
                ROW_CHILD = 0xFF14090C;

                BORDER_SHADOW = 0xFF080305;
                BORDER_OUTER = 0xFF943B52;
                BORDER_INNER = 0xFF4A202B;
                BORDER_FOCUS = 0xFFFB7185;
                WINDOW_INNER_BORDER = 0xFF30151C;
                CORNER_ACCENT = 0xFFFB7185;

                ACCENT_CYAN = 0xFFFB7185;
                ACCENT_CYAN_DIM = 0xFF401924;
                ACCENT_FLUIX = 0xFFFDA4AF;
                ACCENT_FLUIX_DIM = 0xFF36161F;

                STATUS_OK = 0xFF86EFAC;
                STATUS_WARN = 0xFFFDE047;
                STATUS_DANGER = 0xFFFF6B81;

                TEXT_PRIMARY = 0xFFFFF1F2;
                TEXT_SECONDARY = 0xFFD9B2BA;
                TEXT_HEADER = 0xFFFFE4E6;
                TEXT_MUTED = 0xFF8F626D;
                TEXT_INVERTED = 0xFF14070B;
                TEXT_EMPHASIS = 0xFFFDA4AF;

                BTN_BG = 0xFF29141A;
                BTN_BG_HOVER = 0xFF401E28;
                BTN_BG_ACTIVE = 0xFF381A23;
                BTN_BG_INVERTED = 0xFFFB7185;
                BTN_BG_DISABLED = 0xFF1A0C10;
                BTN_TOP_HIGHLIGHT = 0xFF3B1C25;
                BTN_TOP_HIGHLIGHT_HOVER = 0xFF592A38;

                SCROLL_TRACK = 0xFF14080B;
                SCROLL_THUMB = 0xFF732E40;
                SCROLL_THUMB_HOVER = 0xFFFB7185;
                PROGRESS_FILL = 0xFFFB7185;
            }
        }
    }

    /**
     * 判断按键是否为用户绑定的背包键（默认 E），用于在未聚焦文本框时关闭界面。
     */
    public static boolean isInventoryCloseKey(int keyCode, int scanCode) {
        return Minecraft.getInstance().options.keyInventory.matches(keyCode, scanCode);
    }

    /**
     * 绘制带像素级外阴影与主题强调色四角 L 形角标的主窗口外框。
     */
    public static void drawPixelWindow(GuiGraphics g, int x, int y, int w, int h) {
        if (w <= 4 || h <= 4) {
            return;
        }
        drawBorder(g, x - 1, y - 1, w + 2, h + 2, BORDER_SHADOW);
        g.fill(x, y, x + w, y + h, BG_DEEP);
        drawBorder(g, x, y, w, h, BORDER_OUTER);
        drawBorder(g, x + 1, y + 1, w - 2, h - 2, WINDOW_INNER_BORDER);

        int corner = 4;
        int c = CORNER_ACCENT;
        g.fill(x, y, x + corner, y + 1, c);
        g.fill(x, y, x + 1, y + corner, c);
        g.fill(x + w - corner, y, x + w, y + 1, c);
        g.fill(x + w - 1, y, x + w, y + corner, c);
        g.fill(x, y + h - 1, x + corner, y + h, c);
        g.fill(x, y + h - corner, x + 1, y + h, c);
        g.fill(x + w - corner, y + h - 1, x + w, y + h, c);
        g.fill(x + w - 1, y + h - corner, x + w, y + h, c);
    }

    public static void drawPanel(GuiGraphics guiGraphics, int x, int y, int width, int height, int bgColor, int borderColor) {
        if (width <= 0 || height <= 0) {
            return;
        }
        guiGraphics.fill(x, y, x + width, y + height, bgColor);
        drawBorder(guiGraphics, x, y, width, height, borderColor);
    }

    public static void drawBorder(GuiGraphics guiGraphics, int x, int y, int width, int height, int color) {
        if (width <= 0 || height <= 0) {
            return;
        }
        guiGraphics.fill(x, y, x + width, y + 1, color);
        guiGraphics.fill(x, y + height - 1, x + width, y + height, color);
        guiGraphics.fill(x, y, x + 1, y + height, color);
        guiGraphics.fill(x + width - 1, y, x + width, y + height, color);
    }

    public static void drawAccentTop(GuiGraphics guiGraphics, int x, int y, int width, int color) {
        if (width <= 0) {
            return;
        }
        guiGraphics.fill(x, y, x + width, y + 1, color);
    }

    public static void drawPixelBar(GuiGraphics g, int x, int y, int w, int h, double ratio) {
        if (w <= 2 || h <= 2) {
            return;
        }
        double clamped = Math.max(0.0, Math.min(1.0, ratio));
        drawPanel(g, x, y, w, h, BG_CONTROL, BORDER_OUTER);
        int innerW = w - 2;
        int fillW = (int) Math.round(innerW * clamped);
        if (fillW > 0) {
            g.fill(x + 1, y + 1, x + 1 + fillW, y + h - 1, PROGRESS_FILL);
            g.fill(x + 1, y + 1, x + 1 + fillW, y + 2, CORNER_ACCENT);
        }
        if (w >= 40) {
            for (int i = 1; i <= 3; i++) {
                int tx = x + 1 + (innerW * i) / 4;
                g.fill(tx, y + 1, tx + 1, y + h - 1, 0x33000000);
            }
        }
    }

    public static int drawLagBadge(GuiGraphics g, Font font, LagLevel level, int x, int y) {
        String text = Component.translatable(level.getTranslationKey()).getString();
        int textW = font.width(text);
        int w = textW + 8;
        int h = 11;
        int bg;
        int border;
        int fg;
        switch (level) {
            case VERY_LAGGY -> {
                bg = BTN_BG_INVERTED;
                border = BORDER_FOCUS;
                fg = TEXT_INVERTED;
            }
            case LAGGY -> {
                bg = ROW_PROBLEM_HOVER;
                border = STATUS_DANGER;
                fg = STATUS_DANGER;
            }
            case MODERATE -> {
                bg = ROW_GROUP_HOVER;
                border = STATUS_WARN;
                fg = STATUS_WARN;
            }
            case SLIGHT -> {
                bg = ROW_GROUP;
                border = BORDER_OUTER;
                fg = TEXT_PRIMARY;
            }
            default -> {
                bg = BG_HEADER;
                border = BORDER_INNER;
                fg = STATUS_OK;
            }
        }
        drawPanel(g, x, y, w, h, bg, border);
        g.drawString(font, text, x + 4, y + 2, fg, false);
        return w;
    }

    public static int drawBadge(GuiGraphics guiGraphics, Font font, String text, int x, int y, int bgColor, int textColor) {
        int textW = font.width(text);
        int badgeW = textW + 6;
        int badgeH = 11;
        guiGraphics.fill(x, y, x + badgeW, y + badgeH, bgColor);
        drawBorder(guiGraphics, x, y, badgeW, badgeH, BORDER_INNER);
        guiGraphics.drawString(font, text, x + 3, y + 2, textColor, false);
        return badgeW;
    }

    public static int drawInvertedBadge(GuiGraphics guiGraphics, Font font, String text, int x, int y) {
        int textW = font.width(text);
        int badgeW = textW + 6;
        int badgeH = 11;
        guiGraphics.fill(x, y, x + badgeW, y + badgeH, BTN_BG_INVERTED);
        guiGraphics.drawString(font, text, x + 3, y + 2, TEXT_INVERTED, false);
        return badgeW;
    }

    public static String truncateToWidth(Font font, @Nullable String text, int maxWidth) {
        if (text == null || text.isEmpty() || maxWidth <= 0) {
            return "";
        }
        if (font.width(text) <= maxWidth) {
            return text;
        }
        String ellipsis = "…";
        int ellipsisW = font.width(ellipsis);
        if (maxWidth <= ellipsisW) {
            return font.plainSubstrByWidth(text, maxWidth);
        }
        return font.plainSubstrByWidth(text, maxWidth - ellipsisW) + ellipsis;
    }

    public static void drawRightAligned(GuiGraphics guiGraphics, Font font, String text, int rightX, int y, int color) {
        int w = font.width(text);
        guiGraphics.drawString(font, text, rightX - w, y, color, false);
    }

    public static String formatDimensionShort(@Nullable ResourceLocation dimension) {
        if (dimension == null) {
            return "?";
        }
        if ("minecraft".equals(dimension.getNamespace())) {
            return switch (dimension.getPath()) {
                case "overworld" -> "OW";
                case "the_nether" -> "Nether";
                case "the_end" -> "End";
                default -> dimension.getPath();
            };
        }
        return dimension.getPath();
    }

    public static String formatCompactNumber(double value) {
        double abs = Math.abs(value);
        if (abs >= 1_000_000.0) {
            return String.format(Locale.ROOT, "%.1fM", value / 1_000_000.0);
        }
        if (abs >= 10_000.0) {
            return String.format(Locale.ROOT, "%.1fk", value / 1_000.0);
        }
        if (abs >= 100.0) {
            return String.format(Locale.ROOT, "%.0f", value);
        }
        return String.format(Locale.ROOT, "%.1f", value);
    }

    public static String formatCompactLong(long value) {
        long abs = Math.abs(value);
        if (abs >= 1_000_000_000L) {
            return String.format(Locale.ROOT, "%.2fG", value / 1_000_000_000.0);
        }
        if (abs >= 1_000_000L) {
            return String.format(Locale.ROOT, "%.2fM", value / 1_000_000.0);
        }
        if (abs >= 10_000L) {
            return String.format(Locale.ROOT, "%.1fk", value / 1_000.0);
        }
        return Long.toString(value);
    }

    public static void playClickSound() {
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
    }

    /**
     * 主题自适应扁平像素按钮（随当前 UiTheme 实时重绘）。
     */
    public static class FlatButton extends Button {
        private boolean highlighted;
        private int accentColor = 0; // 0 = 跟随当前主题 ACCENT_CYAN
        private boolean tabStyle;

        protected FlatButton(Button.Builder builder) {
            super(builder);
        }

        public static FlatButton create(int x, int y, int width, int height, Component message, OnPress onPress) {
            return new FlatButton(Button.builder(message, onPress).bounds(x, y, width, height));
        }

        public FlatButton setHighlighted(boolean highlighted) {
            this.highlighted = highlighted;
            return this;
        }

        public FlatButton setAccentColor(int accentColor) {
            this.accentColor = accentColor;
            return this;
        }

        public FlatButton setTabStyle(boolean tabStyle) {
            this.tabStyle = tabStyle;
            return this;
        }

        @Override
        protected void renderWidget(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
            int x = this.getX();
            int y = this.getY();
            int w = this.getWidth();
            int h = this.getHeight();
            boolean hovered = this.isHoveredOrFocused() && this.active;

            int bg;
            int border;
            int textColor;
            if (!this.active) {
                bg = BTN_BG_DISABLED;
                border = BORDER_INNER;
                textColor = TEXT_MUTED;
            } else if (this.highlighted && this.tabStyle) {
                bg = hovered ? BORDER_FOCUS : BTN_BG_INVERTED;
                border = BORDER_FOCUS;
                textColor = TEXT_INVERTED;
            } else if (this.highlighted) {
                bg = hovered ? ROW_SELECTED : BTN_BG_ACTIVE;
                border = BORDER_FOCUS;
                textColor = TEXT_EMPHASIS;
            } else if (hovered) {
                bg = BTN_BG_HOVER;
                border = BORDER_FOCUS;
                textColor = TEXT_PRIMARY;
            } else {
                bg = BTN_BG;
                border = BORDER_OUTER;
                textColor = TEXT_SECONDARY;
            }

            drawPanel(guiGraphics, x, y, w, h, bg, border);
            if (this.highlighted && !this.tabStyle) {
                guiGraphics.fill(x + 1, y + 1, x + 3, y + h - 1, CORNER_ACCENT);
            } else if (!this.highlighted && this.active) {
                guiGraphics.fill(x + 1, y + 1, x + w - 1, y + 2, hovered ? BTN_TOP_HIGHLIGHT_HOVER : BTN_TOP_HIGHLIGHT);
            }

            Font font = Minecraft.getInstance().font;
            String label = truncateToWidth(font, this.getMessage().getString(), Math.max(4, w - 6));
            int textX = x + (w - font.width(label)) / 2;
            int textY = y + (h - font.lineHeight) / 2 + 1;
            guiGraphics.drawString(font, label, textX, textY, textColor, false);
        }
    }
}
