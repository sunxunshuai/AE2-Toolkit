package com.ae2toolkit.client.screen;

import com.ae2toolkit.client.Ae2ToolkitClient;
import com.ae2toolkit.client.render.WorldHighlighter;
import com.ae2toolkit.core.snapshot.GridSnapshotHeader;
import com.ae2toolkit.core.snapshot.NodeSnapshot;
import com.ae2toolkit.module.craft.CraftCpuSnapshot;
import com.ae2toolkit.module.health.HealthRanking;
import com.ae2toolkit.module.health.LagLevel;
import com.ae2toolkit.module.health.MetricSource;
import com.ae2toolkit.module.health.RankMetric;
import com.ae2toolkit.module.p2p.P2PGroupSnapshot;
import com.ae2toolkit.module.pattern.DependencyQueryResult;
import com.ae2toolkit.module.pattern.DryRunPreview;
import com.ae2toolkit.module.pattern.PatternEntrySnapshot;
import com.ae2toolkit.network.DiagnosticTab;
import com.ae2toolkit.network.LocateNodePayload;
import com.ae2toolkit.network.RequestKind;
import com.ae2toolkit.network.RequestMachineDetailPayload;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/**
 * AE2 Toolkit 诊断仪主界面：
 * - 顶部 4 标签页（体检 / 卡单 / P2P / 样板）+ 切换网络 / 刷新 / 关闭；
 * - 体检页提供网络概要、搜索防抖、仅显示问题节点筛选、分页与可排序虚拟滚动表格；
 * - 响应式列宽与文本截断，兼容 GUI 缩放 2 / 3 / 4；
 * - 点击节点行发送 LocateNodePayload 定位请求并在底部弹出 3 秒 Toast 提示。
 */
public class DiagnosticScreen extends Screen {
    private static final int ROW_HEIGHT = 18;
    private static final int SCROLLBAR_WIDTH = 6;
    private static final int SEARCH_DEBOUNCE_TICKS = 6;
    private static final long TOAST_DURATION_MS = 3000L;

    // 表格列索引
    private static final int COL_ICON = 0;
    private static final int COL_NAME = 1;
    private static final int COL_COORDS = 2;
    private static final int COL_AVG = 3;
    private static final int COL_MAX = 4;
    private static final int COL_FREQ = 5;
    private static final int COL_OSC = 6;
    private static final int COL_IO = 7;
    private static final int COL_POWER = 8;
    private static final int COL_COUNT = 9;

    private static final @Nullable RankMetric[] COLUMN_METRICS = {
            null,
            null,
            null,
            RankMetric.AVG_TICK,
            RankMetric.MAX_TICK,
            RankMetric.FREQ,
            RankMetric.OSCILLATION,
            RankMetric.IO,
            RankMetric.IDLE_POWER
    };

    private static final String[] COLUMN_HEADER_KEYS = {
            "",
            "ae2toolkit.ui.col.name",
            "ae2toolkit.ui.col.coords",
            "ae2toolkit.ui.col.avg_tick",
            "ae2toolkit.ui.col.max_tick",
            "ae2toolkit.ui.col.freq",
            "ae2toolkit.ui.col.osc",
            "ae2toolkit.ui.col.io",
            "ae2toolkit.ui.col.power"
    };

    private final int gridId;
    private DiagnosticTab activeTab;
    private final CraftTabRenderer craftTabRenderer;
    private final P2PTabRenderer p2pTabRenderer;
    private final PatternTabRenderer patternTabRenderer;

    // 查询与筛选状态
    private String searchQuery = "";
    private RankMetric sortMetric = RankMetric.AVG_TICK;
    private boolean ascending = false;
    private boolean problemsOnly = false;
    private boolean groupedView = true;
    private final Set<String> expandedGroupKeys = new LinkedHashSet<>();
    private int currentPage = 0;

    private record DisplayRow(NodeSnapshot snapshot, boolean childRow, boolean lastChild) {
    }

    // 防抖与生命周期状态
    private int searchDebounceCountdown = 0;
    private boolean suppressUnsubscribeOnSwitch = false;

    // 滚动与拖拽状态
    private double scrollOffset = 0.0;
    private boolean draggingScrollbar = false;
    private double dragStartMouseY = 0.0;
    private double dragStartScroll = 0.0;

    // 底部 Toast 状态
    private @Nullable Component toastMessage;
    private long toastExpireAtMillis = 0L;

    // 图标缓存（按 ResourceLocation 复用，避免每帧分配 ItemStack）
    private final Map<ResourceLocation, ItemStack> iconCache = new HashMap<>();

    // 响应式布局坐标
    private int panelX;
    private int panelY;
    private int panelW;
    private int panelH;

    private int topBarY;
    private int summaryBarY;
    private int summaryBarH;
    private int controlsBarY;
    private int tableX;
    private int tableHeaderY;
    private int tableHeaderH;
    private int tableBodyY;
    private int tableBodyH;
    private int tableContentW;
    private int scrollbarX;
    private int pageLabelCenterX;

    private int hookBadgeX;
    private int hookBadgeY;
    private int hookBadgeW;
    private int hookBadgeH;

    private final int[] colX = new int[COL_COUNT];
    private final int[] colW = new int[COL_COUNT];

    // 控件引用
    private final DiagnosticTheme.FlatButton[] tabButtons = new DiagnosticTheme.FlatButton[DiagnosticTab.values().length];
    private @Nullable EditBox searchBox;
    private @Nullable DiagnosticTheme.FlatButton groupedViewButton;
    private @Nullable DiagnosticTheme.FlatButton problemsOnlyButton;
    private @Nullable DiagnosticTheme.FlatButton clearGuidesButton;
    private @Nullable DiagnosticTheme.FlatButton prevPageButton;
    private @Nullable DiagnosticTheme.FlatButton nextPageButton;

    public DiagnosticScreen(int gridId, DiagnosticTab initialTab) {
        this(gridId, initialTab, "");
    }

    public DiagnosticScreen(int gridId, DiagnosticTab initialTab, @Nullable String initialSelectedKey) {
        super(Component.translatable("ae2toolkit.ui.title"));
        this.gridId = gridId;
        this.activeTab = initialTab != null ? initialTab : DiagnosticTab.HEALTH;
        this.craftTabRenderer = new CraftTabRenderer(gridId, initialSelectedKey, this::showToast);
        this.p2pTabRenderer = new P2PTabRenderer(gridId, this::showToast);
        this.patternTabRenderer = new PatternTabRenderer(gridId, this::showToast);
    }

    private void showToast(Component message) {
        this.toastMessage = message;
        this.toastExpireAtMillis = System.currentTimeMillis() + TOAST_DURATION_MS;
    }

    public void onCraftSnapshotUpdated(List<CraftCpuSnapshot> cpus) {
        this.craftTabRenderer.onSnapshotUpdated(cpus);
    }

    public void onP2PSnapshotUpdated(List<P2PGroupSnapshot> groups) {
        this.p2pTabRenderer.onSnapshotUpdated(groups);
    }

    public void onPatternEntriesUpdated(List<PatternEntrySnapshot> entries, int page, int totalPages, int totalItems) {
        this.patternTabRenderer.onEntriesUpdated(entries, page, totalPages, totalItems);
    }

    public void onPatternDependencyUpdated(@Nullable DependencyQueryResult result) {
        this.patternTabRenderer.onDependencyUpdated(result);
    }

    public void onPatternReplacePreviewUpdated(@Nullable DryRunPreview preview) {
        this.patternTabRenderer.onReplacePreviewUpdated(preview);
    }

    public int getGridId() {
        return this.gridId;
    }

    public DiagnosticTab getActiveTab() {
        return this.activeTab;
    }

    /**
     * 当客户端收到最新健康快照时可由 Ae2ToolkitClient 调用，用于同步页码与滚动边界。
     */
    public void onSnapshotUpdated() {
        GridSnapshotHeader header = getMatchingHeader();
        if (header != null) {
            this.currentPage = Math.max(0, Ae2ToolkitClient.getLatestHealthPage());
        }
        clampScrollOffset(getDisplayRows().size());
        updatePaginationButtons();
    }

