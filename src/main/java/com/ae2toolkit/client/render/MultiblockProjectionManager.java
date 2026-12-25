package com.ae2toolkit.client.render;

import com.ae2toolkit.client.screen.DiagnosticTheme;
import com.ae2toolkit.config.Ae2ToolkitClientConfig;
import com.ae2toolkit.module.builder.MultiblockBlueprint;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Quaternionf;

/**
 * 多方块构筑器客户端世界投影渲染器（高性能实心 GPU VBO 版，零透视、零每帧扫描）：
 * <ul>
 *   <li>在 {@code AFTER_CUTOUT_BLOCKS} 阶段单遍绘制实心不透明 VBO（严格 LEQUAL 深度测试与深度写入），
 *       在 {@code AFTER_TRANSLUCENT_BLOCKS} 阶段仅绘制真正玻璃/能量核，彻底消除半透透视穿帮并完美兼容 Sodium + Iris；</li>
 *   <li>彻底移除每帧数千次 {@code level.getBlockState} 遍历与逐块 7200 线框绘制，改为 1 秒节流缓存 + 轻量整体外框 + 至多 64 处阻挡红框，
 *       放出投影后帧率保持原生丝滑；</li>
 *   <li>同步支持全部层（ALL）、仅单层（SINGLE）与逐层累加（CUMULATIVE）三种分层展示模式。</li>
 * </ul>
 */
public final class MultiblockProjectionManager {
    private static final MultiblockProjectionManager INSTANCE = new MultiblockProjectionManager();
    private static final long HUD_SCAN_INTERVAL_MS = 1000L;
    private static final long REBUILD_THROTTLE_MS = 1500L;
    private static final int MAX_CACHED_BLOCKED_OUTLINES = 64;
    private static final int MAX_ANIMATED_WORLD_BES = 16;

    private @Nullable MultiblockBlueprint activeBlueprint;
    private @Nullable ResourceLocation activeDimension;
    private @Nullable BlockPos activeOrigin;
    private Rotation activeRotation = Rotation.NONE;
    private BlueprintMeshCompiler.LayerMode layerMode = BlueprintMeshCompiler.LayerMode.ALL;
    private int layerFilter = -1; // active layer index (0..sizeY-1), or -1 when ALL
    private MultiblockBlueprint.PreviewMode previewMode = MultiblockBlueprint.PreviewMode.BEFORE_BUILD;
    private List<MultiblockBlueprint.BlockEntry> cachedRotated = List.of();
    private List<MultiblockBlueprint.BlockEntry> cachedRotatedSurface = List.of();
    private final Map<String, BlockEntity> worldBeCache = new LinkedHashMap<>();

    // GPU VBO 缓存
    private @Nullable BlueprintMeshCompiler.CompiledMesh compiledMesh;
    private boolean meshDirty = true;
    private long lastMeshCompileMs = 0L;

    // 节流进度与阻挡扫描缓存（1000ms 一次，零每帧世界查表与零每帧分配）
    private long lastHudScanMillis = 0L;
    private int cachedPlacedCount = 0;
    private int cachedBlockedCount = 0;
    private boolean hadIncompleteBlocks = false;
    private List<BlockPos> cachedBlockedPositions = List.of();

    private String clearKeyHint = "X";
    private String rotateKeyHint = "R";
    private int projectionOpacityPercent = -1; // -1 表示按需从 Ae2ToolkitClientConfig 加载

    private MultiblockProjectionManager() {
    }

    public int getProjectionOpacityPercent() {
        if (this.projectionOpacityPercent < 0) {
            this.projectionOpacityPercent = Ae2ToolkitClientConfig.getProjectionOpacity();
        }
        return this.projectionOpacityPercent;
    }

    public void setProjectionOpacityPercent(int percent) {
        int clamped = Ae2ToolkitClientConfig.clampOpacity(percent);
        this.projectionOpacityPercent = clamped;
        Ae2ToolkitClientConfig.setProjectionOpacity(clamped);
    }

    public void reloadOpacityFromConfig() {
        this.projectionOpacityPercent = Ae2ToolkitClientConfig.getProjectionOpacity();
    }

    public static MultiblockProjectionManager getInstance() {
        return INSTANCE;
    }

    public void setKeyHints(String clearKey, String rotateKey) {
        if (clearKey != null && !clearKey.isBlank()) this.clearKeyHint = clearKey;
        if (rotateKey != null && !rotateKey.isBlank()) this.rotateKeyHint = rotateKey;
    }

    public boolean isActive() {
        return this.activeBlueprint != null && this.activeOrigin != null && this.activeDimension != null;
    }

    @Nullable
    public MultiblockBlueprint getActiveBlueprint() {
        return this.activeBlueprint;
    }

    @Nullable
    public BlockPos getActiveOrigin() {
        return this.activeOrigin;
    }

