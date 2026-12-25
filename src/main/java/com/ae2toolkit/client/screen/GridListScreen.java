package com.ae2toolkit.client.screen;

import com.ae2toolkit.client.Ae2ToolkitClient;
import com.ae2toolkit.core.grid.GridSummary;
import com.ae2toolkit.network.DiagnosticTab;
import com.ae2toolkit.network.RequestKind;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/**
 * 可访问 ME 网络列表界面：
 * - 展示当前玩家有权限查看的所有活跃 ME 网络概要；
 * - 点击任意网络行进入对应的 DiagnosticScreen（体检标签页）。
 */
public class GridListScreen extends Screen {
    private static final int ROW_HEIGHT = 34;
    private static final int SCROLLBAR_WIDTH = 6;

    private int panelX;
    private int panelY;
    private int panelW;
    private int panelH;

    private int headerH;
    private int listX;
    private int listY;
    private int listContentW;
    private int listH;
    private int scrollbarX;

    private double scrollOffset = 0.0;
    private boolean draggingScrollbar = false;
    private double dragStartMouseY = 0.0;
    private double dragStartScroll = 0.0;
    private boolean openingDiagnostic = false;

    public GridListScreen() {
        super(Component.translatable("ae2toolkit.ui.grid_list.title"));
    }

    /**
     * 当客户端收到最新网络列表快照时可由 Ae2ToolkitClient 调用，用于同步滚动边界。
     */
    public void onGridListUpdated() {
        clampScrollOffset(Ae2ToolkitClient.getLatestGridList().size());
    }

    @Override
    protected void init() {
        super.init();
        computeLayout();
        buildWidgets();
        requestGridList();
    }

    private void computeLayout() {
        int marginX = this.width >= 360 ? 16 : 8;
        int marginY = this.height >= 240 ? 16 : 8;
        this.panelW = Math.max(240, Math.min(this.width - marginX, 540));
        this.panelH = Math.max(160, Math.min(this.height - marginY, 320));
        this.panelX = (this.width - this.panelW) / 2;
        this.panelY = (this.height - this.panelH) / 2;

        int pad = 6;
        this.headerH = 26;
        this.listX = this.panelX + pad;
        this.listY = this.panelY + this.headerH + 4;
        this.listH = Math.max(ROW_HEIGHT * 2, (this.panelY + this.panelH - pad) - this.listY);

        int fullListW = this.panelW - pad * 2;
        this.listContentW = fullListW - SCROLLBAR_WIDTH - 2;
        this.scrollbarX = this.listX + this.listContentW + 2;
    }

    private void buildWidgets() {
        int pad = 6;
        int rightEdge = this.panelX + this.panelW - pad;
        int btnY = this.panelY + 5;
        int btnH = 18;
        int btnW = 18;

        int closeX = rightEdge - btnW;
        int refreshX = closeX - btnW - 3;
        int themeW = 66;
        int themeX = refreshX - themeW - 3;

        addRenderableWidget(DiagnosticTheme.FlatButton.create(
                closeX, btnY, btnW, btnH,
                Component.literal("×"),
                btn -> onClose()
        ));

        addRenderableWidget(DiagnosticTheme.FlatButton.create(
                refreshX, btnY, btnW, btnH,
                Component.literal("↻"),
                btn -> requestGridList()
        ));

        addRenderableWidget(DiagnosticTheme.FlatButton.create(
                themeX, btnY, themeW, btnH,
                Component.translatable("ae2toolkit.ui.settings_btn"),
                btn -> {
                    this.openingDiagnostic = true;
                    DiagnosticTheme.playClickSound();
                    Minecraft.getInstance().setScreen(new Ae2ToolkitSettingsScreen(this));
                }
        ));
    }

    private void requestGridList() {
        Ae2ToolkitClient.sendRequest(RequestKind.GRID_LIST, -1, 0, "", "", false);
    }

