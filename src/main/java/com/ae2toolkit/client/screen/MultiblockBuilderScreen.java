package com.ae2toolkit.client.screen;

import com.ae2toolkit.client.compat.JeiBookmarkHelper;
import com.ae2toolkit.client.render.BlueprintMeshCompiler;
import com.ae2toolkit.client.render.HighlightRenderTypes;
import com.ae2toolkit.client.render.MultiblockProjectionManager;
import com.ae2toolkit.config.Ae2ToolkitClientConfig;
import com.ae2toolkit.item.MultiblockBuilderItem;
import com.ae2toolkit.module.builder.BlueprintConfig;
import com.ae2toolkit.module.builder.MultiblockBlockPalette;
import com.ae2toolkit.module.builder.MultiblockBlueprint;
import com.ae2toolkit.module.builder.MultiblockCatalog;
import com.ae2toolkit.module.builder.MultiblockDismantleService;
import com.ae2toolkit.module.builder.RequiredBuilderRegistry;
import com.ae2toolkit.network.BuilderActionPayload;
import com.ae2toolkit.network.BuilderStockPayload;
import com.ae2toolkit.network.DismantleActionPayload;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL11;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.FogRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

/**
 * ME 多方块构筑器主界面（三栏式黑白像素布局）：
 * - 左栏：按「所属模组」分类列表（带中文模组名与结构数量，点击直接切换分类）；
 * - 中栏：搜索框 + 当前模组分类下的多方块机器列表；
 * - 右上：交互式 3D 预览，支持「构筑前 / 构筑后 / 通电效果」三态切换、拖拽旋转、滚轮缩放、分层查看；
 *   并针对 AE2 轮椅（星渊仪/星霓穹仪/日晷浑天仪）、沉浸工程与奥瑞科技自动调用原生或成型态渲染；
 * - 右下：AE2 网络链接状态、实时库存对照、放出投影/旋转/一键从 AE 构建/清除投影。
 */
public class MultiblockBuilderScreen extends Screen {
    private static final int MOD_ROW_H = 18;
    private static final int LIST_ROW_H = 26;
    private static final int MAT_ROW_H = 18;
    private static final int CFG_ROW_H = 17;

    private record ModCategory(String modId, String displayName, int count) {
    }

    private final BlockPos suggestedOrigin;

    private List<MultiblockBlueprint> allBlueprints = List.of();
    private List<ModCategory> modCategories = List.of();
    private String selectedModId = ""; // "" 表示全部模组
    private String searchQuery = "";

    private List<MultiblockBlueprint> filteredBlueprints = List.of();
    private @Nullable MultiblockBlueprint selectedBlueprint;
    private @Nullable BuilderStockPayload latestStock;
    private Map<String, Integer> currentConfig = new LinkedHashMap<>();
    private final Map<ResourceLocation, Map<String, Integer>> savedConfigs = new LinkedHashMap<>();
    private Map<ResourceLocation, ResourceLocation> currentOverrides = new LinkedHashMap<>();
    private final Map<ResourceLocation, Map<ResourceLocation, ResourceLocation>> savedOverrides = new LinkedHashMap<>();
    private Map<BlockPos, ResourceLocation> currentPosOverrides = new LinkedHashMap<>();
    private final Map<ResourceLocation, Map<BlockPos, ResourceLocation>> savedPosOverrides = new LinkedHashMap<>();
    private boolean configDrawerOpen = false;
    private boolean missingOnlyFilter = false;

    // 3D 预览交互与三态展示（构筑前 / 构筑后 / 通电效果）
    private MultiblockBlueprint.PreviewMode previewMode = MultiblockBlueprint.PreviewMode.BEFORE_BUILD;
    private float previewYaw = 38.0F;
    private float previewPitch = 24.0F;
    private float previewZoom = 1.0F;
    private float previewPanX = 0.0F;
    private float previewPanY = 0.0F;
    private boolean autoSpin = true;
    private boolean draggingPreview = false;
    private boolean panningPreview = false;
    private boolean draggingOpacitySlider = false;
    private BlueprintMeshCompiler.LayerMode layerMode = BlueprintMeshCompiler.LayerMode.ALL;
    private int layerFilter = 0;

    // 当前 3D 展示区实际视口矩形（避开分栏配置抽屉）与右键方块替换弹窗状态
    private int lastPreviewVx, lastPreviewVy, lastPreviewVw, lastPreviewVh;
    private @Nullable MultiblockBlueprint.BlockEntry hoveredPreviewEntry;
    private boolean popupOpen = false;
    private int popupX, popupY, popupW, popupH;
    private @Nullable BlockPos popupTargetPos;
    private @Nullable net.minecraft.world.level.block.Block popupTargetBlock;
    private List<net.minecraft.world.level.block.Block> popupOptions = List.of();
    private boolean popupSingleBlockMode = false; // false=同类全部, true=仅此方块

    // 三栏与参数栏独立滚动状态
    private double modScroll = 0.0;
    private double listScroll = 0.0;
    private double matScroll = 0.0;
    private double configScroll = 0.0;

    // 预览用临时 BlockEntity 缓存（避免每帧新建导致 GeckoLib 动画重置与 GC 抖动）
    private final Map<String, BlockEntity> previewBeCache = new LinkedHashMap<>();
    // UI 3D 预览 GPU VBO 缓存（支持数万方块清晰零卡顿预览 + CTM 连接纹理）
    private @Nullable BlueprintMeshCompiler.CompiledMesh previewMesh;
    private boolean previewMeshDirty = true;

    // 布局坐标
    private int panelX, panelY, panelW, panelH;
    private int modX, modY, modW, modH;
    private int midX, midY, midW, midH;
    private int listY, listH;
    private int rightX, rightW;
    private int previewY, previewH;
    private int matPanelY, matPanelH;
    private int matListY, matListH;
    private int opacitySliderY, opacityTrackX, opacityTrackW;

    // 控件引用
    private @Nullable EditBox searchBox;
    private @Nullable DiagnosticTheme.FlatButton themeBtn;
    private @Nullable DiagnosticTheme.FlatButton vaultBtn;
    private @Nullable DiagnosticTheme.FlatButton configBtn;
    private @Nullable DiagnosticTheme.FlatButton missingOnlyBtn;
    private @Nullable DiagnosticTheme.FlatButton bookmarkJeiBtn;
    private @Nullable DiagnosticTheme.FlatButton modeBeforeBtn;
    private @Nullable DiagnosticTheme.FlatButton modeAfterBtn;
    private @Nullable DiagnosticTheme.FlatButton modePoweredBtn;
    private @Nullable DiagnosticTheme.FlatButton layerAllBtn;
    private @Nullable DiagnosticTheme.FlatButton layerSingleBtn;
    private @Nullable DiagnosticTheme.FlatButton layerCumBtn;
    private @Nullable DiagnosticTheme.FlatButton layerDownBtn;
    private @Nullable DiagnosticTheme.FlatButton layerBtn;
    private @Nullable DiagnosticTheme.FlatButton layerUpBtn;
    private @Nullable DiagnosticTheme.FlatButton spinBtn;
    private @Nullable DiagnosticTheme.FlatButton projectBtn;
    private @Nullable DiagnosticTheme.FlatButton rotateBtn;
    private @Nullable DiagnosticTheme.FlatButton buildBtn;
    private @Nullable DiagnosticTheme.FlatButton dismantleBtn;
    private @Nullable DiagnosticTheme.FlatButton clearProjBtn;

    public MultiblockBuilderScreen(BlockPos suggestedOrigin) {
        super(Component.translatable("ae2toolkit.builder.ui.title"));
        this.suggestedOrigin = suggestedOrigin != null ? suggestedOrigin.immutable() : BlockPos.ZERO;
        this.autoSpin = Ae2ToolkitClientConfig.isPreviewAutoSpin();
    }

    public void onStockUpdated(BuilderStockPayload payload) {
        if (this.selectedBlueprint != null && this.selectedBlueprint.id().equals(payload.blueprintId())) {
            this.latestStock = payload;
        }
    }

    @Override
    protected void init() {
        super.init();
        Minecraft mc = Minecraft.getInstance();
        this.allBlueprints = MultiblockCatalog.getAll(mc.level, mc.getResourceManager());

        // 统计各模组分类与数量
        Map<String, String> nameMap = new LinkedHashMap<>();
        Map<String, Integer> countMap = new LinkedHashMap<>();
        for (MultiblockBlueprint bp : this.allBlueprints) {
            nameMap.putIfAbsent(bp.modId(), bp.modName());
            countMap.merge(bp.modId(), 1, Integer::sum);
        }
        List<ModCategory> cats = new ArrayList<>();
        cats.add(new ModCategory("", Component.translatable("ae2toolkit.builder.ui.mod_all_short").getString(), this.allBlueprints.size()));
        for (Map.Entry<String, String> e : nameMap.entrySet()) {
            cats.add(new ModCategory(e.getKey(), e.getValue(), countMap.getOrDefault(e.getKey(), 0)));
        }
        this.modCategories = List.copyOf(cats);

        computeLayout();
        buildWidgets();
        rebuildFilteredList();

        MultiblockBlueprint activeProj = MultiblockProjectionManager.getInstance().getActiveBlueprint();
        if (this.selectedBlueprint == null) {
            if (activeProj != null) {
                selectBlueprint(activeProj);
            } else if (!this.filteredBlueprints.isEmpty()) {
                selectBlueprint(this.filteredBlueprints.get(0));
            }
        } else {
            requestSelectedStock();
        }
    }

    private void computeLayout() {
        int marginX = this.width >= 420 ? 14 : 6;
        int marginY = this.height >= 260 ? 12 : 6;
        this.panelW = Math.max(320, Math.min(this.width - marginX, 660));
        this.panelH = Math.max(210, Math.min(this.height - marginY, 376));
        this.panelX = (this.width - this.panelW) / 2;
        this.panelY = (this.height - this.panelH) / 2;

        int pad = 6;
        int bodyTop = this.panelY + 29;
        int bodyH = this.panelH - 35;

        // 左栏：模组分类目录（约 21% 宽）
        this.modX = this.panelX + pad;
        this.modY = bodyTop;
        this.modW = Math.max(76, Math.min(118, (int) Math.round(this.panelW * 0.19)));
        this.modH = bodyH;

        // 中栏：搜索 + 多方块列表（约 29% 宽）
        this.midX = this.modX + this.modW + pad;
        this.midY = bodyTop;
        this.midW = Math.max(106, Math.min(185, (int) Math.round(this.panelW * 0.28)));
        this.midH = bodyH;
        this.listY = this.midY + 21;
        this.listH = Math.max(40, (this.midY + this.midH) - this.listY);

        // 右栏：3D 预览 + 材料/操作（剩余约 50% 宽）
        this.rightX = this.midX + this.midW + pad;
        this.rightW = (this.panelX + this.panelW - pad) - this.rightX;

        this.previewY = bodyTop;
        this.previewH = Math.max(96, (int) Math.round(bodyH * 0.54));

        this.matPanelY = this.previewY + this.previewH + 5;
        this.matPanelH = Math.max(76, (bodyTop + bodyH) - this.matPanelY);
        this.matListY = this.matPanelY + 17;
        this.matListH = Math.max(18, this.matPanelH - 58);
        this.opacitySliderY = this.matPanelY + this.matPanelH - 38;
    }