    @Override
    protected void init() {
        super.init();
        computeLayout();
        buildWidgets();
        updateTabControlVisibility();
        updatePaginationButtons();
        if (Ae2ToolkitClient.getLatestCraftGridId() == this.gridId) {
            this.craftTabRenderer.onSnapshotUpdated(Ae2ToolkitClient.getLatestCraftCpus());
        }
        if (Ae2ToolkitClient.getLatestP2PGridId() == this.gridId) {
            this.p2pTabRenderer.onSnapshotUpdated(Ae2ToolkitClient.getLatestP2PGroups());
        }
        if (Ae2ToolkitClient.getLatestPatternGridId() == this.gridId) {
            this.patternTabRenderer.onEntriesUpdated(
                    Ae2ToolkitClient.getLatestPatternEntries(),
                    Ae2ToolkitClient.getLatestPatternPage(),
                    Ae2ToolkitClient.getLatestPatternTotalPages(),
                    Ae2ToolkitClient.getLatestPatternTotalItems()
            );
        }
        if (Ae2ToolkitClient.getLatestPatternDepGridId() == this.gridId) {
            this.patternTabRenderer.onDependencyUpdated(Ae2ToolkitClient.getLatestPatternDependency());
        }
        if (Ae2ToolkitClient.getLatestPatternPreviewGridId() == this.gridId) {
            this.patternTabRenderer.onReplacePreviewUpdated(Ae2ToolkitClient.getLatestPatternPreview());
        }
        if (this.activeTab == DiagnosticTab.CRAFT) {
            requestCraftSnapshot();
        } else if (this.activeTab == DiagnosticTab.P2P) {
            requestP2PSnapshot();
        } else if (this.activeTab == DiagnosticTab.PATTERN) {
            requestPatternSnapshot();
        } else {
            requestHealthSnapshot();
        }
    }

    private void computeLayout() {
        int marginX = this.width >= 360 ? 16 : 8;
        int marginY = this.height >= 240 ? 16 : 8;
        this.panelW = Math.max(240, Math.min(this.width - marginX, 620));
        this.panelH = Math.max(160, Math.min(this.height - marginY, 360));
        this.panelX = (this.width - this.panelW) / 2;
        this.panelY = (this.height - this.panelH) / 2;

        int pad = 6;
        this.topBarY = this.panelY + 4;
        int topBarH = 22;

        this.summaryBarY = this.topBarY + topBarH + 3;
        this.summaryBarH = this.panelH < 220 ? 16 : 19;

        this.controlsBarY = this.summaryBarY + this.summaryBarH + 3;
        int controlsBarH = 20;

        this.tableX = this.panelX + pad;
        this.tableHeaderY = this.controlsBarY + controlsBarH + 4;
        this.tableHeaderH = 15;
        this.tableBodyY = this.tableHeaderY + this.tableHeaderH;
        this.tableBodyH = Math.max(ROW_HEIGHT * 2, (this.panelY + this.panelH - pad) - this.tableBodyY);

        int fullTableW = this.panelW - pad * 2;
        this.tableContentW = fullTableW - SCROLLBAR_WIDTH - 2;
        this.scrollbarX = this.tableX + this.tableContentW + 2;

        computeColumnWidths();
    }

    private void computeColumnWidths() {
        int iconW = this.tableContentW >= 380 ? 20 : 18;
        int avail = Math.max(160, this.tableContentW - iconW);

        // 比例权重（总和 = 1.0），在宽屏与窄屏（GUI Scale 4）均保持零重叠
        double[] weights = {
                0.0,    // ICON (fixed)
                0.265,  // NAME
                0.165,  // COORDS
                0.095,  // AVG
                0.095,  // MAX
                0.088,  // FREQ
                0.077,  // OSC
                0.105,  // IO
                0.110   // POWER
        };

        this.colW[COL_ICON] = iconW;
        int used = iconW;
        for (int i = 1; i < COL_COUNT; i++) {
            int w = (int) Math.floor(avail * weights[i]);
            this.colW[i] = Math.max(20, w);
            used += this.colW[i];
        }
        // 将舍入余数补偿给 Name 列
        this.colW[COL_NAME] += (this.tableContentW - used);

        int cursor = this.tableX;
        for (int i = 0; i < COL_COUNT; i++) {
            this.colX[i] = cursor;
            cursor += this.colW[i];
        }
    }

    private void buildWidgets() {
        int pad = 6;
        int rightEdge = this.panelX + this.panelW - pad;
        int topBtnH = 18;
        int topBtnY = this.topBarY + 2;

        // 右侧固定按钮：关闭 ×、刷新 ↻、清除指引、切换网络、UI风格
        int closeW = 18;
        int refreshW = 18;
        int clearW = this.panelW >= 460 ? 50 : 34;
        int switchW = this.panelW >= 460 ? 52 : 40;
        int themeW = this.panelW >= 460 ? 64 : 44;

        int closeX = rightEdge - closeW;
        int refreshX = closeX - refreshW - 3;
        int clearX = refreshX - clearW - 3;
        int switchX = clearX - switchW - 3;
        int themeX = switchX - themeW - 3;

        addRenderableWidget(DiagnosticTheme.FlatButton.create(
                closeX, topBtnY, closeW, topBtnH,
                Component.literal("×"),
                btn -> onClose()
        ));

        addRenderableWidget(DiagnosticTheme.FlatButton.create(
                refreshX, topBtnY, refreshW, topBtnH,
                Component.literal("↻"),
                btn -> {
                    if (this.activeTab == DiagnosticTab.HEALTH) {
                        requestHealthSnapshot();
                    } else if (this.activeTab == DiagnosticTab.CRAFT) {
                        requestCraftSnapshot();
                    } else if (this.activeTab == DiagnosticTab.P2P) {
                        requestP2PSnapshot();
                    } else if (this.activeTab == DiagnosticTab.PATTERN) {
                        this.patternTabRenderer.refreshActiveView();
                    }
                }
        ));

        this.clearGuidesButton = DiagnosticTheme.FlatButton.create(
                clearX, topBtnY, clearW, topBtnH,
                Component.translatable("ae2toolkit.ui.clear_guides"),
                btn -> {
                    WorldHighlighter.getInstance().clear();
                    showToast(Component.translatable("ae2toolkit.highlight.cleared"));
                }
        );
        addRenderableWidget(this.clearGuidesButton);

        addRenderableWidget(DiagnosticTheme.FlatButton.create(
                switchX, topBtnY, switchW, topBtnH,
                Component.translatable("ae2toolkit.ui.switch_grid"),
                btn -> switchToGridList()
        ));

        addRenderableWidget(DiagnosticTheme.FlatButton.create(
                themeX, topBtnY, themeW, topBtnH,
                Component.translatable("ae2toolkit.ui.settings_btn"),
                btn -> {
                    this.suppressUnsubscribeOnSwitch = true;
                    DiagnosticTheme.playClickSound();
                    Minecraft.getInstance().setScreen(new Ae2ToolkitSettingsScreen(this));
                }
        ));

        // 左侧 4 个标签页
        int tabsAvailW = Math.max(92, themeX - (this.panelX + pad) - 6);
        int tabGap = 2;
        DiagnosticTab[] tabs = DiagnosticTab.values();
        int tabW = Math.min(72, Math.max(24, (tabsAvailW - tabGap * (tabs.length - 1)) / tabs.length));
        int tx = this.panelX + pad;
        for (int i = 0; i < tabs.length; i++) {
            final DiagnosticTab tab = tabs[i];
            DiagnosticTheme.FlatButton tabBtn = DiagnosticTheme.FlatButton.create(
                    tx, topBtnY, tabW, topBtnH,
                    getTabLabel(tab),
                    btn -> selectTab(tab)
            ).setTabStyle(true).setHighlighted(tab == this.activeTab);
            this.tabButtons[i] = tabBtn;
            addRenderableWidget(tabBtn);
            tx += tabW + tabGap;
        }

        // 体检页控制栏：搜索框 + 仅问题节点开关 + 分页控件
        int ctrlY = this.controlsBarY + 1;
        int ctrlH = 18;

        int pageBtnW = 18;
        int pageLabelW = this.panelW >= 400 ? 44 : 32;
        int nextX = rightEdge - pageBtnW;
        int prevX = nextX - pageLabelW - pageBtnW;
        this.pageLabelCenterX = prevX + pageBtnW + pageLabelW / 2;

        this.prevPageButton = DiagnosticTheme.FlatButton.create(
                prevX, ctrlY, pageBtnW, ctrlH,
                Component.literal("<"),
                btn -> changePage(this.currentPage - 1)
        );
        addRenderableWidget(this.prevPageButton);

        this.nextPageButton = DiagnosticTheme.FlatButton.create(
                nextX, ctrlY, pageBtnW, ctrlH,
                Component.literal(">"),
                btn -> changePage(this.currentPage + 1)
        );
        addRenderableWidget(this.nextPageButton);

        int filterBtnW = this.panelW >= 460 ? 74 : (this.panelW >= 360 ? 60 : 48);
        int filterX = prevX - filterBtnW - 4;
        this.problemsOnlyButton = DiagnosticTheme.FlatButton.create(
                filterX, ctrlY, filterBtnW, ctrlH,
                Component.translatable("ae2toolkit.ui.problems_only"),
                btn -> toggleProblemsOnly()
        ).setHighlighted(this.problemsOnly);
        addRenderableWidget(this.problemsOnlyButton);

        int groupBtnW = this.panelW >= 460 ? 64 : 46;
        int groupX = filterX - groupBtnW - 3;
        this.groupedViewButton = DiagnosticTheme.FlatButton.create(
                groupX, ctrlY, groupBtnW, ctrlH,
                Component.translatable("ae2toolkit.ui.grouped_view"),
                btn -> toggleGroupedView()
        ).setHighlighted(this.groupedView);
        addRenderableWidget(this.groupedViewButton);

        int searchX = this.panelX + pad;
        int searchW = Math.max(50, groupX - searchX - 4);
        EditBox box = new EditBox(
                this.font,
                searchX,
                ctrlY,
                searchW,
                ctrlH,
                Component.translatable("ae2toolkit.ui.search.hint")
        );
        box.setMaxLength(128);
        box.setBordered(true);
        box.setTextColor(DiagnosticTheme.TEXT_PRIMARY);
        box.setHint(Component.translatable("ae2toolkit.ui.search.hint").withStyle(ChatFormatting.DARK_GRAY));
        box.setValue(this.searchQuery);
        box.setResponder(this::onSearchChanged);
        this.searchBox = box;
        addRenderableWidget(box);
    }

