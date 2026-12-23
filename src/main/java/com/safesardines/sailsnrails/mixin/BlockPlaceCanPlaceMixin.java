package com.safesardines.sailsnrails.mixin;

import com.safesardines.sailsnrails.boat.BoatHullBlock;
import com.safesardines.sailsnrails.cart.MinecartHullBlock;
import dev.ryanhcode.sable.Sable;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BlockItem.class)
public abstract class BlockPlaceCanPlaceMixin {

    @Inject(method = "canPlace(Lnet/minecraft/world/item/context/BlockPlaceContext;Lnet/minecraft/world/level/block/state/BlockState;)Z", at = @At("RETURN"), cancellable = true)
    private void sailsnrails$canPlace(BlockPlaceContext context, BlockState state, CallbackInfoReturnable<Boolean> cir) {
        if (!cir.getReturnValue()) {
            return;
        }
        BlockPos clicked = context.replacingClickedOnBlock() ? context.getClickedPos() : context.getClickedPos().relative(context.getClickedFace().getOpposite());
        var subLevel = Sable.HELPER.getContaining(context.getLevel(), clicked);
        if (subLevel == null) {
            return;
        }
        BlockPos centerPos = subLevel.getPlot().getCenterBlock();
        var centerBlock = context.getLevel().getBlockState(centerPos).getBlock();
        if (centerBlock instanceof BoatHullBlock || centerBlock instanceof MinecartHullBlock) {
            cir.setReturnValue(false);
        }
    }
}
