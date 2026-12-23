package com.safesardines.sailsnrails.cart;

import com.safesardines.sailsnrails.SailsnRails;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.PlayerRideableJumping;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.WanderingTrader;
import net.minecraft.world.entity.vehicle.DismountHelper;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

public class MinecartSeatEntity extends Entity implements PlayerRideableJumping {

    private static final Vec3 LOWERED_PASSENGER_ATTACHMENT = Vec3.ZERO;

    public MinecartSeatEntity(EntityType<?> type, Level level) {
        super(type, level);
        this.noPhysics = true;
    }

    public MinecartSeatEntity(Level level) {
        this(SailsnRails.MINECART_SEAT.get(), level);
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
        if (entity instanceof Villager || entity instanceof WanderingTrader) {
            return LOWERED_PASSENGER_ATTACHMENT;
        }
        return super.getPassengerAttachmentPoint(entity, dimensions, partialTick);
    }

    @Override
    protected void positionRider(Entity passenger, MoveFunction callback) {
        if (this.hasPassenger(passenger)) {
            double heightOffset = this.getPassengerRidingPosition(passenger).y - passenger.getVehicleAttachmentPoint(this).y;
            callback.accept(passenger, this.getX(), heightOffset, this.getZ());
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
            if (subLevel instanceof ServerSubLevel serverSub) {
                SublevelCarts.jump(serverLevel, serverSub, jumpPower);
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
        Vector3d fwd = subLevel.logicalPose().orientation().transform(new Vector3d(0, 0, 1), new Vector3d());
        Direction motionDir = Direction.getNearest(fwd.x(), 0.0, fwd.z());
        Vec3 localResult;
        if (motionDir.getAxis() == Direction.Axis.Y) {
            localResult = super.getDismountLocationForPassenger(passenger);
        } else {
            localResult = findDismount(passenger, motionDir);
            if (localResult == null) {
                localResult = super.getDismountLocationForPassenger(passenger);
            }
        }
        return subLevel.logicalPose().transformPosition(localResult);
    }

    private Vec3 findDismount(LivingEntity passenger, Direction motionDir) {
        int[][] offsets = DismountHelper.offsetsForDirection(motionDir);
        BlockPos base = this.blockPosition();
        BlockPos.MutableBlockPos mutable = new BlockPos.MutableBlockPos();
        for (Pose pose : passenger.getDismountPoses()) {
            EntityDimensions dims = passenger.getDimensions(pose);
            float halfW = Math.min(dims.width(), 1.0F) / 2.0F;
            int[] heights = pose == Pose.SWIMMING ? new int[]{0, 1} : new int[]{0, 1, -1};
            for (int h : heights) {
                for (int[] off : offsets) {
                    mutable.set(base.getX() + off[0], base.getY() + h, base.getZ() + off[1]);
                    double floorH = this.level().getBlockFloorHeight(
                            DismountHelper.nonClimbableShape(this.level(), mutable),
                            () -> DismountHelper.nonClimbableShape(this.level(), mutable.below()));
                    if (DismountHelper.isBlockFloorValid(floorH)) {
                        AABB aabb = new AABB(-halfW, 0.0, -halfW, halfW, dims.height(), halfW);
                        Vec3 cand = Vec3.upFromBottomCenterOf(mutable, floorH);
                        if (DismountHelper.canDismountTo(this.level(), passenger, aabb.move(cand))) {
                            passenger.setPose(pose);
                            return cand;
                        }
                    }
                }
            }
        }
        double topY = this.getBoundingBox().maxY;
        mutable.set(base.getX(), topY, base.getZ());
        for (Pose pose : passenger.getDismountPoses()) {
            double h = passenger.getDimensions(pose).height();
            int j = Mth.ceil(topY - mutable.getY() + h);
            double ceiling = DismountHelper.findCeilingFrom(mutable, j, p -> this.level().getBlockState(p).getCollisionShape(this.level(), p));
            if (topY + h <= ceiling) {
                passenger.setPose(pose);
                break;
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