    private Component getTabLabel(DiagnosticTab tab) {
        return switch (tab) {
            case HEALTH -> Component.translatable("ae2toolkit.ui.tab.health");
            case CRAFT -> Component.translatable("ae2toolkit.ui.tab.craft");
            case P2P -> Component.translatable("ae2toolkit.ui.tab.p2p");
            case PATTERN -> Component.translatable("ae2toolkit.ui.tab.pattern");
        };
    }

    private void selectTab(DiagnosticTab tab) {
        if (this.activeTab == tab) {
            return;
        }
        this.activeTab = tab;
        DiagnosticTab[] all = DiagnosticTab.values();
        for (int i = 0; i < all.length; i++) {
            if (this.tabButtons[i] != null) {
                this.tabButtons[i].setHighlighted(all[i] == this.activeTab);
            }
        }
        updateTabControlVisibility();
        if (tab == DiagnosticTab.HEALTH) {
            requestHealthSnapshot();
        } else if (tab == DiagnosticTab.CRAFT) {
            requestCraftSnapshot();
        } else if (tab == DiagnosticTab.P2P) {
            requestP2PSnapshot();
        } else if (tab == DiagnosticTab.PATTERN) {
            requestPatternSnapshot();
        }
    }

    private void updateTabControlVisibility() {
        boolean health = this.activeTab == DiagnosticTab.HEALTH;
        if (this.searchBox != null) {
            this.searchBox.visible = health;
            this.searchBox.active = health;
            if (!health) {
                this.searchBox.setFocused(false);
            }
        }
        if (this.problemsOnlyButton != null) {
            this.problemsOnlyButton.visible = health;
        }
        if (this.groupedViewButton != null) {
            this.groupedViewButton.visible = health;
        }
        if (this.prevPageButton != null) {
            this.prevPageButton.visible = health;
        }
        if (this.nextPageButton != null) {
            this.nextPageButton.visible = health;
        }
    }

    private void switchToGridList() {
        Minecraft.getInstance().setScreen(new GridListScreen());
    }

    private void onSearchChanged(String newValue) {
        String sanitized = newValue == null ? "" : newValue;
        if (sanitized.equals(this.searchQuery)) {
            return;
        }
        this.searchQuery = sanitized;
        this.currentPage = 0;
        this.scrollOffset = 0.0;
        this.searchDebounceCountdown = SEARCH_DEBOUNCE_TICKS;
    }

    private void toggleProblemsOnly() {
        this.problemsOnly = !this.problemsOnly;
        if (this.problemsOnlyButton != null) {
            this.problemsOnlyButton.setHighlighted(this.problemsOnly);
        }
        this.scrollOffset = 0.0;
    }

    private void toggleGroupedView() {
        this.groupedView = !this.groupedView;
        if (this.groupedViewButton != null) {
            this.groupedViewButton.setHighlighted(this.groupedView);
        }
        this.expandedGroupKeys.clear();
        this.currentPage = 0;
        this.scrollOffset = 0.0;
        requestHealthSnapshot();
    }

    private void changePage(int targetPage) {
        if (getMatchingHeader() == null) {
            return;
        }
        int totalPages = Math.max(1, Ae2ToolkitClient.getLatestHealthTotalPages());
        int clamped = Math.max(0, Math.min(targetPage, totalPages - 1));
        if (clamped == this.currentPage) {
            return;
        }
        this.currentPage = clamped;
        this.scrollOffset = 0.0;
        requestHealthSnapshot();
        updatePaginationButtons();
    }

    private void requestHealthSnapshot() {
        String effectiveFilter = this.groupedView
                ? this.searchQuery
                : (HealthRanking.FILTER_PREFIX_FLAT + this.searchQuery);
        Ae2ToolkitClient.sendRequest(
                RequestKind.HEALTH_SNAPSHOT,
                this.gridId,
                this.currentPage,
                effectiveFilter,
                this.sortMetric.getCliName(),
                this.ascending
        );
    }

    private void requestGroupMembers(String groupKey) {
        Ae2ToolkitClient.sendRequest(
                RequestKind.HEALTH_SNAPSHOT,
                this.gridId,
                0,
                HealthRanking.FILTER_PREFIX_GROUP + groupKey,
                this.sortMetric.getCliName(),
                this.ascending
        );
    }

    private void requestCraftSnapshot() {
        Ae2ToolkitClient.sendRequest(
                RequestKind.CRAFT_SNAPSHOT,
                this.gridId,
                0,
                "",
                "",
                false
        );
    }

    private void requestP2PSnapshot() {
        Ae2ToolkitClient.sendRequest(
                RequestKind.P2P_SNAPSHOT,
                this.gridId,
                0,
                "",
                "",
                false
        );
    }

    private void requestPatternSnapshot() {
        Ae2ToolkitClient.sendRequest(
                RequestKind.PATTERN_SNAPSHOT,
                this.gridId,
                0,
                "",
                "",
                false
        );
    }

    private void updatePaginationButtons() {
        boolean ready = getMatchingHeader() != null;
        int totalPages = ready ? Math.max(1, Ae2ToolkitClient.getLatestHealthTotalPages()) : 1;
        if (this.currentPage >= totalPages) {
            this.currentPage = Math.max(0, totalPages - 1);
        }
        if (this.prevPageButton != null) {
            this.prevPageButton.active = ready && this.currentPage > 0;
        }
        if (this.nextPageButton != null) {
            this.nextPageButton.active = ready && this.currentPage < totalPages - 1;
        }
    }

    @Override
    public void tick() {
        super.tick();
        if (this.searchDebounceCountdown > 0) {
            this.searchDebounceCountdown--;
            if (this.searchDebounceCountdown == 0 && this.activeTab == DiagnosticTab.HEALTH) {
                requestHealthSnapshot();
            }
        }
        if (this.toastMessage != null && System.currentTimeMillis() >= this.toastExpireAtMillis) {
            this.toastMessage = null;
        }
        if (this.clearGuidesButton != null) {
            boolean active = WorldHighlighter.getInstance().isActive();
            this.clearGuidesButton.active = active;
            this.clearGuidesButton.setHighlighted(active);
        }
    }

