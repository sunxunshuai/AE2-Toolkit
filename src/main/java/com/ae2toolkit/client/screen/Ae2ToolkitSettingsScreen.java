package com.ae2toolkit.client.screen;

import com.ae2toolkit.client.render.MultiblockProjectionManager;
import com.ae2toolkit.config.Ae2ToolkitClientConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

/**
 * AE2 Toolkit 统一客户端设置界面：
 * - 6 套 UI 风格可视化色块一键切换（实时热更新）；
 * - 世界投影设置（透明度拖动条、搭建完成后自动关闭投影开关、投影信息浮窗开关与自由拖动定位、外框与阻挡红框开关）；
 * - 3D 预览偏好（默认自动旋转开关、悬浮方块信息卡片开关）与一键恢复默认。
 */
public class Ae2ToolkitSettingsScreen extends Screen {
    private static final int[] THEME_SWATCH_BG = {
            0xFF101010, // OBSIDIAN_MONO
            0xFFF8FAFC, // FROST_LIGHT
            0xFF11182C, // FLUIX_DEEP
            0xFF0B1C15, // EMERALD_CRT
            0xFF1C1710, // AMBER_FORGE
            0xFF1D0E12  // CRIMSON_CORE
    };
    private static final int[] THEME_SWATCH_ACCENT = {
            0xFFFFFFFF, // OBSIDIAN_MONO
            0xFF1D4ED8, // FROST_LIGHT
            0xFF38BDF8, // FLUIX_DEEP
            0xFF34D399, // EMERALD_CRT
            0xFFFBBF24, // AMBER_FORGE
            0xFFFB7185  // CRIMSON_CORE
    };

    private final @Nullable Screen parentScreen;

    private int panelX, panelY, panelW, panelH;
    private int themeSectionY;
    private int projSectionY;
    private int opacityRowY, opacityTrackX, opacityTrackW;
    private int autoClearRowY;
    private int hudRowY;
    private int outlineRowY;
    private int previewSectionY;
    private int autoSpinRowY;
    private int hoverTipRowY;

    private boolean draggingOpacity = false;

    private final DiagnosticTheme.FlatButton[] themeButtons = new DiagnosticTheme.FlatButton[DiagnosticTheme.UiTheme.values().length];
    private @Nullable DiagnosticTheme.FlatButton autoClearBtn;
    private @Nullable DiagnosticTheme.FlatButton showHudBtn;
    private @Nullable DiagnosticTheme.FlatButton editHudPosBtn;
    private @Nullable DiagnosticTheme.FlatButton resetHudPosBtn;
    private @Nullable DiagnosticTheme.FlatButton showOutlinesBtn;
    private @Nullable DiagnosticTheme.FlatButton autoSpinBtn;
    private @Nullable DiagnosticTheme.FlatButton hoverTipBtn;

    public Ae2ToolkitSettingsScreen(@Nullable Screen parentScreen) {
        super(Component.translatable("ae2toolkit.settings.title"));
        this.parentScreen = parentScreen;
    }

