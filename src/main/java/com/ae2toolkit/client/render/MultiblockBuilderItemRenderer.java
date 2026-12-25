package com.ae2toolkit.client.render;

import com.ae2toolkit.Ae2Toolkit;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.EntityModelSet;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;

/**
 * 「ME 多方块构筑器」专属 3D 动画物品渲染器（BEWLR）：
 * - 底座模型（加长手柄 + 核心机身 + 四爪发射口）在第一/第三人称手持时带细腻呼吸微晃动画；
 * - 顶部全息蓝图晶核与 3D 线框投影笼持续 60fps 平滑自转、轻微上下悬浮、脉动发光（全亮无暗角）。
 */
public final class MultiblockBuilderItemRenderer extends BlockEntityWithoutLevelRenderer {
    public static final ModelResourceLocation BASE_MODEL = ModelResourceLocation.standalone(
            ResourceLocation.fromNamespaceAndPath(Ae2Toolkit.MOD_ID, "item/multiblock_builder_base")
    );
    public static final ModelResourceLocation HOLO_MODEL = ModelResourceLocation.standalone(
            ResourceLocation.fromNamespaceAndPath(Ae2Toolkit.MOD_ID, "item/multiblock_builder_holo")
    );

    private static volatile MultiblockBuilderItemRenderer instance;

    private MultiblockBuilderItemRenderer(BlockEntityRenderDispatcher dispatcher, EntityModelSet entityModels) {
        super(dispatcher, entityModels);
    }

    public static MultiblockBuilderItemRenderer getInstance() {
        MultiblockBuilderItemRenderer cur = instance;
        if (cur == null) {
            Minecraft mc = Minecraft.getInstance();
            cur = new MultiblockBuilderItemRenderer(mc.getBlockEntityRenderDispatcher(), mc.getEntityModels());
            instance = cur;
        }
        return cur;
    }

    @Override
    public void renderByItem(
            ItemStack stack,
            ItemDisplayContext displayContext,
            PoseStack poseStack,
            MultiBufferSource buffer,
            int packedLight,
            int packedOverlay
    ) {
        Minecraft mc = Minecraft.getInstance();
        ItemRenderer itemRenderer = mc.getItemRenderer();
        BakedModel baseModel = mc.getModelManager().getModel(BASE_MODEL);
        BakedModel holoModel = mc.getModelManager().getModel(HOLO_MODEL);

        double timeSec = Util.getMillis() / 1000.0;
        boolean inHand = displayContext == ItemDisplayContext.FIRST_PERSON_RIGHT_HAND
                || displayContext == ItemDisplayContext.FIRST_PERSON_LEFT_HAND
                || displayContext == ItemDisplayContext.THIRD_PERSON_RIGHT_HAND
                || displayContext == ItemDisplayContext.THIRD_PERSON_LEFT_HAND;

        poseStack.pushPose();
        // 手持呼吸微动与轻盈举持动画（仅限手持视角，GUI 与展示框保持端正稳重）
        if (inHand) {
            float breathY = (float) (Math.sin(timeSec * 2.2) * 0.012);
            float microTilt = (float) (Math.sin(timeSec * 1.6) * 1.6);
            poseStack.translate(0.0F, breathY, 0.0F);
            // 支点落在加长手柄握持中段（y≈0.02），呼吸摆动时手柄稳定贴合掌心不脱手
            poseStack.translate(0.5F, 0.02F, 0.5F);
            poseStack.mulPose(Axis.ZP.rotationDegrees(microTilt));
            poseStack.translate(-0.5F, -0.02F, -0.5F);
        }

        // 1. 绘制加长手柄 + 构筑器本体
        if (baseModel != null) {
            VertexConsumer baseConsumer = ItemRenderer.getFoilBufferDirect(
                    buffer, RenderType.entityCutoutNoCull(net.minecraft.world.inventory.InventoryMenu.BLOCK_ATLAS), true, stack.hasFoil()
            );
            itemRenderer.renderModelLists(baseModel, stack, packedLight, packedOverlay, poseStack, baseConsumer);
        }

        // 2. 绘制悬浮自转全息蓝图晶核与 3D 线框（自发光 + 严格深度写入防外框与晶核穿模 + 略微抬高防倾角碰触发射盘）
        if (holoModel != null) {
            float spinDeg = (float) ((timeSec * 68.0) % 360.0);
            float wobbleDeg = (float) (Math.sin(timeSec * 2.6) * 7.5);
            float hoverY = 0.02F + (float) (Math.sin(timeSec * 3.4) * 0.026);
            float pulseScale = (float) (1.0 + Math.sin(timeSec * 4.2) * 0.045);

            poseStack.pushPose();
            poseStack.translate(0.5F, 0.835F + hoverY, 0.5F);
            poseStack.mulPose(Axis.YP.rotationDegrees(spinDeg));
            poseStack.mulPose(Axis.XP.rotationDegrees(wobbleDeg));
            poseStack.scale(pulseScale, pulseScale, pulseScale);
            poseStack.translate(-0.5F, -0.835F, -0.5F);

            VertexConsumer holoConsumer = ItemRenderer.getFoilBufferDirect(
                    buffer, HighlightRenderTypes.getItemHoloEmissive(), true, stack.hasFoil()
            );
            itemRenderer.renderModelLists(holoModel, stack, LightTexture.FULL_BRIGHT, packedOverlay, poseStack, holoConsumer);
            poseStack.popPose();
        }

        poseStack.popPose();
    }
}