    private void buildWidgets() {
        int pad = 6;
        int rightEdge = this.panelX + this.panelW - pad;

        // 顶部关闭按钮 + 搭建器工具库按钮 + UI 风格切换按钮
        int closeX = rightEdge - 18;
        addRenderableWidget(DiagnosticTheme.FlatButton.create(
                closeX, this.panelY + 5, 18, 18,
                Component.literal("×"),
                btn -> onClose()
        ));

        int vaultW = 64;
        int vaultX = closeX - vaultW - 3;
        this.vaultBtn = DiagnosticTheme.FlatButton.create(
                vaultX, this.panelY + 5, vaultW, 18,
                getVaultButtonLabel(),
                btn -> openBuilderVault()
        );
        addRenderableWidget(this.vaultBtn);

        int themeW = 54;
        int themeX = vaultX - themeW - 3;
        this.themeBtn = DiagnosticTheme.FlatButton.create(
                themeX, this.panelY + 5, themeW, 18,
                Component.translatable("ae2toolkit.ui.settings_btn"),
                btn -> {
                    DiagnosticTheme.playClickSound();
                    Minecraft.getInstance().setScreen(new Ae2ToolkitSettingsScreen(this));
                }
        );
        addRenderableWidget(this.themeBtn);

        // 将「⚙ 配置」按钮直接置于多方块展示面板标题栏右侧（归属多方块展示区，绝不遮挡模型）
        int cfgW = 54;
        this.configBtn = DiagnosticTheme.FlatButton.create(
                this.rightX + this.rightW - cfgW - 4, this.previewY + 2, cfgW, 14,
                Component.translatable("ae2toolkit.builder.ui.config_btn"),
                btn -> {
                    this.configDrawerOpen = !this.configDrawerOpen;
                    this.configScroll = 0.0;
                    if (this.configBtn != null) this.configBtn.setHighlighted(this.configDrawerOpen);
                    DiagnosticTheme.playClickSound();
                }
        ).setHighlighted(this.configDrawerOpen);
        this.configBtn.visible = this.selectedBlueprint != null && this.selectedBlueprint.isConfigurable();
        addRenderableWidget(this.configBtn);

        // 中栏搜索框
        EditBox box = new EditBox(
                this.font,
                this.midX,
                this.midY,
                this.midW,
                17,
                Component.translatable("ae2toolkit.builder.ui.search_hint")
        );
        box.setMaxLength(96);
        box.setBordered(true);
        box.setTextColor(DiagnosticTheme.TEXT_PRIMARY);
        box.setHint(Component.translatable("ae2toolkit.builder.ui.search_hint").withStyle(ChatFormatting.DARK_GRAY));
        box.setValue(this.searchQuery);
        box.setResponder(val -> {
            this.searchQuery = val == null ? "" : val;
            this.listScroll = 0.0;
            rebuildFilteredList();
        });
        this.searchBox = box;
        addRenderableWidget(box);

        // 右上预览第 1 行：三态切换按钮（构筑前 / 构筑后 / 通电效果）+ 自转
        int modeY = this.previewY + 18;
        int modeH = 14;
        int innerW = Math.max(120, this.rightW - 8);
        int gapBtn = 2;
        int spinW = Math.max(26, Math.min(38, innerW / 6));
        int remW = Math.max(72, innerW - spinW - gapBtn * 3);
        int modeW = remW / 3;
        int modeWLast = remW - modeW * 2;
        int mx = this.rightX + 4;

        this.modeBeforeBtn = DiagnosticTheme.FlatButton.create(
                mx, modeY, modeW, modeH,
                Component.translatable("ae2toolkit.builder.ui.mode_before"),
                btn -> setPreviewMode(MultiblockBlueprint.PreviewMode.BEFORE_BUILD)
        ).setTabStyle(true).setHighlighted(this.previewMode == MultiblockBlueprint.PreviewMode.BEFORE_BUILD);
        addRenderableWidget(this.modeBeforeBtn);
        mx += modeW + gapBtn;

        this.modeAfterBtn = DiagnosticTheme.FlatButton.create(
                mx, modeY, modeW, modeH,
                Component.translatable("ae2toolkit.builder.ui.mode_after"),
                btn -> setPreviewMode(MultiblockBlueprint.PreviewMode.AFTER_BUILD)
        ).setTabStyle(true).setHighlighted(this.previewMode == MultiblockBlueprint.PreviewMode.AFTER_BUILD);
        addRenderableWidget(this.modeAfterBtn);
        mx += modeW + gapBtn;

        this.modePoweredBtn = DiagnosticTheme.FlatButton.create(
                mx, modeY, modeWLast, modeH,
                Component.translatable("ae2toolkit.builder.ui.mode_powered"),
                btn -> setPreviewMode(MultiblockBlueprint.PreviewMode.POWERED)
        ).setTabStyle(true).setHighlighted(this.previewMode == MultiblockBlueprint.PreviewMode.POWERED);
        addRenderableWidget(this.modePoweredBtn);
        mx += modeWLast + gapBtn;

        this.spinBtn = DiagnosticTheme.FlatButton.create(
                mx, modeY, spinW, modeH,
                Component.translatable("ae2toolkit.builder.ui.auto_spin"),
                btn -> {
                    this.autoSpin = !this.autoSpin;
                    if (this.spinBtn != null) this.spinBtn.setHighlighted(this.autoSpin);
                }
        ).setHighlighted(this.autoSpin);
        addRenderableWidget(this.spinBtn);

        // 右上预览第 2 行：分层显示工具条（[全部] [单层] [逐层] | [-] [层数指示] [+]）
        int layerY = this.previewY + 34;
        int layerH = 14;
        int stepW = 14;
        int readoutW = Math.max(36, Math.min(58, innerW / 4));
        int modeGroupW = Math.max(60, innerW - stepW * 2 - readoutW - gapBtn * 5);
        int lModeW = modeGroupW / 3;
        int lModeWLast = modeGroupW - lModeW * 2;
        int lx = this.rightX + 4;

        this.layerAllBtn = DiagnosticTheme.FlatButton.create(
                lx, layerY, lModeW, layerH,
                Component.translatable("ae2toolkit.builder.ui.layer_mode_all"),
                btn -> setLayerMode(BlueprintMeshCompiler.LayerMode.ALL)
        ).setTabStyle(true).setHighlighted(this.layerMode == BlueprintMeshCompiler.LayerMode.ALL);
        addRenderableWidget(this.layerAllBtn);
        lx += lModeW + gapBtn;

        this.layerSingleBtn = DiagnosticTheme.FlatButton.create(
                lx, layerY, lModeW, layerH,
                Component.translatable("ae2toolkit.builder.ui.layer_mode_single"),
                btn -> setLayerMode(BlueprintMeshCompiler.LayerMode.SINGLE)
        ).setTabStyle(true).setHighlighted(this.layerMode == BlueprintMeshCompiler.LayerMode.SINGLE);
        addRenderableWidget(this.layerSingleBtn);
        lx += lModeW + gapBtn;

        this.layerCumBtn = DiagnosticTheme.FlatButton.create(
                lx, layerY, lModeWLast, layerH,
                Component.translatable("ae2toolkit.builder.ui.layer_mode_cumulative"),
                btn -> setLayerMode(BlueprintMeshCompiler.LayerMode.CUMULATIVE)
        ).setTabStyle(true).setHighlighted(this.layerMode == BlueprintMeshCompiler.LayerMode.CUMULATIVE);
        addRenderableWidget(this.layerCumBtn);
        lx += lModeWLast + gapBtn;

        this.layerDownBtn = DiagnosticTheme.FlatButton.create(
                lx, layerY, stepW, layerH,
                Component.literal("-"),
                btn -> stepLayer(Screen.hasShiftDown() ? -5 : -1)
        );
        addRenderableWidget(this.layerDownBtn);
        lx += stepW + gapBtn;

        this.layerBtn = DiagnosticTheme.FlatButton.create(
                lx, layerY, readoutW, layerH,
                getLayerLabel(),
                btn -> stepLayer(1)
        );
        addRenderableWidget(this.layerBtn);
        lx += readoutW + gapBtn;

        this.layerUpBtn = DiagnosticTheme.FlatButton.create(
                lx, layerY, stepW, layerH,
                Component.literal("+"),
                btn -> stepLayer(Screen.hasShiftDown() ? 5 : 1)
        );
        addRenderableWidget(this.layerUpBtn);

        // 右下操作按钮：放出投影 / 旋转 / 从AE构建 / 一键拆除 / 清投影
        int actionY = this.matPanelY + this.matPanelH - 21;
        int actionH = 18;
        int gap = 2;
        int clearW = 36;
        int rotW = 30;
        int dismW = 48;
        int availW = Math.max(70, this.rightW - clearW - rotW - dismW - gap * 4);
        int projW = availW / 2;
        int buildW = availW - projW;

        int ax = this.rightX;
        this.projectBtn = DiagnosticTheme.FlatButton.create(
                ax, actionY, projW, actionH,
                Component.translatable("ae2toolkit.builder.ui.project"),
                btn -> triggerProjectInWorld()
        ).setHighlighted(true);
        addRenderableWidget(this.projectBtn);
        ax += projW + gap;

        this.rotateBtn = DiagnosticTheme.FlatButton.create(
                ax, actionY, rotW, actionH,
                Component.translatable("ae2toolkit.builder.ui.rotate"),
                btn -> {
                    MultiblockProjectionManager.getInstance().rotateClockwise();
                    DiagnosticTheme.playClickSound();
                }
        );
        addRenderableWidget(this.rotateBtn);
        ax += rotW + gap;

        this.buildBtn = DiagnosticTheme.FlatButton.create(
                ax, actionY, buildW, actionH,
                Component.translatable("ae2toolkit.builder.ui.build_ae"),
                btn -> triggerBuildFromAe()
        );
        addRenderableWidget(this.buildBtn);
        ax += buildW + gap;

        this.dismantleBtn = DiagnosticTheme.FlatButton.create(
                ax, actionY, dismW, actionH,
                Component.translatable("ae2toolkit.builder.ui.dismantle"),
                btn -> triggerDismantleCurrent()
        );
        addRenderableWidget(this.dismantleBtn);
        ax += dismW + gap;

        this.clearProjBtn = DiagnosticTheme.FlatButton.create(
                ax, actionY, clearW, actionH,
                Component.translatable("ae2toolkit.builder.ui.clear"),
                btn -> {
                    MultiblockProjectionManager.getInstance().clear();
                    DiagnosticTheme.playClickSound();
                }
        );
        addRenderableWidget(this.clearProjBtn);

        // 材料栏头部快捷按钮：「仅缺失」筛选 + 「★ JEI」一键收藏缺失到 JEI 书签
        int mhY = this.matPanelY + 1;
        int mhH = 14;
        int jeiW = 54;
        int missW = 52;
        this.bookmarkJeiBtn = DiagnosticTheme.FlatButton.create(
                this.rightX + this.rightW - jeiW - 2, mhY, jeiW, mhH,
                Component.translatable("ae2toolkit.builder.ui.bookmark_jei"),
                btn -> bookmarkMissingToJei()
        );
        addRenderableWidget(this.bookmarkJeiBtn);

        this.missingOnlyBtn = DiagnosticTheme.FlatButton.create(
                this.rightX + this.rightW - jeiW - missW - 4, mhY, missW, mhH,
                Component.translatable("ae2toolkit.builder.ui.missing_only"),
                btn -> {
                    this.missingOnlyFilter = !this.missingOnlyFilter;
                    this.matScroll = 0.0;
                    if (this.missingOnlyBtn != null) this.missingOnlyBtn.setHighlighted(this.missingOnlyFilter);
                    DiagnosticTheme.playClickSound();
                }
        ).setHighlighted(this.missingOnlyFilter);
        addRenderableWidget(this.missingOnlyBtn);
    }

    private Component getVaultButtonLabel() {
        int count = RequiredBuilderRegistry.countVaultItems(findClientHeldBuilder());
        return Component.translatable("ae2toolkit.builder.ui.vault_btn", count);
    }