    @Override
    protected void init() {
        super.init();
        int marginX = this.width >= 380 ? 20 : 8;
        int marginY = this.height >= 260 ? 14 : 6;
        this.panelW = Math.max(280, Math.min(this.width - marginX, 420));
        this.panelH = Math.max(230, Math.min(this.height - marginY, 294));
        this.panelX = (this.width - this.panelW) / 2;
        this.panelY = (this.height - this.panelH) / 2;

        int pad = 10;
        int innerX = this.panelX + pad;
        int innerW = this.panelW - pad * 2;
        int rightEdge = innerX + innerW;

        // 顶栏关闭按钮
        addRenderableWidget(DiagnosticTheme.FlatButton.create(
                this.panelX + this.panelW - 24, this.panelY + 5, 18, 18,
                Component.literal("×"),
                btn -> onClose()
        ));

        // 1. UI 风格区（3×2 网格）
        this.themeSectionY = this.panelY + 30;
        int themeTop = this.themeSectionY + 13;
        int colGap = 4;
        int rowGap = 3;
        int btnW = (innerW - colGap * 2) / 3;
        int btnH = 18;
        DiagnosticTheme.UiTheme[] themes = DiagnosticTheme.UiTheme.values();
        for (int i = 0; i < themes.length; i++) {
            final DiagnosticTheme.UiTheme t = themes[i];
            int col = i % 3;
            int row = i / 3;
            int bx = innerX + col * (btnW + colGap);
            int by = themeTop + row * (btnH + rowGap);
            DiagnosticTheme.FlatButton tb = DiagnosticTheme.FlatButton.create(
                    bx, by, btnW, btnH,
                    Component.literal("   ").append(t.displayName()),
                    btn -> {
                        DiagnosticTheme.applyTheme(t);
                        Ae2ToolkitClientConfig.setUiTheme(t.id());
                        refreshControlStates();
                        DiagnosticTheme.playClickSound();
                    }
            ).setHighlighted(DiagnosticTheme.getCurrentTheme() == t);
            this.themeButtons[i] = tb;
            addRenderableWidget(tb);
        }

        // 2. 世界投影设置区
        this.projSectionY = themeTop + btnH * 2 + rowGap + 10;
        this.opacityRowY = this.projSectionY + 14;
        this.autoClearRowY = this.opacityRowY + 20;
        this.hudRowY = this.autoClearRowY + 26;
        this.outlineRowY = this.hudRowY + 22;

        int toggleW = 54;
        this.autoClearBtn = DiagnosticTheme.FlatButton.create(
                rightEdge - toggleW, this.autoClearRowY, toggleW, 16,
                toggleLabel(Ae2ToolkitClientConfig.isAutoClearProjectionOnBuild()),
                btn -> {
                    Ae2ToolkitClientConfig.setAutoClearProjectionOnBuild(!Ae2ToolkitClientConfig.isAutoClearProjectionOnBuild());
                    refreshControlStates();
                    DiagnosticTheme.playClickSound();
                }
        );
        addRenderableWidget(this.autoClearBtn);

        int resetW = 46;
        int dragW = 72;
        int hudToggleW = 44;
        int resetX = rightEdge - resetW;
        int dragX = resetX - dragW - 3;
        int hudToggleX = dragX - hudToggleW - 3;

        this.showHudBtn = DiagnosticTheme.FlatButton.create(
                hudToggleX, this.hudRowY, hudToggleW, 16,
                toggleLabel(Ae2ToolkitClientConfig.isShowProjectionHud()),
                btn -> {
                    Ae2ToolkitClientConfig.setShowProjectionHud(!Ae2ToolkitClientConfig.isShowProjectionHud());
                    refreshControlStates();
                    DiagnosticTheme.playClickSound();
                }
        );
        addRenderableWidget(this.showHudBtn);

        this.editHudPosBtn = DiagnosticTheme.FlatButton.create(
                dragX, this.hudRowY, dragW, 16,
                Component.translatable("ae2toolkit.settings.hud_drag_btn"),
                btn -> {
                    DiagnosticTheme.playClickSound();
                    Minecraft.getInstance().setScreen(new ProjectionHudPositionScreen(this));
                }
        );
        addRenderableWidget(this.editHudPosBtn);

        this.resetHudPosBtn = DiagnosticTheme.FlatButton.create(
                resetX, this.hudRowY, resetW, 16,
                Component.translatable("ae2toolkit.settings.hud_reset_short"),
                btn -> {
                    Ae2ToolkitClientConfig.resetProjectionHudPosition();
                    DiagnosticTheme.playClickSound();
                }
        );
        addRenderableWidget(this.resetHudPosBtn);

        this.showOutlinesBtn = DiagnosticTheme.FlatButton.create(
                rightEdge - toggleW, this.outlineRowY, toggleW, 16,
                toggleLabel(Ae2ToolkitClientConfig.isShowProjectionOutlines()),
                btn -> {
                    Ae2ToolkitClientConfig.setShowProjectionOutlines(!Ae2ToolkitClientConfig.isShowProjectionOutlines());
                    refreshControlStates();
                    DiagnosticTheme.playClickSound();
                }
        );
        addRenderableWidget(this.showOutlinesBtn);

        // 3. 3D 预览偏好区
        this.previewSectionY = this.outlineRowY + 23;
        this.autoSpinRowY = this.previewSectionY + 13;
        this.hoverTipRowY = this.autoSpinRowY + 20;

        this.autoSpinBtn = DiagnosticTheme.FlatButton.create(
                rightEdge - toggleW, this.autoSpinRowY, toggleW, 16,
                toggleLabel(Ae2ToolkitClientConfig.isPreviewAutoSpin()),
                btn -> {
                    Ae2ToolkitClientConfig.setPreviewAutoSpin(!Ae2ToolkitClientConfig.isPreviewAutoSpin());
                    refreshControlStates();
                    DiagnosticTheme.playClickSound();
                }
        );
        addRenderableWidget(this.autoSpinBtn);

        this.hoverTipBtn = DiagnosticTheme.FlatButton.create(
                rightEdge - toggleW, this.hoverTipRowY, toggleW, 16,
                toggleLabel(Ae2ToolkitClientConfig.isPreviewHoverTooltip()),
                btn -> {
                    Ae2ToolkitClientConfig.setPreviewHoverTooltip(!Ae2ToolkitClientConfig.isPreviewHoverTooltip());
                    refreshControlStates();
                    DiagnosticTheme.playClickSound();
                }
        );
        addRenderableWidget(this.hoverTipBtn);

        // 底部操作按钮：恢复全部默认 + 完成返回
        int footY = this.panelY + this.panelH - 24;
        int resetAllW = 92;
        int doneW = 86;
        addRenderableWidget(DiagnosticTheme.FlatButton.create(
                innerX, footY, resetAllW, 18,
                Component.translatable("ae2toolkit.settings.reset_all"),
                btn -> {
                    Ae2ToolkitClientConfig.resetAllToDefaults();
                    DiagnosticTheme.applyThemeById(Ae2ToolkitClientConfig.getUiTheme());
                    MultiblockProjectionManager.getInstance().reloadOpacityFromConfig();
                    refreshControlStates();
                    DiagnosticTheme.playClickSound();
                }
        ));
        addRenderableWidget(DiagnosticTheme.FlatButton.create(
                rightEdge - doneW, footY, doneW, 18,
                Component.translatable("ae2toolkit.settings.done"),
                btn -> onClose()
        ).setHighlighted(true));

        refreshControlStates();
    }