    @Override
    public void renderBackground(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        this.renderTransparentBackground(guiGraphics);

        // 主面板底板与像素角标外框
        DiagnosticTheme.drawPixelWindow(guiGraphics, this.panelX, this.panelY, this.panelW, this.panelH);

        // 顶部标签栏底色
        guiGraphics.fill(
                this.panelX + 2, this.topBarY,
                this.panelX + this.panelW - 2, this.topBarY + 22,
                DiagnosticTheme.BG_HEADER
        );
        guiGraphics.fill(
                this.panelX + 2, this.topBarY + 22,
                this.panelX + this.panelW - 2, this.topBarY + 23,
                DiagnosticTheme.BORDER_INNER
        );

        if (this.activeTab == DiagnosticTab.HEALTH) {
            // 概要栏底板
            DiagnosticTheme.drawPanel(
                    guiGraphics,
                    this.tableX, this.summaryBarY, this.panelW - 12, this.summaryBarH,
                    DiagnosticTheme.BG_CONTROL,
                    DiagnosticTheme.BORDER_INNER
            );
            // 表格容器外框
            DiagnosticTheme.drawPanel(
                    guiGraphics,
                    this.tableX - 1, this.tableHeaderY - 1,
                    this.panelW - 10, this.tableHeaderH + this.tableBodyH + 2,
                    DiagnosticTheme.BG_PANEL,
                    DiagnosticTheme.BORDER_INNER
            );
        }
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        updatePaginationButtons();
        super.render(guiGraphics, mouseX, mouseY, partialTick);

        List<Component> pendingTooltip = null;
        if (this.activeTab == DiagnosticTab.HEALTH) {
            pendingTooltip = renderHealthTab(guiGraphics, mouseX, mouseY);
        } else if (this.activeTab == DiagnosticTab.CRAFT) {
            int bodyTop = this.summaryBarY;
            int bodyH = (this.panelY + this.panelH - 6) - bodyTop;
            this.craftTabRenderer.render(guiGraphics, this.font, this.tableX, bodyTop, this.panelW - 12, bodyH, mouseX, mouseY);
        } else if (this.activeTab == DiagnosticTab.P2P) {
            int bodyTop = this.summaryBarY;
            int bodyH = (this.panelY + this.panelH - 6) - bodyTop;
            this.p2pTabRenderer.render(guiGraphics, this.font, this.tableX, bodyTop, this.panelW - 12, bodyH, mouseX, mouseY);
        } else if (this.activeTab == DiagnosticTab.PATTERN) {
            int bodyTop = this.summaryBarY;
            int bodyH = (this.panelY + this.panelH - 6) - bodyTop;
            this.patternTabRenderer.render(guiGraphics, this.font, this.tableX, bodyTop, this.panelW - 12, bodyH, mouseX, mouseY);
        } else {
            renderComingSoonPlaceholder(guiGraphics);
        }

        renderToast(guiGraphics);

        if (this.activeTab == DiagnosticTab.CRAFT) {
            this.craftTabRenderer.renderTooltips(guiGraphics, this.font, mouseX, mouseY);
        } else if (this.activeTab == DiagnosticTab.P2P) {
            this.p2pTabRenderer.renderTooltips(guiGraphics, this.font, mouseX, mouseY);
        } else if (this.activeTab == DiagnosticTab.PATTERN) {
            this.patternTabRenderer.renderTooltips(guiGraphics, this.font, mouseX, mouseY);
        } else if (pendingTooltip != null && !pendingTooltip.isEmpty()) {
            guiGraphics.renderComponentTooltip(this.font, pendingTooltip, mouseX, mouseY);
        }
    }

    private void renderComingSoonPlaceholder(GuiGraphics guiGraphics) {
        int bodyTop = this.summaryBarY;
        int bodyH = (this.panelY + this.panelH - 6) - bodyTop;
        DiagnosticTheme.drawPanel(
                guiGraphics,
                this.tableX, bodyTop, this.panelW - 12, bodyH,
                DiagnosticTheme.BG_PANEL,
                DiagnosticTheme.BORDER_INNER
        );
        Component msg = Component.translatable("ae2toolkit.ui.coming_soon");
        int textW = this.font.width(msg);
        int cx = this.panelX + (this.panelW - textW) / 2;
        int cy = bodyTop + (bodyH - this.font.lineHeight) / 2;
        guiGraphics.drawString(this.font, msg, cx, cy, DiagnosticTheme.TEXT_MUTED, false);
    }

    @Nullable
    private List<Component> renderHealthTab(GuiGraphics guiGraphics, int mouseX, int mouseY) {
        GridSnapshotHeader header = getMatchingHeader();
        List<Component> tooltip = null;

        // 1. 概要栏内容
        tooltip = renderSummaryBar(guiGraphics, header, mouseX, mouseY);

        // 2. 分页页码文本
        int totalPages = header != null ? Math.max(1, Ae2ToolkitClient.getLatestHealthTotalPages()) : 1;
        String pageStr = (this.currentPage + 1) + "/" + totalPages;
        int pageTextW = this.font.width(pageStr);
        int pageTextX = this.pageLabelCenterX - pageTextW / 2;
        int pageTextY = this.controlsBarY + 6;
        guiGraphics.drawString(
                this.font,
                pageStr,
                pageTextX,
                pageTextY,
                DiagnosticTheme.TEXT_SECONDARY,
                false
        );
        if (header != null
                && mouseX >= pageTextX - 4 && mouseX <= pageTextX + pageTextW + 4
                && mouseY >= this.controlsBarY && mouseY <= this.controlsBarY + 20) {
            tooltip = List.of(Component.translatable(
                    "ae2toolkit.ui.tooltip.page_info",
                    this.currentPage + 1,
                    totalPages,
                    Ae2ToolkitClient.getLatestHealthTotalItems()
            ).withStyle(ChatFormatting.GRAY));
        }

        // 3. 表头（支持点击排序与 Hover Tooltip）
        List<Component> headerTip = renderTableHeader(guiGraphics, mouseX, mouseY);
        if (headerTip != null) {
            tooltip = headerTip;
        }

        // 4. 虚拟滚动表格主体（支持多方块与同类单方块折叠展开）
        List<DisplayRow> rows = getDisplayRows();
        clampScrollOffset(rows.size());

        List<Component> rowTip = renderTableBody(guiGraphics, header, rows, mouseX, mouseY);
        if (rowTip != null) {
            tooltip = rowTip;
        }

        // 5. 滚动条
        renderScrollbar(guiGraphics, rows.size(), mouseX, mouseY);

        return tooltip;
    }

    @Nullable
    private List<Component> renderSummaryBar(
            GuiGraphics guiGraphics,
            @Nullable GridSnapshotHeader header,
            int mouseX,
            int mouseY
    ) {
        int y = this.summaryBarY + (this.summaryBarH - this.font.lineHeight) / 2 + 1;
        int leftX = this.tableX + 5;
        int rightX = this.tableX + this.panelW - 12 - 4;

        // 右侧钩子/监视器状态徽章
        String hookBadgeText;
        int badgeBg;
        int badgeTextColor;
        if (header == null) {
            hookBadgeText = Component.translatable("ae2toolkit.ui.loading").getString();
            badgeBg = DiagnosticTheme.BTN_BG;
            badgeTextColor = DiagnosticTheme.TEXT_MUTED;
        } else if (header.ae2MonitorEnabled() || (header.tickHookAvailable() && header.ioHookAvailable())) {
            hookBadgeText = Component.translatable("ae2toolkit.ui.hook.full").getString();
            badgeBg = DiagnosticTheme.ACCENT_CYAN_DIM;
            badgeTextColor = DiagnosticTheme.STATUS_OK;
        } else if (header.tickHookAvailable() || header.ioHookAvailable()) {
            hookBadgeText = Component.translatable("ae2toolkit.ui.hook.partial").getString();
            badgeBg = 0xFF222222;
            badgeTextColor = DiagnosticTheme.STATUS_WARN;
        } else {
            hookBadgeText = Component.translatable("ae2toolkit.ui.hook.fallback").getString();
            badgeBg = 0xFF2C2C2C;
            badgeTextColor = DiagnosticTheme.STATUS_DANGER;
        }

        int maxBadgeW = Math.min(110, this.panelW / 3);
        String clippedBadge = DiagnosticTheme.truncateToWidth(this.font, hookBadgeText, maxBadgeW - 6);
        this.hookBadgeW = this.font.width(clippedBadge) + 6;
        this.hookBadgeH = 11;
        this.hookBadgeX = rightX - this.hookBadgeW;
        this.hookBadgeY = this.summaryBarY + (this.summaryBarH - this.hookBadgeH) / 2;
        DiagnosticTheme.drawBadge(guiGraphics, this.font, clippedBadge, this.hookBadgeX, this.hookBadgeY, badgeBg, badgeTextColor);

        // 左侧概要文本（按可用宽度截断）
        int maxSummaryW = Math.max(40, this.hookBadgeX - leftX - 6);
        String summaryText;
        if (header == null) {
            summaryText = Component.translatable("ae2toolkit.ui.summary.loading", this.gridId).getString();
        } else {
            summaryText = Component.translatable(
                    "ae2toolkit.ui.summary.format",
                    header.gridId(),
                    header.activeNodes(),
                    header.totalNodes(),
                    DiagnosticTheme.formatCompactNumber(header.avgPowerUsage()),
                    DiagnosticTheme.formatCompactNumber(header.avgPowerInjection()),
                    DiagnosticTheme.formatCompactNumber(header.totalIdlePower())
            ).getString();
        }
        String clippedSummary = DiagnosticTheme.truncateToWidth(this.font, summaryText, maxSummaryW);
        guiGraphics.drawString(this.font, clippedSummary, leftX, y, DiagnosticTheme.TEXT_PRIMARY, false);

        if (header != null
                && mouseX >= this.hookBadgeX && mouseX <= this.hookBadgeX + this.hookBadgeW
                && mouseY >= this.hookBadgeY && mouseY <= this.hookBadgeY + this.hookBadgeH) {
            List<Component> tips = new ArrayList<>();
            tips.add(Component.translatable("ae2toolkit.ui.tooltip.hooks_title").withStyle(ChatFormatting.AQUA));
            tips.add(Component.translatable(
                    "ae2toolkit.ui.tooltip.hook_tick",
                    Component.translatable(header.tickHookAvailable() ? "ae2toolkit.ui.state.available" : "ae2toolkit.ui.state.missing")
                            .withStyle(header.tickHookAvailable() ? ChatFormatting.GREEN : ChatFormatting.RED)
            ));
            tips.add(Component.translatable(
                    "ae2toolkit.ui.tooltip.hook_io",
                    Component.translatable(header.ioHookAvailable() ? "ae2toolkit.ui.state.available" : "ae2toolkit.ui.state.missing")
                            .withStyle(header.ioHookAvailable() ? ChatFormatting.GREEN : ChatFormatting.RED)
            ));
            tips.add(Component.translatable(
                    "ae2toolkit.ui.tooltip.ae2_monitor",
                    Component.translatable(header.ae2MonitorEnabled() ? "ae2toolkit.ui.state.enabled" : "ae2toolkit.ui.state.disabled")
                            .withStyle(header.ae2MonitorEnabled() ? ChatFormatting.GREEN : ChatFormatting.GRAY)
            ));
            return tips;
        }
        return null;
    }