    public Rotation getActiveRotation() {
        return this.activeRotation;
    }

    public BlueprintMeshCompiler.LayerMode getLayerMode() {
        return this.layerMode;
    }

    public int getLayerFilter() {
        return this.layerFilter;
    }

    public void setLayerFilter(int layer) {
        setLayerDisplay(layer < 0 ? BlueprintMeshCompiler.LayerMode.ALL : BlueprintMeshCompiler.LayerMode.SINGLE, layer);
    }

    public void setLayerDisplay(BlueprintMeshCompiler.LayerMode mode, int layer) {
        BlueprintMeshCompiler.LayerMode nextMode = mode != null ? mode : BlueprintMeshCompiler.LayerMode.ALL;
        int nextLayer = (nextMode == BlueprintMeshCompiler.LayerMode.ALL) ? -1 : Math.max(0, layer);
        if (this.layerMode != nextMode || this.layerFilter != nextLayer) {
            this.layerMode = nextMode;
            this.layerFilter = nextLayer;
            this.lastHudScanMillis = 0L;
            this.meshDirty = true;
        }
    }

    public MultiblockBlueprint.PreviewMode getPreviewMode() {
        return this.previewMode;
    }

    public void setPreviewMode(MultiblockBlueprint.PreviewMode mode) {
        MultiblockBlueprint.PreviewMode next = mode != null ? mode : MultiblockBlueprint.PreviewMode.BEFORE_BUILD;
        if (this.previewMode != next) {
            this.previewMode = next;
            this.worldBeCache.clear();
            this.meshDirty = true;
        }
    }

    public void project(MultiblockBlueprint blueprint, ResourceLocation dimension, BlockPos origin, Rotation rotation, int layerFilter) {
        project(
                blueprint, dimension, origin, rotation,
                layerFilter < 0 ? BlueprintMeshCompiler.LayerMode.ALL : BlueprintMeshCompiler.LayerMode.SINGLE,
                layerFilter,
                MultiblockBlueprint.PreviewMode.BEFORE_BUILD
        );
    }

    public void project(
            MultiblockBlueprint blueprint,
            ResourceLocation dimension,
            BlockPos origin,
            Rotation rotation,
            int layerFilter,
            MultiblockBlueprint.PreviewMode mode
    ) {
        project(
                blueprint, dimension, origin, rotation,
                layerFilter < 0 ? BlueprintMeshCompiler.LayerMode.ALL : BlueprintMeshCompiler.LayerMode.SINGLE,
                layerFilter,
                mode
        );
    }

    public void project(
            MultiblockBlueprint blueprint,
            ResourceLocation dimension,
            BlockPos origin,
            Rotation rotation,
            BlueprintMeshCompiler.LayerMode layerMode,
            int layerFilter,
            MultiblockBlueprint.PreviewMode mode
    ) {
        this.activeBlueprint = blueprint;
        this.activeDimension = dimension;
        this.activeOrigin = origin.immutable();
        this.activeRotation = rotation != null ? rotation : Rotation.NONE;
        this.layerMode = layerMode != null ? layerMode : BlueprintMeshCompiler.LayerMode.ALL;
        this.layerFilter = (this.layerMode == BlueprintMeshCompiler.LayerMode.ALL) ? -1 : Math.max(0, layerFilter);
        this.previewMode = mode != null ? mode : MultiblockBlueprint.PreviewMode.BEFORE_BUILD;
        this.cachedRotated = blueprint.rotatedBlocks(this.activeRotation);
        this.cachedRotatedSurface = blueprint.rotatedSurfaceBlocks(this.activeRotation);
        this.worldBeCache.clear();
        this.lastHudScanMillis = 0L;
        this.hadIncompleteBlocks = false;
        this.cachedBlockedPositions = List.of();
        this.meshDirty = true;
    }

    public void rotateClockwise() {
        if (!isActive() || this.activeBlueprint == null) {
            return;
        }
        this.activeRotation = this.activeRotation.getRotated(Rotation.CLOCKWISE_90);
        this.cachedRotated = this.activeBlueprint.rotatedBlocks(this.activeRotation);
        this.cachedRotatedSurface = this.activeBlueprint.rotatedSurfaceBlocks(this.activeRotation);
        this.worldBeCache.clear();
        this.lastHudScanMillis = 0L;
        this.hadIncompleteBlocks = false;
        this.cachedBlockedPositions = List.of();
        this.meshDirty = true;
    }

    @Nullable
    public BlockPos nudgeOrigin(int dx, int dy, int dz) {
        if (!isActive() || this.activeOrigin == null) {
            return null;
        }
        this.activeOrigin = this.activeOrigin.offset(dx, dy, dz).immutable();
        this.worldBeCache.clear();
        this.lastHudScanMillis = 0L;
        this.cachedBlockedPositions = List.of();
        if (this.previewMode == MultiblockBlueprint.PreviewMode.BEFORE_BUILD && this.cachedRotated.size() <= 4000) {
            this.meshDirty = true;
        }
        return this.activeOrigin;
    }