    private ItemStack findClientHeldBuilder() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return ItemStack.EMPTY;
        if (mc.player.getMainHandItem().getItem() instanceof MultiblockBuilderItem) {
            return mc.player.getMainHandItem();
        }
        if (mc.player.getOffhandItem().getItem() instanceof MultiblockBuilderItem) {
            return mc.player.getOffhandItem();
        }
        return ItemStack.EMPTY;
    }

    private void openBuilderVault() {
        ResourceLocation bpId = this.selectedBlueprint != null
                ? this.selectedBlueprint.id()
                : ResourceLocation.fromNamespaceAndPath("ae2toolkit", "none");
        PacketDistributor.sendToServer(new BuilderActionPayload(
                BuilderActionPayload.Action.OPEN_VAULT,
                bpId,
                this.suggestedOrigin,
                Rotation.NONE,
                this.currentConfig
        ));
        DiagnosticTheme.playClickSound();
    }

    private void bookmarkMissingToJei() {
        if (this.selectedBlueprint == null) return;
        Minecraft mc = Minecraft.getInstance();
        List<ItemStack> missingStacks = new ArrayList<>();
        List<ItemStack> allStacks = new ArrayList<>();
        for (Map.Entry<Item, Integer> e : this.selectedBlueprint.materialCounts().entrySet()) {
            Item item = e.getKey();
            int req = e.getValue();
            ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(item);
            long owned = (this.latestStock != null) ? this.latestStock.stockByItem().getOrDefault(itemId, 0L) : 0L;
            ItemStack st = new ItemStack(item);
            allStacks.add(st);
            if (owned < req) {
                missingStacks.add(st);
            }
        }
        List<ItemStack> targets = !missingStacks.isEmpty() ? missingStacks : allStacks;
        boolean targetingMissing = !missingStacks.isEmpty();
        JeiBookmarkHelper.Result res = JeiBookmarkHelper.addBookmarks(targets);
        DiagnosticTheme.playClickSound();
        if (mc.player != null) {
            if (!res.available()) {
                mc.player.displayClientMessage(Component.translatable("ae2toolkit.builder.msg.jei_unavailable")
                        .withStyle(ChatFormatting.RED), true);
            } else {
                String key = targetingMissing
                        ? "ae2toolkit.builder.msg.jei_bookmarked_missing"
                        : "ae2toolkit.builder.msg.jei_bookmarked_all";
                mc.player.displayClientMessage(Component.translatable(key, res.addedCount(), res.alreadyPresentCount())
                        .withStyle(ChatFormatting.WHITE), true);
            }
        }
    }

    private void setPreviewMode(MultiblockBlueprint.PreviewMode mode) {
        this.previewMode = mode;
        this.previewBeCache.clear();
        this.previewMeshDirty = true;
        this.popupOpen = false;
        this.hoveredPreviewEntry = null;
        if (this.modeBeforeBtn != null) this.modeBeforeBtn.setHighlighted(mode == MultiblockBlueprint.PreviewMode.BEFORE_BUILD);
        if (this.modeAfterBtn != null) this.modeAfterBtn.setHighlighted(mode == MultiblockBlueprint.PreviewMode.AFTER_BUILD);
        if (this.modePoweredBtn != null) this.modePoweredBtn.setHighlighted(mode == MultiblockBlueprint.PreviewMode.POWERED);
        // 若该多方块当前已放出世界投影，实时同步投影形态（构筑前 / 构筑后成型 / 通电）
        MultiblockProjectionManager proj = MultiblockProjectionManager.getInstance();
        if (proj.isActive() && this.selectedBlueprint != null && proj.getActiveBlueprint() != null
                && this.selectedBlueprint.id().equals(proj.getActiveBlueprint().id())) {
            proj.setPreviewMode(mode);
        }
        DiagnosticTheme.playClickSound();
    }

    private Component getLayerLabel() {
        if (this.selectedBlueprint == null || this.selectedBlueprint.sizeY() <= 0) {
            return Component.translatable("ae2toolkit.builder.ui.layer_all");
        }
        int totalY = this.selectedBlueprint.sizeY();
        int cur = Math.max(0, Math.min(totalY - 1, this.layerFilter));
        return switch (this.layerMode) {
            case ALL -> Component.translatable("ae2toolkit.builder.ui.layer_all_count", totalY);
            case SINGLE -> Component.translatable("ae2toolkit.builder.ui.layer_single", cur + 1, totalY);
            case CUMULATIVE -> Component.translatable("ae2toolkit.builder.ui.layer_cumulative", cur + 1, totalY);
        };
    }

    private void refreshLayerControls() {
        if (this.layerAllBtn != null) this.layerAllBtn.setHighlighted(this.layerMode == BlueprintMeshCompiler.LayerMode.ALL);
        if (this.layerSingleBtn != null) this.layerSingleBtn.setHighlighted(this.layerMode == BlueprintMeshCompiler.LayerMode.SINGLE);
        if (this.layerCumBtn != null) this.layerCumBtn.setHighlighted(this.layerMode == BlueprintMeshCompiler.LayerMode.CUMULATIVE);
        if (this.layerBtn != null) this.layerBtn.setMessage(getLayerLabel());
    }

    private void syncLayerToProjection() {
        MultiblockProjectionManager proj = MultiblockProjectionManager.getInstance();
        if (proj.isActive()
                && this.selectedBlueprint != null
                && proj.getActiveBlueprint() != null
                && this.selectedBlueprint.id().equals(proj.getActiveBlueprint().id())) {
            proj.setLayerDisplay(this.layerMode, this.layerFilter);
        }
    }

    private void setLayerMode(BlueprintMeshCompiler.LayerMode mode) {
        if (this.selectedBlueprint == null || this.selectedBlueprint.sizeY() <= 0) {
            this.layerMode = BlueprintMeshCompiler.LayerMode.ALL;
            this.layerFilter = 0;
        } else {
            int maxIdx = this.selectedBlueprint.sizeY() - 1;
            if (this.layerMode == BlueprintMeshCompiler.LayerMode.ALL && mode != BlueprintMeshCompiler.LayerMode.ALL) {
                this.layerFilter = 0;
            } else {
                this.layerFilter = Math.max(0, Math.min(maxIdx, this.layerFilter));
            }
            this.layerMode = mode;
        }
        this.popupOpen = false;
        this.hoveredPreviewEntry = null;
        this.previewMeshDirty = true;
        refreshLayerControls();
        syncLayerToProjection();
        DiagnosticTheme.playClickSound();
    }

    private void stepLayer(int delta) {
        if (this.selectedBlueprint == null || this.selectedBlueprint.sizeY() <= 0) {
            return;
        }
        int maxIdx = this.selectedBlueprint.sizeY() - 1;
        if (this.layerMode == BlueprintMeshCompiler.LayerMode.ALL) {
            // 在「全部」模式下直接点击 [+] 从第 1 层开始逐层累加；点击 [-] 从顶层向下逐层递减
            this.layerMode = BlueprintMeshCompiler.LayerMode.CUMULATIVE;
            this.layerFilter = delta > 0 ? 0 : Math.max(0, maxIdx - 1);
        } else {
            int next = this.layerFilter + delta;
            if (next < 0) next = 0;
            if (next > maxIdx) next = maxIdx;
            this.layerFilter = next;
        }
        this.popupOpen = false;
        this.hoveredPreviewEntry = null;
        this.previewMeshDirty = true;
        refreshLayerControls();
        syncLayerToProjection();
        DiagnosticTheme.playClickSound();
    }

    private void rebuildFilteredList() {
        String q = this.searchQuery == null ? "" : this.searchQuery.trim().toLowerCase(Locale.ROOT);
        List<MultiblockBlueprint> result = new ArrayList<>();
        for (MultiblockBlueprint bp : this.allBlueprints) {
            if (!this.selectedModId.isEmpty() && !this.selectedModId.equals(bp.modId())) {
                continue;
            }
            if (!q.isEmpty()) {
                boolean match = bp.displayName().toLowerCase(Locale.ROOT).contains(q)
                        || bp.modName().toLowerCase(Locale.ROOT).contains(q)
                        || bp.modId().toLowerCase(Locale.ROOT).contains(q)
                        || bp.id().toString().toLowerCase(Locale.ROOT).contains(q);
                if (!match) continue;
            }
            result.add(bp);
        }
        this.filteredBlueprints = result;
    }

    private void selectBlueprint(MultiblockBlueprint bp) {
        Minecraft mc = Minecraft.getInstance();
        Map<String, Integer> cfg = this.savedConfigs.get(bp.id());
        if (cfg == null) {
            cfg = new LinkedHashMap<>(bp.isConfigurable()
                    ? BlueprintConfig.normalize(bp.configSchema(), bp.configValues())
                    : Map.of());
            this.savedConfigs.put(bp.id(), cfg);
        }
        this.currentConfig = cfg;
        Map<ResourceLocation, ResourceLocation> ov = this.savedOverrides.computeIfAbsent(bp.id(), k -> new LinkedHashMap<>());
        this.currentOverrides = ov;
        Map<BlockPos, ResourceLocation> pov = this.savedPosOverrides.computeIfAbsent(bp.id(), k -> new LinkedHashMap<>());
        this.currentPosOverrides = pov;

        MultiblockBlueprint resolved = MultiblockCatalog.resolve(
                bp.id(), this.currentConfig, this.currentOverrides, this.currentPosOverrides, mc.level, mc.getResourceManager()
        );
        this.selectedBlueprint = resolved != null ? resolved : bp;
        if (!this.selectedBlueprint.isConfigurable()) {
            this.configDrawerOpen = false;
        }
        this.configScroll = 0.0;
        this.previewBeCache.clear();
        this.previewMeshDirty = true;
        this.popupOpen = false;
        this.hoveredPreviewEntry = null;
        this.layerMode = BlueprintMeshCompiler.LayerMode.ALL;
        this.layerFilter = 0;
        this.matScroll = 0.0;
        this.previewZoom = 1.0F;
        this.previewPanX = 0.0F;
        this.previewPanY = 0.0F;
        refreshLayerControls();
        if (this.configBtn != null) {
            this.configBtn.visible = this.selectedBlueprint.isConfigurable();
            this.configBtn.setHighlighted(this.configDrawerOpen);
        }
        requestSelectedStock();
    }

    private void adjustConfigParam(BlueprintConfig.ParamDef def, int delta) {
        if (this.selectedBlueprint == null) return;
        int cur = this.currentConfig.getOrDefault(def.key(), def.defaultValue());
        int next = def.stepValue(cur, delta);
        if (next == cur) return;
        this.currentConfig.put(def.key(), next);
        this.savedConfigs.put(this.selectedBlueprint.id(), new LinkedHashMap<>(this.currentConfig));
        rebuildSelectedBlueprintAndSync();
        DiagnosticTheme.playClickSound();
    }

    /**
     * 在「构筑前」模式中由 3D 预览右键弹窗应用合法方块替换（支持「同类全部」或「仅此单格」）。
     */
    private void applyBlockReplacementFromPopup(
            net.minecraft.world.level.block.Block currentBlock,
            @Nullable BlockPos targetPos,
            net.minecraft.world.level.block.Block replacementBlock,
            boolean singlePosOnly
    ) {
        if (this.selectedBlueprint == null || this.previewMode != MultiblockBlueprint.PreviewMode.BEFORE_BUILD) {
            return;
        }
        ResourceLocation curId = BuiltInRegistries.BLOCK.getKey(currentBlock);
        ResourceLocation nextId = BuiltInRegistries.BLOCK.getKey(replacementBlock);
        if (singlePosOnly && targetPos != null) {
            this.currentPosOverrides.put(targetPos.immutable(), nextId);
            this.savedPosOverrides.put(this.selectedBlueprint.id(), new LinkedHashMap<>(this.currentPosOverrides));
        } else {
            ResourceLocation origKey = curId;
            for (Map.Entry<ResourceLocation, ResourceLocation> e : this.currentOverrides.entrySet()) {
                if (curId.equals(e.getValue())) {
                    origKey = e.getKey();
                    break;
                }
            }
            if (origKey.equals(nextId)) {
                this.currentOverrides.remove(origKey);
            } else {
                this.currentOverrides.put(origKey, nextId);
            }
            this.savedOverrides.put(this.selectedBlueprint.id(), new LinkedHashMap<>(this.currentOverrides));
        }
        this.popupOpen = false;
        rebuildSelectedBlueprintAndSync();
        DiagnosticTheme.playClickSound();
    }

    private void resetCurrentBlockOverrides() {
        if (this.selectedBlueprint == null) return;
        this.currentOverrides.clear();
        this.currentPosOverrides.clear();
        this.savedOverrides.put(this.selectedBlueprint.id(), new LinkedHashMap<>());
        this.savedPosOverrides.put(this.selectedBlueprint.id(), new LinkedHashMap<>());
        this.popupOpen = false;
        rebuildSelectedBlueprintAndSync();
        DiagnosticTheme.playClickSound();
    }

    private void rebuildSelectedBlueprintAndSync() {
        if (this.selectedBlueprint == null) return;
        Minecraft mc = Minecraft.getInstance();
        MultiblockBlueprint rebuilt = MultiblockCatalog.resolve(
                this.selectedBlueprint.id(), this.currentConfig, this.currentOverrides, this.currentPosOverrides,
                mc.level, mc.getResourceManager()
        );
        if (rebuilt != null) {
            this.selectedBlueprint = rebuilt;
            this.previewBeCache.clear();
            this.previewMeshDirty = true;
            if (this.layerFilter >= rebuilt.sizeY()) {
                this.layerFilter = Math.max(0, rebuilt.sizeY() - 1);
            }
            refreshLayerControls();
            MultiblockProjectionManager proj = MultiblockProjectionManager.getInstance();
            if (proj.isActive() && proj.getActiveBlueprint() != null
                    && proj.getActiveBlueprint().id().equals(rebuilt.id())
                    && mc.level != null && proj.getActiveOrigin() != null) {
                proj.project(rebuilt, mc.level.dimension().location(), proj.getActiveOrigin(), proj.getActiveRotation(),
                        this.layerMode, this.layerFilter, this.previewMode);
            }
            requestSelectedStock();
        }
    }

    private void requestSelectedStock() {
        if (this.selectedBlueprint == null) return;
        PacketDistributor.sendToServer(new BuilderActionPayload(
                BuilderActionPayload.Action.SELECT_BLUEPRINT,
                this.selectedBlueprint.id(),
                this.suggestedOrigin,
                Rotation.NONE,
                this.currentConfig,
                this.currentOverrides,
                this.currentPosOverrides
        ));
    }

    private void triggerProjectInWorld() {
        if (this.selectedBlueprint == null) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        Rotation rot = MultiblockProjectionManager.getInstance().isActive()
                ? MultiblockProjectionManager.getInstance().getActiveRotation()
                : Rotation.NONE;
        MultiblockProjectionManager.getInstance().project(
                this.selectedBlueprint,
                mc.level.dimension().location(),
                this.suggestedOrigin,
                rot,
                this.layerMode,
                this.layerFilter,
                this.previewMode
        );
        DiagnosticTheme.playClickSound();
        if (mc.player != null) {
            mc.player.displayClientMessage(Component.translatable(
                    "ae2toolkit.builder.msg.projected",
                    this.selectedBlueprint.displayName(),
                    this.suggestedOrigin.toShortString()
            ).withStyle(ChatFormatting.WHITE), true);
        }
        onClose();
    }

    private void triggerBuildFromAe() {
        if (this.selectedBlueprint == null) return;
        MultiblockProjectionManager proj = MultiblockProjectionManager.getInstance();
        boolean matchingProj = proj.isActive()
                && proj.getActiveOrigin() != null
                && proj.getActiveBlueprint() != null
                && this.selectedBlueprint.id().equals(proj.getActiveBlueprint().id());
        BlockPos targetOrigin = matchingProj ? proj.getActiveOrigin() : this.suggestedOrigin;
        Rotation rot = matchingProj ? proj.getActiveRotation() : Rotation.NONE;
        PacketDistributor.sendToServer(new BuilderActionPayload(
                BuilderActionPayload.Action.BUILD_STRUCTURE,
                this.selectedBlueprint.id(),
                targetOrigin,
                rot,
                this.currentConfig,
                this.currentOverrides,
                this.currentPosOverrides
        ));
        DiagnosticTheme.playClickSound();
        onClose();
    }

    private void triggerDismantleCurrent() {
        if (this.selectedBlueprint == null) return;
        MultiblockProjectionManager proj = MultiblockProjectionManager.getInstance();
        boolean matchingProj = proj.isActive()
                && proj.getActiveOrigin() != null
                && proj.getActiveBlueprint() != null
                && this.selectedBlueprint.id().equals(proj.getActiveBlueprint().id());
        BlockPos targetOrigin = matchingProj ? proj.getActiveOrigin() : this.suggestedOrigin;
        Rotation rot = matchingProj ? proj.getActiveRotation() : Rotation.NONE;
        boolean toAe = MultiblockDismantleService.isRecycleToAe(findClientHeldBuilder());
        PacketDistributor.sendToServer(new DismantleActionPayload(
                DismantleActionPayload.Action.SCAN_PROJECTION,
                this.selectedBlueprint.id(),
                targetOrigin,
                rot,
                toAe,
                this.currentConfig,
                this.currentOverrides,
                List.of()
        ));
        DiagnosticTheme.playClickSound();
    }

    @Override
    public void tick() {
        super.tick();
        if (this.autoSpin && !this.draggingPreview) {
            this.previewYaw = (this.previewYaw + 1.1F) % 360.0F;
        }
        boolean hasProj = MultiblockProjectionManager.getInstance().isActive();
        if (this.rotateBtn != null) this.rotateBtn.active = hasProj;
        if (this.clearProjBtn != null) this.clearProjBtn.active = hasProj;
        if (this.projectBtn != null) this.projectBtn.active = this.selectedBlueprint != null;
        if (this.bookmarkJeiBtn != null) this.bookmarkJeiBtn.active = this.selectedBlueprint != null;
        if (this.configBtn != null) {
            this.configBtn.visible = this.selectedBlueprint != null && this.selectedBlueprint.isConfigurable();
            this.configBtn.setHighlighted(this.configDrawerOpen);
        }
        boolean needsMissingTool = false;
        boolean lunyiDisplayOnly = false;
        if (this.selectedBlueprint != null) {
            RequiredBuilderRegistry.CheckResult chk = RequiredBuilderRegistry.check(
                    this.selectedBlueprint, findClientHeldBuilder(), Minecraft.getInstance().player
            );
            needsMissingTool = chk.requirement() != null && !chk.satisfied();
            lunyiDisplayOnly = chk.requirement() != null && chk.requirement().vaultOnly() && !chk.satisfied();
        }
        if (this.buildBtn != null) {
            this.buildBtn.active = this.selectedBlueprint != null && !lunyiDisplayOnly;
            this.buildBtn.setMessage(Component.translatable(lunyiDisplayOnly
                    ? "ae2toolkit.builder.ui.display_only_btn"
                    : "ae2toolkit.builder.ui.build_ae"));
        }
        if (this.vaultBtn != null) {
            this.vaultBtn.setMessage(getVaultButtonLabel());
            this.vaultBtn.setHighlighted(needsMissingTool);
        }
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        this.renderTransparentBackground(g);
        DiagnosticTheme.drawPixelWindow(g, this.panelX, this.panelY, this.panelW, this.panelH);
        g.fill(this.panelX + 2, this.panelY + 2, this.panelX + this.panelW - 2, this.panelY + 25, DiagnosticTheme.BG_HEADER);
        g.fill(this.panelX + 2, this.panelY + 25, this.panelX + this.panelW - 2, this.panelY + 26, DiagnosticTheme.BORDER_INNER);

        // 左栏：模组分类框
        DiagnosticTheme.drawPanel(g, this.modX - 1, this.modY - 1, this.modW + 2, this.modH + 2,
                DiagnosticTheme.BG_PANEL, DiagnosticTheme.BORDER_INNER);
        // 中栏：多方块列表框
        DiagnosticTheme.drawPanel(g, this.midX - 1, this.listY - 1, this.midW + 2, this.listH + 2,
                DiagnosticTheme.BG_PANEL, DiagnosticTheme.BORDER_INNER);
        // 右上：3D 预览框
        DiagnosticTheme.drawPanel(g, this.rightX, this.previewY, this.rightW, this.previewH,
                DiagnosticTheme.PREVIEW_BG, DiagnosticTheme.BORDER_OUTER);
        // 右下：材料与 AE 框 + 材料栏头部底条（必须在 renderBackground 中绘制，避免遮盖「仅缺失」「★ JEI」按钮！）
        DiagnosticTheme.drawPanel(g, this.rightX, this.matPanelY, this.rightW, this.matPanelH - 40,
                DiagnosticTheme.BG_PANEL, DiagnosticTheme.BORDER_INNER);
        g.fill(this.rightX + 1, this.matPanelY + 1, this.rightX + this.rightW - 1, this.matPanelY + 15, DiagnosticTheme.BG_HEADER);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);

        String title = Component.translatable("ae2toolkit.builder.ui.header", this.allBlueprints.size()).getString();
        g.drawString(this.font, DiagnosticTheme.truncateToWidth(this.font, title, Math.max(80, this.panelW - 236)),
                this.panelX + 8, this.panelY + 9, DiagnosticTheme.TEXT_PRIMARY, false);

        renderModCategories(g, mouseX, mouseY);
        renderBlueprintList(g, mouseX, mouseY);
        renderPreviewPanel(g, mouseX, mouseY, partialTick);
        renderMaterialsPanel(g, mouseX, mouseY);
        renderProjectionOpacitySlider(g, mouseX, mouseY);
        if (this.popupOpen) {
            renderBlockReplacePopup(g, mouseX, mouseY);
        } else if (this.hoveredPreviewEntry != null && Ae2ToolkitClientConfig.isPreviewHoverTooltip()) {
            renderPreviewHoverTooltip(g, mouseX, mouseY);
        }
    }

    private void renderModCategories(GuiGraphics g, int mouseX, int mouseY) {
        // 顶部小标题条
        g.fill(this.modX, this.modY, this.modX + this.modW, this.modY + 14, DiagnosticTheme.BG_HEADER);
        g.drawString(this.font, Component.translatable("ae2toolkit.builder.ui.mod_category_title"),
                this.modX + 4, this.modY + 3, DiagnosticTheme.TEXT_HEADER, false);

        int catTop = this.modY + 15;
        int catH = Math.max(20, this.modH - 15);
        double maxScroll = Math.max(0.0, this.modCategories.size() * MOD_ROW_H - catH);
        this.modScroll = Math.max(0.0, Math.min(maxScroll, this.modScroll));

        g.enableScissor(this.modX, catTop, this.modX + this.modW, catTop + catH);
        try {
            int first = Math.max(0, (int) Math.floor(this.modScroll / MOD_ROW_H));
            int last = Math.min(this.modCategories.size() - 1, (int) Math.ceil((this.modScroll + catH) / MOD_ROW_H));
            for (int i = first; i <= last; i++) {
                ModCategory cat = this.modCategories.get(i);
                int ry = catTop + i * MOD_ROW_H - (int) Math.round(this.modScroll);
                if (ry + MOD_ROW_H <= catTop || ry >= catTop + catH) continue;

                boolean selected = cat.modId().equals(this.selectedModId);
                boolean hovered = mouseX >= this.modX && mouseX < this.modX + this.modW
                        && mouseY >= Math.max(catTop, ry) && mouseY < Math.min(catTop + catH, ry + MOD_ROW_H);

                int bg = selected ? DiagnosticTheme.BTN_BG_INVERTED : (hovered ? DiagnosticTheme.ROW_HOVER
                        : (i % 2 == 0 ? DiagnosticTheme.ROW_EVEN : DiagnosticTheme.ROW_ODD));
                g.fill(this.modX, ry, this.modX + this.modW, ry + MOD_ROW_H - 1, bg);
                g.fill(this.modX, ry + MOD_ROW_H - 1, this.modX + this.modW, ry + MOD_ROW_H, DiagnosticTheme.BORDER_INNER);

                int fg = selected ? DiagnosticTheme.TEXT_INVERTED : DiagnosticTheme.TEXT_PRIMARY;
                int cntFg = selected ? DiagnosticTheme.TEXT_INVERTED : DiagnosticTheme.TEXT_MUTED;
                String cntStr = String.valueOf(cat.count());
                int cntW = this.font.width(cntStr);
                DiagnosticTheme.drawRightAligned(g, this.font, cntStr, this.modX + this.modW - 4, ry + 5, cntFg);

                String clipped = DiagnosticTheme.truncateToWidth(this.font, cat.displayName(), Math.max(16, this.modW - cntW - 10));
                g.drawString(this.font, clipped, this.modX + 4, ry + 5, fg, false);
            }
        } finally {
            g.disableScissor();
        }
    }

    private void renderBlueprintList(GuiGraphics g, int mouseX, int mouseY) {
        if (this.filteredBlueprints.isEmpty()) {
            Component empty = Component.translatable("ae2toolkit.builder.ui.empty");
            int w = this.font.width(empty);
            g.drawString(this.font, empty, this.midX + (this.midW - w) / 2,
                    this.listY + (this.listH - this.font.lineHeight) / 2, DiagnosticTheme.TEXT_MUTED, false);
            return;
        }

        double maxScroll = Math.max(0.0, this.filteredBlueprints.size() * LIST_ROW_H - this.listH);
        this.listScroll = Math.max(0.0, Math.min(maxScroll, this.listScroll));

        g.enableScissor(this.midX, this.listY, this.midX + this.midW, this.listY + this.listH);
        try {
            int first = Math.max(0, (int) Math.floor(this.listScroll / LIST_ROW_H));
            int last = Math.min(this.filteredBlueprints.size() - 1, (int) Math.ceil((this.listScroll + this.listH) / LIST_ROW_H));
            for (int i = first; i <= last; i++) {
                MultiblockBlueprint bp = this.filteredBlueprints.get(i);
                int ry = this.listY + i * LIST_ROW_H - (int) Math.round(this.listScroll);
                if (ry + LIST_ROW_H <= this.listY || ry >= this.listY + this.listH) continue;

                boolean selected = this.selectedBlueprint != null && bp.id().equals(this.selectedBlueprint.id());
                boolean hovered = mouseX >= this.midX && mouseX < this.midX + this.midW
                        && mouseY >= Math.max(this.listY, ry) && mouseY < Math.min(this.listY + this.listH, ry + LIST_ROW_H);

                int bg = selected ? DiagnosticTheme.ROW_SELECTED : (hovered ? DiagnosticTheme.ROW_HOVER
                        : (i % 2 == 0 ? DiagnosticTheme.ROW_EVEN : DiagnosticTheme.ROW_ODD));
                g.fill(this.midX, ry, this.midX + this.midW, ry + LIST_ROW_H - 1, bg);
                g.fill(this.midX, ry + LIST_ROW_H - 1, this.midX + this.midW, ry + LIST_ROW_H, DiagnosticTheme.BORDER_INNER);
                if (selected) {
                    g.fill(this.midX, ry, this.midX + 2, ry + LIST_ROW_H - 1, DiagnosticTheme.CORNER_ACCENT);
                }

                if (!bp.icon().isEmpty()) {
                    g.renderItem(bp.icon(), this.midX + 4, ry + 5);
                }
                int tx = this.midX + 23;
                int avail = this.midW - 26;
                String name = DiagnosticTheme.truncateToWidth(this.font, bp.displayName(), avail);
                g.drawString(this.font, name, tx, ry + 4,
                        selected ? DiagnosticTheme.TEXT_EMPHASIS : DiagnosticTheme.TEXT_PRIMARY, false);
                String meta = this.selectedModId.isEmpty()
                        ? ("[" + bp.modName() + "] " + (bp.isConfigurable() ? "⚙可自定义" : bp.dimensionsText()))
                        : ((bp.isConfigurable() ? "⚙可自定义 · " : "") + bp.dimensionsText() + " · " + bp.totalBlocks() + "块");
                g.drawString(this.font, DiagnosticTheme.truncateToWidth(this.font, meta, avail),
                        tx, ry + 15, DiagnosticTheme.TEXT_MUTED, false);
            }
        } finally {
            g.disableScissor();
        }
    }

    private void renderPreviewPanel(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        if (this.selectedBlueprint == null) {
            return;
        }
        MultiblockBlueprint bp = this.selectedBlueprint;

        // 顶部标题条：多方块名称 + 所属模组徽章（为右侧「⚙ 配置」按钮预留空间）
        int tx = this.rightX + 5;
        int cfgReserve = bp.isConfigurable() ? 60 : 6;
        String modBadge = "[" + bp.modName() + "]";
        int modW = this.font.width(modBadge) + 6;
        String clippedName = DiagnosticTheme.truncateToWidth(this.font, bp.displayName(), Math.max(36, this.rightW - modW - cfgReserve - 12));
        g.drawString(this.font, clippedName, tx, this.previewY + 5, DiagnosticTheme.TEXT_EMPHASIS, false);
        DiagnosticTheme.drawBadge(g, this.font, modBadge, tx + this.font.width(clippedName) + 4, this.previewY + 4,
                DiagnosticTheme.BG_HEADER, DiagnosticTheme.TEXT_SECONDARY);

        // 底部说明条（含自定义参数摘要）
        String modeHint = switch (this.previewMode) {
            case BEFORE_BUILD -> Component.translatable("ae2toolkit.builder.ui.mode_before").getString();
            case AFTER_BUILD -> Component.translatable("ae2toolkit.builder.ui.mode_after").getString();
            case POWERED -> "⚡" + Component.translatable("ae2toolkit.builder.ui.mode_powered").getString();
        };
        String cfgSummary = bp.isConfigurable() ? (" · " + bp.configSummary()) : "";
        String foot = bp.dimensionsText() + " · " + bp.totalBlocks() + "块 · " + modeHint + cfgSummary;
        g.drawString(this.font, DiagnosticTheme.truncateToWidth(this.font, foot, this.rightW - 10),
                this.rightX + 5, this.previewY + this.previewH - 11,
                this.previewMode == MultiblockBlueprint.PreviewMode.POWERED ? DiagnosticTheme.TEXT_EMPHASIS : DiagnosticTheme.TEXT_MUTED,
                false);

        int fullVx = this.rightX + 2;
        int fullVy = this.previewY + 50;
        int fullVw = this.rightW - 4;
        int fullVh = Math.max(24, this.previewH - 63);

        // 核心布局修复：展开自定义参数时，将展示区拆分为「左：参数配置 | 右：3D 模型」，彻底杜绝 3D 模型遮挡配置界面！
        boolean showSplitConfig = this.configDrawerOpen && bp.isConfigurable() && fullVw >= 160;
        int cfgW = showSplitConfig ? Math.min(fullVw - 76, Math.max(114, (int) (fullVw * 0.47F))) : 0;
        if (showSplitConfig) {
            renderConfigSplitPanel(g, bp, fullVx, fullVy, cfgW, fullVh, mouseX, mouseY);
        }

        int vx = showSplitConfig ? (fullVx + cfgW + 2) : fullVx;
        int vy = fullVy;
        int vw = showSplitConfig ? (fullVw - cfgW - 2) : fullVw;
        int vh = fullVh;
        this.lastPreviewVx = vx;
        this.lastPreviewVy = vy;
        this.lastPreviewVw = vw;
        this.lastPreviewVh = vh;

        boolean renderedNative = false;
        // 1. 构筑后/通电模式下的专属原生 3D 渲染器（仅全部层展示时启用，分层时用精确方块切层展示）
        if (this.previewMode != MultiblockBlueprint.PreviewMode.BEFORE_BUILD && this.layerMode == BlueprintMeshCompiler.LayerMode.ALL) {
            if (tryRenderNativeLunyiPreview(g, bp, vx, vy, vw, vh, partialTick)) {
                renderedNative = true;
            } else if (tryRenderNativeIeFormedPreview(g, bp, vx, vy, vw, vh)) {
                renderedNative = true;
            }
        }

        // 所有预览模式下均实时拾取鼠标指向的 3D 方块（用于悬浮浮窗展示方块图标与名称，构筑前还支持右键替换）
        if (!renderedNative && !this.popupOpen && !this.draggingPreview && !this.panningPreview
                && mouseX >= vx && mouseX < vx + vw && mouseY >= vy && mouseY < vy + vh) {
            this.hoveredPreviewEntry = pickPreviewVoxel(bp, mouseX, mouseY, vx, vy, vw, vh);
        } else if (!this.popupOpen) {
            this.hoveredPreviewEntry = null;
        }

        // 通电模式下绘制脉动像素能量外边框，直觉反馈通电/输入能量状态
        if (this.previewMode == MultiblockBlueprint.PreviewMode.POWERED) {
            DiagnosticTheme.drawBorder(g, vx, vy, vw, vh, DiagnosticTheme.CORNER_ACCENT);
        }

        if (!renderedNative) {
            // 柔和工作室底色，让深色金属外壳（如 ECO 合成系统、引力科技、闪电科技、奥瑞科技）轮廓鲜明易辨
            int studioBg = DiagnosticTheme.getCurrentTheme().isLightMode() ? DiagnosticTheme.PREVIEW_BG : 0xFF1A1E26;
            g.fill(vx + 1, vy + 1, vx + vw - 1, vy + vh - 1, studioBg);

            // 2. GPU VBO 加速 3D 方块预览（实心锐利 + 正确 GL_CCW 正面绕序，彻底杜绝背面翻面透视！）
            if (this.previewMeshDirty || this.previewMesh == null) {
                if (this.previewMesh != null) {
                    this.previewMesh.close();
                    this.previewMesh = null;
                }
                List<MultiblockBlueprint.BlockEntry> drawList =
                        (this.layerMode != BlueprintMeshCompiler.LayerMode.ALL) ? bp.blocks() : bp.surfaceBlocks();
                this.previewMesh = BlueprintMeshCompiler.compile(
                        bp, bp.blocks(), drawList, this.layerMode, this.layerFilter, this.previewMode, null, null, Rotation.NONE
                );
                this.previewMeshDirty = false;
            }

            g.flush();
            g.enableScissor(vx + 1, vy + 1, vx + vw - 1, vy + vh - 1);
            // 仅在 3D 视口裁剪框内清除深度缓冲，避免 Z=0 背景板在 8x 放大时切掉模型背面
            RenderSystem.depthMask(true);
            RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
            RenderSystem.enableDepthTest();
            FogRenderer.setupNoFog();
            // 数学验证：GUI 正交矩阵 setOrtho(0,W,H,0) 本身带 -Y 翻转，再经 scale(s,-s,s) 二次翻转后行列式为 +1，
            // 与世界空间完全一致，必须保持标准 GL_CCW 绕序（切 GL_CW 会把所有多方块内外翻面导致透视穿帮！）
            GL11.glFrontFace(GL11.GL_CCW);
            try {
                PoseStack pose = g.pose();
                pose.pushPose();
                applyPreviewTransform(pose, bp, vx, vy, vw, vh);

                Lighting.setupFor3DItems();
                Minecraft mc = Minecraft.getInstance();
                MultiBufferSource.BufferSource buffer = g.bufferSource();

                // 2a. 绘制已编译的双通道 GPU VBO 网格（实心不透视 + 玻璃按深度渲染）
                if (this.previewMesh != null && this.previewMesh.hasGeometry()) {
                    Matrix4f mv = new Matrix4f(RenderSystem.getModelViewMatrix());
                    mv.mul(pose.last().pose());
                    this.previewMesh.draw(mv, RenderSystem.getProjectionMatrix(), 1.0F, false);
                }

                // 2b. 绘制动态方块实体（如奥瑞科技 GeckoLib 控制器：构筑后 machine_assembled=true 完整展开成型模型，通电激活 WORKING 动画！）
                if (this.previewMesh != null && !this.previewMesh.animatedEntries().isEmpty()) {
                    for (MultiblockBlueprint.BlockEntry entry : this.previewMesh.animatedEntries()) {
                        BlockState state = entry.state();
                        pose.pushPose();
                        pose.translate(entry.relPos().getX(), entry.relPos().getY(), entry.relPos().getZ());
                        try {
                            boolean renderedBe = false;
                            if (mc.level != null && state.getBlock() instanceof net.minecraft.world.level.block.EntityBlock eb) {
                                try {
                                    String cacheKey = bp.id() + "|" + this.previewMode.ordinal() + "|" + entry.relPos().asLong();
                                    BlockEntity dummy = this.previewBeCache.computeIfAbsent(cacheKey, k -> {
                                        BlockEntity created = eb.newBlockEntity(BlockPos.ZERO, state);
                                        if (created != null) {
                                            created.setLevel(mc.level);
                                            if (this.previewMode != MultiblockBlueprint.PreviewMode.POWERED) {
                                                tryKeepOritechWorking(created, -100L);
                                            }
                                            BlueprintMeshCompiler.configureDraconicPreviewBe(
                                                    created, bp, entry.relPos(), Rotation.NONE, this.previewMode
                                            );
                                        }
                                        return created;
                                    });
                                    if (dummy != null) {
                                        if (this.previewMode == MultiblockBlueprint.PreviewMode.POWERED) {
                                            tryKeepOritechWorking(dummy, mc.level.getGameTime());
                                        }
                                        var ber = mc.getBlockEntityRenderDispatcher().getRenderer(dummy);
                                        if (ber != null) {
                                            PoseStack isolated = copyPoseStack(pose.last());
                                            ber.render(dummy, partialTick, isolated, buffer, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
                                            renderedBe = true;
                                        }
                                    }
                                } catch (Throwable ignored) {
                                    // fallback to item renderer
                                }
                            }
                            if (!renderedBe) {
                                ItemStack stack = new ItemStack(state.getBlock());
                                if (!stack.isEmpty()) {
                                    pose.translate(0.5F, 0.5F, 0.5F);
                                    PoseStack isolated = copyPoseStack(pose.last());
                                    mc.getItemRenderer().renderStatic(
                                            stack, ItemDisplayContext.NONE,
                                            LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY,
                                            isolated, buffer, mc.level, 0
                                    );
                                }
                            }
                        } catch (Throwable ignored) {
                            // skip broken special model
                        }
                        pose.popPose();
                    }
                    buffer.endBatch();
                }

                // 2c. 悬停高亮线框（所有模式下均精准框选当前鼠标指向的 3D 方块）
                if (this.hoveredPreviewEntry != null) {
                    BlockPos hp = this.hoveredPreviewEntry.relPos();
                    VertexConsumer lineVc = buffer.getBuffer(HighlightRenderTypes.getLineVisible());
                    drawPreviewHoverWireBox(lineVc, pose.last(),
                            hp.getX() - 0.02F, hp.getY() - 0.02F, hp.getZ() - 0.02F,
                            hp.getX() + 1.02F, hp.getY() + 1.02F, hp.getZ() + 1.02F);
                    buffer.endBatch(HighlightRenderTypes.getLineVisible());
                }

                pose.popPose();
            } finally {
                // 先在 GL_CW 状态下刷完所有 3D 批次，再恢复 GL_CCW 并清除裁剪区内深度，确保前置徽章与右键弹窗绝不被 3D 深度裁切！
                g.flush();
                GL11.glFrontFace(GL11.GL_CCW);
                RenderSystem.depthMask(true);
                RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
                g.disableScissor();
            }
        }

        // 特定搭建器托管状态 & 神秘学粉笔/挎包状态徽章（绘制在 Z=+600 之上，杜绝被 3D 深度缓冲遮挡）
        g.pose().pushPose();
        g.pose().translate(0.0F, 0.0F, 600.0F);
        RequiredBuilderRegistry.CheckResult reqChk = RequiredBuilderRegistry.check(
                bp, findClientHeldBuilder(), Minecraft.getInstance().player
        );
        int badgeTopY = vy + 3;
        if (reqChk.requirement() != null && !reqChk.statusMessage().isEmpty()) {
            int bg = reqChk.satisfied() ? 0xDD181818 : 0xF2FFFFFF;
            int fg = reqChk.satisfied() ? 0xFFE0E0E0 : 0xFF000000;
            DiagnosticTheme.drawBadge(g, this.font,
                    DiagnosticTheme.truncateToWidth(this.font, reqChk.statusMessage(), vw - 8),
                    vx + 3, badgeTopY, bg, fg);
            badgeTopY += 14;
        }
        RequiredBuilderRegistry.OccultismChalkCheck chalkChk = RequiredBuilderRegistry.checkOccultismChalks(
                bp, findClientHeldBuilder(), Minecraft.getInstance().player
        );
        if (chalkChk.hasChalkGlyphs()) {
            String txt = chalkChk.satisfied()
                    ? ("✓ 粉笔就绪: " + chalkChk.matchedSourceName())
                    : ("⚠ 需粉笔/挎包/彩虹粉笔: " + String.join("、", chalkChk.missingChalkNames()));
            int bg = chalkChk.satisfied() ? 0xDD181818 : 0xF2FFFFFF;
            int fg = chalkChk.satisfied() ? 0xFFE0E0E0 : 0xFF000000;
            DiagnosticTheme.drawBadge(g, this.font,
                    DiagnosticTheme.truncateToWidth(this.font, txt, vw - 8),
                    vx + 3, badgeTopY, bg, fg);
        }
        drawPoweredOverlayTagIfNeeded(g, vx, vy, vw);
        // 底部左侧交互提示条
        if (this.hoveredPreviewEntry == null) {
            String hint = Component.translatable(
                    this.previewMode == MultiblockBlueprint.PreviewMode.BEFORE_BUILD
                            ? "ae2toolkit.builder.ui.preview_hint_before"
                            : "ae2toolkit.builder.ui.preview_hint_formed"
            ).getString();
            g.drawString(this.font, DiagnosticTheme.truncateToWidth(this.font, hint, vw - 8),
                    vx + 4, vy + vh - 10, DiagnosticTheme.TEXT_MUTED, false);
        }
        g.pose().popPose();
    }

    private void applyPreviewTransform(PoseStack pose, MultiblockBlueprint bp, int vx, int vy, int vw, int vh) {
        pose.translate(vx + vw / 2.0F + this.previewPanX, vy + vh / 2.0F + this.previewPanY, 900.0F);
        float maxDim = Math.max(1.0F, Math.max(bp.sizeX(), Math.max(bp.sizeY(), bp.sizeZ())));
        float baseScale = (Math.min(vw, vh) * 0.64F) / maxDim * this.previewZoom;
        pose.scale(baseScale, -baseScale, baseScale);
        pose.mulPose(Axis.XP.rotationDegrees(this.previewPitch));
        pose.mulPose(Axis.YP.rotationDegrees(this.previewYaw));
        pose.translate(-bp.sizeX() / 2.0F, -bp.sizeY() / 2.0F, -bp.sizeZ() / 2.0F);
    }

    private Matrix4f buildPreviewMatrix(MultiblockBlueprint bp, int vx, int vy, int vw, int vh) {
        PoseStack ps = new PoseStack();
        applyPreviewTransform(ps, bp, vx, vy, vw, vh);
        return new Matrix4f(ps.last().pose());
    }

    /**
     * 精确逆矩阵射线-体素拾取：将鼠标屏幕坐标 (mouseX, mouseY) 投射回蓝图三维空间，命中距离镜头最近的可见方块！
     */
    @Nullable
    private MultiblockBlueprint.BlockEntry pickPreviewVoxel(
            MultiblockBlueprint bp, double mouseX, double mouseY, int vx, int vy, int vw, int vh
    ) {
        List<MultiblockBlueprint.BlockEntry> list =
                (this.layerMode != BlueprintMeshCompiler.LayerMode.ALL) ? bp.blocks() : bp.surfaceBlocks();
        if (list.isEmpty() || list.size() > 25_000) {
            return null;
        }
        Matrix4f inv = new Matrix4f(buildPreviewMatrix(bp, vx, vy, vw, vh));
        if (Math.abs(inv.determinant()) < 1e-8F) {
            return null;
        }
        inv.invert();

        // GUI 正交空间中较大 Z 更靠近观察者，从 z=+5000 向 z=-5000 发射正交射线（兼容 8x 极致放大）
        Vector4f p0 = new Vector4f((float) mouseX, (float) mouseY, 5000.0F, 1.0F).mul(inv);
        Vector4f p1 = new Vector4f((float) mouseX, (float) mouseY, -5000.0F, 1.0F).mul(inv);
        float ox = p0.x, oy = p0.y, oz = p0.z;
        float dx = p1.x - ox, dy = p1.y - oy, dz = p1.z - oz;
        float invDx = Math.abs(dx) > 1e-6F ? 1.0F / dx : 1e9F;
        float invDy = Math.abs(dy) > 1e-6F ? 1.0F / dy : 1e9F;
        float invDz = Math.abs(dz) > 1e-6F ? 1.0F / dz : 1e9F;

        boolean formedProj = this.previewMode != MultiblockBlueprint.PreviewMode.BEFORE_BUILD;
        boolean isOritechFormed = formedProj && "oritech".equals(bp.specialKind());
        MultiblockBlueprint.BlockEntry best = null;
        float bestT = Float.MAX_VALUE;
        for (MultiblockBlueprint.BlockEntry entry : list) {
            if (!this.layerMode.matches(entry.relPos().getY(), this.layerFilter)) {
                continue;
            }
            BlockState visualState = formedProj
                    ? MultiblockBlueprint.transformStateForPreview(entry.state(), this.previewMode)
                    : entry.state();
            if (visualState == null || visualState.isAir()
                    || (visualState.getRenderShape() == RenderShape.INVISIBLE
                    && !BlueprintMeshCompiler.isRenderableInvisibleEntityBlock(visualState.getBlock()))) {
                continue;
            }
            if (isOritechFormed) {
                ResourceLocation bid = BuiltInRegistries.BLOCK.getKey(visualState.getBlock());
                if (bid != null && bid.getPath().startsWith("machine_core")) {
                    continue;
                }
            }
            BlockPos p = entry.relPos();
            float tx1 = (p.getX() - ox) * invDx;
            float tx2 = (p.getX() + 1.0F - ox) * invDx;
            float tMin = Math.min(tx1, tx2);
            float tMax = Math.max(tx1, tx2);

            float ty1 = (p.getY() - oy) * invDy;
            float ty2 = (p.getY() + 1.0F - oy) * invDy;
            tMin = Math.max(tMin, Math.min(ty1, ty2));
            tMax = Math.min(tMax, Math.max(ty1, ty2));

            float tz1 = (p.getZ() - oz) * invDz;
            float tz2 = (p.getZ() + 1.0F - oz) * invDz;
            tMin = Math.max(tMin, Math.min(tz1, tz2));
            tMax = Math.min(tMax, Math.max(tz1, tz2));

            if (tMax >= Math.max(0.0F, tMin) && tMin < bestT) {
                bestT = tMin;
                best = formedProj ? new MultiblockBlueprint.BlockEntry(entry.relPos(), visualState) : entry;
            }
        }
        return best;
    }

    private void openBlockReplacePopup(MultiblockBlueprint.BlockEntry entry, int mouseX, int mouseY) {
        if (this.selectedBlueprint == null) return;
        net.minecraft.world.level.block.Block blk = entry.state().getBlock();
        List<net.minecraft.world.level.block.Block> opts = MultiblockBlockPalette.getAllowedReplacements(this.selectedBlueprint, blk);
        if (opts.size() <= 1) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player != null) {
                mc.player.displayClientMessage(Component.literal("[ME 构筑器] 「" + blk.getName().getString() + "」为固定部件，无可替换同类方块")
                        .withStyle(ChatFormatting.GRAY), true);
            }
            return;
        }
        this.popupTargetPos = entry.relPos().immutable();
        this.popupTargetBlock = blk;
        this.popupOptions = opts;

        int maxTextW = this.font.width("替换：" + blk.getName().getString());
        for (net.minecraft.world.level.block.Block opt : opts) {
            maxTextW = Math.max(maxTextW, this.font.width(opt.getName().getString()) + 28);
        }
        boolean hasAnyOverride = !this.currentOverrides.isEmpty() || !this.currentPosOverrides.isEmpty();
        this.popupW = Math.max(128, Math.min(220, maxTextW + 16));
        int rowsH = Math.min(opts.size(), 9) * 18;
        this.popupH = 16 + 16 + rowsH + (hasAnyOverride ? 18 : 4);
        this.popupX = Math.max(6, Math.min(this.width - this.popupW - 6, mouseX + 4));
        this.popupY = Math.max(6, Math.min(this.height - this.popupH - 6, mouseY + 4));
        this.popupOpen = true;
        DiagnosticTheme.playClickSound();
    }

    /**
     * 3D 预览鼠标悬浮方块浮窗：跟随鼠标实时展示方块 3D 物品图标样式、本地化名称、所属模组、相对坐标与可替换提示。
     */
    private void renderPreviewHoverTooltip(GuiGraphics g, int mouseX, int mouseY) {
        if (this.hoveredPreviewEntry == null || this.selectedBlueprint == null) {
            return;
        }
        net.minecraft.world.level.block.Block block = this.hoveredPreviewEntry.state().getBlock();
        ItemStack iconStack = new ItemStack(block);
        String blockName = block.getName().getString();
        ResourceLocation blockId = BuiltInRegistries.BLOCK.getKey(block);
        String modName = MultiblockCatalog.resolveModDisplayName(blockId.getNamespace());
        BlockPos rp = this.hoveredPreviewEntry.relPos();
        Item blockItem = block.asItem();
        int totalNeeded = (blockItem != net.minecraft.world.item.Items.AIR)
                ? this.selectedBlueprint.materialCounts().getOrDefault(blockItem, 0) : 0;

        String line2 = modName + " · (" + rp.getX() + ", " + rp.getY() + ", " + rp.getZ() + ")"
                + (totalNeeded > 0 ? (" · ×" + totalNeeded) : "");
        boolean showReplaceHint = (this.previewMode == MultiblockBlueprint.PreviewMode.BEFORE_BUILD);
        boolean canSwap = showReplaceHint && MultiblockBlockPalette.getAllowedReplacements(this.selectedBlueprint, block).size() > 1;
        String line3 = "";
        if (showReplaceHint) {
            if (this.layerMode == BlueprintMeshCompiler.LayerMode.ALL) {
                line3 = Component.translatable(canSwap
                        ? "ae2toolkit.builder.ui.hover_replaceable_all"
                        : "ae2toolkit.builder.ui.hover_fixed").getString();
            } else {
                line3 = Component.translatable(canSwap
                        ? "ae2toolkit.builder.ui.hover_replaceable"
                        : "ae2toolkit.builder.ui.hover_fixed").getString();
            }
        }

        int textW = Math.max(this.font.width(blockName), this.font.width(line2));
        if (!line3.isEmpty()) {
            textW = Math.max(textW, this.font.width(line3));
        }
        int cardW = Math.min(240, Math.max(108, 32 + textW + 10));
        int cardH = showReplaceHint ? 38 : 29;
        int cardX = mouseX + 12;
        int cardY = mouseY - cardH - 6;
        if (cardX + cardW > this.width - 6) {
            cardX = Math.max(6, mouseX - cardW - 10);
        }
        if (cardY < 6) {
            cardY = Math.min(this.height - cardH - 6, mouseY + 14);
        }

        g.pose().pushPose();
        g.pose().translate(0.0F, 0.0F, 980.0F);
        DiagnosticTheme.drawPixelWindow(g, cardX, cardY, cardW, cardH);

        // 左侧 20×20 方块图标展示槽
        int iconBoxX = cardX + 5;
        int iconBoxY = cardY + (cardH - 20) / 2;
        DiagnosticTheme.drawPanel(g, iconBoxX, iconBoxY, 20, 20, DiagnosticTheme.BG_CONTROL, DiagnosticTheme.BORDER_OUTER);
        if (!iconStack.isEmpty()) {
            g.renderItem(iconStack, iconBoxX + 2, iconBoxY + 2);
        }

        // 右侧本地化名称、模组/坐标/用量、替换提示
        int tx = iconBoxX + 24;
        int availW = Math.max(30, cardW - 34);
        g.drawString(this.font, DiagnosticTheme.truncateToWidth(this.font, blockName, availW),
                tx, cardY + 5, DiagnosticTheme.TEXT_EMPHASIS, false);
        g.drawString(this.font, DiagnosticTheme.truncateToWidth(this.font, line2, availW),
                tx, cardY + 16, DiagnosticTheme.TEXT_SECONDARY, false);
        if (showReplaceHint) {
            g.drawString(this.font, DiagnosticTheme.truncateToWidth(this.font, line3, availW),
                    tx, cardY + 26, canSwap ? DiagnosticTheme.ACCENT_CYAN : DiagnosticTheme.TEXT_MUTED, false);
        }
        g.pose().popPose();
    }

    private void renderBlockReplacePopup(GuiGraphics g, int mouseX, int mouseY) {
        if (!this.popupOpen || this.popupTargetBlock == null || this.popupOptions.isEmpty()) {
            return;
        }
        g.pose().pushPose();
        g.pose().translate(0.0F, 0.0F, 950.0F);
        DiagnosticTheme.drawPixelWindow(g, this.popupX, this.popupY, this.popupW, this.popupH);

        // 标题行
        g.fill(this.popupX + 1, this.popupY + 1, this.popupX + this.popupW - 1, this.popupY + 15, DiagnosticTheme.BG_HEADER);
        String title = Component.translatable("ae2toolkit.builder.ui.popup_replace_title", this.popupTargetBlock.getName().getString()).getString();
        g.drawString(this.font, DiagnosticTheme.truncateToWidth(this.font, title, this.popupW - 10),
                this.popupX + 5, this.popupY + 4, DiagnosticTheme.TEXT_EMPHASIS, false);

        // 作用范围切换条（同类全部 ⇄ 仅此单格）
        int scopeY = this.popupY + 16;
        boolean hoverScope = mouseX >= this.popupX + 2 && mouseX < this.popupX + this.popupW - 2
                && mouseY >= scopeY && mouseY < scopeY + 14;
        g.fill(this.popupX + 2, scopeY, this.popupX + this.popupW - 2, scopeY + 14,
                hoverScope ? DiagnosticTheme.BTN_BG_INVERTED : DiagnosticTheme.BTN_BG);
        String scopeLabel = Component.translatable(
                this.popupSingleBlockMode ? "ae2toolkit.builder.ui.popup_scope_single" : "ae2toolkit.builder.ui.popup_scope_all"
        ).getString();
        g.drawCenteredString(this.font, DiagnosticTheme.truncateToWidth(this.font, scopeLabel, this.popupW - 8),
                this.popupX + this.popupW / 2, scopeY + 3, hoverScope ? DiagnosticTheme.TEXT_INVERTED : DiagnosticTheme.TEXT_SECONDARY);

        // 合法替换选项列表
        int listTop = this.popupY + 32;
        int visibleCount = Math.min(this.popupOptions.size(), 9);
        for (int i = 0; i < visibleCount; i++) {
            net.minecraft.world.level.block.Block opt = this.popupOptions.get(i);
            int ry = listTop + i * 18;
            boolean current = (opt == this.popupTargetBlock);
            boolean hovered = mouseX >= this.popupX + 2 && mouseX < this.popupX + this.popupW - 2
                    && mouseY >= ry && mouseY < ry + 18;
            int bg = hovered ? DiagnosticTheme.BTN_BG_INVERTED : (current ? DiagnosticTheme.ROW_SELECTED : (i % 2 == 0 ? DiagnosticTheme.ROW_EVEN : DiagnosticTheme.ROW_ODD));
            g.fill(this.popupX + 2, ry, this.popupX + this.popupW - 2, ry + 17, bg);

            g.renderItem(new ItemStack(opt), this.popupX + 4, ry + 1);
            String label = (current ? "✓ " : "") + opt.getName().getString();
            g.drawString(this.font, DiagnosticTheme.truncateToWidth(this.font, label, this.popupW - 28),
                    this.popupX + 23, ry + 5, hovered ? DiagnosticTheme.TEXT_INVERTED : (current ? DiagnosticTheme.TEXT_EMPHASIS : DiagnosticTheme.TEXT_PRIMARY), false);
        }

        // 底部恢复默认按钮（当存在替换项时显示）
        boolean hasAnyOverride = !this.currentOverrides.isEmpty() || !this.currentPosOverrides.isEmpty();
        if (hasAnyOverride) {
            int resetY = listTop + visibleCount * 18 + 1;
            boolean hoverReset = mouseX >= this.popupX + 2 && mouseX < this.popupX + this.popupW - 2
                    && mouseY >= resetY && mouseY < resetY + 15;
            g.fill(this.popupX + 2, resetY, this.popupX + this.popupW - 2, resetY + 15,
                    hoverReset ? DiagnosticTheme.BTN_BG_INVERTED : DiagnosticTheme.BTN_BG);
            g.drawCenteredString(this.font, Component.translatable("ae2toolkit.builder.ui.popup_reset_default"),
                    this.popupX + this.popupW / 2, resetY + 3, hoverReset ? DiagnosticTheme.TEXT_INVERTED : DiagnosticTheme.TEXT_SECONDARY);
        }
        g.pose().popPose();
    }

    private void renderProjectionOpacitySlider(GuiGraphics g, int mouseX, int mouseY) {
        int sx = this.rightX;
        int sy = this.opacitySliderY;
        int sw = this.rightW;
        int sh = 14;
        int pct = MultiblockProjectionManager.getInstance().getProjectionOpacityPercent();

        DiagnosticTheme.drawPanel(g, sx, sy, sw, sh, DiagnosticTheme.BG_CONTROL, DiagnosticTheme.BORDER_INNER);

        String label = Component.translatable("ae2toolkit.builder.ui.proj_opacity").getString();
        String valText = pct + "%";
        int labelW = this.font.width(label);
        int valW = this.font.width("100%");
        g.drawString(this.font, label, sx + 4, sy + 3, DiagnosticTheme.TEXT_SECONDARY, false);
        DiagnosticTheme.drawRightAligned(g, this.font, valText, sx + sw - 4, sy + 3, DiagnosticTheme.TEXT_EMPHASIS);

        int trackX = sx + labelW + 8;
        int trackRight = sx + sw - valW - 8;
        int trackW = Math.max(24, trackRight - trackX);
        this.opacityTrackX = trackX;
        this.opacityTrackW = trackW;

        int trackY = sy + 5;
        int trackH = 4;
        g.fill(trackX, trackY, trackX + trackW, trackY + trackH, DiagnosticTheme.SCROLL_TRACK);
        DiagnosticTheme.drawBorder(g, trackX, trackY, trackW, trackH, DiagnosticTheme.BORDER_INNER);

        float ratio = (pct - 10.0F) / 90.0F;
        int fillW = Math.max(0, Math.round(trackW * ratio));
        if (fillW > 0) {
            g.fill(trackX + 1, trackY + 1, Math.min(trackX + trackW - 1, trackX + fillW), trackY + trackH - 1, DiagnosticTheme.PROGRESS_FILL);
        }

        int knobX = trackX + Math.round((trackW - 5) * ratio);
        boolean hovered = this.draggingOpacitySlider
                || (mouseX >= sx && mouseX <= sx + sw && mouseY >= sy && mouseY <= sy + sh);
        DiagnosticTheme.drawPanel(g, knobX, sy + 2, 5, sh - 4,
                hovered ? DiagnosticTheme.BTN_BG_INVERTED : DiagnosticTheme.SCROLL_THUMB_HOVER,
                DiagnosticTheme.BORDER_FOCUS);
    }

    private void updateOpacityFromMouseX(double mouseX) {
        if (this.opacityTrackW <= 0) {
            return;
        }
        double t = (mouseX - this.opacityTrackX) / (double) this.opacityTrackW;
        double clamped = Math.max(0.0, Math.min(1.0, t));
        int pct = 10 + (int) Math.round(clamped * 90.0);
        MultiblockProjectionManager.getInstance().setProjectionOpacityPercent(pct);
    }

    private static PoseStack copyPoseStack(PoseStack.Pose src) {
        PoseStack copy = new PoseStack();
        copy.last().pose().set(src.pose());
        copy.last().normal().set(src.normal());
        return copy;
    }

    private static void tryKeepOritechWorking(BlockEntity dummy, long gameTime) {
        Class<?> cls = dummy.getClass();
        while (cls != null && cls != Object.class) {
            try {
                java.lang.reflect.Field f = cls.getDeclaredField("lastWorkedAt");
                f.setAccessible(true);
                f.setLong(dummy, gameTime);
                return;
            } catch (NoSuchFieldException e) {
                cls = cls.getSuperclass();
            } catch (Throwable ignored) {
                return;
            }
        }
    }

    private static void drawPreviewHoverWireBox(VertexConsumer vc, PoseStack.Pose pose,
                                                float x1, float y1, float z1, float x2, float y2, float z2) {
        addPreviewLine(vc, pose, x1, y1, z1, x2, y1, z1);
        addPreviewLine(vc, pose, x2, y1, z1, x2, y1, z2);
        addPreviewLine(vc, pose, x2, y1, z2, x1, y1, z2);
        addPreviewLine(vc, pose, x1, y1, z2, x1, y1, z1);
        addPreviewLine(vc, pose, x1, y2, z1, x2, y2, z1);
        addPreviewLine(vc, pose, x2, y2, z1, x2, y2, z2);
        addPreviewLine(vc, pose, x2, y2, z2, x1, y2, z2);
        addPreviewLine(vc, pose, x1, y2, z2, x1, y2, z1);
        addPreviewLine(vc, pose, x1, y1, z1, x1, y2, z1);
        addPreviewLine(vc, pose, x2, y1, z1, x2, y2, z1);
        addPreviewLine(vc, pose, x2, y1, z2, x2, y2, z2);
        addPreviewLine(vc, pose, x1, y1, z2, x1, y2, z2);
    }

    private static void addPreviewLine(VertexConsumer vc, PoseStack.Pose pose,
                                       float x1, float y1, float z1, float x2, float y2, float z2) {
        float dx = x2 - x1, dy = y2 - y1, dz = z2 - z1;
        float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        float nx = len > 1e-4F ? dx / len : 0F;
        float ny = len > 1e-4F ? dy / len : 1F;
        float nz = len > 1e-4F ? dz / len : 0F;
        vc.addVertex(pose, x1, y1, z1).setColor(255, 255, 255, 255).setNormal(pose, nx, ny, nz);
        vc.addVertex(pose, x2, y2, z2).setColor(255, 255, 255, 255).setNormal(pose, nx, ny, nz);
    }

    private void renderConfigSplitPanel(GuiGraphics g, MultiblockBlueprint bp, int dx, int dy, int dw, int dh, int mouseX, int mouseY) {
        List<BlueprintConfig.ParamDef> schema = bp.configSchema();
        DiagnosticTheme.drawPanel(g, dx, dy, dw, dh, DiagnosticTheme.BG_PANEL, DiagnosticTheme.BORDER_INNER);
        g.fill(dx + 1, dy + 1, dx + dw - 1, dy + 14, DiagnosticTheme.BG_HEADER);
        g.drawString(this.font, DiagnosticTheme.truncateToWidth(this.font,
                Component.translatable("ae2toolkit.builder.ui.config_header").getString(), dw - 6),
                dx + 4, dy + 3, DiagnosticTheme.TEXT_EMPHASIS, false);

        int listTop = dy + 15;
        int listH = Math.max(18, dh - 16);
        double maxScroll = Math.max(0.0, schema.size() * CFG_ROW_H - listH);
        this.configScroll = Math.max(0.0, Math.min(maxScroll, this.configScroll));

        g.enableScissor(dx + 1, listTop, dx + dw - 1, listTop + listH);
        try {
            for (int i = 0; i < schema.size(); i++) {
                BlueprintConfig.ParamDef def = schema.get(i);
                int ry = listTop + i * CFG_ROW_H - (int) Math.round(this.configScroll);
                if (ry + CFG_ROW_H <= listTop || ry >= listTop + listH) continue;

                int curVal = this.currentConfig.getOrDefault(def.key(), def.defaultValue());
                String valStr = def.formatValue(curVal);

                int plusX = dx + dw - 16;
                int valW = Math.max(28, Math.min(48, (dw - 38) / 2));
                int minusX = plusX - valW - 15;

                String label = DiagnosticTheme.truncateToWidth(this.font, def.label(), Math.max(18, minusX - dx - 5));
                g.drawString(this.font, label, dx + 4, ry + 4, DiagnosticTheme.TEXT_PRIMARY, false);

                boolean hoverMinus = mouseX >= minusX && mouseX < minusX + 13
                        && mouseY >= Math.max(listTop, ry + 1) && mouseY < Math.min(listTop + listH, ry + 15);
                DiagnosticTheme.drawPanel(g, minusX, ry + 1, 13, 14,
                        hoverMinus ? DiagnosticTheme.BTN_BG_INVERTED : DiagnosticTheme.BTN_BG, DiagnosticTheme.BORDER_OUTER);
                g.drawCenteredString(this.font, "-", minusX + 7, ry + 4, hoverMinus ? DiagnosticTheme.TEXT_INVERTED : DiagnosticTheme.TEXT_PRIMARY);

                String clippedVal = DiagnosticTheme.truncateToWidth(this.font, valStr, valW - 2);
                g.drawCenteredString(this.font, clippedVal, minusX + 13 + valW / 2, ry + 4, DiagnosticTheme.TEXT_EMPHASIS);

                boolean hoverPlus = mouseX >= plusX && mouseX < plusX + 13
                        && mouseY >= Math.max(listTop, ry + 1) && mouseY < Math.min(listTop + listH, ry + 15);
                DiagnosticTheme.drawPanel(g, plusX, ry + 1, 13, 14,
                        hoverPlus ? DiagnosticTheme.BTN_BG_INVERTED : DiagnosticTheme.BTN_BG, DiagnosticTheme.BORDER_OUTER);
                g.drawCenteredString(this.font, "+", plusX + 7, ry + 4, hoverPlus ? DiagnosticTheme.TEXT_INVERTED : DiagnosticTheme.TEXT_PRIMARY);
            }
        } finally {
            g.disableScissor();
        }
    }

    private void drawPoweredOverlayTagIfNeeded(GuiGraphics g, int vx, int vy, int vw) {
        if (this.previewMode == MultiblockBlueprint.PreviewMode.POWERED) {
            String tag = Component.translatable("ae2toolkit.builder.ui.powered_badge").getString();
            int tw = this.font.width(tag) + 6;
            DiagnosticTheme.drawInvertedBadge(g, this.font, tag, vx + vw - tw - 3, vy + 3);
        }
    }

    /**
     * 调用 AE2 轮椅官方 3D 渲染器展示成型/通电态的星渊仪、星霓穹仪、日晷浑天仪。
     */
    private boolean tryRenderNativeLunyiPreview(
            GuiGraphics g,
            MultiblockBlueprint bp,
            int vx, int vy, int vw, int vh,
            float partialTick
    ) {
        String kind = bp.specialKind();
        if (!"lunyi_globe".equals(kind) && !"lunyi_prism".equals(kind) && !"lunyi_armillary".equals(kind)) {
            return false;
        }
        try {
            String className;
            String methodName;
            float baseScale;
            if ("lunyi_armillary".equals(kind)) {
                className = "com.dianzhong.lunyi.client.ArmillaryRenderer";
                methodName = "drawGuiArmillary";
                baseScale = 0.72F;
            } else if ("lunyi_prism".equals(kind)) {
                className = "com.dianzhong.lunyi.client.PrismRenderer";
                methodName = "drawGuiPrism";
                baseScale = 0.36F;
            } else {
                className = "com.dianzhong.lunyi.client.AstralPackRenderer";
                methodName = "drawGuiAstral";
                baseScale = 1.05F;
            }
            Class<?> cls = Class.forName(className);
            Method draw = cls.getMethod(
                    methodName,
                    PoseStack.class,
                    MultiBufferSource.class,
                    long.class,
                    float.class,
                    float.class,
                    float.class,
                    float.class
            );
            Minecraft mc = Minecraft.getInstance();
            long rawTime = mc.level != null ? mc.level.getGameTime() : Util.getMillis() / 50L;
            long animTime = (this.previewMode == MultiblockBlueprint.PreviewMode.POWERED) ? rawTime * 2L : rawTime;
            float cx = vx + vw * 0.5F + this.previewPanX;
            float cy = vy + vh * 0.56F + this.previewPanY;
            float clampedZoom = Math.max(0.45F, Math.min(4.0F, this.previewZoom));
            float scale = (Math.min(vw, vh) / 56.0F) * baseScale * clampedZoom;

            int studioBg = DiagnosticTheme.getCurrentTheme().isLightMode() ? DiagnosticTheme.PREVIEW_BG : 0xFF1A1E26;
            g.fill(vx + 1, vy + 1, vx + vw - 1, vy + vh - 1, studioBg);

            g.flush();
            g.enableScissor(vx + 1, vy + 1, vx + vw - 1, vy + vh - 1);
            RenderSystem.depthMask(true);
            RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
            FogRenderer.setupNoFog();
            GL11.glFrontFace(GL11.GL_CCW);
            try {
                RenderSystem.enableDepthTest();
                Lighting.setupFor3DItems();
                PoseStack isolated = copyPoseStack(g.pose().last());
                draw.invoke(null, isolated, g.bufferSource(), animTime, partialTick, cx, cy, scale);
            } finally {
                g.flush();
                GL11.glFrontFace(GL11.GL_CCW);
                RenderSystem.depthMask(true);
                RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
                g.disableScissor();
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 调用沉浸工程官方 ClientMultiblocks 渲染器展示成型后的真实多方块模型。
     */
    private boolean tryRenderNativeIeFormedPreview(GuiGraphics g, MultiblockBlueprint bp, int vx, int vy, int vw, int vh) {
        if (!bp.specialKind().startsWith("ie:")) {
            return false;
        }
        try {
            ResourceLocation uniqueName = ResourceLocation.tryParse(bp.specialKind().substring(3));
            if (uniqueName == null) return false;
            Class<?> handlerCls = Class.forName("blusunrize.immersiveengineering.api.multiblocks.MultiblockHandler");
            Object mb = handlerCls.getMethod("getByUniqueName", ResourceLocation.class).invoke(null, uniqueName);
            if (mb == null) return false;
            Class<?> clientCls = Class.forName("blusunrize.immersiveengineering.api.multiblocks.ClientMultiblocks");
            Class<?> ifaceCls = Class.forName("blusunrize.immersiveengineering.api.multiblocks.MultiblockHandler$IMultiblock");
            Object manualData = clientCls.getMethod("get", ifaceCls).invoke(null, mb);
            if (manualData == null) return false;
            boolean canRender = Boolean.TRUE.equals(manualData.getClass().getMethod("canRenderFormedStructure").invoke(manualData));
            if (!canRender) return false;

            Method renderMethod = manualData.getClass().getMethod("renderFormedStructure", PoseStack.class, MultiBufferSource.class);
            BlockPos rawMin = BlueprintMeshCompiler.computeIeStructureMin(mb, uniqueName, Minecraft.getInstance().level);

            int studioBg = DiagnosticTheme.getCurrentTheme().isLightMode() ? DiagnosticTheme.PREVIEW_BG : 0xFF1A1E26;
            g.fill(vx + 1, vy + 1, vx + vw - 1, vy + vh - 1, studioBg);

            g.flush();
            g.enableScissor(vx + 1, vy + 1, vx + vw - 1, vy + vh - 1);
            RenderSystem.depthMask(true);
            RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
            FogRenderer.setupNoFog();
            GL11.glFrontFace(GL11.GL_CCW);
            try {
                RenderSystem.enableDepthTest();
                PoseStack isolated = copyPoseStack(g.pose().last());
                // 复用与「构筑前」完全一致的中心旋转矩阵，并扣除 IE 原始模板最小坐标偏移，确保严格绕几何中心旋转！
                applyPreviewTransform(isolated, bp, vx, vy, vw, vh);
                if (rawMin.getX() != 0 || rawMin.getY() != 0 || rawMin.getZ() != 0) {
                    isolated.translate(-rawMin.getX(), -rawMin.getY(), -rawMin.getZ());
                }
                Lighting.setupFor3DItems();
                MultiBufferSource.BufferSource buffer = g.bufferSource();
                renderMethod.invoke(manualData, isolated, buffer);
                buffer.endBatch();
            } finally {
                g.flush();
                GL11.glFrontFace(GL11.GL_CCW);
                RenderSystem.depthMask(true);
                RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
                g.disableScissor();
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void renderMaterialsPanel(GuiGraphics g, int mouseX, int mouseY) {
        int missingTypes = 0;
        long missingTotalBlocks = 0L;
        List<Map.Entry<Item, Integer>> displayMats = new ArrayList<>();
        if (this.selectedBlueprint != null) {
            for (Map.Entry<Item, Integer> e : this.selectedBlueprint.materialCounts().entrySet()) {
                ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(e.getKey());
                long owned = (this.latestStock != null) ? this.latestStock.stockByItem().getOrDefault(itemId, 0L) : 0L;
                int req = e.getValue();
                if (owned < req) {
                    missingTypes++;
                    missingTotalBlocks += (req - owned);
                    displayMats.add(e);
                } else if (!this.missingOnlyFilter) {
                    displayMats.add(e);
                }
            }
        }

        String aeStatus;
        int aeColor;
        if (this.latestStock == null) {
            aeStatus = Component.translatable("ae2toolkit.builder.ui.ae_checking").getString();
            aeColor = DiagnosticTheme.TEXT_MUTED;
        } else if (!this.latestStock.aeLinked()) {
            aeStatus = "AE未链接 · " + (missingTypes > 0 ? ("缺" + missingTypes + "种/" + missingTotalBlocks + "块") : "✓齐备");
            aeColor = DiagnosticTheme.TEXT_SECONDARY;
        } else if (this.latestStock.aeOnline()) {
            boolean viaScepter = this.latestStock.linkSummary() != null && this.latestStock.linkSummary().startsWith("[世界权柄]");
            String prefix = viaScepter ? "AE在线(世界权柄) · " : "AE在线 · ";
            aeStatus = prefix + (missingTypes > 0 ? ("缺" + missingTypes + "种/" + missingTotalBlocks + "块") : "✓材料齐备");
            aeColor = DiagnosticTheme.TEXT_EMPHASIS;
        } else {
            aeStatus = "AE离线 · " + (missingTypes > 0 ? ("缺" + missingTypes + "种") : "✓背包齐备");
            aeColor = DiagnosticTheme.TEXT_MUTED;
        }
        g.drawString(this.font, DiagnosticTheme.truncateToWidth(this.font, aeStatus, Math.max(40, this.rightW - 118)),
                this.rightX + 5, this.matPanelY + 4, aeColor, false);

        if (this.selectedBlueprint == null) {
            return;
        }
        if (displayMats.isEmpty()) {
            Component doneMsg = Component.translatable("ae2toolkit.builder.ui.no_missing_materials");
            int tw = this.font.width(doneMsg);
            g.drawString(this.font, doneMsg,
                    this.rightX + (this.rightW - tw) / 2,
                    this.matListY + (this.matListH - this.font.lineHeight) / 2,
                    DiagnosticTheme.TEXT_PRIMARY, false);
            return;
        }

        double maxScroll = Math.max(0.0, displayMats.size() * MAT_ROW_H - this.matListH);
        this.matScroll = Math.max(0.0, Math.min(maxScroll, this.matScroll));

        g.enableScissor(this.rightX + 1, this.matListY, this.rightX + this.rightW - 1, this.matListY + this.matListH);
        try {
            int first = Math.max(0, (int) Math.floor(this.matScroll / MAT_ROW_H));
            int last = Math.min(displayMats.size() - 1, (int) Math.ceil((this.matScroll + this.matListH) / MAT_ROW_H));
            for (int i = first; i <= last; i++) {
                Map.Entry<Item, Integer> e = displayMats.get(i);
                int ry = this.matListY + i * MAT_ROW_H - (int) Math.round(this.matScroll);
                if (ry + MAT_ROW_H <= this.matListY || ry >= this.matListY + this.matListH) continue;

                boolean hovered = mouseX >= this.rightX + 1 && mouseX < this.rightX + this.rightW - 1
                        && mouseY >= Math.max(this.matListY, ry) && mouseY < Math.min(this.matListY + this.matListH, ry + MAT_ROW_H);
                int bg = hovered ? DiagnosticTheme.ROW_HOVER
                        : (i % 2 == 0 ? DiagnosticTheme.ROW_EVEN : DiagnosticTheme.ROW_ODD);
                g.fill(this.rightX + 1, ry, this.rightX + this.rightW - 1, ry + MAT_ROW_H, bg);

                Item item = e.getKey();
                int req = e.getValue();
                ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(item);
                long owned = (this.latestStock != null) ? this.latestStock.stockByItem().getOrDefault(itemId, 0L) : 0L;
                boolean enough = owned >= req;

                g.renderItem(new ItemStack(item), this.rightX + 4, ry + 1);
                String countTxt = enough
                        ? (DiagnosticTheme.formatCompactLong(owned) + "/" + req + " [足]")
                        : ("缺 " + DiagnosticTheme.formatCompactLong(req - owned) + " (" + DiagnosticTheme.formatCompactLong(owned) + "/" + req + ")");
                int countW = this.font.width(countTxt);
                DiagnosticTheme.drawRightAligned(g, this.font, countTxt,
                        this.rightX + this.rightW - 5, ry + 5,
                        enough ? DiagnosticTheme.TEXT_SECONDARY : DiagnosticTheme.STATUS_DANGER);

                String itemName = item.getDescription().getString();
                int nameMaxW = Math.max(20, this.rightW - 32 - countW);
                g.drawString(this.font, DiagnosticTheme.truncateToWidth(this.font, itemName, nameMaxW),
                        this.rightX + 23, ry + 5, enough ? DiagnosticTheme.TEXT_PRIMARY : DiagnosticTheme.TEXT_EMPHASIS, false);
            }
        } finally {
            g.disableScissor();
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        // 0. 若 3D 预览右键替换弹窗已打开，优先处理弹窗内交互（点击外部关闭）
        if (this.popupOpen) {
            if (mouseX >= this.popupX && mouseX < this.popupX + this.popupW
                    && mouseY >= this.popupY && mouseY < this.popupY + this.popupH) {
                int scopeY = this.popupY + 16;
                if (mouseY >= scopeY && mouseY < scopeY + 14) {
                    this.popupSingleBlockMode = !this.popupSingleBlockMode;
                    DiagnosticTheme.playClickSound();
                    return true;
                }
                int listTop = this.popupY + 32;
                int visibleCount = Math.min(this.popupOptions.size(), 9);
                if (mouseY >= listTop && mouseY < listTop + visibleCount * 18) {
                    int idx = (int) Math.floor((mouseY - listTop) / 18.0);
                    if (idx >= 0 && idx < visibleCount && this.popupTargetBlock != null) {
                        applyBlockReplacementFromPopup(
                                this.popupTargetBlock, this.popupTargetPos,
                                this.popupOptions.get(idx), this.popupSingleBlockMode
                        );
                        return true;
                    }
                }
                boolean hasAnyOverride = !this.currentOverrides.isEmpty() || !this.currentPosOverrides.isEmpty();
                int resetY = listTop + visibleCount * 18 + 1;
                if (hasAnyOverride && mouseY >= resetY && mouseY < resetY + 15) {
                    resetCurrentBlockOverrides();
                    return true;
                }
                return true;
            }
            this.popupOpen = false;
            return true;
        }

        if (button == 1 && this.layerBtn != null && this.layerBtn.isMouseOver(mouseX, mouseY)) {
            stepLayer(-1);
            return true;
        }
        if (super.mouseClicked(mouseX, mouseY, button)) {
            return true;
        }

        if (this.searchBox != null && this.searchBox.isFocused()) {
            this.searchBox.setFocused(false);
            this.setFocused(null);
        }

        // 1. 左栏点击模组分类
        int catTop = this.modY + 15;
        int catH = Math.max(20, this.modH - 15);
        if (button == 0 && mouseX >= this.modX && mouseX < this.modX + this.modW
                && mouseY >= catTop && mouseY < catTop + catH) {
            int idx = (int) Math.floor((mouseY - catTop + this.modScroll) / MOD_ROW_H);
            if (idx >= 0 && idx < this.modCategories.size()) {
                this.selectedModId = this.modCategories.get(idx).modId();
                this.listScroll = 0.0;
                rebuildFilteredList();
                if (!this.filteredBlueprints.isEmpty()) {
                    selectBlueprint(this.filteredBlueprints.get(0));
                }
                DiagnosticTheme.playClickSound();
                return true;
            }
        }

        // 2. 中栏点击选择多方块
        if (button == 0 && mouseX >= this.midX && mouseX < this.midX + this.midW
                && mouseY >= this.listY && mouseY < this.listY + this.listH) {
            int idx = (int) Math.floor((mouseY - this.listY + this.listScroll) / LIST_ROW_H);
            if (idx >= 0 && idx < this.filteredBlueprints.size()) {
                selectBlueprint(this.filteredBlueprints.get(idx));
                DiagnosticTheme.playClickSound();
                return true;
            }
        }

        // 2.5 若分栏参数配置面板展开，优先处理其内部 [-] / [+] 按钮点击（含滚动偏移）
        if (button == 0 && this.configDrawerOpen && this.selectedBlueprint != null && this.selectedBlueprint.isConfigurable()) {
            int fullVx = this.rightX + 2;
            int fullVy = this.previewY + 50;
            int fullVw = this.rightW - 4;
            int fullVh = Math.max(24, this.previewH - 63);
            if (fullVw >= 160) {
                int cfgW = Math.min(fullVw - 76, Math.max(114, (int) (fullVw * 0.47F)));
                int listTop = fullVy + 15;
                int listH = Math.max(18, fullVh - 16);
                if (mouseX >= fullVx && mouseX < fullVx + cfgW && mouseY >= fullVy && mouseY < fullVy + fullVh) {
                    if (mouseY >= listTop && mouseY < listTop + listH) {
                        List<BlueprintConfig.ParamDef> schema = this.selectedBlueprint.configSchema();
                        int idx = (int) Math.floor((mouseY - listTop + this.configScroll) / CFG_ROW_H);
                        if (idx >= 0 && idx < schema.size()) {
                            int plusX = fullVx + cfgW - 16;
                            int valW = Math.max(28, Math.min(48, (cfgW - 38) / 2));
                            int minusX = plusX - valW - 15;
                            int mult = Screen.hasShiftDown() ? 5 : 1;
                            if (mouseX >= minusX && mouseX < minusX + 13) {
                                adjustConfigParam(schema.get(idx), -mult);
                                return true;
                            }
                            if (mouseX >= plusX && mouseX < plusX + 13) {
                                adjustConfigParam(schema.get(idx), mult);
                                return true;
                            }
                        }
                    }
                    return true;
                }
            }
        }

        // 2.8 右键材料行：将单个材料直接收藏到 JEI 书签
        if (button == 1 && this.selectedBlueprint != null
                && mouseX >= this.rightX + 1 && mouseX < this.rightX + this.rightW - 1
                && mouseY >= this.matListY && mouseY < this.matListY + this.matListH) {
            List<Map.Entry<Item, Integer>> displayMats = new ArrayList<>();
            for (Map.Entry<Item, Integer> e : this.selectedBlueprint.materialCounts().entrySet()) {
                ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(e.getKey());
                long owned = (this.latestStock != null) ? this.latestStock.stockByItem().getOrDefault(itemId, 0L) : 0L;
                if (!this.missingOnlyFilter || owned < e.getValue()) {
                    displayMats.add(e);
                }
            }
            int idx = (int) Math.floor((mouseY - this.matListY + this.matScroll) / MAT_ROW_H);
            if (idx >= 0 && idx < displayMats.size()) {
                Item target = displayMats.get(idx).getKey();
                JeiBookmarkHelper.Result res = JeiBookmarkHelper.addBookmarks(List.of(new ItemStack(target)));
                DiagnosticTheme.playClickSound();
                Minecraft mc = Minecraft.getInstance();
                if (mc.player != null) {
                    mc.player.displayClientMessage(Component.translatable(
                            res.available() ? "ae2toolkit.builder.msg.jei_bookmarked_single" : "ae2toolkit.builder.msg.jei_unavailable",
                            target.getDescription().getString()
                    ).withStyle(res.available() ? ChatFormatting.WHITE : ChatFormatting.RED), true);
                }
                return true;
            }
        }

        // 2.9 投影透明度拖动条点击与拖拽
        if (button == 0 && mouseX >= this.rightX && mouseX <= this.rightX + this.rightW
                && mouseY >= this.opacitySliderY && mouseY <= this.opacitySliderY + 14) {
            this.draggingOpacitySlider = true;
            updateOpacityFromMouseX(mouseX);
            DiagnosticTheme.playClickSound();
            return true;
        }

        // 3. 右上 3D 预览区交互：右键对应方块弹出替换选项（构筑前）、左键拖拽旋转、中键或 Shift+左键拖拽平移
        if (this.selectedBlueprint != null
                && mouseX >= this.lastPreviewVx && mouseX < this.lastPreviewVx + this.lastPreviewVw
                && mouseY >= this.lastPreviewVy && mouseY < this.lastPreviewVy + this.lastPreviewVh) {
            if (button == 1 && this.previewMode == MultiblockBlueprint.PreviewMode.BEFORE_BUILD) {
                MultiblockBlueprint.BlockEntry hit = pickPreviewVoxel(
                        this.selectedBlueprint, mouseX, mouseY,
                        this.lastPreviewVx, this.lastPreviewVy, this.lastPreviewVw, this.lastPreviewVh
                );
                if (hit != null) {
                    this.autoSpin = false;
                    if (this.spinBtn != null) this.spinBtn.setHighlighted(false);
                    openBlockReplacePopup(hit, (int) mouseX, (int) mouseY);
                    return true;
                }
            }
            if (button == 2 || (button == 0 && Screen.hasShiftDown())) {
                this.panningPreview = true;
                this.autoSpin = false;
                if (this.spinBtn != null) this.spinBtn.setHighlighted(false);
                return true;
            }
            if (button == 0) {
                this.draggingPreview = true;
                this.autoSpin = false;
                if (this.spinBtn != null) this.spinBtn.setHighlighted(false);
                return true;
            }
        }

        return false;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (this.draggingOpacitySlider && button == 0) {
            updateOpacityFromMouseX(mouseX);
            return true;
        }
        if (this.panningPreview && (button == 2 || button == 0)) {
            this.previewPanX = Math.max(-160.0F, Math.min(160.0F, this.previewPanX + (float) dragX));
            this.previewPanY = Math.max(-120.0F, Math.min(120.0F, this.previewPanY + (float) dragY));
            return true;
        }
        if (this.draggingPreview && button == 0) {
            this.previewYaw = (this.previewYaw + (float) dragX * 0.9F) % 360.0F;
            this.previewPitch = Math.max(-85.0F, Math.min(85.0F, this.previewPitch + (float) dragY * 0.85F));
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button == 0 && this.draggingOpacitySlider) {
            this.draggingOpacitySlider = false;
            return true;
        }
        if (this.panningPreview && (button == 2 || button == 0)) {
            this.panningPreview = false;
            return true;
        }
        if (button == 0 && this.draggingPreview) {
            this.draggingPreview = false;
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        // 左栏模组列表滚动
        if (mouseX >= this.modX && mouseX <= this.modX + this.modW
                && mouseY >= this.modY && mouseY <= this.modY + this.modH) {
            int catH = Math.max(20, this.modH - 15);
            double max = Math.max(0.0, this.modCategories.size() * MOD_ROW_H - catH);
            this.modScroll = Math.max(0.0, Math.min(max, this.modScroll - scrollY * MOD_ROW_H * 1.5));
            return true;
        }
        // 中栏多方块列表滚动
        if (mouseX >= this.midX && mouseX <= this.midX + this.midW
                && mouseY >= this.listY && mouseY <= this.listY + this.listH) {
            double max = Math.max(0.0, this.filteredBlueprints.size() * LIST_ROW_H - this.listH);
            this.listScroll = Math.max(0.0, Math.min(max, this.listScroll - scrollY * LIST_ROW_H * 1.5));
            return true;
        }
        // 右上分栏参数列表滚动 或 3D 预览缩放（按住 Shift+滚轮或在分层条上滚轮快速切层）
        if (mouseX >= this.rightX && mouseX <= this.rightX + this.rightW
                && mouseY >= this.previewY && mouseY <= this.previewY + this.previewH) {
            if (mouseY >= this.previewY + 33 && mouseY <= this.previewY + 49) {
                stepLayer(scrollY > 0 ? 1 : -1);
                return true;
            }
            int fullVx = this.rightX + 2;
            int fullVy = this.previewY + 50;
            int fullVw = this.rightW - 4;
            int fullVh = Math.max(24, this.previewH - 63);
            if (this.configDrawerOpen && this.selectedBlueprint != null && this.selectedBlueprint.isConfigurable() && fullVw >= 160) {
                int cfgW = Math.min(fullVw - 76, Math.max(114, (int) (fullVw * 0.47F)));
                if (mouseX >= fullVx && mouseX < fullVx + cfgW && mouseY >= fullVy && mouseY < fullVy + fullVh) {
                    int listH = Math.max(18, fullVh - 16);
                    double max = Math.max(0.0, this.selectedBlueprint.configSchema().size() * CFG_ROW_H - listH);
                    this.configScroll = Math.max(0.0, Math.min(max, this.configScroll - scrollY * CFG_ROW_H * 1.5));
                    return true;
                }
            }
            if (Screen.hasShiftDown()) {
                stepLayer(scrollY > 0 ? 1 : -1);
                return true;
            }
            this.previewZoom = Math.max(0.45F, Math.min(8.0F, this.previewZoom + (float) scrollY * (this.previewZoom >= 2.5F ? 0.35F : 0.14F)));
            return true;
        }
        // 投影透明度拖动条滚轮微调（每次 ±5%）
        if (mouseX >= this.rightX && mouseX <= this.rightX + this.rightW
                && mouseY >= this.opacitySliderY && mouseY <= this.opacitySliderY + 14) {
            int cur = MultiblockProjectionManager.getInstance().getProjectionOpacityPercent();
            MultiblockProjectionManager.getInstance().setProjectionOpacityPercent(cur + (scrollY > 0 ? 5 : -5));
            return true;
        }
        // 右下材料清单滚动
        if (mouseX >= this.rightX && mouseX <= this.rightX + this.rightW
                && mouseY >= this.matListY && mouseY <= this.matListY + this.matListH
                && this.selectedBlueprint != null) {
            double max = Math.max(0.0, this.selectedBlueprint.materialCounts().size() * MAT_ROW_H - this.matListH);
            this.matScroll = Math.max(0.0, Math.min(max, this.matScroll - scrollY * MAT_ROW_H * 2.0));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (this.popupOpen && keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE) {
            this.popupOpen = false;
            return true;
        }
        if (this.searchBox != null && this.searchBox.isFocused()) {
            return super.keyPressed(keyCode, scanCode, modifiers);
        }
        if (DiagnosticTheme.isInventoryCloseKey(keyCode, scanCode)) {
            this.onClose();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void removed() {
        super.removed();
        this.previewBeCache.clear();
        if (this.previewMesh != null) {
            this.previewMesh.close();
            this.previewMesh = null;
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
