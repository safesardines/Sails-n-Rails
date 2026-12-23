package com.safesardines.sailsnrails.mixin;

import com.safesardines.sailsnrails.cart.SublevelCarts;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.DetectorRailBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(DetectorRailBlock.class)
public abstract class DetectorRailBlockMixin {

    @Inject(method = "getInteractingMinecartOfType", at = @At("RETURN"), cancellable = true)
    private <T extends AbstractMinecart> void sailsnrails$includeConverted(Level level, BlockPos pos, Class<T> cartType, Predicate<Entity> filter, CallbackInfoReturnable<List<T>> cir) {
        if (!cir.getReturnValue().isEmpty() || cartType != AbstractMinecart.class || !(level instanceof ServerLevel serverLevel)) {
            return;
        }
        AbstractMinecart dummy = SublevelCarts.detectorDummy(serverLevel, pos);
        if (dummy != null) {
            List<T> list = new ArrayList<>(cir.getReturnValue());
            list.add(cartType.cast(dummy));
            cir.setReturnValue(list);
        }
    }
}