    @Override
    public void renderBackground(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        this.renderTransparentBackground(guiGraphics);

        DiagnosticTheme.drawPixelWindow(
                guiGraphics,
                this.panelX, this.panelY, this.panelW, this.panelH
        );

        // 顶栏底色
        guiGraphics.fill(
                this.panelX + 2, this.panelY + 2,
                this.panelX + this.panelW - 2, this.panelY + this.headerH,
                DiagnosticTheme.BG_HEADER
        );
        guiGraphics.fill(
                this.panelX + 2, this.panelY + this.headerH,
                this.panelX + this.panelW - 2, this.panelY + this.headerH + 1,
                DiagnosticTheme.BORDER_INNER
        );

        // 列表容器底框
        DiagnosticTheme.drawPanel(
                guiGraphics,
                this.listX - 1, this.listY - 1,
                this.panelW - 10, this.listH + 2,
                DiagnosticTheme.BG_PANEL,
                DiagnosticTheme.BORDER_INNER
        );
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        super.render(guiGraphics, mouseX, mouseY, partialTick);

        List<GridSummary> grids = Ae2ToolkitClient.getLatestGridList();
        clampScrollOffset(grids.size());

        // 顶部标题与数量
        int maxTitleW = Math.max(80, this.panelW - 60);
        String titleText = Component.translatable("ae2toolkit.ui.grid_list.title").getString()
                + " (" + grids.size() + ")";
        String clippedTitle = DiagnosticTheme.truncateToWidth(this.font, titleText, maxTitleW);
        guiGraphics.drawString(
                this.font,
                clippedTitle,
                this.panelX + 8,
                this.panelY + 10,
                DiagnosticTheme.TEXT_PRIMARY,
                false
        );

        List<Component> hoveredTooltip = renderGridRows(guiGraphics, grids, mouseX, mouseY);
        renderScrollbar(guiGraphics, grids.size(), mouseX, mouseY);

        if (hoveredTooltip != null && !hoveredTooltip.isEmpty()) {
            guiGraphics.renderComponentTooltip(this.font, hoveredTooltip, mouseX, mouseY);
        }
    }

    @Nullable
    private List<Component> renderGridRows(
            GuiGraphics guiGraphics,
            List<GridSummary> grids,
            int mouseX,
            int mouseY
    ) {
        if (grids.isEmpty()) {
            Component empty = Component.translatable("ae2toolkit.command.grids.empty");
            String clipped = DiagnosticTheme.truncateToWidth(this.font, empty.getString(), this.listContentW - 12);
            int w = this.font.width(clipped);
            int x = this.listX + (this.listContentW - w) / 2;
            int y = this.listY + (this.listH - this.font.lineHeight) / 2;
            guiGraphics.drawString(this.font, clipped, x, y, DiagnosticTheme.TEXT_MUTED, false);
            return null;
        }

        int bodyLeft = this.listX;
        int bodyRight = this.listX + this.listContentW;
        int bodyTop = this.listY;
        int bodyBottom = this.listY + this.listH;

        boolean mouseInBody = mouseX >= bodyLeft && mouseX < bodyRight && mouseY >= bodyTop && mouseY < bodyBottom;
        GridSummary hoveredGrid = null;

        guiGraphics.enableScissor(bodyLeft, bodyTop, bodyRight, bodyBottom);
        try {
            int firstRow = Math.max(0, (int) Math.floor(this.scrollOffset / ROW_HEIGHT));
            int lastRow = Math.min(grids.size() - 1, (int) Math.ceil((this.scrollOffset + this.listH) / ROW_HEIGHT));

            for (int idx = firstRow; idx <= lastRow; idx++) {
                GridSummary summary = grids.get(idx);
                int rowY = bodyTop + idx * ROW_HEIGHT - (int) Math.round(this.scrollOffset);
                if (rowY + ROW_HEIGHT <= bodyTop || rowY >= bodyBottom) {
                    continue;
                }

                boolean hovered = mouseInBody && mouseY >= rowY && mouseY < rowY + ROW_HEIGHT;
                if (hovered) {
                    hoveredGrid = summary;
                }

                int rowBg = hovered
                        ? DiagnosticTheme.ROW_HOVER
                        : (idx % 2 == 0 ? DiagnosticTheme.ROW_EVEN : DiagnosticTheme.ROW_ODD);
                guiGraphics.fill(bodyLeft, rowY, bodyRight, rowY + ROW_HEIGHT - 1, rowBg);
                guiGraphics.fill(bodyLeft, rowY + ROW_HEIGHT - 1, bodyRight, rowY + ROW_HEIGHT, DiagnosticTheme.BORDER_INNER);

                int accentColor = summary.hasController() ? DiagnosticTheme.ACCENT_CYAN : DiagnosticTheme.ACCENT_FLUIX;
                guiGraphics.fill(bodyLeft, rowY, bodyLeft + 2, rowY + ROW_HEIGHT - 1, accentColor);

                renderGridRowContent(guiGraphics, summary, bodyLeft + 6, rowY, this.listContentW - 10);
            }
        } finally {
            guiGraphics.disableScissor();
        }

        if (hoveredGrid != null) {
            return buildGridTooltip(hoveredGrid);
        }
        return null;
    }

