package com.ae2toolkit.client.screen;

import com.ae2toolkit.module.craft.CraftCpuSnapshot;
import com.ae2toolkit.module.craft.Finding;
import com.ae2toolkit.module.craft.LocateTarget;
import com.ae2toolkit.network.CraftActionPayload;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

/**
 * 合成卡单诊断子面板控制器（宿主于 {@link DiagnosticScreen} 的 {@code CRAFT} 标签页）。
 * <p>
 * 采用左右分栏布局（左侧合成 CPU 列表 + 右侧选中 CPU 的诊断详情与结论卡片），
 * 支持双侧独立滚轮/滚动条拖拽、动态折行卡片与严格 scissor 裁剪，兼容 GUI Scale 2/3/4。
 */
public class CraftTabRenderer {
    private static final int PANE_GAP = 4;
    private static final int LEFT_HEADER_H = 18;
    private static final int RIGHT_HEADER_H = 34;
    private static final int SCROLLBAR_W = 5;

    private static final int CPU_CARD_H = 36;
    private static final int CPU_CARD_GAP = 2;
    private static final int CPU_LIST_PAD = 2;

    private static final int FINDING_CARD_PAD_X = 4;
    private static final int FINDING_CARD_GAP = 5;
    private static final int FINDING_LIST_PAD = 4;
    private static final int FINDING_STRIPE_W = 3;

    private static final int COLOR_BADGE_STUCK_BG = 0xFF2E2E2E;
    private static final int COLOR_BADGE_DEGRADED_BG = 0xFF222222;
    private static final int COLOR_CPU_STUCK_SELECTED = 0xFF2A2A2A;
    private static final int COLOR_FINDING_CARD_BG = 0xFF121212;
    private static final int COLOR_FINDING_CARD_HOVER = 0xFF1D1D1D;
    private static final int COLOR_SUGGESTION_TEXT = 0xFFE6E6E6;
    private static final int COLOR_EVIDENCE_KEY = 0xFFD0D0D0;

    private final int gridId;
    private final Consumer<Component> toastCallback;

    private List<CraftCpuSnapshot> cpus = List.of();
    private boolean snapshotReceived = false;
    private String selectedCpuKey;

    // 独立滚动与拖拽状态
    private double leftScrollOffset = 0.0;
    private double rightScrollOffset = 0.0;
    private double leftMaxScroll = 0.0;
    private double rightMaxScroll = 0.0;
    private int leftTotalContentH = 0;
    private int rightTotalContentH = 0;

    private DragTarget dragTarget = DragTarget.NONE;
    private double dragStartMouseY = 0.0;
    private double dragStartScroll = 0.0;

    // 最近一次渲染的几何边界（用于鼠标事件命中检测）
    private Rect panelRect = Rect.EMPTY;
    private Rect leftPaneRect = Rect.EMPTY;
    private Rect leftBodyRect = Rect.EMPTY;
    private Rect leftScrollRect = Rect.EMPTY;
    private Rect rightPaneRect = Rect.EMPTY;
    private Rect rightBodyRect = Rect.EMPTY;
    private Rect rightScrollRect = Rect.EMPTY;
    private Rect rediagnoseBtnRect = Rect.EMPTY;
    private boolean rediagnoseBtnEnabled = false;

    private final List<CpuCardHit> cpuCardHits = new ArrayList<>();
    private final List<LocateBtnHit> locateBtnHits = new ArrayList<>();

    // 图标缓存（避免每帧分配 ItemStack）
    private final Map<ResourceLocation, ItemStack> iconCache = new HashMap<>();

    // 延迟到主渲染之后的 Tooltip（避免被 scissor 裁剪）
    private @Nullable List<Component> pendingTooltip;

    private enum DragTarget {
        NONE,
        LEFT,
        RIGHT
    }

    private record Rect(int x, int y, int w, int h) {
        static final Rect EMPTY = new Rect(0, 0, 0, 0);

        boolean contains(double px, double py) {
            return w > 0 && h > 0 && px >= x && px < x + w && py >= y && py < y + h;
        }
    }

    private record CpuCardHit(String cpuKey, Rect rect) {
    }

    private record LocateBtnHit(int findingIndex, Finding finding, Rect rect) {
    }

    private record FindingCardLayout(
            int findingIndex,
            Finding finding,
            String severityLabel,
            int severityBadgeW,
            boolean hasLocateBtn,
            String locateLabel,
            int locateBtnW,
            boolean titleInline,
            List<FormattedCharSequence> titleLines,
            List<FormattedCharSequence> evidenceLines,
            List<FormattedCharSequence> suggestionLines,
            List<FormattedCharSequence> targetLines,
            int totalHeight
    ) {
    }

    /**
     * 创建卡单诊断子面板控制器。
     *
     * @param gridId        当前诊断网络 ID
     * @param initialCpuKey 初始选中的 CPU Key（可为空）
     * @param toastCallback 宿主界面的底部 Toast 回调（可为空）
     */
    public CraftTabRenderer(int gridId, @Nullable String initialCpuKey, @Nullable Consumer<Component> toastCallback) {
        this.gridId = gridId;
        this.selectedCpuKey = initialCpuKey == null ? "" : initialCpuKey;
        this.toastCallback = toastCallback != null ? toastCallback : msg -> { };
    }

    /**
     * 切换当前选中的 CPU Key，并重置右侧详情区滚动条。
     */
    public void selectCpu(@Nullable String cpuKey) {
        String normalized = cpuKey == null ? "" : cpuKey;
        if (!Objects.equals(this.selectedCpuKey, normalized)) {
            this.selectedCpuKey = normalized;
            this.rightScrollOffset = 0.0;
        }
    }

    /**
     * 返回当前选中的 CPU Key（无选中时返回空字符串）。
     */
    public String getSelectedCpuKey() {
        return this.selectedCpuKey;
    }

    /**
     * 客户端收到最新合成 CPU 快照时调用，同步列表、自动修正选中项并裁剪滚动偏移。
     */
    public void onSnapshotUpdated(List<CraftCpuSnapshot> cpus) {
        this.cpus = cpus == null ? List.of() : List.copyOf(cpus);
        this.snapshotReceived = true;

        boolean stillPresent = !this.selectedCpuKey.isBlank() && findCpuIndex(this.selectedCpuKey) >= 0;
        if (!stillPresent) {
            this.selectedCpuKey = pickDefaultCpuKey(this.cpus);
            this.rightScrollOffset = 0.0;
        }

        // 依据最近一次视口高度先行裁剪滚动偏移（render 中会按实际字号再次精确裁剪）
        this.leftTotalContentH = computeLeftTotalContentHeight(this.cpus.size());
        if (this.leftBodyRect.h() > 0) {
            this.leftMaxScroll = Math.max(0.0, this.leftTotalContentH - this.leftBodyRect.h());
            this.leftScrollOffset = clamp(this.leftScrollOffset, 0.0, this.leftMaxScroll);
        } else {
            this.leftScrollOffset = Math.max(0.0, this.leftScrollOffset);
        }

        if (this.rightBodyRect.h() > 0) {
            this.rightScrollOffset = clamp(this.rightScrollOffset, 0.0, this.rightMaxScroll);
        } else {
            this.rightScrollOffset = Math.max(0.0, this.rightScrollOffset);
        }
    }

