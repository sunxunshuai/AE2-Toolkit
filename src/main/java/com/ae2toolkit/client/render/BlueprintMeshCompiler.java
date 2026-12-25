package com.ae2toolkit.client.render;

import com.ae2toolkit.module.builder.MultiblockBlueprint;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.ChunkRenderTypeSet;
import net.neoforged.neoforge.client.model.data.ModelData;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;

/**
 * GPU VBO（VertexBuffer）多方块蓝图双通道真实贴图网格编译器：
 * <ul>
 *   <li>常规及大型多方块（<= 20,000 可见方块）：使用完整原版/NeoForge {@code ModelBlockRenderer.tesselateBlock}
 *       + 全量邻居 {@link BlueprintVirtualLevel}，100% 还原每个方块的真实 BakedModel 贴图、多层模型与所有模组连接纹理（CTM / Continuity / Athena / AE2 / 高级AE / 扩展AE / 闪电科技等）；</li>
 *   <li>超巨型多方块（> 20,000 可见方块，如 235×121×235 双星调度中枢）：彻底淘汰纯色方块回退，改为按每个方块真实六面
 *       {@link TextureAtlasSprite} UV 编译至 {@code BLOCK_ATLAS} 贴图 VBO，既保持毫秒级编译与高帧率，又呈现真实方块贴图；</li>
 *   <li>支持全部层（ALL）、仅单层（SINGLE）与逐层累加（CUMULATIVE）三种分层展示，并支持 10%~100% 无穿帮投影透明度。</li>
 * </ul>
 */
public final class BlueprintMeshCompiler {
    private static final int DETAILED_SURFACE_LIMIT = 20_000;
    private static final int HIDE_EXISTING_LIMIT = 4_000;
    private static final java.util.Map<ResourceLocation, BlockPos> IE_STRUCTURE_MIN_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();

    public enum LayerMode {
        ALL,
        SINGLE,
        CUMULATIVE;

        public boolean matches(int y, int activeLayer) {
            if (this == ALL || activeLayer < 0) {
                return true;
            }
            return this == SINGLE ? (y == activeLayer) : (y <= activeLayer);
        }
    }

    public static final class CompiledMesh implements AutoCloseable {
        private final @Nullable VertexBuffer solidTexturedVbo;
        private final @Nullable VertexBuffer translucentTexturedVbo;
        private final @Nullable VertexBuffer gvtCoreVbo;
        private final List<MultiblockBlueprint.BlockEntry> animatedEntries;
        private final int compiledBlockCount;

        CompiledMesh(
                @Nullable VertexBuffer solidTexturedVbo,
                @Nullable VertexBuffer translucentTexturedVbo,
                @Nullable VertexBuffer gvtCoreVbo,
                List<MultiblockBlueprint.BlockEntry> animatedEntries,
                int compiledBlockCount
        ) {
            this.solidTexturedVbo = solidTexturedVbo;
            this.translucentTexturedVbo = translucentTexturedVbo;
            this.gvtCoreVbo = gvtCoreVbo;
            this.animatedEntries = animatedEntries;
            this.compiledBlockCount = compiledBlockCount;
        }

        public List<MultiblockBlueprint.BlockEntry> animatedEntries() {
            return this.animatedEntries;
        }

        public int compiledBlockCount() {
            return this.compiledBlockCount;
        }

        public boolean hasGeometry() {
            return this.solidTexturedVbo != null
                    || this.translucentTexturedVbo != null
                    || this.gvtCoreVbo != null;
        }

        public boolean hasOpaqueGeometry() {
            return this.solidTexturedVbo != null;
        }

        public boolean hasTranslucentGeometry() {
            return this.gvtCoreVbo != null || this.translucentTexturedVbo != null;
        }

        /**
         * 仅绘制不透明实心贴图层（单遍 cutout + 严格深度写入，用于 100% 不透明投影或 GUI 3D 预览）。
         */
        public void drawOpaque(Matrix4f modelViewMatrix, Matrix4f projectionMatrix) {
            if (this.solidTexturedVbo != null && !this.solidTexturedVbo.isInvalid()) {
                drawTexturedVbo(this.solidTexturedVbo, RenderType.cutout(), modelViewMatrix, projectionMatrix, 1.0F, false);
            }
        }

        /**
         * 半透明投影模式（由投影透明度拖动条控制 10%~99%）：
         * 先以实心深度预通道写入最前表面深度，再按 alpha 混合绘制表层，确保外部清晰透明且绝不内部穿帮。
         */
        public void drawWorldTranslucent(Matrix4f modelViewMatrix, Matrix4f projectionMatrix, float alpha) {
            float clamped = Math.max(0.10F, Math.min(1.0F, alpha));
            if (this.solidTexturedVbo != null && !this.solidTexturedVbo.isInvalid()) {
                drawTexturedDepthPrePass(this.solidTexturedVbo, RenderType.cutout(), modelViewMatrix, projectionMatrix);
                drawTexturedVbo(this.solidTexturedVbo, RenderType.translucent(), modelViewMatrix, projectionMatrix, clamped, true);
            }
            drawTranslucent(modelViewMatrix, projectionMatrix, clamped);
        }

        /**
         * 仅绘制真正半透明玻璃与能量核心层（在实心深度已写入之后执行，严格 LEQUAL 深度遮挡）。
         */
        public void drawTranslucent(Matrix4f modelViewMatrix, Matrix4f projectionMatrix) {
            drawTranslucent(modelViewMatrix, projectionMatrix, 1.0F);
        }

        public void drawTranslucent(Matrix4f modelViewMatrix, Matrix4f projectionMatrix, float alphaScale) {
            float scale = Math.max(0.10F, Math.min(1.0F, alphaScale));
            if (this.gvtCoreVbo != null && !this.gvtCoreVbo.isInvalid()) {
                drawColorVbo(this.gvtCoreVbo, modelViewMatrix, projectionMatrix, Math.min(1.0F, 0.95F * scale), true, true);
            }
            if (this.translucentTexturedVbo != null && !this.translucentTexturedVbo.isInvalid()) {
                drawTexturedVbo(this.translucentTexturedVbo, RenderType.translucent(), modelViewMatrix, projectionMatrix, 0.92F * scale, true);
            }
        }