    public void invalidateMesh() {
        this.worldBeCache.clear();
        this.meshDirty = true;
    }

    public void clear() {
        this.activeBlueprint = null;
        this.activeDimension = null;
        this.activeOrigin = null;
        this.activeRotation = Rotation.NONE;
        this.layerMode = BlueprintMeshCompiler.LayerMode.ALL;
        this.layerFilter = -1;
        this.previewMode = MultiblockBlueprint.PreviewMode.BEFORE_BUILD;
        this.cachedRotated = List.of();
        this.cachedRotatedSurface = List.of();
        this.worldBeCache.clear();
        this.lastHudScanMillis = 0L;
        this.cachedPlacedCount = 0;
        this.cachedBlockedCount = 0;
        this.hadIncompleteBlocks = false;
        this.cachedBlockedPositions = List.of();
        this.meshDirty = true;
        disposeCompiledMesh();
    }

    private void disposeCompiledMesh() {
        if (this.compiledMesh != null) {
            this.compiledMesh.close();
            this.compiledMesh = null;
        }
    }

    public void onRenderLevel(RenderLevelStageEvent event) {
        if (!isActive() || this.activeBlueprint == null || this.activeOrigin == null) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        Level level = mc.level;
        if (level == null || !level.dimension().location().equals(this.activeDimension)) {
            return;
        }

        RenderLevelStageEvent.Stage stage = event.getStage();
        boolean fullyOpaque = getProjectionOpacityPercent() >= 99;
        if (stage == RenderLevelStageEvent.Stage.AFTER_CUTOUT_BLOCKS) {
            if (fullyOpaque) {
                renderOpaqueProjection(mc, level, event);
            }
        } else if (stage == RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) {
            if (fullyOpaque) {
                renderTranslucentProjection(event);
            } else {
                renderAlphaProjection(mc, level, event, getProjectionOpacityPercent() / 100.0F);
            }
        } else if (stage == RenderLevelStageEvent.Stage.AFTER_LEVEL) {
            if (Ae2ToolkitClientConfig.isShowProjectionOutlines()) {
                renderOutlines(mc, event);
            }
        }
    }

    private void ensureMeshCompiled(Level level) {
        if (!this.meshDirty && this.compiledMesh != null) {
            return;
        }
        disposeCompiledMesh();
        if (this.activeBlueprint == null || this.activeOrigin == null) {
            return;
        }
        List<MultiblockBlueprint.BlockEntry> drawList =
                (this.layerMode != BlueprintMeshCompiler.LayerMode.ALL || this.cachedRotated.size() <= 2000)
                        ? this.cachedRotated
                        : this.cachedRotatedSurface;
        Level hideLevel = (this.previewMode == MultiblockBlueprint.PreviewMode.BEFORE_BUILD && drawList.size() <= 4000)
                ? level : null;
        this.compiledMesh = BlueprintMeshCompiler.compile(
                this.activeBlueprint,
                this.cachedRotated,
                drawList,
                this.layerMode,
                this.layerFilter,
                this.previewMode,
                hideLevel,
                this.activeOrigin,
                this.activeRotation
        );
        this.meshDirty = false;
        this.lastMeshCompileMs = System.currentTimeMillis();
    }

    private void renderOpaqueProjection(Minecraft mc, Level level, RenderLevelStageEvent event) {
        PoseStack poseStack = event.getPoseStack();
        Vec3 camPos = event.getCamera().getPosition();
        MultiBufferSource.BufferSource buffer = mc.renderBuffers().bufferSource();
        boolean formedProj = this.previewMode != MultiblockBlueprint.PreviewMode.BEFORE_BUILD;

        poseStack.pushPose();
        poseStack.translate(-camPos.x, -camPos.y, -camPos.z);

        // 1. 成型投影模式下的专属原生世界渲染（沉浸工程成型模型）
        if (formedProj && this.layerMode == BlueprintMeshCompiler.LayerMode.ALL && tryRenderNativeIeFormedWorld(level, poseStack, buffer)) {
            poseStack.popPose();
            buffer.endBatch();
            return;
        }

        ensureMeshCompiled(level);

        // 2. 单遍实心不透明 GPU VBO 绘制（严格深度遮挡，绝不透视，Sodium/Iris 丝滑高帧率）
        if (this.compiledMesh != null && this.compiledMesh.hasOpaqueGeometry()) {
            poseStack.pushPose();
            poseStack.translate(this.activeOrigin.getX(), this.activeOrigin.getY(), this.activeOrigin.getZ());
            Matrix4f mv = new Matrix4f(event.getModelViewMatrix());
            mv.mul(poseStack.last().pose());
            this.compiledMesh.drawOpaque(mv, event.getProjectionMatrix());
            poseStack.popPose();
        }

        // 3. 少量特殊动画方块实体（上限 16 个、64 格内，防止大型机群掉帧）
        renderAnimatedWorldEntries(mc, level, poseStack, buffer, camPos, event.getPartialTick().getGameTimeDeltaPartialTick(false));

        poseStack.popPose();
    }

