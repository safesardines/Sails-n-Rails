package com.safesardines.sailsnrails.mixin;

import com.safesardines.sailsnrails.boat.BoatHullBlockEntity;
import com.safesardines.sailsnrails.boat.SublevelBoats;
import dev.ryanhcode.sable.Sable;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AbstractArrow.class)
public abstract class ArrowBoatDamageMixin {

    @Unique
    private int sailsnrails$pendingBoatDamage;

    @Inject(method = "onHitBlock", at = @At("HEAD"))
    private void sailsnrails$captureBoatDamage(BlockHitResult hit, CallbackInfo ci) {
        var self = (AbstractArrow) (Object) this;
        this.sailsnrails$pendingBoatDamage = 0;
        if (self.level().isClientSide()) {
            return;
        }
        var subLevel = Sable.HELPER.getContaining(self.level(), hit.getLocation());
        if (subLevel == null) {
            return;
        }
        if (!(self.level().getBlockEntity(subLevel.getPlot().getCenterBlock()) instanceof BoatHullBlockEntity)) {
            return;
        }
        float speed = (float) self.getDeltaMovement().length();
        this.sailsnrails$pendingBoatDamage = Mth.ceil(Mth.clamp(speed * self.getBaseDamage(), 0.0, 2.147483647E9));
    }

    @Inject(method = "onHitBlock", at = @At("TAIL"))
    private void sailsnrails$applyBoatDamage(BlockHitResult hit, CallbackInfo ci) {
        if (this.sailsnrails$pendingBoatDamage <= 0) {
            return;
        }
        var self = (AbstractArrow) (Object) this;
        int damage = this.sailsnrails$pendingBoatDamage;
        this.sailsnrails$pendingBoatDamage = 0;
        Player owner = self.getOwner() instanceof Player player ? player : null;
        SublevelBoats.hurtProjectile(self.level(), hit.getBlockPos(), owner, damage);
    }
}
