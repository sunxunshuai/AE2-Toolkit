package com.ae2toolkit.client.screen;

import com.ae2toolkit.module.p2p.P2PEndpointSnapshot;
import com.ae2toolkit.module.p2p.P2PGroupSnapshot;
import com.ae2toolkit.module.p2p.P2PIssue;
import com.ae2toolkit.module.p2p.P2PType;
import com.ae2toolkit.network.P2PActionPayload;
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
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/**
 * P2P 隧道管理子面板控制器（宿主于 {@link DiagnosticScreen} 的 {@code P2P} 标签页）。
 * <p>
 * 顶部提供搜索、类型筛选与「仅问题」过滤栏；下方采用左右分栏布局（左侧按频段分组列表 +
 * 右侧选中频段的连线预览、问题状态、内联改名与输入/输出端点明细），支持双侧独立滚动条与严格
 * scissor 裁剪，兼容 GUI Scale 2 / 3 / 4。
 */
public class P2PTabRenderer {
    private static final int FILTER_BAR_H = 20;
    private static final int FILTER_BAR_GAP = 4;
    private static final int PANE_GAP = 4;

    private static final int LEFT_HEADER_H = 18;
    private static final int RIGHT_HEADER_H = 36;
    private static final int RENAME_BAR_H = 22;
    private static final int SCROLLBAR_W = 5;

    private static final int GROUP_CARD_H = 34;
    private static final int GROUP_CARD_GAP = 2;
    private static final int GROUP_LIST_PAD = 2;

    private static final int SECTION_HEADER_H = 15;
    private static final int WARN_BOX_H = 22;
    private static final int ENDPOINT_CARD_H = 48;
    private static final int ENDPOINT_CARD_GAP = 3;
    private static final int ENDPOINT_LIST_PAD = 4;
    private static final int ENDPOINT_CARD_PAD_X = 4;
    private static final int ENDPOINT_STRIPE_W = 3;

    private static final int SEARCH_MAX_LENGTH = 64;
    private static final int COLOR_PROBLEM_SELECTED = 0xFF2A2A2A;
    private static final int COLOR_CARD_BG = 0xFF121212;
    private static final int COLOR_CARD_HOVER = 0xFF1E1E1E;
    private static final int COLOR_BADGE_DANGER_BG = 0xFF343434;
    private static final int COLOR_BADGE_WARN_BG = 0xFF242424;
    private static final int COLOR_BADGE_OK_BG = 0xFF1A1A1A;

    private final int gridId;
    private final Consumer<Component> toastCallback;

    private List<P2PGroupSnapshot> allGroups = List.of();
    private List<P2PGroupSnapshot> filteredGroups = List.of();
    private boolean snapshotReceived = false;
    private @Nullable GroupKey selectedKey = null;

    // 筛选状态
    private String searchQuery = "";
    private int searchCursor = 0;
    private @Nullable P2PType typeFilter = null;
    private boolean issuesOnly = false;

    // 文本焦点与内联改名状态
    private FocusMode focusMode = FocusMode.NONE;
    private @Nullable RenameTarget activeRename = null;
    private String renameBuffer = "";
    private int renameCursor = 0;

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
    private Rect searchBoxRect = Rect.EMPTY;
    private Rect searchClearRect = Rect.EMPTY;
    private Rect typeFilterBtnRect = Rect.EMPTY;
    private Rect issuesOnlyBtnRect = Rect.EMPTY;

    private Rect leftPaneRect = Rect.EMPTY;
    private Rect leftBodyRect = Rect.EMPTY;
    private Rect leftScrollRect = Rect.EMPTY;

    private Rect rightPaneRect = Rect.EMPTY;
    private Rect rightBodyRect = Rect.EMPTY;
    private Rect rightScrollRect = Rect.EMPTY;

    private Rect previewLinksBtnRect = Rect.EMPTY;
    private boolean previewLinksBtnEnabled = false;
    private Rect renameFreqBtnRect = Rect.EMPTY;
    private boolean renameFreqBtnEnabled = false;

    private Rect renameInputRect = Rect.EMPTY;
    private Rect renameConfirmBtnRect = Rect.EMPTY;
    private Rect renameCancelBtnRect = Rect.EMPTY;

    private final List<GroupCardHit> groupCardHits = new ArrayList<>();
    private final List<EndpointBtnHit> endpointBtnHits = new ArrayList<>();

    // 图标缓存（按 ResourceLocation 复用，避免每帧分配 ItemStack）
    private final Map<ResourceLocation, ItemStack> iconCache = new HashMap<>();

    // 延迟到主渲染与 scissor 之后的 Tooltip
    private @Nullable List<Component> pendingTooltip;

    private enum DragTarget {
        NONE,
        LEFT,
        RIGHT
    }

    private enum FocusMode {
        NONE,
        SEARCH,
        RENAME
    }

    private enum RenameKind {
        FREQUENCY,
        ENDPOINT
    }

    private enum EndpointActionKind {
        RENAME,
        LOCATE
    }

    private record GroupKey(short frequency, P2PType type) {
        static GroupKey of(P2PGroupSnapshot group) {
            return new GroupKey(group.frequency(), group.p2pType());
        }
    }

    private record RenameTarget(
            RenameKind kind,
            short frequency,
            @Nullable ResourceLocation dimension,
            @Nullable BlockPos pos,
            @Nullable Direction side,
            String targetLabel
    ) {
    }

    private record Rect(int x, int y, int w, int h) {
        static final Rect EMPTY = new Rect(0, 0, 0, 0);

        boolean contains(double px, double py) {
            return w > 0 && h > 0 && px >= x && px < x + w && py >= y && py < y + h;
        }
    }

    private record GroupCardHit(GroupKey key, Rect rect) {
    }

    private record EndpointBtnHit(
            EndpointActionKind kind,
            short frequency,
            P2PEndpointSnapshot endpoint,
            String displayLabel,
            Rect rect
    ) {
    }

    /**
     * 创建 P2P 面板子控制器。
     *
     * @param gridId        当前诊断网络 ID
     * @param toastCallback 宿主界面的底部 Toast 回调（可为空）
     */
    public P2PTabRenderer(int gridId, @Nullable Consumer<Component> toastCallback) {
        this.gridId = gridId;
        this.toastCallback = toastCallback != null ? toastCallback : msg -> { };
    }

    /**
     * 客户端收到最新 P2P 频段分组快照时调用，保留当前选中项（若仍存在）并裁剪滚动偏移。
     */
    public void onSnapshotUpdated(List<P2PGroupSnapshot> groups) {
        this.allGroups = groups == null ? List.of() : List.copyOf(groups);
        this.snapshotReceived = true;
        rebuildFilteredGroups(false);

        // 若正在改名的频段已从网络中消失，则关闭内联改名条
        if (this.activeRename != null && !containsFrequency(this.allGroups, this.activeRename.frequency())) {
            cancelRename();
        }
    }

    /**
     * 当前是否处于文本输入状态（搜索框或内联改名输入框），用于阻止宿主界面快捷键误触发。
     */
    public boolean isEditingText() {
        return this.focusMode == FocusMode.SEARCH || this.focusMode == FocusMode.RENAME;
    }

    /**
     * 在给定矩形区域 {@code [x, y, x + width, y + height]} 内渲染 P2P 面板。
     */
    public void render(GuiGraphics gui, Font font, int x, int y, int width, int height, int mouseX, int mouseY) {
        this.pendingTooltip = null;
        this.groupCardHits.clear();
        this.endpointBtnHits.clear();
        this.searchBoxRect = Rect.EMPTY;
        this.searchClearRect = Rect.EMPTY;
        this.typeFilterBtnRect = Rect.EMPTY;
        this.issuesOnlyBtnRect = Rect.EMPTY;
        this.previewLinksBtnRect = Rect.EMPTY;
        this.previewLinksBtnEnabled = false;
        this.renameFreqBtnRect = Rect.EMPTY;
        this.renameFreqBtnEnabled = false;
        this.renameInputRect = Rect.EMPTY;
        this.renameConfirmBtnRect = Rect.EMPTY;
        this.renameCancelBtnRect = Rect.EMPTY;

        if (width <= 0 || height <= 0) {
            this.panelRect = Rect.EMPTY;
            return;
        }

        this.panelRect = new Rect(x, y, width, height);

        gui.enableScissor(x, y, x + width, y + height);
        try {
            // 1. 顶部筛选栏
            int filterH = Math.min(FILTER_BAR_H, height);
            renderFilterBar(gui, font, x, y, width, filterH, mouseX, mouseY);

            // 2. 下方左右分栏
            int splitY = y + filterH + FILTER_BAR_GAP;
            int splitH = Math.max(0, height - filterH - FILTER_BAR_GAP);
            if (splitH <= 0) {
                this.leftPaneRect = Rect.EMPTY;
                this.rightPaneRect = Rect.EMPTY;
                return;
            }

            int leftW = Math.max(115, Math.min(200, (int) (width * 0.42)));
            if (leftW > width) {
                leftW = width;
            }
            int rightW = Math.max(0, width - leftW - PANE_GAP);
            int leftX = x;
            int rightX = x + leftW + PANE_GAP;

            this.leftPaneRect = new Rect(leftX, splitY, leftW, splitH);
            this.rightPaneRect = new Rect(rightX, splitY, rightW, splitH);

            renderLeftPane(gui, font, leftX, splitY, leftW, splitH, mouseX, mouseY);
            if (rightW > 0) {
                renderRightPane(gui, font, rightX, splitY, rightW, splitH, mouseX, mouseY);
            }
        } finally {
            gui.disableScissor();
        }
    }

