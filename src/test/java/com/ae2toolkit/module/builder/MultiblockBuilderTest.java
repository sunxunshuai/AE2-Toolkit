package com.ae2toolkit.module.builder;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ae2toolkit.api.Ae2ToolkitApi;
import com.ae2toolkit.client.render.MultiblockProjectionManager;
import com.ae2toolkit.client.screen.DiagnosticTheme;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Rotation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MultiblockBuilderTest {

    @Test
    void modNamesResolveToChinese() {
        assertEquals("应用能源2", MultiblockCatalog.resolveModDisplayName("ae2"));
        assertEquals("奥瑞科技", MultiblockCatalog.resolveModDisplayName("oritech"));
        assertEquals("沉浸工程", MultiblockCatalog.resolveModDisplayName("immersiveengineering"));
        assertEquals("通用机械", MultiblockCatalog.resolveModDisplayName("mekanism"));
        assertEquals("AE2 轮椅", MultiblockCatalog.resolveModDisplayName("ae2_lunyi"));
        assertEquals("龙之进化", MultiblockCatalog.resolveModDisplayName("draconicevolution"));
        assertEquals("神秘学", MultiblockCatalog.resolveModDisplayName("occultism"));
        assertEquals("扩展AE", MultiblockCatalog.resolveModDisplayName("extendedae"));
        assertEquals("万象构序：超限", MultiblockCatalog.resolveModDisplayName("molecularmanipulator"));
        assertEquals("AE2 引力科技", MultiblockCatalog.resolveModDisplayName("ae2_gvt"));
        assertEquals("AE2 闪电科技", MultiblockCatalog.resolveModDisplayName("ae2lt"));
        assertEquals("AE2 更多机器", MultiblockCatalog.resolveModDisplayName("ae2mm"));
        assertEquals("AE2 时空科技", MultiblockCatalog.resolveModDisplayName("ae2ts"));
        assertEquals("未知模组", MultiblockCatalog.resolveModDisplayName(""));
    }

    @Test
    void blueprintConfigParamsClampAndStepCorrectly() {
        var sizeDef = BlueprintConfig.ParamDef.intRange("size", "边长", 5, 3, 7, 1);
        var tierDef = BlueprintConfig.ParamDef.choice("tier", "等级", 0, List.of("L4", "L6", "L9"));
        var toggleDef = BlueprintConfig.ParamDef.toggle("item_in", "物品输入口", true);

        assertEquals(3, sizeDef.clampValue(1));
        assertEquals(7, sizeDef.clampValue(99));
        assertEquals(6, sizeDef.stepValue(5, 1));
        assertEquals(2, tierDef.stepValue(0, -1)); // wrap-around
        assertEquals("L9", tierDef.formatValue(2));
        assertEquals("开", toggleDef.formatValue(1));
        assertEquals("关", toggleDef.formatValue(0));

        var schema = List.of(sizeDef, tierDef, toggleDef);
        var norm = BlueprintConfig.normalize(schema, java.util.Map.of("size", 99, "tier", 1));
        assertEquals(7, norm.get("size"));
        assertEquals(1, norm.get("tier"));
        assertEquals(1, norm.get("item_in"));
        String summary = BlueprintConfig.summarize(schema, norm);
        assertTrue(summary.contains("边长:7") && summary.contains("等级:L6") && summary.contains("物品输入口:开"));
    }

    @Test
    void relativeRotationKeepsCoordinatesInsideRotatedBounds() {
        int sx = 5;
        int sy = 4;
        int sz = 3;
        BlockPos[] samplePoints = {
                new BlockPos(0, 0, 0),
                new BlockPos(4, 0, 0),
                new BlockPos(0, 3, 2),
                new BlockPos(2, 1, 1),
                new BlockPos(4, 3, 2)
        };
        for (Rotation rot : Rotation.values()) {
            int rotSx = (rot == Rotation.CLOCKWISE_90 || rot == Rotation.COUNTERCLOCKWISE_90) ? sz : sx;
            int rotSz = (rot == Rotation.CLOCKWISE_90 || rot == Rotation.COUNTERCLOCKWISE_90) ? sx : sz;
            for (BlockPos p : samplePoints) {
                BlockPos r = MultiblockBlueprint.rotateRelPos(p, sx, sz, rot);
                assertTrue(r.getX() >= 0 && r.getX() < rotSx, "x out of bounds for " + rot + ": " + r);
                assertEquals(p.getY(), r.getY(), "y must stay unchanged");
                assertTrue(r.getZ() >= 0 && r.getZ() < rotSz, "z out of bounds for " + rot + ": " + r);
            }
        }
        // 四次顺时针 90° 旋转必须回到原点
        BlockPos start = new BlockPos(1, 2, 0);
        BlockPos cur = start;
        int curSx = sx;
        int curSz = sz;
        for (int i = 0; i < 4; i++) {
            cur = MultiblockBlueprint.rotateRelPos(cur, curSx, curSz, Rotation.CLOCKWISE_90);
            int tmp = curSx;
            curSx = curSz;
            curSz = tmp;
        }
        assertEquals(start, cur);
    }

    @Test
    void projectionManagerNudgeOriginAndClearWorkCleanly() {
        MultiblockBlueprint emptyBp = new MultiblockBlueprint(
                ResourceLocation.fromNamespaceAndPath("ae2toolkit", "test_mb"),
                "ae2toolkit", "测试模组", "测试多方块", null, List.of()
        );
        MultiblockProjectionManager mgr = MultiblockProjectionManager.getInstance();
        mgr.project(emptyBp, ResourceLocation.fromNamespaceAndPath("minecraft", "overworld"),
                new BlockPos(10, 64, -5), Rotation.NONE, -1, MultiblockBlueprint.PreviewMode.AFTER_BUILD);
        assertTrue(mgr.isActive());
        assertEquals(MultiblockBlueprint.PreviewMode.AFTER_BUILD, mgr.getPreviewMode());
        mgr.setPreviewMode(MultiblockBlueprint.PreviewMode.POWERED);
        assertEquals(MultiblockBlueprint.PreviewMode.POWERED, mgr.getPreviewMode());
        assertEquals(new BlockPos(11, 64, -5), mgr.nudgeOrigin(1, 0, 0));
        assertEquals(new BlockPos(11, 69, -5), mgr.nudgeOrigin(0, 5, 0));
        assertEquals(new BlockPos(11, 69, -6), mgr.nudgeOrigin(0, 0, -1));
        mgr.rotateClockwise();
        assertEquals(Rotation.CLOCKWISE_90, mgr.getActiveRotation());
        mgr.invalidateMesh();
        assertTrue(mgr.isActive());
        mgr.clear();
        assertFalse(mgr.isActive());
        assertNull(mgr.nudgeOrigin(1, 0, 0));
    }

    @Test
    void itemModelsAreValid3DModelsWithTextures() throws Exception {
        Set<Double> allowedAngles = Set.of(-45.0, -22.5, 0.0, 22.5, 45.0);
        // 1. 校验动态包装模型 multiblock_builder.json（BEWLR 手持动画入口）
        try (InputStream is = MultiblockBuilderTest.class.getResourceAsStream("/assets/ae2toolkit/models/item/multiblock_builder.json")) {
            assertNotNull(is);
            JsonObject root = JsonParser.parseReader(new InputStreamReader(is, StandardCharsets.UTF_8)).getAsJsonObject();
            assertEquals("minecraft:builtin/entity", root.get("parent").getAsString());
            assertEquals("side", root.get("gui_light").getAsString());
            JsonObject display = root.getAsJsonObject("display");
            assertNotNull(display);
            assertTrue(display.has("gui") && display.has("firstperson_righthand") && display.has("thirdperson_righthand"));
            // 校验左右手持旋转符号一致（Minecraft ItemTransform.apply 内部会自动对左手镜像取反，禁止 JSON 预取反导致双负号）
            assertEquals(
                    display.getAsJsonObject("firstperson_righthand").getAsJsonArray("rotation"),
                    display.getAsJsonObject("firstperson_lefthand").getAsJsonArray("rotation"),
                    "firstperson_lefthand must match righthand rotation signs so MC mirrors symmetrically"
            );
            assertEquals(
                    display.getAsJsonObject("thirdperson_righthand").getAsJsonArray("rotation"),
                    display.getAsJsonObject("thirdperson_lefthand").getAsJsonArray("rotation"),
                    "thirdperson_lefthand must match righthand rotation signs so MC mirrors symmetrically"
            );
        }

        // 2. 校验全部 3D 几何子模型与纹理（含加长手柄校验）
        for (String modelName : List.of("diagnostic_tool", "multiblock_builder_base", "multiblock_builder_holo")) {
            String modelPath = "/assets/ae2toolkit/models/item/" + modelName + ".json";
            try (InputStream is = MultiblockBuilderTest.class.getResourceAsStream(modelPath)) {
                assertNotNull(is, "Missing item model: " + modelPath);
                JsonObject root = JsonParser.parseReader(new InputStreamReader(is, StandardCharsets.UTF_8)).getAsJsonObject();
                assertEquals("side", root.get("gui_light").getAsString(), modelName + " must use 3D side GUI lighting");
                JsonObject textures = root.getAsJsonObject("textures");
                assertNotNull(textures, modelName + " must declare textures");
                for (var entry : textures.entrySet()) {
                    String ref = entry.getValue().getAsString();
                    assertTrue(ref.startsWith("ae2toolkit:item/"), "Unexpected texture ref: " + ref);
                    String pngPath = "/assets/ae2toolkit/textures/" + ref.substring("ae2toolkit:".length()) + ".png";
                    try (InputStream png = MultiblockBuilderTest.class.getResourceAsStream(pngPath)) {
                        assertNotNull(png, "Missing texture PNG: " + pngPath);
                        byte[] header = png.readNBytes(4);
                        assertEquals((byte) 0x89, header[0]);
                        assertEquals((byte) 'P', header[1]);
                        assertEquals((byte) 'N', header[2]);
                        assertEquals((byte) 'G', header[3]);
                    }
                }
                JsonArray elements = root.getAsJsonArray("elements");
                assertNotNull(elements, modelName + " must have 3D elements");
                assertTrue(elements.size() >= 10, modelName + " should have detailed 3D cuboid elements");
                double minY = Double.MAX_VALUE;
                for (JsonElement elemEl : elements) {
                    JsonObject elem = elemEl.getAsJsonObject();
                    JsonArray from = elem.getAsJsonArray("from");
                    JsonArray to = elem.getAsJsonArray("to");
                    minY = Math.min(minY, from.get(1).getAsDouble());
                    for (int i = 0; i < 3; i++) {
                        double a = from.get(i).getAsDouble();
                        double b = to.get(i).getAsDouble();
                        assertTrue(a >= -16.0 && a <= 32.0 && b >= -16.0 && b <= 32.0,
                                modelName + " element out of Minecraft [-16,32] bounds");
                        assertTrue(b >= a, modelName + " element to < from");
                    }
                    if (elem.has("rotation")) {
                        double angle = elem.getAsJsonObject("rotation").get("angle").getAsDouble();
                        assertTrue(allowedAngles.contains(angle), "Invalid MC rotation angle: " + angle);
                    }
                    JsonObject faces = elem.getAsJsonObject("faces");
                    assertNotNull(faces);
                    for (var fe : faces.entrySet()) {
                        JsonArray uv = fe.getValue().getAsJsonObject().getAsJsonArray("uv");
                        assertEquals(4, uv.size());
                        for (int i = 0; i < 4; i++) {
                            double v = uv.get(i).getAsDouble();
                            assertTrue(v >= 0.0 && v <= 16.0, "UV out of [0,16]: " + v);
                        }
                    }
                }
                if ("multiblock_builder_base".equals(modelName)) {
                    assertTrue(minY <= -8.0, "multiblock_builder_base must have further-elongated handle extending to y <= -8.0");
                }
            }
        }
    }

    @Test
    void builderRecipeUsesLogsAndSticks() throws Exception {
        try (InputStream is = MultiblockBuilderTest.class.getResourceAsStream("/data/ae2toolkit/recipe/multiblock_builder.json")) {
            assertNotNull(is, "Missing multiblock_builder recipe");
            JsonObject root = JsonParser.parseReader(new InputStreamReader(is, StandardCharsets.UTF_8)).getAsJsonObject();
            JsonObject key = root.getAsJsonObject("key");
            assertEquals("minecraft:logs", key.getAsJsonObject("L").get("tag").getAsString());
            assertEquals("minecraft:stick", key.getAsJsonObject("S").get("item").getAsString());
        }
    }

    @Test
    void dismantleScannerDistinguishesMultiblocksFromVanillaTerrain() {
        assertTrue(MultiblockDismantleScanner.isKnownControllerlessMultiblockBlock(
                ResourceLocation.fromNamespaceAndPath("ae2", "crafting_storage_64k")));
        assertTrue(MultiblockDismantleScanner.isKnownControllerlessMultiblockBlock(
                ResourceLocation.fromNamespaceAndPath("ae2", "quantum_link")));
        assertTrue(MultiblockDismantleScanner.isKnownControllerlessMultiblockBlock(
                ResourceLocation.fromNamespaceAndPath("advanced_ae", "quantum_structure")));
        assertFalse(MultiblockDismantleScanner.isKnownControllerlessMultiblockBlock(
                ResourceLocation.fromNamespaceAndPath("minecraft", "stone")));
    }

    @Test
    void allUiThemesApplyAndCycleCleanly() {
        DiagnosticTheme.UiTheme initial = DiagnosticTheme.getCurrentTheme();
        try {
            assertEquals(6, DiagnosticTheme.UiTheme.values().length);
            for (DiagnosticTheme.UiTheme theme : DiagnosticTheme.UiTheme.values()) {
                DiagnosticTheme.applyTheme(theme);
                assertEquals(theme, DiagnosticTheme.getCurrentTheme());
                assertEquals(theme, DiagnosticTheme.UiTheme.byId(theme.id()));
                assertNotEquals(DiagnosticTheme.BG_PANEL, DiagnosticTheme.TEXT_PRIMARY,
                        "Panel background and primary text must contrast in theme " + theme.id());
            }
            DiagnosticTheme.applyTheme(DiagnosticTheme.UiTheme.OBSIDIAN_MONO);
            assertEquals(DiagnosticTheme.UiTheme.FROST_LIGHT, DiagnosticTheme.cycleTheme(1));
            assertEquals(DiagnosticTheme.UiTheme.OBSIDIAN_MONO, DiagnosticTheme.cycleTheme(-1));
            assertEquals(DiagnosticTheme.UiTheme.OBSIDIAN_MONO, DiagnosticTheme.UiTheme.byId("nonexistent_theme"));
        } finally {
            DiagnosticTheme.applyTheme(initial);
        }
    }

    @Test
    void wirelessCompatHelpersDegradeSafelyWithoutOptionalMods() {
        assertFalse(Ae2LtFrequencyCardCompat.isLoaded());
        assertFalse(LunyiScepterAeCompat.isLoaded());
        assertEquals(0, Ae2LtFrequencyCardCompat.tryAutoConnectPlacedBlocks(null, null, null, List.of(), List.of()));
        assertEquals(0, LunyiScepterAeCompat.tryAutoConnectPlacedAeBlocks(null, null, null, List.of(), List.of()));
    }

    @Test
    void publicApiHooksRegisterAndClearSafely() {
        Ae2ToolkitApi.clearAllForTesting();
        try {
            Ae2ToolkitApi.MultiblockBlueprintProvider bpProvider = (lvl, sink) -> {};
            Ae2ToolkitApi.BlockReplacementProvider palProvider = (bp, blk) -> List.of();
            Ae2ToolkitApi.PreviewStateTransformer previewTransformer = (st, mode) -> st;
            Ae2ToolkitApi.PreBuildValidator preBuildValidator = (lvl, pl, tool, bp, orig, rot) -> Ae2ToolkitApi.ValidationResult.allow();
            Ae2ToolkitApi.RequiredToolRule requiredToolRule = bp -> java.util.Optional.empty();
            Ae2ToolkitApi.WirelessAutoConnectHandler wirelessHandler = (lvl, pl, tool, bp, placed, all) -> 0;
            Ae2ToolkitApi.PostBuildHook postHook = (lvl, pl, tool, bp, orig, rot, placed, all) -> {};
            Ae2ToolkitApi.DismantleHook dismantleHook = new Ae2ToolkitApi.DismantleHook() {};
            Ae2ToolkitApi.MultiblockDiagnosticProvider diagProvider = (be, sec) -> java.util.Optional.empty();
            Ae2ToolkitApi.MachineDetailContributor contrib = (lvl, pos, be, mb, lines, secs) -> {};
            com.ae2toolkit.module.craft.StuckRule customStuckRule = new com.ae2toolkit.module.craft.StuckRule() {
                @Override
                public String id() {
                    return "test_custom_rule";
                }

                @Override
                public java.util.Optional<com.ae2toolkit.module.craft.Finding> check(com.ae2toolkit.module.craft.StuckContext ctx) {
                    return java.util.Optional.empty();
                }
            };

            Ae2ToolkitApi.registerMultiblockProvider(bpProvider);
            Ae2ToolkitApi.registerConfigurableMultiblock(
                    ResourceLocation.fromNamespaceAndPath("testmod", "param_machine"),
                    List.of(BlueprintConfig.ParamDef.intRange("size", "Size", 3, 1, 5, 1)),
                    cfg -> null
            );
            Ae2ToolkitApi.registerReplacementPaletteProvider(palProvider);
            Ae2ToolkitApi.registerBlockStatePreviewTransformer(previewTransformer);
            Ae2ToolkitApi.registerPreBuildValidator(preBuildValidator);
            Ae2ToolkitApi.registerRequiredToolRule(requiredToolRule);
            Ae2ToolkitApi.registerWirelessAutoConnectHandler(wirelessHandler);
            Ae2ToolkitApi.registerPostBuildHook(postHook);
            Ae2ToolkitApi.registerDismantleHook(dismantleHook);
            Ae2ToolkitApi.registerMultiblockDiagnosticProvider(diagProvider);
            Ae2ToolkitApi.registerMachineDetailContributor(contrib);
            Ae2ToolkitApi.registerCraftingStuckRule(customStuckRule);

            assertEquals(1, Ae2ToolkitApi.getBlueprintProviders().size());
            assertEquals(1, Ae2ToolkitApi.getConfigurableBlueprints().size());
            assertEquals(1, Ae2ToolkitApi.getReplacementProviders().size());
            assertEquals(1, Ae2ToolkitApi.getPreviewTransformers().size());
            assertEquals(1, Ae2ToolkitApi.getPreBuildValidators().size());
            assertEquals(1, Ae2ToolkitApi.getRequiredToolRules().size());
            assertEquals(1, Ae2ToolkitApi.getWirelessAutoConnectHandlers().size());
            assertEquals(1, Ae2ToolkitApi.getPostBuildHooks().size());
            assertEquals(1, Ae2ToolkitApi.getDismantleHooks().size());
            assertEquals(1, Ae2ToolkitApi.getDiagnosticProviders().size());
            assertEquals(1, Ae2ToolkitApi.getDetailContributors().size());
            assertTrue(com.ae2toolkit.module.craft.StuckAnalyzer.getInstance().getRules().contains(customStuckRule));
            assertFalse(Ae2ToolkitApi.ValidationResult.deny("denied").allowed());
            assertTrue(Ae2ToolkitApi.ValidationResult.allow().allowed());
        } finally {
            Ae2ToolkitApi.clearAllForTesting();
        }
        assertTrue(Ae2ToolkitApi.getBlueprintProviders().isEmpty());
        assertTrue(Ae2ToolkitApi.getConfigurableBlueprints().isEmpty());
        assertTrue(Ae2ToolkitApi.getPreBuildValidators().isEmpty());
        assertTrue(Ae2ToolkitApi.getDismantleHooks().isEmpty());
        assertEquals(11, com.ae2toolkit.module.craft.StuckAnalyzer.getInstance().getRules().size());
    }

    @Test
    void layerModeFiltersAllSingleAndCumulativeCorrectly() {
        var all = com.ae2toolkit.client.render.BlueprintMeshCompiler.LayerMode.ALL;
        var single = com.ae2toolkit.client.render.BlueprintMeshCompiler.LayerMode.SINGLE;
        var cum = com.ae2toolkit.client.render.BlueprintMeshCompiler.LayerMode.CUMULATIVE;

        assertTrue(all.matches(0, 0));
        assertTrue(all.matches(5, 2));

        assertFalse(single.matches(0, 2));
        assertTrue(single.matches(2, 2));
        assertFalse(single.matches(3, 2));

        assertTrue(cum.matches(0, 2));
        assertTrue(cum.matches(1, 2));
        assertTrue(cum.matches(2, 2));
        assertFalse(cum.matches(3, 2));
    }

    @Test
    void projectionOpacityClampsAndUpdatesCleanly() {
        int prev = com.ae2toolkit.config.Ae2ToolkitClientConfig.getProjectionOpacity();
        try {
            assertEquals(10, com.ae2toolkit.config.Ae2ToolkitClientConfig.clampOpacity(-5));
            assertEquals(100, com.ae2toolkit.config.Ae2ToolkitClientConfig.clampOpacity(150));
            com.ae2toolkit.config.Ae2ToolkitClientConfig.setProjectionOpacity(60);
            assertEquals(60, com.ae2toolkit.config.Ae2ToolkitClientConfig.getProjectionOpacity());

            com.ae2toolkit.config.Ae2ToolkitClientConfig.setAutoClearProjectionOnBuild(false);
            assertFalse(com.ae2toolkit.config.Ae2ToolkitClientConfig.isAutoClearProjectionOnBuild());
            com.ae2toolkit.config.Ae2ToolkitClientConfig.setProjectionHudPosition(0.25, 0.75);
            assertEquals(0.25, com.ae2toolkit.config.Ae2ToolkitClientConfig.getProjectionHudXRatio(), 1e-6);
            assertEquals(0.75, com.ae2toolkit.config.Ae2ToolkitClientConfig.getProjectionHudYRatio(), 1e-6);
            com.ae2toolkit.config.Ae2ToolkitClientConfig.setProjectionHudPosition(-2.0, 5.0);
            assertEquals(0.0, com.ae2toolkit.config.Ae2ToolkitClientConfig.getProjectionHudXRatio(), 1e-6);
            assertEquals(1.0, com.ae2toolkit.config.Ae2ToolkitClientConfig.getProjectionHudYRatio(), 1e-6);

            com.ae2toolkit.config.Ae2ToolkitClientConfig.resetAllToDefaults();
            assertTrue(com.ae2toolkit.config.Ae2ToolkitClientConfig.isAutoClearProjectionOnBuild());
            assertEquals(com.ae2toolkit.config.Ae2ToolkitClientConfig.DEFAULT_HUD_X_RATIO,
                    com.ae2toolkit.config.Ae2ToolkitClientConfig.getProjectionHudXRatio(), 1e-6);
        } finally {
            com.ae2toolkit.config.Ae2ToolkitClientConfig.resetAllToDefaults();
            com.ae2toolkit.config.Ae2ToolkitClientConfig.setProjectionOpacity(prev);
        }
    }
}
