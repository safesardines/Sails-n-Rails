package com.safesardines.sailsnrails.boat;

import com.safesardines.sailsnrails.SailsnRails;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.EntityTypeTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.PlayerRideableJumping;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

public class BoatSeatEntity extends Entity implements PlayerRideableJumping {

    public BoatSeatEntity(EntityType<?> type, Level level) {
        super(type, level);
        this.noPhysics = true;
    }

    public BoatSeatEntity(Level level) {
        this(SailsnRails.BOAT_SEAT.get(), level);
    }

    @Override
    public void tick() {
        super.tick();
        if (!this.level().isClientSide) {
            SubLevel subLevel = Sable.HELPER.getContaining(this.level(), this.blockPosition());
            if (subLevel == null || subLevel.isRemoved()) {
                for (Entity passenger : List.copyOf(this.getPassengers())) {
                    passenger.stopRiding();
                }
                this.discard();
            }
        }
    }

    @Override
    protected Vec3 getPassengerAttachmentPoint(Entity entity, EntityDimensions dimensions, float partialTick) {
        return Vec3.ZERO;
    }

    @Override
    protected void positionRider(Entity passenger, MoveFunction callback) {
        if (this.hasPassenger(passenger)) {
            double heightOffset = this.getPassengerRidingPosition(passenger).y - passenger.getVehicleAttachmentPoint(this).y;
            callback.accept(passenger, this.getX(), heightOffset, this.getZ());
            if (!passenger.getType().is(EntityTypeTags.CAN_TURN_IN_BOATS)) {
                this.clampRotation(passenger);
            }
        }
    }

    @Override
    public void onPassengerTurned(Entity passenger) {
        if (!passenger.getType().is(EntityTypeTags.CAN_TURN_IN_BOATS)) {
            this.clampRotation(passenger);
        }
    }

    private void clampRotation(Entity passenger) {
        passenger.setYBodyRot(0.0F);
        float f = Mth.wrapDegrees(passenger.getYRot());
        float f1 = Mth.clamp(f, -105.0F, 105.0F);
        passenger.yRotO += f1 - f;
        passenger.setYRot(passenger.getYRot() + f1 - f);
        passenger.setYHeadRot(passenger.getYRot());
    }

    @Override
    public boolean canJump() {
        return true;
    }

    @Override
    public void onPlayerJump(int jumpPower) {
    }

    @Override
    public void handleStartJump(int jumpPower) {
        if (this.level() instanceof ServerLevel serverLevel) {
            SubLevel subLevel = Sable.HELPER.getContaining(serverLevel, this.blockPosition());
            if (subLevel instanceof ServerSubLevel serverSub
                    && BoatRiders.isDriverSeat(serverLevel, serverSub, this)) {
                SublevelBoats.jump(serverLevel, serverSub, jumpPower);
            }
        }
    }

    @Override
    public void handleStopJump() {
    }

    @Override
    public LivingEntity getControllingPassenger() {
        for (Entity passenger : this.getPassengers()) {
            if (passenger instanceof LivingEntity living) {
                return living;
            }
        }
        return null;
    }

    @Override
    public Vec3 getDismountLocationForPassenger(LivingEntity passenger) {
        SubLevel subLevel = Sable.HELPER.getContaining(this.level(), this.blockPosition());
        if (subLevel == null) {
            return super.getDismountLocationForPassenger(passenger);
        }

        Vec3 local = subLevel.logicalPose().transformPositionInverse(this.position());
        Vec3 out = new Vec3(local.x, local.y + 0.39, local.z);
        return subLevel.logicalPose().transformPosition(out);
    }

    @Override
    public void setDeltaMovement(Vec3 motion) {
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
    }
}
