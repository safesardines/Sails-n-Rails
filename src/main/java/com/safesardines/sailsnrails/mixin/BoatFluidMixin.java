package com.safesardines.sailsnrails.mixin;

import com.safesardines.sailsnrails.SublevelBoats;
import net.minecraft.world.entity.Entity;
import net.neoforged.neoforge.common.NeoForgeMod;
import net.neoforged.neoforge.fluids.FluidType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Entity.class)
public abstract class BoatFluidMixin {

    @Shadow
    protected boolean wasEyeInWater;

    @Shadow
    private FluidType forgeFluidTypeOnEyes;

    @Inject(method = "updateFluidHeightAndDoFluidPushing()V", at = @At("HEAD"), cancellable = true)
    private void sailsnrails$skipFluid(CallbackInfo ci) {
        if (SublevelBoats.insideBoat((Entity) (Object) this)) {
            ci.cancel();
        }
    }

    @Inject(method = "updateFluidOnEyes()V", at = @At("TAIL"))
    private void sailsnrails$skipEyeFluid(CallbackInfo ci) {
        if (SublevelBoats.insideBoat((Entity) (Object) this)) {
            this.wasEyeInWater = false;
            this.forgeFluidTypeOnEyes = NeoForgeMod.EMPTY_TYPE.value();
        }
    }
}
