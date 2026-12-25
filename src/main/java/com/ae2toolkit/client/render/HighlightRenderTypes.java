package com.ae2toolkit.client.render;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.OptionalDouble;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.inventory.InventoryMenu;

/**
 * 世界高亮与路径连线专用的自定义 RenderType（参考 AE2 OverlayRenderType，兼容 Iris / Sodium）。
 * 仅限客户端使用。
 */
public final class HighlightRenderTypes extends RenderType {
    private static final int BUFFER_SIZE = 65536;
    private static final LineStateShard LINE_WIDTH_VISIBLE = new LineStateShard(OptionalDouble.of(3.0));
    private static final LineStateShard LINE_WIDTH_OCCLUDED = new LineStateShard(OptionalDouble.of(2.0));

    private static RenderType lineVisible;
    private static RenderType lineOccluded;
    private static RenderType faceOverlay;
    private static RenderType itemHoloEmissive;

    private HighlightRenderTypes(
            String name,
            VertexFormat format,
            VertexFormat.Mode mode,
            int bufferSize,
            boolean affectsCrumbling,
            boolean sortOnUpload,
            Runnable setupState,
            Runnable clearState
    ) {
        super(name, format, mode, bufferSize, affectsCrumbling, sortOnUpload, setupState, clearState);
    }

    /**
     * 正常可见线段（深度测试 LEQUAL，线宽 3.0，写入颜色与深度）。
     */
    public static RenderType getLineVisible() {
        if (lineVisible == null) {
            lineVisible = create(
                    "ae2toolkit_highlight_line_visible",
                    DefaultVertexFormat.POSITION_COLOR_NORMAL,
                    VertexFormat.Mode.LINES,
                    BUFFER_SIZE,
                    false,
                    false,
                    CompositeState.builder()
                            .setLineState(LINE_WIDTH_VISIBLE)
                            .setTransparencyState(TRANSLUCENT_TRANSPARENCY)
                            .setTextureState(NO_TEXTURE)
                            .setDepthTestState(LEQUAL_DEPTH_TEST)
                            .setCullState(NO_CULL)
                            .setLightmapState(NO_LIGHTMAP)
                            .setWriteMaskState(COLOR_DEPTH_WRITE)
                            .setShaderState(RENDERTYPE_LINES_SHADER)
                            .createCompositeState(false)
            );
        }
        return lineVisible;
    }

    /**
     * 透墙弱光线段（深度测试 GREATER，线宽 2.0，仅写入颜色，穿过方块柔和发光）。
     */
    public static RenderType getLineOccluded() {
        if (lineOccluded == null) {
            lineOccluded = create(
                    "ae2toolkit_highlight_line_occluded",
                    DefaultVertexFormat.POSITION_COLOR_NORMAL,
                    VertexFormat.Mode.LINES,
                    BUFFER_SIZE,
                    false,
                    false,
                    CompositeState.builder()
                            .setLineState(LINE_WIDTH_OCCLUDED)
                            .setTransparencyState(TRANSLUCENT_TRANSPARENCY)
                            .setTextureState(NO_TEXTURE)
                            .setDepthTestState(GREATER_DEPTH_TEST)
                            .setCullState(NO_CULL)
                            .setLightmapState(NO_LIGHTMAP)
                            .setWriteMaskState(COLOR_WRITE)
                            .setShaderState(RENDERTYPE_LINES_SHADER)
                            .createCompositeState(false)
            );
        }
        return lineOccluded;
    }

    /**
     * 目标方块半透明柔和面高亮（无深度测试，双面渲染，仅写入颜色）。
     */
    public static RenderType getFaceOverlay() {
        if (faceOverlay == null) {
            faceOverlay = create(
                    "ae2toolkit_highlight_face_overlay",
                    DefaultVertexFormat.POSITION_COLOR,
                    VertexFormat.Mode.QUADS,
                    BUFFER_SIZE,
                    false,
                    false,
                    CompositeState.builder()
                            .setTransparencyState(TRANSLUCENT_TRANSPARENCY)
                            .setTextureState(NO_TEXTURE)
                            .setDepthTestState(NO_DEPTH_TEST)
                            .setCullState(NO_CULL)
                            .setLightmapState(NO_LIGHTMAP)
                            .setWriteMaskState(COLOR_WRITE)
                            .setShaderState(POSITION_COLOR_SHADER)
                            .createCompositeState(false)
            );
        }
        return faceOverlay;
    }

    /**
     * 构筑器顶部悬浮全息晶核专属自发光 RenderType：
     * 使用实体自发光着色器（无方向光暗面），同时启用深度写入（COLOR_DEPTH_WRITE）确保晶核与 12 根外框线严格前后遮挡不穿模。
     */
    public static RenderType getItemHoloEmissive() {
        if (itemHoloEmissive == null) {
            itemHoloEmissive = create(
                    "ae2toolkit_item_holo_emissive",
                    DefaultVertexFormat.NEW_ENTITY,
                    VertexFormat.Mode.QUADS,
                    1536,
                    false,
                    false,
                    CompositeState.builder()
                            .setShaderState(RENDERTYPE_ENTITY_TRANSLUCENT_EMISSIVE_SHADER)
                            .setTextureState(new TextureStateShard(InventoryMenu.BLOCK_ATLAS, false, false))
                            .setTransparencyState(NO_TRANSPARENCY)
                            .setCullState(NO_CULL)
                            .setDepthTestState(LEQUAL_DEPTH_TEST)
                            .setWriteMaskState(COLOR_DEPTH_WRITE)
                            .setOverlayState(OVERLAY)
                            .createCompositeState(false)
            );
        }
        return itemHoloEmissive;
    }

    /**
     * 将 ARGB 整数拆解为 [a, r, g, b]（每分量 0..255）。
     */
    public static int[] decomposeColor(int argb) {
        return new int[]{
                (argb >>> 24) & 0xFF,
                (argb >>> 16) & 0xFF,
                (argb >>> 8) & 0xFF,
                argb & 0xFF
        };
    }
}