    /**
     * 在主渲染与 scissor 结束后调用，绘制悬停提示框。
     */
    public void renderTooltips(GuiGraphics gui, Font font, int mouseX, int mouseY) {
        if (this.pendingTooltip != null && !this.pendingTooltip.isEmpty()) {
            gui.renderComponentTooltip(font, this.pendingTooltip, mouseX, mouseY);
        }
    }

    /**
     * 处理鼠标点击（筛选栏、类型循环、左右列表卡片、滚动条、操作按钮、内联改名条）。
     */
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (!this.panelRect.contains(mouseX, mouseY)) {
            if (this.focusMode == FocusMode.SEARCH) {
                this.focusMode = FocusMode.NONE;
            }
            return false;
        }

        // 1. 类型筛选按钮（支持左键正向循环、右键反向循环）
        if ((button == 0 || button == 1) && this.typeFilterBtnRect.contains(mouseX, mouseY)) {
            cycleTypeFilter(button == 0);
            DiagnosticTheme.playClickSound();
            if (this.focusMode == FocusMode.SEARCH) {
                this.focusMode = FocusMode.NONE;
            }
            return true;
        }

        if (button != 0) {
            return false;
        }

        // 2. 搜索框清除按钮
        if (this.searchClearRect.contains(mouseX, mouseY)) {
            this.searchQuery = "";
            this.searchCursor = 0;
            this.focusMode = FocusMode.SEARCH;
            rebuildFilteredGroups(true);
            DiagnosticTheme.playClickSound();
            return true;
        }

        // 3. 搜索输入框聚焦
        if (this.searchBoxRect.contains(mouseX, mouseY)) {
            this.focusMode = FocusMode.SEARCH;
            this.searchCursor = this.searchQuery.length();
            return true;
        }

        // 4. 仅问题开关按钮
        if (this.issuesOnlyBtnRect.contains(mouseX, mouseY)) {
            this.issuesOnly = !this.issuesOnly;
            rebuildFilteredGroups(true);
            DiagnosticTheme.playClickSound();
            if (this.focusMode == FocusMode.SEARCH) {
                this.focusMode = FocusMode.NONE;
            }
            return true;
        }

        // 5. 内联改名条控件（优先级高于列表与标题按钮）
        if (this.activeRename != null) {
            if (this.renameConfirmBtnRect.contains(mouseX, mouseY)) {
                submitRename();
                return true;
            }
            if (this.renameCancelBtnRect.contains(mouseX, mouseY)) {
                cancelRename();
                DiagnosticTheme.playClickSound();
                return true;
            }
            if (this.renameInputRect.contains(mouseX, mouseY)) {
                this.focusMode = FocusMode.RENAME;
                this.renameCursor = this.renameBuffer.length();
                return true;
            }
        }

        // 点击其他区域时释放搜索焦点
        if (this.focusMode == FocusMode.SEARCH) {
            this.focusMode = FocusMode.NONE;
        }

        // 6. 右侧标题操作按钮：[预览连线] / [改名]
        if (this.previewLinksBtnEnabled && this.previewLinksBtnRect.contains(mouseX, mouseY)) {
            P2PGroupSnapshot selected = getSelectedGroup();
            if (selected != null) {
                PacketDistributor.sendToServer(P2PActionPayload.previewLinks(this.gridId, selected.frequency()));
                DiagnosticTheme.playClickSound();
                this.toastCallback.accept(Component.translatable(
                        "ae2toolkit.ui.p2p.toast.previewing",
                        selected.frequencyHex()
                ));
                return true;
            }
        }

        if (this.renameFreqBtnEnabled && this.renameFreqBtnRect.contains(mouseX, mouseY)) {
            P2PGroupSnapshot selected = getSelectedGroup();
            if (selected != null && selected.input() != null) {
                openFrequencyRename(selected);
                DiagnosticTheme.playClickSound();
                return true;
            }
        }

        // 7. 左侧滚动条拖拽
        if (this.leftMaxScroll > 0.0 && isInScrollbarHitArea(this.leftScrollRect, mouseX, mouseY)) {
            startScrollbarDrag(DragTarget.LEFT, this.leftScrollRect, this.leftTotalContentH, this.leftMaxScroll, mouseY);
            return true;
        }

        // 8. 右侧滚动条拖拽
        if (this.rightMaxScroll > 0.0 && isInScrollbarHitArea(this.rightScrollRect, mouseX, mouseY)) {
            startScrollbarDrag(DragTarget.RIGHT, this.rightScrollRect, this.rightTotalContentH, this.rightMaxScroll, mouseY);
            return true;
        }

        // 9. 左侧频段分组卡片点击
        if (this.leftBodyRect.contains(mouseX, mouseY)) {
            for (GroupCardHit hit : this.groupCardHits) {
                if (hit.rect().contains(mouseX, mouseY)) {
                    if (!Objects.equals(this.selectedKey, hit.key())) {
                        this.selectedKey = hit.key();
                        this.rightScrollOffset = 0.0;
                        cancelRename();
                    }
                    DiagnosticTheme.playClickSound();
                    return true;
                }
            }
        }

        // 10. 右侧端点卡片按钮（[改名] / [定位]）
        if (this.rightBodyRect.contains(mouseX, mouseY)) {
            for (EndpointBtnHit hit : this.endpointBtnHits) {
                if (hit.rect().contains(mouseX, mouseY)) {
                    if (hit.kind() == EndpointActionKind.RENAME) {
                        openEndpointRename(hit.frequency(), hit.endpoint(), hit.displayLabel());
                        DiagnosticTheme.playClickSound();
                    } else {
                        P2PEndpointSnapshot ep = hit.endpoint();
                        PacketDistributor.sendToServer(P2PActionPayload.locateEndpoint(
                                this.gridId,
                                hit.frequency(),
                                ep.dimension(),
                                ep.pos(),
                                ep.side()
                        ));
                        DiagnosticTheme.playClickSound();
                        String coords = ep.pos().getX() + ", " + ep.pos().getY() + ", " + ep.pos().getZ();
                        this.toastCallback.accept(Component.translatable(
                                "ae2toolkit.ui.p2p.toast.locating",
                                hit.displayLabel(),
                                coords
                        ));
                    }
                    return true;
                }
            }
        }