    @Nullable
    private List<Component> renderTableHeader(GuiGraphics guiGraphics, int mouseX, int mouseY) {
        guiGraphics.fill(
                this.tableX, this.tableHeaderY,
                this.tableX + this.tableContentW, this.tableHeaderY + this.tableHeaderH,
                DiagnosticTheme.BG_HEADER
        );
        guiGraphics.fill(
                this.tableX, this.tableHeaderY + this.tableHeaderH - 1,
                this.tableX + this.tableContentW, this.tableHeaderY + this.tableHeaderH,
                DiagnosticTheme.BORDER_OUTER
        );

        List<Component> hoveredTip = null;
        int textY = this.tableHeaderY + (this.tableHeaderH - this.font.lineHeight) / 2;

        for (int i = 1; i < COL_COUNT; i++) {
            int cx = this.colX[i];
            int cw = this.colW[i];
            RankMetric metric = COLUMN_METRICS[i];
            boolean sortable = metric != null;
            boolean activeSort = sortable && metric == this.sortMetric;
            boolean hovered = sortable
                    && mouseX >= cx && mouseX < cx + cw
                    && mouseY >= this.tableHeaderY && mouseY < this.tableHeaderY + this.tableHeaderH;

            if (hovered) {
                guiGraphics.fill(cx, this.tableHeaderY, cx + cw, this.tableHeaderY + this.tableHeaderH - 1, DiagnosticTheme.BTN_BG_HOVER);
            }

            String rawLabel = Component.translatable(COLUMN_HEADER_KEYS[i]).getString();
            String arrow = activeSort ? (this.ascending ? "▲" : "▼") : "";
            int arrowW = arrow.isEmpty() ? 0 : this.font.width(arrow);
            int maxTextW = Math.max(6, cw - 4 - arrowW);
            String clipped = DiagnosticTheme.truncateToWidth(this.font, rawLabel, maxTextW) + arrow;

            int color = activeSort
                    ? DiagnosticTheme.ACCENT_CYAN
                    : (hovered ? DiagnosticTheme.TEXT_PRIMARY : DiagnosticTheme.TEXT_HEADER);

            if (i >= COL_AVG) {
                DiagnosticTheme.drawRightAligned(guiGraphics, this.font, clipped, cx + cw - 2, textY, color);
            } else {
                guiGraphics.drawString(this.font, clipped, cx + 2, textY, color, false);
            }

            if (hovered) {
                hoveredTip = List.of(
                        Component.translatable(metric.getTranslationKey()).withStyle(ChatFormatting.AQUA),
                        Component.translatable(metric.getDescriptionKey()).withStyle(ChatFormatting.WHITE),
                        Component.translatable("ae2toolkit.ui.tooltip.click_sort").withStyle(ChatFormatting.GRAY)
                );
            }
        }
        return hoveredTip;
    }

    @Nullable
    private List<Component> renderTableBody(
            GuiGraphics guiGraphics,
            @Nullable GridSnapshotHeader header,
            List<DisplayRow> rows,
            int mouseX,
            int mouseY
    ) {
        if (header == null) {
            drawCenteredBodyMessage(guiGraphics, Component.translatable("ae2toolkit.ui.loading"), DiagnosticTheme.TEXT_MUTED);
            return null;
        }
        if (rows.isEmpty()) {
            Component emptyMsg = this.problemsOnly
                    ? Component.translatable("ae2toolkit.ui.empty.problems")
                    : Component.translatable("ae2toolkit.ui.empty.nodes");
            drawCenteredBodyMessage(guiGraphics, emptyMsg, DiagnosticTheme.TEXT_MUTED);
            return null;
        }

        int bodyLeft = this.tableX;
        int bodyRight = this.tableX + this.tableContentW;
        int bodyTop = this.tableBodyY;
        int bodyBottom = this.tableBodyY + this.tableBodyH;

        boolean mouseInBody = mouseX >= bodyLeft && mouseX < bodyRight && mouseY >= bodyTop && mouseY < bodyBottom;
        DisplayRow hoveredRow = null;

        guiGraphics.enableScissor(bodyLeft, bodyTop, bodyRight, bodyBottom);
        try {
            int firstRow = Math.max(0, (int) Math.floor(this.scrollOffset / ROW_HEIGHT));
            int lastRow = Math.min(rows.size() - 1, (int) Math.ceil((this.scrollOffset + this.tableBodyH) / ROW_HEIGHT));

            for (int rowIdx = firstRow; rowIdx <= lastRow; rowIdx++) {
                DisplayRow displayRow = rows.get(rowIdx);
                NodeSnapshot node = displayRow.snapshot();
                int rowY = bodyTop + rowIdx * ROW_HEIGHT - (int) Math.round(this.scrollOffset);
                if (rowY + ROW_HEIGHT <= bodyTop || rowY >= bodyBottom) {
                    continue;
                }

                boolean problem = isProblemNode(node);
                boolean hovered = mouseInBody && mouseY >= rowY && mouseY < rowY + ROW_HEIGHT;
                if (hovered) {
                    hoveredRow = displayRow;
                }

                int rowBg;
                if (problem) {
                    rowBg = hovered ? DiagnosticTheme.ROW_PROBLEM_HOVER : DiagnosticTheme.ROW_PROBLEM;
                } else if (displayRow.childRow()) {
                    rowBg = hovered ? DiagnosticTheme.ROW_HOVER : DiagnosticTheme.ROW_CHILD;
                } else if (node.isGrouped()) {
                    rowBg = hovered ? DiagnosticTheme.ROW_GROUP_HOVER : DiagnosticTheme.ROW_GROUP;
                } else if (hovered) {
                    rowBg = DiagnosticTheme.ROW_HOVER;
                } else {
                    rowBg = (rowIdx % 2 == 0) ? DiagnosticTheme.ROW_EVEN : DiagnosticTheme.ROW_ODD;
                }
                guiGraphics.fill(bodyLeft, rowY, bodyRight, rowY + ROW_HEIGHT, rowBg);
                guiGraphics.fill(bodyLeft, rowY + ROW_HEIGHT - 1, bodyRight, rowY + ROW_HEIGHT, 0xFF1A1A1A);

                if (problem) {
                    int stripColor = (!node.chunkLoaded() || !node.active() || node.avgTickMicros() >= 100.0 || node.maxTickMicros() >= 500.0)
                            ? DiagnosticTheme.STATUS_DANGER
                            : DiagnosticTheme.STATUS_WARN;
                    guiGraphics.fill(bodyLeft, rowY, bodyLeft + 2, rowY + ROW_HEIGHT, stripColor);
                } else if (!displayRow.childRow() && node.isMultiblockGroup()) {
                    guiGraphics.fill(bodyLeft, rowY, bodyLeft + 2, rowY + ROW_HEIGHT, DiagnosticTheme.TEXT_PRIMARY);
                } else if (displayRow.childRow()) {
                    guiGraphics.fill(bodyLeft + 5, rowY, bodyLeft + 6, rowY + (displayRow.lastChild() ? ROW_HEIGHT / 2 : ROW_HEIGHT), 0xFF404040);
                    guiGraphics.fill(bodyLeft + 5, rowY + ROW_HEIGHT / 2, bodyLeft + 11, rowY + ROW_HEIGHT / 2 + 1, 0xFF404040);
                }

                renderNodeRow(guiGraphics, displayRow, rowY);
            }
        } finally {
            guiGraphics.disableScissor();
        }

        if (hoveredRow != null) {
            return buildNodeTooltip(hoveredRow, header);
        }
        return null;
    }

