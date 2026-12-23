package com.safesardines.sailsnrails.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.safesardines.sailsnrails.boat.BoatHullBlock;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

//  make optional later
@Mixin(LevelRenderer.class)
public abstract class BoatOutlineMixin {

    @Inject(method = "renderHitOutline(Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;Lnet/minecraft/world/entity/Entity;DDDLnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)V", at = @At("HEAD"), cancellable = true)
    private void sailsnrails$hideOutline(PoseStack pose, VertexConsumer consumer, Entity entity, double x, double y, double z, BlockPos pos, BlockState state, CallbackInfo ci) {
        if (state.getBlock() instanceof BoatHullBlock) {
            ci.cancel();
        }
    }
}