        return false;
    }

    /**
     * 处理滚轮滚动（左右分栏独立响应）。
     */
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollY) {
        if (this.leftPaneRect.contains(mouseX, mouseY) && this.leftMaxScroll > 0.0) {
            double step = (GROUP_CARD_H + GROUP_CARD_GAP) * 1.25;
            this.leftScrollOffset = clamp(this.leftScrollOffset - scrollY * step, 0.0, this.leftMaxScroll);
            return true;
        }
        if (this.rightPaneRect.contains(mouseX, mouseY) && this.rightMaxScroll > 0.0) {
            double step = 30.0;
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

    /**
     * 处理键盘控制键（搜索框与内联改名输入框的 Backspace / Delete / 左右方向 / Home / End / Enter / Escape）。
     */
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (this.focusMode == FocusMode.NONE) {
            return false;
        }

        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            if (this.focusMode == FocusMode.RENAME) {
                cancelRename();
            } else {
                this.focusMode = FocusMode.NONE;
            }
            return true;
        }

        if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
            if (this.focusMode == FocusMode.RENAME) {
                submitRename();
            } else {
                this.focusMode = FocusMode.NONE;
            }
            return true;
        }

        if (this.focusMode == FocusMode.SEARCH) {
            return handleTextEditKey(keyCode, true);
        }
        if (this.focusMode == FocusMode.RENAME) {
            return handleTextEditKey(keyCode, false);
        }
        return false;
    }

    /**
     * 处理字符输入（写入当前聚焦的搜索框或内联改名输入框）。
     */
    public boolean charTyped(char codePoint, int modifiers) {
        if (this.focusMode == FocusMode.NONE) {
            return false;
        }
        if (!isAllowedInputChar(codePoint)) {
            return true;
        }

        if (this.focusMode == FocusMode.SEARCH) {
            if (this.searchQuery.length() < SEARCH_MAX_LENGTH) {
                int pos = clampInt(this.searchCursor, 0, this.searchQuery.length());
                this.searchQuery = this.searchQuery.substring(0, pos) + codePoint + this.searchQuery.substring(pos);
                this.searchCursor = pos + 1;
                rebuildFilteredGroups(true);
            }
            return true;
        }

        if (this.focusMode == FocusMode.RENAME) {
            if (this.renameBuffer.length() < P2PActionPayload.MAX_NAME_LENGTH) {
                int pos = clampInt(this.renameCursor, 0, this.renameBuffer.length());
                this.renameBuffer = this.renameBuffer.substring(0, pos) + codePoint + this.renameBuffer.substring(pos);
                this.renameCursor = pos + 1;
            }
            return true;
        }
        return false;
    }

    // ==================== 顶部筛选栏 ====================

    private void renderFilterBar(GuiGraphics gui, Font font, int x, int y, int w, int h, int mouseX, int mouseY) {
        if (h <= 0 || w <= 0) {
            return;
        }

        // 右侧：[仅问题] 开关按钮
        String issuesLabel = Component.translatable("ae2toolkit.ui.p2p.issues_only").getString();
        int maxIssuesW = Math.max(40, (int) (w * 0.25));
        String clippedIssues = DiagnosticTheme.truncateToWidth(font, issuesLabel, Math.max(16, maxIssuesW - 10));
        int issuesW = Math.min(maxIssuesW, Math.max(40, font.width(clippedIssues) + 10));
        int issuesX = x + w - issuesW;
        this.issuesOnlyBtnRect = new Rect(issuesX, y, issuesW, h);

        boolean issuesHovered = this.issuesOnlyBtnRect.contains(mouseX, mouseY);
        drawToggleButton(gui, font, clippedIssues, issuesX, y, issuesW, h, this.issuesOnly, issuesHovered, DiagnosticTheme.STATUS_WARN);
        if (issuesHovered) {
            this.pendingTooltip = List.of(
                    Component.translatable("ae2toolkit.ui.p2p.tooltip.issues_only").withStyle(ChatFormatting.YELLOW)
            );
        }

        // 中间：紧凑类型循环筛选按钮
        String typeName = this.typeFilter == null
                ? Component.translatable("ae2toolkit.ui.p2p.type_all").getString()
                : Component.translatable(this.typeFilter.getTranslationKey()).getString();
        String typeLabel = Component.translatable("ae2toolkit.ui.p2p.type_filter", typeName).getString();
        int maxTypeW = Math.max(48, (int) (w * 0.30));
        String clippedType = DiagnosticTheme.truncateToWidth(font, typeLabel, Math.max(18, maxTypeW - 10));
        int typeW = Math.min(maxTypeW, Math.max(48, font.width(clippedType) + 10));
        int typeX = Math.max(x + 44, issuesX - 4 - typeW);
        this.typeFilterBtnRect = new Rect(typeX, y, typeW, h);

        boolean typeHovered = this.typeFilterBtnRect.contains(mouseX, mouseY);
        int typeAccent = this.typeFilter != null ? this.typeFilter.getColorArgb() : DiagnosticTheme.ACCENT_CYAN;
        drawToggleButton(gui, font, clippedType, typeX, y, typeW, h, this.typeFilter != null, typeHovered, typeAccent);
        if (typeHovered) {
            this.pendingTooltip = List.of(
                    Component.translatable("ae2toolkit.ui.p2p.tooltip.type_filter").withStyle(ChatFormatting.AQUA)
            );
        }

        // 左侧：内联搜索框
        int searchX = x;
        int searchW = Math.max(36, typeX - 4 - searchX);
        this.searchBoxRect = new Rect(searchX, y, searchW, h);

        String hint = Component.translatable("ae2toolkit.ui.p2p.search_hint").getString();
        boolean showClear = !this.searchQuery.isEmpty() && searchW >= 54;
        int clearW = showClear ? 14 : 0;
        if (showClear) {
            this.searchClearRect = new Rect(searchX + searchW - clearW - 1, y + 1, clearW, h - 2);
        }

        renderInlineTextField(
                gui, font,
                searchX, y, searchW, h,
                this.searchQuery, this.searchCursor, hint,
                this.focusMode == FocusMode.SEARCH,
                clearW
        );

        if (showClear) {
            boolean clearHovered = this.searchClearRect.contains(mouseX, mouseY);
            int cx = this.searchClearRect.x() + (this.searchClearRect.w() - font.width("×")) / 2;
            int cy = y + (h - font.lineHeight) / 2 + 1;
            gui.drawString(font, "×", cx, cy, clearHovered ? DiagnosticTheme.STATUS_DANGER : DiagnosticTheme.TEXT_MUTED, false);
        }
    }

    // ==================== 左侧栏：频段分组列表 ====================

    private void renderLeftPane(GuiGraphics gui, Font font, int x, int y, int w, int h, int mouseX, int mouseY) {
        DiagnosticTheme.drawPanel(gui, x, y, w, h, DiagnosticTheme.BG_PANEL, DiagnosticTheme.BORDER_INNER);

        // 标题栏
        int headerH = Math.min(LEFT_HEADER_H, Math.max(0, h - 2));
        if (headerH > 0) {
            gui.fill(x + 1, y + 1, x + w - 1, y + headerH, DiagnosticTheme.BG_HEADER);
            gui.fill(x + 1, y + headerH - 1, x + w - 1, y + headerH, DiagnosticTheme.BORDER_OUTER);

            int problemCount = 0;
            for (P2PGroupSnapshot g : this.allGroups) {
                if (g.hasProblems()) {
                    problemCount++;
                }
            }

            boolean filtered = this.filteredGroups.size() != this.allGroups.size();
            String countText = filtered
                    ? (this.filteredGroups.size() + "/" + this.allGroups.size())
                    : String.valueOf(this.allGroups.size());
            int badgeBg = problemCount > 0 ? COLOR_BADGE_WARN_BG : DiagnosticTheme.BTN_BG;
            int badgeFg = problemCount > 0 ? DiagnosticTheme.STATUS_WARN : DiagnosticTheme.TEXT_SECONDARY;
            int badgeW = font.width(countText) + 6;
            int badgeX = x + w - 4 - badgeW;
            int badgeY = y + Math.max(2, (headerH - 11) / 2);
            DiagnosticTheme.drawBadge(gui, font, countText, badgeX, badgeY, badgeBg, badgeFg);

            if (mouseX >= badgeX && mouseX < badgeX + badgeW && mouseY >= badgeY && mouseY < badgeY + 11) {
                this.pendingTooltip = List.of(
                        Component.translatable(
                                "ae2toolkit.ui.p2p.tooltip.group_summary",
                                this.allGroups.size(),
                                problemCount
                        ).withStyle(problemCount > 0 ? ChatFormatting.YELLOW : ChatFormatting.AQUA)
                );
            }

            String title = Component.translatable("ae2toolkit.ui.p2p.freq_list").getString();
            int titleAvailW = Math.max(10, badgeX - (x + 5) - 3);
            String clippedTitle = DiagnosticTheme.truncateToWidth(font, title, titleAvailW);
            int titleY = y + Math.max(2, (headerH - font.lineHeight) / 2);
            gui.drawString(font, clippedTitle, x + 5, titleY, DiagnosticTheme.TEXT_HEADER, false);
        }

        int bodyX = x + 1;
        int bodyY = y + headerH;
        int bodyW = Math.max(0, w - 2);
        int bodyH = Math.max(0, h - headerH - 1);
        int contentW = Math.max(0, bodyW - SCROLLBAR_W - 2);
        int scrollX = bodyX + contentW + 1;

        this.leftBodyRect = new Rect(bodyX, bodyY, contentW, bodyH);
        this.leftScrollRect = new Rect(scrollX, bodyY, SCROLLBAR_W, bodyH);

        this.leftTotalContentH = computeLeftTotalContentHeight(this.filteredGroups.size());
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

        if (this.allGroups.isEmpty()) {
            drawCenteredWrappedMessage(
                    gui, font,
                    Component.translatable("ae2toolkit.ui.p2p.empty_groups"),
                    bodyX + 4, bodyY, contentW - 8, bodyH,
                    DiagnosticTheme.TEXT_MUTED
            );
            renderScrollbar(gui, this.leftScrollRect, this.leftTotalContentH, this.leftScrollOffset, this.leftMaxScroll,
                    this.dragTarget == DragTarget.LEFT, mouseX, mouseY);
            return;
        }

        if (this.filteredGroups.isEmpty()) {
            drawCenteredWrappedMessage(
                    gui, font,
                    Component.translatable("ae2toolkit.ui.p2p.empty_filtered"),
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

                for (int i = 0; i < this.filteredGroups.size(); i++) {
                    P2PGroupSnapshot group = this.filteredGroups.get(i);
                    int cardY = bodyY + GROUP_LIST_PAD + i * (GROUP_CARD_H + GROUP_CARD_GAP) - scrollPx;
                    if (cardY + GROUP_CARD_H <= clipTop || cardY >= clipBottom) {
                        continue;
                    }

                    int visTop = Math.max(cardY, clipTop);
                    int visBottom = Math.min(cardY + GROUP_CARD_H, clipBottom);
                    Rect hitRect = new Rect(cardX, visTop, cardW, Math.max(0, visBottom - visTop));
                    GroupKey key = GroupKey.of(group);
                    this.groupCardHits.add(new GroupCardHit(key, hitRect));

                    boolean selected = Objects.equals(this.selectedKey, key);
                    boolean hovered = mouseInBody && hitRect.contains(mouseX, mouseY);
                    renderGroupCard(gui, font, group, i, cardX, cardY, cardW, GROUP_CARD_H, selected, hovered);

                    if (hovered) {
                        this.pendingTooltip = buildGroupTooltip(group);
                    }
                }
            } finally {
                gui.disableScissor();
            }
        }

        renderScrollbar(gui, this.leftScrollRect, this.leftTotalContentH, this.leftScrollOffset, this.leftMaxScroll,
                this.dragTarget == DragTarget.LEFT, mouseX, mouseY);
    }

    private void renderGroupCard(
            GuiGraphics gui,
            Font font,
            P2PGroupSnapshot group,
            int index,
            int x,
            int y,
            int w,
            int h,
            boolean selected,
            boolean hovered
    ) {
        boolean hasProblems = group.hasProblems();
        int typeColor = group.p2pType().getColorArgb();

        int bg;
        if (hasProblems) {
            bg = hovered
                    ? DiagnosticTheme.ROW_PROBLEM_HOVER
                    : (selected ? COLOR_PROBLEM_SELECTED : DiagnosticTheme.ROW_PROBLEM);
        } else if (selected) {
            bg = hovered ? DiagnosticTheme.BTN_BG_HOVER : DiagnosticTheme.BTN_BG_ACTIVE;
        } else if (hovered) {
            bg = DiagnosticTheme.ROW_HOVER;
        } else {
            bg = (index % 2 == 0) ? DiagnosticTheme.ROW_EVEN : DiagnosticTheme.ROW_ODD;
        }

        int border = selected
                ? (hasProblems ? DiagnosticTheme.STATUS_DANGER : typeColor)
                : (hovered ? DiagnosticTheme.BORDER_OUTER : DiagnosticTheme.BORDER_INNER);

        DiagnosticTheme.drawPanel(gui, x, y, w, h, bg, border);

        // 左侧强调竖条
        if (selected) {
            gui.fill(x, y, x + 3, y + h, hasProblems ? DiagnosticTheme.STATUS_DANGER : typeColor);
        } else if (hasProblems) {
            gui.fill(x, y, x + 2, y + h, hasSevereIssue(group) ? DiagnosticTheme.STATUS_DANGER : DiagnosticTheme.STATUS_WARN);
        } else {
            gui.fill(x, y, x + 2, y + h, tintDarkBackground(typeColor, 0.55F));
        }

        int contentLeft = x + 5;
        int contentRight = x + w - 4;

        // 第 1 行：类型图标 + 十六进制频段徽章 + 右侧输出计数 & 问题徽章
        int row1Y = y + 3;
        int rightCursor = contentRight;

        // 问题徽章（!）
        if (hasProblems) {
            boolean severe = hasSevereIssue(group);
            int pBg = severe ? COLOR_BADGE_DANGER_BG : COLOR_BADGE_WARN_BG;
            int pFg = severe ? DiagnosticTheme.STATUS_DANGER : DiagnosticTheme.STATUS_WARN;
            int pW = font.width("!") + 6;
            rightCursor -= pW;
            DiagnosticTheme.drawBadge(gui, font, "!", rightCursor, row1Y, pBg, pFg);
            rightCursor -= 2;
        }

        // 输出计数徽章（→ N）
        String outStr = "→ " + group.outputs().size();
        int outW = font.width(outStr) + 6;
        if (rightCursor - outW > contentLeft + 26) {
            rightCursor -= outW;
            int outBg = group.outputs().isEmpty() ? COLOR_BADGE_WARN_BG : DiagnosticTheme.BTN_BG;
            int outFg = group.outputs().isEmpty() ? DiagnosticTheme.STATUS_WARN : DiagnosticTheme.TEXT_SECONDARY;
            DiagnosticTheme.drawBadge(gui, font, outStr, rightCursor, row1Y, outBg, outFg);
            rightCursor -= 2;
        }

        // 图标（12x12）
        int leftCursor = contentLeft;
        ItemStack icon = getIconStack(group.iconItemId());
        if (!icon.isEmpty()) {
            renderScaledItem(gui, icon, leftCursor, row1Y, 0.75F);
            leftCursor += 14;
        }

        // 频段十六进制徽章
        String hex = group.frequencyHex();
        int hexAvailW = Math.max(12, rightCursor - leftCursor);
        String clippedHex = DiagnosticTheme.truncateToWidth(font, hex, Math.max(8, hexAvailW - 6));
        DiagnosticTheme.drawBadge(gui, font, clippedHex, leftCursor, row1Y, tintDarkBackground(typeColor, 0.24F), typeColor);

        // 第 2 行：频段显示名称（无名称时展示「未命名」）
        int row2Y = y + 19;
        boolean unnamed = group.displayName().isBlank();
        String nameStr = unnamed
                ? Component.translatable("ae2toolkit.ui.p2p.unnamed").getString()
                : group.displayName();
        int nameColor = unnamed
                ? DiagnosticTheme.TEXT_MUTED
                : (selected ? DiagnosticTheme.TEXT_PRIMARY : DiagnosticTheme.TEXT_SECONDARY);
        String clippedName = DiagnosticTheme.truncateToWidth(font, nameStr, Math.max(10, contentRight - contentLeft));
        gui.drawString(font, clippedName, contentLeft, row2Y, nameColor, false);
    }

    // ==================== 右侧栏：选中频段详情 ====================

    private void renderRightPane(GuiGraphics gui, Font font, int x, int y, int w, int h, int mouseX, int mouseY) {
        DiagnosticTheme.drawPanel(gui, x, y, w, h, DiagnosticTheme.BG_PANEL, DiagnosticTheme.BORDER_INNER);

        P2PGroupSnapshot selected = getSelectedGroup();

        // 1. 顶部详情标题栏
        int headerH = Math.min(RIGHT_HEADER_H, Math.max(0, h - 2));
        if (headerH > 0) {
            renderRightHeader(gui, font, selected, x, y, w, headerH, mouseX, mouseY);
        }

        int bodyTopY = y + headerH;

        // 2. 可选内联改名条（仅处于改名模式时展示）
        if (this.activeRename != null && selected != null && h - headerH > RENAME_BAR_H + 10) {
            renderInlineRenameBar(gui, font, x + 1, bodyTopY, w - 2, RENAME_BAR_H, mouseX, mouseY);
            bodyTopY += RENAME_BAR_H;
        }

        int bodyX = x + 1;
        int bodyW = Math.max(0, w - 2);
        int bodyH = Math.max(0, (y + h - 1) - bodyTopY);
        int contentW = Math.max(0, bodyW - SCROLLBAR_W - 2);
        int scrollX = bodyX + contentW + 1;

        this.rightBodyRect = new Rect(bodyX, bodyTopY, contentW, bodyH);
        this.rightScrollRect = new Rect(scrollX, bodyTopY, SCROLLBAR_W, bodyH);

        if (bodyH <= 0 || contentW <= 0) {
            this.rightTotalContentH = 0;
            this.rightMaxScroll = 0.0;
            return;
        }

        if (!this.snapshotReceived) {
            renderRightEmptyState(gui, font, Component.translatable("ae2toolkit.ui.loading"), bodyX, bodyTopY, contentW, bodyH, mouseX, mouseY);
            return;
        }

        if (this.allGroups.isEmpty()) {
            renderRightEmptyState(gui, font, Component.translatable("ae2toolkit.ui.p2p.empty_groups"), bodyX, bodyTopY, contentW, bodyH, mouseX, mouseY);
            return;
        }

        if (selected == null) {
            Component msg = this.filteredGroups.isEmpty()
                    ? Component.translatable("ae2toolkit.ui.p2p.empty_filtered")
                    : Component.translatable("ae2toolkit.ui.p2p.no_selection");
            renderRightEmptyState(gui, font, msg, bodyX, bodyTopY, contentW, bodyH, mouseX, mouseY);
            return;
        }

        // 计算右侧可滚动内容总高度
        int totalH = ENDPOINT_LIST_PAD;
        totalH += SECTION_HEADER_H + 3; // 输入端标题
        totalH += (selected.input() == null ? WARN_BOX_H : ENDPOINT_CARD_H);
        totalH += 7; // 分区间隔
        totalH += SECTION_HEADER_H + 3; // 输出端标题
        if (selected.outputs().isEmpty()) {
            totalH += WARN_BOX_H;
        } else {
            int count = selected.outputs().size();
            totalH += count * ENDPOINT_CARD_H + (count - 1) * ENDPOINT_CARD_GAP;
        }
        totalH += ENDPOINT_LIST_PAD;

        this.rightTotalContentH = totalH;
        this.rightMaxScroll = Math.max(0.0, totalH - bodyH);
        this.rightScrollOffset = clamp(this.rightScrollOffset, 0.0, this.rightMaxScroll);

        int clipLeft = Math.max(bodyX, this.panelRect.x());
        int clipTop = Math.max(bodyTopY, this.panelRect.y());
        int clipRight = Math.min(bodyX + contentW, this.panelRect.x() + this.panelRect.w());
        int clipBottom = Math.min(bodyTopY + bodyH, this.panelRect.y() + this.panelRect.h());

        boolean mouseInBody = this.rightBodyRect.contains(mouseX, mouseY);

        if (clipRight > clipLeft && clipBottom > clipTop) {
            gui.enableScissor(clipLeft, clipTop, clipRight, clipBottom);
            try {
                int cardX = bodyX + ENDPOINT_CARD_PAD_X;
                int cardW = Math.max(40, contentW - ENDPOINT_CARD_PAD_X * 2);
                int cursorY = bodyTopY + ENDPOINT_LIST_PAD - (int) Math.round(this.rightScrollOffset);

                // 输入端分区
                String inputHeader = Component.translatable("ae2toolkit.ui.p2p.section.input").getString();
                if (cursorY + SECTION_HEADER_H > clipTop && cursorY < clipBottom) {
                    renderSectionHeader(gui, font, inputHeader, cardX, cursorY, cardW, DiagnosticTheme.ACCENT_CYAN);
                }
                cursorY += SECTION_HEADER_H + 3;

                if (selected.input() == null) {
                    if (cursorY + WARN_BOX_H > clipTop && cursorY < clipBottom) {
                        renderWarningBox(
                                gui, font,
                                Component.translatable(P2PIssue.NO_INPUT.getTranslationKey()).getString(),
                                cardX, cursorY, cardW, WARN_BOX_H,
                                P2PIssue.NO_INPUT.getColorArgb()
                        );
                    }
                    cursorY += WARN_BOX_H;
                } else {
                    if (cursorY + ENDPOINT_CARD_H > clipTop && cursorY < clipBottom) {
                        String defaultInputName = Component.translatable("ae2toolkit.ui.p2p.endpoint.default_input").getString();
                        renderEndpointCard(
                                gui, font,
                                selected.frequency(), selected.input(), defaultInputName,
                                cardX, cursorY, cardW, ENDPOINT_CARD_H,
                                clipTop, clipBottom, mouseX, mouseY, mouseInBody
                        );
                    }
                    cursorY += ENDPOINT_CARD_H;
                }

                cursorY += 7;

                // 输出端分区
                String outputsHeader = Component.translatable("ae2toolkit.ui.p2p.section.outputs", selected.outputs().size()).getString();
                if (cursorY + SECTION_HEADER_H > clipTop && cursorY < clipBottom) {
                    renderSectionHeader(gui, font, outputsHeader, cardX, cursorY, cardW, DiagnosticTheme.ACCENT_FLUIX);
                }
                cursorY += SECTION_HEADER_H + 3;

                if (selected.outputs().isEmpty()) {
                    if (cursorY + WARN_BOX_H > clipTop && cursorY < clipBottom) {
                        renderWarningBox(
                                gui, font,
                                Component.translatable(P2PIssue.NO_OUTPUT.getTranslationKey()).getString(),
                                cardX, cursorY, cardW, WARN_BOX_H,
                                P2PIssue.NO_OUTPUT.getColorArgb()
                        );
                    }
                } else {
                    List<P2PEndpointSnapshot> outs = selected.outputs();
                    for (int i = 0; i < outs.size(); i++) {
                        P2PEndpointSnapshot out = outs.get(i);
                        if (cursorY + ENDPOINT_CARD_H > clipTop && cursorY < clipBottom) {
                            String defaultOutName = Component.translatable("ae2toolkit.ui.p2p.endpoint.default_output", i + 1).getString();
                            renderEndpointCard(
                                    gui, font,
                                    selected.frequency(), out, defaultOutName,
                                    cardX, cursorY, cardW, ENDPOINT_CARD_H,
                                    clipTop, clipBottom, mouseX, mouseY, mouseInBody
                            );
                        }
                        cursorY += ENDPOINT_CARD_H + ENDPOINT_CARD_GAP;
                    }
                }
            } finally {
                gui.disableScissor();
            }
        }

        renderScrollbar(gui, this.rightScrollRect, this.rightTotalContentH, this.rightScrollOffset, this.rightMaxScroll,
                this.dragTarget == DragTarget.RIGHT, mouseX, mouseY);
    }

    private void renderRightEmptyState(
            GuiGraphics gui,
            Font font,
            Component message,
            int bodyX,
            int bodyY,
            int contentW,
            int bodyH,
            int mouseX,
            int mouseY
    ) {
        this.rightTotalContentH = 0;
        this.rightMaxScroll = 0.0;
        this.rightScrollOffset = 0.0;
        drawCenteredWrappedMessage(gui, font, message, bodyX + 8, bodyY, contentW - 16, bodyH, DiagnosticTheme.TEXT_MUTED);
        renderScrollbar(gui, this.rightScrollRect, 0, 0.0, 0.0, false, mouseX, mouseY);
    }

    private void renderRightHeader(
            GuiGraphics gui,
            Font font,
            @Nullable P2PGroupSnapshot selected,
            int x,
            int y,
            int w,
            int headerH,
            int mouseX,
            int mouseY
    ) {
        gui.fill(x + 1, y + 1, x + w - 1, y + headerH, DiagnosticTheme.BG_HEADER);
        gui.fill(x + 1, y + headerH - 1, x + w - 1, y + headerH, DiagnosticTheme.BORDER_OUTER);

        int row1Y = y + 3;
        int btnH = 14;

        // 右侧操作按钮：[预览连线] + [改名]
        String renameLabel = Component.translatable("ae2toolkit.ui.p2p.rename_freq").getString();
        String previewLabel = Component.translatable("ae2toolkit.ui.p2p.preview_links").getString();

        int maxRenameW = Math.max(26, Math.min(48, w / 4));
        int maxPreviewW = Math.max(32, Math.min(68, w / 3));

        String clippedRename = DiagnosticTheme.truncateToWidth(font, renameLabel, Math.max(12, maxRenameW - 8));
        int renameW = Math.min(maxRenameW, Math.max(26, font.width(clippedRename) + 8));

        String clippedPreview = DiagnosticTheme.truncateToWidth(font, previewLabel, Math.max(14, maxPreviewW - 8));
        int previewW = Math.min(maxPreviewW, Math.max(32, font.width(clippedPreview) + 8));

        int renameX = x + w - 4 - renameW;
        int previewX = renameX - 3 - previewW;

        this.renameFreqBtnRect = new Rect(renameX, row1Y, renameW, btnH);
        this.renameFreqBtnEnabled = selected != null && selected.input() != null;
        this.previewLinksBtnRect = new Rect(previewX, row1Y, previewW, btnH);
        this.previewLinksBtnEnabled = selected != null;

        boolean previewHovered = this.previewLinksBtnEnabled && this.previewLinksBtnRect.contains(mouseX, mouseY);
        drawMiniButton(gui, font, clippedPreview, previewX, row1Y, previewW, btnH,
                this.previewLinksBtnEnabled, previewHovered, DiagnosticTheme.ACCENT_CYAN);
        if (previewHovered) {
            this.pendingTooltip = List.of(
                    Component.translatable("ae2toolkit.ui.p2p.tooltip.preview_links").withStyle(ChatFormatting.AQUA)
            );
        }

        boolean renameHovered = this.renameFreqBtnRect.contains(mouseX, mouseY);
        drawMiniButton(gui, font, clippedRename, renameX, row1Y, renameW, btnH,
                this.renameFreqBtnEnabled, this.renameFreqBtnEnabled && renameHovered, DiagnosticTheme.ACCENT_FLUIX);
        if (renameHovered && selected != null) {
            if (this.renameFreqBtnEnabled) {
                this.pendingTooltip = List.of(
                        Component.translatable("ae2toolkit.ui.p2p.tooltip.rename_freq").withStyle(ChatFormatting.LIGHT_PURPLE)
                );
            } else {
                this.pendingTooltip = List.of(
                        Component.translatable("ae2toolkit.ui.p2p.tooltip.rename_freq_disabled").withStyle(ChatFormatting.RED)
                );
            }
        }

        int leftX = x + 5;
        int infoRight = previewX - 4;

        if (selected == null) {
            String placeholder = Component.translatable(
                    this.allGroups.isEmpty() ? "ae2toolkit.ui.p2p.empty_groups" : "ae2toolkit.ui.p2p.no_selection"
            ).getString();
            String clipped = DiagnosticTheme.truncateToWidth(font, placeholder, Math.max(12, infoRight - leftX));
            gui.drawString(font, clipped, leftX, y + (headerH - font.lineHeight) / 2, DiagnosticTheme.TEXT_MUTED, false);
            return;
        }

        // 第 1 行左侧：图标 + 十六进制频段 + 名称 + 类型
        int cursorX = leftX;
        ItemStack icon = getIconStack(selected.iconItemId());
        if (!icon.isEmpty() && infoRight - cursorX >= 16) {
            renderScaledItem(gui, icon, cursorX, row1Y + 1, 0.75F);
            cursorX += 14;
        }

        int typeColor = selected.p2pType().getColorArgb();
        String hex = selected.frequencyHex();
        int hexW = font.width(hex) + 6;
        if (infoRight - cursorX >= hexW + 2) {
            DiagnosticTheme.drawBadge(gui, font, hex, cursorX, row1Y + 1, tintDarkBackground(typeColor, 0.26F), typeColor);
            cursorX += hexW + 4;
        }

        if (infoRight - cursorX > 10) {
            String namePart = selected.displayName().isBlank()
                    ? Component.translatable("ae2toolkit.ui.p2p.unnamed").getString()
                    : selected.displayName();
            String typePart = Component.translatable(selected.p2pType().getTranslationKey()).getString();
            String combined = namePart + " · " + typePart;
            String clipped = DiagnosticTheme.truncateToWidth(font, combined, infoRight - cursorX);
            gui.drawString(font, clipped, cursorX, row1Y + 3, DiagnosticTheme.TEXT_PRIMARY, false);
        }

        // 第 2 行：问题徽章集合（或绿色 OK 徽章）
        if (headerH >= 32) {
            int row2Y = y + 21;
            int badgeCursor = leftX;
            int badgeMaxX = x + w - 5;

            if (selected.issues().isEmpty()) {
                String okText = Component.translatable("ae2toolkit.ui.p2p.status.ok").getString();
                DiagnosticTheme.drawBadge(gui, font, okText, badgeCursor, row2Y, COLOR_BADGE_OK_BG, DiagnosticTheme.STATUS_OK);
            } else {
                List<P2PIssue> issues = selected.issues();
                for (int i = 0; i < issues.size(); i++) {
                    P2PIssue issue = issues.get(i);
                    String issueText = Component.translatable(issue.getTranslationKey()).getString();
                    int remaining = badgeMaxX - badgeCursor;
                    if (remaining < 24) {
                        break;
                    }
                    boolean hasMore = i < issues.size() - 1;
                    int reserveForMore = hasMore ? 22 : 0;
                    int maxBadgeTextW = Math.max(14, remaining - 6 - reserveForMore);
                    String clippedIssue = DiagnosticTheme.truncateToWidth(font, issueText, maxBadgeTextW);
                    int bw = font.width(clippedIssue) + 6;
                    if (badgeCursor + bw > badgeMaxX - reserveForMore && i > 0) {
                        String moreStr = "+" + (issues.size() - i);
                        int moreW = font.width(moreStr) + 6;
                        if (badgeCursor + moreW <= badgeMaxX) {
                            DiagnosticTheme.drawBadge(gui, font, moreStr, badgeCursor, row2Y, COLOR_BADGE_WARN_BG, DiagnosticTheme.STATUS_WARN);
                        }
                        break;
                    }
                    int color = issue.getColorArgb();
                    DiagnosticTheme.drawBadge(gui, font, clippedIssue, badgeCursor, row2Y, tintDarkBackground(color, 0.24F), color);
                    badgeCursor += bw + 3;
                }

                // 悬停整条问题徽章区时展示完整问题列表 Tooltip
                if (mouseX >= leftX && mouseX < badgeMaxX && mouseY >= row2Y && mouseY < row2Y + 12) {
                    List<Component> issueTips = new ArrayList<>();
                    issueTips.add(Component.translatable("ae2toolkit.ui.p2p.tooltip.issues_title").withStyle(ChatFormatting.YELLOW));
                    for (P2PIssue issue : issues) {
                        issueTips.add(Component.literal("• ")
                                .withColor(issue.getColorArgb() & 0xFFFFFF)
                                .append(Component.translatable(issue.getTranslationKey()).withColor(issue.getColorArgb() & 0xFFFFFF)));
                    }
                    this.pendingTooltip = issueTips;
                }
            }
        }
    }

    private void renderInlineRenameBar(GuiGraphics gui, Font font, int x, int y, int w, int h, int mouseX, int mouseY) {
        gui.fill(x, y, x + w, y + h, DiagnosticTheme.BG_CONTROL);
        gui.fill(x, y + h - 1, x + w, y + h, DiagnosticTheme.BORDER_FOCUS);

        int btnH = Math.max(12, h - 6);
        int btnY = y + (h - btnH) / 2;
        int cancelW = 16;
        int confirmW = 16;

        int cancelX = x + w - 4 - cancelW;
        int confirmX = cancelX - 3 - confirmW;

        this.renameCancelBtnRect = new Rect(cancelX, btnY, cancelW, btnH);
        this.renameConfirmBtnRect = new Rect(confirmX, btnY, confirmW, btnH);

        boolean confirmHovered = this.renameConfirmBtnRect.contains(mouseX, mouseY);
        drawMiniButton(gui, font, "✓", confirmX, btnY, confirmW, btnH, true, confirmHovered, DiagnosticTheme.STATUS_OK);
        if (confirmHovered) {
            this.pendingTooltip = List.of(
                    Component.translatable("ae2toolkit.ui.p2p.rename_confirm").withStyle(ChatFormatting.GREEN)
            );
        }

        boolean cancelHovered = this.renameCancelBtnRect.contains(mouseX, mouseY);
        drawMiniButton(gui, font, "×", cancelX, btnY, cancelW, btnH, true, cancelHovered, DiagnosticTheme.STATUS_DANGER);
        if (cancelHovered) {
            this.pendingTooltip = List.of(
                    Component.translatable("ae2toolkit.ui.p2p.rename_cancel").withStyle(ChatFormatting.RED)
            );
        }

        int inputX = x + 4;
        if (w >= 190 && this.activeRename != null) {
            String prefixKey = this.activeRename.kind() == RenameKind.FREQUENCY
                    ? "ae2toolkit.ui.p2p.rename_prefix_freq"
                    : "ae2toolkit.ui.p2p.rename_prefix_endpoint";
            String prefix = Component.translatable(prefixKey).getString();
            int prefixW = Math.min(48, font.width(prefix));
            String clippedPrefix = DiagnosticTheme.truncateToWidth(font, prefix, prefixW);
            gui.drawString(font, clippedPrefix, inputX, y + (h - font.lineHeight) / 2 + 1, DiagnosticTheme.ACCENT_FLUIX, false);
            inputX += font.width(clippedPrefix) + 4;
        }

        int inputW = Math.max(30, confirmX - 4 - inputX);
        this.renameInputRect = new Rect(inputX, btnY, inputW, btnH);

        String hint = Component.translatable("ae2toolkit.ui.p2p.rename_hint").getString();
        renderInlineTextField(
                gui, font,
                inputX, btnY, inputW, btnH,
                this.renameBuffer, this.renameCursor, hint,
                this.focusMode == FocusMode.RENAME,
                0
        );
    }

    private void renderSectionHeader(GuiGraphics gui, Font font, String title, int x, int y, int w, int accentColor) {
        gui.fill(x, y + 2, x + 2, y + SECTION_HEADER_H - 3, accentColor);
        String clipped = DiagnosticTheme.truncateToWidth(font, title, Math.max(10, w - 8));
        gui.drawString(font, clipped, x + 6, y + 3, DiagnosticTheme.TEXT_HEADER, false);
        gui.fill(x, y + SECTION_HEADER_H - 1, x + w, y + SECTION_HEADER_H, DiagnosticTheme.BORDER_INNER);
    }

    private void renderWarningBox(GuiGraphics gui, Font font, String text, int x, int y, int w, int h, int colorArgb) {
        DiagnosticTheme.drawPanel(gui, x, y, w, h, tintDarkBackground(colorArgb, 0.16F), tintDarkBackground(colorArgb, 0.55F));
        gui.fill(x, y, x + 2, y + h, colorArgb);
        String clipped = DiagnosticTheme.truncateToWidth(font, text, Math.max(10, w - 12));
        gui.drawString(font, clipped, x + 7, y + (h - font.lineHeight) / 2 + 1, colorArgb, false);
    }

    private void renderEndpointCard(
            GuiGraphics gui,
            Font font,
            short frequency,
            P2PEndpointSnapshot ep,
            String defaultName,
            int cardX,
            int cardY,
            int cardW,
            int cardH,
            int clipTop,
            int clipBottom,
            int mouseX,
            int mouseY,
            boolean mouseInBody
    ) {
        boolean problem = !ep.chunkLoaded() || !ep.active() || ep.missingChannel();
        int stripeColor;
        if (!ep.chunkLoaded() || ep.missingChannel()) {
            stripeColor = DiagnosticTheme.STATUS_DANGER;
        } else if (!ep.active()) {
            stripeColor = DiagnosticTheme.STATUS_WARN;
        } else {
            stripeColor = DiagnosticTheme.STATUS_OK;
        }

        int visCardTop = Math.max(cardY, clipTop);
        int visCardBottom = Math.min(cardY + cardH, clipBottom);
        boolean cardHovered = mouseInBody
                && mouseX >= cardX && mouseX < cardX + cardW
                && mouseY >= visCardTop && mouseY < visCardBottom;

        int bg;
        if (problem) {
            bg = cardHovered ? DiagnosticTheme.ROW_PROBLEM_HOVER : DiagnosticTheme.ROW_PROBLEM;
        } else {
            bg = cardHovered ? COLOR_CARD_HOVER : COLOR_CARD_BG;
        }

        DiagnosticTheme.drawPanel(
                gui, cardX, cardY, cardW, cardH,
                bg,
                cardHovered ? DiagnosticTheme.BORDER_OUTER : DiagnosticTheme.BORDER_INNER
        );
        gui.fill(cardX, cardY, cardX + ENDPOINT_STRIPE_W, cardY + cardH, stripeColor);

        int innerX = cardX + ENDPOINT_STRIPE_W + 5;
        int innerRight = cardX + cardW - 5;

        String displayName = ep.customName().isBlank() ? defaultName : ep.customName();

        // ===== 第 1 行：端点名称 + 右侧 [改名] / [定位] 按钮 =====
        int row1Y = cardY + 4;
        int btnH = 13;

        String locateLabel = Component.translatable("ae2toolkit.ui.p2p.locate").getString();
        String renameLabel = Component.translatable("ae2toolkit.ui.p2p.rename_endpoint").getString();

        int maxBtnW = Math.max(24, Math.min(42, (cardW - 24) / 3));
        String clippedLocate = DiagnosticTheme.truncateToWidth(font, locateLabel, Math.max(10, maxBtnW - 6));
        int locateW = Math.min(maxBtnW, Math.max(24, font.width(clippedLocate) + 8));

        String clippedRename = DiagnosticTheme.truncateToWidth(font, renameLabel, Math.max(10, maxBtnW - 6));
        int renameW = Math.min(maxBtnW, Math.max(24, font.width(clippedRename) + 8));

        int locateX = innerRight - locateW;
        int renameX = locateX - 3 - renameW;

        int visBtnTop = Math.max(row1Y, clipTop);
        int visBtnBottom = Math.min(row1Y + btnH, clipBottom);
        int visBtnH = Math.max(0, visBtnBottom - visBtnTop);

        Rect locateHitRect = new Rect(locateX, visBtnTop, locateW, visBtnH);
        Rect renameHitRect = new Rect(renameX, visBtnTop, renameW, visBtnH);
        this.endpointBtnHits.add(new EndpointBtnHit(EndpointActionKind.LOCATE, frequency, ep, displayName, locateHitRect));
        this.endpointBtnHits.add(new EndpointBtnHit(EndpointActionKind.RENAME, frequency, ep, displayName, renameHitRect));

        boolean locateHovered = mouseInBody && locateHitRect.contains(mouseX, mouseY);
        drawMiniButton(gui, font, clippedLocate, locateX, row1Y, locateW, btnH, true, locateHovered, DiagnosticTheme.ACCENT_CYAN);
        if (locateHovered) {
            this.pendingTooltip = List.of(
                    Component.translatable("ae2toolkit.ui.p2p.tooltip.locate_endpoint").withStyle(ChatFormatting.AQUA)
            );
        }

        boolean renameHovered = mouseInBody && renameHitRect.contains(mouseX, mouseY);
        drawMiniButton(gui, font, clippedRename, renameX, row1Y, renameW, btnH, true, renameHovered, DiagnosticTheme.ACCENT_FLUIX);
        if (renameHovered) {
            this.pendingTooltip = List.of(
                    Component.translatable("ae2toolkit.ui.p2p.tooltip.rename_endpoint").withStyle(ChatFormatting.LIGHT_PURPLE)
            );
        }

        int nameAvailW = Math.max(10, renameX - innerX - 4);
        String clippedName = DiagnosticTheme.truncateToWidth(font, displayName, nameAvailW);
        int nameColor = ep.customName().isBlank() ? DiagnosticTheme.TEXT_SECONDARY : DiagnosticTheme.TEXT_PRIMARY;
        gui.drawString(font, clippedName, innerX, row1Y + 2, nameColor, false);

        // ===== 第 2 行：维度 + 坐标 + 附着面 =====
        int row2Y = cardY + 20;
        String coordsLine = formatEndpointLocation(ep);
        String clippedCoords = DiagnosticTheme.truncateToWidth(font, coordsLine, Math.max(10, innerRight - innerX));
        gui.drawString(font, clippedCoords, innerX, row2Y, DiagnosticTheme.TEXT_SECONDARY, false);

        // ===== 第 3 行：状态胶囊（已加载/未加载、在线/离线、缺频道） =====
        int row3Y = cardY + 33;
        int pillCursor = innerX;

        // 1. 区块加载状态
        String loadText = Component.translatable(
                ep.chunkLoaded() ? "ae2toolkit.ui.p2p.pill.loaded" : "ae2toolkit.ui.p2p.pill.unloaded"
        ).getString();
        int loadBg = ep.chunkLoaded() ? COLOR_BADGE_OK_BG : COLOR_BADGE_DANGER_BG;
        int loadFg = ep.chunkLoaded() ? DiagnosticTheme.STATUS_OK : DiagnosticTheme.STATUS_DANGER;
        pillCursor = drawPillIfFits(gui, font, loadText, pillCursor, row3Y, innerRight, loadBg, loadFg);

        // 2. 在线/离线状态
        String activeText = Component.translatable(
                ep.active() ? "ae2toolkit.ui.p2p.pill.active" : "ae2toolkit.ui.p2p.pill.offline"
        ).getString();
        int activeBg = ep.active() ? DiagnosticTheme.ACCENT_CYAN_DIM : COLOR_BADGE_WARN_BG;
        int activeFg = ep.active() ? DiagnosticTheme.ACCENT_CYAN : DiagnosticTheme.STATUS_WARN;
        pillCursor = drawPillIfFits(gui, font, activeText, pillCursor, row3Y, innerRight, activeBg, activeFg);

        // 3. 缺频道警告（仅 missingChannel 时）
        if (ep.missingChannel()) {
            String noChText = Component.translatable("ae2toolkit.ui.p2p.pill.no_channel").getString();
            drawPillIfFits(gui, font, noChText, pillCursor, row3Y, innerRight, COLOR_BADGE_DANGER_BG, DiagnosticTheme.STATUS_DANGER);
        }

        // 卡片整体悬停 Tooltip（仅当未悬停在内部操作按钮上时展示）
        if (cardHovered && this.pendingTooltip == null) {
            this.pendingTooltip = buildEndpointTooltip(ep, displayName);
        }
    }

    private int drawPillIfFits(
            GuiGraphics gui,
            Font font,
            String text,
            int x,
            int y,
            int maxRight,
            int bg,
            int fg
    ) {
        int remaining = maxRight - x;
        if (remaining < 16) {
            return x;
        }
        String clipped = DiagnosticTheme.truncateToWidth(font, text, Math.max(8, remaining - 6));
        int w = DiagnosticTheme.drawBadge(gui, font, clipped, x, y, bg, fg);
        return x + w + 3;
    }

    // ==================== 筛选、改名与键盘逻辑 ====================

    private void cycleTypeFilter(boolean forward) {
        P2PType[] values = P2PType.values();
        if (forward) {
            if (this.typeFilter == null) {
                this.typeFilter = values[0];
            } else {
                int next = this.typeFilter.ordinal() + 1;
                this.typeFilter = next < values.length ? values[next] : null;
            }
        } else {
            if (this.typeFilter == null) {
                this.typeFilter = values[values.length - 1];
            } else {
                int prev = this.typeFilter.ordinal() - 1;
                this.typeFilter = prev >= 0 ? values[prev] : null;
            }
        }
        rebuildFilteredGroups(true);
    }

    private void rebuildFilteredGroups(boolean resetLeftScroll) {
        String q = this.searchQuery == null ? "" : this.searchQuery.trim().toLowerCase(Locale.ROOT);
        List<P2PGroupSnapshot> result = new ArrayList<>(this.allGroups.size());
        for (P2PGroupSnapshot group : this.allGroups) {
            if (this.typeFilter != null && group.p2pType() != this.typeFilter) {
                continue;
            }
            if (this.issuesOnly && !group.hasProblems()) {
                continue;
            }
            if (!q.isEmpty() && !matchesSearch(group, q)) {
                continue;
            }
            result.add(group);
        }
        this.filteredGroups = List.copyOf(result);

        // 保留已选中的 (frequency, type)；若不再可见则切换为首个可见频段
        boolean stillVisible = this.selectedKey != null && findGroupIndex(this.filteredGroups, this.selectedKey) >= 0;
        if (!stillVisible) {
            GroupKey nextKey = this.filteredGroups.isEmpty() ? null : GroupKey.of(this.filteredGroups.get(0));
            if (!Objects.equals(this.selectedKey, nextKey)) {
                this.selectedKey = nextKey;
                this.rightScrollOffset = 0.0;
            }
        }

        this.leftTotalContentH = computeLeftTotalContentHeight(this.filteredGroups.size());
        if (resetLeftScroll) {
            this.leftScrollOffset = 0.0;
        }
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

    private boolean matchesSearch(P2PGroupSnapshot group, String q) {
        if (group.frequencyHex().toLowerCase(Locale.ROOT).contains(q)) {
            return true;
        }
        if (group.displayName().toLowerCase(Locale.ROOT).contains(q)) {
            return true;
        }
        if (group.p2pType().name().toLowerCase(Locale.ROOT).contains(q)) {
            return true;
        }
        String localizedType = Component.translatable(group.p2pType().getTranslationKey()).getString().toLowerCase(Locale.ROOT);
        if (localizedType.contains(q)) {
            return true;
        }
        if (group.input() != null && matchesEndpoint(group.input(), q)) {
            return true;
        }
        for (P2PEndpointSnapshot out : group.outputs()) {
            if (matchesEndpoint(out, q)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesEndpoint(P2PEndpointSnapshot ep, String q) {
        if (ep.customName().toLowerCase(Locale.ROOT).contains(q)) {
            return true;
        }
        BlockPos p = ep.pos();
        String commaCoords = p.getX() + "," + p.getY() + "," + p.getZ();
        if (commaCoords.contains(q)) {
            return true;
        }
        String spaceCoords = p.getX() + " " + p.getY() + " " + p.getZ();
        if (spaceCoords.contains(q)) {
            return true;
        }
        if (ep.dimension() != null) {
            if (ep.dimension().toString().toLowerCase(Locale.ROOT).contains(q)) {
                return true;
            }
            if (DiagnosticTheme.formatDimensionShort(ep.dimension()).toLowerCase(Locale.ROOT).contains(q)) {
                return true;
            }
        }
        return ep.side() != null && ep.side().getName().toLowerCase(Locale.ROOT).contains(q);
    }

    private void openFrequencyRename(P2PGroupSnapshot group) {
        String initial = group.displayName();
        if (initial.length() > P2PActionPayload.MAX_NAME_LENGTH) {
            initial = initial.substring(0, P2PActionPayload.MAX_NAME_LENGTH);
        }
        this.activeRename = new RenameTarget(
                RenameKind.FREQUENCY,
                group.frequency(),
                null,
                null,
                null,
                group.frequencyHex()
        );
        this.renameBuffer = initial;
        this.renameCursor = initial.length();
        this.focusMode = FocusMode.RENAME;
    }

    private void openEndpointRename(short frequency, P2PEndpointSnapshot ep, String targetLabel) {
        String initial = ep.customName();
        if (initial.length() > P2PActionPayload.MAX_NAME_LENGTH) {
            initial = initial.substring(0, P2PActionPayload.MAX_NAME_LENGTH);
        }
        this.activeRename = new RenameTarget(
                RenameKind.ENDPOINT,
                frequency,
                ep.dimension(),
                ep.pos(),
                ep.side(),
                targetLabel
        );
        this.renameBuffer = initial;
        this.renameCursor = initial.length();
        this.focusMode = FocusMode.RENAME;
    }

    private void submitRename() {
        RenameTarget target = this.activeRename;
        if (target == null) {
            this.focusMode = FocusMode.NONE;
            return;
        }
        String trimmed = this.renameBuffer.trim();
        if (trimmed.length() > P2PActionPayload.MAX_NAME_LENGTH) {
            trimmed = trimmed.substring(0, P2PActionPayload.MAX_NAME_LENGTH);
        }

        if (target.kind() == RenameKind.FREQUENCY) {
            PacketDistributor.sendToServer(P2PActionPayload.renameFrequency(
                    this.gridId,
                    target.frequency(),
                    trimmed
            ));
        } else {
            PacketDistributor.sendToServer(P2PActionPayload.renameEndpoint(
                    this.gridId,
                    target.frequency(),
                    target.dimension(),
                    target.pos(),
                    target.side(),
                    trimmed
            ));
        }

        DiagnosticTheme.playClickSound();
        Component toastArg = trimmed.isEmpty()
                ? Component.translatable("ae2toolkit.ui.p2p.unnamed")
                : Component.literal(trimmed);
        this.toastCallback.accept(Component.translatable("ae2toolkit.ui.p2p.toast.renaming", toastArg));
        cancelRename();
    }

    private void cancelRename() {
        this.activeRename = null;
        this.renameBuffer = "";
        this.renameCursor = 0;
        if (this.focusMode == FocusMode.RENAME) {
            this.focusMode = FocusMode.NONE;
        }
    }

    private boolean handleTextEditKey(int keyCode, boolean isSearch) {
        String text = isSearch ? this.searchQuery : this.renameBuffer;
        int cursor = clampInt(isSearch ? this.searchCursor : this.renameCursor, 0, text.length());
        boolean changed = false;

        switch (keyCode) {
            case GLFW.GLFW_KEY_BACKSPACE -> {
                if (cursor > 0) {
                    text = text.substring(0, cursor - 1) + text.substring(cursor);
                    cursor--;
                    changed = true;
                }
            }
            case GLFW.GLFW_KEY_DELETE -> {
                if (cursor < text.length()) {
                    text = text.substring(0, cursor) + text.substring(cursor + 1);
                    changed = true;
                }
            }
            case GLFW.GLFW_KEY_LEFT -> cursor = Math.max(0, cursor - 1);
            case GLFW.GLFW_KEY_RIGHT -> cursor = Math.min(text.length(), cursor + 1);
            case GLFW.GLFW_KEY_HOME -> cursor = 0;
            case GLFW.GLFW_KEY_END -> cursor = text.length();
            default -> {
                // 保持消费状态，避免正在输入时触发 E/关闭等快捷键
                return true;
            }
        }

        if (isSearch) {
            this.searchQuery = text;
            this.searchCursor = cursor;
            if (changed) {
                rebuildFilteredGroups(true);
            }
        } else {
            this.renameBuffer = text;
            this.renameCursor = cursor;
        }
        return true;
    }

    private static boolean isAllowedInputChar(char codePoint) {
        return codePoint >= 32 && codePoint != 127 && codePoint != '\u00A7';
    }

    // ==================== 通用 UI 绘制辅助 ====================

    private void renderInlineTextField(
            GuiGraphics gui,
            Font font,
            int x,
            int y,
            int w,
            int h,
            String value,
            int cursorPos,
            String placeholder,
            boolean focused,
            int rightReservedW
    ) {
        int border = focused ? DiagnosticTheme.BORDER_FOCUS : DiagnosticTheme.BORDER_OUTER;
        DiagnosticTheme.drawPanel(gui, x, y, w, h, DiagnosticTheme.BG_CONTROL, border);

        int padX = 4;
        int textAreaX = x + padX;
        int textAreaW = Math.max(8, w - padX * 2 - rightReservedW);
        int textY = y + (h - font.lineHeight) / 2 + 1;

        int clipL = Math.max(textAreaX, this.panelRect.x());
        int clipT = Math.max(y + 1, this.panelRect.y());
        int clipR = Math.min(textAreaX + textAreaW, this.panelRect.x() + this.panelRect.w());
        int clipB = Math.min(y + h - 1, this.panelRect.y() + this.panelRect.h());

        if (clipR <= clipL || clipB <= clipT) {
            return;
        }

        gui.enableScissor(clipL, clipT, clipR, clipB);
        try {
            if (value.isEmpty() && !focused) {
                String clippedHint = DiagnosticTheme.truncateToWidth(font, placeholder, textAreaW);
                gui.drawString(font, clippedHint, textAreaX, textY, DiagnosticTheme.TEXT_MUTED, false);
            } else {
                int safeCursor = clampInt(cursorPos, 0, value.length());
                String beforeCursor = value.substring(0, safeCursor);
                int cursorOffsetPx = font.width(beforeCursor);
                int scrollX = 0;
                if (cursorOffsetPx > textAreaW - 2) {
                    scrollX = cursorOffsetPx - (textAreaW - 2);
                }

                if (value.isEmpty()) {
                    String clippedHint = DiagnosticTheme.truncateToWidth(font, placeholder, textAreaW);
                    gui.drawString(font, clippedHint, textAreaX, textY, DiagnosticTheme.TEXT_MUTED, false);
                } else {
                    gui.drawString(font, value, textAreaX - scrollX, textY, DiagnosticTheme.TEXT_PRIMARY, false);
                }

                if (focused && ((System.currentTimeMillis() / 500L) % 2L == 0L)) {
                    int caretX = textAreaX + cursorOffsetPx - scrollX;
                    gui.fill(caretX, textY - 1, caretX + 1, textY + font.lineHeight, DiagnosticTheme.ACCENT_CYAN);
                }
            }
        } finally {
            gui.disableScissor();
        }
    }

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

    private static void drawToggleButton(
            GuiGraphics gui,
            Font font,
            String label,
            int x,
            int y,
            int w,
            int h,
            boolean active,
            boolean hovered,
            int accentColor
    ) {
        int bg;
        int border;
        int fg;
        if (active) {
            bg = hovered ? DiagnosticTheme.BTN_BG_HOVER : DiagnosticTheme.BTN_BG_ACTIVE;
            border = accentColor;
            fg = DiagnosticTheme.TEXT_PRIMARY;
        } else if (hovered) {
            bg = DiagnosticTheme.BTN_BG_HOVER;
            border = DiagnosticTheme.BORDER_FOCUS;
            fg = DiagnosticTheme.TEXT_PRIMARY;
        } else {
            bg = DiagnosticTheme.BTN_BG;
            border = DiagnosticTheme.BORDER_OUTER;
            fg = DiagnosticTheme.TEXT_SECONDARY;
        }
        DiagnosticTheme.drawPanel(gui, x, y, w, h, bg, border);
        if (active) {
            gui.fill(x + 1, y + 1, x + 3, y + h - 1, accentColor);
        }
        String clipped = DiagnosticTheme.truncateToWidth(font, label, Math.max(4, w - 6));
        int textX = x + (w - font.width(clipped)) / 2;
        int textY = y + (h - font.lineHeight) / 2 + 1;
        gui.drawString(font, clipped, textX, textY, fg, false);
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

    private List<Component> buildGroupTooltip(P2PGroupSnapshot group) {
        List<Component> tips = new ArrayList<>();
        String name = group.displayName().isBlank()
                ? Component.translatable("ae2toolkit.ui.p2p.unnamed").getString()
                : group.displayName();
        tips.add(Component.literal(name + " [" + group.frequencyHex() + "]")
                .withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD));
        tips.add(Component.translatable(
                "ae2toolkit.ui.p2p.tooltip.type_line",
                Component.translatable(group.p2pType().getTranslationKey())
                        .withColor(group.p2pType().getColorArgb() & 0xFFFFFF)
        ).withStyle(ChatFormatting.GRAY));
        tips.add(Component.translatable(
                "ae2toolkit.ui.p2p.tooltip.endpoints_count",
                group.input() != null ? 1 : 0,
                group.outputs().size()
        ).withStyle(ChatFormatting.AQUA));

        if (!group.issues().isEmpty()) {
            for (P2PIssue issue : group.issues()) {
                tips.add(Component.literal("• ")
                        .withColor(issue.getColorArgb() & 0xFFFFFF)
                        .append(Component.translatable(issue.getTranslationKey())
                                .withColor(issue.getColorArgb() & 0xFFFFFF)));
            }
        }
        return tips;
    }

    private List<Component> buildEndpointTooltip(P2PEndpointSnapshot ep, String displayName) {
        List<Component> tips = new ArrayList<>();
        tips.add(Component.literal(displayName).withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD));
        String sideText = ep.side() != null ? " [" + ep.side().getName() + "]" : "";
        tips.add(Component.translatable(
                "ae2toolkit.ui.tooltip.location",
                ep.dimension().toString(),
                ep.pos().getX(),
                ep.pos().getY(),
                ep.pos().getZ(),
                sideText
        ).withStyle(ChatFormatting.GRAY));

        Component activeComp = Component.translatable(
                ep.active() ? "ae2toolkit.ui.state.active" : "ae2toolkit.ui.state.inactive"
        ).withStyle(ep.active() ? ChatFormatting.GREEN : ChatFormatting.RED);
        Component loadedComp = Component.translatable(
                ep.chunkLoaded() ? "ae2toolkit.ui.state.loaded" : "ae2toolkit.ui.state.unloaded"
        ).withStyle(ep.chunkLoaded() ? ChatFormatting.GREEN : ChatFormatting.RED);
        tips.add(Component.translatable("ae2toolkit.ui.tooltip.status", activeComp, loadedComp).withStyle(ChatFormatting.GRAY));

        if (ep.missingChannel()) {
            tips.add(Component.translatable(P2PIssue.ME_P2P_NO_CHANNEL.getTranslationKey()).withStyle(ChatFormatting.RED));
        }
        return tips;
    }

    // ==================== 数据查找与格式化 ====================

    @Nullable
    private P2PGroupSnapshot getSelectedGroup() {
        if (this.selectedKey == null) {
            return null;
        }
        int idx = findGroupIndex(this.filteredGroups, this.selectedKey);
        return idx >= 0 ? this.filteredGroups.get(idx) : null;
    }

    private static int findGroupIndex(List<P2PGroupSnapshot> list, @Nullable GroupKey key) {
        if (key == null) {
            return -1;
        }
        for (int i = 0; i < list.size(); i++) {
            P2PGroupSnapshot g = list.get(i);
            if (g.frequency() == key.frequency() && g.p2pType() == key.type()) {
                return i;
            }
        }
        return -1;
    }

    private static boolean containsFrequency(List<P2PGroupSnapshot> list, short frequency) {
        for (P2PGroupSnapshot g : list) {
            if (g.frequency() == frequency) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasSevereIssue(P2PGroupSnapshot group) {
        for (P2PIssue issue : group.issues()) {
            if (issue == P2PIssue.NO_INPUT || issue == P2PIssue.INPUT_UNLOADED || issue == P2PIssue.ME_P2P_NO_CHANNEL) {
                return true;
            }
        }
        return false;
    }

    private static int computeLeftTotalContentHeight(int count) {
        if (count <= 0) {
            return 0;
        }
        return GROUP_LIST_PAD * 2 + count * GROUP_CARD_H + (count - 1) * GROUP_CARD_GAP;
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

    private static String formatEndpointLocation(P2PEndpointSnapshot ep) {
        String dim = DiagnosticTheme.formatDimensionShort(ep.dimension());
        BlockPos pos = ep.pos();
        String side = ep.side() != null ? " [" + ep.side().getName() + "]" : "";
        return dim + " (" + pos.getX() + ", " + pos.getY() + ", " + pos.getZ() + ")" + side;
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

    private static int clampInt(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
