package com.safesardines.sailsnrails.mixin;

import com.safesardines.sailsnrails.boat.BoatHullBlock;
import com.safesardines.sailsnrails.cart.MinecartHullBlock;
import dev.ryanhcode.sable.SableClientConfig;
import dev.ryanhcode.sable.network.client.ClientSableInterpolationState;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

// sable makes me RAGE
@Mixin(ClientSubLevel.class)
public abstract class BoatSnapshotMixin {

    @Redirect(method = "tick()V",
            at = @At(value = "INVOKE", target = "Ldev/ryanhcode/sable/network/client/ClientSableInterpolationState;getTickPointer()D"))
    private double sailsnrails$boatTickPointer(ClientSableInterpolationState state) {
        double pointer = state.getTickPointer();
        var self = (ClientSubLevel) (Object) this;
        var centre = self.getPlot().getCenterBlock();
        var centreBlock = self.getLevel().getBlockState(centre).getBlock();
        if (centreBlock instanceof BoatHullBlock || centreBlock instanceof MinecartHullBlock) {
            double latest = ((BoatSnapshotAccessor) state).sailsnrails$mostRecentTick();
            return Math.min(pointer + SableClientConfig.INTERPOLATION_DELAY.getAsDouble() * 0.5, latest); // this is so stupid bro
        }
        return pointer;
    }
}
