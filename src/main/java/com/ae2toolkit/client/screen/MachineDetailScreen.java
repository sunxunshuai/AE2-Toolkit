package com.ae2toolkit.client.screen;

import com.ae2toolkit.client.render.WorldHighlighter;
import com.ae2toolkit.module.health.LagLevel;
import com.ae2toolkit.network.DiagnosticTab;
import com.ae2toolkit.network.MachineDetailPayload;
import com.ae2toolkit.network.RequestMachineDetailPayload;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

/**
 * 单台机器 / 多方块实时诊断详情界面：
 * - 「总览」页：卡顿评级、AE2 属性、多方块状态、能量/物品/流体能力；
 * - 「组成 & NBT」页：默认折叠显示多方块方块组成（如 AE2 CPU 各类合成存储与并行汇总）与全部成员完整 NBT 数据，
 *   点击任意分组标题即可平滑展开/折叠查看明细；
 * - 黑白像素极简配色 + 支持 E 键关闭 + 1 秒实时自动刷新。
 */
public class MachineDetailScreen extends Screen {
    private static final int REFRESH_INTERVAL_TICKS = 20;
    private static final int SECTION_HEADER_H = 18;
    private static final int NBT_LINE_H = 11;

    private record RenderRow(boolean isHeader, int sectionIndex, String title, String summary, String text) {
    }

    private MachineDetailPayload data;
    private ItemStack iconStack = ItemStack.EMPTY;
    private int refreshTicks = 0;

    private boolean showNbtTab = false;
    private final Set<String> expandedSections = new HashSet<>();
    private double nbtScroll = 0.0;
    private List<RenderRow> cachedNbtRows = List.of();

    private int panelX;
    private int panelY;
    private int panelW;
    private int panelH;
    private int nbtBoxX, nbtBoxY, nbtBoxW, nbtBoxH;

    private @Nullable DiagnosticTheme.FlatButton overviewTabBtn;
    private @Nullable DiagnosticTheme.FlatButton nbtTabBtn;
    private @Nullable DiagnosticTheme.FlatButton toggleAllBtn;
    private @Nullable DiagnosticTheme.FlatButton clearGuideBtn;

    public MachineDetailScreen(MachineDetailPayload initialData) {
        super(Component.translatable("ae2toolkit.ui.machine_detail.title"));
        this.data = initialData;
        this.iconStack = resolveIcon(initialData);
        rebuildNbtRows();
    }

    public boolean matchesTarget(MachineDetailPayload incoming) {
        return this.data.dimension().equals(incoming.dimension())
                && this.data.pos().equals(incoming.pos());
    }

    public void updateData(MachineDetailPayload incoming) {
        this.data = incoming;
        this.iconStack = resolveIcon(incoming);
        rebuildNbtRows();
        if (this.nbtTabBtn != null) {
            this.nbtTabBtn.setMessage(Component.translatable(
                    "ae2toolkit.ui.machine_detail.tab_nbt",
                    this.data.nbtSections().size()
            ));
        }
    }

    private void rebuildNbtRows() {
        List<RenderRow> rows = new ArrayList<>();
        List<MachineDetailPayload.DetailSection> secs = this.data.nbtSections();
        for (int i = 0; i < secs.size(); i++) {
            MachineDetailPayload.DetailSection sec = secs.get(i);
            rows.add(new RenderRow(true, i, sec.title(), sec.summary(), ""));
            if (this.expandedSections.contains(sec.title())) {
                for (String line : sec.lines()) {
                    rows.add(new RenderRow(false, i, sec.title(), "", line));
                }
            }
        }
        this.cachedNbtRows = rows;
    }

