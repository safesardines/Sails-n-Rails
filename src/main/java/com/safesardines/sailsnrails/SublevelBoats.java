package com.safesardines.sailsnrails;

import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.JOMLConversion;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.neoforge.event.ForgeSablePrePhysicsTickEvent;
import dev.ryanhcode.sable.physics.config.dimension_physics.DimensionPhysicsData;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.plot.LevelPlot;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.joml.Quaterniond;
import org.joml.Vector3d;

public final class SublevelBoats {

    static final double PADDLE_FORCE = 13.7;
    static final double BACK_FORCE = 10.6;
    static final double CREEP_FORCE = 2.0;
    static final double SIDE_FORCE = 19.0;
    static final double GROUND_DRAG = 12.0;
    static final double ROT_DRAG = 2.6;
    static final double TILT_TORQUE = 1.15;
    static final double MID_AIR_YAW_TORQUE = 4.0;

    private static final Map<UUID, ServerSubLevel> BOATS = new HashMap<>();
    private static final List<Boat> PENDING_BOATS = new ArrayList<>();

    private static final Map<UUID, Float> DAMAGE = new HashMap<>();

    private SublevelBoats() {
    }

    private static Vec3 plotPoint(LevelPlot plot, double x, double y, double z) {
        Vec3 corner = Vec3.atLowerCornerOf(plot.getCenterBlock());
        return new Vec3(corner.x + x, corner.y + y, corner.z + z);
    }

    public static ServerSubLevel create(ServerLevel level, Vec3 hitPos, float yawDegrees, Boat.Type boatType) {
        SubLevelContainer container = SubLevelContainer.getContainer(level);
        Pose3d pose = new Pose3d();
        pose.position().set(hitPos.x, hitPos.y + 0.28, hitPos.z);
        pose.orientation().set(new Quaterniond().rotateY(-Math.toRadians(yawDegrees)));

        ServerSubLevel subLevel = (ServerSubLevel) container.allocateNewSubLevel(pose);
        LevelPlot plot = subLevel.getPlot();
        plot.newEmptyChunk(plot.getCenterChunk());
        var accessor = plot.getEmbeddedLevelAccessor();
        for (BoatHullBlock.Part part : BoatHullBlock.Part.values()) {
            BlockPos pos = new BlockPos(part.dx, 0, part.dz);
            accessor.setBlock(pos, SailsnRails.BOAT_HULL.get().defaultBlockState()
                    .setValue(BoatHullBlock.PART, part), 3);
        }
        subLevel.updateLastPose();
        if (level.getBlockEntity(plot.getCenterBlock()) instanceof BoatHullBlockEntity be) {
            be.boatType = boatType;
            be.setChanged();
        }
        BOATS.put(subLevel.getUniqueId(), subLevel);
        return subLevel;
    }

