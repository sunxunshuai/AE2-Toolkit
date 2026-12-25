package com.ae2toolkit.client.screen;

import com.ae2toolkit.module.pattern.DependencyQueryResult;
import com.ae2toolkit.module.pattern.DependencyTreeNode;
import com.ae2toolkit.module.pattern.DryRunEntry;
import com.ae2toolkit.module.pattern.DryRunPreview;
import com.ae2toolkit.module.pattern.MissingProducerEntry;
import com.ae2toolkit.module.pattern.PatternEntrySnapshot;
import com.ae2toolkit.module.pattern.PatternSlotRef;
import com.ae2toolkit.module.pattern.PatternStackRef;
import com.ae2toolkit.module.pattern.PatternType;
import com.ae2toolkit.module.pattern.PatternValidator;
import com.ae2toolkit.module.pattern.ReplaceScope;
import com.ae2toolkit.network.LocateNodePayload;
import com.ae2toolkit.network.PatternActionPayload;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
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
 * 样板审计、依赖查询与批量替换子面板控制器（宿主于 {@link DiagnosticScreen} 的 {@code PATTERN} 标签页）。
 * <p>
 * 顶部提供 3 个子标签页：
 * <ol>
 *   <li>{@code AUDIT}（T15）：全网样板与失效样板分页审计、搜索筛选、勾选槽位、世界定位与一键跳转依赖查询；</li>
 *   <li>{@code DEPENDENCY}（T16）：上游依赖树、下游需求树（支持展开/折叠）、缺生产者列表、循环依赖与一键导入批量替换；</li>
 *   <li>{@code REPLACE}（T17）：原料替换两步工作流（Dry-Run 差异预演 → 确认执行），防重复提交并提示自动备份与撤销命令。</li>
 * </ol>
 * 全部采用原生 {@link GuiGraphics} 与 {@link DiagnosticTheme} 自绘，支持响应式截断与严格 scissor 裁剪，兼容 GUI Scale 2/3/4。
 */
public class PatternTabRenderer {
    private static final int SUBTAB_BAR_H = 18;
    private static final int SUBTAB_GAP = 3;
    private static final int TOOLBAR_H = 18;
    private static final int TOOLBAR_GAP = 3;
    private static final int PILL_BAR_H = 16;
    private static final int FOOTER_H = 18;
    private static final int SCROLLBAR_W = 5;

    private static final int AUDIT_ROW_H = 32;
    private static final int AUDIT_ROW_GAP = 2;
    private static final int DEP_TREE_ROW_H = 20;
    private static final int DEP_TREE_ROW_GAP = 1;
    private static final int MISSING_ROW_H = 30;
    private static final int MISSING_ROW_GAP = 2;
    private static final int DRYRUN_ROW_H = 30;
    private static final int DRYRUN_ROW_GAP = 2;
    private static final int LIST_PAD = 2;

    private static final int INPUT_MAX_LEN = 128;
    private static final int[] DEPTH_OPTIONS = {2, 3, 5};

    private static final int COLOR_BADGE_OK_BG = 0xFF1A1A1A;
    private static final int COLOR_BADGE_WARN_BG = 0xFF242424;
    private static final int COLOR_BADGE_DANGER_BG = 0xFF343434;
    private static final int COLOR_BADGE_SMITHING_BG = 0xFF222222;
    private static final int COLOR_SMITHING_FG = 0xFFE0E0E0;
    private static final int COLOR_CYCLE_BG = 0xFF1C1C1C;
    private static final int COLOR_CYCLE_HOVER = 0xFF282828;
    private static final int COLOR_DANGER_BTN_BG = 0xFF2A2A2A;
    private static final int COLOR_DANGER_BTN_HOVER = 0xFF3D3D3D;
    private static final int COLOR_TREE_GUIDE = 0xFF3E3E3E;

    private final int gridId;
    private final Consumer<Component> toastCallback;

    // 子标签与焦点状态
    private SubTab activeSubTab = SubTab.AUDIT;
    private FocusField focusField = FocusField.NONE;

    // ===== Sub-tab 0: 样板审计 (T15) =====
    private List<PatternEntrySnapshot> auditEntries = List.of();
    private boolean entriesReceived = false;
    private int auditPage = 0;
    private int auditTotalPages = 1;
    private int auditTotalItems = 0;
    private boolean invalidOnly = false;
    private String auditSearch = "";
    private int auditSearchCursor = 0;
    private final Set<String> selectedSlotKeys = new LinkedHashSet<>();

    // ===== Sub-tab 1: 依赖查询 (T16) =====
    private String depQueryInput = "";
    private int depQueryCursor = 0;
    private int depDepthIndex = 1; // 默认深度 3
    private DepSection activeDepSection = DepSection.UPSTREAM;
    private @Nullable DependencyQueryResult dependencyResult = null;
    private final Set<Integer> collapsedUpstream = new HashSet<>();
    private final Set<Integer> collapsedDownstream = new HashSet<>();
    private List<String> dependencySlotKeys = List.of();

    // ===== Sub-tab 2: 批量替换 (T17) =====
    private String replaceSourceInput = "";
    private int replaceSourceCursor = 0;
    private String replaceTargetInput = "";
    private int replaceTargetCursor = 0;
    private ReplaceScope replaceScope = ReplaceScope.ALL_GRID;
    private @Nullable DryRunPreview latestPreview = null;

    // 各子标签独立滚动状态
    private double auditScrollOffset = 0.0;
    private double depScrollOffset = 0.0;
    private double replaceScrollOffset = 0.0;
    private double currentMaxScroll = 0.0;
    private int currentTotalContentH = 0;
    private boolean draggingScrollbar = false;
    private double dragStartMouseY = 0.0;
    private double dragStartScroll = 0.0;

    // 图标缓存
    private final Map<ResourceLocation, ItemStack> iconCache = new HashMap<>();

    // 延迟 Tooltip
    private @Nullable List<Component> pendingTooltip = null;

    // 命中检测几何缓存
    private Rect panelRect = Rect.EMPTY;
    private Rect listBodyRect = Rect.EMPTY;
    private Rect scrollbarRect = Rect.EMPTY;

    private final Rect[] subTabRects = {Rect.EMPTY, Rect.EMPTY, Rect.EMPTY};

    // Audit 控件矩形
    private Rect auditInvalidOnlyRect = Rect.EMPTY;
    private Rect auditSearchRect = Rect.EMPTY;
    private Rect auditSearchClearRect = Rect.EMPTY;
    private Rect auditRefreshRect = Rect.EMPTY;
    private Rect auditPrevPageRect = Rect.EMPTY;
    private Rect auditNextPageRect = Rect.EMPTY;

    // Dependency 控件矩形
    private Rect depQueryRect = Rect.EMPTY;
    private Rect depQueryClearRect = Rect.EMPTY;
    private Rect depDepthBtnRect = Rect.EMPTY;
    private Rect depQueryBtnRect = Rect.EMPTY;
    private final Rect[] depSectionRects = {Rect.EMPTY, Rect.EMPTY, Rect.EMPTY, Rect.EMPTY};
    private Rect depUseForReplaceRect = Rect.EMPTY;
    private boolean depUseForReplaceEnabled = false;

    // Replace 控件矩形
    private Rect replaceSourceRect = Rect.EMPTY;
    private Rect replaceSourceClearRect = Rect.EMPTY;
    private Rect replaceTargetRect = Rect.EMPTY;
    private Rect replaceTargetClearRect = Rect.EMPTY;
    private Rect replaceScopeBtnRect = Rect.EMPTY;
    private Rect replaceDryRunBtnRect = Rect.EMPTY;
    private Rect replaceExecuteBtnRect = Rect.EMPTY;
    private boolean replaceExecuteEnabled = false;

    // 动态列表项命中列表
    private final List<AuditCheckboxHit> auditCheckboxHits = new ArrayList<>();
    private final List<LocateBtnHit> locateBtnHits = new ArrayList<>();
    private final List<AuditDepBtnHit> auditDepBtnHits = new ArrayList<>();
    private final List<TreeToggleHit> treeToggleHits = new ArrayList<>();

    private enum SubTab {
        AUDIT,
        DEPENDENCY,
        REPLACE
    }

    private enum DepSection {
        UPSTREAM,
        DOWNSTREAM,
        MISSING,
        CYCLES
    }

    private enum FocusField {
        NONE,
        AUDIT_SEARCH,
        DEP_QUERY,
        REPLACE_SOURCE,
        REPLACE_TARGET
    }

    private record Rect(int x, int y, int w, int h) {
        static final Rect EMPTY = new Rect(0, 0, 0, 0);

        boolean contains(double px, double py) {
            return w > 0 && h > 0 && px >= x && px < x + w && py >= y && py < y + h;
        }
    }

    private record AuditCheckboxHit(String slotKey, Rect rect) {
    }

    private record LocateBtnHit(PatternSlotRef slot, String label, Rect rect) {
    }

    private record AuditDepBtnHit(String targetKey, Rect rect) {
    }

    private record TreeToggleHit(int nodeIndex, boolean upstream, Rect rect) {
    }

    private record VisibleTreeRow(int nodeIndex, DependencyTreeNode node, boolean hasChildren, boolean collapsed) {
    }

    private record CycleCardLayout(int index, List<String> chain, List<FormattedCharSequence> lines, int height) {
    }

    /**
     * 创建样板审计子面板控制器。
     *
     * @param gridId        当前诊断网络 ID
     * @param toastCallback 宿主界面的底部 Toast 回调（可为空）
     */
    public PatternTabRenderer(int gridId, @Nullable Consumer<Component> toastCallback) {
        this.gridId = gridId;
        this.toastCallback = toastCallback != null ? toastCallback : msg -> { };
    }

    /**
     * 服务端推送样板审计分页列表时调用。
     */
    public void onEntriesUpdated(List<PatternEntrySnapshot> entries, int page, int totalPages, int totalItems) {
        this.auditEntries = entries == null ? List.of() : List.copyOf(entries);
        this.entriesReceived = true;
        this.auditPage = Math.max(0, page);
        this.auditTotalPages = Math.max(1, totalPages);
        this.auditTotalItems = Math.max(0, totalItems);
        if (this.auditPage >= this.auditTotalPages) {
            this.auditPage = this.auditTotalPages - 1;
        }
        this.auditScrollOffset = Math.max(0.0, this.auditScrollOffset);
    }

    /**
     * 服务端推送依赖图查询结果时调用。
     */
    public void onDependencyUpdated(@Nullable DependencyQueryResult result) {
        this.dependencyResult = result;
        this.collapsedUpstream.clear();
        this.collapsedDownstream.clear();
        this.depScrollOffset = 0.0;
        this.dependencySlotKeys = collectDependencySlotKeys(result);
        if (result != null && !result.queryKey().isBlank() && this.depQueryInput.isBlank()) {
            this.depQueryInput = result.queryKey();
            this.depQueryCursor = this.depQueryInput.length();
        }
    }

    /**
     * 服务端推送批量替换 Dry-Run 预演结果时调用。
     */
    public void onReplacePreviewUpdated(@Nullable DryRunPreview preview) {
        if (preview != null && preview.gridId() != this.gridId) {
            return;
        }
        this.latestPreview = preview;
        this.replaceScrollOffset = 0.0;
    }

    /**
     * 当前是否处于任意内联输入框的文本输入状态（用于阻止宿主界面 E 键关闭等快捷键）。
     */
    public boolean isTyping() {
        return this.focusField != FocusField.NONE;
    }

    /**
     * 触发当前子标签页的刷新动作（可供宿主界面顶部刷新按钮调用）。
     */
    public void refreshActiveView() {
        switch (this.activeSubTab) {
            case AUDIT -> sendAuditRefresh(this.auditPage);
            case DEPENDENCY -> {
                if (!this.depQueryInput.isBlank()) {
                    submitDependencyQuery();
                }
            }
            case REPLACE -> {
                if (!this.replaceSourceInput.isBlank() && !this.replaceTargetInput.isBlank()) {
                    submitDryRun();
                }
            }
        }
    }

    /**
     * 在给定矩形区域 {@code [x, y, x + width, y + height]} 内渲染样板审计/依赖/替换子面板。
     */
    public void render(GuiGraphics guiGraphics, Font font, int x, int y, int width, int height, int mouseX, int mouseY) {
        resetPerFrameHits();

        if (width <= 0 || height <= 0) {
            this.panelRect = Rect.EMPTY;
            return;
        }
        this.panelRect = new Rect(x, y, width, height);

        guiGraphics.enableScissor(x, y, x + width, y + height);
        try {
            int subTabH = Math.min(SUBTAB_BAR_H, height);
            renderSubTabBar(guiGraphics, font, x, y, width, subTabH, mouseX, mouseY);

            int bodyY = y + subTabH + SUBTAB_GAP;
            int bodyH = Math.max(0, height - subTabH - SUBTAB_GAP);
            if (bodyH <= 0) {
                return;
            }

            switch (this.activeSubTab) {
                case AUDIT -> renderAuditTab(guiGraphics, font, x, bodyY, width, bodyH, mouseX, mouseY);
                case DEPENDENCY -> renderDependencyTab(guiGraphics, font, x, bodyY, width, bodyH, mouseX, mouseY);
                case REPLACE -> renderReplaceTab(guiGraphics, font, x, bodyY, width, bodyH, mouseX, mouseY);
            }
        } finally {
            guiGraphics.disableScissor();
        }
    }

    /**
     * 在主渲染与 scissor 结束后调用，绘制悬停提示框。
     */
    public void renderTooltips(GuiGraphics guiGraphics, Font font, int mouseX, int mouseY) {
        if (this.pendingTooltip != null && !this.pendingTooltip.isEmpty()) {
            guiGraphics.renderComponentTooltip(font, this.pendingTooltip, mouseX, mouseY);
        }
    }

    /**
     * 处理鼠标点击事件。
     */
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (!this.panelRect.contains(mouseX, mouseY)) {
            this.focusField = FocusField.NONE;
            return false;
        }

        // 1. 顶部子标签页切换
        if (button == 0) {
            SubTab[] tabs = SubTab.values();
            for (int i = 0; i < tabs.length; i++) {
                if (this.subTabRects[i].contains(mouseX, mouseY)) {
                    switchSubTab(tabs[i]);
                    DiagnosticTheme.playClickSound();
                    return true;
                }
            }
        }

        // 2. 右键循环按钮支持（深度 / 替换范围）
        if (button == 1) {
            if (this.activeSubTab == SubTab.DEPENDENCY && this.depDepthBtnRect.contains(mouseX, mouseY)) {
                cycleDepDepth(false);
                DiagnosticTheme.playClickSound();
                return true;
            }
            if (this.activeSubTab == SubTab.REPLACE && this.replaceScopeBtnRect.contains(mouseX, mouseY)) {
                cycleReplaceScope(false);
                DiagnosticTheme.playClickSound();
                return true;
            }
            return false;
        }

        if (button != 0) {
            return false;
        }

        // 3. 当前子标签的通用滚动条拖拽
        if (this.currentMaxScroll > 0.0 && isInScrollbarHitArea(this.scrollbarRect, mouseX, mouseY)) {
            startScrollbarDrag(mouseY);
            this.focusField = FocusField.NONE;
            return true;
        }