    private Component toggleLabel(boolean on) {
        return Component.translatable(on ? "ae2toolkit.settings.on" : "ae2toolkit.settings.off");
    }

    private void refreshControlStates() {
        DiagnosticTheme.UiTheme cur = DiagnosticTheme.getCurrentTheme();
        DiagnosticTheme.UiTheme[] all = DiagnosticTheme.UiTheme.values();
        for (int i = 0; i < all.length; i++) {
            if (this.themeButtons[i] != null) {
                this.themeButtons[i].setHighlighted(all[i] == cur);
            }
        }
        if (this.autoClearBtn != null) {
            boolean on = Ae2ToolkitClientConfig.isAutoClearProjectionOnBuild();
            this.autoClearBtn.setMessage(toggleLabel(on));
            this.autoClearBtn.setHighlighted(on);
        }
        if (this.showHudBtn != null) {
            boolean on = Ae2ToolkitClientConfig.isShowProjectionHud();
            this.showHudBtn.setMessage(toggleLabel(on));
            this.showHudBtn.setHighlighted(on);
            if (this.editHudPosBtn != null) this.editHudPosBtn.active = on;
            if (this.resetHudPosBtn != null) this.resetHudPosBtn.active = on;
        }
        if (this.showOutlinesBtn != null) {
            boolean on = Ae2ToolkitClientConfig.isShowProjectionOutlines();
            this.showOutlinesBtn.setMessage(toggleLabel(on));
            this.showOutlinesBtn.setHighlighted(on);
        }
        if (this.autoSpinBtn != null) {
            boolean on = Ae2ToolkitClientConfig.isPreviewAutoSpin();
            this.autoSpinBtn.setMessage(toggleLabel(on));
            this.autoSpinBtn.setHighlighted(on);
        }
        if (this.hoverTipBtn != null) {
            boolean on = Ae2ToolkitClientConfig.isPreviewHoverTooltip();
            this.hoverTipBtn.setMessage(toggleLabel(on));
            this.hoverTipBtn.setHighlighted(on);
        }
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        this.renderTransparentBackground(g);
        DiagnosticTheme.drawPixelWindow(g, this.panelX, this.panelY, this.panelW, this.panelH);
        g.fill(this.panelX + 2, this.panelY + 2, this.panelX + this.panelW - 2, this.panelY + 25, DiagnosticTheme.BG_HEADER);
        g.fill(this.panelX + 2, this.panelY + 25, this.panelX + this.panelW - 2, this.panelY + 26, DiagnosticTheme.BORDER_INNER);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);