    @Override
    protected void init() {
        super.init();
        int marginX = this.width >= 360 ? 24 : 8;
        int marginY = this.height >= 240 ? 20 : 8;
        this.panelW = Math.max(280, Math.min(this.width - marginX, 500));
        this.panelH = Math.max(200, Math.min(this.height - marginY, 330));
        this.panelX = (this.width - this.panelW) / 2;
        this.panelY = (this.height - this.panelH) / 2;

        int pad = 8;
        int rightEdge = this.panelX + this.panelW - pad;
        int topBtnY = this.panelY + 6;
        int topBtnH = 18;

        int closeX = rightEdge - 18;
        int refreshX = closeX - 21;
        int themeW = 64;
        int themeX = refreshX - themeW - 3;
        addRenderableWidget(DiagnosticTheme.FlatButton.create(
                closeX, topBtnY, 18, topBtnH,
                Component.literal("×"),
                btn -> onClose()
        ));
        addRenderableWidget(DiagnosticTheme.FlatButton.create(
                refreshX, topBtnY, 18, topBtnH,
                Component.literal("↻"),
                btn -> requestRefresh()
        ));
        addRenderableWidget(DiagnosticTheme.FlatButton.create(
                themeX, topBtnY, themeW, topBtnH,
                Component.translatable("ae2toolkit.ui.settings_btn"),
                btn -> {
                    DiagnosticTheme.playClickSound();
                    Minecraft.getInstance().setScreen(new Ae2ToolkitSettingsScreen(this));
                }
        ));

        // 顶部标签页切换：总览 / 组成 & NBT
        int tabY = this.panelY + 32;
        int tabH = 15;
        this.overviewTabBtn = DiagnosticTheme.FlatButton.create(
                this.panelX + pad, tabY, 54, tabH,
                Component.translatable("ae2toolkit.ui.machine_detail.tab_overview"),
                btn -> switchTab(false)
        ).setTabStyle(true).setHighlighted(!this.showNbtTab);
        addRenderableWidget(this.overviewTabBtn);

        this.nbtTabBtn = DiagnosticTheme.FlatButton.create(
                this.panelX + pad + 58, tabY, 96, tabH,
                Component.translatable("ae2toolkit.ui.machine_detail.tab_nbt", this.data.nbtSections().size()),
                btn -> switchTab(true)
        ).setTabStyle(true).setHighlighted(this.showNbtTab);
        addRenderableWidget(this.nbtTabBtn);

        this.toggleAllBtn = DiagnosticTheme.FlatButton.create(
                rightEdge - 66, tabY, 66, tabH,
                Component.translatable("ae2toolkit.ui.machine_detail.expand_all"),
                btn -> {
                    if (this.expandedSections.size() < this.data.nbtSections().size()) {
                        for (MachineDetailPayload.DetailSection s : this.data.nbtSections()) {
                            this.expandedSections.add(s.title());
                        }
                    } else {
                        this.expandedSections.clear();
                    }
                    rebuildNbtRows();
                    updateToggleAllLabel();
                    DiagnosticTheme.playClickSound();
                }
        );
        this.toggleAllBtn.visible = this.showNbtTab;
        updateToggleAllLabel();
        addRenderableWidget(this.toggleAllBtn);

        this.nbtBoxX = this.panelX + pad;
        this.nbtBoxY = tabY + tabH + 5;
        this.nbtBoxW = this.panelW - pad * 2;
        this.nbtBoxH = Math.max(60, (this.panelY + this.panelH - 36) - this.nbtBoxY);

        // 底部功能操作栏
        int bottomY = this.panelY + this.panelH - 26;
        int btnH = 18;
        int bx = this.panelX + pad;

        addRenderableWidget(DiagnosticTheme.FlatButton.create(
                bx, bottomY, 62, btnH,
                Component.translatable("ae2toolkit.ui.machine_detail.locate"),
                btn -> {
                    PacketDistributor.sendToServer(new RequestMachineDetailPayload(
                            this.data.dimension(), this.data.pos(), this.data.side(), true
                    ));
                    DiagnosticTheme.playClickSound();
                }
        ));
        bx += 66;

        this.clearGuideBtn = DiagnosticTheme.FlatButton.create(
                bx, bottomY, 64, btnH,
                Component.translatable("ae2toolkit.ui.clear_guides"),
                btn -> {
                    WorldHighlighter.getInstance().clear();
                    DiagnosticTheme.playClickSound();
                }
        );
        addRenderableWidget(this.clearGuideBtn);
        bx += 68;

        if (this.data.isAe2() && this.data.gridId() >= 0) {
            int gridBtnW = Math.max(90, rightEdge - bx);
            addRenderableWidget(DiagnosticTheme.FlatButton.create(
                    bx, bottomY, gridBtnW, btnH,
                    Component.translatable("ae2toolkit.ui.machine_detail.open_grid", this.data.gridId()),
                    btn -> Minecraft.getInstance().setScreen(new DiagnosticScreen(this.data.gridId(), DiagnosticTab.HEALTH))
            ).setHighlighted(true));
        }
    }