        return switch (this.activeSubTab) {
            case AUDIT -> handleAuditClick(mouseX, mouseY);
            case DEPENDENCY -> handleDependencyClick(mouseX, mouseY);
            case REPLACE -> handleReplaceClick(mouseX, mouseY);
        };
    }

    /**
     * 处理鼠标滚轮滚动。
     */
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollY) {
        if (!this.panelRect.contains(mouseX, mouseY) || this.currentMaxScroll <= 0.0) {
            return false;
        }
        double step = switch (this.activeSubTab) {
            case AUDIT -> (AUDIT_ROW_H + AUDIT_ROW_GAP) * 1.25;
            case DEPENDENCY -> (DEP_TREE_ROW_H + DEP_TREE_ROW_GAP) * 1.5;
            case REPLACE -> (DRYRUN_ROW_H + DRYRUN_ROW_GAP) * 1.25;
        };
        double updated = clamp(getCurrentScrollOffset() - scrollY * step, 0.0, this.currentMaxScroll);
        setCurrentScrollOffset(updated);
        return true;
    }

    /**
     * 处理滚动条拖拽。
     */
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (button != 0 || !this.draggingScrollbar || this.currentMaxScroll <= 0.0 || this.scrollbarRect.h() <= 0) {
            return false;
        }
        int thumbH = Math.max(14, (int) Math.round((double) this.scrollbarRect.h() * this.scrollbarRect.h()
                / Math.max(1, this.currentTotalContentH)));
        int thumbRange = Math.max(1, this.scrollbarRect.h() - thumbH);
        double delta = ((mouseY - this.dragStartMouseY) / thumbRange) * this.currentMaxScroll;
        setCurrentScrollOffset(clamp(this.dragStartScroll + delta, 0.0, this.currentMaxScroll));
        return true;
    }

    /**
     * 释放滚动条拖拽状态。
     */
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button == 0 && this.draggingScrollbar) {
            this.draggingScrollbar = false;
            return true;
        }
        return false;
    }

    /**
     * 处理键盘控制键（仅在任意内联输入框获得焦点时消费）。
     */
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (this.focusField == FocusField.NONE) {
            return false;
        }

        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            this.focusField = FocusField.NONE;
            return true;
        }

        if (keyCode == GLFW.GLFW_KEY_TAB && this.activeSubTab == SubTab.REPLACE) {
            if (this.focusField == FocusField.REPLACE_SOURCE) {
                this.focusField = FocusField.REPLACE_TARGET;
                this.replaceTargetCursor = this.replaceTargetInput.length();
            } else {
                this.focusField = FocusField.REPLACE_SOURCE;
                this.replaceSourceCursor = this.replaceSourceInput.length();
            }
            return true;
        }

        if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
            switch (this.focusField) {
                case AUDIT_SEARCH -> {
                    this.focusField = FocusField.NONE;
                    sendAuditRefresh(0);
                }
                case DEP_QUERY -> {
                    this.focusField = FocusField.NONE;
                    submitDependencyQuery();
                }
                case REPLACE_SOURCE -> {
                    this.focusField = FocusField.REPLACE_TARGET;
                    this.replaceTargetCursor = this.replaceTargetInput.length();
                }
                case REPLACE_TARGET -> {
                    this.focusField = FocusField.NONE;
                    submitDryRun();
                }
                case NONE -> { }
            }
            return true;
        }

        return handleFocusedTextKey(keyCode);
    }

    /**
     * 处理字符输入（写入当前聚焦的内联文本输入框）。
     */
    public boolean charTyped(char codePoint, int modifiers) {
        if (this.focusField == FocusField.NONE) {
            return false;
        }
        if (!isAllowedInputChar(codePoint)) {
            return true;
        }

        String text = getFocusedText();
        if (text.length() < INPUT_MAX_LEN) {
            int pos = clampInt(getFocusedCursor(), 0, text.length());
            String next = text.substring(0, pos) + codePoint + text.substring(pos);
            setFocusedTextAndCursor(next, pos + 1);
            onFocusedTextEdited();
        }
        return true;
    }

    // ==================== 顶部子标签栏 ====================

    private void renderSubTabBar(GuiGraphics gui, Font font, int x, int y, int w, int h, int mouseX, int mouseY) {
        gui.fill(x, y, x + w, y + h, DiagnosticTheme.BG_HEADER);
        gui.fill(x, y + h - 1, x + w, y + h, DiagnosticTheme.BORDER_OUTER);

        // 右侧状态提示徽章（已选槽位数 / 失效数）
        int rightEdge = x + w - 4;
        if (!this.selectedSlotKeys.isEmpty() && w >= 280) {
            String selText = Component.translatable("ae2toolkit.ui.pattern.selected_badge", this.selectedSlotKeys.size()).getString();
            int selW = font.width(selText) + 6;
            int selX = rightEdge - selW;
            int selY = y + Math.max(2, (h - 11) / 2);
            DiagnosticTheme.drawBadge(gui, font, selText, selX, selY, DiagnosticTheme.ACCENT_FLUIX_DIM, DiagnosticTheme.ACCENT_FLUIX);
            rightEdge = selX - 4;
        }

        SubTab[] tabs = SubTab.values();
        int availW = Math.max(96, rightEdge - (x + 2));
        int gap = 3;
        int tabW = Math.min(92, Math.max(30, (availW - gap * (tabs.length - 1)) / tabs.length));
        int cx = x + 2;

        for (int i = 0; i < tabs.length; i++) {
            SubTab tab = tabs[i];
            Rect rect = new Rect(cx, y + 1, tabW, h - 2);
            this.subTabRects[i] = rect;
            boolean active = this.activeSubTab == tab;
            boolean hovered = rect.contains(mouseX, mouseY);
            int accent = switch (tab) {
                case AUDIT -> DiagnosticTheme.ACCENT_CYAN;
                case DEPENDENCY -> DiagnosticTheme.ACCENT_FLUIX;
                case REPLACE -> DiagnosticTheme.STATUS_WARN;
            };

            int bg = active ? DiagnosticTheme.BTN_BG_ACTIVE : (hovered ? DiagnosticTheme.BTN_BG_HOVER : DiagnosticTheme.BTN_BG);
            int border = active ? accent : (hovered ? DiagnosticTheme.BORDER_FOCUS : DiagnosticTheme.BORDER_INNER);
            int fg = (active || hovered) ? DiagnosticTheme.TEXT_PRIMARY : DiagnosticTheme.TEXT_SECONDARY;

            DiagnosticTheme.drawPanel(gui, rect.x(), rect.y(), rect.w(), rect.h(), bg, border);
            if (active) {
                gui.fill(rect.x() + 1, rect.y() + rect.h() - 2, rect.x() + rect.w() - 1, rect.y() + rect.h(), accent);
            }

            String label = getSubTabLabel(tab);
            String clipped = DiagnosticTheme.truncateToWidth(font, label, Math.max(8, rect.w() - 6));
            int tx = rect.x() + (rect.w() - font.width(clipped)) / 2;
            int ty = rect.y() + (rect.h() - font.lineHeight) / 2;
            gui.drawString(font, clipped, tx, ty, fg, false);

            cx += tabW + gap;
        }
    }

    private String getSubTabLabel(SubTab tab) {
        return switch (tab) {
            case AUDIT -> Component.translatable("ae2toolkit.ui.pattern.subtab.audit").getString();
            case DEPENDENCY -> Component.translatable("ae2toolkit.ui.pattern.subtab.dependency").getString();
            case REPLACE -> Component.translatable("ae2toolkit.ui.pattern.subtab.replace").getString();
        };
    }

    private void switchSubTab(SubTab target) {
        if (this.activeSubTab == target) {
            return;
        }
        this.activeSubTab = target;
        this.focusField = FocusField.NONE;
        this.draggingScrollbar = false;
    }

    // ==================== Sub-tab 0: 样板审计 (T15) ====================

    private void renderAuditTab(GuiGraphics gui, Font font, int x, int y, int w, int h, int mouseX, int mouseY) {
        boolean narrow = w < 360;
        int toolbarTotalH;

        if (!narrow) {
            renderAuditToolbarSingleRow(gui, font, x, y, w, TOOLBAR_H, mouseX, mouseY);
            toolbarTotalH = TOOLBAR_H;
        } else {
            int row1H = TOOLBAR_H;
            int row2H = 16;
            renderAuditToolbarCompact(gui, font, x, y, w, row1H, row2H, mouseX, mouseY);
            toolbarTotalH = row1H + 2 + row2H;
        }

        int listY = y + toolbarTotalH + TOOLBAR_GAP;
        int listH = Math.max(0, h - toolbarTotalH - TOOLBAR_GAP);
        if (listH <= 4) {
            return;
        }

        DiagnosticTheme.drawPanel(gui, x, listY, w, listH, DiagnosticTheme.BG_PANEL, DiagnosticTheme.BORDER_INNER);

        int bodyX = x + 1;
        int bodyY = listY + 1;
        int bodyW = Math.max(0, w - 2);
        int bodyH = Math.max(0, listH - 2);
        int contentW = Math.max(0, bodyW - SCROLLBAR_W - 2);
        int scrollX = bodyX + contentW + 1;

        this.listBodyRect = new Rect(bodyX, bodyY, contentW, bodyH);
        this.scrollbarRect = new Rect(scrollX, bodyY, SCROLLBAR_W, bodyH);

        List<PatternEntrySnapshot> visible = getVisibleAuditEntries();
        this.currentTotalContentH = computeFixedListHeight(visible.size(), AUDIT_ROW_H, AUDIT_ROW_GAP);
        this.currentMaxScroll = Math.max(0.0, this.currentTotalContentH - bodyH);
        this.auditScrollOffset = clamp(this.auditScrollOffset, 0.0, this.currentMaxScroll);

        if (bodyH <= 0 || contentW <= 0) {
            return;
        }

        if (!this.entriesReceived) {
            drawCenteredWrappedMessage(gui, font, Component.translatable("ae2toolkit.ui.loading"),
                    bodyX + 8, bodyY, contentW - 16, bodyH, DiagnosticTheme.TEXT_MUTED);
            renderScrollbar(gui, this.scrollbarRect, this.currentTotalContentH, this.auditScrollOffset, this.currentMaxScroll, mouseX, mouseY);
            return;
        }

        if (visible.isEmpty()) {
            Component emptyMsg;
            if (this.invalidOnly) {
                emptyMsg = Component.translatable("ae2toolkit.ui.pattern.audit.empty_invalid");
            } else if (!this.auditSearch.isBlank()) {
                emptyMsg = Component.translatable("ae2toolkit.ui.pattern.audit.empty_filtered");
            } else {
                emptyMsg = Component.translatable("ae2toolkit.ui.pattern.audit.empty");
            }
            drawCenteredWrappedMessage(gui, font, emptyMsg, bodyX + 8, bodyY, contentW - 16, bodyH, DiagnosticTheme.TEXT_MUTED);
            renderScrollbar(gui, this.scrollbarRect, this.currentTotalContentH, this.auditScrollOffset, this.currentMaxScroll, mouseX, mouseY);
            return;
        }

        int clipL = Math.max(bodyX, this.panelRect.x());
        int clipT = Math.max(bodyY, this.panelRect.y());
        int clipR = Math.min(bodyX + contentW, this.panelRect.x() + this.panelRect.w());
        int clipB = Math.min(bodyY + bodyH, this.panelRect.y() + this.panelRect.h());
        boolean mouseInBody = this.listBodyRect.contains(mouseX, mouseY);

        if (clipR > clipL && clipB > clipT) {
            gui.enableScissor(clipL, clipT, clipR, clipB);
            try {
                int cardX = bodyX + 2;
                int cardW = Math.max(24, contentW - 4);
                int scrollPx = (int) Math.round(this.auditScrollOffset);

                for (int i = 0; i < visible.size(); i++) {
                    PatternEntrySnapshot entry = visible.get(i);
                    int cardY = bodyY + LIST_PAD + i * (AUDIT_ROW_H + AUDIT_ROW_GAP) - scrollPx;
                    if (cardY + AUDIT_ROW_H <= clipT || cardY >= clipB) {
                        continue;
                    }
                    renderAuditRow(gui, font, entry, i, cardX, cardY, cardW, AUDIT_ROW_H, clipT, clipB, mouseX, mouseY, mouseInBody);
                }
            } finally {
                gui.disableScissor();
            }
        }

        renderScrollbar(gui, this.scrollbarRect, this.currentTotalContentH, this.auditScrollOffset, this.currentMaxScroll, mouseX, mouseY);
    }

    private void renderAuditToolbarSingleRow(GuiGraphics gui, Font font, int x, int y, int w, int h, int mouseX, int mouseY) {
        int validCount = countAuditValid();
        int invalidCount = this.auditEntries.size() - validCount;

        // 左侧：[仅失效] 开关
        String invLabel = Component.translatable("ae2toolkit.ui.pattern.audit.invalid_only").getString();
        int invW = Math.min(68, Math.max(38, font.width(invLabel) + 10));
        this.auditInvalidOnlyRect = new Rect(x, y, invW, h);
        boolean invHovered = this.auditInvalidOnlyRect.contains(mouseX, mouseY);
        drawToggleButton(gui, font, invLabel, x, y, invW, h, this.invalidOnly, invHovered, DiagnosticTheme.STATUS_DANGER);
        if (invHovered) {
            this.pendingTooltip = List.of(
                    Component.translatable("ae2toolkit.ui.pattern.audit.tooltip.invalid_only").withStyle(ChatFormatting.YELLOW)
            );
        }

        // 右侧：分页 < p/t > + [刷新] + 统计徽章
        int right = x + w;
        int pageBtnW = 16;
        String pageStr = (this.auditPage + 1) + "/" + this.auditTotalPages;
        int pageLabelW = Math.max(22, font.width(pageStr) + 6);

        int nextX = right - pageBtnW;
        this.auditNextPageRect = new Rect(nextX, y, pageBtnW, h);
        boolean nextEnabled = this.auditPage < this.auditTotalPages - 1;
        drawMiniButton(gui, font, ">", nextX, y, pageBtnW, h, nextEnabled,
                nextEnabled && this.auditNextPageRect.contains(mouseX, mouseY), DiagnosticTheme.ACCENT_CYAN);

        int pageLabelX = nextX - pageLabelW;
        gui.drawString(font, pageStr, pageLabelX + (pageLabelW - font.width(pageStr)) / 2,
                y + (h - font.lineHeight) / 2 + 1, DiagnosticTheme.TEXT_SECONDARY, false);

        int prevX = pageLabelX - pageBtnW;
        this.auditPrevPageRect = new Rect(prevX, y, pageBtnW, h);
        boolean prevEnabled = this.auditPage > 0;
        drawMiniButton(gui, font, "<", prevX, y, pageBtnW, h, prevEnabled,
                prevEnabled && this.auditPrevPageRect.contains(mouseX, mouseY), DiagnosticTheme.ACCENT_CYAN);

        String refreshLabel = Component.translatable("ae2toolkit.ui.pattern.audit.refresh").getString();
        int refreshW = Math.min(46, Math.max(26, font.width(refreshLabel) + 8));
        int refreshX = prevX - 3 - refreshW;
        this.auditRefreshRect = new Rect(refreshX, y, refreshW, h);
        boolean refreshHovered = this.auditRefreshRect.contains(mouseX, mouseY);
        drawMiniButton(gui, font, refreshLabel, refreshX, y, refreshW, h, true, refreshHovered, DiagnosticTheme.ACCENT_CYAN);
        if (refreshHovered) {
            this.pendingTooltip = List.of(
                    Component.translatable("ae2toolkit.ui.pattern.audit.tooltip.refresh").withStyle(ChatFormatting.AQUA)
            );
        }

        String statsText = Component.translatable("ae2toolkit.ui.pattern.audit.stats", validCount, invalidCount).getString();
        int statsMaxW = Math.min(98, Math.max(46, w / 4));
        String clippedStats = DiagnosticTheme.truncateToWidth(font, statsText, statsMaxW - 6);
        int statsW = font.width(clippedStats) + 6;
        int statsX = refreshX - 3 - statsW;
        int statsY = y + Math.max(1, (h - 11) / 2);
        int statsBg = invalidCount > 0 ? COLOR_BADGE_DANGER_BG : COLOR_BADGE_OK_BG;
        int statsFg = invalidCount > 0 ? DiagnosticTheme.STATUS_DANGER : DiagnosticTheme.STATUS_OK;
        DiagnosticTheme.drawBadge(gui, font, clippedStats, statsX, statsY, statsBg, statsFg);
        if (mouseX >= statsX && mouseX < statsX + statsW && mouseY >= statsY && mouseY < statsY + 11) {
            this.pendingTooltip = List.of(
                    Component.translatable("ae2toolkit.ui.pattern.audit.tooltip.stats", validCount, invalidCount, this.auditTotalItems)
                            .withStyle(invalidCount > 0 ? ChatFormatting.RED : ChatFormatting.GREEN)
            );
        }

        // 中间：搜索框
        int searchX = x + invW + 3;
        int searchW = Math.max(40, statsX - 3 - searchX);
        renderAuditSearchBox(gui, font, searchX, y, searchW, h, mouseX, mouseY);
    }

    private void renderAuditToolbarCompact(GuiGraphics gui, Font font, int x, int y, int w, int row1H, int row2H, int mouseX, int mouseY) {
        int validCount = countAuditValid();
        int invalidCount = this.auditEntries.size() - validCount;

        // Row 1: [仅失效] + 搜索框 + [刷新]
        String invLabel = Component.translatable("ae2toolkit.ui.pattern.audit.invalid_only").getString();
        int invW = Math.min(54, Math.max(32, font.width(invLabel) + 8));
        this.auditInvalidOnlyRect = new Rect(x, y, invW, row1H);
        boolean invHovered = this.auditInvalidOnlyRect.contains(mouseX, mouseY);
        drawToggleButton(gui, font, invLabel, x, y, invW, row1H, this.invalidOnly, invHovered, DiagnosticTheme.STATUS_DANGER);
        if (invHovered) {
            this.pendingTooltip = List.of(
                    Component.translatable("ae2toolkit.ui.pattern.audit.tooltip.invalid_only").withStyle(ChatFormatting.YELLOW)
            );
        }

        String refreshLabel = Component.translatable("ae2toolkit.ui.pattern.audit.refresh").getString();
        int refreshW = Math.min(38, Math.max(22, font.width(refreshLabel) + 6));
        int refreshX = x + w - refreshW;
        this.auditRefreshRect = new Rect(refreshX, y, refreshW, row1H);
        boolean refreshHovered = this.auditRefreshRect.contains(mouseX, mouseY);
        drawMiniButton(gui, font, refreshLabel, refreshX, y, refreshW, row1H, true, refreshHovered, DiagnosticTheme.ACCENT_CYAN);
        if (refreshHovered) {
            this.pendingTooltip = List.of(
                    Component.translatable("ae2toolkit.ui.pattern.audit.tooltip.refresh").withStyle(ChatFormatting.AQUA)
            );
        }

        int searchX = x + invW + 3;
        int searchW = Math.max(32, refreshX - 3 - searchX);
        renderAuditSearchBox(gui, font, searchX, y, searchW, row1H, mouseX, mouseY);

        // Row 2: 统计徽章 + 分页
        int r2Y = y + row1H + 2;
        int pageBtnW = 16;
        String pageStr = (this.auditPage + 1) + "/" + this.auditTotalPages;
        int pageLabelW = Math.max(20, font.width(pageStr) + 4);
        int nextX = x + w - pageBtnW;
        this.auditNextPageRect = new Rect(nextX, r2Y, pageBtnW, row2H);
        boolean nextEnabled = this.auditPage < this.auditTotalPages - 1;
        drawMiniButton(gui, font, ">", nextX, r2Y, pageBtnW, row2H, nextEnabled,
                nextEnabled && this.auditNextPageRect.contains(mouseX, mouseY), DiagnosticTheme.ACCENT_CYAN);

        int pageLabelX = nextX - pageLabelW;
        gui.drawString(font, pageStr, pageLabelX + (pageLabelW - font.width(pageStr)) / 2,
                r2Y + (row2H - font.lineHeight) / 2 + 1, DiagnosticTheme.TEXT_SECONDARY, false);

        int prevX = pageLabelX - pageBtnW;
        this.auditPrevPageRect = new Rect(prevX, r2Y, pageBtnW, row2H);
        boolean prevEnabled = this.auditPage > 0;
        drawMiniButton(gui, font, "<", prevX, r2Y, pageBtnW, row2H, prevEnabled,
                prevEnabled && this.auditPrevPageRect.contains(mouseX, mouseY), DiagnosticTheme.ACCENT_CYAN);

        String statsText = Component.translatable("ae2toolkit.ui.pattern.audit.stats", validCount, invalidCount).getString();
        int statsAvail = Math.max(30, prevX - x - 4);
        String clippedStats = DiagnosticTheme.truncateToWidth(font, statsText, statsAvail - 6);
        int statsW = font.width(clippedStats) + 6;
        int statsY = r2Y + Math.max(1, (row2H - 11) / 2);
        DiagnosticTheme.drawBadge(gui, font, clippedStats, x, statsY,
                invalidCount > 0 ? COLOR_BADGE_DANGER_BG : COLOR_BADGE_OK_BG,
                invalidCount > 0 ? DiagnosticTheme.STATUS_DANGER : DiagnosticTheme.STATUS_OK);
        if (mouseX >= x && mouseX < x + statsW && mouseY >= statsY && mouseY < statsY + 11) {
            this.pendingTooltip = List.of(
                    Component.translatable("ae2toolkit.ui.pattern.audit.tooltip.stats", validCount, invalidCount, this.auditTotalItems)
                            .withStyle(invalidCount > 0 ? ChatFormatting.RED : ChatFormatting.GREEN)
            );
        }
    }

    private void renderAuditSearchBox(GuiGraphics gui, Font font, int x, int y, int w, int h, int mouseX, int mouseY) {
        this.auditSearchRect = new Rect(x, y, w, h);
        boolean showClear = !this.auditSearch.isEmpty() && w >= 48;
        int clearW = showClear ? 13 : 0;
        if (showClear) {
            this.auditSearchClearRect = new Rect(x + w - clearW - 1, y + 1, clearW, h - 2);
        }
        String hint = Component.translatable("ae2toolkit.ui.pattern.audit.search_hint").getString();
        renderInlineTextField(gui, font, x, y, w, h, this.auditSearch, this.auditSearchCursor, hint,
                this.focusField == FocusField.AUDIT_SEARCH, clearW);
        if (showClear) {
            drawClearCross(gui, font, this.auditSearchClearRect, mouseX, mouseY);
        }
    }

    private void renderAuditRow(
            GuiGraphics gui,
            Font font,
            PatternEntrySnapshot entry,
            int index,
            int x,
            int y,
            int w,
            int h,
            int clipT,
            int clipB,
            int mouseX,
            int mouseY,
            boolean mouseInBody
    ) {
        PatternSlotRef slot = entry.slot();
        boolean editable = slot != null && slot.editable();
        String slotKey = slot != null ? slot.slotKey() : "";
        boolean selected = editable && !slotKey.isEmpty() && this.selectedSlotKeys.contains(slotKey);

        int visTop = Math.max(y, clipT);
        int visBottom = Math.min(y + h, clipB);
        Rect rowHit = new Rect(x, visTop, w, Math.max(0, visBottom - visTop));
        boolean hovered = mouseInBody && rowHit.contains(mouseX, mouseY);

        int bg;
        if (!entry.valid()) {
            bg = hovered ? DiagnosticTheme.ROW_PROBLEM_HOVER : DiagnosticTheme.ROW_PROBLEM;
        } else if (selected) {
            bg = hovered ? DiagnosticTheme.BTN_BG_HOVER : DiagnosticTheme.BTN_BG_ACTIVE;
        } else if (hovered) {
            bg = DiagnosticTheme.ROW_HOVER;
        } else {
            bg = (index % 2 == 0) ? DiagnosticTheme.ROW_EVEN : DiagnosticTheme.ROW_ODD;
        }

        int border = selected ? DiagnosticTheme.ACCENT_FLUIX
                : (hovered ? DiagnosticTheme.BORDER_OUTER : DiagnosticTheme.BORDER_INNER);
        DiagnosticTheme.drawPanel(gui, x, y, w, h, bg, border);

        if (!entry.valid()) {
            gui.fill(x, y, x + 2, y + h, DiagnosticTheme.STATUS_DANGER);
        } else if (selected) {
            gui.fill(x, y, x + 2, y + h, DiagnosticTheme.ACCENT_FLUIX);
        }

        // ===== 第 1 行：复选框 + 有效/失效徽章 + 类型徽章 + 图标 + 摘要 + 右侧 [依赖][定位] 按钮 =====
        int line1Y = y + 3;
        int cursorX = x + 5;

        // 复选框 (11x11)
        int cbSize = 11;
        Rect cbRect = new Rect(cursorX, line1Y, cbSize, cbSize);
        Rect cbHit = clampRectVertical(cbRect, clipT, clipB);
        if (editable && cbHit.h() > 0) {
            this.auditCheckboxHits.add(new AuditCheckboxHit(slotKey, cbHit));
        }
        boolean cbHovered = mouseInBody && cbHit.contains(mouseX, mouseY);
        int cbBg = !editable ? DiagnosticTheme.BTN_BG_DISABLED
                : (selected ? DiagnosticTheme.ACCENT_FLUIX_DIM : DiagnosticTheme.BG_CONTROL);
        int cbBorder = !editable ? DiagnosticTheme.BORDER_INNER
                : (selected ? DiagnosticTheme.ACCENT_FLUIX : (cbHovered ? DiagnosticTheme.BORDER_FOCUS : DiagnosticTheme.BORDER_OUTER));
        DiagnosticTheme.drawPanel(gui, cbRect.x(), cbRect.y(), cbRect.w(), cbRect.h(), cbBg, cbBorder);
        if (selected) {
            gui.drawString(font, "✓", cbRect.x() + 2, cbRect.y() + 2, DiagnosticTheme.ACCENT_FLUIX, false);
        }
        if (cbHovered) {
            this.pendingTooltip = List.of(
                    Component.translatable(editable
                                    ? "ae2toolkit.ui.pattern.audit.tooltip.checkbox"
                                    : "ae2toolkit.ui.pattern.audit.tooltip.checkbox_readonly")
                            .withStyle(editable ? ChatFormatting.AQUA : ChatFormatting.GRAY)
            );
        }
        cursorX += cbSize + 4;

        // 有效/失效徽章
        String validText = Component.translatable(entry.valid()
                ? "ae2toolkit.ui.pattern.audit.badge_valid"
                : "ae2toolkit.ui.pattern.audit.badge_invalid").getString();
        cursorX += DiagnosticTheme.drawBadge(gui, font, validText, cursorX, line1Y,
                entry.valid() ? COLOR_BADGE_OK_BG : COLOR_BADGE_DANGER_BG,
                entry.valid() ? DiagnosticTheme.STATUS_OK : DiagnosticTheme.STATUS_DANGER) + 3;

        // 样板类型徽章（空间充足时显示）
        if (w >= 250) {
            String typeText = Component.translatable(entry.type().getTranslationKey()).getString();
            cursorX += DiagnosticTheme.drawBadge(gui, font, typeText, cursorX, line1Y,
                    getPatternTypeBg(entry.type()), getPatternTypeFg(entry.type())) + 3;
        }

        // 右侧按钮：[定位] + [依赖]
        int btnH = 13;
        int btnY = y + 2;
        int rightEdge = x + w - 4;

        String locLabel = Component.translatable("ae2toolkit.ui.pattern.audit.btn_locate").getString();
        int locW = Math.min(38, Math.max(22, font.width(locLabel) + 8));
        int locX = rightEdge - locW;
        Rect locRect = new Rect(locX, btnY, locW, btnH);
        Rect locHit = clampRectVertical(locRect, clipT, clipB);
        boolean locEnabled = slot != null;
        boolean locHovered = mouseInBody && locEnabled && locHit.contains(mouseX, mouseY);
        if (locEnabled && locHit.h() > 0) {
            this.locateBtnHits.add(new LocateBtnHit(slot, entry.displayLabel(), locHit));
        }
        drawMiniButton(gui, font, locLabel, locX, btnY, locW, btnH, locEnabled, locHovered, DiagnosticTheme.ACCENT_CYAN);
        if (locHovered) {
            this.pendingTooltip = List.of(
                    Component.translatable("ae2toolkit.ui.pattern.audit.tooltip.locate").withStyle(ChatFormatting.AQUA)
            );
        }

        String depLabel = Component.translatable("ae2toolkit.ui.pattern.audit.btn_dep").getString();
        int depW = Math.min(38, Math.max(22, font.width(depLabel) + 8));
        int depX = locX - 3 - depW;
        Rect depRect = new Rect(depX, btnY, depW, btnH);
        Rect depHit = clampRectVertical(depRect, clipT, clipB);
        String depTargetKey = resolveDependencyTargetKey(entry);
        boolean depEnabled = !depTargetKey.isBlank();
        boolean depHovered = mouseInBody && depEnabled && depHit.contains(mouseX, mouseY);
        if (depEnabled && depHit.h() > 0) {
            this.auditDepBtnHits.add(new AuditDepBtnHit(depTargetKey, depHit));
        }
        drawMiniButton(gui, font, depLabel, depX, btnY, depW, btnH, depEnabled, depHovered, DiagnosticTheme.ACCENT_FLUIX);
        if (depHovered) {
            this.pendingTooltip = List.of(
                    Component.translatable("ae2toolkit.ui.pattern.audit.tooltip.dep").withStyle(ChatFormatting.LIGHT_PURPLE)
            );
        }

        // 主输出图标（若有）
        int labelRight = depX - 4;
        PatternStackRef primary = entry.primaryOutput();
        if (primary != null && "item".equals(primary.keyType()) && labelRight - cursorX > 30) {
            ItemStack icon = getIconStack(primary.keyId());
            if (!icon.isEmpty()) {
                renderScaledItem(gui, icon, cursorX, line1Y - 1, 0.72F);
                cursorX += 13;
            }
        }

        // 样板摘要标题
        int labelAvail = Math.max(10, labelRight - cursorX);
        String title = DiagnosticTheme.truncateToWidth(font, entry.displayLabel(), labelAvail);
        gui.drawString(font, title, cursorX, line1Y + 2,
                entry.valid() ? DiagnosticTheme.TEXT_PRIMARY : DiagnosticTheme.STATUS_DANGER, false);

        // ===== 第 2 行：供应器 + 坐标 + #slot（左侧） | 失效原因或 I/O 概览（右侧） =====
        int line2Y = y + 19;
        int line2Left = x + 5;
        int line2Right = x + w - 4;

        String rightInfo;
        int rightColor;
        if (!entry.valid()) {
            rightInfo = Component.translatable(PatternValidator.translationKeyForReason(entry.invalidReasonCode())).getString();
            rightColor = DiagnosticTheme.STATUS_DANGER;
        } else {
            rightInfo = Component.translatable("ae2toolkit.ui.pattern.audit.io_summary",
                    entry.inputs().size(), entry.outputs().size()).getString();
            rightColor = DiagnosticTheme.TEXT_MUTED;
        }

        int maxRightW = Math.max(36, (int) ((line2Right - line2Left) * 0.45));
        String clippedRight = DiagnosticTheme.truncateToWidth(font, rightInfo, maxRightW);
        int rightInfoW = font.width(clippedRight);
        DiagnosticTheme.drawRightAligned(gui, font, clippedRight, line2Right, line2Y, rightColor);

        int provAvail = Math.max(20, (line2Right - rightInfoW - 6) - line2Left);
        String provText = formatSlotCompact(slot);
        if (slot != null && !slot.chunkLoaded()) {
            provText = "[" + Component.translatable("ae2toolkit.ui.pattern.audit.unloaded_pill").getString() + "] " + provText;
        } else if (slot != null && !slot.editable()) {
            provText = "[" + Component.translatable("ae2toolkit.ui.pattern.audit.readonly_pill").getString() + "] " + provText;
        }
        String clippedProv = DiagnosticTheme.truncateToWidth(font, provText, provAvail);
        gui.drawString(font, clippedProv, line2Left, line2Y, DiagnosticTheme.TEXT_SECONDARY, false);

        if (hovered && !cbHovered && !locHovered && !depHovered) {
            this.pendingTooltip = buildAuditEntryTooltip(entry);
        }
    }

    private boolean handleAuditClick(double mouseX, double mouseY) {
        if (this.auditSearchClearRect.contains(mouseX, mouseY)) {
            this.auditSearch = "";
            this.auditSearchCursor = 0;
            this.focusField = FocusField.AUDIT_SEARCH;
            sendAuditRefresh(0);
            DiagnosticTheme.playClickSound();
            return true;
        }

        if (this.auditSearchRect.contains(mouseX, mouseY)) {
            this.focusField = FocusField.AUDIT_SEARCH;
            this.auditSearchCursor = this.auditSearch.length();
            return true;
        }

        this.focusField = FocusField.NONE;

        if (this.auditInvalidOnlyRect.contains(mouseX, mouseY)) {
            this.invalidOnly = !this.invalidOnly;
            this.auditScrollOffset = 0.0;
            sendAuditRefresh(0);
            DiagnosticTheme.playClickSound();
            return true;
        }

        if (this.auditRefreshRect.contains(mouseX, mouseY)) {
            sendAuditRefresh(this.auditPage);
            DiagnosticTheme.playClickSound();
            return true;
        }

        if (this.auditPrevPageRect.contains(mouseX, mouseY) && this.auditPage > 0) {
            this.auditScrollOffset = 0.0;
            sendAuditRefresh(this.auditPage - 1);
            DiagnosticTheme.playClickSound();
            return true;
        }

        if (this.auditNextPageRect.contains(mouseX, mouseY) && this.auditPage < this.auditTotalPages - 1) {
            this.auditScrollOffset = 0.0;
            sendAuditRefresh(this.auditPage + 1);
            DiagnosticTheme.playClickSound();
            return true;
        }

        if (this.listBodyRect.contains(mouseX, mouseY)) {
            for (AuditCheckboxHit hit : this.auditCheckboxHits) {
                if (hit.rect().contains(mouseX, mouseY)) {
                    if (!this.selectedSlotKeys.remove(hit.slotKey())) {
                        this.selectedSlotKeys.add(hit.slotKey());
                    }
                    if (this.replaceScope == ReplaceScope.SELECTED_SLOTS) {
                        this.latestPreview = null;
                    }
                    DiagnosticTheme.playClickSound();
                    return true;
                }
            }
            for (LocateBtnHit hit : this.locateBtnHits) {
                if (hit.rect().contains(mouseX, mouseY)) {
                    sendLocateSlot(hit.slot(), hit.label());
                    return true;
                }
            }
            for (AuditDepBtnHit hit : this.auditDepBtnHits) {
                if (hit.rect().contains(mouseX, mouseY)) {
                    jumpToDependencyQuery(hit.targetKey());
                    return true;
                }
            }
        }

        return false;
    }

    private void sendAuditRefresh(int targetPage) {
        int safePage = Math.max(0, targetPage);
        String filter = computeEffectiveAuditFilter();
        PacketDistributor.sendToServer(PatternActionPayload.refreshIndex(this.gridId, safePage, filter));
        this.toastCallback.accept(Component.translatable("ae2toolkit.ui.pattern.toast.refreshing"));
    }

    private String computeEffectiveAuditFilter() {
        String trimmed = this.auditSearch.trim();
        if (!trimmed.isEmpty()) {
            return trimmed;
        }
        return this.invalidOnly ? "invalid" : "";
    }

    private List<PatternEntrySnapshot> getVisibleAuditEntries() {
        List<PatternEntrySnapshot> base = this.auditEntries;
        if (base.isEmpty()) {
            return List.of();
        }
        String trimmed = this.auditSearch.trim();
        if (!trimmed.isEmpty()) {
            base = PatternValidator.filterEntries(base, trimmed);
        }
        if (!this.invalidOnly) {
            return base;
        }
        List<PatternEntrySnapshot> filtered = new ArrayList<>();
        for (PatternEntrySnapshot e : base) {
            if (!e.valid()) {
                filtered.add(e);
            }
        }
        return filtered;
    }

    private int countAuditValid() {
        int valid = 0;
        for (PatternEntrySnapshot entry : this.auditEntries) {
            if (entry.valid()) {
                valid++;
            }
        }
        return valid;
    }

    private void jumpToDependencyQuery(String targetKey) {
        this.activeSubTab = SubTab.DEPENDENCY;
        this.focusField = FocusField.NONE;
        this.depQueryInput = targetKey;
        this.depQueryCursor = targetKey.length();
        this.activeDepSection = DepSection.UPSTREAM;
        this.depScrollOffset = 0.0;
        DiagnosticTheme.playClickSound();
        submitDependencyQuery();
    }

    private static String resolveDependencyTargetKey(PatternEntrySnapshot entry) {
        PatternStackRef primary = entry.primaryOutput();
        if (primary != null && !primary.keyId().isBlank()) {
            return primary.qualifiedKey();
        }
        return entry.patternKey();
    }

    // ==================== Sub-tab 1: 依赖查询 (T16) ====================

    private void renderDependencyTab(GuiGraphics gui, Font font, int x, int y, int w, int h, int mouseX, int mouseY) {
        boolean narrow = w < 320;
        int topH;

        if (!narrow) {
            renderDepQueryBarSingle(gui, font, x, y, w, TOOLBAR_H, mouseX, mouseY);
            topH = TOOLBAR_H;
        } else {
            renderDepQueryBarCompact(gui, font, x, y, w, TOOLBAR_H, 16, mouseX, mouseY);
            topH = TOOLBAR_H + 2 + 16;
        }

        // 4 个区块切换胶囊
        int pillY = y + topH + TOOLBAR_GAP;
        renderDepSectionPills(gui, font, x, pillY, w, PILL_BAR_H, mouseX, mouseY);

        // 底部导入批量替换栏
        int footerY = y + h - FOOTER_H;
        int listY = pillY + PILL_BAR_H + TOOLBAR_GAP;
        int listH = Math.max(0, footerY - TOOLBAR_GAP - listY);

        if (listH > 4) {
            renderDepContentPanel(gui, font, x, listY, w, listH, mouseX, mouseY);
        }

        if (footerY >= pillY + PILL_BAR_H) {
            renderDepFooter(gui, font, x, footerY, w, FOOTER_H, mouseX, mouseY);
        }
    }

    private void renderDepQueryBarSingle(GuiGraphics gui, Font font, int x, int y, int w, int h, int mouseX, int mouseY) {
        String queryBtnLabel = Component.translatable("ae2toolkit.ui.pattern.dep.query_btn").getString();
        int queryBtnW = Math.min(54, Math.max(34, font.width(queryBtnLabel) + 12));
        int queryBtnX = x + w - queryBtnW;
        this.depQueryBtnRect = new Rect(queryBtnX, y, queryBtnW, h);
        boolean queryHovered = this.depQueryBtnRect.contains(mouseX, mouseY);
        drawMiniButton(gui, font, queryBtnLabel, queryBtnX, y, queryBtnW, h, true, queryHovered, DiagnosticTheme.ACCENT_FLUIX);
        if (queryHovered) {
            this.pendingTooltip = List.of(
                    Component.translatable("ae2toolkit.ui.pattern.dep.tooltip.query").withStyle(ChatFormatting.LIGHT_PURPLE)
            );
        }

        String depthLabel = Component.translatable("ae2toolkit.ui.pattern.dep.depth", currentDepDepth()).getString();
        int depthW = Math.min(64, Math.max(40, font.width(depthLabel) + 10));
        int depthX = queryBtnX - 3 - depthW;
        this.depDepthBtnRect = new Rect(depthX, y, depthW, h);
        boolean depthHovered = this.depDepthBtnRect.contains(mouseX, mouseY);
        drawMiniButton(gui, font, depthLabel, depthX, y, depthW, h, true, depthHovered, DiagnosticTheme.ACCENT_CYAN);
        if (depthHovered) {
            this.pendingTooltip = List.of(
                    Component.translatable("ae2toolkit.ui.pattern.dep.tooltip.depth").withStyle(ChatFormatting.AQUA)
            );
        }

        int inputW = Math.max(40, depthX - 3 - x);
        renderDepQueryInput(gui, font, x, y, inputW, h, mouseX, mouseY);
    }

    private void renderDepQueryBarCompact(GuiGraphics gui, Font font, int x, int y, int w, int row1H, int row2H, int mouseX, int mouseY) {
        renderDepQueryInput(gui, font, x, y, w, row1H, mouseX, mouseY);

        int r2Y = y + row1H + 2;
        String depthLabel = Component.translatable("ae2toolkit.ui.pattern.dep.depth", currentDepDepth()).getString();
        int depthW = Math.max(44, (w - 3) / 2);
        this.depDepthBtnRect = new Rect(x, r2Y, depthW, row2H);
        boolean depthHovered = this.depDepthBtnRect.contains(mouseX, mouseY);
        drawMiniButton(gui, font, depthLabel, x, r2Y, depthW, row2H, true, depthHovered, DiagnosticTheme.ACCENT_CYAN);
        if (depthHovered) {
            this.pendingTooltip = List.of(
                    Component.translatable("ae2toolkit.ui.pattern.dep.tooltip.depth").withStyle(ChatFormatting.AQUA)
            );
        }

        int queryBtnX = x + depthW + 3;
        int queryBtnW = Math.max(30, w - depthW - 3);
        String queryBtnLabel = Component.translatable("ae2toolkit.ui.pattern.dep.query_btn").getString();
        this.depQueryBtnRect = new Rect(queryBtnX, r2Y, queryBtnW, row2H);
        boolean queryHovered = this.depQueryBtnRect.contains(mouseX, mouseY);
        drawMiniButton(gui, font, queryBtnLabel, queryBtnX, r2Y, queryBtnW, row2H, true, queryHovered, DiagnosticTheme.ACCENT_FLUIX);
        if (queryHovered) {
            this.pendingTooltip = List.of(
                    Component.translatable("ae2toolkit.ui.pattern.dep.tooltip.query").withStyle(ChatFormatting.LIGHT_PURPLE)
            );
        }
    }

    private void renderDepQueryInput(GuiGraphics gui, Font font, int x, int y, int w, int h, int mouseX, int mouseY) {
        this.depQueryRect = new Rect(x, y, w, h);
        boolean showClear = !this.depQueryInput.isEmpty() && w >= 48;
        int clearW = showClear ? 13 : 0;
        if (showClear) {
            this.depQueryClearRect = new Rect(x + w - clearW - 1, y + 1, clearW, h - 2);
        }
        String hint = Component.translatable("ae2toolkit.ui.pattern.dep.query_hint").getString();
        renderInlineTextField(gui, font, x, y, w, h, this.depQueryInput, this.depQueryCursor, hint,
                this.focusField == FocusField.DEP_QUERY, clearW);
        if (showClear) {
            drawClearCross(gui, font, this.depQueryClearRect, mouseX, mouseY);
        }
    }

    private void renderDepSectionPills(GuiGraphics gui, Font font, int x, int y, int w, int h, int mouseX, int mouseY) {
        int upCount = this.dependencyResult != null ? this.dependencyResult.upstreamNodes().size() : 0;
        int downCount = this.dependencyResult != null ? this.dependencyResult.downstreamNodes().size() : 0;
        int missCount = this.dependencyResult != null ? this.dependencyResult.missingProducers().size() : 0;
        int cycCount = this.dependencyResult != null ? this.dependencyResult.cycles().size() : 0;

        String[] labels = {
                Component.translatable("ae2toolkit.ui.pattern.dep.section.upstream", upCount).getString(),
                Component.translatable("ae2toolkit.ui.pattern.dep.section.downstream", downCount).getString(),
                Component.translatable("ae2toolkit.ui.pattern.dep.section.missing", missCount).getString(),
                Component.translatable("ae2toolkit.ui.pattern.dep.section.cycles", cycCount).getString()
        };
        int[] accents = {
                DiagnosticTheme.ACCENT_CYAN,
                DiagnosticTheme.ACCENT_FLUIX,
                DiagnosticTheme.STATUS_DANGER,
                DiagnosticTheme.STATUS_WARN
        };
        boolean[] alert = {false, false, missCount > 0, cycCount > 0};

        DepSection[] sections = DepSection.values();
        int gap = 3;
        int pillW = Math.max(24, (w - gap * (sections.length - 1)) / sections.length);
        int cx = x;

        for (int i = 0; i < sections.length; i++) {
            int curW = (i == sections.length - 1) ? Math.max(24, x + w - cx) : pillW;
            Rect rect = new Rect(cx, y, curW, h);
            this.depSectionRects[i] = rect;
            boolean active = this.activeDepSection == sections[i];
            boolean hovered = rect.contains(mouseX, mouseY);

            int bg = active ? DiagnosticTheme.BTN_BG_ACTIVE : (hovered ? DiagnosticTheme.BTN_BG_HOVER : DiagnosticTheme.BTN_BG);
            int border = active ? accents[i] : (hovered ? DiagnosticTheme.BORDER_FOCUS : DiagnosticTheme.BORDER_INNER);
            int fg = active ? DiagnosticTheme.TEXT_PRIMARY
                    : (alert[i] ? accents[i] : DiagnosticTheme.TEXT_SECONDARY);

            DiagnosticTheme.drawPanel(gui, rect.x(), rect.y(), rect.w(), rect.h(), bg, border);
            if (active) {
                gui.fill(rect.x() + 1, rect.y() + 1, rect.x() + 3, rect.y() + rect.h() - 1, accents[i]);
            }

            String clipped = DiagnosticTheme.truncateToWidth(font, labels[i], Math.max(8, curW - 6));
            int tx = rect.x() + (curW - font.width(clipped)) / 2;
            int ty = rect.y() + (h - font.lineHeight) / 2 + 1;
            gui.drawString(font, clipped, tx, ty, fg, false);

            cx += curW + gap;
        }
    }

    private void renderDepContentPanel(GuiGraphics gui, Font font, int x, int y, int w, int h, int mouseX, int mouseY) {
        DiagnosticTheme.drawPanel(gui, x, y, w, h, DiagnosticTheme.BG_PANEL, DiagnosticTheme.BORDER_INNER);

        int bodyX = x + 1;
        int bodyY = y + 1;
        int bodyW = Math.max(0, w - 2);
        int bodyH = Math.max(0, h - 2);
        int contentW = Math.max(0, bodyW - SCROLLBAR_W - 2);
        int scrollX = bodyX + contentW + 1;

        this.listBodyRect = new Rect(bodyX, bodyY, contentW, bodyH);
        this.scrollbarRect = new Rect(scrollX, bodyY, SCROLLBAR_W, bodyH);

        if (bodyH <= 0 || contentW <= 0) {
            this.currentTotalContentH = 0;
            this.currentMaxScroll = 0.0;
            return;
        }

        if (this.dependencyResult == null) {
            this.currentTotalContentH = 0;
            this.currentMaxScroll = 0.0;
            this.depScrollOffset = 0.0;
            drawCenteredWrappedMessage(gui, font,
                    Component.translatable("ae2toolkit.ui.pattern.dep.empty_no_query"),
                    bodyX + 10, bodyY, contentW - 20, bodyH, DiagnosticTheme.TEXT_MUTED);
            renderScrollbar(gui, this.scrollbarRect, 0, 0.0, 0.0, mouseX, mouseY);
            return;
        }

        switch (this.activeDepSection) {
            case UPSTREAM -> renderDepTreeSection(gui, font, this.dependencyResult.upstreamNodes(), true,
                    bodyX, bodyY, contentW, bodyH, mouseX, mouseY);
            case DOWNSTREAM -> renderDepTreeSection(gui, font, this.dependencyResult.downstreamNodes(), false,
                    bodyX, bodyY, contentW, bodyH, mouseX, mouseY);
            case MISSING -> renderDepMissingSection(gui, font, this.dependencyResult.missingProducers(),
                    bodyX, bodyY, contentW, bodyH, mouseX, mouseY);
            case CYCLES -> renderDepCyclesSection(gui, font, this.dependencyResult.cycles(),
                    bodyX, bodyY, contentW, bodyH, mouseX, mouseY);
        }
    }

    private void renderDepTreeSection(
            GuiGraphics gui,
            Font font,
            List<DependencyTreeNode> nodes,
            boolean upstream,
            int bodyX,
            int bodyY,
            int contentW,
            int bodyH,
            int mouseX,
            int mouseY
    ) {
        if (nodes.isEmpty()) {
            this.currentTotalContentH = 0;
            this.currentMaxScroll = 0.0;
            this.depScrollOffset = 0.0;
            drawCenteredWrappedMessage(gui, font,
                    Component.translatable(upstream
                            ? "ae2toolkit.ui.pattern.dep.empty_upstream"
                            : "ae2toolkit.ui.pattern.dep.empty_downstream"),
                    bodyX + 10, bodyY, contentW - 20, bodyH, DiagnosticTheme.TEXT_MUTED);
            renderScrollbar(gui, this.scrollbarRect, 0, 0.0, 0.0, mouseX, mouseY);
            return;
        }

        Set<Integer> collapsed = upstream ? this.collapsedUpstream : this.collapsedDownstream;
        List<VisibleTreeRow> visibleRows = buildVisibleTreeRows(nodes, collapsed);

        this.currentTotalContentH = computeFixedListHeight(visibleRows.size(), DEP_TREE_ROW_H, DEP_TREE_ROW_GAP);
        this.currentMaxScroll = Math.max(0.0, this.currentTotalContentH - bodyH);
        this.depScrollOffset = clamp(this.depScrollOffset, 0.0, this.currentMaxScroll);

        int clipL = Math.max(bodyX, this.panelRect.x());
        int clipT = Math.max(bodyY, this.panelRect.y());
        int clipR = Math.min(bodyX + contentW, this.panelRect.x() + this.panelRect.w());
        int clipB = Math.min(bodyY + bodyH, this.panelRect.y() + this.panelRect.h());
        boolean mouseInBody = this.listBodyRect.contains(mouseX, mouseY);

        if (clipR > clipL && clipB > clipT) {
            gui.enableScissor(clipL, clipT, clipR, clipB);
            try {
                int rowX = bodyX + 2;
                int rowW = Math.max(24, contentW - 4);
                int scrollPx = (int) Math.round(this.depScrollOffset);
                int indentStep = rowW >= 320 ? 12 : 8;
                int maxIndent = Math.max(24, rowW / 3);

                for (int i = 0; i < visibleRows.size(); i++) {
                    VisibleTreeRow row = visibleRows.get(i);
                    int rowY = bodyY + LIST_PAD + i * (DEP_TREE_ROW_H + DEP_TREE_ROW_GAP) - scrollPx;
                    if (rowY + DEP_TREE_ROW_H <= clipT || rowY >= clipB) {
                        continue;
                    }
                    renderDepTreeRow(gui, font, row, upstream, i, rowX, rowY, rowW, DEP_TREE_ROW_H,
                            indentStep, maxIndent, clipT, clipB, mouseX, mouseY, mouseInBody);
                }
            } finally {
                gui.disableScissor();
            }
        }

        renderScrollbar(gui, this.scrollbarRect, this.currentTotalContentH, this.depScrollOffset, this.currentMaxScroll, mouseX, mouseY);
    }

    private void renderDepTreeRow(
            GuiGraphics gui,
            Font font,
            VisibleTreeRow row,
            boolean upstream,
            int visualIndex,
            int x,
            int y,
            int w,
            int h,
            int indentStep,
            int maxIndent,
            int clipT,
            int clipB,
            int mouseX,
            int mouseY,
            boolean mouseInBody
    ) {
        DependencyTreeNode node = row.node();
        Rect rowHit = clampRectVertical(new Rect(x, y, w, h), clipT, clipB);
        boolean hovered = mouseInBody && rowHit.contains(mouseX, mouseY);

        int bg;
        if (node.missingProducer()) {
            bg = hovered ? DiagnosticTheme.ROW_PROBLEM_HOVER : DiagnosticTheme.ROW_PROBLEM;
        } else if (node.cycle()) {
            bg = hovered ? COLOR_CYCLE_HOVER : COLOR_CYCLE_BG;
        } else if (hovered) {
            bg = DiagnosticTheme.ROW_HOVER;
        } else {
            bg = (visualIndex % 2 == 0) ? DiagnosticTheme.ROW_EVEN : DiagnosticTheme.ROW_ODD;
        }

        gui.fill(x, y, x + w, y + h, bg);
        if (node.missingProducer()) {
            gui.fill(x, y, x + 2, y + h, DiagnosticTheme.STATUS_DANGER);
        } else if (node.cycle()) {
            gui.fill(x, y, x + 2, y + h, DiagnosticTheme.STATUS_WARN);
        }

        if (row.hasChildren() && rowHit.h() > 0) {
            this.treeToggleHits.add(new TreeToggleHit(row.nodeIndex(), upstream, rowHit));
        }

        int indent = Math.min(maxIndent, Math.max(0, node.depth()) * indentStep);
        if (node.depth() > 0) {
            int guideX = x + 4 + Math.max(0, indent - indentStep / 2);
            gui.fill(guideX, y, guideX + 1, y + h, COLOR_TREE_GUIDE);
            gui.fill(guideX, y + h / 2, x + 4 + indent, y + h / 2 + 1, COLOR_TREE_GUIDE);
        }

        int cursorX = x + 5 + indent;
        int textY = y + (h - font.lineHeight) / 2 + 1;

        // 展开/折叠箭头
        if (row.hasChildren()) {
            String chevron = row.collapsed() ? "▶" : "▼";
            gui.drawString(font, chevron, cursorX, textY, DiagnosticTheme.ACCENT_CYAN, false);
            cursorX += 9;
        } else {
            cursorX += 4;
        }

        // 节点类型徽章
        boolean isPattern = node.nodeKind() == DependencyTreeNode.NodeKind.PATTERN;
        String kindText = Component.translatable(isPattern
                ? "ae2toolkit.ui.pattern.dep.badge_pattern"
                : "ae2toolkit.ui.pattern.dep.badge_item").getString();
        int badgeY = y + (h - 11) / 2;
        cursorX += DiagnosticTheme.drawBadge(gui, font, kindText, cursorX, badgeY,
                isPattern ? DiagnosticTheme.ACCENT_FLUIX_DIM : DiagnosticTheme.ACCENT_CYAN_DIM,
                isPattern ? DiagnosticTheme.ACCENT_FLUIX : DiagnosticTheme.ACCENT_CYAN) + 3;

        // 右侧元素：先排 [定位] 按钮（若为 PATTERN 且带 slotRef），再排 状态徽章 / 库存
        int rightX = x + w - 4;
        boolean locHovered = false;
        if (isPattern && node.slotRef() != null) {
            String locLabel = Component.translatable("ae2toolkit.ui.pattern.audit.btn_locate").getString();
            int locW = Math.min(36, Math.max(22, font.width(locLabel) + 8));
            int locH = Math.min(14, h - 4);
            int locX = rightX - locW;
            int locY = y + (h - locH) / 2;
            Rect locHit = clampRectVertical(new Rect(locX, locY, locW, locH), clipT, clipB);
            locHovered = mouseInBody && locHit.contains(mouseX, mouseY);
            if (locHit.h() > 0) {
                this.locateBtnHits.add(new LocateBtnHit(node.slotRef(), node.label(), locHit));
            }
            drawMiniButton(gui, font, locLabel, locX, locY, locW, locH, true, locHovered, DiagnosticTheme.ACCENT_CYAN);
            if (locHovered) {
                this.pendingTooltip = List.of(
                        Component.translatable("ae2toolkit.ui.pattern.audit.tooltip.locate").withStyle(ChatFormatting.AQUA)
                );
            }
            rightX = locX - 4;
        }

        if (node.cycle() && rightX - cursorX > 40) {
            String cycLabel = Component.translatable("ae2toolkit.ui.pattern.dep.badge_cycle").getString();
            int cw = font.width(cycLabel) + 6;
            rightX -= cw;
            DiagnosticTheme.drawBadge(gui, font, cycLabel, rightX, badgeY, COLOR_BADGE_WARN_BG, DiagnosticTheme.STATUS_WARN);
            rightX -= 3;
        }

        if (node.missingProducer() && rightX - cursorX > 40) {
            String missLabel = Component.translatable("ae2toolkit.ui.pattern.dep.badge_missing").getString();
            int mw = font.width(missLabel) + 6;
            rightX -= mw;
            DiagnosticTheme.drawBadge(gui, font, missLabel, rightX, badgeY, COLOR_BADGE_DANGER_BG, DiagnosticTheme.STATUS_DANGER);
            rightX -= 3;
        }

        if (!isPattern && (!upstream || node.networkStored() > 0L) && rightX - cursorX > 46) {
            String stockStr = Component.translatable("ae2toolkit.ui.pattern.dep.stock", formatCompactLong(node.networkStored())).getString();
            int sw = font.width(stockStr);
            int stockColor = node.networkStored() > 0L
                    ? DiagnosticTheme.STATUS_OK
                    : (node.missingProducer() ? DiagnosticTheme.STATUS_DANGER : DiagnosticTheme.TEXT_MUTED);
            DiagnosticTheme.drawRightAligned(gui, font, stockStr, rightX, textY, stockColor);
            rightX -= sw + 5;
        }

        // 主文本
        String mainText = node.amount() > 0L
                ? node.label() + " x" + formatCompactLong(node.amount())
                : node.label();
        int mainAvail = Math.max(12, rightX - cursorX);
        String clipped = DiagnosticTheme.truncateToWidth(font, mainText, mainAvail);
        int textColor = node.missingProducer() ? DiagnosticTheme.STATUS_DANGER
                : (node.cycle() ? DiagnosticTheme.STATUS_WARN : DiagnosticTheme.TEXT_PRIMARY);
        gui.drawString(font, clipped, cursorX, textY, textColor, false);

        if (hovered && !locHovered) {
            this.pendingTooltip = buildDepNodeTooltip(node, row.hasChildren());
        }
    }

    private void renderDepMissingSection(
            GuiGraphics gui,
            Font font,
            List<MissingProducerEntry> missing,
            int bodyX,
            int bodyY,
            int contentW,
            int bodyH,
            int mouseX,
            int mouseY
    ) {
        if (missing.isEmpty()) {
            this.currentTotalContentH = 0;
            this.currentMaxScroll = 0.0;
            this.depScrollOffset = 0.0;
            drawCenteredWrappedMessage(gui, font,
                    Component.translatable("ae2toolkit.ui.pattern.dep.empty_missing"),
                    bodyX + 10, bodyY, contentW - 20, bodyH, DiagnosticTheme.STATUS_OK);
            renderScrollbar(gui, this.scrollbarRect, 0, 0.0, 0.0, mouseX, mouseY);
            return;
        }

        this.currentTotalContentH = computeFixedListHeight(missing.size(), MISSING_ROW_H, MISSING_ROW_GAP);
        this.currentMaxScroll = Math.max(0.0, this.currentTotalContentH - bodyH);
        this.depScrollOffset = clamp(this.depScrollOffset, 0.0, this.currentMaxScroll);

        int clipL = Math.max(bodyX, this.panelRect.x());
        int clipT = Math.max(bodyY, this.panelRect.y());
        int clipR = Math.min(bodyX + contentW, this.panelRect.x() + this.panelRect.w());
        int clipB = Math.min(bodyY + bodyH, this.panelRect.y() + this.panelRect.h());
        boolean mouseInBody = this.listBodyRect.contains(mouseX, mouseY);

        if (clipR > clipL && clipB > clipT) {
            gui.enableScissor(clipL, clipT, clipR, clipB);
            try {
                int cardX = bodyX + 2;
                int cardW = Math.max(24, contentW - 4);
                int scrollPx = (int) Math.round(this.depScrollOffset);

                for (int i = 0; i < missing.size(); i++) {
                    MissingProducerEntry entry = missing.get(i);
                    int cardY = bodyY + LIST_PAD + i * (MISSING_ROW_H + MISSING_ROW_GAP) - scrollPx;
                    if (cardY + MISSING_ROW_H <= clipT || cardY >= clipB) {
                        continue;
                    }
                    renderMissingProducerRow(gui, font, entry, cardX, cardY, cardW, MISSING_ROW_H, clipT, clipB, mouseX, mouseY, mouseInBody);
                }
            } finally {
                gui.disableScissor();
            }
        }

        renderScrollbar(gui, this.scrollbarRect, this.currentTotalContentH, this.depScrollOffset, this.currentMaxScroll, mouseX, mouseY);
    }

    private void renderMissingProducerRow(
            GuiGraphics gui,
            Font font,
            MissingProducerEntry entry,
            int x,
            int y,
            int w,
            int h,
            int clipT,
            int clipB,
            int mouseX,
            int mouseY,
            boolean mouseInBody
    ) {
        Rect rowHit = clampRectVertical(new Rect(x, y, w, h), clipT, clipB);
        boolean hovered = mouseInBody && rowHit.contains(mouseX, mouseY);
        int bg = hovered ? DiagnosticTheme.ROW_PROBLEM_HOVER : DiagnosticTheme.ROW_PROBLEM;
        DiagnosticTheme.drawPanel(gui, x, y, w, h, bg, hovered ? DiagnosticTheme.STATUS_DANGER : DiagnosticTheme.BORDER_INNER);
        gui.fill(x, y, x + 2, y + h, DiagnosticTheme.STATUS_DANGER);

        // 第 1 行：缺产徽章 + 名称 + 右侧 [定位]
        int line1Y = y + 3;
        int cursorX = x + 6;
        String badge = Component.translatable("ae2toolkit.ui.pattern.dep.badge_missing").getString();
        cursorX += DiagnosticTheme.drawBadge(gui, font, badge, cursorX, line1Y, COLOR_BADGE_DANGER_BG, DiagnosticTheme.STATUS_DANGER) + 4;

        int rightX = x + w - 4;
        boolean locHovered = false;
        PatternSlotRef firstSlot = entry.affectedSlots().isEmpty() ? null : entry.affectedSlots().get(0);
        if (firstSlot != null) {
            String locLabel = Component.translatable("ae2toolkit.ui.pattern.audit.btn_locate").getString();
            int locW = Math.min(38, Math.max(22, font.width(locLabel) + 8));
            int locX = rightX - locW;
            int locY = y + 2;
            Rect locHit = clampRectVertical(new Rect(locX, locY, locW, 13), clipT, clipB);
            locHovered = mouseInBody && locHit.contains(mouseX, mouseY);
            if (locHit.h() > 0) {
                this.locateBtnHits.add(new LocateBtnHit(firstSlot, entry.displayName(), locHit));
            }
            drawMiniButton(gui, font, locLabel, locX, locY, locW, 13, true, locHovered, DiagnosticTheme.ACCENT_CYAN);
            if (locHovered) {
                this.pendingTooltip = List.of(
                        Component.translatable("ae2toolkit.ui.pattern.audit.tooltip.locate").withStyle(ChatFormatting.AQUA)
                );
            }
            rightX = locX - 4;
        }

        String name = DiagnosticTheme.truncateToWidth(font, entry.displayName(), Math.max(12, rightX - cursorX));
        gui.drawString(font, name, cursorX, line1Y + 2, DiagnosticTheme.TEXT_PRIMARY, false);

        // 第 2 行：qualifiedKey + 库存 + 影响样板数
        int line2Y = y + 18;
        String affectedStr = Component.translatable("ae2toolkit.ui.pattern.dep.affected_count",
                Math.max(entry.affectedPatternKeys().size(), entry.affectedSlots().size())).getString();
        String stockStr = Component.translatable("ae2toolkit.ui.pattern.dep.stock", formatCompactLong(entry.networkStored())).getString();
        String rightMeta = stockStr + " · " + affectedStr;
        int rightMetaW = Math.min((w - 16) / 2, font.width(rightMeta));
        String clippedRight = DiagnosticTheme.truncateToWidth(font, rightMeta, rightMetaW);
        DiagnosticTheme.drawRightAligned(gui, font, clippedRight, x + w - 4, line2Y, DiagnosticTheme.STATUS_WARN);

        int keyAvail = Math.max(16, (x + w - 4 - font.width(clippedRight) - 6) - (x + 6));
        String clippedKey = DiagnosticTheme.truncateToWidth(font, entry.qualifiedKey(), keyAvail);
        gui.drawString(font, clippedKey, x + 6, line2Y, DiagnosticTheme.TEXT_MUTED, false);

        if (hovered && !locHovered) {
            this.pendingTooltip = buildMissingProducerTooltip(entry);
        }
    }

    private void renderDepCyclesSection(
            GuiGraphics gui,
            Font font,
            List<List<String>> cycles,
            int bodyX,
            int bodyY,
            int contentW,
            int bodyH,
            int mouseX,
            int mouseY
    ) {
        if (cycles.isEmpty()) {
            this.currentTotalContentH = 0;
            this.currentMaxScroll = 0.0;
            this.depScrollOffset = 0.0;
            drawCenteredWrappedMessage(gui, font,
                    Component.translatable("ae2toolkit.ui.pattern.dep.empty_cycles"),
                    bodyX + 10, bodyY, contentW - 20, bodyH, DiagnosticTheme.STATUS_OK);
            renderScrollbar(gui, this.scrollbarRect, 0, 0.0, 0.0, mouseX, mouseY);
            return;
        }

        int cardX = bodyX + 2;
        int cardW = Math.max(40, contentW - 4);
        int textMaxW = Math.max(24, cardW - 14);
        List<CycleCardLayout> layouts = new ArrayList<>(cycles.size());
        int totalH = LIST_PAD;
        for (int i = 0; i < cycles.size(); i++) {
            List<String> chain = cycles.get(i);
            String joined = String.join(" → ", chain);
            List<FormattedCharSequence> lines = font.split(Component.literal(joined), textMaxW);
            int cardH = 18 + Math.max(1, lines.size()) * (font.lineHeight + 2) + 4;
            layouts.add(new CycleCardLayout(i + 1, chain, lines, cardH));
            totalH += cardH + 3;
        }
        totalH += LIST_PAD;

        this.currentTotalContentH = totalH;
        this.currentMaxScroll = Math.max(0.0, totalH - bodyH);
        this.depScrollOffset = clamp(this.depScrollOffset, 0.0, this.currentMaxScroll);

        int clipL = Math.max(bodyX, this.panelRect.x());
        int clipT = Math.max(bodyY, this.panelRect.y());
        int clipR = Math.min(bodyX + contentW, this.panelRect.x() + this.panelRect.w());
        int clipB = Math.min(bodyY + bodyH, this.panelRect.y() + this.panelRect.h());
        boolean mouseInBody = this.listBodyRect.contains(mouseX, mouseY);

        if (clipR > clipL && clipB > clipT) {
            gui.enableScissor(clipL, clipT, clipR, clipB);
            try {
                int cursorY = bodyY + LIST_PAD - (int) Math.round(this.depScrollOffset);
                for (CycleCardLayout layout : layouts) {
                    int cardH = layout.height();
                    if (cursorY + cardH > clipT && cursorY < clipB) {
                        Rect hit = clampRectVertical(new Rect(cardX, cursorY, cardW, cardH), clipT, clipB);
                        boolean hovered = mouseInBody && hit.contains(mouseX, mouseY);
                        int bg = hovered ? COLOR_CYCLE_HOVER : COLOR_CYCLE_BG;
                        DiagnosticTheme.drawPanel(gui, cardX, cursorY, cardW, cardH, bg,
                                hovered ? DiagnosticTheme.STATUS_WARN : DiagnosticTheme.BORDER_INNER);
                        gui.fill(cardX, cursorY, cardX + 3, cursorY + cardH, DiagnosticTheme.STATUS_WARN);

                        String label = Component.translatable("ae2toolkit.ui.pattern.dep.cycle_label", layout.index()).getString();
                        DiagnosticTheme.drawBadge(gui, font, label, cardX + 6, cursorY + 3,
                                COLOR_BADGE_WARN_BG, DiagnosticTheme.STATUS_WARN);

                        int ly = cursorY + 17;
                        for (FormattedCharSequence seq : layout.lines()) {
                            gui.drawString(font, seq, cardX + 7, ly, DiagnosticTheme.TEXT_PRIMARY, false);
                            ly += font.lineHeight + 2;
                        }

                        if (hovered) {
                            List<Component> tips = new ArrayList<>();
                            tips.add(Component.translatable("ae2toolkit.ui.pattern.dep.cycle_label", layout.index())
                                    .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD));
                            for (int step = 0; step < layout.chain().size(); step++) {
                                String prefix = step == 0 ? "  " : "→ ";
                                tips.add(Component.literal(prefix + layout.chain().get(step)).withStyle(ChatFormatting.GRAY));
                            }
                            this.pendingTooltip = tips;
                        }
                    }
                    cursorY += cardH + 3;
                }
            } finally {
                gui.disableScissor();
            }
        }

        renderScrollbar(gui, this.scrollbarRect, this.currentTotalContentH, this.depScrollOffset, this.currentMaxScroll, mouseX, mouseY);
    }

    private void renderDepFooter(GuiGraphics gui, Font font, int x, int y, int w, int h, int mouseX, int mouseY) {
        String btnLabel = Component.translatable("ae2toolkit.ui.pattern.dep.use_for_replace").getString();
        int maxBtnW = Math.max(76, (int) (w * 0.56));
        String clippedBtn = DiagnosticTheme.truncateToWidth(font, btnLabel, maxBtnW - 10);
        int btnW = Math.min(maxBtnW, Math.max(64, font.width(clippedBtn) + 10));
        int btnX = x + w - btnW;
        this.depUseForReplaceRect = new Rect(btnX, y, btnW, h);
        this.depUseForReplaceEnabled = this.dependencyResult != null && !this.dependencySlotKeys.isEmpty();

        boolean hovered = this.depUseForReplaceRect.contains(mouseX, mouseY);
        drawMiniButton(gui, font, clippedBtn, btnX, y, btnW, h,
                this.depUseForReplaceEnabled, this.depUseForReplaceEnabled && hovered, DiagnosticTheme.ACCENT_FLUIX);
        if (hovered) {
            this.pendingTooltip = List.of(this.depUseForReplaceEnabled
                    ? Component.translatable("ae2toolkit.ui.pattern.dep.tooltip.use_for_replace", this.dependencySlotKeys.size())
                            .withStyle(ChatFormatting.LIGHT_PURPLE)
                    : Component.translatable("ae2toolkit.ui.pattern.dep.tooltip.use_for_replace_empty")
                            .withStyle(ChatFormatting.GRAY));
        }

        int summaryAvail = Math.max(10, btnX - x - 6);
        if (this.dependencyResult != null && summaryAvail > 24) {
            String summary = Component.translatable(
                    "ae2toolkit.ui.pattern.dep.summary",
                    this.dependencyResult.queryKey(),
                    this.dependencyResult.validPatterns(),
                    this.dependencyResult.invalidPatterns()
            ).getString();
            String clipped = DiagnosticTheme.truncateToWidth(font, summary, summaryAvail);
            gui.drawString(font, clipped, x + 2, y + (h - font.lineHeight) / 2 + 1, DiagnosticTheme.TEXT_SECONDARY, false);
        }
    }

    private boolean handleDependencyClick(double mouseX, double mouseY) {
        if (this.depQueryClearRect.contains(mouseX, mouseY)) {
            this.depQueryInput = "";
            this.depQueryCursor = 0;
            this.focusField = FocusField.DEP_QUERY;
            DiagnosticTheme.playClickSound();
            return true;
        }

        if (this.depQueryRect.contains(mouseX, mouseY)) {
            this.focusField = FocusField.DEP_QUERY;
            this.depQueryCursor = this.depQueryInput.length();
            return true;
        }

        this.focusField = FocusField.NONE;

        if (this.depDepthBtnRect.contains(mouseX, mouseY)) {
            cycleDepDepth(true);
            DiagnosticTheme.playClickSound();
            return true;
        }

        if (this.depQueryBtnRect.contains(mouseX, mouseY)) {
            DiagnosticTheme.playClickSound();
            submitDependencyQuery();
            return true;
        }

        DepSection[] sections = DepSection.values();
        for (int i = 0; i < sections.length; i++) {
            if (this.depSectionRects[i].contains(mouseX, mouseY)) {
                if (this.activeDepSection != sections[i]) {
                    this.activeDepSection = sections[i];
                    this.depScrollOffset = 0.0;
                }
                DiagnosticTheme.playClickSound();
                return true;
            }
        }

        if (this.depUseForReplaceEnabled && this.depUseForReplaceRect.contains(mouseX, mouseY)) {
            this.replaceScope = ReplaceScope.DEPENDENCY_RESULT;
            this.latestPreview = null;
            if (this.replaceSourceInput.isBlank() && this.dependencyResult != null && !this.dependencyResult.queryKey().isBlank()) {
                this.replaceSourceInput = stripItemPrefix(this.dependencyResult.queryKey());
                this.replaceSourceCursor = this.replaceSourceInput.length();
            }
            this.activeSubTab = SubTab.REPLACE;
            DiagnosticTheme.playClickSound();
            this.toastCallback.accept(Component.translatable(
                    "ae2toolkit.ui.pattern.toast.imported_dep_slots",
                    this.dependencySlotKeys.size()
            ));
            return true;
        }

        if (this.listBodyRect.contains(mouseX, mouseY)) {
            for (LocateBtnHit hit : this.locateBtnHits) {
                if (hit.rect().contains(mouseX, mouseY)) {
                    sendLocateSlot(hit.slot(), hit.label());
                    return true;
                }
            }
            for (TreeToggleHit hit : this.treeToggleHits) {
                if (hit.rect().contains(mouseX, mouseY)) {
                    Set<Integer> collapsed = hit.upstream() ? this.collapsedUpstream : this.collapsedDownstream;
                    if (!collapsed.remove(hit.nodeIndex())) {
                        collapsed.add(hit.nodeIndex());
                    }
                    DiagnosticTheme.playClickSound();
                    return true;
                }
            }
        }

        return false;
    }

    private void submitDependencyQuery() {
        String query = this.depQueryInput.trim();
        if (query.isEmpty()) {
            this.toastCallback.accept(Component.translatable("ae2toolkit.ui.pattern.toast.dep_empty_input"));
            return;
        }
        int depth = currentDepDepth();
        PacketDistributor.sendToServer(PatternActionPayload.queryDependency(this.gridId, query, depth));
        this.toastCallback.accept(Component.translatable("ae2toolkit.ui.pattern.toast.querying_dep", query, depth));
    }

    private int currentDepDepth() {
        return DEPTH_OPTIONS[clampInt(this.depDepthIndex, 0, DEPTH_OPTIONS.length - 1)];
    }

    private void cycleDepDepth(boolean forward) {
        int len = DEPTH_OPTIONS.length;
        this.depDepthIndex = forward ? (this.depDepthIndex + 1) % len : (this.depDepthIndex - 1 + len) % len;
    }

    private static List<VisibleTreeRow> buildVisibleTreeRows(List<DependencyTreeNode> nodes, Set<Integer> collapsed) {
        int n = nodes.size();
        boolean[] hasChildren = new boolean[n];
        for (int i = 0; i < n; i++) {
            int p = nodes.get(i).parentIndex();
            if (p >= 0 && p < n && p != i) {
                hasChildren[p] = true;
            }
        }

        List<VisibleTreeRow> rows = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            if (isAnyAncestorCollapsed(nodes, i, collapsed)) {
                continue;
            }
            rows.add(new VisibleTreeRow(i, nodes.get(i), hasChildren[i], collapsed.contains(i)));
        }
        return rows;
    }

    private static boolean isAnyAncestorCollapsed(List<DependencyTreeNode> nodes, int idx, Set<Integer> collapsed) {
        int p = nodes.get(idx).parentIndex();
        int guard = 0;
        int limit = nodes.size();
        while (p >= 0 && p < limit && guard++ < limit) {
            if (collapsed.contains(p)) {
                return true;
            }
            int nextP = nodes.get(p).parentIndex();
            if (nextP == p) {
                break;
            }
            p = nextP;
        }
        return false;
    }

    private static List<String> collectDependencySlotKeys(@Nullable DependencyQueryResult result) {
        if (result == null) {
            return List.of();
        }
        Set<String> keys = new LinkedHashSet<>();
        for (DependencyTreeNode node : result.upstreamNodes()) {
            if (node.slotRef() != null && node.slotRef().editable()) {
                keys.add(node.slotRef().slotKey());
            }
        }
        for (DependencyTreeNode node : result.downstreamNodes()) {
            if (node.slotRef() != null && node.slotRef().editable()) {
                keys.add(node.slotRef().slotKey());
            }
        }
        for (MissingProducerEntry miss : result.missingProducers()) {
            for (PatternSlotRef slot : miss.affectedSlots()) {
                if (slot != null && slot.editable()) {
                    keys.add(slot.slotKey());
                }
            }
        }
        return List.copyOf(keys);
    }

    // ==================== Sub-tab 2: 批量替换 (T17) ====================

    private void renderReplaceTab(GuiGraphics gui, Font font, int x, int y, int w, int h, int mouseX, int mouseY) {
        int row1H = 18;
        int row2H = 18;
        int row3H = 15;
        int gap = 3;

        // Row 1: 原原料 X 与 替换为 Y 输入框
        renderReplaceInputRow(gui, font, x, y, w, row1H, mouseX, mouseY);

        // Row 2: 范围循环按钮 + [预演 Dry-Run] + [确认执行]
        int row2Y = y + row1H + gap;
        renderReplaceActionRow(gui, font, x, row2Y, w, row2H, mouseX, mouseY);

        // Row 3: 统计条 / 备份撤销提醒条
        int row3Y = row2Y + row2H + gap;
        renderReplaceBannerRow(gui, font, x, row3Y, w, row3H, mouseX, mouseY);

        // 下方预演差异列表
        int listY = row3Y + row3H + gap;
        int listH = Math.max(0, y + h - listY);
        if (listH <= 4) {
            return;
        }

        renderReplacePreviewPanel(gui, font, x, listY, w, listH, mouseX, mouseY);
    }

    private void renderReplaceInputRow(GuiGraphics gui, Font font, int x, int y, int w, int h, int mouseX, int mouseY) {
        int midGap = 6;
        int halfW = Math.max(50, (w - midGap) / 2);

        // 左侧：原原料
        String srcLabel = Component.translatable("ae2toolkit.ui.pattern.replace.source_label").getString();
        int srcLblW = font.width(srcLabel) + 3;
        gui.drawString(font, srcLabel, x, y + (h - font.lineHeight) / 2 + 1, DiagnosticTheme.TEXT_SECONDARY, false);

        int srcBoxX = x + srcLblW;
        int srcBoxW = Math.max(30, halfW - srcLblW);
        this.replaceSourceRect = new Rect(srcBoxX, y, srcBoxW, h);
        boolean srcClear = !this.replaceSourceInput.isEmpty() && srcBoxW >= 46;
        int srcClearW = srcClear ? 13 : 0;
        if (srcClear) {
            this.replaceSourceClearRect = new Rect(srcBoxX + srcBoxW - srcClearW - 1, y + 1, srcClearW, h - 2);
        }
        renderInlineTextField(gui, font, srcBoxX, y, srcBoxW, h,
                this.replaceSourceInput, this.replaceSourceCursor,
                Component.translatable("ae2toolkit.ui.pattern.replace.source_hint").getString(),
                this.focusField == FocusField.REPLACE_SOURCE, srcClearW);
        if (srcClear) {
            drawClearCross(gui, font, this.replaceSourceClearRect, mouseX, mouseY);
        }

        // 右侧：目标物品
        int rightStart = x + halfW + midGap;
        int rightTotalW = Math.max(50, x + w - rightStart);
        String dstLabel = Component.translatable("ae2toolkit.ui.pattern.replace.target_label").getString();
        int dstLblW = font.width(dstLabel) + 3;
        gui.drawString(font, dstLabel, rightStart, y + (h - font.lineHeight) / 2 + 1, DiagnosticTheme.TEXT_SECONDARY, false);

        int dstBoxX = rightStart + dstLblW;
        int dstBoxW = Math.max(30, rightTotalW - dstLblW);
        this.replaceTargetRect = new Rect(dstBoxX, y, dstBoxW, h);
        boolean dstClear = !this.replaceTargetInput.isEmpty() && dstBoxW >= 46;
        int dstClearW = dstClear ? 13 : 0;
        if (dstClear) {
            this.replaceTargetClearRect = new Rect(dstBoxX + dstBoxW - dstClearW - 1, y + 1, dstClearW, h - 2);
        }
        renderInlineTextField(gui, font, dstBoxX, y, dstBoxW, h,
                this.replaceTargetInput, this.replaceTargetCursor,
                Component.translatable("ae2toolkit.ui.pattern.replace.target_hint").getString(),
                this.focusField == FocusField.REPLACE_TARGET, dstClearW);
        if (dstClear) {
            drawClearCross(gui, font, this.replaceTargetClearRect, mouseX, mouseY);
        }
    }

    private void renderReplaceActionRow(GuiGraphics gui, Font font, int x, int y, int w, int h, int mouseX, int mouseY) {
        // 最右侧：[确认执行] 按钮（仅当有效预演存在且 willReplaceCount > 0 时激活）
        String execLabel = Component.translatable("ae2toolkit.ui.pattern.replace.execute").getString();
        int execW = Math.min(Math.max(48, w / 4), Math.max(46, font.width(execLabel) + 12));
        int execX = x + w - execW;
        this.replaceExecuteBtnRect = new Rect(execX, y, execW, h);
        this.replaceExecuteEnabled = this.latestPreview != null
                && this.latestPreview.gridId() == this.gridId
                && this.latestPreview.willReplaceCount() > 0;

        boolean execHovered = this.replaceExecuteBtnRect.contains(mouseX, mouseY);
        drawDangerButton(gui, font, execLabel, execX, y, execW, h, this.replaceExecuteEnabled, execHovered);
        if (execHovered) {
            this.pendingTooltip = List.of(this.replaceExecuteEnabled
                    ? Component.translatable("ae2toolkit.ui.pattern.replace.tooltip.execute_ready",
                                    this.latestPreview.willReplaceCount())
                            .withStyle(ChatFormatting.RED)
                    : Component.translatable("ae2toolkit.ui.pattern.replace.tooltip.execute_disabled")
                            .withStyle(ChatFormatting.GRAY));
        }

        // 中右：[预演 Dry-Run] 按钮
        String dryLabel = Component.translatable("ae2toolkit.ui.pattern.replace.dry_run").getString();
        int dryW = Math.min(Math.max(54, w / 3), Math.max(52, font.width(dryLabel) + 12));
        int dryX = execX - 4 - dryW;
        this.replaceDryRunBtnRect = new Rect(dryX, y, dryW, h);
        boolean dryHovered = this.replaceDryRunBtnRect.contains(mouseX, mouseY);
        drawMiniButton(gui, font, dryLabel, dryX, y, dryW, h, true, dryHovered, DiagnosticTheme.ACCENT_CYAN);
        if (dryHovered) {
            this.pendingTooltip = List.of(
                    Component.translatable("ae2toolkit.ui.pattern.replace.tooltip.dry_run").withStyle(ChatFormatting.AQUA)
            );
        }

        // 左侧：范围循环按钮
        int scopeW = Math.max(48, dryX - 4 - x);
        this.replaceScopeBtnRect = new Rect(x, y, scopeW, h);
        String scopeLabel = formatReplaceScopeLabel();
        boolean scopeHovered = this.replaceScopeBtnRect.contains(mouseX, mouseY);
        int scopeAccent = switch (this.replaceScope) {
            case ALL_GRID -> DiagnosticTheme.ACCENT_CYAN;
            case DEPENDENCY_RESULT -> DiagnosticTheme.ACCENT_FLUIX;
            case SELECTED_SLOTS -> DiagnosticTheme.STATUS_WARN;
        };
        drawToggleButton(gui, font, scopeLabel, x, y, scopeW, h, true, scopeHovered, scopeAccent);
        if (scopeHovered) {
            this.pendingTooltip = List.of(
                    Component.translatable("ae2toolkit.ui.pattern.replace.tooltip.scope").withStyle(ChatFormatting.AQUA)
            );
        }
    }

    private void renderReplaceBannerRow(GuiGraphics gui, Font font, int x, int y, int w, int h, int mouseX, int mouseY) {
        DiagnosticTheme.drawPanel(gui, x, y, w, h, DiagnosticTheme.BG_CONTROL, DiagnosticTheme.BORDER_INNER);
        int textY = y + (h - font.lineHeight) / 2 + 1;
        String undoHint = Component.translatable("ae2toolkit.ui.pattern.replace.undo_hint").getString();

        if (this.latestPreview == null) {
            String clipped = DiagnosticTheme.truncateToWidth(font, undoHint, Math.max(10, w - 10));
            gui.drawString(font, clipped, x + 5, textY, DiagnosticTheme.TEXT_MUTED, false);
            if (mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h) {
                this.pendingTooltip = List.of(
                        Component.translatable("ae2toolkit.ui.pattern.replace.tooltip.undo_hint").withStyle(ChatFormatting.GRAY)
                );
            }
            return;
        }

        String summary = Component.translatable(
                "ae2toolkit.ui.pattern.replace.summary",
                this.latestPreview.willReplaceCount(),
                this.latestPreview.skippedCount(),
                this.latestPreview.unloadedSkippedCount(),
                this.latestPreview.unchangedCount()
        ).getString();

        int summaryColor = this.latestPreview.willReplaceCount() > 0
                ? DiagnosticTheme.STATUS_OK
                : DiagnosticTheme.STATUS_WARN;

        if (w >= 410) {
            int hintMaxW = Math.min(font.width(undoHint), (int) (w * 0.44));
            String clippedHint = DiagnosticTheme.truncateToWidth(font, undoHint, hintMaxW);
            DiagnosticTheme.drawRightAligned(gui, font, clippedHint, x + w - 5, textY, DiagnosticTheme.TEXT_MUTED);
            int sumAvail = Math.max(20, w - font.width(clippedHint) - 16);
            gui.drawString(font, DiagnosticTheme.truncateToWidth(font, summary, sumAvail), x + 5, textY, summaryColor, false);
        } else {
            gui.drawString(font, DiagnosticTheme.truncateToWidth(font, summary, Math.max(10, w - 10)),
                    x + 5, textY, summaryColor, false);
        }

        if (mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h) {
            this.pendingTooltip = List.of(
                    Component.literal(summary).withStyle(this.latestPreview.willReplaceCount() > 0 ? ChatFormatting.GREEN : ChatFormatting.YELLOW),
                    Component.translatable("ae2toolkit.ui.pattern.replace.tooltip.undo_hint").withStyle(ChatFormatting.GRAY)
            );
        }
    }

    private void renderReplacePreviewPanel(GuiGraphics gui, Font font, int x, int y, int w, int h, int mouseX, int mouseY) {
        DiagnosticTheme.drawPanel(gui, x, y, w, h, DiagnosticTheme.BG_PANEL, DiagnosticTheme.BORDER_INNER);

        int bodyX = x + 1;
        int bodyY = y + 1;
        int bodyW = Math.max(0, w - 2);
        int bodyH = Math.max(0, h - 2);
        int contentW = Math.max(0, bodyW - SCROLLBAR_W - 2);
        int scrollX = bodyX + contentW + 1;

        this.listBodyRect = new Rect(bodyX, bodyY, contentW, bodyH);
        this.scrollbarRect = new Rect(scrollX, bodyY, SCROLLBAR_W, bodyH);

        if (bodyH <= 0 || contentW <= 0) {
            this.currentTotalContentH = 0;
            this.currentMaxScroll = 0.0;
            return;
        }

        if (this.latestPreview == null) {
            this.currentTotalContentH = 0;
            this.currentMaxScroll = 0.0;
            this.replaceScrollOffset = 0.0;
            drawCenteredWrappedMessage(gui, font,
                    Component.translatable("ae2toolkit.ui.pattern.replace.empty_guide"),
                    bodyX + 10, bodyY, contentW - 20, bodyH, DiagnosticTheme.TEXT_MUTED);
            renderScrollbar(gui, this.scrollbarRect, 0, 0.0, 0.0, mouseX, mouseY);
            return;
        }

        List<DryRunEntry> entries = this.latestPreview.entries();
        if (entries.isEmpty()) {
            this.currentTotalContentH = 0;
            this.currentMaxScroll = 0.0;
            this.replaceScrollOffset = 0.0;
            drawCenteredWrappedMessage(gui, font,
                    Component.translatable("ae2toolkit.ui.pattern.replace.empty_entries"),
                    bodyX + 10, bodyY, contentW - 20, bodyH, DiagnosticTheme.TEXT_MUTED);
            renderScrollbar(gui, this.scrollbarRect, 0, 0.0, 0.0, mouseX, mouseY);
            return;
        }

        this.currentTotalContentH = computeFixedListHeight(entries.size(), DRYRUN_ROW_H, DRYRUN_ROW_GAP);
        this.currentMaxScroll = Math.max(0.0, this.currentTotalContentH - bodyH);
        this.replaceScrollOffset = clamp(this.replaceScrollOffset, 0.0, this.currentMaxScroll);

        int clipL = Math.max(bodyX, this.panelRect.x());
        int clipT = Math.max(bodyY, this.panelRect.y());
        int clipR = Math.min(bodyX + contentW, this.panelRect.x() + this.panelRect.w());
        int clipB = Math.min(bodyY + bodyH, this.panelRect.y() + this.panelRect.h());
        boolean mouseInBody = this.listBodyRect.contains(mouseX, mouseY);

        if (clipR > clipL && clipB > clipT) {
            gui.enableScissor(clipL, clipT, clipR, clipB);
            try {
                int cardX = bodyX + 2;
                int cardW = Math.max(24, contentW - 4);
                int scrollPx = (int) Math.round(this.replaceScrollOffset);

                for (int i = 0; i < entries.size(); i++) {
                    DryRunEntry entry = entries.get(i);
                    int cardY = bodyY + LIST_PAD + i * (DRYRUN_ROW_H + DRYRUN_ROW_GAP) - scrollPx;
                    if (cardY + DRYRUN_ROW_H <= clipT || cardY >= clipB) {
                        continue;
                    }
                    renderDryRunRow(gui, font, entry, i, cardX, cardY, cardW, DRYRUN_ROW_H, clipT, clipB, mouseX, mouseY, mouseInBody);
                }
            } finally {
                gui.disableScissor();
            }
        }

        renderScrollbar(gui, this.scrollbarRect, this.currentTotalContentH, this.replaceScrollOffset, this.currentMaxScroll, mouseX, mouseY);
    }

    private void renderDryRunRow(
            GuiGraphics gui,
            Font font,
            DryRunEntry entry,
            int index,
            int x,
            int y,
            int w,
            int h,
            int clipT,
            int clipB,
            int mouseX,
            int mouseY,
            boolean mouseInBody
    ) {
        Rect rowHit = clampRectVertical(new Rect(x, y, w, h), clipT, clipB);
        boolean hovered = mouseInBody && rowHit.contains(mouseX, mouseY);

        DryRunEntry.Status status = entry.status();
        int stripeColor;
        int badgeBg;
        int badgeFg;
        String statusText;
        switch (status) {
            case WILL_REPLACE -> {
                stripeColor = DiagnosticTheme.STATUS_OK;
                badgeBg = COLOR_BADGE_OK_BG;
                badgeFg = DiagnosticTheme.STATUS_OK;
                statusText = Component.translatable("ae2toolkit.ui.pattern.replace.status.will_replace").getString();
            }
            case SKIPPED -> {
                stripeColor = DiagnosticTheme.STATUS_WARN;
                badgeBg = COLOR_BADGE_WARN_BG;
                badgeFg = DiagnosticTheme.STATUS_WARN;
                statusText = Component.translatable("ae2toolkit.ui.pattern.replace.status.skipped").getString();
            }
            default -> {
                stripeColor = DiagnosticTheme.TEXT_MUTED;
                badgeBg = DiagnosticTheme.BTN_BG;
                badgeFg = DiagnosticTheme.TEXT_MUTED;
                statusText = Component.translatable("ae2toolkit.ui.pattern.replace.status.unchanged").getString();
            }
        }

        int bg;
        if (status == DryRunEntry.Status.SKIPPED) {
            bg = hovered ? COLOR_CYCLE_HOVER : COLOR_CYCLE_BG;
        } else if (hovered) {
            bg = DiagnosticTheme.ROW_HOVER;
        } else {
            bg = (index % 2 == 0) ? DiagnosticTheme.ROW_EVEN : DiagnosticTheme.ROW_ODD;
        }

        DiagnosticTheme.drawPanel(gui, x, y, w, h, bg, hovered ? stripeColor : DiagnosticTheme.BORDER_INNER);
        gui.fill(x, y, x + 2, y + h, stripeColor);

        // 第 1 行：状态徽章 + 供应器与坐标 + 右侧 [定位]
        int line1Y = y + 3;
        int cursorX = x + 6;
        cursorX += DiagnosticTheme.drawBadge(gui, font, statusText, cursorX, line1Y, badgeBg, badgeFg) + 4;

        int rightX = x + w - 4;
        boolean locHovered = false;
        PatternSlotRef slot = entry.slot();
        if (slot != null) {
            String locLabel = Component.translatable("ae2toolkit.ui.pattern.audit.btn_locate").getString();
            int locW = Math.min(36, Math.max(22, font.width(locLabel) + 8));
            int locX = rightX - locW;
            int locY = y + 2;
            Rect locHit = clampRectVertical(new Rect(locX, locY, locW, 13), clipT, clipB);
            locHovered = mouseInBody && locHit.contains(mouseX, mouseY);
            if (locHit.h() > 0) {
                String label = !entry.beforeSummary().isBlank() ? entry.beforeSummary() : entry.patternKey();
                this.locateBtnHits.add(new LocateBtnHit(slot, label, locHit));
            }
            drawMiniButton(gui, font, locLabel, locX, locY, locW, 13, true, locHovered, DiagnosticTheme.ACCENT_CYAN);
            if (locHovered) {
                this.pendingTooltip = List.of(
                        Component.translatable("ae2toolkit.ui.pattern.audit.tooltip.locate").withStyle(ChatFormatting.AQUA)
                );
            }
            rightX = locX - 4;
        }

        String slotStr = formatSlotCompact(slot);
        String clippedSlot = DiagnosticTheme.truncateToWidth(font, slotStr, Math.max(12, rightX - cursorX));
        gui.drawString(font, clippedSlot, cursorX, line1Y + 2, DiagnosticTheme.TEXT_SECONDARY, false);

        // 第 2 行：变更差异或跳过原因
        int line2Y = y + 18;
        int line2MaxW = Math.max(20, w - 12);
        String detailText;
        int detailColor;
        if (status == DryRunEntry.Status.WILL_REPLACE) {
            detailText = entry.beforeSummary() + " → " + entry.afterSummary();
            detailColor = DiagnosticTheme.TEXT_PRIMARY;
        } else if (status == DryRunEntry.Status.SKIPPED) {
            detailText = entry.reasonDetail().isBlank()
                    ? entry.reasonCode()
                    : (entry.reasonCode().isBlank() ? entry.reasonDetail() : entry.reasonCode() + ": " + entry.reasonDetail());
            detailColor = DiagnosticTheme.STATUS_WARN;
        } else {
            detailText = !entry.beforeSummary().isBlank() ? entry.beforeSummary() : entry.patternKey();
            detailColor = DiagnosticTheme.TEXT_MUTED;
        }
        gui.drawString(font, DiagnosticTheme.truncateToWidth(font, detailText, line2MaxW), x + 6, line2Y, detailColor, false);

        if (hovered && !locHovered) {
            this.pendingTooltip = buildDryRunTooltip(entry, statusText);
        }
    }

    private boolean handleReplaceClick(double mouseX, double mouseY) {
        if (this.replaceSourceClearRect.contains(mouseX, mouseY)) {
            this.replaceSourceInput = "";
            this.replaceSourceCursor = 0;
            this.latestPreview = null;
            this.focusField = FocusField.REPLACE_SOURCE;
            DiagnosticTheme.playClickSound();
            return true;
        }

        if (this.replaceTargetClearRect.contains(mouseX, mouseY)) {
            this.replaceTargetInput = "";
            this.replaceTargetCursor = 0;
            this.latestPreview = null;
            this.focusField = FocusField.REPLACE_TARGET;
            DiagnosticTheme.playClickSound();
            return true;
        }

        if (this.replaceSourceRect.contains(mouseX, mouseY)) {
            this.focusField = FocusField.REPLACE_SOURCE;
            this.replaceSourceCursor = this.replaceSourceInput.length();
            return true;
        }

        if (this.replaceTargetRect.contains(mouseX, mouseY)) {
            this.focusField = FocusField.REPLACE_TARGET;
            this.replaceTargetCursor = this.replaceTargetInput.length();
            return true;
        }

        this.focusField = FocusField.NONE;

        if (this.replaceScopeBtnRect.contains(mouseX, mouseY)) {
            cycleReplaceScope(true);
            DiagnosticTheme.playClickSound();
            return true;
        }

        if (this.replaceDryRunBtnRect.contains(mouseX, mouseY)) {
            DiagnosticTheme.playClickSound();
            submitDryRun();
            return true;
        }

        if (this.replaceExecuteEnabled && this.replaceExecuteBtnRect.contains(mouseX, mouseY) && this.latestPreview != null) {
            String previewId = this.latestPreview.previewId();
            int count = this.latestPreview.willReplaceCount();
            // 立即清空当前预演防止重复点击二次提交
            this.latestPreview = null;
            this.replaceExecuteEnabled = false;
            PacketDistributor.sendToServer(PatternActionPayload.executeReplace(this.gridId, previewId));
            DiagnosticTheme.playClickSound();
            this.toastCallback.accept(Component.translatable("ae2toolkit.ui.pattern.toast.execute_sent", count));
            return true;
        }

        if (this.listBodyRect.contains(mouseX, mouseY)) {
            for (LocateBtnHit hit : this.locateBtnHits) {
                if (hit.rect().contains(mouseX, mouseY)) {
                    sendLocateSlot(hit.slot(), hit.label());
                    return true;
                }
            }
        }

        return false;
    }

    private void submitDryRun() {
        String source = this.replaceSourceInput.trim();
        String target = this.replaceTargetInput.trim();
        if (source.isEmpty() || target.isEmpty()) {
            this.toastCallback.accept(Component.translatable("ae2toolkit.ui.pattern.toast.replace_empty_input"));
            return;
        }

        List<String> slotKeys;
        if (this.replaceScope == ReplaceScope.SELECTED_SLOTS) {
            if (this.selectedSlotKeys.isEmpty()) {
                this.toastCallback.accept(Component.translatable("ae2toolkit.ui.pattern.toast.replace_no_selected"));
                return;
            }
            slotKeys = List.copyOf(this.selectedSlotKeys);
        } else if (this.replaceScope == ReplaceScope.DEPENDENCY_RESULT) {
            if (this.dependencySlotKeys.isEmpty()) {
                this.toastCallback.accept(Component.translatable("ae2toolkit.ui.pattern.toast.replace_no_dep"));
                return;
            }
            slotKeys = this.dependencySlotKeys;
        } else {
            slotKeys = List.of();
        }

        this.latestPreview = null;
        PacketDistributor.sendToServer(PatternActionPayload.dryRunReplace(
                this.gridId, source, target, this.replaceScope, slotKeys
        ));
        this.toastCallback.accept(Component.translatable("ae2toolkit.ui.pattern.toast.dry_run_sent", source, target));
    }

    private void cycleReplaceScope(boolean forward) {
        ReplaceScope[] scopes = ReplaceScope.values();
        int idx = this.replaceScope.ordinal();
        int next = forward ? (idx + 1) % scopes.length : (idx - 1 + scopes.length) % scopes.length;
        this.replaceScope = scopes[next];
        this.latestPreview = null;
    }

    private String formatReplaceScopeLabel() {
        String scopeName = Component.translatable(this.replaceScope.getTranslationKey()).getString();
        return switch (this.replaceScope) {
            case ALL_GRID -> Component.translatable("ae2toolkit.ui.pattern.replace.scope_btn", scopeName).getString();
            case DEPENDENCY_RESULT -> Component.translatable(
                    "ae2toolkit.ui.pattern.replace.scope_btn_count", scopeName, this.dependencySlotKeys.size()).getString();
            case SELECTED_SLOTS -> Component.translatable(
                    "ae2toolkit.ui.pattern.replace.scope_btn_count", scopeName, this.selectedSlotKeys.size()).getString();
        };
    }

    // ==================== 通用文本输入处理 ====================

    private boolean handleFocusedTextKey(int keyCode) {
        String text = getFocusedText();
        int cursor = clampInt(getFocusedCursor(), 0, text.length());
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
                // 消费所有其他按键，防止输入时触发 E 键关闭界面
                return true;
            }
        }

        setFocusedTextAndCursor(text, cursor);
        if (changed) {
            onFocusedTextEdited();
        }
        return true;
    }

    private String getFocusedText() {
        return switch (this.focusField) {
            case AUDIT_SEARCH -> this.auditSearch;
            case DEP_QUERY -> this.depQueryInput;
            case REPLACE_SOURCE -> this.replaceSourceInput;
            case REPLACE_TARGET -> this.replaceTargetInput;
            case NONE -> "";
        };
    }

    private int getFocusedCursor() {
        return switch (this.focusField) {
            case AUDIT_SEARCH -> this.auditSearchCursor;
            case DEP_QUERY -> this.depQueryCursor;
            case REPLACE_SOURCE -> this.replaceSourceCursor;
            case REPLACE_TARGET -> this.replaceTargetCursor;
            case NONE -> 0;
        };
    }

    private void setFocusedTextAndCursor(String text, int cursor) {
        switch (this.focusField) {
            case AUDIT_SEARCH -> {
                this.auditSearch = text;
                this.auditSearchCursor = cursor;
            }
            case DEP_QUERY -> {
                this.depQueryInput = text;
                this.depQueryCursor = cursor;
            }
            case REPLACE_SOURCE -> {
                this.replaceSourceInput = text;
                this.replaceSourceCursor = cursor;
            }
            case REPLACE_TARGET -> {
                this.replaceTargetInput = text;
                this.replaceTargetCursor = cursor;
            }
            case NONE -> { }
        }
    }

    private void onFocusedTextEdited() {
        if (this.focusField == FocusField.AUDIT_SEARCH) {
            this.auditScrollOffset = 0.0;
        } else if (this.focusField == FocusField.REPLACE_SOURCE || this.focusField == FocusField.REPLACE_TARGET) {
            this.latestPreview = null;
        }
    }

    private static boolean isAllowedInputChar(char codePoint) {
        return codePoint >= 32 && codePoint != 127 && codePoint != '\u00A7';
    }

    // ==================== 定位与滚动辅助 ====================

    private void sendLocateSlot(PatternSlotRef slot, String label) {
        String safeLabel = (label == null || label.isBlank()) ? slot.providerLabel() : label;
        PacketDistributor.sendToServer(new LocateNodePayload(
                this.gridId,
                slot.dimension(),
                slot.pos(),
                slot.side(),
                safeLabel
        ));
        DiagnosticTheme.playClickSound();
        BlockPos pos = slot.pos();
        String coords = pos.getX() + ", " + pos.getY() + ", " + pos.getZ();
        this.toastCallback.accept(Component.translatable("ae2toolkit.ui.pattern.toast.locating", safeLabel, coords));
    }

    private double getCurrentScrollOffset() {
        return switch (this.activeSubTab) {
            case AUDIT -> this.auditScrollOffset;
            case DEPENDENCY -> this.depScrollOffset;
            case REPLACE -> this.replaceScrollOffset;
        };
    }

    private void setCurrentScrollOffset(double value) {
        switch (this.activeSubTab) {
            case AUDIT -> this.auditScrollOffset = value;
            case DEPENDENCY -> this.depScrollOffset = value;
            case REPLACE -> this.replaceScrollOffset = value;
        }
    }

    private void startScrollbarDrag(double mouseY) {
        Rect track = this.scrollbarRect;
        int thumbH = Math.max(14, (int) Math.round((double) track.h() * track.h() / Math.max(1, this.currentTotalContentH)));
        int thumbRange = Math.max(1, track.h() - thumbH);
        double cur = getCurrentScrollOffset();
        int thumbY = track.y() + (int) Math.round((cur / this.currentMaxScroll) * thumbRange);

        if (mouseY < thumbY || mouseY > thumbY + thumbH) {
            double ratio = (mouseY - track.y() - thumbH / 2.0) / thumbRange;
            cur = clamp(ratio * this.currentMaxScroll, 0.0, this.currentMaxScroll);
            setCurrentScrollOffset(cur);
        }

        this.draggingScrollbar = true;
        this.dragStartMouseY = mouseY;
        this.dragStartScroll = cur;
    }

    private void resetPerFrameHits() {
        this.pendingTooltip = null;
        this.listBodyRect = Rect.EMPTY;
        this.scrollbarRect = Rect.EMPTY;
        for (int i = 0; i < this.subTabRects.length; i++) {
            this.subTabRects[i] = Rect.EMPTY;
        }
        this.auditInvalidOnlyRect = Rect.EMPTY;
        this.auditSearchRect = Rect.EMPTY;
        this.auditSearchClearRect = Rect.EMPTY;
        this.auditRefreshRect = Rect.EMPTY;
        this.auditPrevPageRect = Rect.EMPTY;
        this.auditNextPageRect = Rect.EMPTY;

        this.depQueryRect = Rect.EMPTY;
        this.depQueryClearRect = Rect.EMPTY;
        this.depDepthBtnRect = Rect.EMPTY;
        this.depQueryBtnRect = Rect.EMPTY;
        for (int i = 0; i < this.depSectionRects.length; i++) {
            this.depSectionRects[i] = Rect.EMPTY;
        }
        this.depUseForReplaceRect = Rect.EMPTY;
        this.depUseForReplaceEnabled = false;

        this.replaceSourceRect = Rect.EMPTY;
        this.replaceSourceClearRect = Rect.EMPTY;
        this.replaceTargetRect = Rect.EMPTY;
        this.replaceTargetClearRect = Rect.EMPTY;
        this.replaceScopeBtnRect = Rect.EMPTY;
        this.replaceDryRunBtnRect = Rect.EMPTY;
        this.replaceExecuteBtnRect = Rect.EMPTY;
        this.replaceExecuteEnabled = false;

        this.auditCheckboxHits.clear();
        this.locateBtnHits.clear();
        this.auditDepBtnHits.clear();
        this.treeToggleHits.clear();
    }

    // ==================== 通用自绘组件 ====================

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
                int scrollX = cursorOffsetPx > textAreaW - 2 ? cursorOffsetPx - (textAreaW - 2) : 0;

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

    private static void drawClearCross(GuiGraphics gui, Font font, Rect clearRect, int mouseX, int mouseY) {
        boolean hovered = clearRect.contains(mouseX, mouseY);
        int cx = clearRect.x() + (clearRect.w() - font.width("×")) / 2;
        int cy = clearRect.y() + (clearRect.h() - font.lineHeight) / 2 + 1;
        gui.drawString(font, "×", cx, cy, hovered ? DiagnosticTheme.STATUS_DANGER : DiagnosticTheme.TEXT_MUTED, false);
    }

    private void renderScrollbar(
            GuiGraphics gui,
            Rect track,
            int totalContentH,
            double scrollOffset,
            double maxScroll,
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

        boolean hovered = this.draggingScrollbar
                || (mouseX >= track.x() - 1 && mouseX <= track.x() + track.w() + 1
                && mouseY >= thumbY && mouseY <= thumbY + thumbH);
        gui.fill(track.x(), thumbY, track.x() + track.w(), thumbY + thumbH,
                hovered ? DiagnosticTheme.SCROLL_THUMB_HOVER : DiagnosticTheme.SCROLL_THUMB);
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

    private static void drawDangerButton(
            GuiGraphics gui,
            Font font,
            String label,
            int x,
            int y,
            int w,
            int h,
            boolean enabled,
            boolean hovered
    ) {
        int bg;
        int border;
        int fg;
        if (!enabled) {
            bg = DiagnosticTheme.BTN_BG_DISABLED;
            border = DiagnosticTheme.BORDER_INNER;
            fg = DiagnosticTheme.TEXT_MUTED;
        } else if (hovered) {
            bg = COLOR_DANGER_BTN_HOVER;
            border = DiagnosticTheme.STATUS_DANGER;
            fg = DiagnosticTheme.TEXT_PRIMARY;
        } else {
            bg = COLOR_DANGER_BTN_BG;
            border = DiagnosticTheme.STATUS_DANGER;
            fg = DiagnosticTheme.TEXT_PRIMARY;
        }
        DiagnosticTheme.drawPanel(gui, x, y, w, h, bg, border);
        if (enabled) {
            gui.fill(x + 1, y + 1, x + 3, y + h - 1, DiagnosticTheme.STATUS_DANGER);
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

    private List<Component> buildAuditEntryTooltip(PatternEntrySnapshot entry) {
        List<Component> tips = new ArrayList<>();
        tips.add(Component.literal(entry.displayLabel()).withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD));

        Component statusComp = Component.translatable(entry.valid()
                        ? "ae2toolkit.ui.pattern.audit.badge_valid"
                        : "ae2toolkit.ui.pattern.audit.badge_invalid")
                .withStyle(entry.valid() ? ChatFormatting.GREEN : ChatFormatting.RED);
        Component typeComp = Component.translatable(entry.type().getTranslationKey()).withStyle(ChatFormatting.AQUA);
        tips.add(Component.translatable("ae2toolkit.ui.pattern.audit.tooltip.type_status", statusComp, typeComp)
                .withStyle(ChatFormatting.GRAY));

        PatternSlotRef slot = entry.slot();
        if (slot != null) {
            String sideText = slot.side() != null ? " [" + slot.side().getName() + "]" : "";
            tips.add(Component.translatable(
                    "ae2toolkit.ui.pattern.audit.tooltip.slot",
                    slot.dimension().toString(),
                    slot.pos().getX(), slot.pos().getY(), slot.pos().getZ(),
                    sideText,
                    slot.slotIndex()
            ).withStyle(ChatFormatting.GRAY));
        }

        if (!entry.valid()) {
            Component reasonComp = Component.translatable(PatternValidator.translationKeyForReason(entry.invalidReasonCode()));
            String codeDisplay = entry.invalidReasonCode().isBlank() ? "UNKNOWN" : entry.invalidReasonCode();
            tips.add(Component.translatable("ae2toolkit.ui.pattern.audit.tooltip.reason",
                    reasonComp, codeDisplay).withStyle(ChatFormatting.RED));
            if (!entry.invalidDetail().isBlank()) {
                tips.add(Component.translatable("ae2toolkit.ui.pattern.audit.tooltip.detail",
                        entry.invalidDetail()).withStyle(ChatFormatting.YELLOW));
            }
            if (!entry.rawSummary().isBlank()) {
                tips.add(Component.translatable("ae2toolkit.ui.pattern.audit.tooltip.raw_summary",
                        entry.rawSummary()).withStyle(ChatFormatting.DARK_GRAY));
            }
        } else {
            if (!entry.inputs().isEmpty()) {
                tips.add(Component.translatable("ae2toolkit.ui.pattern.audit.tooltip.inputs",
                        formatStackList(entry.inputs(), 4)).withStyle(ChatFormatting.GRAY));
            }
            if (!entry.outputs().isEmpty()) {
                tips.add(Component.translatable("ae2toolkit.ui.pattern.audit.tooltip.outputs",
                        formatStackList(entry.outputs(), 3)).withStyle(ChatFormatting.AQUA));
            }
        }

        return tips;
    }

    private List<Component> buildDepNodeTooltip(DependencyTreeNode node, boolean hasChildren) {
        List<Component> tips = new ArrayList<>();
        tips.add(Component.literal(node.label()).withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD));
        if (!node.key().isBlank()) {
            tips.add(Component.translatable("ae2toolkit.ui.pattern.dep.tooltip.node_key", node.key())
                    .withStyle(ChatFormatting.GRAY));
        }
        tips.add(Component.translatable("ae2toolkit.ui.pattern.dep.tooltip.node_meta",
                node.depth(),
                formatCompactLong(node.amount()),
                formatCompactLong(node.networkStored())
        ).withStyle(ChatFormatting.AQUA));

        PatternSlotRef slot = node.slotRef();
        if (slot != null) {
            String sideText = slot.side() != null ? " [" + slot.side().getName() + "]" : "";
            tips.add(Component.translatable(
                    "ae2toolkit.ui.pattern.audit.tooltip.slot",
                    slot.dimension().toString(),
                    slot.pos().getX(), slot.pos().getY(), slot.pos().getZ(),
                    sideText,
                    slot.slotIndex()
            ).withStyle(ChatFormatting.GRAY));
        }
        if (node.missingProducer()) {
            tips.add(Component.translatable("ae2toolkit.ui.pattern.dep.tooltip.missing_flag").withStyle(ChatFormatting.RED));
        }
        if (node.cycle()) {
            tips.add(Component.translatable("ae2toolkit.ui.pattern.dep.tooltip.cycle_flag").withStyle(ChatFormatting.YELLOW));
        }
        if (hasChildren) {
            tips.add(Component.translatable("ae2toolkit.ui.pattern.dep.tooltip.toggle_expand").withStyle(ChatFormatting.DARK_GRAY));
        }
        return tips;
    }

    private List<Component> buildMissingProducerTooltip(MissingProducerEntry entry) {
        List<Component> tips = new ArrayList<>();
        tips.add(Component.literal(entry.displayName()).withStyle(ChatFormatting.RED, ChatFormatting.BOLD));
        tips.add(Component.translatable("ae2toolkit.ui.pattern.dep.tooltip.node_key", entry.qualifiedKey())
                .withStyle(ChatFormatting.GRAY));
        int count = Math.max(entry.affectedSlots().size(), entry.affectedPatternKeys().size());
        tips.add(Component.translatable("ae2toolkit.ui.pattern.dep.tooltip.affected_title", count)
                .withStyle(ChatFormatting.YELLOW));
        int shown = Math.min(5, entry.affectedSlots().size());
        for (int i = 0; i < shown; i++) {
            tips.add(Component.literal("• " + formatSlotCompact(entry.affectedSlots().get(i))).withStyle(ChatFormatting.GRAY));
        }
        if (entry.affectedSlots().size() > shown) {
            tips.add(Component.literal("… +" + (entry.affectedSlots().size() - shown)).withStyle(ChatFormatting.DARK_GRAY));
        }
        return tips;
    }

    private List<Component> buildDryRunTooltip(DryRunEntry entry, String statusLabel) {
        List<Component> tips = new ArrayList<>();
        ChatFormatting statusFmt = switch (entry.status()) {
            case WILL_REPLACE -> ChatFormatting.GREEN;
            case SKIPPED -> ChatFormatting.YELLOW;
            case UNCHANGED -> ChatFormatting.GRAY;
        };
        tips.add(Component.literal("[" + statusLabel + "] " + formatSlotCompact(entry.slot()))
                .withStyle(statusFmt, ChatFormatting.BOLD));
        if (!entry.beforeSummary().isBlank()) {
            tips.add(Component.translatable("ae2toolkit.ui.pattern.replace.tooltip.before", entry.beforeSummary())
                    .withStyle(ChatFormatting.GRAY));
        }
        if (entry.status() == DryRunEntry.Status.WILL_REPLACE && !entry.afterSummary().isBlank()) {
            tips.add(Component.translatable("ae2toolkit.ui.pattern.replace.tooltip.after", entry.afterSummary())
                    .withStyle(ChatFormatting.GREEN));
        }
        if (entry.status() == DryRunEntry.Status.SKIPPED) {
            tips.add(Component.translatable("ae2toolkit.ui.pattern.replace.tooltip.skip_reason",
                    entry.reasonCode(), entry.reasonDetail()).withStyle(ChatFormatting.YELLOW));
        }
        return tips;
    }

    // ==================== 样式与格式化辅助 ====================

    private ItemStack getIconStack(@Nullable String keyId) {
        if (keyId == null || keyId.isBlank()) {
            return ItemStack.EMPTY;
        }
        ResourceLocation rl = ResourceLocation.tryParse(keyId);
        if (rl == null) {
            return ItemStack.EMPTY;
        }
        return this.iconCache.computeIfAbsent(rl, id -> {
            Item item = BuiltInRegistries.ITEM.get(id);
            return (item != null && item != Items.AIR) ? new ItemStack(item) : ItemStack.EMPTY;
        });
    }

    private static int getPatternTypeBg(PatternType type) {
        return switch (type) {
            case CRAFTING -> DiagnosticTheme.ACCENT_CYAN_DIM;
            case PROCESSING -> DiagnosticTheme.ACCENT_FLUIX_DIM;
            case STONECUTTING -> COLOR_BADGE_WARN_BG;
            case SMITHING -> COLOR_BADGE_SMITHING_BG;
            case OTHER -> DiagnosticTheme.BTN_BG;
        };
    }

    private static int getPatternTypeFg(PatternType type) {
        return switch (type) {
            case CRAFTING -> DiagnosticTheme.ACCENT_CYAN;
            case PROCESSING -> DiagnosticTheme.ACCENT_FLUIX;
            case STONECUTTING -> DiagnosticTheme.STATUS_WARN;
            case SMITHING -> COLOR_SMITHING_FG;
            case OTHER -> DiagnosticTheme.TEXT_SECONDARY;
        };
    }

    private static String formatSlotCompact(@Nullable PatternSlotRef slot) {
        if (slot == null) {
            return "-";
        }
        String dim = DiagnosticTheme.formatDimensionShort(slot.dimension());
        BlockPos pos = slot.pos();
        String coords = dim + " (" + pos.getX() + "," + pos.getY() + "," + pos.getZ() + ")";
        String slotSuffix = slot.slotIndex() >= 0 ? " #" + slot.slotIndex() : "";
        if (slot.providerLabel().isBlank()) {
            return coords + slotSuffix;
        }
        return slot.providerLabel() + " · " + coords + slotSuffix;
    }

    private static String formatStackList(List<PatternStackRef> stacks, int maxItems) {
        StringBuilder sb = new StringBuilder();
        int limit = Math.min(maxItems, stacks.size());
        for (int i = 0; i < limit; i++) {
            if (i > 0) {
                sb.append(", ");
            }
            PatternStackRef s = stacks.get(i);
            sb.append(s.displayName());
            if (s.amount() > 1L) {
                sb.append(" x").append(s.amount());
            }
        }
        if (stacks.size() > limit) {
            sb.append(" +").append(stacks.size() - limit);
        }
        return sb.toString();
    }

    private static String formatCompactLong(long value) {
        if (value >= 1_000_000L) {
            return String.format(Locale.ROOT, "%.1fM", value / 1_000_000.0);
        }
        if (value >= 10_000L) {
            return String.format(Locale.ROOT, "%.1fk", value / 1_000.0);
        }
        return String.valueOf(value);
    }

    private static String stripItemPrefix(String qualifiedKey) {
        if (qualifiedKey.startsWith("item:")) {
            return qualifiedKey.substring("item:".length());
        }
        return qualifiedKey;
    }

    private static int computeFixedListHeight(int count, int rowH, int gap) {
        if (count <= 0) {
            return 0;
        }
        return LIST_PAD * 2 + count * rowH + (count - 1) * gap;
    }

    private static Rect clampRectVertical(Rect rect, int clipTop, int clipBottom) {
        int top = Math.max(rect.y(), clipTop);
        int bottom = Math.min(rect.y() + rect.h(), clipBottom);
        return new Rect(rect.x(), top, rect.w(), Math.max(0, bottom - top));
    }

    private static boolean isInScrollbarHitArea(Rect track, double mouseX, double mouseY) {
        return track.w() > 0 && track.h() > 0
                && mouseX >= track.x() - 1 && mouseX <= track.x() + track.w() + 1
                && mouseY >= track.y() && mouseY < track.y() + track.h();
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    private static int clampInt(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