    private void renderNodeRow(GuiGraphics guiGraphics, DisplayRow displayRow, int rowY) {
        NodeSnapshot node = displayRow.snapshot();
        boolean isGroup = !displayRow.childRow() && node.isGrouped();
        int textY = rowY + (ROW_HEIGHT - this.font.lineHeight) / 2 + 1;

        // 1. Icon（展开子行略微右缩进，聚合父行附带展开箭头）
        ItemStack iconStack = getIconStack(node.itemId());
        int indent = displayRow.childRow() ? 6 : 0;
        if (!iconStack.isEmpty()) {
            int iconX = this.colX[COL_ICON] + Math.max(1, (this.colW[COL_ICON] - 16) / 2) + (displayRow.childRow() ? 3 : 0);
            guiGraphics.renderItem(iconStack, iconX, rowY + 1);
        }

        // 2. Name（多方块标注 [多方块]，聚合行带 ▸/▾ 展开符号与 ×数量）
        String prefix = "";
        if (isGroup) {
            boolean expanded = this.expandedGroupKeys.contains(node.groupKey());
            String chevron = expanded ? "▾ " : "▸ ";
            prefix = node.isMultiblockGroup() ? (chevron + "[多方块] ") : chevron;
        }
        String baseName = resolveNodeDisplayName(node);
        String suffix = isGroup ? (" ×" + node.groupCount()) : "";
        String displayName = prefix + baseName + suffix;
        int nameColor = (!node.active() || !node.chunkLoaded())
                ? DiagnosticTheme.TEXT_MUTED
                : DiagnosticTheme.TEXT_PRIMARY;
        String clippedName = DiagnosticTheme.truncateToWidth(this.font, displayName, Math.max(12, this.colW[COL_NAME] - 4 - indent));
        guiGraphics.drawString(this.font, clippedName, this.colX[COL_NAME] + 2 + indent, textY, nameColor, false);

        // 3. Coords（聚合行显示在线统计与展开状态，单节点显示坐标）
        String coordsText = isGroup
                ? (node.groupActiveCount() + "/" + node.groupCount() + " 在线")
                : formatNodeCoordsShort(node, this.colW[COL_COORDS] >= 84);
        String clippedCoords = DiagnosticTheme.truncateToWidth(this.font, coordsText, this.colW[COL_COORDS] - 4);
        guiGraphics.drawString(this.font, clippedCoords, this.colX[COL_COORDS] + 2, textY, DiagnosticTheme.TEXT_SECONDARY, false);

        // 4. Avg µs & 5. Max µs
        MetricSource tickSource = node.tickSource();
        String avgText;
        String maxText;
        int avgColor;
        int maxColor;
        if (tickSource == MetricSource.UNAVAILABLE) {
            avgText = "—";
            maxText = "—";
            avgColor = DiagnosticTheme.TEXT_MUTED;
            maxColor = DiagnosticTheme.TEXT_MUTED;
        } else if (tickSource == MetricSource.PASSIVE) {
            avgText = "0.0";
            maxText = "被动";
            avgColor = DiagnosticTheme.TEXT_MUTED;
            maxColor = DiagnosticTheme.TEXT_MUTED;
        } else if (tickSource == MetricSource.TRACKER_RATE_ONLY) {
            avgText = node.avgTickMicros() > 0.0 ? ("~" + DiagnosticTheme.formatCompactNumber(node.avgTickMicros())) : "~";
            maxText = node.maxTickMicros() > 0.0 ? ("~" + DiagnosticTheme.formatCompactNumber(node.maxTickMicros())) : "~";
            avgColor = DiagnosticTheme.TEXT_MUTED;
            maxColor = DiagnosticTheme.TEXT_MUTED;
        } else {
            avgText = DiagnosticTheme.formatCompactNumber(node.avgTickMicros());
            maxText = DiagnosticTheme.formatCompactNumber(node.maxTickMicros());
            avgColor = node.avgTickMicros() >= 100.0
                    ? DiagnosticTheme.STATUS_DANGER
                    : (node.avgTickMicros() >= 50.0 ? DiagnosticTheme.STATUS_WARN : DiagnosticTheme.TEXT_PRIMARY);
            maxColor = node.maxTickMicros() >= 500.0
                    ? DiagnosticTheme.STATUS_DANGER
                    : (node.maxTickMicros() >= 200.0 ? DiagnosticTheme.STATUS_WARN : DiagnosticTheme.TEXT_SECONDARY);
        }
        drawCellRight(guiGraphics, COL_AVG, avgText, textY, avgColor);
        drawCellRight(guiGraphics, COL_MAX, maxText, textY, maxColor);

        // 6. Freq (/s)
        String freqText = this.colW[COL_FREQ] >= 36
                ? DiagnosticTheme.formatCompactNumber(node.ticksPerSecond()) + "/s"
                : DiagnosticTheme.formatCompactNumber(node.ticksPerSecond());
        drawCellRight(guiGraphics, COL_FREQ, freqText, textY, DiagnosticTheme.TEXT_SECONDARY);

        // 7. Oscillation
        String oscText = String.format(Locale.ROOT, "%.1f", node.oscillationScore());
        int oscColor = node.oscillationScore() >= 6.0
                ? DiagnosticTheme.STATUS_DANGER
                : (node.oscillationScore() >= 3.0 ? DiagnosticTheme.STATUS_WARN : DiagnosticTheme.TEXT_SECONDARY);
        drawCellRight(guiGraphics, COL_OSC, oscText, textY, oscColor);

        // 8. IO/s
        String ioText;
        int ioColor;
        if (node.ioSource() == MetricSource.UNAVAILABLE) {
            ioText = "—";
            ioColor = DiagnosticTheme.TEXT_MUTED;
        } else {
            ioText = DiagnosticTheme.formatCompactNumber(node.ioPerSecond());
            ioColor = DiagnosticTheme.TEXT_PRIMARY;
        }
        drawCellRight(guiGraphics, COL_IO, ioText, textY, ioColor);

        // 9. Idle Power
        String powerText = DiagnosticTheme.formatCompactNumber(node.idlePower());
        drawCellRight(guiGraphics, COL_POWER, powerText, textY, DiagnosticTheme.TEXT_PRIMARY);
    }

    private void drawCellRight(GuiGraphics guiGraphics, int colIdx, String text, int y, int color) {
        String clipped = DiagnosticTheme.truncateToWidth(this.font, text, this.colW[colIdx] - 4);
        DiagnosticTheme.drawRightAligned(guiGraphics, this.font, clipped, this.colX[colIdx] + this.colW[colIdx] - 2, y, color);
    }