        /**
         * 统一顺序绘制（供 GUI 3D 预览直接调用；全程实心真实贴图、不透视）。
         */
        public void draw(Matrix4f modelViewMatrix, Matrix4f projectionMatrix, float alpha, boolean ghostTranslucent) {
            drawOpaque(modelViewMatrix, projectionMatrix);
            drawTranslucent(modelViewMatrix, projectionMatrix);
        }

        private static void drawTexturedDepthPrePass(
                VertexBuffer vbo,
                RenderType rt,
                Matrix4f mv,
                Matrix4f proj
        ) {
            rt.setupRenderState();
            try {
                RenderSystem.enableDepthTest();
                RenderSystem.depthFunc(GL11.GL_LEQUAL);
                RenderSystem.disableBlend();
                RenderSystem.depthMask(true);
                RenderSystem.colorMask(false, false, false, false);
                RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
                ShaderInstance shader = RenderSystem.getShader();
                if (shader != null) {
                    vbo.bind();
                    vbo.drawWithShader(mv, proj, shader);
                    VertexBuffer.unbind();
                }
            } finally {
                RenderSystem.colorMask(true, true, true, true);
                RenderSystem.depthMask(true);
                rt.clearRenderState();
            }
        }

        private static void drawTexturedVbo(
                VertexBuffer vbo,
                RenderType rt,
                Matrix4f mv,
                Matrix4f proj,
                float alpha,
                boolean translucent
        ) {
            rt.setupRenderState();
            try {
                RenderSystem.enableDepthTest();
                RenderSystem.depthFunc(GL11.GL_LEQUAL);
                if (translucent) {
                    RenderSystem.enableBlend();
                    RenderSystem.defaultBlendFunc();
                    RenderSystem.depthMask(false);
                } else {
                    RenderSystem.disableBlend();
                    RenderSystem.depthMask(true);
                }
                RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, alpha);
                ShaderInstance shader = RenderSystem.getShader();
                if (shader != null) {
                    vbo.bind();
                    vbo.drawWithShader(mv, proj, shader);
                    VertexBuffer.unbind();
                }
            } finally {
                RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
                RenderSystem.depthMask(true);
                RenderSystem.disableBlend();
                rt.clearRenderState();
            }
        }