    private void switchTab(boolean nbt) {
        this.showNbtTab = nbt;
        if (this.overviewTabBtn != null) this.overviewTabBtn.setHighlighted(!nbt);
        if (this.nbtTabBtn != null) this.nbtTabBtn.setHighlighted(nbt);
        if (this.toggleAllBtn != null) this.toggleAllBtn.visible = nbt;
        DiagnosticTheme.playClickSound();
    }

    private void updateToggleAllLabel() {
        if (this.toggleAllBtn == null) return;
        boolean allExpanded = !this.data.nbtSections().isEmpty()
                && this.expandedSections.size() >= this.data.nbtSections().size();
        this.toggleAllBtn.setMessage(Component.translatable(allExpanded
                ? "ae2toolkit.ui.machine_detail.collapse_all"
                : "ae2toolkit.ui.machine_detail.expand_all"));
    }

    private void requestRefresh() {
        PacketDistributor.sendToServer(new RequestMachineDetailPayload(
                this.data.dimension(), this.data.pos(), this.data.side(), false
        ));
    }

    @Override
    public void tick() {
        super.tick();
        this.refreshTicks++;
        if (this.refreshTicks >= REFRESH_INTERVAL_TICKS) {
            this.refreshTicks = 0;
            requestRefresh();
        }
        if (this.clearGuideBtn != null) {
            boolean active = WorldHighlighter.getInstance().isActive();
            this.clearGuideBtn.active = active;
            this.clearGuideBtn.setHighlighted(active);
        }
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        this.renderTransparentBackground(g);
        DiagnosticTheme.drawPixelWindow(g, this.panelX, this.panelY, this.panelW, this.panelH);
        g.fill(this.panelX + 2, this.panelY + 2, this.panelX + this.panelW - 2, this.panelY + 28, DiagnosticTheme.BG_HEADER);
        g.fill(this.panelX + 2, this.panelY + 28, this.panelX + this.panelW - 2, this.panelY + 29, DiagnosticTheme.BORDER_INNER);
        int footLineY = this.panelY + this.panelH - 32;
        g.fill(this.panelX + 2, footLineY, this.panelX + this.panelW - 2, footLineY + 1, DiagnosticTheme.BORDER_INNER);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);

        int pad = 8;
        int contentX = this.panelX + pad;
        int contentW = this.panelW - pad * 2;

        // 顶部标题 + 图标 + 所属模组徽章
        int titleX = contentX;
        if (!this.iconStack.isEmpty()) {
            g.renderItem(this.iconStack, titleX, this.panelY + 7);
            titleX += 20;
        }
        int titleRightLimit = this.panelX + this.panelW - 52;
        String modTag = "[" + this.data.modName() + "]";
        int modW = this.font.width(modTag) + 6;
        int maxNameW = Math.max(40, titleRightLimit - titleX - modW - 6);
        String name = DiagnosticTheme.truncateToWidth(this.font, this.data.displayName(), maxNameW);
        g.drawString(this.font, name, titleX, this.panelY + 11, DiagnosticTheme.TEXT_PRIMARY, false);
        DiagnosticTheme.drawBadge(g, this.font, modTag, titleX + this.font.width(name) + 5, this.panelY + 10,
                DiagnosticTheme.BG_CONTROL, DiagnosticTheme.TEXT_SECONDARY);