    private void renderGridRowContent(
            GuiGraphics guiGraphics,
            GridSummary summary,
            int x,
            int rowY,
            int width
    ) {
        int line1Y = rowY + 5;
        int line2Y = rowY + 19;
        int rightX = x + width;

        // 第 1 行左侧：#ID + [Controller]/[AdHoc] 徽章 + active/total 节点
        String idStr = "#" + summary.gridId();
        guiGraphics.drawString(this.font, idStr, x, line1Y, DiagnosticTheme.ACCENT_CYAN, false);
        int cursor = x + this.font.width(idStr) + 5;

        String badgeText = Component.translatable(
                summary.hasController() ? "ae2toolkit.ui.grid.controller" : "ae2toolkit.ui.grid.adhoc"
        ).getString();
        int badgeW = DiagnosticTheme.drawBadge(
                guiGraphics,
                this.font,
                badgeText,
                cursor,
                line1Y - 1,
                summary.hasController() ? DiagnosticTheme.ACCENT_CYAN_DIM : DiagnosticTheme.ACCENT_FLUIX_DIM,
                summary.hasController() ? DiagnosticTheme.ACCENT_CYAN : DiagnosticTheme.ACCENT_FLUIX
        );
        cursor += badgeW + 6;

        // 第 1 行右侧：空闲功耗 AE/t
        String powerStr = String.format(Locale.ROOT, "%.1f AE/t", summary.totalIdlePower());
        int powerW = this.font.width(powerStr);
        DiagnosticTheme.drawRightAligned(guiGraphics, this.font, powerStr, rightX, line1Y, DiagnosticTheme.ACCENT_CYAN);

        // 第 1 行中间：节点数 active/total
        int nodesMaxW = Math.max(0, (rightX - powerW - 6) - cursor);
        if (nodesMaxW > 20) {
            String nodesStr = Component.translatable(
                    "ae2toolkit.ui.grid.nodes",
                    summary.activeNodeCount(),
                    summary.nodeCount()
            ).getString();
            String clippedNodes = DiagnosticTheme.truncateToWidth(this.font, nodesStr, nodesMaxW);
            guiGraphics.drawString(this.font, clippedNodes, cursor, line1Y, DiagnosticTheme.TEXT_PRIMARY, false);
        }

        // 第 2 行：主维度 + 锚点坐标 | 所有者
        String locPart = formatAnchor(summary);
        String owners = summary.ownerNames().isEmpty() ? "—" : String.join(", ", summary.ownerNames());
        String line2 = Component.translatable("ae2toolkit.ui.grid.meta", locPart, owners).getString();
        String clippedLine2 = DiagnosticTheme.truncateToWidth(this.font, line2, width);
        guiGraphics.drawString(this.font, clippedLine2, x, line2Y, DiagnosticTheme.TEXT_SECONDARY, false);
    }

