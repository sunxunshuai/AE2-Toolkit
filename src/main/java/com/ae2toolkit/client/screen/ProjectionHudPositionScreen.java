package com.ae2toolkit.client.screen;

import com.ae2toolkit.client.render.MultiblockProjectionManager;
import com.ae2toolkit.config.Ae2ToolkitClientConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

/**
 * 投影信息浮窗自由拖动定位界面：
 * 在半透明游戏画面上直接呈现真实尺寸的投影信息框，支持左键自由拖动至屏幕任意位置并实时保存。
 */
public class ProjectionHudPositionScreen extends Screen {
    private static final int EDGE_MARGIN = 6;

    private final @Nullable Screen parentScreen;

    private int hudX;
    private int hudY;
    private int hudW = 210;
    private int hudH = 49;
    private boolean dragging = false;
    private double dragOffsetX = 0.0;
    private double dragOffsetY = 0.0;

    public ProjectionHudPositionScreen(@Nullable Screen parentScreen) {
        super(Component.translatable("ae2toolkit.settings.hud_editor.title"));
        this.parentScreen = parentScreen;
    }

    @Override
    protected void init() {
        super.init();
        int[] dims = MultiblockProjectionManager.getInstance().measureHudBox(this.font);
        this.hudW = dims[0];
        this.hudH = dims[1];
        loadPosFromConfig();

        int btnH = 18;
        int resetW = 86;
        int doneW = 78;
        int totalW = resetW + doneW + 6;
        int bx = (this.width - totalW) / 2;
        int by = this.height - 28;

        addRenderableWidget(DiagnosticTheme.FlatButton.create(
                bx, by, resetW, btnH,
                Component.translatable("ae2toolkit.settings.hud_reset"),
                btn -> {
                    Ae2ToolkitClientConfig.resetProjectionHudPosition();
                    loadPosFromConfig();
                    DiagnosticTheme.playClickSound();
                }
        ));
        addRenderableWidget(DiagnosticTheme.FlatButton.create(
                bx + resetW + 6, by, doneW, btnH,
                Component.translatable("ae2toolkit.settings.done"),
                btn -> onClose()
        ).setHighlighted(true));
    }

    private void loadPosFromConfig() {
        int maxX = Math.max(EDGE_MARGIN, this.width - this.hudW - EDGE_MARGIN);
        int maxY = Math.max(EDGE_MARGIN, this.height - this.hudH - EDGE_MARGIN);
        int availX = Math.max(0, maxX - EDGE_MARGIN);
        int availY = Math.max(0, maxY - EDGE_MARGIN);
        this.hudX = EDGE_MARGIN + (int) Math.round(availX * Ae2ToolkitClientConfig.getProjectionHudXRatio());
        this.hudY = EDGE_MARGIN + (int) Math.round(availY * Ae2ToolkitClientConfig.getProjectionHudYRatio());
    }

    private void savePosToConfig() {
        int maxX = Math.max(EDGE_MARGIN, this.width - this.hudW - EDGE_MARGIN);
        int maxY = Math.max(EDGE_MARGIN, this.height - this.hudH - EDGE_MARGIN);
        int availX = Math.max(1, maxX - EDGE_MARGIN);
        int availY = Math.max(1, maxY - EDGE_MARGIN);
        double rx = (double) (this.hudX - EDGE_MARGIN) / availX;
        double ry = (double) (this.hudY - EDGE_MARGIN) / availY;
        Ae2ToolkitClientConfig.setProjectionHudPosition(rx, ry);
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        // 轻度半透明遮罩，保留背后游戏视野便于玩家参考实际摆放位置
        g.fill(0, 0, this.width, this.height, 0x55000000);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        // 参考居中虚线（仅在拖动时提示水平/垂直中线）
        if (this.dragging) {
            int cx = this.width / 2;
            int cy = this.height / 2;
            g.fill(cx, 0, cx + 1, this.height, 0x33FFFFFF);
            g.fill(0, cy, this.width, cy + 1, 0x33FFFFFF);
        }

        // 顶部提示条
        String hint = Component.translatable("ae2toolkit.settings.hud_editor.hint").getString();
        int hw = Math.min(this.width - 16, this.font.width(hint) + 16);
        int hx = (this.width - hw) / 2;
        DiagnosticTheme.drawPanel(g, hx, 8, hw, 18, DiagnosticTheme.BG_TOAST, DiagnosticTheme.BORDER_OUTER);
        g.drawString(this.font, DiagnosticTheme.truncateToWidth(this.font, hint, hw - 10),
                hx + 8, 13, DiagnosticTheme.TEXT_PRIMARY, false);

        // 渲染真实尺寸的投影信息浮窗
        int[] dims = MultiblockProjectionManager.getInstance().renderHudBoxAt(g, this.font, this.hudX, this.hudY);
        this.hudW = dims[0];
        this.hudH = dims[1];

        boolean hovered = this.dragging
                || (mouseX >= this.hudX && mouseX <= this.hudX + this.hudW
                && mouseY >= this.hudY && mouseY <= this.hudY + this.hudH);
        int borderCol = hovered ? DiagnosticTheme.CORNER_ACCENT : DiagnosticTheme.BORDER_FOCUS;
        DiagnosticTheme.drawBorder(g, this.hudX - 1, this.hudY - 1, this.hudW + 2, this.hudH + 2, borderCol);

        // 坐标小标牌
        String coord = "X:" + this.hudX + "  Y:" + this.hudY;
        int cw = this.font.width(coord) + 8;
        int cy = (this.hudY + this.hudH + 16 < this.height - 32) ? (this.hudY + this.hudH + 3) : Math.max(28, this.hudY - 15);
        DiagnosticTheme.drawPanel(g, this.hudX, cy, cw, 13, DiagnosticTheme.BG_TOAST, DiagnosticTheme.BORDER_INNER);
        g.drawString(this.font, coord, this.hudX + 4, cy + 3, DiagnosticTheme.ACCENT_CYAN, false);

        super.render(g, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (super.mouseClicked(mouseX, mouseY, button)) {
            return true;
        }
        if (button == 1) {
            Ae2ToolkitClientConfig.resetProjectionHudPosition();
            loadPosFromConfig();
            DiagnosticTheme.playClickSound();
            return true;
        }
        if (button == 0
                && mouseX >= this.hudX - 4 && mouseX <= this.hudX + this.hudW + 4
                && mouseY >= this.hudY - 4 && mouseY <= this.hudY + this.hudH + 4) {
            this.dragging = true;
            this.dragOffsetX = mouseX - this.hudX;
            this.dragOffsetY = mouseY - this.hudY;
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (this.dragging && button == 0) {
            int maxX = Math.max(EDGE_MARGIN, this.width - this.hudW - EDGE_MARGIN);
            int maxY = Math.max(EDGE_MARGIN, this.height - this.hudH - EDGE_MARGIN);
            this.hudX = Math.max(EDGE_MARGIN, Math.min(maxX, (int) Math.round(mouseX - this.dragOffsetX)));
            this.hudY = Math.max(EDGE_MARGIN, Math.min(maxY, (int) Math.round(mouseY - this.dragOffsetY)));
            savePosToConfig();
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button == 0 && this.dragging) {
            this.dragging = false;
            savePosToConfig();
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public void onClose() {
        savePosToConfig();
        Minecraft.getInstance().setScreen(this.parentScreen);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