        private static void drawColorVbo(
                VertexBuffer vbo,
                Matrix4f mv,
                Matrix4f proj,
                float alpha,
                boolean translucent,
                boolean disableCull
        ) {
            try {
                RenderSystem.enableDepthTest();
                RenderSystem.depthFunc(GL11.GL_LEQUAL);
                if (translucent) {
                    RenderSystem.enableBlend();
                    RenderSystem.defaultBlendFunc();
                    RenderSystem.depthMask(false);
                } else {
                    RenderSystem.disableBlend();
                    RenderSystem.depthMask(true);
                }
                if (disableCull) {
                    RenderSystem.disableCull();
                } else {
                    RenderSystem.enableCull();
                }
                RenderSystem.setShader(GameRenderer::getPositionColorShader);
                RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, alpha);
                ShaderInstance shader = RenderSystem.getShader();
                if (shader != null) {
                    vbo.bind();
                    vbo.drawWithShader(mv, proj, shader);
                    VertexBuffer.unbind();
                }
            } finally {
                RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
                RenderSystem.enableCull();
                RenderSystem.depthMask(true);
                RenderSystem.disableBlend();
            }
        }

        @Override
        public void close() {
            closeQuietly(this.solidTexturedVbo);
            closeQuietly(this.translucentTexturedVbo);
            closeQuietly(this.gvtCoreVbo);
        }

        private static void closeQuietly(@Nullable VertexBuffer vbo) {
            if (vbo != null) {
                try {
                    vbo.close();
                } catch (Throwable ignored) {
                    // ignore
                }
            }
        }
    }

    private BlueprintMeshCompiler() {
    }

    public static CompiledMesh compile(
            MultiblockBlueprint blueprint,
            List<MultiblockBlueprint.BlockEntry> entries,
            int layerFilter,
            MultiblockBlueprint.PreviewMode mode,
            @Nullable Level hideExisting,
            @Nullable BlockPos worldOrigin
    ) {
        LayerMode lm = layerFilter < 0 ? LayerMode.ALL : LayerMode.SINGLE;
        return compile(blueprint, entries, entries, lm, layerFilter, mode, hideExisting, worldOrigin, Rotation.NONE);
    }

    public static CompiledMesh compile(
            MultiblockBlueprint blueprint,
            List<MultiblockBlueprint.BlockEntry> entries,
            LayerMode layerMode,
            int activeLayer,
            MultiblockBlueprint.PreviewMode mode,
            @Nullable Level hideExisting,
            @Nullable BlockPos worldOrigin,
            Rotation rotation
    ) {
        return compile(blueprint, entries, entries, layerMode, activeLayer, mode, hideExisting, worldOrigin, rotation);
    }

    /**
     * 编译多方块 GPU VBO：
     * {@code fullEntries} 用于构建完整的 {@link BlueprintVirtualLevel} 邻域（保证 CTM 连接纹理与面剔除 100% 真实）；
     * {@code drawEntries} 为实际需要生成的可见表面方块列表。
     */
    public static CompiledMesh compile(
            MultiblockBlueprint blueprint,
            List<MultiblockBlueprint.BlockEntry> fullEntries,
            List<MultiblockBlueprint.BlockEntry> drawEntries,
            LayerMode layerMode,
            int activeLayer,
            MultiblockBlueprint.PreviewMode mode,
            @Nullable Level hideExisting,
            @Nullable BlockPos worldOrigin,
            Rotation rotation
    ) {
        if (drawEntries == null || drawEntries.isEmpty()) {
            return new CompiledMesh(null, null, null, List.of(), 0);
        }

        LayerMode effectiveMode = layerMode != null ? layerMode : LayerMode.ALL;
        boolean formedProj = mode != MultiblockBlueprint.PreviewMode.BEFORE_BUILD;
        boolean isOritechFormed = formedProj && "oritech".equals(blueprint.specialKind());

        // 1. 使用 fullEntries 构建完整邻域 stateMap，确保所有 CTM 连接纹理模组（高级AE/扩展AE/闪电科技/Continuity/Athena等）
        //    在 >800 块结构中也能看到真实的内部邻居方块，绝不误判为空气！
        List<MultiblockBlueprint.BlockEntry> contextSource = (fullEntries != null && !fullEntries.isEmpty())
                ? fullEntries : drawEntries;
        Map<BlockPos, BlockState> stateMap = new HashMap<>(Math.min(contextSource.size() * 2, 131072));
        for (int i = 0; i < contextSource.size(); i++) {
            MultiblockBlueprint.BlockEntry entry = contextSource.get(i);
            BlockPos rp = entry.relPos();
            if (!effectiveMode.matches(rp.getY(), activeLayer)) {
                continue;
            }
            BlockState transformed = formedProj
                    ? MultiblockBlueprint.transformStateForPreview(entry.state(), mode)
                    : entry.state();
            if (transformed == null || transformed.isAir()) {
                continue;
            }
            if (isOritechFormed && effectiveMode == LayerMode.ALL) {
                ResourceLocation bid = BuiltInRegistries.BLOCK.getKey(transformed.getBlock());
                if (bid != null && bid.getPath().startsWith("machine_core")) {
                    continue;
                }
            }
            stateMap.put(rp, transformed);
        }

        // 2. 筛选实际需要绘制的方块与动态方块实体
        boolean checkExisting = !formedProj && hideExisting != null && worldOrigin != null && drawEntries.size() <= HIDE_EXISTING_LIMIT;
        BlockPos.MutableBlockPos mPos = checkExisting ? new BlockPos.MutableBlockPos() : null;
        int ox = worldOrigin != null ? worldOrigin.getX() : 0;
        int oy = worldOrigin != null ? worldOrigin.getY() : 0;
        int oz = worldOrigin != null ? worldOrigin.getZ() : 0;

        List<MultiblockBlueprint.BlockEntry> filtered = new ArrayList<>(Math.min(drawEntries.size(), 32768));
        List<MultiblockBlueprint.BlockEntry> animated = new ArrayList<>();

        for (int i = 0; i < drawEntries.size(); i++) {
            MultiblockBlueprint.BlockEntry entry = drawEntries.get(i);
            BlockPos rp = entry.relPos();
            if (!effectiveMode.matches(rp.getY(), activeLayer)) {
                continue;
            }
            BlockState transformed = stateMap.get(rp);
            if (transformed == null || transformed.isAir()) {
                continue;
            }
            if (checkExisting) {
                mPos.set(ox + rp.getX(), oy + rp.getY(), oz + rp.getZ());
                BlockState existing = hideExisting.getBlockState(mPos);
                if (MultiblockBlueprint.matchesStructuralState(existing, entry.state())) {
                    continue;
                }
            }

            RenderShape shape = transformed.getRenderShape();
            if (shape == RenderShape.INVISIBLE) {
                if (isRenderableInvisibleEntityBlock(transformed.getBlock())) {
                    animated.add(new MultiblockBlueprint.BlockEntry(rp, transformed));
                }
                continue;
            }
            if (shape == RenderShape.ENTITYBLOCK_ANIMATED) {
                animated.add(new MultiblockBlueprint.BlockEntry(rp, transformed));
                continue;
            }
            filtered.add(new MultiblockBlueprint.BlockEntry(rp, transformed));
        }

        VertexBuffer gvtCore = (effectiveMode == LayerMode.ALL) ? compileGvtEnergyCoreVbo(blueprint, mode, rotation) : null;

        if (filtered.isEmpty()) {
            return new CompiledMesh(null, null, gvtCore, List.copyOf(animated), animated.size());
        }

        // 3. 超巨型结构（>20,000 可见块，如双星调度中枢）：使用真实方块图集贴图极速 VBO（绝不使用纯色方块！）
        if (filtered.size() > DETAILED_SURFACE_LIMIT) {
            VertexBuffer[] fastTexPair = compileFastTexturedBlockVbos(filtered, stateMap, blueprint.sizeY());
            return new CompiledMesh(fastTexPair[0], fastTexPair[1], gvtCore, List.copyOf(animated), filtered.size());
        }

        // 4. 常规及大型多方块（<=20,000 可见块）：完整 BakedModel + CTM + 多层 RenderType 真实贴图 VBO
        VertexBuffer[] texPair = compileTexturedBlockVbos(filtered, stateMap, blueprint.sizeY(), mode);
        return new CompiledMesh(texPair[0], texPair[1], gvtCore, List.copyOf(animated), filtered.size());
    }

    /**
     * 判断 RenderShape.INVISIBLE 但自带 BlockEntityRenderer 的特殊方块（如龙之进化神龙反应堆与激活态能量核心），
     * 避免被当成空气剔除，改交由动态 BER 渲染通道显示。
     */
    public static boolean isRenderableInvisibleEntityBlock(Block block) {
        if (!(block instanceof net.minecraft.world.level.block.EntityBlock)) {
            return false;
        }
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
        if (id == null) {
            return false;
        }
        if ("draconicevolution".equals(id.getNamespace())) {
            String p = id.getPath();
            return "reactor_core".equals(p)
                    || "reactor_stabilizer".equals(p)
                    || "reactor_injector".equals(p)
                    || "energy_core".equals(p)
                    || "energy_core_stabilizer".equals(p);
        }
        return false;
    }

    /**
     * 为龙之进化反应堆组件与能量核心的临时预览 BlockEntity 注入正确朝向与通电状态（纯反射零依赖）。
     */
    public static void configureDraconicPreviewBe(
            BlockEntity dummy,
            MultiblockBlueprint blueprint,
            BlockPos entryRelPos,
            Rotation rotation,
            MultiblockBlueprint.PreviewMode previewMode
    ) {
        if (dummy == null || blueprint == null || !"draconicevolution".equals(blueprint.modId())) {
            return;
        }
        String clsName = dummy.getClass().getName();
        try {
            if (clsName.endsWith("TileReactorStabilizer") || clsName.endsWith("TileReactorInjector")) {
                // 查找同蓝图内的 reactor_core 相对坐标，使所有稳定器与注入器在 3D 预览/投影中精确指向反应堆核心
                BlockPos corePos = null;
                List<MultiblockBlueprint.BlockEntry> entries =
                        (rotation == null || rotation == Rotation.NONE) ? blueprint.blocks() : blueprint.rotatedBlocks(rotation);
                for (MultiblockBlueprint.BlockEntry e : entries) {
                    ResourceLocation bid = BuiltInRegistries.BLOCK.getKey(e.state().getBlock());
                    if (bid != null && "draconicevolution".equals(bid.getNamespace()) && "reactor_core".equals(bid.getPath())) {
                        corePos = e.relPos();
                        break;
                    }
                }
                if (corePos != null && !corePos.equals(entryRelPos)) {
                    BlockPos delta = corePos.subtract(entryRelPos);
                    Direction dirToCore = Direction.getNearest(delta.getX(), delta.getY(), delta.getZ());
                    var facingField = dummy.getClass().getField("facing");
                    Object managed = facingField.get(dummy);
                    managed.getClass().getMethod("set", Enum.class).invoke(managed, dirToCore);
                }
            } else if (clsName.endsWith("TileReactorCore")) {
                if (previewMode == MultiblockBlueprint.PreviewMode.POWERED) {
                    var tempField = dummy.getClass().getField("temperature");
                    Object managedTemp = tempField.get(dummy);
                    managedTemp.getClass().getMethod("set", double.class).invoke(managedTemp, 6500.0);
                    var fuelField = dummy.getClass().getField("reactableFuel");
                    Object managedFuel = fuelField.get(dummy);
                    managedFuel.getClass().getMethod("set", double.class).invoke(managedFuel, 1000.0);
                }
            } else if (clsName.endsWith("TileEnergyCore") && blueprint.specialKind().startsWith("de_energy_core:")) {
                int tier = Integer.parseInt(blueprint.specialKind().substring("de_energy_core:".length()));
                var tierField = dummy.getClass().getField("tier");
                Object managedTier = tierField.get(dummy);
                managedTier.getClass().getMethod("set", int.class).invoke(managedTier, tier);
                if (previewMode == MultiblockBlueprint.PreviewMode.POWERED) {
                    var activeField = dummy.getClass().getField("active");
                    Object managedActive = activeField.get(dummy);
                    managedActive.getClass().getMethod("set", boolean.class).invoke(managedActive, true);
                }
            }
        } catch (Throwable ignored) {
            // ignore if Draconic Evolution internals differ
        }
    }

    /**
     * 计算并缓存沉浸工程多方块 {@code getStructure(level)} 原始非空气方块的最小坐标 {@code (minX, minY, minZ)}：
     * 用于将 IE 原生 {@code renderFormedStructure} 的原始模板坐标系精确对齐到规范化后的蓝图包围盒
     * {@code [0..sizeX, 0..sizeY, 0..sizeZ]}（解决 UnionMultiblock 如「挖掘机-斗轮」存在 1 格边界填充时的偏移）。
     */
    public static BlockPos computeIeStructureMin(Object ieMultiblock, ResourceLocation uniqueName, @Nullable Level level) {
        if (ieMultiblock == null || uniqueName == null || level == null) {
            return BlockPos.ZERO;
        }
        return IE_STRUCTURE_MIN_CACHE.computeIfAbsent(uniqueName, key -> {
            try {
                java.lang.reflect.Method getStruct = ieMultiblock.getClass().getMethod("getStructure", Level.class);
                Object res = getStruct.invoke(ieMultiblock, level);
                if (res instanceof List<?> list && !list.isEmpty()) {
                    int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
                    boolean found = false;
                    for (Object info : list) {
                        if (info instanceof net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo sbi
                                && sbi.state() != null && !sbi.state().isAir()) {
                            BlockPos p = sbi.pos();
                            if (p.getX() < minX) minX = p.getX();
                            if (p.getY() < minY) minY = p.getY();
                            if (p.getZ() < minZ) minZ = p.getZ();
                            found = true;
                        }
                    }
                    if (found) {
                        return new BlockPos(minX, minY, minZ);
                    }
                }
            } catch (Throwable ignored) {
                // default ZERO
            }
            return BlockPos.ZERO;
        });
    }

    private static VertexBuffer[] compileTexturedBlockVbos(
            List<MultiblockBlueprint.BlockEntry> entries,
            Map<BlockPos, BlockState> stateMap,
            int sizeY,
            MultiblockBlueprint.PreviewMode mode
    ) {
        Minecraft mc = Minecraft.getInstance();
        BlockRenderDispatcher dispatcher = mc.getBlockRenderer();
        ModelBlockRenderer modelRenderer = dispatcher.getModelRenderer();
        BlockPos tintAnchor = mc.player != null ? mc.player.blockPosition() : BlockPos.ZERO;
        BlueprintVirtualLevel virtualLevel = new BlueprintVirtualLevel(stateMap, 0, Math.max(16, sizeY + 2), mc.level, tintAnchor);
        RandomSource random = RandomSource.create(42L);
        PoseStack pose = new PoseStack();

        Map<BlockState, BakedModel> modelCache = new IdentityHashMap<>();

        int initCap = Math.min(6 * 1024 * 1024, Math.max(65536, entries.size() * 384));
        VertexBuffer solidVbo = null;
        VertexBuffer transVbo = null;

        try (ByteBufferBuilder solidBuf = new ByteBufferBuilder(initCap);
             ByteBufferBuilder transBuf = new ByteBufferBuilder(Math.max(32768, initCap / 3))) {
            BufferBuilder solidBuilder = new BufferBuilder(solidBuf, VertexFormat.Mode.QUADS, DefaultVertexFormat.BLOCK);
            BufferBuilder transBuilder = new BufferBuilder(transBuf, VertexFormat.Mode.QUADS, DefaultVertexFormat.BLOCK);
            FullBrightBlockConsumer solidConsumer = new FullBrightBlockConsumer(solidBuilder);
            FullBrightBlockConsumer transConsumer = new FullBrightBlockConsumer(transBuilder);

            ModelBlockRenderer.enableCaching();
            try {
                for (int i = 0; i < entries.size(); i++) {
                    MultiblockBlueprint.BlockEntry entry = entries.get(i);
                    BlockPos pos = entry.relPos();
                    BlockState state = entry.state();
                    BakedModel model = modelCache.computeIfAbsent(state, dispatcher::getBlockModel);
                    ModelData baseModelData = buildSpecialPreviewModelData(state, pos, stateMap, mode);
                    ModelData modelData = baseModelData;
                    try {
                        modelData = model.getModelData(virtualLevel, pos, state, baseModelData);
                    } catch (Throwable ignored) {
                        // fallback baseModelData
                    }

                    pose.pushPose();
                    pose.translate(pos.getX(), pos.getY(), pos.getZ());
                    try {
                        ChunkRenderTypeSet types = model.getRenderTypes(state, random, modelData);
                        if (types.isEmpty()) {
                            VertexConsumer target = state.canOcclude() ? solidConsumer : transConsumer;
                            modelRenderer.tesselateBlock(
                                    virtualLevel, model, state, pos, pose, target,
                                    true, random, state.getSeed(pos), OverlayTexture.NO_OVERLAY,
                                    modelData, null
                            );
                        } else {
                            for (RenderType rt : types) {
                                boolean isTrans = (rt == RenderType.translucent() || rt == RenderType.tripwire());
                                VertexConsumer target = isTrans ? transConsumer : solidConsumer;
                                modelRenderer.tesselateBlock(
                                        virtualLevel, model, state, pos, pose, target,
                                        true, random, state.getSeed(pos), OverlayTexture.NO_OVERLAY,
                                        modelData, rt
                                );
                            }
                        }
                    } catch (Throwable ignored) {
                        // skip broken special model
                    }
                    pose.popPose();
                }
            } finally {
                ModelBlockRenderer.clearCache();
            }

            MeshData solidMesh = solidBuilder.build();
            if (solidMesh != null) {
                solidVbo = new VertexBuffer(VertexBuffer.Usage.STATIC);
                solidVbo.bind();
                solidVbo.upload(solidMesh);
                VertexBuffer.unbind();
            }
            MeshData transMesh = transBuilder.build();
            if (transMesh != null) {
                transVbo = new VertexBuffer(VertexBuffer.Usage.STATIC);
                transVbo.bind();
                transVbo.upload(transMesh);
                VertexBuffer.unbind();
            }
        } catch (Throwable ignored) {
            // fallback null
        }
        return new VertexBuffer[]{solidVbo, transVbo};
    }

    private record FaceSpriteInfo(float u0, float v0, float u1, float v1, int r, int g, int b) {
    }

    private record CachedBlockFaces(FaceSpriteInfo[] byDir, boolean translucent) {
    }

    /**
     * 超巨型结构（>20,000 可见方块，如双星调度中枢）极速真实贴图 VBO：
     * 为每种唯一 BlockState 采样真实 6 面 TextureAtlasSprite 与染色，直接生成 BLOCK_ATLAS 贴图网格，
     * 既保持毫秒级编译与 60fps 流畅度，又彻底杜绝「纯色方块」失真！
     */
    /**
     * 为依赖自定义 {@link ModelData} 的成型动态模型注入精确预览数据：
     * - AE2 量子环 / AE2 更多机器「环子量」（{@code QuantumBaseBlock[formed=true]}）：
     *   按虚拟结构邻接关系构造 {@code QnbFormedState(adjacentBridges, isCorner, isPowered)}，
     *   修复 {@code QnbFormedBakedModel} 因缺少 {@code FORMED_STATE} 回退渲染为 9 块未连接量子环的问题！
     */
    private static ModelData buildSpecialPreviewModelData(
            BlockState state,
            BlockPos pos,
            Map<BlockPos, BlockState> stateMap,
            MultiblockBlueprint.PreviewMode mode
    ) {
        if (state.getBlock() instanceof appeng.block.qnb.QuantumBaseBlock
                && Boolean.TRUE.equals(state.getValue(appeng.block.qnb.QuantumBaseBlock.FORMED))) {
            java.util.EnumSet<Direction> adjacent = java.util.EnumSet.noneOf(Direction.class);
            for (Direction d : Direction.values()) {
                BlockState nb = stateMap.get(pos.relative(d));
                if (nb != null && nb.getBlock() instanceof appeng.block.qnb.QuantumBaseBlock) {
                    adjacent.add(d);
                }
            }
            boolean isCorner = adjacent.size() == 2;
            boolean isPowered = (mode == MultiblockBlueprint.PreviewMode.POWERED);
            return ModelData.builder()
                    .with(
                            appeng.blockentity.qnb.QuantumBridgeBlockEntity.FORMED_STATE,
                            new appeng.block.qnb.QnbFormedState(adjacent, isCorner, isPowered)
                    )
                    .build();
        }
        return ModelData.EMPTY;
    }

    private static VertexBuffer[] compileFastTexturedBlockVbos(
            List<MultiblockBlueprint.BlockEntry> entries,
            Map<BlockPos, BlockState> stateMap,
            int sizeY
    ) {
        Minecraft mc = Minecraft.getInstance();
        BlockRenderDispatcher dispatcher = mc.getBlockRenderer();
        BlockPos tintAnchor = mc.player != null ? mc.player.blockPosition() : BlockPos.ZERO;
        BlueprintVirtualLevel virtualLevel = new BlueprintVirtualLevel(stateMap, 0, Math.max(16, sizeY + 2), mc.level, tintAnchor);
        RandomSource random = RandomSource.create(42L);
        Map<BlockState, CachedBlockFaces> faceCache = new IdentityHashMap<>();

        VertexBuffer solidVbo = null;
        VertexBuffer transVbo = null;

        int cap = Math.min(10 * 1024 * 1024, Math.max(131072, entries.size() * 220));
        try (ByteBufferBuilder solidBuf = new ByteBufferBuilder(cap);
             ByteBufferBuilder transBuf = new ByteBufferBuilder(Math.max(65536, cap / 4))) {
            BufferBuilder solidBuilder = new BufferBuilder(solidBuf, VertexFormat.Mode.QUADS, DefaultVertexFormat.BLOCK);
            BufferBuilder transBuilder = new BufferBuilder(transBuf, VertexFormat.Mode.QUADS, DefaultVertexFormat.BLOCK);

            for (int i = 0; i < entries.size(); i++) {
                MultiblockBlueprint.BlockEntry entry = entries.get(i);
                BlockPos pos = entry.relPos();
                BlockState state = entry.state();
                CachedBlockFaces faces = faceCache.computeIfAbsent(state,
                        st -> resolveBlockFaces(mc, dispatcher, virtualLevel, pos, st, random));
                BufferBuilder target = faces.translucent ? transBuilder : solidBuilder;
                int a = faces.translucent ? 215 : 255;

                float x1 = pos.getX();
                float y1 = pos.getY();
                float z1 = pos.getZ();
                float x2 = x1 + 1.0F;
                float y2 = y1 + 1.0F;
                float z2 = z1 + 1.0F;

                if (shouldEmitFace(stateMap, pos, Direction.UP)) {
                    FaceSpriteInfo f = faces.byDir[Direction.UP.ordinal()];
                    emitTexturedQuad(target, x1, y2, z1, x1, y2, z2, x2, y2, z2, x2, y2, z1, f, a, 1.00F, 0F, 1F, 0F);
                }
                if (shouldEmitFace(stateMap, pos, Direction.DOWN)) {
                    FaceSpriteInfo f = faces.byDir[Direction.DOWN.ordinal()];
                    emitTexturedQuad(target, x1, y1, z1, x2, y1, z1, x2, y1, z2, x1, y1, z2, f, a, 0.65F, 0F, -1F, 0F);
                }
                if (shouldEmitFace(stateMap, pos, Direction.NORTH)) {
                    FaceSpriteInfo f = faces.byDir[Direction.NORTH.ordinal()];
                    emitTexturedQuad(target, x2, y2, z1, x2, y1, z1, x1, y1, z1, x1, y2, z1, f, a, 0.90F, 0F, 0F, -1F);
                }
                if (shouldEmitFace(stateMap, pos, Direction.SOUTH)) {
                    FaceSpriteInfo f = faces.byDir[Direction.SOUTH.ordinal()];
                    emitTexturedQuad(target, x1, y2, z2, x1, y1, z2, x2, y1, z2, x2, y2, z2, f, a, 0.90F, 0F, 0F, 1F);
                }
                if (shouldEmitFace(stateMap, pos, Direction.WEST)) {
                    FaceSpriteInfo f = faces.byDir[Direction.WEST.ordinal()];
                    emitTexturedQuad(target, x1, y2, z1, x1, y1, z1, x1, y1, z2, x1, y2, z2, f, a, 0.78F, -1F, 0F, 0F);
                }
                if (shouldEmitFace(stateMap, pos, Direction.EAST)) {
                    FaceSpriteInfo f = faces.byDir[Direction.EAST.ordinal()];
                    emitTexturedQuad(target, x2, y2, z2, x2, y1, z2, x2, y1, z1, x2, y2, z1, f, a, 0.78F, 1F, 0F, 0F);
                }
            }

            MeshData solidMesh = solidBuilder.build();
            if (solidMesh != null) {
                solidVbo = new VertexBuffer(VertexBuffer.Usage.STATIC);
                solidVbo.bind();
                solidVbo.upload(solidMesh);
                VertexBuffer.unbind();
            }
            MeshData transMesh = transBuilder.build();
            if (transMesh != null) {
                transVbo = new VertexBuffer(VertexBuffer.Usage.STATIC);
                transVbo.bind();
                transVbo.upload(transMesh);
                VertexBuffer.unbind();
            }
        } catch (Throwable ignored) {
            // fallback null
        }
        return new VertexBuffer[]{solidVbo, transVbo};
    }

    private static CachedBlockFaces resolveBlockFaces(
            Minecraft mc,
            BlockRenderDispatcher dispatcher,
            BlueprintVirtualLevel virtualLevel,
            BlockPos samplePos,
            BlockState state,
            RandomSource random
    ) {
        BakedModel model = dispatcher.getBlockModel(state);
        ModelData modelData = ModelData.EMPTY;
        try {
            modelData = model.getModelData(virtualLevel, samplePos, state, ModelData.EMPTY);
        } catch (Throwable ignored) {
            // fallback empty
        }
        ChunkRenderTypeSet types = model.getRenderTypes(state, random, modelData);
        boolean isTrans = (!state.canOcclude()) && (types.isEmpty() || types.contains(RenderType.translucent()));
        TextureAtlasSprite particle = model.getParticleIcon(modelData);

        FaceSpriteInfo[] byDir = new FaceSpriteInfo[6];
        for (Direction dir : Direction.values()) {
            BakedQuad found = findRepresentativeQuad(model, state, dir, random, modelData, types);
            TextureAtlasSprite sprite = found != null ? found.getSprite() : particle;
            int rgb = 0xFFFFFF;
            if (found != null && found.isTinted()) {
                try {
                    int tint = mc.getBlockColors().getColor(state, virtualLevel, samplePos, found.getTintIndex());
                    if (tint != -1) {
                        rgb = tint & 0xFFFFFF;
                    }
                } catch (Throwable ignored) {
                    // keep white
                }
            }
            byDir[dir.ordinal()] = new FaceSpriteInfo(
                    sprite.getU0(), sprite.getV0(), sprite.getU1(), sprite.getV1(),
                    (rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF
            );
        }
        return new CachedBlockFaces(byDir, isTrans);
    }

    @Nullable
    private static BakedQuad findRepresentativeQuad(
            BakedModel model, BlockState state, Direction dir, RandomSource random,
            ModelData modelData, ChunkRenderTypeSet types
    ) {
        for (RenderType rt : types) {
            List<BakedQuad> quads = model.getQuads(state, dir, random, modelData, rt);
            if (!quads.isEmpty()) {
                return quads.get(0);
            }
        }
        List<BakedQuad> direct = model.getQuads(state, dir, random, modelData, null);
        if (!direct.isEmpty()) {
            return direct.get(0);
        }
        for (RenderType rt : types) {
            List<BakedQuad> unculled = model.getQuads(state, null, random, modelData, rt);
            for (BakedQuad q : unculled) {
                if (q.getDirection() == dir) {
                    return q;
                }
            }
            if (!unculled.isEmpty()) {
                return unculled.get(0);
            }
        }
        return null;
    }

    private static void emitTexturedQuad(
            BufferBuilder vc,
            float x1, float y1, float z1,
            float x2, float y2, float z2,
            float x3, float y3, float z3,
            float x4, float y4, float z4,
            FaceSpriteInfo f,
            int a,
            float shade,
            float nx, float ny, float nz
    ) {
        int sr = Math.max(0, Math.min(255, Math.round(f.r * shade)));
        int sg = Math.max(0, Math.min(255, Math.round(f.g * shade)));
        int sb = Math.max(0, Math.min(255, Math.round(f.b * shade)));
        int lu = LightTexture.FULL_BRIGHT & 0xFFFF;
        int lv = (LightTexture.FULL_BRIGHT >> 16) & 0xFFFF;
        vc.addVertex(x1, y1, z1).setColor(sr, sg, sb, a).setUv(f.u0, f.v0).setUv2(lu, lv).setNormal(nx, ny, nz);
        vc.addVertex(x2, y2, z2).setColor(sr, sg, sb, a).setUv(f.u0, f.v1).setUv2(lu, lv).setNormal(nx, ny, nz);
        vc.addVertex(x3, y3, z3).setColor(sr, sg, sb, a).setUv(f.u1, f.v1).setUv2(lu, lv).setNormal(nx, ny, nz);
        vc.addVertex(x4, y4, z4).setColor(sr, sg, sb, a).setUv(f.u1, f.v0).setUv2(lu, lv).setNormal(nx, ny, nz);
    }

    private static boolean shouldEmitFace(Map<BlockPos, BlockState> stateMap, BlockPos pos, Direction dir) {
        BlockState neighbor = stateMap.get(pos.relative(dir));
        if (neighbor == null || neighbor.isAir()) {
            return true;
        }
        return !neighbor.canOcclude();
    }

    private static void emitColoredQuad(
            VertexConsumer vc,
            float x1, float y1, float z1,
            float x2, float y2, float z2,
            float x3, float y3, float z3,
            float x4, float y4, float z4,
            int r, int g, int b, int a,
            float shade
    ) {
        int sr = Math.max(0, Math.min(255, Math.round(r * shade)));
        int sg = Math.max(0, Math.min(255, Math.round(g * shade)));
        int sb = Math.max(0, Math.min(255, Math.round(b * shade)));
        vc.addVertex(x1, y1, z1).setColor(sr, sg, sb, a);
        vc.addVertex(x2, y2, z2).setColor(sr, sg, sb, a);
        vc.addVertex(x3, y3, z3).setColor(sr, sg, sb, a);
        vc.addVertex(x4, y4, z4).setColor(sr, sg, sb, a);
    }

    @Nullable
    private static VertexBuffer compileGvtEnergyCoreVbo(
            MultiblockBlueprint bp,
            MultiblockBlueprint.PreviewMode mode,
            Rotation rotation
    ) {
        if (mode == MultiblockBlueprint.PreviewMode.BEFORE_BUILD) {
            return null;
        }
        String kind = bp.specialKind();
        if (!"ae2_gvt_fusion".equals(kind) && !"ae2_gvt_hub".equals(kind)) {
            return null;
        }
        Rotation rot = rotation != null ? rotation : Rotation.NONE;
        boolean powered = (mode == MultiblockBlueprint.PreviewMode.POWERED);
        try (ByteBufferBuilder byteBuf = new ByteBufferBuilder(65536)) {
            BufferBuilder builder = new BufferBuilder(byteBuf, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
            int rx = bp.rotatedSizeX(rot);
            int rz = bp.rotatedSizeZ(rot);
            float cx = rx * 0.5F;
            float cy = bp.sizeY() * 0.5F;
            float cz = rz * 0.5F;

            if ("ae2_gvt_fusion".equals(kind)) {
                float rInner = powered ? 1.85F : 1.35F;
                float rOuter = powered ? 2.55F : 1.95F;
                addOctaSphere(builder, cx, cy, cz, rInner, 255, powered ? 250 : 215, powered ? 210 : 140, 245);
                addOctaSphere(builder, cx, cy, cz, rOuter, powered ? 110 : 90, powered ? 220 : 180, 255, powered ? 140 : 90);
                addRing(builder, cx, cy, cz, rOuter * 1.18F, 0.24F, 180, 240, 255, powered ? 210 : 130);
            } else {
                float span = bp.sizeX() * 0.24F;
                float rad = Math.max(5.0F, bp.sizeX() * 0.088F);
                float dx = switch (rot) {
                    case NONE -> span;
                    case CLOCKWISE_180 -> -span;
                    default -> 0.0F;
                };
                float dz = switch (rot) {
                    case CLOCKWISE_90 -> span;
                    case COUNTERCLOCKWISE_90 -> -span;
                    default -> 0.0F;
                };
                float bx = cx - dx, bz = cz - dz;
                float wx = cx + dx, wz = cz + dz;

                addOctaSphere(builder, bx, cy, bz, rad, 16, 10, 28, 250);
                addOctaSphere(builder, bx, cy, bz, rad * 1.38F, 175, 110, 255, powered ? 170 : 110);
                addRing(builder, bx, cy, bz, rad * 1.95F, rad * 0.26F, 200, 145, 255, powered ? 210 : 135);

                addOctaSphere(builder, wx, cy, wz, rad, 255, 255, 255, 255);
                addOctaSphere(builder, wx, cy, wz, rad * 1.42F, 150, 230, 255, powered ? 175 : 115);
                addRing(builder, wx, cy, wz, rad * 1.95F, rad * 0.26F, 180, 245, 255, powered ? 220 : 145);

                float bw = Math.max(2.2F, rad * (powered ? 0.42F : 0.28F));
                float minX = Math.min(bx, wx) - (dx == 0.0F ? bw : 0.0F);
                float maxX = Math.max(bx, wx) + (dx == 0.0F ? bw : 0.0F);
                float minZ = Math.min(bz, wz) - (dz == 0.0F ? bw : 0.0F);
                float maxZ = Math.max(bz, wz) + (dz == 0.0F ? bw : 0.0F);
                emitBox(builder, minX, cy - bw, minZ, maxX, cy + bw, maxZ, 225, 245, 255, powered ? 205 : 135);
            }
            MeshData data = builder.build();
            if (data == null) return null;
            VertexBuffer vbo = new VertexBuffer(VertexBuffer.Usage.STATIC);
            vbo.bind();
            vbo.upload(data);
            VertexBuffer.unbind();
            return vbo;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void addOctaSphere(VertexConsumer vc, float cx, float cy, float cz, float r, int cr, int cg, int cb, int ca) {
        int stacks = 10;
        int slices = 16;
        for (int i = 0; i < stacks; i++) {
            double lat0 = Math.PI * (-0.5 + (double) i / stacks);
            double lat1 = Math.PI * (-0.5 + (double) (i + 1) / stacks);
            float y0 = (float) Math.sin(lat0) * r;
            float r0 = (float) Math.cos(lat0) * r;
            float y1 = (float) Math.sin(lat1) * r;
            float r1 = (float) Math.cos(lat1) * r;
            for (int j = 0; j < slices; j++) {
                double lon0 = 2.0 * Math.PI * j / slices;
                double lon1 = 2.0 * Math.PI * (j + 1) / slices;
                float c0 = (float) Math.cos(lon0), s0 = (float) Math.sin(lon0);
                float c1 = (float) Math.cos(lon1), s1 = (float) Math.sin(lon1);
                vc.addVertex(cx + r0 * c0, cy + y0, cz + r0 * s0).setColor(cr, cg, cb, ca);
                vc.addVertex(cx + r0 * c1, cy + y0, cz + r0 * s1).setColor(cr, cg, cb, ca);
                vc.addVertex(cx + r1 * c1, cy + y1, cz + r1 * s1).setColor(cr, cg, cb, ca);
                vc.addVertex(cx + r1 * c0, cy + y1, cz + r1 * s0).setColor(cr, cg, cb, ca);
            }
        }
    }

    private static void addRing(VertexConsumer vc, float cx, float cy, float cz, float radius, float halfWidth, int r, int g, int b, int a) {
        int segs = 24;
        float rIn = Math.max(0.1F, radius - halfWidth);
        float rOut = radius + halfWidth;
        for (int i = 0; i < segs; i++) {
            double a0 = 2.0 * Math.PI * i / segs;
            double a1 = 2.0 * Math.PI * (i + 1) / segs;
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
            vc.addVertex(cx + rIn * c0, cy, cz + rIn * s0).setColor(r, g, b, a);
            vc.addVertex(cx + rOut * c0, cy, cz + rOut * s0).setColor(r, g, b, a);
            vc.addVertex(cx + rOut * c1, cy, cz + rOut * s1).setColor(r, g, b, a);
            vc.addVertex(cx + rIn * c1, cy, cz + rIn * s1).setColor(r, g, b, a);
        }
    }

    private static void emitBox(VertexConsumer vc, float x1, float y1, float z1, float x2, float y2, float z2,
                                int r, int g, int b, int a) {
        emitColoredQuad(vc, x1, y2, z1, x1, y2, z2, x2, y2, z2, x2, y2, z1, r, g, b, a, 1.0F);
        emitColoredQuad(vc, x1, y1, z1, x2, y1, z1, x2, y1, z2, x1, y1, z2, r, g, b, a, 0.9F);
        emitColoredQuad(vc, x1, y1, z1, x1, y2, z1, x2, y2, z1, x2, y1, z1, r, g, b, a, 0.95F);
        emitColoredQuad(vc, x1, y1, z2, x2, y1, z2, x2, y2, z2, x1, y2, z2, r, g, b, a, 0.95F);
        emitColoredQuad(vc, x1, y1, z1, x1, y1, z2, x1, y2, z2, x1, y2, z1, r, g, b, a, 0.9F);
        emitColoredQuad(vc, x2, y1, z1, x2, y2, z1, x2, y2, z2, x2, y1, z2, r, g, b, a, 0.9F);
    }

    private static final class FullBrightBlockConsumer implements VertexConsumer {
        private final VertexConsumer delegate;

        FullBrightBlockConsumer(VertexConsumer delegate) {
            this.delegate = delegate;
        }

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            this.delegate.addVertex(x, y, z);
            return this;
        }

        @Override
        public void addVertex(
                float x, float y, float z,
                int color, float u, float v,
                int packedOverlay, int packedLight,
                float normalX, float normalY, float normalZ
        ) {
            this.delegate.addVertex(x, y, z, color, u, v, packedOverlay, LightTexture.FULL_BRIGHT, normalX, normalY, normalZ);
        }

        @Override
        public VertexConsumer setColor(int red, int green, int blue, int alpha) {
            this.delegate.setColor(red, green, blue, alpha);
            return this;
        }

        @Override
        public VertexConsumer setUv(float u, float v) {
            this.delegate.setUv(u, v);
            return this;
        }

        @Override
        public VertexConsumer setUv1(int u, int v) {
            this.delegate.setUv1(u, v);
            return this;
        }

        @Override
        public VertexConsumer setUv2(int u, int v) {
            this.delegate.setUv2(LightTexture.FULL_BRIGHT & 0xFFFF, (LightTexture.FULL_BRIGHT >> 16) & 0xFFFF);
            return this;
        }

        @Override
        public VertexConsumer setNormal(float normalX, float normalY, float normalZ) {
            this.delegate.setNormal(normalX, normalY, normalZ);
            return this;
        }
    }
}