    public static void onEntityJoin(EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide() || !(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        if (event.getEntity() instanceof Boat boat) {
            if (boat.getPassengers().isEmpty()) {
                convertBoat(level, boat);
            } else {
                PENDING_BOATS.add(boat);
            }
        }
    }

    private static void convertBoat(ServerLevel level, Boat boat) {
        if (boat.isRemoved() || Sable.HELPER.getContaining(boat) != null) {
            return;
        }
        List<Entity> passengers = List.copyOf(boat.getPassengers());
        Boat.Type type = boat.getVariant();
        if (type == null) {
            type = Boat.Type.OAK;
        }
        Vec3 pos = boat.position();
        ServerSubLevel subLevel = create(level, pos, boat.getYRot(), type);
        var system = SubLevelPhysicsSystem.get(level);
        var handle = system != null ? system.getPhysicsHandle(subLevel) : null;
        if (handle != null) {
            Vec3 velocity = boat.getDeltaMovement();
            handle.addLinearAndAngularVelocity(new Vector3d(velocity.x, velocity.y, velocity.z), new Vector3d());
        }
        for (Entity passenger : passengers) {
            passenger.stopRiding();
        }
        boat.discard();
        int seatCount = 0;
        for (Entity passenger : passengers) {
            if (!passenger.isAlive() || seatCount >= 2) {
                continue;
            }
            BoatSeatEntity seat = seatAt(level, subLevel, new Vec3(0.0, 0.19, seatCount == 0 ? 0.0 : -0.6));
            passenger.startRiding(seat, true);
            seatCount++;
        }
    }

    private static List<BoatSeatEntity> seats(ServerLevel level, ServerSubLevel subLevel) {
        Vec3 corner = Vec3.atLowerCornerOf(subLevel.getPlot().getCenterBlock());
        List<BoatSeatEntity> out = new ArrayList<>();
        for (BoatSeatEntity seat : level.getEntitiesOfClass(BoatSeatEntity.class, new AABB(corner.x - 2, corner.y - 1, corner.z - 2, corner.x + 2, corner.y + 2, corner.z + 2))) {
            if (Sable.HELPER.getContaining(seat) == subLevel) {
                out.add(seat);
            }
        }
        return out;
    }

    private static BoatSeatEntity seatAt(ServerLevel level, ServerSubLevel subLevel, Vec3 localOffset) {
        BoatSeatEntity seat = new BoatSeatEntity(level);
        Vec3 pos = plotPoint(subLevel.getPlot(), localOffset.x, localOffset.y, localOffset.z);
        seat.setPos(pos.x, pos.y, pos.z);
        level.addFreshEntity(seat);
        return seat;
    }

    public static BoatSeatEntity driverSeat(ServerLevel level, ServerSubLevel subLevel) {
        for (BoatSeatEntity candidate : seats(level, subLevel)) {
            if (candidate.getControllingPassenger() instanceof ServerPlayer) {
                return candidate;
            }
        }
        return null;
    }

    public static boolean isDriverSeat(ServerLevel level, ServerSubLevel subLevel, BoatSeatEntity seat) {
        return driverSeat(level, subLevel) == seat;
    }

    public static boolean board(Level level, BlockPos plotPos, Player player) {
        if (!(level instanceof ServerLevel serverLevel) || !(player instanceof ServerPlayer serverPlayer)) {
            return true;
        }
        ServerSubLevel subLevel = (ServerSubLevel) Sable.HELPER.getContaining(serverLevel, plotPos);
        if (subLevel == null || subLevel.isRemoved()) {
            return false;
        }
        BOATS.putIfAbsent(subLevel.getUniqueId(), subLevel);
        List<BoatSeatEntity> seats = seats(serverLevel, subLevel);
        int others = 0;
        for (BoatSeatEntity seat : seats) {
            for (var passenger : seat.getPassengers()) {
                if (passenger != serverPlayer) {
                    others++;
                }
            }
        }
        if (serverPlayer.getVehicle() instanceof BoatSeatEntity mySeat && seats.contains(mySeat)) {
            return true;
        }
        if (others >= 2) {
            return false;
        }
        for (BoatSeatEntity seat : seats) {
            if (seat.getPassengers().isEmpty()) {
                Vec3 pos = plotPoint(subLevel.getPlot(), 0.0, 0.19, 0.0);
                seat.setPos(pos.x, pos.y, pos.z);
                serverPlayer.startRiding(seat, true);
                return true;
            }
        }
        if (seats.size() >= 2) {
            return false;
        }
        BoatSeatEntity seat = seatAt(serverLevel, subLevel, new Vec3(0.0, 0.19, 0.0));
        serverPlayer.startRiding(seat, true);
        return true;
    }

    public static boolean insideBoat(Entity entity) {
        SubLevel tracking = Sable.HELPER.getTrackingSubLevel(entity);
        if (tracking == null) {
            return false;
        }
        Vec3 local = tracking.logicalPose().transformPositionInverse(entity.position());
        Vec3 corner = Vec3.atLowerCornerOf(tracking.getPlot().getCenterBlock());
        double x = local.x - corner.x;
        double y = local.y - corner.y;
        double z = local.z - corner.z;
        if (x < -0.625 || x > 0.625 || z < -1.0 || z > 1.0 || y < 0.0 || y > 0.5625) {
            return false;
        }
        return entity.level().getBlockState(tracking.getPlot().getCenterBlock()).getBlock() instanceof BoatHullBlock;
    }

    public static boolean pickup(Level level, BlockPos plotPos, Player player) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return true;
        }
        ServerSubLevel subLevel = (ServerSubLevel) Sable.HELPER.getContaining(serverLevel, plotPos);
        if (subLevel == null || subLevel.isRemoved()) {
            return false;
        }
        ItemStack stack = new ItemStack(Items.OAK_BOAT);
        removeBoat(serverLevel, subLevel);
        if (player instanceof ServerPlayer serverPlayer && !serverPlayer.getInventory().add(stack)) {
            serverPlayer.drop(stack, false);
        }
        return true;
    }

    private static void removeBoat(ServerLevel serverLevel, ServerSubLevel subLevel) {
        for (BoatSeatEntity seat : seats(serverLevel, subLevel)) {
            for (Entity passenger : List.copyOf(seat.getPassengers())) {
                passenger.stopRiding();
            }
            seat.discard();
        }
        BOATS.remove(subLevel.getUniqueId());
        DAMAGE.remove(subLevel.getUniqueId());
        SubLevelContainer.getContainer(serverLevel).removeSubLevel(subLevel, SubLevelRemovalReason.REMOVED);
    }

    public static void onServerTick(ServerTickEvent.Post event) {
        List<Boat> pending = new ArrayList<>(PENDING_BOATS);
        PENDING_BOATS.clear();
        for (Boat boat : pending) {
            if (!boat.isRemoved() && boat.level() instanceof ServerLevel boatLevel) {
                convertBoat(boatLevel, boat);
            }
        }
        for (ServerLevel level : event.getServer().getAllLevels()) {
            var container = SubLevelContainer.getContainer(level);
            if (container == null) {
                continue;
            }
            for (ServerSubLevel sub : container.getAllSubLevels()) {
                if (level.getBlockEntity(sub.getPlot().getCenterBlock()) instanceof BoatHullBlockEntity) {
                    BOATS.putIfAbsent(sub.getUniqueId(), sub);
                }
            }
        }
    }

    public static void onServerStopping(ServerStoppingEvent event) {
        PENDING_BOATS.clear();
        BOATS.clear();
        DAMAGE.clear();
    }

    public static void prePhysicsTick(ForgeSablePrePhysicsTickEvent event) {
        SubLevelPhysicsSystem system = event.getPhysicsSystem();
        ServerLevel level = system.getLevel();
        double dt = event.getTimeStep();
        SubLevelContainer container = SubLevelContainer.getContainer(level);

        for (ServerSubLevel tracked : new ArrayList<>(BOATS.values())) {
            ServerSubLevel subLevel = (ServerSubLevel) container.getSubLevel(tracked.getUniqueId());
            if (subLevel == null || subLevel.isRemoved() || subLevel.getLevel() != level) {
                continue;
            }
            applyThrust(system, level, subLevel, dt);
        }
    }

    private static void applyThrust(SubLevelPhysicsSystem system, ServerLevel level, ServerSubLevel subLevel, double dt) {

        var dampHandle = system.getPhysicsHandle(subLevel);
        Vector3d angVel = dampHandle.getAngularVelocity(new Vector3d());
        if (angVel.lengthSquared() > 0.0) {
            var linVelNow = dampHandle.getLinearVelocity(new Vector3d());
            double rotDrag = ROT_DRAG * (1.0 + Math.max(0.0, linVelNow.y));
            var pose0 = subLevel.logicalPose();
            Vector3d localAng = pose0.transformNormalInverse(angVel, new Vector3d());
            Vector3d localDamp = localAng.mul(-rotDrag * dt, new Vector3d());
            dampHandle.applyLinearAndAngularImpulse(new Vector3d(), localDamp, true);
        }
        BoatInputPayload in = null;
        BoatSeatEntity driverSeat = driverSeat(level, subLevel);
        if (driverSeat != null && driverSeat.getControllingPassenger() instanceof ServerPlayer driver) {
            in = BoatInput.LATEST.get(driver);
        }
        var plot = subLevel.getPlot();
        if (in == null) {
            var linNow = dampHandle.getLinearVelocity(new Vector3d());
            var angNow = dampHandle.getAngularVelocity(new Vector3d());
            dampHandle.addLinearAndAngularVelocity(new Vector3d(-linNow.x, 0.0, -linNow.z), angNow.negate());
            setPaddles(level, plot, 0, 0);
            return;
        }
        int rowBase = in.up() ? 1 : in.down() ? -1 : 0;
        int leftDir = rowBase;
        int rightDir = rowBase;
        if (in.right() && !in.left()) {
            if (rowBase > 0) {
                leftDir = 2;
            } else if (rowBase < 0) {
                rightDir = -2;
            } else {
                leftDir = 1;
            }
        } else if (in.left() && !in.right()) {
            if (rowBase > 0) {
                rightDir = 2;
            } else if (rowBase < 0) {
                leftDir = -2;
            } else {
                rightDir = 1;
            }
        }
        setPaddles(level, plot, leftDir, rightDir);

        var pose = subLevel.logicalPose();
        var orient = pose.orientation();

        Vector3d fwd = orient.transform(new Vector3d(0, 0, 1), new Vector3d());
        Vector3d right = orient.transform(new Vector3d(1, 0, 0), new Vector3d());
        Vector3d up = orient.transform(new Vector3d(0, 1, 0), new Vector3d());

        double[] split = supportSplit(level, pose, plot);
        double support = split[0] + split[1];
        var linNow = dampHandle.getLinearVelocity(new Vector3d());
        if (level.getBlockEntity(plot.getCenterBlock()) instanceof BoatHullBlockEntity be) {
            be.setSupported(support > 0.0);
        }

        double roll = (in.right() ? 1.0 : 0.0) - (in.left() ? 1.0 : 0.0);
        double pitch = (in.down() ? 1.0 : 0.0) - (in.up() ? 1.0 : 0.0);
        if (roll != 0.0 || pitch != 0.0) {
            double tilt = TILT_TORQUE * (1.0 + Math.max(0.0, linNow.y)) * (support <= 0.0 ? 1.0 / 1.1 : 1.0);
            Vector3d torque = new Vector3d(fwd).mul(roll * tilt * dt).add(new Vector3d(right).mul(pitch * tilt * dt));
            var localTorque = pose.transformNormalInverse(torque, new Vector3d());
            dampHandle.applyLinearAndAngularImpulse(new Vector3d(), localTorque, true);
        }

        if (support <= 0.0) {
            double yaw = (in.left() ? 1.0 : 0.0) - (in.right() ? 1.0 : 0.0);
            if (yaw != 0.0) {
                double factor = 1.0 + Math.max(0.0, linNow.y);
                Vector3d torque = new Vector3d(up).mul(yaw * MID_AIR_YAW_TORQUE * factor * dt);
                var localTorque = pose.transformNormalInverse(torque, new Vector3d());
                dampHandle.applyLinearAndAngularImpulse(new Vector3d(), localTorque, true);
            }
            return;
        }

        double driveFactor = split[0] + split[1] * 0.35;
        double grip = Math.max(0.0, up.y) * driveFactor;
        RigidBodyHandle handle = system.getPhysicsHandle(subLevel);
        if (split[1] > 0.0) {
            Vector3d dragImpulse = new Vector3d(-linNow.x, 0.0, -linNow.z).mul(split[1] * GROUND_DRAG * dt * subLevel.getMassTracker().getMass());
            var localDrag = pose.transformNormalInverse(dragImpulse, new Vector3d());
            handle.applyLinearAndAngularImpulse(localDrag, new Vector3d(), true);
        }

        double base = 0.0;
        if (in.up()) {
            base += PADDLE_FORCE;
        }
        if (in.down()) {
            base -= BACK_FORCE;
        }
        double diff = 0.0;
        if (in.right() && !in.left()) {
            diff += SIDE_FORCE;
        } else if (in.left() && !in.right()) {
            diff -= SIDE_FORCE;
        }
        if (!in.up() && !in.down() && diff != 0.0) {
            base += CREEP_FORCE;
        }
        double portForce = base + diff / 2.0;
        double starboardForce = base - diff / 2.0;
        applyStroke(handle, pose, plot, 0.55, fwd, portForce * grip * dt);
        applyStroke(handle, pose, plot, -0.55, fwd, starboardForce * grip * dt);
    }

    public static void jump(ServerLevel level, ServerSubLevel subLevel, int power) {
        if (!BOATS.containsKey(subLevel.getUniqueId())) {
            return;
        }
        var pose = subLevel.logicalPose();
        if (supportFactor(level, pose, subLevel.getPlot(), subLevel) <= 0.0) {
            return;
        }
        var system = SubLevelPhysicsSystem.get(level);
        if (system == null) {
            return;
        }
        var handle = system.getPhysicsHandle(subLevel);
        var linNow = handle.getLinearVelocity(new Vector3d());
        double g = Math.max(1.0, -DimensionPhysicsData.getGravity(level).y);
        double scale = Math.max(0.4, Math.min(1.0, power / 100.0));
        double vel = Math.sqrt(2.0 * g * 0.7) * scale;
        var angNow = handle.getAngularVelocity(new Vector3d());
        handle.addLinearAndAngularVelocity(new Vector3d(0.0, vel, 0.0), angNow.negate());
    }

    private static void applyStroke(RigidBodyHandle handle, Pose3dc pose, LevelPlot plot,
                                    double lateral, Vector3d fwd, double force) {
        if (force == 0.0) {
            return;
        }

        double comY = pose.rotationPoint().y() - Vec3.atLowerCornerOf(plot.getCenterBlock()).y;
        Vec3 bladePlot = plotPoint(plot, lateral, comY, -0.3);

        Vector3d localPoint = new Vector3d(bladePlot.x, bladePlot.y, bladePlot.z);
        Vector3d worldForce = new Vector3d(fwd).mul(force);
        Vector3d localForce = pose.transformNormalInverse(worldForce, new Vector3d());
        handle.applyImpulseAtPoint(localPoint, localForce);
    }

    private static void setPaddles(ServerLevel level, LevelPlot plot, int left, int right) {
        if (level.getBlockEntity(plot.getCenterBlock()) instanceof BoatHullBlockEntity be) {
            be.setPaddleState(left, right);
        }
    }

    public static void hurt(Level level, BlockPos plotPos, Player player, float amount) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return;
        }
        SubLevel subLevel = Sable.HELPER.getContaining(serverLevel, plotPos);
        if (subLevel == null || subLevel.isRemoved()) {
            return;
        }
        var serverSub = (ServerSubLevel) subLevel;
        float damage = DAMAGE.merge(subLevel.getUniqueId(), amount, Float::sum);
        if (damage >= 10.0F) {
            DAMAGE.remove(subLevel.getUniqueId());
            Vec3 globalPos = JOMLConversion.toMojang(subLevel.logicalPose().position());
            ItemStack stack = new ItemStack(Items.OAK_BOAT);
            serverLevel.playSound(null, globalPos.x, globalPos.y + 0.3, globalPos.z,
                    serverLevel.getBlockState(serverSub.getPlot().getCenterBlock()).getSoundType().getBreakSound(),
                    SoundSource.BLOCKS, 1.0F, 1.0F);
            removeBoat(serverLevel, serverSub);
            serverLevel.addFreshEntity(new ItemEntity(serverLevel,
                    globalPos.x, globalPos.y + 0.5, globalPos.z, stack));
        }
    }

    private static final double[][] KEEL_CORNERS = {{-0.55, 0.0, -0.85}, {0.55, 0.0, -0.85}, {-0.55, 0.0, 0.85}, {0.55, 0.0, 0.85}};

    private static double[] supportSplit(ServerLevel level, Pose3dc pose, LevelPlot plot) {
        int fluidCount = 0;
        int ground = 0;
        for (double[] corner : KEEL_CORNERS) {
            Vec3 plotPos = plotPoint(plot, corner[0], corner[1], corner[2]);
            Vec3 world = pose.transformPosition(plotPos);
            FluidState fluid = level.getFluidState(BlockPos.containing(world.x, world.y, world.z));
            if (fluid.is(FluidTags.WATER)) {
                fluidCount++;
                continue;
            }
            BlockPos below = BlockPos.containing(world.x, world.y - 0.3, world.z);
            var shape = level.getBlockState(below).getCollisionShape(level, below);
            if (!shape.isEmpty() && world.y - (below.getY() + shape.max(Direction.Axis.Y)) <= 0.35) {
                ground++;
            }
        }
        return new double[]{fluidCount / 4.0, ground / 4.0};
    }

    private static double supportFactor(ServerLevel level, Pose3dc pose, LevelPlot plot, ServerSubLevel subLevel) {
        double[] s = supportSplit(level, pose, plot);
        return s[0] + s[1];
    }
}
