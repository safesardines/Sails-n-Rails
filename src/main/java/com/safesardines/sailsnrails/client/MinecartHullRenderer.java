package com.safesardines.sailsnrails.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import com.safesardines.sailsnrails.cart.MinecartHullBlockEntity;
import net.minecraft.client.model.MinecartModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;

public class MinecartHullRenderer implements BlockEntityRenderer<MinecartHullBlockEntity> {

    private static final ResourceLocation TEXTURE = ResourceLocation.fromNamespaceAndPath("minecraft", "textures/entity/minecart.png");

    private final MinecartModel<?> model;

    public MinecartHullRenderer(BlockEntityRendererProvider.Context context) {
        var root = context.bakeLayer(ModelLayers.MINECART);
        this.model = new MinecartModel<>(root);
    }

    @Override
    public void render(MinecartHullBlockEntity be, float partialTick, PoseStack pose, MultiBufferSource buffer, int packedLight, int packedOverlay) {
        var center = be.getBlockPos();
        int damageStage = be.damage > 0.0F ? Math.min(9, (int) (be.damage / 40.0F * 9.0F)) : -1;
        int stage = Math.max(damageStage, BoatHullRenderer.breakingStage(center, center.offset(0, 0, -1)));
        VertexConsumer decal = BoatHullRenderer.decalConsumer(buffer, pose.last(), stage);
        pose.pushPose();
        pose.translate(0.5F, 0.375F, 0.0F);
        pose.mulPose(Axis.YP.rotationDegrees(90.0F));
        pose.scale(-1.0F, -1.0F, 1.0F);
        VertexConsumer consumer = buffer.getBuffer(this.model.renderType(TEXTURE));
        this.model.root().render(pose, consumer, packedLight, OverlayTexture.NO_OVERLAY);
        if (decal != null) {
            this.model.root().render(pose, decal, packedLight, OverlayTexture.NO_OVERLAY);
        }
        pose.popPose();
    }
}