    private void renderScrollbar(GuiGraphics guiGraphics, int rowCount, int mouseX, int mouseY) {
        int trackTop = this.tableBodyY;
        int trackH = this.tableBodyH;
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

    private void drawCenteredBodyMessage(GuiGraphics guiGraphics, Component message, int color) {
        int w = this.font.width(message);
        int x = this.tableX + (this.tableContentW - w) / 2;
        int y = this.tableBodyY + (this.tableBodyH - this.font.lineHeight) / 2;
        guiGraphics.drawString(this.font, message, x, y, color, false);
    }

    private void renderToast(GuiGraphics guiGraphics) {
        if (this.toastMessage == null || System.currentTimeMillis() >= this.toastExpireAtMillis) {
            return;
        }
        String text = DiagnosticTheme.truncateToWidth(this.font, this.toastMessage.getString(), this.panelW - 36);
        int boxW = Math.min(this.panelW - 20, this.font.width(text) + 18);
        int boxH = 18;
        int boxX = this.panelX + (this.panelW - boxW) / 2;
        int boxY = this.panelY + this.panelH - boxH - 8;

        DiagnosticTheme.drawPanel(guiGraphics, boxX, boxY, boxW, boxH, DiagnosticTheme.BG_TOAST, DiagnosticTheme.ACCENT_CYAN);
        guiGraphics.fill(boxX + 1, boxY + 1, boxX + 3, boxY + boxH - 1, DiagnosticTheme.ACCENT_CYAN);
        guiGraphics.drawString(this.font, text, boxX + 9, boxY + 5, DiagnosticTheme.TEXT_PRIMARY, false);
    }

    private List<Component> buildNodeTooltip(DisplayRow displayRow, @Nullable GridSnapshotHeader header) {
        NodeSnapshot node = displayRow.snapshot();
        boolean isGroup = !displayRow.childRow() && node.isGrouped();
        List<Component> lines = new ArrayList<>();
        String title = resolveNodeDisplayName(node) + (isGroup ? (" ×" + node.groupCount()) : "");
        lines.add(Component.literal(title).withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD));
        lines.add(Component.literal(node.itemId().toString()).withStyle(ChatFormatting.DARK_GRAY));

        LagLevel lag = isGroup
                ? LagLevel.evaluateGroup(node.avgTickMicros(), node.maxTickMicros(), node.oscillationScore())
                : LagLevel.evaluate(node.avgTickMicros(), node.maxTickMicros(), node.oscillationScore());
        lines.add(Component.translatable("ae2toolkit.ui.tooltip.lag_level", lag.toColoredBadge())
                .withStyle(ChatFormatting.GRAY));

        if (isGroup) {
            lines.add(Component.translatable(
                    "ae2toolkit.ui.tooltip.group_summary",
                    node.groupActiveCount(),
                    node.groupCount()
            ).withStyle(ChatFormatting.GRAY));
        } else {
            String sideText = node.side() != null ? " [" + node.side().getName() + "]" : "";
            lines.add(Component.translatable(
                    "ae2toolkit.ui.tooltip.location",
                    node.dimension().toString(),
                    node.pos().getX(),
                    node.pos().getY(),
                    node.pos().getZ(),
                    sideText
            ).withStyle(ChatFormatting.GRAY));

            Component activeComp = Component.translatable(node.active() ? "ae2toolkit.ui.state.active" : "ae2toolkit.ui.state.inactive")
                    .withStyle(node.active() ? ChatFormatting.GREEN : ChatFormatting.RED);
            Component loadedComp = Component.translatable(node.chunkLoaded() ? "ae2toolkit.ui.state.loaded" : "ae2toolkit.ui.state.unloaded")
                    .withStyle(node.chunkLoaded() ? ChatFormatting.GREEN : ChatFormatting.RED);
            lines.add(Component.translatable("ae2toolkit.ui.tooltip.status", activeComp, loadedComp).withStyle(ChatFormatting.GRAY));
        }

        lines.add(Component.translatable(
                "ae2toolkit.ui.tooltip.metrics",
                String.format(Locale.ROOT, "%.2f", node.avgTickMicros()),
                String.format(Locale.ROOT, "%.2f", node.maxTickMicros()),
                String.format(Locale.ROOT, "%.1f", node.ticksPerSecond()),
                String.format(Locale.ROOT, "%.2f", node.oscillationScore())
        ).withStyle(ChatFormatting.WHITE));

        lines.add(Component.translatable(
                "ae2toolkit.ui.tooltip.io_power",
                node.ioSource() == MetricSource.UNAVAILABLE ? "—" : String.format(Locale.ROOT, "%.1f/s", node.ioPerSecond()),
                String.format(Locale.ROOT, "%.2f", node.idlePower())
        ).withStyle(ChatFormatting.GRAY));

        lines.add(Component.translatable(
                "ae2toolkit.ui.tooltip.sources",
                Component.translatable(node.tickSource().getTranslationKey()),
                Component.translatable(node.ioSource().getTranslationKey())
        ).withStyle(ChatFormatting.DARK_GRAY));

        if (header != null && (!header.tickHookAvailable() || !header.ioHookAvailable())) {
            lines.add(Component.translatable("ae2toolkit.ui.tooltip.hook_missing_note").withStyle(ChatFormatting.YELLOW));
        }

        if (isGroup) {
            lines.add(Component.translatable("ae2toolkit.ui.tooltip.click_expand").withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC));
        } else {
            lines.add(Component.translatable("ae2toolkit.ui.tooltip.click_locate").withStyle(ChatFormatting.DARK_GRAY, ChatFormatting.ITALIC));
            lines.add(Component.translatable("ae2toolkit.ui.tooltip.right_click_detail").withStyle(ChatFormatting.DARK_GRAY, ChatFormatting.ITALIC));
        }
        return lines;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (super.mouseClicked(mouseX, mouseY, button)) {
            return true;
        }
        if (this.activeTab == DiagnosticTab.CRAFT) {
            return this.craftTabRenderer.mouseClicked(mouseX, mouseY, button);
        }
        if (this.activeTab == DiagnosticTab.P2P) {
            return this.p2pTabRenderer.mouseClicked(mouseX, mouseY, button);
        }
        if (this.activeTab == DiagnosticTab.PATTERN) {
            return this.patternTabRenderer.mouseClicked(mouseX, mouseY, button);
        }
        if ((button != 0 && button != 1) || this.activeTab != DiagnosticTab.HEALTH) {
            return false;
        }

        // 点击表格区域时取消搜索框焦点
        if (this.searchBox != null && this.searchBox.isFocused()) {
            this.searchBox.setFocused(false);
            this.setFocused(null);
        }

        // 1. 点击可排序表头
        if (button == 0 && mouseY >= this.tableHeaderY && mouseY < this.tableHeaderY + this.tableHeaderH) {
            for (int i = 1; i < COL_COUNT; i++) {
                RankMetric metric = COLUMN_METRICS[i];
                if (metric != null && mouseX >= this.colX[i] && mouseX < this.colX[i] + this.colW[i]) {
                    if (this.sortMetric == metric) {
                        this.ascending = !this.ascending;
                    } else {
                        this.sortMetric = metric;
                        this.ascending = false;
                    }
                    this.currentPage = 0;
                    this.scrollOffset = 0.0;
                    DiagnosticTheme.playClickSound();
                    requestHealthSnapshot();
                    return true;
                }
            }
        }

        List<DisplayRow> rows = getDisplayRows();
        double maxScroll = getMaxScroll(rows.size());

        // 2. 点击或拖拽滚动条
        if (button == 0 && maxScroll > 0.0
                && mouseX >= this.scrollbarX - 1 && mouseX <= this.scrollbarX + SCROLLBAR_WIDTH + 1
                && mouseY >= this.tableBodyY && mouseY < this.tableBodyY + this.tableBodyH) {
            int trackH = this.tableBodyH;
            int totalContentH = rows.size() * ROW_HEIGHT;
            int thumbH = Math.max(16, (int) Math.round((double) trackH * trackH / totalContentH));
            int thumbRange = Math.max(1, trackH - thumbH);
            int thumbY = this.tableBodyY + (int) Math.round((this.scrollOffset / maxScroll) * thumbRange);

            if (mouseY < thumbY || mouseY > thumbY + thumbH) {
                double targetRatio = (mouseY - this.tableBodyY - thumbH / 2.0) / thumbRange;
                this.scrollOffset = Math.max(0.0, Math.min(maxScroll, targetRatio * maxScroll));
            }
            this.draggingScrollbar = true;
            this.dragStartMouseY = mouseY;
            this.dragStartScroll = this.scrollOffset;
            return true;
        }

        // 3. 点击表格行：聚合父行左键展开/收起，单节点左键定位 / 右键查看单机详情
        if (mouseX >= this.tableX && mouseX < this.tableX + this.tableContentW
                && mouseY >= this.tableBodyY && mouseY < this.tableBodyY + this.tableBodyH
                && !rows.isEmpty()) {
            int rowIdx = (int) Math.floor((mouseY - this.tableBodyY + this.scrollOffset) / ROW_HEIGHT);
            if (rowIdx >= 0 && rowIdx < rows.size()) {
                DisplayRow displayRow = rows.get(rowIdx);
                NodeSnapshot node = displayRow.snapshot();
                boolean isGroup = !displayRow.childRow() && node.isGrouped();

                if (isGroup && button == 0) {
                    String key = node.groupKey();
                    if (this.expandedGroupKeys.contains(key)) {
                        this.expandedGroupKeys.remove(key);
                    } else {
                        this.expandedGroupKeys.add(key);
                        requestGroupMembers(key);
                    }
                    DiagnosticTheme.playClickSound();
                    return true;
                }

                if (button == 1 && !isGroup) {
                    PacketDistributor.sendToServer(new RequestMachineDetailPayload(
                            node.dimension(), node.pos(), node.side(), false
                    ));
                    DiagnosticTheme.playClickSound();
                    return true;
                }

                String displayName = resolveNodeDisplayName(node);
                PacketDistributor.sendToServer(new LocateNodePayload(
                        this.gridId,
                        node.dimension(),
                        node.pos(),
                        node.side(),
                        displayName
                ));
                DiagnosticTheme.playClickSound();
                String coords = node.pos().getX() + ", " + node.pos().getY() + ", " + node.pos().getZ();
                this.toastMessage = Component.translatable("ae2toolkit.ui.toast.locating", displayName, coords);
                this.toastExpireAtMillis = System.currentTimeMillis() + TOAST_DURATION_MS;
                return true;
            }
        }

