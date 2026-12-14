package com.safesardines.sailsnrails;

import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.sublevel.SubLevel;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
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
            if (subLevel instanceof dev.ryanhcode.sable.sublevel.ServerSubLevel serverSub
                    && SublevelBoats.isDriverSeat(serverLevel, serverSub, this)) {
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