        if (this.showNbtTab) {
            renderNbtTab(g, mouseX, mouseY);
        } else {
            renderOverviewTab(g, contentX, contentW);
        }
    }

    private void renderOverviewTab(GuiGraphics g, int contentX, int contentW) {
        int cursorY = this.nbtBoxY;

        // 1. 核心性能卡片
        int heroH = 58;
        DiagnosticTheme.drawPanel(g, contentX, cursorY, contentW, heroH, DiagnosticTheme.BG_PANEL, DiagnosticTheme.BORDER_OUTER);
        LagLevel lag = LagLevel.byOrdinal(this.data.lagLevelOrdinal());
        int hx = contentX + 7;
        int hy = cursorY + 6;
        g.drawString(this.font, Component.translatable("ae2toolkit.ui.machine_detail.perf_header"),
                hx, hy + 1, DiagnosticTheme.TEXT_SECONDARY, false);
        int badgeX = hx + this.font.width(Component.translatable("ae2toolkit.ui.machine_detail.perf_header")) + 6;
        DiagnosticTheme.drawLagBadge(g, this.font, lag, badgeX, hy);

        String liveStr = Component.translatable("ae2toolkit.ui.machine_detail.live_badge").getString();
        DiagnosticTheme.drawRightAligned(g, this.font, liveStr, contentX + contentW - 7, hy + 1, DiagnosticTheme.TEXT_MUTED);

        int metricsY = hy + 16;
        String metricsLine = this.data.hasTick()
                ? Component.translatable(
                        "ae2toolkit.ui.machine_detail.perf_metrics",
                        LagLevel.formatMicros(this.data.avgTickMicros()),
                        LagLevel.formatMicros(this.data.maxTickMicros()),
                        String.format(Locale.ROOT, "%.1f/s", this.data.ticksPerSecond()),
                        String.format(Locale.ROOT, "%.2f%%", LagLevel.percentOfTick(this.data.avgTickMicros()))
                ).getString()
                : Component.translatable("ae2toolkit.ui.machine_detail.perf_passive").getString();
        g.drawString(this.font, DiagnosticTheme.truncateToWidth(this.font, metricsLine, contentW - 14),
                hx, metricsY, DiagnosticTheme.TEXT_PRIMARY, false);

        double loadRatio = this.data.hasTick() ? Math.min(1.0, this.data.avgTickMicros() / 1000.0) : 0.0;
        DiagnosticTheme.drawPixelBar(g, hx, metricsY + 12, contentW - 14, 6, loadRatio);

        String advice = Component.translatable(lag.getAdviceKey()).getString();
        g.drawString(this.font, DiagnosticTheme.truncateToWidth(this.font, advice, contentW - 14),
                hx, metricsY + 22, DiagnosticTheme.TEXT_SECONDARY, false);

        cursorY += heroH + 6;

        // 2. 双列详情卡片
        int bottomLimit = this.panelY + this.panelH - 36;
        int availH = Math.max(40, bottomLimit - cursorY);
        int gap = 6;
        int leftW = (contentW - gap) / 2;
        int rightW = contentW - gap - leftW;

        DiagnosticTheme.drawPanel(g, contentX, cursorY, leftW, availH, DiagnosticTheme.BG_PANEL, DiagnosticTheme.BORDER_INNER);
        int ly = cursorY + 6;
        int lx = contentX + 6;
        int lMaxW = leftW - 12;
        if (this.data.isAe2()) {
            g.drawString(this.font, Component.translatable("ae2toolkit.ui.machine_detail.section_ae2"),
                    lx, ly, DiagnosticTheme.TEXT_PRIMARY, false);
            ly += 12;
            String stateStr = Component.translatable(this.data.nodeActive()
                    ? "ae2toolkit.ui.state.active" : "ae2toolkit.ui.state.inactive").getString();
            drawKeyValue(g, lx, ly, lMaxW, "状态", stateStr + " · 网络 #" + this.data.gridId());
            ly += 11;
            drawKeyValue(g, lx, ly, lMaxW, "待机耗电", String.format(Locale.ROOT, "%.2f AE/t", this.data.idlePower()));
            ly += 11;
            drawKeyValue(g, lx, ly, lMaxW, "传输速率", String.format(Locale.ROOT, "%.1f 次/秒", this.data.ioPerSecond()));
            ly += 11;
            drawKeyValue(g, lx, ly, lMaxW, "反复启停", String.format(Locale.ROOT, "%.1f", this.data.oscillationScore()));
            ly += 11;
            if (!this.data.p2pInfo().isBlank() && ly + 10 <= cursorY + availH) {
                drawKeyValue(g, lx, ly, lMaxW, "P2P", this.data.p2pInfo());
                ly += 11;
            }
        }
        if (this.data.hasMultiblock() && ly + 22 <= cursorY + availH) {
            if (this.data.isAe2()) {
                ly += 3;
                g.fill(lx, ly - 2, lx + lMaxW, ly - 1, DiagnosticTheme.BORDER_INNER);
            }
            g.drawString(this.font, Component.translatable("ae2toolkit.ui.machine_detail.section_multiblock"),
                    lx, ly, DiagnosticTheme.TEXT_PRIMARY, false);
            ly += 12;
            drawKeyValue(g, lx, ly, lMaxW, "结构", this.data.multiblockName());
            ly += 11;
            drawKeyValue(g, lx, ly, lMaxW, "状态", this.data.multiblockExtra().isBlank()
                    ? (this.data.multiblockFormed() ? "已成型" : "未成型") : this.data.multiblockExtra());
            ly += 11;
            if (ly + 10 <= cursorY + availH) {
                LagLevel mbLag = LagLevel.byOrdinal(this.data.multiblockLagOrdinal());
                String mbLagTxt = Component.translatable(mbLag.getTranslationKey()).getString();
                drawKeyValue(g, lx, ly, lMaxW, "整体耗时", LagLevel.formatMicros(this.data.multiblockAvgUs()) + "/t [" + mbLagTxt + "]");
                ly += 11;
            }
            if (!this.data.nbtSections().isEmpty() && ly + 10 <= cursorY + availH) {
                MachineDetailPayload.DetailSection first = this.data.nbtSections().get(0);
                drawKeyValue(g, lx, ly, lMaxW, "折叠概览", first.summary());
            }
        }
        if (!this.data.isAe2() && !this.data.hasMultiblock()) {
            g.drawString(this.font, Component.translatable("ae2toolkit.ui.machine_detail.section_general"),
                    lx, ly, DiagnosticTheme.TEXT_PRIMARY, false);
            ly += 13;
            g.drawString(this.font, DiagnosticTheme.truncateToWidth(this.font,
                            Component.translatable("ae2toolkit.ui.machine_detail.non_ae2_hint").getString(), lMaxW),
                    lx, ly, DiagnosticTheme.TEXT_SECONDARY, false);
            ly += 13;
            for (String extra : this.data.extraLines()) {
                if (ly + 10 > cursorY + availH) break;
                g.drawString(this.font, DiagnosticTheme.truncateToWidth(this.font, extra, lMaxW),
                        lx, ly, DiagnosticTheme.TEXT_MUTED, false);
                ly += 11;
            }
        }

        // 右卡：位置 + 能量/物品/流体能力
        int rxPanel = contentX + leftW + gap;
        DiagnosticTheme.drawPanel(g, rxPanel, cursorY, rightW, availH, DiagnosticTheme.BG_PANEL, DiagnosticTheme.BORDER_INNER);
        int rx = rxPanel + 6;
        int ry = cursorY + 6;
        int rMaxW = rightW - 12;

        g.drawString(this.font, Component.translatable("ae2toolkit.ui.machine_detail.section_caps"),
                rx, ry, DiagnosticTheme.TEXT_PRIMARY, false);
        ry += 12;

        drawKeyValue(g, rx, ry, rMaxW, "ID", this.data.blockId().toString());
        ry += 11;
        String sideStr = this.data.side() != null ? " [" + this.data.side().getName() + "]" : "";
        String posStr = DiagnosticTheme.formatDimensionShort(this.data.dimension()) + " "
                + this.data.pos().getX() + "," + this.data.pos().getY() + "," + this.data.pos().getZ() + sideStr;
        drawKeyValue(g, rx, ry, rMaxW, "坐标", posStr);
        ry += 13;

        if (this.data.hasEnergy() && ry + 18 <= cursorY + availH) {
            double ratio = this.data.energyCapacity() > 0 ? (double) this.data.energyStored() / this.data.energyCapacity() : 0.0;
            String val = DiagnosticTheme.formatCompactLong(this.data.energyStored()) + " / "
                    + DiagnosticTheme.formatCompactLong(this.data.energyCapacity()) + " FE";
            drawKeyValue(g, rx, ry, rMaxW, "能量", val);
            DiagnosticTheme.drawPixelBar(g, rx, ry + 10, rMaxW, 5, ratio);
            ry += 19;
        }
        if (this.data.hasItems() && ry + 18 <= cursorY + availH) {
            double ratio = this.data.itemSlotsTotal() > 0 ? (double) this.data.itemSlotsUsed() / this.data.itemSlotsTotal() : 0.0;
            String val = this.data.itemSlotsUsed() + " / " + this.data.itemSlotsTotal() + " 格";
            drawKeyValue(g, rx, ry, rMaxW, "物品栏", val);
            DiagnosticTheme.drawPixelBar(g, rx, ry + 10, rMaxW, 5, ratio);
            ry += 19;
        }
        if (this.data.hasFluid() && ry + 18 <= cursorY + availH) {
            double ratio = this.data.fluidCapacity() > 0 ? (double) this.data.fluidStored() / this.data.fluidCapacity() : 0.0;
            String fName = this.data.fluidName().isBlank() ? "" : (this.data.fluidName() + " ");
            String val = fName + DiagnosticTheme.formatCompactLong(this.data.fluidStored()) + "/"
                    + DiagnosticTheme.formatCompactLong(this.data.fluidCapacity()) + " mB";
            drawKeyValue(g, rx, ry, rMaxW, "流体", val);
            DiagnosticTheme.drawPixelBar(g, rx, ry + 10, rMaxW, 5, ratio);
        }
    }

    private void renderNbtTab(GuiGraphics g, int mouseX, int mouseY) {
        DiagnosticTheme.drawPanel(g, this.nbtBoxX, this.nbtBoxY, this.nbtBoxW, this.nbtBoxH,
                DiagnosticTheme.BG_PANEL, DiagnosticTheme.BORDER_INNER);

        if (this.cachedNbtRows.isEmpty()) {
            Component empty = Component.translatable("ae2toolkit.ui.machine_detail.nbt_empty");
            int w = this.font.width(empty);
            g.drawString(this.font, empty,
                    this.nbtBoxX + (this.nbtBoxW - w) / 2,
                    this.nbtBoxY + (this.nbtBoxH - this.font.lineHeight) / 2,
                    DiagnosticTheme.TEXT_MUTED, false);
            return;
        }

        int totalH = computeTotalNbtHeight();
        double maxScroll = Math.max(0.0, totalH - (this.nbtBoxH - 4));
        this.nbtScroll = Math.max(0.0, Math.min(maxScroll, this.nbtScroll));

        g.enableScissor(this.nbtBoxX + 1, this.nbtBoxY + 1, this.nbtBoxX + this.nbtBoxW - 1, this.nbtBoxY + this.nbtBoxH - 1);
        try {
            int curY = this.nbtBoxY + 2 - (int) Math.round(this.nbtScroll);
            int innerX = this.nbtBoxX + 2;
            int innerW = this.nbtBoxW - 4;
            for (RenderRow row : this.cachedNbtRows) {
                int h = row.isHeader() ? SECTION_HEADER_H : NBT_LINE_H;
                if (curY + h >= this.nbtBoxY && curY <= this.nbtBoxY + this.nbtBoxH) {
                    if (row.isHeader()) {
                        boolean expanded = this.expandedSections.contains(row.title());
                        boolean hovered = mouseX >= innerX && mouseX < innerX + innerW
                                && mouseY >= Math.max(this.nbtBoxY, curY)
                                && mouseY < Math.min(this.nbtBoxY + this.nbtBoxH, curY + h);
                        int bg = hovered ? DiagnosticTheme.ROW_HOVER : 0xFF1A1A1A;
                        g.fill(innerX, curY, innerX + innerW, curY + h - 1, bg);
                        g.fill(innerX, curY + h - 1, innerX + innerW, curY + h, 0xFF2A2A2A);
                        if (expanded) {
                            g.fill(innerX, curY, innerX + 2, curY + h - 1, 0xFFFFFFFF);
                        }
                        String prefix = expanded ? "▾ " : "▸ ";
                        String head = prefix + row.title();
                        int headW = this.font.width(head);
                        g.drawString(this.font, DiagnosticTheme.truncateToWidth(this.font, head, innerW - 10),
                                innerX + 5, curY + 5, 0xFFFFFFFF, false);
                        int remW = innerW - headW - 14;
                        if (remW > 30 && !row.summary().isEmpty()) {
                            DiagnosticTheme.drawRightAligned(
                                    g, this.font,
                                    DiagnosticTheme.truncateToWidth(this.font, row.summary(), remW),
                                    innerX + innerW - 5, curY + 5, DiagnosticTheme.TEXT_MUTED
                            );
                        }
                    } else {
                        g.drawString(this.font, DiagnosticTheme.truncateToWidth(this.font, row.text(), innerW - 12),
                                innerX + 8, curY + 2, DiagnosticTheme.TEXT_SECONDARY, false);
                    }
                }
                curY += h;
            }
        } finally {
            g.disableScissor();
        }
    }

    private int computeTotalNbtHeight() {
        int h = 0;
        for (RenderRow row : this.cachedNbtRows) {
            h += row.isHeader() ? SECTION_HEADER_H : NBT_LINE_H;
        }
        return h;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (super.mouseClicked(mouseX, mouseY, button)) {
            return true;
        }
        if (this.showNbtTab && button == 0
                && mouseX >= this.nbtBoxX && mouseX < this.nbtBoxX + this.nbtBoxW
                && mouseY >= this.nbtBoxY && mouseY < this.nbtBoxY + this.nbtBoxH) {
            int curY = this.nbtBoxY + 2 - (int) Math.round(this.nbtScroll);
            for (RenderRow row : this.cachedNbtRows) {
                int h = row.isHeader() ? SECTION_HEADER_H : NBT_LINE_H;
                if (mouseY >= curY && mouseY < curY + h) {
                    if (row.isHeader()) {
                        if (!this.expandedSections.remove(row.title())) {
                            this.expandedSections.add(row.title());
                        }
                        rebuildNbtRows();
                        updateToggleAllLabel();
                        DiagnosticTheme.playClickSound();
                        return true;
                    }
                    break;
                }
                curY += h;
            }
        }
        return false;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (this.showNbtTab
                && mouseX >= this.nbtBoxX && mouseX <= this.nbtBoxX + this.nbtBoxW
                && mouseY >= this.nbtBoxY && mouseY <= this.nbtBoxY + this.nbtBoxH) {
            double maxScroll = Math.max(0.0, computeTotalNbtHeight() - (this.nbtBoxH - 4));
            this.nbtScroll = Math.max(0.0, Math.min(maxScroll, this.nbtScroll - scrollY * 22.0));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    private void drawKeyValue(GuiGraphics g, int x, int y, int maxW, String key, String value) {
        String keyPart = key + ": ";
        int keyW = this.font.width(keyPart);
        g.drawString(this.font, keyPart, x, y, DiagnosticTheme.TEXT_MUTED, false);
        String clipped = DiagnosticTheme.truncateToWidth(this.font, value, Math.max(12, maxW - keyW));
        g.drawString(this.font, clipped, x + keyW, y, DiagnosticTheme.TEXT_PRIMARY, false);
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

    private static ItemStack resolveIcon(MachineDetailPayload d) {
        Item item = BuiltInRegistries.ITEM.get(d.itemId());
        if (item != null && item != Items.AIR) {
            return new ItemStack(item);
        }
        return ItemStack.EMPTY;
    }
}