    private void renderAlphaProjection(Minecraft mc, Level level, RenderLevelStageEvent event, float alpha) {
        PoseStack poseStack = event.getPoseStack();
        Vec3 camPos = event.getCamera().getPosition();
        MultiBufferSource.BufferSource buffer = mc.renderBuffers().bufferSource();
        boolean formedProj = this.previewMode != MultiblockBlueprint.PreviewMode.BEFORE_BUILD;

        poseStack.pushPose();
        poseStack.translate(-camPos.x, -camPos.y, -camPos.z);

        if (formedProj && this.layerMode == BlueprintMeshCompiler.LayerMode.ALL) {
            RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, alpha);
            boolean drewIe = false;
            try {
                drewIe = tryRenderNativeIeFormedWorld(level, poseStack, buffer);
                if (drewIe) {
                    buffer.endBatch();
                }
            } finally {
                RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
            }
            if (drewIe) {
                poseStack.popPose();
                return;
            }
        }

        ensureMeshCompiled(level);

        if (this.compiledMesh != null && this.compiledMesh.hasGeometry()) {
            poseStack.pushPose();
            poseStack.translate(this.activeOrigin.getX(), this.activeOrigin.getY(), this.activeOrigin.getZ());
            Matrix4f mv = new Matrix4f(event.getModelViewMatrix());
            mv.mul(poseStack.last().pose());
            this.compiledMesh.drawWorldTranslucent(mv, event.getProjectionMatrix(), alpha);
            poseStack.popPose();
        }

        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, alpha);
        try {
            renderAnimatedWorldEntries(mc, level, poseStack, buffer, camPos, event.getPartialTick().getGameTimeDeltaPartialTick(false));
        } finally {
            RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
        }

        poseStack.popPose();
    }

    private void renderAnimatedWorldEntries(
            Minecraft mc, Level level, PoseStack poseStack,
            MultiBufferSource.BufferSource buffer, Vec3 camPos, float partialTick
    ) {
        if (this.compiledMesh == null || this.compiledMesh.animatedEntries().isEmpty()
                || this.activeBlueprint == null || this.activeOrigin == null) {
            return;
        }
        int maxAnim = Math.min(MAX_ANIMATED_WORLD_BES, this.compiledMesh.animatedEntries().size());
        boolean drewAny = false;
        for (int i = 0; i < maxAnim; i++) {
            MultiblockBlueprint.BlockEntry entry = this.compiledMesh.animatedEntries().get(i);
            BlockPos worldPos = this.activeOrigin.offset(entry.relPos());
            if (worldPos.distToCenterSqr(camPos.x, camPos.y, camPos.z) > 64.0 * 64.0) {
                continue;
            }
            BlockState renderState = entry.state();
            poseStack.pushPose();
            poseStack.translate(worldPos.getX(), worldPos.getY(), worldPos.getZ());
            boolean renderedBe = false;
            if (renderState.getBlock() instanceof EntityBlock eb) {
                try {
                    String ck = this.activeBlueprint.id() + "|" + this.previewMode.ordinal() + "|"
                            + this.activeRotation.ordinal() + "|" + entry.relPos().asLong();
                    BlockEntity dummy = this.worldBeCache.computeIfAbsent(ck, k -> {
                        BlockEntity created = eb.newBlockEntity(worldPos, renderState);
                        if (created != null) {
                            created.setLevel(level);
                            if (this.previewMode != MultiblockBlueprint.PreviewMode.POWERED) {
                                trySetOritechLastWorkedAt(created, -100L);
                            }
                            BlueprintMeshCompiler.configureDraconicPreviewBe(
                                    created, this.activeBlueprint, entry.relPos(), this.activeRotation, this.previewMode
                            );
                        }
                        return created;
                    });
                    if (dummy != null) {
                        if (this.previewMode == MultiblockBlueprint.PreviewMode.POWERED) {
                            trySetOritechLastWorkedAt(dummy, level.getGameTime());
                        }
                        var ber = mc.getBlockEntityRenderDispatcher().getRenderer(dummy);
                        if (ber != null) {
                            PoseStack isolated = copyPoseStack(poseStack.last());
                            ber.render(dummy, partialTick, isolated, buffer, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
                            renderedBe = true;
                            drewAny = true;
                        }
                    }
                } catch (Throwable ignored) {
                    // fallback
                }
            }
            if (!renderedBe) {
                ItemStack stack = new ItemStack(renderState.getBlock());
                if (!stack.isEmpty()) {
                    poseStack.translate(0.5F, 0.5F, 0.5F);
                    PoseStack isolated = copyPoseStack(poseStack.last());
                    mc.getItemRenderer().renderStatic(
                            stack, ItemDisplayContext.NONE,
                            LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY,
                            isolated, buffer, level, 0
                    );
                    drewAny = true;
                }
            }
            poseStack.popPose();
        }
        if (drewAny) {
            buffer.endBatch();
        }
    }

    private void renderTranslucentProjection(RenderLevelStageEvent event) {
        if (this.compiledMesh == null || !this.compiledMesh.hasTranslucentGeometry() || this.activeOrigin == null) {
            return;
        }
        PoseStack poseStack = event.getPoseStack();
        Vec3 camPos = event.getCamera().getPosition();
        poseStack.pushPose();
        poseStack.translate(
                this.activeOrigin.getX() - camPos.x,
                this.activeOrigin.getY() - camPos.y,
                this.activeOrigin.getZ() - camPos.z
        );
        Matrix4f mv = new Matrix4f(event.getModelViewMatrix());
        mv.mul(poseStack.last().pose());
        this.compiledMesh.drawTranslucent(mv, event.getProjectionMatrix());
        poseStack.popPose();
    }

    private boolean tryRenderNativeIeFormedWorld(Level level, PoseStack poseStack, MultiBufferSource.BufferSource buffer) {
        if (this.activeBlueprint == null || this.activeOrigin == null || !this.activeBlueprint.specialKind().startsWith("ie:")) {
            return false;
        }
        try {
            ResourceLocation uniqueName = ResourceLocation.tryParse(this.activeBlueprint.specialKind().substring(3));
            if (uniqueName == null) return false;
            Class<?> handlerCls = Class.forName("blusunrize.immersiveengineering.api.multiblocks.MultiblockHandler");
            Object mb = handlerCls.getMethod("getByUniqueName", ResourceLocation.class).invoke(null, uniqueName);
            if (mb == null) return false;
            Class<?> clientCls = Class.forName("blusunrize.immersiveengineering.api.multiblocks.ClientMultiblocks");
            Class<?> ifaceCls = Class.forName("blusunrize.immersiveengineering.api.multiblocks.MultiblockHandler$IMultiblock");
            Object manualData = clientCls.getMethod("get", ifaceCls).invoke(null, mb);
            if (manualData == null) return false;
            if (!Boolean.TRUE.equals(manualData.getClass().getMethod("canRenderFormedStructure").invoke(manualData))) {
                return false;
            }
            int origSx = this.activeBlueprint.sizeX();
            int origSy = this.activeBlueprint.sizeY();
            int origSz = this.activeBlueprint.sizeZ();
            int rotSx = this.activeBlueprint.rotatedSizeX(this.activeRotation);
            int rotSz = this.activeBlueprint.rotatedSizeZ(this.activeRotation);
            BlockPos rawMin = BlueprintMeshCompiler.computeIeStructureMin(mb, uniqueName, level);

            PoseStack isolated = copyPoseStack(poseStack.last());
            // 先平移至旋转后包围盒中心，再按投影旋转角度绕 Y 轴旋转，最后退回原始包围盒半尺寸与模板最小偏移，
            // 使 IE 原生 renderFormedStructure（[rawMin .. rawMin+size]）与世界投影外框严格 1:1 重合！
            isolated.translate(
                    this.activeOrigin.getX() + rotSx / 2.0,
                    this.activeOrigin.getY() + origSy / 2.0,
                    this.activeOrigin.getZ() + rotSz / 2.0
            );
            float deg = switch (this.activeRotation) {
                case CLOCKWISE_90 -> -90.0F;
                case CLOCKWISE_180 -> 180.0F;
                case COUNTERCLOCKWISE_90 -> 90.0F;
                default -> 0.0F;
            };
            if (deg != 0.0F) {
                isolated.mulPose(com.mojang.math.Axis.YP.rotationDegrees(deg));
            }
            isolated.translate(
                    -origSx / 2.0 - rawMin.getX(),
                    -origSy / 2.0 - rawMin.getY(),
                    -origSz / 2.0 - rawMin.getZ()
            );
            manualData.getClass().getMethod("renderFormedStructure", PoseStack.class, MultiBufferSource.class)
                    .invoke(manualData, isolated, buffer);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 极简 O(1) 轮廓渲染（深度测试开启、无透视红块、无每帧逐块遍历）：
     * 仅绘制 1 个整体包围盒 + 可选的当前层切片框 + 节流缓存的阻挡红框（至多 64 处）。
     */
    private void renderOutlines(Minecraft mc, RenderLevelStageEvent event) {
        if (this.activeBlueprint == null || this.activeOrigin == null) {
            return;
        }
        PoseStack poseStack = event.getPoseStack();
        Vec3 camPos = event.getCamera().getPosition();
        Quaternionf rot = new Quaternionf(event.getCamera().rotation());
        rot.invert();

        poseStack.pushPose();
        poseStack.mulPose(rot);
        poseStack.translate(-camPos.x, -camPos.y, -camPos.z);

        MultiBufferSource.BufferSource buffer = mc.renderBuffers().bufferSource();
        PoseStack.Pose pose = poseStack.last();

        int sx = this.activeBlueprint.rotatedSizeX(this.activeRotation);
        int sy = this.activeBlueprint.sizeY();
        int sz = this.activeBlueprint.rotatedSizeZ(this.activeRotation);

        VertexConsumer lineConsumer = buffer.getBuffer(HighlightRenderTypes.getLineVisible());
        // 1. 整体外框（12 条线）
        drawWireBox(
                lineConsumer, pose,
                this.activeOrigin.getX() - 0.02F, this.activeOrigin.getY() - 0.02F, this.activeOrigin.getZ() - 0.02F,
                this.activeOrigin.getX() + sx + 0.02F, this.activeOrigin.getY() + sy + 0.02F, this.activeOrigin.getZ() + sz + 0.02F,
                255, 255, 255, 190
        );

        // 2. 分层模式下高亮当前层范围框（清晰指示当前编辑/搭建高度）
        if (this.layerMode != BlueprintMeshCompiler.LayerMode.ALL && this.layerFilter >= 0 && this.layerFilter < sy) {
            float ly0 = this.activeOrigin.getY() + this.layerFilter - 0.01F;
            float ly1 = this.activeOrigin.getY() + this.layerFilter + 1.01F;
            drawWireBox(
                    lineConsumer, pose,
                    this.activeOrigin.getX() - 0.03F, ly0, this.activeOrigin.getZ() - 0.03F,
                    this.activeOrigin.getX() + sx + 0.03F, ly1, this.activeOrigin.getZ() + sz + 0.03F,
                    110, 225, 255, 230
            );
        }

        // 3. 缓存的阻挡红框（深度测试开启，绝不透墙、绝不每帧查世界）
        List<BlockPos> blocked = this.cachedBlockedPositions;
        for (int i = 0; i < blocked.size(); i++) {
            BlockPos bp = blocked.get(i);
            drawWireBox(
                    lineConsumer, pose,
                    bp.getX() + 0.01F, bp.getY() + 0.01F, bp.getZ() + 0.01F,
                    bp.getX() + 0.99F, bp.getY() + 0.99F, bp.getZ() + 0.99F,
                    255, 75, 75, 235
            );
        }

        poseStack.popPose();
        buffer.endBatch(HighlightRenderTypes.getLineVisible());
    }

    public void onRenderGui(RenderGuiEvent.Post event) {
        if (!isActive() || this.activeBlueprint == null || this.activeOrigin == null) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || mc.options.hideGui || mc.screen != null) {
            return;
        }
        if (!mc.level.dimension().location().equals(this.activeDimension)) {
            return;
        }

        int total = this.cachedRotated.size();
        long nowMs = System.currentTimeMillis();
        if (nowMs - this.lastHudScanMillis >= HUD_SCAN_INTERVAL_MS) {
            this.lastHudScanMillis = nowMs;
            int step = Math.max(1, total / 1024);
            int sampled = 0;
            int sampledPlaced = 0;
            int sampledBlocked = 0;
            List<BlockPos> foundBlocked = new ArrayList<>(Math.min(MAX_CACHED_BLOCKED_OUTLINES, 32));
            BlockPos.MutableBlockPos mPos = new BlockPos.MutableBlockPos();
            int ox = this.activeOrigin.getX();
            int oy = this.activeOrigin.getY();
            int oz = this.activeOrigin.getZ();

            for (int i = 0; i < total; i += step) {
                MultiblockBlueprint.BlockEntry entry = this.cachedRotated.get(i);
                BlockPos rp = entry.relPos();
                mPos.set(ox + rp.getX(), oy + rp.getY(), oz + rp.getZ());
                BlockState st = mc.level.getBlockState(mPos);
                sampled++;
                if (MultiblockBlueprint.matchesStructuralState(st, entry.state())) {
                    sampledPlaced++;
                } else if (!st.isAir() && !st.canBeReplaced() && st.getBlock() != entry.state().getBlock()) {
                    sampledBlocked++;
                    if (foundBlocked.size() < MAX_CACHED_BLOCKED_OUTLINES
                            && this.layerMode.matches(rp.getY(), this.layerFilter)) {
                        foundBlocked.add(mPos.immutable());
                    }
                }
            }
            int nextPlaced = (step == 1 || sampled == 0)
                    ? sampledPlaced
                    : Math.min(total, (int) Math.round((double) sampledPlaced * total / sampled));
            int nextBlocked = (step == 1 || sampled == 0)
                    ? sampledBlocked
                    : Math.min(total, (int) Math.round((double) sampledBlocked * total / sampled));

            // 节流重建 VBO：仅当中小结构中玩家实际增删方块且距离上次编译已超 1.5s 时才重建，杜绝连续重编掉帧
            if (nextPlaced != this.cachedPlacedCount
                    && this.previewMode == MultiblockBlueprint.PreviewMode.BEFORE_BUILD
                    && total <= 4000
                    && (nowMs - this.lastMeshCompileMs) >= REBUILD_THROTTLE_MS) {
                this.meshDirty = true;
            }
            this.cachedPlacedCount = nextPlaced;
            this.cachedBlockedCount = nextBlocked;
            this.cachedBlockedPositions = foundBlocked.isEmpty() ? List.of() : foundBlocked;

            if (nextPlaced < total) {
                this.hadIncompleteBlocks = true;
            } else if (this.hadIncompleteBlocks && step == 1 && total > 0 && nextBlocked == 0
                    && this.previewMode == MultiblockBlueprint.PreviewMode.BEFORE_BUILD
                    && Ae2ToolkitClientConfig.isAutoClearProjectionOnBuild()) {
                // 玩家手动补齐最后一块时，如开启「搭建完成后自动关闭投影」，自动清除投影
                clear();
                mc.player.displayClientMessage(
                        Component.translatable("ae2toolkit.builder.msg.auto_cleared_projection")
                                .withStyle(net.minecraft.ChatFormatting.GRAY),
                        true
                );
                return;
            }
        }

        if (!Ae2ToolkitClientConfig.isShowProjectionHud()) {
            return;
        }

        GuiGraphics gui = event.getGuiGraphics();
        Font font = mc.font;
        int[] dims = measureHudBox(font);
        int edge = 6;
        int availX = Math.max(0, gui.guiWidth() - dims[0] - edge * 2);
        int availY = Math.max(0, gui.guiHeight() - dims[1] - edge * 2);
        int x = edge + (int) Math.round(availX * Ae2ToolkitClientConfig.getProjectionHudXRatio());
        int y = edge + (int) Math.round(availY * Ae2ToolkitClientConfig.getProjectionHudYRatio());
        renderHudBoxAt(gui, font, x, y);
    }

    /**
     * 计算当前投影信息浮窗的像素尺寸 [width, height]（无活动投影时返回示例卡片尺寸供拖动编辑器使用）。
     */
    public int[] measureHudBox(Font font) {
        String[] lines = buildHudLines();
        int maxW = Math.max(Math.max(font.width(lines[0]), font.width(lines[1])),
                Math.max(font.width(lines[2]), font.width(lines[3])));
        return new int[]{maxW + 16, 49};
    }

    /**
     * 在指定屏幕坐标 (x, y) 绘制世界投影信息浮窗（游戏内 HUD 与自由拖动编辑器共用）。
     */
    public int[] renderHudBoxAt(GuiGraphics gui, Font font, int x, int y) {
        String[] lines = buildHudLines();
        int maxW = Math.max(Math.max(font.width(lines[0]), font.width(lines[1])),
                Math.max(font.width(lines[2]), font.width(lines[3])));
        int boxW = maxW + 16;
        int boxH = 49;

        gui.fill(x, y, x + boxW, y + boxH, DiagnosticTheme.HUD_BG);
        gui.fill(x, y, x + boxW, y + 1, DiagnosticTheme.BORDER_OUTER);
        gui.fill(x, y + boxH - 1, x + boxW, y + boxH, DiagnosticTheme.BORDER_OUTER);
        gui.fill(x, y, x + 2, y + boxH, DiagnosticTheme.CORNER_ACCENT);
        gui.fill(x + boxW - 1, y, x + boxW, y + boxH, DiagnosticTheme.BORDER_OUTER);

        gui.drawString(font, lines[0], x + 7, y + 4, DiagnosticTheme.TEXT_PRIMARY, false);
        gui.drawString(font, lines[1], x + 7, y + 15,
                this.cachedBlockedCount > 0 ? DiagnosticTheme.STATUS_DANGER : DiagnosticTheme.TEXT_SECONDARY, false);
        gui.drawString(font, lines[2], x + 7, y + 26, DiagnosticTheme.TEXT_SECONDARY, false);
        gui.drawString(font, lines[3], x + 7, y + 37, DiagnosticTheme.TEXT_MUTED, false);
        return new int[]{boxW, boxH};
    }

    private String[] buildHudLines() {
        if (!isActive() || this.activeBlueprint == null || this.activeOrigin == null) {
            return new String[]{
                    Component.translatable("ae2toolkit.builder.hud.line1",
                            Component.translatable("ae2toolkit.settings.hud_sample_name").getString(),
                            "AE2 Toolkit", "5×5×5").getString(),
                    Component.translatable("ae2toolkit.builder.hud.line2", 48, 125, 77, 0).getString(),
                    Component.translatable("ae2toolkit.builder.hud.line3", this.rotateKeyHint, this.clearKeyHint).getString(),
                    Component.translatable("ae2toolkit.builder.hud.line4", "0, 64, 0").getString()
            };
        }
        int total = this.cachedRotated.size();
        int placed = this.cachedPlacedCount;
        int blocked = this.cachedBlockedCount;
        String modeTag = switch (this.previewMode) {
            case BEFORE_BUILD -> Component.translatable("ae2toolkit.builder.ui.mode_before").getString();
            case AFTER_BUILD -> Component.translatable("ae2toolkit.builder.ui.mode_after").getString();
            case POWERED -> Component.translatable("ae2toolkit.builder.ui.mode_powered").getString();
        };
        String layerTag = switch (this.layerMode) {
            case ALL -> "";
            case SINGLE -> " · " + Component.translatable("ae2toolkit.builder.ui.layer_single",
                    this.layerFilter + 1, this.activeBlueprint.sizeY()).getString();
            case CUMULATIVE -> " · " + Component.translatable("ae2toolkit.builder.ui.layer_cumulative",
                    this.layerFilter + 1, this.activeBlueprint.sizeY()).getString();
        };
        String line1 = Component.translatable(
                "ae2toolkit.builder.hud.line1",
                this.activeBlueprint.displayName() + " [" + modeTag + "]" + layerTag,
                this.activeBlueprint.modName(),
                this.activeBlueprint.dimensionsText()
        ).getString();
        String line2 = Component.translatable(
                "ae2toolkit.builder.hud.line2",
                placed, total, Math.max(0, total - placed), blocked
        ).getString();
        String line3 = Component.translatable(
                "ae2toolkit.builder.hud.line3",
                this.rotateKeyHint, this.clearKeyHint
        ).getString();
        String line4 = Component.translatable(
                "ae2toolkit.builder.hud.line4",
                this.activeOrigin.toShortString()
        ).getString();
        return new String[]{line1, line2, line3, line4};
    }

    private static PoseStack copyPoseStack(PoseStack.Pose src) {
        PoseStack copy = new PoseStack();
        copy.last().pose().set(src.pose());
        copy.last().normal().set(src.normal());
        return copy;
    }

    private static void trySetOritechLastWorkedAt(BlockEntity dummy, long gameTime) {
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

    private static void drawWireBox(VertexConsumer vc, PoseStack.Pose pose,
                                    float x1, float y1, float z1, float x2, float y2, float z2,
                                    int r, int g, int b, int a) {
        addLine(vc, pose, x1, y1, z1, x2, y1, z1, r, g, b, a);
        addLine(vc, pose, x2, y1, z1, x2, y1, z2, r, g, b, a);
        addLine(vc, pose, x2, y1, z2, x1, y1, z2, r, g, b, a);
        addLine(vc, pose, x1, y1, z2, x1, y1, z1, r, g, b, a);

        addLine(vc, pose, x1, y2, z1, x2, y2, z1, r, g, b, a);
        addLine(vc, pose, x2, y2, z1, x2, y2, z2, r, g, b, a);
        addLine(vc, pose, x2, y2, z2, x1, y2, z2, r, g, b, a);
        addLine(vc, pose, x1, y2, z2, x1, y2, z1, r, g, b, a);

        addLine(vc, pose, x1, y1, z1, x1, y2, z1, r, g, b, a);
        addLine(vc, pose, x2, y1, z1, x2, y2, z1, r, g, b, a);
        addLine(vc, pose, x2, y1, z2, x2, y2, z2, r, g, b, a);
        addLine(vc, pose, x1, y1, z2, x1, y2, z2, r, g, b, a);
    }

    private static void addLine(VertexConsumer vc, PoseStack.Pose pose,
                                float x1, float y1, float z1, float x2, float y2, float z2,
                                int r, int g, int b, int a) {
        float dx = x2 - x1;
        float dy = y2 - y1;
        float dz = z2 - z1;
        float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        float nx = len > 1e-4F ? dx / len : 0F;
        float ny = len > 1e-4F ? dy / len : 1F;
        float nz = len > 1e-4F ? dz / len : 0F;
        vc.addVertex(pose, x1, y1, z1).setColor(r, g, b, a).setNormal(pose, nx, ny, nz);
        vc.addVertex(pose, x2, y2, z2).setColor(r, g, b, a).setNormal(pose, nx, ny, nz);
    }
}
