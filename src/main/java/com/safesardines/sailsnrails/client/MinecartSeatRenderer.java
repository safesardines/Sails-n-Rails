package com.safesardines.sailsnrails.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.safesardines.sailsnrails.cart.MinecartSeatEntity;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.resources.ResourceLocation;

public class MinecartSeatRenderer extends EntityRenderer<MinecartSeatEntity> {

    public MinecartSeatRenderer(EntityRendererProvider.Context context) {
        super(context);
    }

    @Override
    public void render(MinecartSeatEntity entity, float yaw, float partialTick, PoseStack pose, MultiBufferSource buffer, int light) {
    }

    @Override
    public ResourceLocation getTextureLocation(MinecartSeatEntity entity) {
        return ResourceLocation.fromNamespaceAndPath("minecraft", "textures/misc/white.png");
    }
}