    private List<Component> buildGridTooltip(GridSummary summary) {
        List<Component> lines = new ArrayList<>();
        lines.add(Component.translatable("ae2toolkit.ui.grid.tooltip.header", summary.gridId())
                .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD));
        lines.add(Component.translatable(
                "ae2toolkit.ui.grid.nodes",
                summary.activeNodeCount(),
                summary.nodeCount()
        ).withStyle(ChatFormatting.WHITE));
        lines.add(Component.translatable("ae2toolkit.ui.grid.tooltip.anchor", formatAnchor(summary))
                .withStyle(ChatFormatting.GRAY));

        if (!summary.dimensions().isEmpty()) {
            List<String> dimNames = new ArrayList<>();
            for (ResourceLocation dim : summary.dimensions()) {
                dimNames.add(dim.toString());
            }
            lines.add(Component.translatable("ae2toolkit.ui.grid.tooltip.dims", String.join(", ", dimNames))
                    .withStyle(ChatFormatting.GRAY));
        }
        String owners = summary.ownerNames().isEmpty() ? "—" : String.join(", ", summary.ownerNames());
        lines.add(Component.translatable("ae2toolkit.ui.grid.tooltip.owners", owners).withStyle(ChatFormatting.GRAY));
        lines.add(Component.translatable("ae2toolkit.ui.grid.tooltip.click_open")
                .withStyle(ChatFormatting.DARK_GRAY, ChatFormatting.ITALIC));
        return lines;
    }

    private void renderScrollbar(GuiGraphics guiGraphics, int rowCount, int mouseX, int mouseY) {
        int trackTop = this.listY;
        int trackH = this.listH;
        guiGraphics.fill(this.scrollbarX, trackTop, this.scrollbarX + SCROLLBAR_WIDTH, trackTop + trackH, DiagnosticTheme.SCROLL_TRACK);

        double maxScroll = getMaxScroll(rowCount);
        if (maxScroll <= 0.0) {
            return;
        }
        int totalContentH = rowCount * ROW_HEIGHT;
        int thumbH = Math.max(16, (int) Math.round((double) trackH * trackH / totalContentH));
        int thumbRange = Math.max(1, trackH - thumbH);
        int thumbY = trackTop + (int) Math.round((this.scrollOffset / maxScroll) * thumbRange);

        boolean hovered = this.draggingScrollbar
                || (mouseX >= this.scrollbarX && mouseX <= this.scrollbarX + SCROLLBAR_WIDTH
                && mouseY >= thumbY && mouseY <= thumbY + thumbH);
        guiGraphics.fill(
                this.scrollbarX, thumbY,
                this.scrollbarX + SCROLLBAR_WIDTH, thumbY + thumbH,
                hovered ? DiagnosticTheme.SCROLL_THUMB_HOVER : DiagnosticTheme.SCROLL_THUMB
        );
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (super.mouseClicked(mouseX, mouseY, button)) {
            return true;
        }
        if (button != 0) {
            return false;
        }

        List<GridSummary> grids = Ae2ToolkitClient.getLatestGridList();
        double maxScroll = getMaxScroll(grids.size());

        // 1. 滚动条点击与拖拽
        if (maxScroll > 0.0
                && mouseX >= this.scrollbarX - 1 && mouseX <= this.scrollbarX + SCROLLBAR_WIDTH + 1
                && mouseY >= this.listY && mouseY < this.listY + this.listH) {
            int trackH = this.listH;
            int totalContentH = grids.size() * ROW_HEIGHT;
            int thumbH = Math.max(16, (int) Math.round((double) trackH * trackH / totalContentH));
            int thumbRange = Math.max(1, trackH - thumbH);
            int thumbY = this.listY + (int) Math.round((this.scrollOffset / maxScroll) * thumbRange);

            if (mouseY < thumbY || mouseY > thumbY + thumbH) {
                double targetRatio = (mouseY - this.listY - thumbH / 2.0) / thumbRange;
                this.scrollOffset = Math.max(0.0, Math.min(maxScroll, targetRatio * maxScroll));
            }
            this.draggingScrollbar = true;
            this.dragStartMouseY = mouseY;
            this.dragStartScroll = this.scrollOffset;
            return true;
        }

        // 2. 点击网络行 -> 打开 DiagnosticScreen
        if (mouseX >= this.listX && mouseX < this.listX + this.listContentW
                && mouseY >= this.listY && mouseY < this.listY + this.listH
                && !grids.isEmpty()) {
            int idx = (int) Math.floor((mouseY - this.listY + this.scrollOffset) / ROW_HEIGHT);
            if (idx >= 0 && idx < grids.size()) {
                GridSummary summary = grids.get(idx);
                DiagnosticTheme.playClickSound();
                this.openingDiagnostic = true;
                Minecraft.getInstance().setScreen(new DiagnosticScreen(summary.gridId(), DiagnosticTab.HEALTH));
                return true;
            }
        }

        return false;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (this.draggingScrollbar && button == 0) {
            List<GridSummary> grids = Ae2ToolkitClient.getLatestGridList();
            double maxScroll = getMaxScroll(grids.size());
            if (maxScroll > 0.0) {
                int trackH = this.listH;
                int totalContentH = grids.size() * ROW_HEIGHT;
                int thumbH = Math.max(16, (int) Math.round((double) trackH * trackH / totalContentH));
                int thumbRange = Math.max(1, trackH - thumbH);
                double deltaScroll = ((mouseY - this.dragStartMouseY) / thumbRange) * maxScroll;
                this.scrollOffset = Math.max(0.0, Math.min(maxScroll, this.dragStartScroll + deltaScroll));
            }
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button == 0 && this.draggingScrollbar) {
            this.draggingScrollbar = false;
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (mouseX >= this.listX && mouseX <= this.scrollbarX + SCROLLBAR_WIDTH
                && mouseY >= this.listY && mouseY <= this.listY + this.listH) {
            double maxScroll = getMaxScroll(Ae2ToolkitClient.getLatestGridList().size());
            if (maxScroll > 0.0) {
                this.scrollOffset = Math.max(0.0, Math.min(maxScroll, this.scrollOffset - scrollY * ROW_HEIGHT));
                return true;
            }
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public void removed() {
        super.removed();
        // 若从 DiagnosticScreen 切到网络列表后直接关闭（未选择新网络），主动退订避免服务端订阅泄漏
        if (!this.openingDiagnostic) {
            Ae2ToolkitClient.sendRequest(RequestKind.UNSUBSCRIBE, -1, 0, "", "", false);
        }
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (DiagnosticTheme.isInventoryCloseKey(keyCode, scanCode)) {
            this.onClose();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private double getMaxScroll(int rowCount) {
        return Math.max(0.0, (double) rowCount * ROW_HEIGHT - this.listH);
    }

    private void clampScrollOffset(int rowCount) {
        double maxScroll = getMaxScroll(rowCount);
        if (this.scrollOffset < 0.0) {
            this.scrollOffset = 0.0;
        } else if (this.scrollOffset > maxScroll) {
            this.scrollOffset = maxScroll;
        }
    }

    private static String formatAnchor(GridSummary summary) {
        String dim = DiagnosticTheme.formatDimensionShort(summary.primaryDimension());
        if (summary.anchorPos() == null) {
            return dim;
        }
        return dim + " (" + summary.anchorPos().getX() + ", "
                + summary.anchorPos().getY() + ", "
                + summary.anchorPos().getZ() + ")";
    }
}