    /**
     * 在给定矩形区域 {@code [x, y, x + width, y + height]} 内渲染左右分栏的卡单诊断界面。
     */
    public void render(GuiGraphics gui, Font font, int x, int y, int width, int height, int mouseX, int mouseY) {
        this.pendingTooltip = null;
        this.cpuCardHits.clear();
        this.locateBtnHits.clear();
        this.rediagnoseBtnRect = Rect.EMPTY;
        this.rediagnoseBtnEnabled = false;

        if (width <= 0 || height <= 0) {
            this.panelRect = Rect.EMPTY;
            return;
        }

        this.panelRect = new Rect(x, y, width, height);

        int leftW = Math.max(105, Math.min(185, (int) (width * 0.36)));
        int rightW = Math.max(0, width - leftW - PANE_GAP);
        int leftX = x;
        int rightX = x + leftW + PANE_GAP;

        this.leftPaneRect = new Rect(leftX, y, leftW, height);
        this.rightPaneRect = new Rect(rightX, y, rightW, height);

        gui.enableScissor(x, y, x + width, y + height);
        try {
            renderLeftPane(gui, font, leftX, y, leftW, height, mouseX, mouseY);
            if (rightW > 0) {
                renderRightPane(gui, font, rightX, y, rightW, height, mouseX, mouseY);
            }
        } finally {
            gui.disableScissor();
        }
    }

    /**
     * 在主渲染和 scissor 结束后调用，绘制悬停提示框，避免被子面板裁剪。
     */
    public void renderTooltips(GuiGraphics gui, Font font, int mouseX, int mouseY) {
        if (this.pendingTooltip != null && !this.pendingTooltip.isEmpty()) {
            gui.renderComponentTooltip(font, this.pendingTooltip, mouseX, mouseY);
        }
    }

