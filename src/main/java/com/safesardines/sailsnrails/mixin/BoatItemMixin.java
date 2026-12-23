package com.safesardines.sailsnrails.mixin;

import com.safesardines.sailsnrails.boat.SublevelBoats;
import dev.ryanhcode.sable.Sable;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySelector;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.item.BoatItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BoatItem.class)
public abstract class BoatItemMixin {

    private static final Predicate<Entity> PICK_PREDICATE = EntitySelector.NO_SPECTATORS.and(Entity::isPickable);

    @Inject(method = "use", at = @At("HEAD"), cancellable = true)
    private void sailsnrails$useSublevelBoat(Level level, Player player, InteractionHand hand, CallbackInfoReturnable<InteractionResultHolder<ItemStack>> cir) {
        var self = (BoatItemAccessor) (Object) this;
        ItemStack stack = player.getItemInHand(hand);
        if (self.sailsnrails$hasChest()) {
            cir.setReturnValue(InteractionResultHolder.fail(stack));
            return;
        }
        Vec3 view = player.getViewVector(1.0F);
        Vec3 eye = player.getEyePosition();
        BlockHitResult hit = level.clip(new ClipContext(eye, eye.add(view.scale(5.0)), ClipContext.Block.OUTLINE, ClipContext.Fluid.ANY, player));
        if (hit.getType() != HitResult.Type.BLOCK) {
            return;
        }
        List<Entity> list = level.getEntities(player, player.getBoundingBox().expandTowards(view.scale(5.0)).inflate(1.0), PICK_PREDICATE);
        for (Entity entity : list) {
            AABB aabb = entity.getBoundingBox().inflate(entity.getPickRadius());
            if (aabb.contains(eye)) {
                return;
            }
        }
        if (Sable.HELPER.getContaining(level, hit.getBlockPos()) != null) {
            cir.setReturnValue(InteractionResultHolder.fail(stack));
            return;
        }
        Boat boat = new Boat(level, hit.getLocation().x, hit.getLocation().y, hit.getLocation().z);
        boat.setVariant(self.sailsnrails$boatType());
        boat.setYRot(player.getYRot());
        if (!level.noCollision(boat, boat.getBoundingBox())) {
            cir.setReturnValue(InteractionResultHolder.fail(stack));
            return;
        }
        if (level instanceof ServerLevel serverLevel) {
            SublevelBoats.create(serverLevel, hit.getLocation(), player.getYRot(), self.sailsnrails$boatType());
            level.gameEvent(player, GameEvent.ENTITY_PLACE, hit.getLocation());
            stack.consume(1, player);
        }
        player.awardStat(Stats.ITEM_USED.get((BoatItem) (Object) this));
        cir.setReturnValue(InteractionResultHolder.sidedSuccess(stack, level.isClientSide()));
    }
}