        return false;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (this.activeTab == DiagnosticTab.CRAFT
                && this.craftTabRenderer.mouseDragged(mouseX, mouseY, button, dragX, dragY)) {
            return true;
        }
        if (this.activeTab == DiagnosticTab.P2P
                && this.p2pTabRenderer.mouseDragged(mouseX, mouseY, button, dragX, dragY)) {
            return true;
        }
        if (this.activeTab == DiagnosticTab.PATTERN
                && this.patternTabRenderer.mouseDragged(mouseX, mouseY, button, dragX, dragY)) {
            return true;
        }
        if (this.draggingScrollbar && button == 0 && this.activeTab == DiagnosticTab.HEALTH) {
            List<DisplayRow> rows = getDisplayRows();
            double maxScroll = getMaxScroll(rows.size());
            if (maxScroll > 0.0) {
                int trackH = this.tableBodyH;
                int totalContentH = rows.size() * ROW_HEIGHT;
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
        if (this.activeTab == DiagnosticTab.CRAFT
                && this.craftTabRenderer.mouseReleased(mouseX, mouseY, button)) {
            return true;
        }
        if (this.activeTab == DiagnosticTab.P2P
                && this.p2pTabRenderer.mouseReleased(mouseX, mouseY, button)) {
            return true;
        }
        if (this.activeTab == DiagnosticTab.PATTERN
                && this.patternTabRenderer.mouseReleased(mouseX, mouseY, button)) {
            return true;
        }
        if (button == 0 && this.draggingScrollbar) {
            this.draggingScrollbar = false;
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (this.activeTab == DiagnosticTab.CRAFT
                && this.craftTabRenderer.mouseScrolled(mouseX, mouseY, scrollY)) {
            return true;
        }
        if (this.activeTab == DiagnosticTab.P2P
                && this.p2pTabRenderer.mouseScrolled(mouseX, mouseY, scrollY)) {
            return true;
        }
        if (this.activeTab == DiagnosticTab.PATTERN
                && this.patternTabRenderer.mouseScrolled(mouseX, mouseY, scrollY)) {
            return true;
        }
        if (this.activeTab == DiagnosticTab.HEALTH
                && mouseX >= this.tableX && mouseX <= this.scrollbarX + SCROLLBAR_WIDTH
                && mouseY >= this.tableBodyY && mouseY <= this.tableBodyY + this.tableBodyH) {
            double maxScroll = getMaxScroll(getDisplayRows().size());
            if (maxScroll > 0.0) {
                this.scrollOffset = Math.max(0.0, Math.min(maxScroll, this.scrollOffset - scrollY * ROW_HEIGHT * 2.0));
                return true;
            }
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (this.activeTab == DiagnosticTab.P2P && this.p2pTabRenderer.isEditingText()) {
            if (this.p2pTabRenderer.keyPressed(keyCode, scanCode, modifiers)) {
                return true;
            }
        }
        if (this.activeTab == DiagnosticTab.PATTERN && this.patternTabRenderer.isTyping()) {
            if (this.patternTabRenderer.keyPressed(keyCode, scanCode, modifiers)) {
                return true;
            }
        }
        if (this.searchBox != null && this.searchBox.isFocused()) {
            if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
                this.searchDebounceCountdown = 0;
                this.currentPage = 0;
                this.scrollOffset = 0.0;
                requestHealthSnapshot();
                return true;
            }
            return super.keyPressed(keyCode, scanCode, modifiers);
        }
        if (DiagnosticTheme.isInventoryCloseKey(keyCode, scanCode)) {
            this.onClose();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        if (this.activeTab == DiagnosticTab.P2P && this.p2pTabRenderer.charTyped(codePoint, modifiers)) {
            return true;
        }
        if (this.activeTab == DiagnosticTab.PATTERN && this.patternTabRenderer.charTyped(codePoint, modifiers)) {
            return true;
        }
        return super.charTyped(codePoint, modifiers);
    }

    @Override
    public void removed() {
        super.removed();
        if (!this.suppressUnsubscribeOnSwitch) {
            Ae2ToolkitClient.sendRequest(RequestKind.UNSUBSCRIBE, -1, 0, "", "", false);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Nullable
    private GridSnapshotHeader getMatchingHeader() {
        GridSnapshotHeader header = Ae2ToolkitClient.getLatestHealthHeader();
        if (header != null && header.gridId() == this.gridId) {
            return header;
        }
        return null;
    }

    private List<DisplayRow> getDisplayRows() {
        List<NodeSnapshot> topLevel = getVisibleNodes();
        if (topLevel.isEmpty()) {
            return List.of();
        }
        List<DisplayRow> result = new ArrayList<>(topLevel.size());
        for (NodeSnapshot node : topLevel) {
            result.add(new DisplayRow(node, false, false));
            if (this.groupedView && node.isGrouped() && this.expandedGroupKeys.contains(node.groupKey())) {
                List<NodeSnapshot> members = Ae2ToolkitClient.getHealthGroupMembers(this.gridId, node.groupKey());
                for (int i = 0; i < members.size(); i++) {
                    NodeSnapshot member = members.get(i);
                    if (!this.problemsOnly || isProblemNode(member)) {
                        result.add(new DisplayRow(member, true, i == members.size() - 1));
                    }
                }
            }
        }
        return result;
    }

    private List<NodeSnapshot> getVisibleNodes() {
        if (getMatchingHeader() == null || Ae2ToolkitClient.getLatestHealthNodesGridId() != this.gridId) {
            return List.of();
        }
        List<NodeSnapshot> raw = Ae2ToolkitClient.getLatestHealthNodes();
        if (!this.problemsOnly) {
            return raw;
        }
        List<NodeSnapshot> filtered = new ArrayList<>();
        for (NodeSnapshot node : raw) {
            if (isProblemNode(node)) {
                filtered.add(node);
            }
        }
        return filtered;
    }

    private static boolean isProblemNode(NodeSnapshot node) {
        return !node.chunkLoaded()
                || !node.active()
                || node.oscillationScore() >= 6.0
                || node.avgTickMicros() >= 100.0
                || node.maxTickMicros() >= 500.0;
    }

    private double getMaxScroll(int rowCount) {
        return Math.max(0.0, (double) rowCount * ROW_HEIGHT - this.tableBodyH);
    }

    private void clampScrollOffset(int rowCount) {
        double maxScroll = getMaxScroll(rowCount);
        if (this.scrollOffset < 0.0) {
            this.scrollOffset = 0.0;
        } else if (this.scrollOffset > maxScroll) {
            this.scrollOffset = maxScroll;
        }
    }

    private ItemStack getIconStack(ResourceLocation itemId) {
        return this.iconCache.computeIfAbsent(itemId, id -> {
            Item item = BuiltInRegistries.ITEM.get(id);
            return (item != null && item != Items.AIR) ? new ItemStack(item) : ItemStack.EMPTY;
        });
    }

    private static String resolveNodeDisplayName(NodeSnapshot node) {
        if (node.customName() != null && !node.customName().isBlank()) {
            return node.customName();
        }
        if (node.nameTranslationKey() != null && !node.nameTranslationKey().isBlank()) {
            return Component.translatable(node.nameTranslationKey()).getString();
        }
        return node.itemId().toString();
    }

    private static String formatNodeCoordsShort(NodeSnapshot node, boolean includeOverworldPrefix) {
        String xyz = node.pos().getX() + "," + node.pos().getY() + "," + node.pos().getZ();
        boolean isOverworld = "minecraft".equals(node.dimension().getNamespace())
                && "overworld".equals(node.dimension().getPath());
        if (!isOverworld || includeOverworldPrefix) {
            return DiagnosticTheme.formatDimensionShort(node.dimension()) + " " + xyz;
        }
        return xyz;
    }
}