    /**
     * 处理鼠标左键点击（CPU 卡片选择、重新诊断按钮、定位按钮、左右滚动条拖拽）。
     */
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button != 0 || !this.panelRect.contains(mouseX, mouseY)) {
            return false;
        }

        // 1. 顶部 [重新诊断] 按钮
        if (this.rediagnoseBtnEnabled && this.rediagnoseBtnRect.contains(mouseX, mouseY)) {
            int selectedIdx = findCpuIndex(this.selectedCpuKey);
            if (selectedIdx >= 0) {
                CraftCpuSnapshot cpu = this.cpus.get(selectedIdx);
                PacketDistributor.sendToServer(new CraftActionPayload(
                        this.gridId,
                        cpu.cpuKey(),
                        CraftActionPayload.Action.REDIAGNOSE,
                        -1
                ));
                DiagnosticTheme.playClickSound();
                this.toastCallback.accept(Component.translatable(
                        "ae2toolkit.ui.craft.toast.rediagnosing",
                        resolveCpuDisplayName(cpu, selectedIdx)
                ));
                return true;
            }
        }

        // 2. 左侧滚动条点击/拖拽
        if (this.leftMaxScroll > 0.0 && isInScrollbarHitArea(this.leftScrollRect, mouseX, mouseY)) {
            startScrollbarDrag(DragTarget.LEFT, this.leftScrollRect, this.leftTotalContentH, this.leftMaxScroll, mouseY);
            return true;
        }

        // 3. 右侧滚动条点击/拖拽
        if (this.rightMaxScroll > 0.0 && isInScrollbarHitArea(this.rightScrollRect, mouseX, mouseY)) {
            startScrollbarDrag(DragTarget.RIGHT, this.rightScrollRect, this.rightTotalContentH, this.rightMaxScroll, mouseY);
            return true;
        }

        // 4. 左侧 CPU 卡片点击
        if (this.leftBodyRect.contains(mouseX, mouseY)) {
            for (CpuCardHit hit : this.cpuCardHits) {
                if (hit.rect().contains(mouseX, mouseY)) {
                    selectCpu(hit.cpuKey());
                    DiagnosticTheme.playClickSound();
                    return true;
                }
            }
        }

        // 5. 右侧诊断结论 [定位] 按钮点击
        if (this.rightBodyRect.contains(mouseX, mouseY)) {
            for (LocateBtnHit hit : this.locateBtnHits) {
                if (hit.rect().contains(mouseX, mouseY)) {
                    int selectedIdx = findCpuIndex(this.selectedCpuKey);
                    if (selectedIdx >= 0) {
                        CraftCpuSnapshot cpu = this.cpus.get(selectedIdx);
                        PacketDistributor.sendToServer(new CraftActionPayload(
                                this.gridId,
                                cpu.cpuKey(),
                                CraftActionPayload.Action.LOCATE_FINDING,
                                hit.findingIndex()
                        ));
                        DiagnosticTheme.playClickSound();
                        this.toastCallback.accept(Component.translatable(
                                "ae2toolkit.ui.craft.toast.locating",
                                Component.translatable(hit.finding().reason().getTitleKey())
                        ));
                        return true;
                    }
                }
            }
        }

        return false;
    }

    /**
     * 处理滚轮滚动（左右分栏按鼠标所在区域独立滚动）。
     */
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollY) {
        if (this.leftPaneRect.contains(mouseX, mouseY) && this.leftMaxScroll > 0.0) {
            double step = (CPU_CARD_H + CPU_CARD_GAP) * 1.25;
            this.leftScrollOffset = clamp(this.leftScrollOffset - scrollY * step, 0.0, this.leftMaxScroll);
            return true;
        }
        if (this.rightPaneRect.contains(mouseX, mouseY) && this.rightMaxScroll > 0.0) {
            double step = 28.0;
            this.rightScrollOffset = clamp(this.rightScrollOffset - scrollY * step, 0.0, this.rightMaxScroll);
            return true;
        }
        return false;
    }

    /**
     * 处理左右滚动条拖拽。
     */
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (button != 0 || this.dragTarget == DragTarget.NONE) {
            return false;
        }
        if (this.dragTarget == DragTarget.LEFT) {
            this.leftScrollOffset = computeDraggedScroll(
                    this.leftScrollRect, this.leftTotalContentH, this.leftMaxScroll, mouseY
            );
            return true;
        }
        if (this.dragTarget == DragTarget.RIGHT) {
            this.rightScrollOffset = computeDraggedScroll(
                    this.rightScrollRect, this.rightTotalContentH, this.rightMaxScroll, mouseY
            );
            return true;
        }
        return false;
    }

    /**
     * 释放滚动条拖拽状态。
     */
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button == 0 && this.dragTarget != DragTarget.NONE) {
            this.dragTarget = DragTarget.NONE;
            return true;
        }
        return false;
    }

    // ==================== 左侧栏：CPU 列表 ====================

    private void renderLeftPane(GuiGraphics gui, Font font, int x, int y, int w, int h, int mouseX, int mouseY) {
        DiagnosticTheme.drawPanel(gui, x, y, w, h, DiagnosticTheme.BG_PANEL, DiagnosticTheme.BORDER_INNER);

        // 标题栏
        int headerH = Math.min(LEFT_HEADER_H, Math.max(0, h - 2));
        if (headerH > 0) {
            gui.fill(x + 1, y + 1, x + w - 1, y + headerH, DiagnosticTheme.BG_HEADER);
            gui.fill(x + 1, y + headerH - 1, x + w - 1, y + headerH, DiagnosticTheme.BORDER_OUTER);

            int stuckCount = 0;
            int busyCount = 0;
            for (CraftCpuSnapshot cpu : this.cpus) {
                if (cpu.stuck()) {
                    stuckCount++;
                }
                if (cpu.busy()) {
                    busyCount++;
                }
            }

            // 右侧计数徽章（存在卡单时红底高亮）
            String countText = stuckCount > 0
                    ? (stuckCount + "/" + this.cpus.size())
                    : String.valueOf(this.cpus.size());
            int badgeBg = stuckCount > 0 ? COLOR_BADGE_STUCK_BG : DiagnosticTheme.BTN_BG;
            int badgeFg = stuckCount > 0 ? DiagnosticTheme.STATUS_DANGER : DiagnosticTheme.TEXT_SECONDARY;
            int badgeW = font.width(countText) + 6;
            int badgeX = x + w - 4 - badgeW;
            int badgeY = y + Math.max(2, (headerH - 11) / 2);
            DiagnosticTheme.drawBadge(gui, font, countText, badgeX, badgeY, badgeBg, badgeFg);

            if (mouseX >= badgeX && mouseX < badgeX + badgeW && mouseY >= badgeY && mouseY < badgeY + 11) {
                this.pendingTooltip = List.of(
                        Component.translatable("ae2toolkit.ui.craft.tooltip.cpu_summary", this.cpus.size(), busyCount, stuckCount)
                                .withStyle(stuckCount > 0 ? ChatFormatting.RED : ChatFormatting.AQUA)
                );
            }

            // 左侧标题
            String title = Component.translatable("ae2toolkit.ui.craft.cpu_list").getString();
            int titleAvailW = Math.max(10, badgeX - (x + 5) - 3);
            String clippedTitle = DiagnosticTheme.truncateToWidth(font, title, titleAvailW);
            int titleY = y + Math.max(2, (headerH - font.lineHeight) / 2);
            gui.drawString(font, clippedTitle, x + 5, titleY, DiagnosticTheme.TEXT_HEADER, false);
        }

        // 列表正文区域
        int bodyX = x + 1;
        int bodyY = y + headerH;
        int bodyW = Math.max(0, w - 2);
        int bodyH = Math.max(0, h - headerH - 1);
        int contentW = Math.max(0, bodyW - SCROLLBAR_W - 2);
        int scrollX = bodyX + contentW + 1;

        this.leftBodyRect = new Rect(bodyX, bodyY, contentW, bodyH);
        this.leftScrollRect = new Rect(scrollX, bodyY, SCROLLBAR_W, bodyH);

        this.leftTotalContentH = computeLeftTotalContentHeight(this.cpus.size());
        this.leftMaxScroll = Math.max(0.0, this.leftTotalContentH - bodyH);
        this.leftScrollOffset = clamp(this.leftScrollOffset, 0.0, this.leftMaxScroll);

        if (bodyH <= 0 || contentW <= 0) {
            return;
        }

        if (!this.snapshotReceived) {
            drawCenteredWrappedMessage(
                    gui, font,
                    Component.translatable("ae2toolkit.ui.loading"),
                    bodyX + 4, bodyY, contentW - 8, bodyH,
                    DiagnosticTheme.TEXT_MUTED
            );
            renderScrollbar(gui, this.leftScrollRect, this.leftTotalContentH, this.leftScrollOffset, this.leftMaxScroll,
                    this.dragTarget == DragTarget.LEFT, mouseX, mouseY);
            return;
        }

        if (this.cpus.isEmpty()) {
            drawCenteredWrappedMessage(
                    gui, font,
                    Component.translatable("ae2toolkit.ui.craft.empty_cpus"),
                    bodyX + 4, bodyY, contentW - 8, bodyH,
                    DiagnosticTheme.TEXT_MUTED
            );
            renderScrollbar(gui, this.leftScrollRect, this.leftTotalContentH, this.leftScrollOffset, this.leftMaxScroll,
                    this.dragTarget == DragTarget.LEFT, mouseX, mouseY);
            return;
        }

        int clipLeft = Math.max(bodyX, this.panelRect.x());
        int clipTop = Math.max(bodyY, this.panelRect.y());
        int clipRight = Math.min(bodyX + contentW, this.panelRect.x() + this.panelRect.w());
        int clipBottom = Math.min(bodyY + bodyH, this.panelRect.y() + this.panelRect.h());

        boolean mouseInBody = this.leftBodyRect.contains(mouseX, mouseY);

        if (clipRight > clipLeft && clipBottom > clipTop) {
            gui.enableScissor(clipLeft, clipTop, clipRight, clipBottom);
            try {
                int cardX = bodyX + 2;
                int cardW = Math.max(20, contentW - 4);
                int scrollPx = (int) Math.round(this.leftScrollOffset);

                for (int i = 0; i < this.cpus.size(); i++) {
                    CraftCpuSnapshot cpu = this.cpus.get(i);
                    int cardY = bodyY + CPU_LIST_PAD + i * (CPU_CARD_H + CPU_CARD_GAP) - scrollPx;
                    if (cardY + CPU_CARD_H <= clipTop || cardY >= clipBottom) {
                        continue;
                    }

                    int visTop = Math.max(cardY, clipTop);
                    int visBottom = Math.min(cardY + CPU_CARD_H, clipBottom);
                    Rect hitRect = new Rect(cardX, visTop, cardW, Math.max(0, visBottom - visTop));
                    this.cpuCardHits.add(new CpuCardHit(cpu.cpuKey(), hitRect));

                    boolean selected = Objects.equals(this.selectedCpuKey, cpu.cpuKey());
                    boolean hovered = mouseInBody && hitRect.contains(mouseX, mouseY);
                    renderCpuCard(gui, font, cpu, i, cardX, cardY, cardW, CPU_CARD_H, selected, hovered);

                    if (hovered) {
                        this.pendingTooltip = buildCpuTooltip(cpu, i);
                    }
                }
            } finally {
                gui.disableScissor();
            }
        }

        renderScrollbar(gui, this.leftScrollRect, this.leftTotalContentH, this.leftScrollOffset, this.leftMaxScroll,
                this.dragTarget == DragTarget.LEFT, mouseX, mouseY);
    }

    private void renderCpuCard(
            GuiGraphics gui,
            Font font,
            CraftCpuSnapshot cpu,
            int index,
            int x,
            int y,
            int w,
            int h,
            boolean selected,
            boolean hovered
    ) {
        int bg;
        if (cpu.stuck()) {
            bg = hovered
                    ? DiagnosticTheme.ROW_PROBLEM_HOVER
                    : (selected ? COLOR_CPU_STUCK_SELECTED : DiagnosticTheme.ROW_PROBLEM);
        } else if (selected) {
            bg = hovered ? DiagnosticTheme.BTN_BG_HOVER : DiagnosticTheme.BTN_BG_ACTIVE;
        } else if (hovered) {
            bg = DiagnosticTheme.ROW_HOVER;
        } else {
            bg = (index % 2 == 0) ? DiagnosticTheme.ROW_EVEN : DiagnosticTheme.ROW_ODD;
        }

        int border = selected
                ? (cpu.stuck() ? DiagnosticTheme.STATUS_DANGER : DiagnosticTheme.ACCENT_CYAN)
                : (hovered ? DiagnosticTheme.BORDER_OUTER : DiagnosticTheme.BORDER_INNER);

        DiagnosticTheme.drawPanel(gui, x, y, w, h, bg, border);

        // 左侧强调条（选中 3px，未选中但卡单/合成中 2px）
        if (selected) {
            int accent = cpu.stuck() ? DiagnosticTheme.STATUS_DANGER : DiagnosticTheme.ACCENT_CYAN;
            gui.fill(x, y, x + 3, y + h, accent);
        } else if (cpu.stuck()) {
            gui.fill(x, y, x + 2, y + h, DiagnosticTheme.STATUS_DANGER);
        } else if (cpu.busy()) {
            gui.fill(x, y, x + 2, y + h, DiagnosticTheme.ACCENT_CYAN_DIM);
        }

        int contentLeft = x + 6;
        int contentRight = x + w - 4;

        // 第 1 行：右侧状态徽章 + 左侧 CPU 名称
        String statusText;
        int statusBg;
        int statusFg;
        if (cpu.stuck()) {
            statusText = Component.translatable("ae2toolkit.ui.craft.status.stuck", cpu.stuckSeconds()).getString();
            statusBg = COLOR_BADGE_STUCK_BG;
            statusFg = DiagnosticTheme.STATUS_DANGER;
        } else if (cpu.busy()) {
            statusText = Component.translatable("ae2toolkit.ui.craft.status.busy").getString();
            statusBg = DiagnosticTheme.ACCENT_CYAN_DIM;
            statusFg = DiagnosticTheme.ACCENT_CYAN;
        } else {
            statusText = Component.translatable("ae2toolkit.ui.craft.status.idle").getString();
            statusBg = DiagnosticTheme.BTN_BG;
            statusFg = DiagnosticTheme.TEXT_MUTED;
        }

        int maxBadgeW = Math.max(26, (int) (w * 0.52));
        String clippedBadge = DiagnosticTheme.truncateToWidth(font, statusText, maxBadgeW - 6);
        int badgeW = font.width(clippedBadge) + 6;
        int badgeX = contentRight - badgeW;
        int badgeY = y + 3;
        DiagnosticTheme.drawBadge(gui, font, clippedBadge, badgeX, badgeY, statusBg, statusFg);

        String cpuName = resolveCpuDisplayName(cpu, index);
        int nameAvailW = Math.max(10, badgeX - contentLeft - 3);
        String clippedName = DiagnosticTheme.truncateToWidth(font, cpuName, nameAvailW);
        int nameColor = (selected || cpu.busy() || cpu.stuck())
                ? DiagnosticTheme.TEXT_PRIMARY
                : DiagnosticTheme.TEXT_SECONDARY;
        gui.drawString(font, clippedName, contentLeft, y + 5, nameColor, false);

        // 第 2 行：合成目标物品与进度 / 或空闲容量与并行数
        int line2Y = y + 20;
        if (cpu.busy()) {
            int cursorX = contentLeft;
            ItemStack icon = getIconStack(cpu.outputItemId());
            if (!icon.isEmpty()) {
                renderScaledItem(gui, icon, cursorX, line2Y - 2, 0.75F);
                cursorX += 14;
            }

            String progressStr = formatCount(cpu.progress()) + "/" + formatCount(cpu.totalItems());
            int progressW = font.width(progressStr);
            int progressColor = cpu.stuck() ? DiagnosticTheme.STATUS_DANGER : DiagnosticTheme.TEXT_SECONDARY;
            if (contentRight - cursorX > progressW + 18) {
                DiagnosticTheme.drawRightAligned(gui, font, progressStr, contentRight, line2Y, progressColor);
                int itemAvailW = Math.max(8, (contentRight - progressW - 4) - cursorX);
                String outName = DiagnosticTheme.truncateToWidth(font, resolveOutputDisplayName(cpu), itemAvailW);
                gui.drawString(font, outName, cursorX, line2Y, DiagnosticTheme.TEXT_SECONDARY, false);
            } else {
                String outName = DiagnosticTheme.truncateToWidth(font, resolveOutputDisplayName(cpu), Math.max(8, contentRight - cursorX));
                gui.drawString(font, outName, cursorX, line2Y, DiagnosticTheme.TEXT_SECONDARY, false);
            }
        } else {
            String specs = formatStorageBytes(cpu.storageBytes()) + " · " + cpu.coProcessors() + "x";
            String clippedSpecs = DiagnosticTheme.truncateToWidth(font, specs, Math.max(10, contentRight - contentLeft));
            gui.drawString(font, clippedSpecs, contentLeft, line2Y, DiagnosticTheme.TEXT_MUTED, false);
        }
    }

    // ==================== 右侧栏：选中 CPU 诊断详情 ====================

    private void renderRightPane(GuiGraphics gui, Font font, int x, int y, int w, int h, int mouseX, int mouseY) {
        DiagnosticTheme.drawPanel(gui, x, y, w, h, DiagnosticTheme.BG_PANEL, DiagnosticTheme.BORDER_INNER);

        int selectedIdx = findCpuIndex(this.selectedCpuKey);
        CraftCpuSnapshot selected = selectedIdx >= 0 ? this.cpus.get(selectedIdx) : null;

        int headerH = Math.min(RIGHT_HEADER_H, Math.max(0, h - 2));
        if (headerH > 0) {
            renderRightHeader(gui, font, selected, selectedIdx, x, y, w, headerH, mouseX, mouseY);
        }

        int bodyX = x + 1;
        int bodyY = y + headerH;
        int bodyW = Math.max(0, w - 2);
        int bodyH = Math.max(0, h - headerH - 1);
        int contentW = Math.max(0, bodyW - SCROLLBAR_W - 2);
        int scrollX = bodyX + contentW + 1;

        this.rightBodyRect = new Rect(bodyX, bodyY, contentW, bodyH);
        this.rightScrollRect = new Rect(scrollX, bodyY, SCROLLBAR_W, bodyH);

        if (bodyH <= 0 || contentW <= 0) {
            this.rightTotalContentH = 0;
            this.rightMaxScroll = 0.0;
            return;
        }

        if (!this.snapshotReceived) {
            this.rightTotalContentH = 0;
            this.rightMaxScroll = 0.0;
            this.rightScrollOffset = 0.0;
            drawCenteredWrappedMessage(
                    gui, font,
                    Component.translatable("ae2toolkit.ui.loading"),
                    bodyX + 8, bodyY, contentW - 16, bodyH,
                    DiagnosticTheme.TEXT_MUTED
            );
            renderScrollbar(gui, this.rightScrollRect, 0, 0.0, 0.0, false, mouseX, mouseY);
            return;
        }

        if (this.cpus.isEmpty()) {
            this.rightTotalContentH = 0;
            this.rightMaxScroll = 0.0;
            this.rightScrollOffset = 0.0;
            drawCenteredWrappedMessage(
                    gui, font,
                    Component.translatable("ae2toolkit.ui.craft.empty_cpus"),
                    bodyX + 8, bodyY, contentW - 16, bodyH,
                    DiagnosticTheme.TEXT_MUTED
            );
            renderScrollbar(gui, this.rightScrollRect, 0, 0.0, 0.0, false, mouseX, mouseY);
            return;
        }

        if (selected == null || !selected.busy()) {
            this.rightTotalContentH = 0;
            this.rightMaxScroll = 0.0;
            this.rightScrollOffset = 0.0;
            drawCenteredWrappedMessage(
                    gui, font,
                    Component.translatable("ae2toolkit.ui.craft.cpu_idle_hint"),
                    bodyX + 10, bodyY, contentW - 20, bodyH,
                    DiagnosticTheme.TEXT_MUTED
            );
            renderScrollbar(gui, this.rightScrollRect, 0, 0.0, 0.0, false, mouseX, mouseY);
            return;
        }

        List<Finding> findings = selected.findings();
        if (findings.isEmpty()) {
            this.rightTotalContentH = 0;
            this.rightMaxScroll = 0.0;
            this.rightScrollOffset = 0.0;
            drawCenteredWrappedMessage(
                    gui, font,
                    Component.translatable("ae2toolkit.ui.craft.no_findings"),
                    bodyX + 10, bodyY, contentW - 20, bodyH,
                    DiagnosticTheme.TEXT_SECONDARY
            );
            renderScrollbar(gui, this.rightScrollRect, 0, 0.0, 0.0, false, mouseX, mouseY);
            return;
        }

        // 动态计算所有诊断结论卡片高度
        int cardX = bodyX + FINDING_CARD_PAD_X;
        int cardW = Math.max(40, contentW - FINDING_CARD_PAD_X * 2);
        List<FindingCardLayout> layouts = new ArrayList<>(findings.size());
        int totalH = FINDING_LIST_PAD;
        for (int i = 0; i < findings.size(); i++) {
            FindingCardLayout layout = measureFindingCard(font, i, findings.get(i), cardW);
            layouts.add(layout);
            totalH += layout.totalHeight();
            if (i < findings.size() - 1) {
                totalH += FINDING_CARD_GAP;
            }
        }
        totalH += FINDING_LIST_PAD;

        this.rightTotalContentH = totalH;
        this.rightMaxScroll = Math.max(0.0, totalH - bodyH);
        this.rightScrollOffset = clamp(this.rightScrollOffset, 0.0, this.rightMaxScroll);

        int clipLeft = Math.max(bodyX, this.panelRect.x());
        int clipTop = Math.max(bodyY, this.panelRect.y());
        int clipRight = Math.min(bodyX + contentW, this.panelRect.x() + this.panelRect.w());
        int clipBottom = Math.min(bodyY + bodyH, this.panelRect.y() + this.panelRect.h());

        boolean mouseInBody = this.rightBodyRect.contains(mouseX, mouseY);

        if (clipRight > clipLeft && clipBottom > clipTop) {
            gui.enableScissor(clipLeft, clipTop, clipRight, clipBottom);
            try {
                int cursorY = bodyY + FINDING_LIST_PAD - (int) Math.round(this.rightScrollOffset);
                for (FindingCardLayout layout : layouts) {
                    int cardH = layout.totalHeight();
                    if (cursorY + cardH > clipTop && cursorY < clipBottom) {
                        renderFindingCard(gui, font, layout, cardX, cursorY, cardW, clipTop, clipBottom, mouseX, mouseY, mouseInBody);
                    }
                    cursorY += cardH + FINDING_CARD_GAP;
                }
            } finally {
                gui.disableScissor();
            }
        }

        renderScrollbar(gui, this.rightScrollRect, this.rightTotalContentH, this.rightScrollOffset, this.rightMaxScroll,
                this.dragTarget == DragTarget.RIGHT, mouseX, mouseY);
    }

    private void renderRightHeader(
            GuiGraphics gui,
            Font font,
            @Nullable CraftCpuSnapshot selected,
            int selectedIdx,
            int x,
            int y,
            int w,
            int headerH,
            int mouseX,
            int mouseY
    ) {
        gui.fill(x + 1, y + 1, x + w - 1, y + headerH, DiagnosticTheme.BG_HEADER);
        gui.fill(x + 1, y + headerH - 1, x + w - 1, y + headerH, DiagnosticTheme.BORDER_OUTER);

        // 右侧 [重新诊断] 自定义扁平按钮
        String btnText = Component.translatable("ae2toolkit.ui.craft.rediagnose").getString();
        int maxBtnW = Math.max(36, Math.min(76, w / 3));
        String clippedBtn = DiagnosticTheme.truncateToWidth(font, btnText, maxBtnW - 10);
        int btnW = Math.max(36, font.width(clippedBtn) + 10);
        int btnH = Math.min(18, Math.max(12, headerH - 8));
        int btnX = x + w - 5 - btnW;
        int btnY = y + (headerH - btnH) / 2;

        this.rediagnoseBtnRect = new Rect(btnX, btnY, btnW, btnH);
        this.rediagnoseBtnEnabled = selected != null;

        boolean btnHovered = this.rediagnoseBtnEnabled && this.rediagnoseBtnRect.contains(mouseX, mouseY);
        drawMiniButton(gui, font, clippedBtn, btnX, btnY, btnW, btnH, this.rediagnoseBtnEnabled, btnHovered, DiagnosticTheme.ACCENT_CYAN);

        if (btnHovered) {
            this.pendingTooltip = List.of(
                    Component.translatable("ae2toolkit.ui.craft.tooltip.rediagnose").withStyle(ChatFormatting.AQUA)
            );
        }

        int leftX = x + 6;
        int infoRight = btnX - 5;
        int infoAvailW = Math.max(16, infoRight - leftX);

        if (selected == null) {
            String placeholder = Component.translatable(
                    this.cpus.isEmpty() ? "ae2toolkit.ui.craft.empty_cpus" : "ae2toolkit.ui.craft.no_cpu_selected"
            ).getString();
            String clipped = DiagnosticTheme.truncateToWidth(font, placeholder, infoAvailW);
            gui.drawString(font, clipped, leftX, y + (headerH - font.lineHeight) / 2, DiagnosticTheme.TEXT_MUTED, false);
            return;
        }

        // 第 1 行：CPU 名称 + 可选降级徽章 / 卡单徽章
        int row1Y = y + 4;
        int nameLimitX = infoRight;

        if (selected.degraded()) {
            String degText = Component.translatable("ae2toolkit.ui.craft.degraded_badge").getString();
            String clippedDeg = DiagnosticTheme.truncateToWidth(font, degText, Math.max(24, infoAvailW / 2 - 6));
            int degW = font.width(clippedDeg) + 6;
            int degX = nameLimitX - degW;
            if (degX > leftX + 24) {
                DiagnosticTheme.drawBadge(gui, font, clippedDeg, degX, row1Y - 1, COLOR_BADGE_DEGRADED_BG, DiagnosticTheme.STATUS_WARN);
                if (mouseX >= degX && mouseX < degX + degW && mouseY >= row1Y - 1 && mouseY < row1Y + 10) {
                    this.pendingTooltip = List.of(
                            Component.translatable("ae2toolkit.ui.craft.tooltip.degraded").withStyle(ChatFormatting.YELLOW)
                    );
                }
                nameLimitX = degX - 4;
            }
        }

        String cpuName = resolveCpuDisplayName(selected, selectedIdx);
        String clippedName = DiagnosticTheme.truncateToWidth(font, cpuName, Math.max(12, nameLimitX - leftX));
        int nameColor = selected.stuck() ? DiagnosticTheme.STATUS_DANGER : DiagnosticTheme.TEXT_PRIMARY;
        gui.drawString(font, clippedName, leftX, row1Y + 1, nameColor, false);

        // 第 2 行：合成产物 + 进度 + 已耗时（或空闲规格）
        int row2Y = y + 19;
        if (selected.busy()) {
            int cursorX = leftX;
            ItemStack icon = getIconStack(selected.outputItemId());
            if (!icon.isEmpty()) {
                renderScaledItem(gui, icon, cursorX, row2Y - 2, 0.75F);
                cursorX += 14;
            }
            String detailLine = Component.translatable(
                    "ae2toolkit.ui.craft.detail.progress",
                    resolveOutputDisplayName(selected),
                    formatCount(selected.progress()),
                    formatCount(selected.totalItems()),
                    formatDuration(selected.elapsedSeconds())
            ).getString();
            String clippedDetail = DiagnosticTheme.truncateToWidth(font, detailLine, Math.max(10, infoRight - cursorX));
            gui.drawString(font, clippedDetail, cursorX, row2Y, DiagnosticTheme.TEXT_SECONDARY, false);
        } else {
            String idleLine = Component.translatable(
                    "ae2toolkit.ui.craft.detail.idle_specs",
                    formatStorageBytes(selected.storageBytes()),
                    selected.coProcessors()
            ).getString();
            String clippedIdle = DiagnosticTheme.truncateToWidth(font, idleLine, infoAvailW);
            gui.drawString(font, clippedIdle, leftX, row2Y, DiagnosticTheme.TEXT_MUTED, false);
        }
    }

    // ==================== 诊断结论卡片测量与渲染 ====================

    private FindingCardLayout measureFindingCard(Font font, int findingIndex, Finding finding, int cardW) {
        int innerW = Math.max(24, cardW - FINDING_STRIPE_W - 10);
        int lineH = font.lineHeight + 2;

        String severityLabel = Component.translatable(finding.severity().getTranslationKey()).getString();
        int severityBadgeW = font.width(severityLabel) + 6;

        boolean hasLocate = !finding.targets().isEmpty();
        String locateLabel = Component.translatable("ae2toolkit.ui.craft.locate").getString();
        int locateBtnW = hasLocate ? Math.max(30, font.width(locateLabel) + 10) : 0;

        Component titleComp = Component.translatable(finding.reason().getTitleKey()).withStyle(ChatFormatting.BOLD);
        int inlineAvailW = innerW - severityBadgeW - 4 - (hasLocate ? (locateBtnW + 4) : 0);
        boolean titleInline = inlineAvailW >= 48 && font.width(titleComp) <= inlineAvailW;

        List<FormattedCharSequence> titleLines = titleInline
                ? List.of(titleComp.getVisualOrderText())
                : font.split(titleComp, innerW);

        // 证据条目折行
        List<FormattedCharSequence> evidenceLines = new ArrayList<>();
        for (Map.Entry<String, String> entry : finding.evidence().entrySet()) {
            String key = entry.getKey() == null ? "" : entry.getKey();
            String val = entry.getValue() == null ? "" : entry.getValue();
            MutableComponent line = Component.literal("• " + key + ": ")
                    .withColor(COLOR_EVIDENCE_KEY & 0xFFFFFF)
                    .append(Component.literal(val).withColor(DiagnosticTheme.TEXT_PRIMARY & 0xFFFFFF));
            evidenceLines.addAll(font.split(line, innerW));
        }

        // 修复建议折行
        MutableComponent suggestionComp = Component.translatable("ae2toolkit.ui.craft.suggestion_prefix")
                .withColor(DiagnosticTheme.STATUS_WARN & 0xFFFFFF)
                .append(Component.translatable(finding.suggestionKey()).withColor(COLOR_SUGGESTION_TEXT & 0xFFFFFF));
        List<FormattedCharSequence> suggestionLines = font.split(suggestionComp, innerW);

        // 目标坐标摘要折行
        List<FormattedCharSequence> targetLines = List.of();
        if (hasLocate) {
            String summary = buildTargetSummaryLine(finding.targets());
            targetLines = font.split(Component.literal(summary), innerW);
        }

        int h = 5; // 顶边距
        h += 14;   // 严重程度徽章 + [定位] 行
        if (!titleInline) {
            h += 2 + titleLines.size() * lineH;
        }
        h += 4; // 分隔间距
        if (!evidenceLines.isEmpty()) {
            h += evidenceLines.size() * lineH + 3;
        }
        if (!suggestionLines.isEmpty()) {
            h += suggestionLines.size() * lineH + 2;
        }
        if (!targetLines.isEmpty()) {
            h += 2 + targetLines.size() * lineH;
        }
        h += 4; // 底边距

        return new FindingCardLayout(
                findingIndex,
                finding,
                severityLabel,
                severityBadgeW,
                hasLocate,
                locateLabel,
                locateBtnW,
                titleInline,
                titleLines,
                evidenceLines,
                suggestionLines,
                targetLines,
                h
        );
    }

    private void renderFindingCard(
            GuiGraphics gui,
            Font font,
            FindingCardLayout layout,
            int cardX,
            int cardY,
            int cardW,
            int clipTop,
            int clipBottom,
            int mouseX,
            int mouseY,
            boolean mouseInBody
    ) {
        int cardH = layout.totalHeight();
        int severityColor = layout.finding().severity().getColorArgb();
        int lineH = font.lineHeight + 2;

        boolean cardHovered = mouseInBody
                && mouseX >= cardX && mouseX < cardX + cardW
                && mouseY >= Math.max(cardY, clipTop) && mouseY < Math.min(cardY + cardH, clipBottom);

        DiagnosticTheme.drawPanel(
                gui, cardX, cardY, cardW, cardH,
                cardHovered ? COLOR_FINDING_CARD_HOVER : COLOR_FINDING_CARD_BG,
                cardHovered ? DiagnosticTheme.BORDER_OUTER : DiagnosticTheme.BORDER_INNER
        );

        // 左侧 3px 严重程度竖条
        gui.fill(cardX, cardY, cardX + FINDING_STRIPE_W, cardY + cardH, severityColor);

        int innerX = cardX + FINDING_STRIPE_W + 5;
        int innerRight = cardX + cardW - 5;
        int y = cardY + 5;

        // 严重程度徽章
        int sevBg = tintDarkBackground(severityColor, 0.24F);
        DiagnosticTheme.drawBadge(gui, font, layout.severityLabel(), innerX, y + 1, sevBg, severityColor);

        // 右侧 [定位] 按钮
        if (layout.hasLocateBtn()) {
            int btnW = layout.locateBtnW();
            int btnH = 13;
            int btnX = innerRight - btnW;
            int btnY = y;

            int visTop = Math.max(btnY, clipTop);
            int visBottom = Math.min(btnY + btnH, clipBottom);
            Rect hitRect = new Rect(btnX, visTop, btnW, Math.max(0, visBottom - visTop));
            this.locateBtnHits.add(new LocateBtnHit(layout.findingIndex(), layout.finding(), hitRect));

            boolean btnHovered = mouseInBody && hitRect.contains(mouseX, mouseY);
            drawMiniButton(gui, font, layout.locateLabel(), btnX, btnY, btnW, btnH, true, btnHovered, DiagnosticTheme.ACCENT_CYAN);

            if (btnHovered) {
                this.pendingTooltip = buildTargetsTooltip(layout.finding().targets(), true);
            }
        }

        // 原因标题（单行并排或自动换行）
        if (layout.titleInline()) {
            int titleX = innerX + layout.severityBadgeW() + 4;
            gui.drawString(font, layout.titleLines().get(0), titleX, y + 3, DiagnosticTheme.TEXT_PRIMARY, false);
            y += 14;
        } else {
            y += 16;
            for (FormattedCharSequence seq : layout.titleLines()) {
                gui.drawString(font, seq, innerX, y, DiagnosticTheme.TEXT_PRIMARY, false);
                y += lineH;
            }
        }

        // 细分隔线
        gui.fill(innerX, y + 1, innerRight, y + 2, DiagnosticTheme.BORDER_INNER);
        y += 4;

        // 证据区
        if (!layout.evidenceLines().isEmpty()) {
            for (FormattedCharSequence seq : layout.evidenceLines()) {
                gui.drawString(font, seq, innerX, y, DiagnosticTheme.TEXT_SECONDARY, false);
                y += lineH;
            }
            y += 3;
        }

        // 建议区
        if (!layout.suggestionLines().isEmpty()) {
            for (FormattedCharSequence seq : layout.suggestionLines()) {
                gui.drawString(font, seq, innerX, y, COLOR_SUGGESTION_TEXT, false);
                y += lineH;
            }
            y += 2;
        }

        // 底部目标坐标摘要
        if (!layout.targetLines().isEmpty()) {
            y += 2;
            int targetsStartY = y;
            for (FormattedCharSequence seq : layout.targetLines()) {
                gui.drawString(font, seq, innerX, y, DiagnosticTheme.TEXT_MUTED, false);
                y += lineH;
            }
            if (mouseInBody
                    && this.pendingTooltip == null
                    && mouseX >= innerX && mouseX < innerRight
                    && mouseY >= Math.max(targetsStartY, clipTop)
                    && mouseY < Math.min(y, clipBottom)) {
                this.pendingTooltip = buildTargetsTooltip(layout.finding().targets(), false);
            }
        }
    }

    // ==================== 滚动条与通用绘制辅助 ====================

    private void renderScrollbar(
            GuiGraphics gui,
            Rect track,
            int totalContentH,
            double scrollOffset,
            double maxScroll,
            boolean dragging,
            int mouseX,
            int mouseY
    ) {
        if (track.w() <= 0 || track.h() <= 0) {
            return;
        }
        gui.fill(track.x(), track.y(), track.x() + track.w(), track.y() + track.h(), DiagnosticTheme.SCROLL_TRACK);
        if (maxScroll <= 0.0 || totalContentH <= 0) {
            return;
        }

        int thumbH = Math.max(14, (int) Math.round((double) track.h() * track.h() / totalContentH));
        int thumbRange = Math.max(1, track.h() - thumbH);
        int thumbY = track.y() + (int) Math.round((scrollOffset / maxScroll) * thumbRange);

        boolean hovered = dragging
                || (mouseX >= track.x() - 1 && mouseX <= track.x() + track.w() + 1
                && mouseY >= thumbY && mouseY <= thumbY + thumbH);
        gui.fill(
                track.x(), thumbY,
                track.x() + track.w(), thumbY + thumbH,
                hovered ? DiagnosticTheme.SCROLL_THUMB_HOVER : DiagnosticTheme.SCROLL_THUMB
        );
    }

    private void startScrollbarDrag(DragTarget target, Rect track, int totalContentH, double maxScroll, double mouseY) {
        int thumbH = Math.max(14, (int) Math.round((double) track.h() * track.h() / Math.max(1, totalContentH)));
        int thumbRange = Math.max(1, track.h() - thumbH);
        double currentScroll = (target == DragTarget.LEFT) ? this.leftScrollOffset : this.rightScrollOffset;
        int thumbY = track.y() + (int) Math.round((currentScroll / maxScroll) * thumbRange);

        if (mouseY < thumbY || mouseY > thumbY + thumbH) {
            double ratio = (mouseY - track.y() - thumbH / 2.0) / thumbRange;
            currentScroll = clamp(ratio * maxScroll, 0.0, maxScroll);
            if (target == DragTarget.LEFT) {
                this.leftScrollOffset = currentScroll;
            } else {
                this.rightScrollOffset = currentScroll;
            }
        }

        this.dragTarget = target;
        this.dragStartMouseY = mouseY;
        this.dragStartScroll = currentScroll;
    }

    private double computeDraggedScroll(Rect track, int totalContentH, double maxScroll, double mouseY) {
        if (maxScroll <= 0.0 || track.h() <= 0) {
            return 0.0;
        }
        int thumbH = Math.max(14, (int) Math.round((double) track.h() * track.h() / Math.max(1, totalContentH)));
        int thumbRange = Math.max(1, track.h() - thumbH);
        double delta = ((mouseY - this.dragStartMouseY) / thumbRange) * maxScroll;
        return clamp(this.dragStartScroll + delta, 0.0, maxScroll);
    }

    private static boolean isInScrollbarHitArea(Rect track, double mouseX, double mouseY) {
        return track.w() > 0 && track.h() > 0
                && mouseX >= track.x() - 1 && mouseX <= track.x() + track.w() + 1
                && mouseY >= track.y() && mouseY < track.y() + track.h();
    }

    private static void drawMiniButton(
            GuiGraphics gui,
            Font font,
            String label,
            int x,
            int y,
            int w,
            int h,
            boolean enabled,
            boolean hovered,
            int accentColor
    ) {
        int bg;
        int border;
        int fg;
        if (!enabled) {
            bg = DiagnosticTheme.BTN_BG_DISABLED;
            border = DiagnosticTheme.BORDER_INNER;
            fg = DiagnosticTheme.TEXT_MUTED;
        } else if (hovered) {
            bg = DiagnosticTheme.BTN_BG_HOVER;
            border = accentColor;
            fg = DiagnosticTheme.TEXT_PRIMARY;
        } else {
            bg = DiagnosticTheme.BTN_BG;
            border = DiagnosticTheme.BORDER_OUTER;
            fg = DiagnosticTheme.TEXT_SECONDARY;
        }
        DiagnosticTheme.drawPanel(gui, x, y, w, h, bg, border);
        if (enabled && hovered) {
            gui.fill(x + 1, y + 1, x + 3, y + h - 1, accentColor);
        }
        String clipped = DiagnosticTheme.truncateToWidth(font, label, Math.max(4, w - 6));
        int textX = x + (w - font.width(clipped)) / 2;
        int textY = y + (h - font.lineHeight) / 2 + 1;
        gui.drawString(font, clipped, textX, textY, fg, false);
    }

    private static void drawCenteredWrappedMessage(
            GuiGraphics gui,
            Font font,
            Component message,
            int x,
            int y,
            int maxW,
            int areaH,
            int color
    ) {
        if (maxW <= 8 || areaH <= 8) {
            return;
        }
        List<FormattedCharSequence> lines = font.split(message, maxW);
        int lineH = font.lineHeight + 2;
        int totalH = lines.size() * lineH - 2;
        int startY = y + Math.max(4, (areaH - totalH) / 2);
        for (int i = 0; i < lines.size(); i++) {
            FormattedCharSequence seq = lines.get(i);
            int lineW = font.width(seq);
            int lineX = x + Math.max(0, (maxW - lineW) / 2);
            gui.drawString(font, seq, lineX, startY + i * lineH, color, false);
        }
    }

    private static void renderScaledItem(GuiGraphics gui, ItemStack stack, int x, int y, float scale) {
        gui.pose().pushPose();
        gui.pose().translate(x, y, 0.0F);
        gui.pose().scale(scale, scale, 1.0F);
        gui.renderItem(stack, 0, 0);
        gui.pose().popPose();
    }

    // ==================== Tooltip 构建 ====================

    private List<Component> buildCpuTooltip(CraftCpuSnapshot cpu, int index) {
        List<Component> tips = new ArrayList<>();
        tips.add(Component.literal(resolveCpuDisplayName(cpu, index)).withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD));
        tips.add(Component.translatable(
                "ae2toolkit.ui.craft.detail.idle_specs",
                formatStorageBytes(cpu.storageBytes()),
                cpu.coProcessors()
        ).withStyle(ChatFormatting.GRAY));

        if (cpu.busy()) {
            tips.add(Component.translatable(
                    "ae2toolkit.ui.craft.detail.progress",
                    resolveOutputDisplayName(cpu),
                    formatCount(cpu.progress()),
                    formatCount(cpu.totalItems()),
                    formatDuration(cpu.elapsedSeconds())
            ).withStyle(ChatFormatting.AQUA));

            if (cpu.stuck()) {
                tips.add(Component.translatable(
                        "ae2toolkit.ui.craft.tooltip.stuck_info",
                        cpu.stuckSeconds(),
                        cpu.findings().size()
                ).withStyle(ChatFormatting.RED));
            }
        } else {
            tips.add(Component.translatable("ae2toolkit.ui.craft.status.idle").withStyle(ChatFormatting.DARK_GRAY));
        }

        if (cpu.degraded()) {
            tips.add(Component.translatable("ae2toolkit.ui.craft.tooltip.degraded").withStyle(ChatFormatting.YELLOW));
        }
        return tips;
    }

    private List<Component> buildTargetsTooltip(List<LocateTarget> targets, boolean includeClickHint) {
        List<Component> tips = new ArrayList<>();
        tips.add(Component.translatable("ae2toolkit.ui.craft.tooltip.targets_title", targets.size())
                .withStyle(ChatFormatting.AQUA));
        int shown = Math.min(6, targets.size());
        for (int i = 0; i < shown; i++) {
            LocateTarget t = targets.get(i);
            String label = (t.label() == null || t.label().isBlank()) ? "#" + (i + 1) : t.label();
            String coords = formatTargetCoords(t);
            if (t.linkToPos() != null) {
                String linkSuffix = (t.linkToLabel() != null && !t.linkToLabel().isBlank())
                        ? (" " + t.linkToLabel())
                        : "";
                tips.add(Component.literal("• " + label + ": " + coords + " → " + formatPos(t.linkToPos()) + linkSuffix)
                        .withStyle(ChatFormatting.GRAY));
            } else {
                tips.add(Component.literal("• " + label + ": " + coords).withStyle(ChatFormatting.GRAY));
            }
        }
        if (targets.size() > shown) {
            tips.add(Component.translatable("ae2toolkit.ui.craft.tooltip.targets_more", targets.size() - shown)
                    .withStyle(ChatFormatting.DARK_GRAY));
        }
        if (includeClickHint) {
            tips.add(Component.translatable("ae2toolkit.ui.craft.tooltip.click_locate")
                    .withStyle(ChatFormatting.DARK_GRAY, ChatFormatting.ITALIC));
        }
        return tips;
    }

    // ==================== 数据查找与格式化 ====================

    private int findCpuIndex(String cpuKey) {
        if (cpuKey == null || cpuKey.isBlank()) {
            return -1;
        }
        for (int i = 0; i < this.cpus.size(); i++) {
            if (cpuKey.equals(this.cpus.get(i).cpuKey())) {
                return i;
            }
        }
        return -1;
    }

    private static String pickDefaultCpuKey(List<CraftCpuSnapshot> list) {
        if (list.isEmpty()) {
            return "";
        }
        for (CraftCpuSnapshot cpu : list) {
            if (cpu.stuck()) {
                return cpu.cpuKey();
            }
        }
        for (CraftCpuSnapshot cpu : list) {
            if (cpu.busy()) {
                return cpu.cpuKey();
            }
        }
        return list.get(0).cpuKey();
    }

    private static int computeLeftTotalContentHeight(int cpuCount) {
        if (cpuCount <= 0) {
            return 0;
        }
        return CPU_LIST_PAD * 2 + cpuCount * CPU_CARD_H + (cpuCount - 1) * CPU_CARD_GAP;
    }

    private ItemStack getIconStack(@Nullable ResourceLocation itemId) {
        if (itemId == null) {
            return ItemStack.EMPTY;
        }
        return this.iconCache.computeIfAbsent(itemId, id -> {
            Item item = BuiltInRegistries.ITEM.get(id);
            return (item != null && item != Items.AIR) ? new ItemStack(item) : ItemStack.EMPTY;
        });
    }

    private static String resolveCpuDisplayName(CraftCpuSnapshot cpu, int index) {
        if (!cpu.cpuName().isBlank()) {
            return cpu.cpuName();
        }
        return Component.translatable("ae2toolkit.ui.craft.cpu_unnamed", index + 1).getString();
    }

    private static String resolveOutputDisplayName(CraftCpuSnapshot cpu) {
        if (!cpu.outputCustomLabel().isBlank()) {
            return cpu.outputCustomLabel();
        }
        if (!cpu.outputNameKey().isBlank()) {
            return Component.translatable(cpu.outputNameKey()).getString();
        }
        return cpu.outputItemId() != null ? cpu.outputItemId().toString() : "?";
    }

    private static String buildTargetSummaryLine(List<LocateTarget> targets) {
        LocateTarget first = targets.get(0);
        String primary = formatTargetCoords(first);
        if (first.linkToPos() != null) {
            primary = primary + " → " + formatPos(first.linkToPos());
        }
        if (targets.size() > 1) {
            return Component.translatable("ae2toolkit.ui.craft.targets_summary_multi", primary, targets.size() - 1).getString();
        }
        return Component.translatable("ae2toolkit.ui.craft.targets_summary_single", primary).getString();
    }

    private static String formatTargetCoords(LocateTarget target) {
        String pos = formatPos(target.pos());
        ResourceLocation dim = target.dimension();
        if (dim != null && !("minecraft".equals(dim.getNamespace()) && "overworld".equals(dim.getPath()))) {
            return DiagnosticTheme.formatDimensionShort(dim) + " " + pos;
        }
        return pos;
    }

    private static String formatPos(BlockPos pos) {
        return "(" + pos.getX() + ", " + pos.getY() + ", " + pos.getZ() + ")";
    }

    private static String formatStorageBytes(long bytes) {
        long safe = Math.max(0L, bytes);
        if (safe >= 1_048_576L) {
            return (safe % 1_048_576L == 0L)
                    ? (safe / 1_048_576L) + "M"
                    : String.format(Locale.ROOT, "%.1fM", safe / 1_048_576.0);
        }
        if (safe >= 1024L) {
            return (safe % 1024L == 0L)
                    ? (safe / 1024L) + "K"
                    : String.format(Locale.ROOT, "%.1fK", safe / 1024.0);
        }
        return safe + "B";
    }

    private static String formatCount(long count) {
        long abs = Math.abs(count);
        if (abs >= 1_000_000L) {
            return String.format(Locale.ROOT, "%.1fM", count / 1_000_000.0);
        }
        if (abs >= 10_000L) {
            return String.format(Locale.ROOT, "%.1fk", count / 1_000.0);
        }
        return Long.toString(count);
    }

    private static String formatDuration(long seconds) {
        long s = Math.max(0L, seconds);
        if (s >= 3600L) {
            return String.format(Locale.ROOT, "%dh%02dm", s / 3600L, (s % 3600L) / 60L);
        }
        if (s >= 60L) {
            return String.format(Locale.ROOT, "%dm%02ds", s / 60L, s % 60L);
        }
        return s + "s";
    }

    private static int tintDarkBackground(int argb, float factor) {
        int baseR = 0x17;
        int baseG = 0x1D;
        int baseB = 0x28;
        int r = (argb >> 16) & 0xFF;
        int g = (argb >> 8) & 0xFF;
        int b = argb & 0xFF;
        int outR = Math.min(255, (int) (baseR + (r - baseR) * factor));
        int outG = Math.min(255, (int) (baseG + (g - baseG) * factor));
        int outB = Math.min(255, (int) (baseB + (b - baseB) * factor));
        return 0xFF000000 | (outR << 16) | (outG << 8) | outB;
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }
}