        int pad = 10;
        int innerX = this.panelX + pad;
        int innerW = this.panelW - pad * 2;

        // 标题
        g.drawString(this.font, Component.translatable("ae2toolkit.settings.title"),
                innerX, this.panelY + 10, DiagnosticTheme.TEXT_EMPHASIS, false);

        // 1. UI 风格标题 + 色块指示器
        drawSectionHeader(g, innerX, this.themeSectionY, innerW,
                Component.translatable("ae2toolkit.settings.section.theme").getString());
        for (int i = 0; i < this.themeButtons.length; i++) {
            DiagnosticTheme.FlatButton b = this.themeButtons[i];
            if (b != null) {
                int sx = b.getX() + 5;
                int sy = b.getY() + 4;
                g.fill(sx, sy, sx + 10, sy + 10, THEME_SWATCH_BG[i]);
                g.fill(sx + 5, sy, sx + 10, sy + 10, THEME_SWATCH_ACCENT[i]);
                DiagnosticTheme.drawBorder(g, sx, sy, 10, 10, DiagnosticTheme.BORDER_OUTER);
            }
        }

        // 2. 世界投影设置标题 + 透明度拖动条 + 各开关说明
        drawSectionHeader(g, innerX, this.projSectionY, innerW,
                Component.translatable("ae2toolkit.settings.section.projection").getString());
        renderOpacitySliderRow(g, innerX, this.opacityRowY, innerW, mouseX, mouseY);

        g.drawString(this.font, Component.translatable("ae2toolkit.settings.auto_clear_proj"),
                innerX, this.autoClearRowY + 2, DiagnosticTheme.TEXT_PRIMARY, false);
        g.drawString(this.font, DiagnosticTheme.truncateToWidth(this.font,
                Component.translatable("ae2toolkit.settings.auto_clear_proj_desc").getString(), innerW - 60),
                innerX, this.autoClearRowY + 12, DiagnosticTheme.TEXT_MUTED, false);

        g.drawString(this.font, Component.translatable("ae2toolkit.settings.proj_hud"),
                innerX, this.hudRowY + 4, DiagnosticTheme.TEXT_PRIMARY, false);

        g.drawString(this.font, Component.translatable("ae2toolkit.settings.proj_outlines"),
                innerX, this.outlineRowY + 4, DiagnosticTheme.TEXT_PRIMARY, false);

        // 3. 3D 预览偏好
        drawSectionHeader(g, innerX, this.previewSectionY, innerW,
                Component.translatable("ae2toolkit.settings.section.preview").getString());
        g.drawString(this.font, Component.translatable("ae2toolkit.settings.preview_auto_spin"),
                innerX, this.autoSpinRowY + 4, DiagnosticTheme.TEXT_PRIMARY, false);
        g.drawString(this.font, Component.translatable("ae2toolkit.settings.preview_hover_tip"),
                innerX, this.hoverTipRowY + 4, DiagnosticTheme.TEXT_PRIMARY, false);
    }

    private void drawSectionHeader(GuiGraphics g, int x, int y, int w, String text) {
        g.drawString(this.font, text, x, y, DiagnosticTheme.ACCENT_CYAN, false);
        int tw = this.font.width(text);
        if (tw + 8 < w) {
            g.fill(x + tw + 6, y + 4, x + w, y + 5, DiagnosticTheme.BORDER_INNER);
        }
    }

    private void renderOpacitySliderRow(GuiGraphics g, int x, int y, int w, int mouseX, int mouseY) {
        int pct = MultiblockProjectionManager.getInstance().getProjectionOpacityPercent();
        String label = Component.translatable("ae2toolkit.builder.ui.proj_opacity").getString();
        String val = pct + "%";
        g.drawString(this.font, label, x, y + 4, DiagnosticTheme.TEXT_PRIMARY, false);
        DiagnosticTheme.drawRightAligned(g, this.font, val, x + w, y + 4, DiagnosticTheme.TEXT_EMPHASIS);

        int labelW = Math.max(66, this.font.width(label) + 10);
        int valW = this.font.width("100%") + 8;
        this.opacityTrackX = x + labelW;
        this.opacityTrackW = Math.max(60, w - labelW - valW);

        int trackY = y + 6;
        int trackH = 4;
        g.fill(this.opacityTrackX, trackY, this.opacityTrackX + this.opacityTrackW, trackY + trackH, DiagnosticTheme.SCROLL_TRACK);
        DiagnosticTheme.drawBorder(g, this.opacityTrackX, trackY, this.opacityTrackW, trackH, DiagnosticTheme.BORDER_OUTER);

        float ratio = (pct - 10.0F) / 90.0F;
        int fillW = Math.round(this.opacityTrackW * ratio);
        if (fillW > 0) {
            g.fill(this.opacityTrackX + 1, trackY + 1,
                    Math.min(this.opacityTrackX + this.opacityTrackW - 1, this.opacityTrackX + fillW),
                    trackY + trackH - 1, DiagnosticTheme.PROGRESS_FILL);
        }

        int knobX = this.opacityTrackX + Math.round((this.opacityTrackW - 6) * ratio);
        boolean hovered = this.draggingOpacity
                || (mouseX >= this.opacityTrackX - 4 && mouseX <= this.opacityTrackX + this.opacityTrackW + 4
                && mouseY >= y && mouseY <= y + 16);
        DiagnosticTheme.drawPanel(g, knobX, y + 2, 6, 12,
                hovered ? DiagnosticTheme.BTN_BG_INVERTED : DiagnosticTheme.SCROLL_THUMB_HOVER,
                DiagnosticTheme.BORDER_FOCUS);
    }

    private void updateOpacityFromMouse(double mouseX) {
        if (this.opacityTrackW <= 0) return;
        double t = Math.max(0.0, Math.min(1.0, (mouseX - this.opacityTrackX) / (double) this.opacityTrackW));
        int pct = 10 + (int) Math.round(t * 90.0);
        MultiblockProjectionManager.getInstance().setProjectionOpacityPercent(pct);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0
                && mouseX >= this.opacityTrackX - 4 && mouseX <= this.opacityTrackX + this.opacityTrackW + 4
                && mouseY >= this.opacityRowY && mouseY <= this.opacityRowY + 16) {
            this.draggingOpacity = true;
            updateOpacityFromMouse(mouseX);
            DiagnosticTheme.playClickSound();
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (this.draggingOpacity && button == 0) {
            updateOpacityFromMouse(mouseX);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button == 0 && this.draggingOpacity) {
            this.draggingOpacity = false;
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (mouseX >= this.opacityTrackX - 4 && mouseX <= this.opacityTrackX + this.opacityTrackW + 4
                && mouseY >= this.opacityRowY && mouseY <= this.opacityRowY + 16) {
            int cur = MultiblockProjectionManager.getInstance().getProjectionOpacityPercent();
            MultiblockProjectionManager.getInstance().setProjectionOpacityPercent(cur + (scrollY > 0 ? 5 : -5));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (DiagnosticTheme.isInventoryCloseKey(keyCode, scanCode)) {
            onClose();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().setScreen(this.parentScreen);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
