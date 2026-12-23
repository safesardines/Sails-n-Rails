package com.safesardines.sailsnrails.boat;

import com.safesardines.sailsnrails.SailsnRailsApi;
import com.safesardines.sailsnrails.network.BoatInput;
import com.safesardines.sailsnrails.network.BoatInputPayload;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.companion.math.JOMLConversion;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.physics.config.dimension_physics.DimensionPhysicsData;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.plot.LevelPlot;
import dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem;
import java.util.HashMap;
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
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;

public final class BoatPhysics {

    static final double PADDLE_FORCE = 13.7;
    static final double BACK_FORCE = 10.6;
    static final double CREEP_FORCE = 2.0;
    static final double SIDE_FORCE = 19.0;
    static final double GROUND_DRAG = 12.0;
    static final double WATER_DRAG = 0.29;
    public static final double ROT_DRAG = 2.6;
    static final double TILT_TORQUE = 1.15;
    static final double MID_AIR_YAW_TORQUE = 4.0;

    static final double SEGMENT_DISPLACEMENT = 0.090;
    static final double EXTRA_GRAVITY = 5.0;
    static final double SEGMENT_HEIGHT = 0.1875;
    static final double SEGMENT_VERTICAL_DRAG = 0.95;

    private static final double[][] KEEL_CORNERS = {{-0.55, 0.0, -0.85}, {0.55, 0.0, -0.85}, {-0.55, 0.0, 0.85}, {0.55, 0.0, 0.85}};

    private static final class Anchor {
        final Vector3d pos = new Vector3d();
        final Quaterniond orient = new Quaterniond();
    }

    private static final Map<UUID, Anchor> ANCHORS = new HashMap<>();
    private static final Map<UUID, Double> SUBMERGED_FRAC = new HashMap<>();
    private static final Map<UUID, float[]> PADDLE_PHASE = new HashMap<>();

    private BoatPhysics() {
    }

    static void applyThrust(SubLevelPhysicsSystem system, ServerLevel level, ServerSubLevel subLevel, double dt) {

        var dampHandle = system.getPhysicsHandle(subLevel);
        if (dampHandle == null) {
            return;
        }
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
        BoatSeatEntity driverSeat = BoatRiders.driverSeat(level, subLevel);
        if (driverSeat != null && driverSeat.getControllingPassenger() instanceof ServerPlayer driver) {
            in = BoatInput.latest(driver);
        }
        applyBuoyancy(dampHandle, level, subLevel, dt, in != null);
        var plot = subLevel.getPlot();
        if (in == null) {
            var linNow = dampHandle.getLinearVelocity(new Vector3d());
            var angNow = dampHandle.getAngularVelocity(new Vector3d());
            dampHandle.addLinearAndAngularVelocity(new Vector3d(-linNow.x, 0.0, -linNow.z), angNow.negate());
            var anchorPose = subLevel.logicalPose();
            Anchor anchor = ANCHORS.get(subLevel.getUniqueId());
            if (anchor == null) {
                if (supportFactor(level, anchorPose, plot, subLevel) > 0.0) {
                    anchor = new Anchor();
                    anchor.pos.set(anchorPose.position());
                    anchor.orient.set(anchorPose.orientation());
                    ANCHORS.put(subLevel.getUniqueId(), anchor);
                }
            } else {
                var curPos = anchorPose.position();
                double dx = curPos.x() - anchor.pos.x();
                double dz = curPos.z() - anchor.pos.z();
                var curQ = anchorPose.orientation();
                double qDot = Math.abs(curQ.x() * anchor.orient.x() + curQ.y() * anchor.orient.y() + curQ.z() * anchor.orient.z() + curQ.w() * anchor.orient.w());
                if (dx * dx + dz * dz > 0.0625 || qDot < 0.999) {
                    dampHandle.teleport(new Vector3d(anchor.pos.x(), curPos.y(), anchor.pos.z()), anchor.orient);
                }
            }
            setPaddles(level, plot, 0, 0);
            return;
        }
        ANCHORS.remove(subLevel.getUniqueId());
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
            double tilt = TILT_TORQUE * (1.0 + Math.min(Math.max(0.0, linNow.y), 2.0)) * (support <= 0.0 ? 1.0 / 1.1 : 1.0);
            Vector3d torque = new Vector3d(fwd).mul(roll * tilt * dt).add(new Vector3d(right).mul(pitch * tilt * dt));
            var localTorque = pose.transformNormalInverse(torque, new Vector3d());
            dampHandle.applyLinearAndAngularImpulse(new Vector3d(), localTorque, true);
        }

        if (support <= 0.0) {
            double yaw = (in.left() ? 1.0 : 0.0) - (in.right() ? 1.0 : 0.0);
            if (yaw != 0.0) {
                double factor = 1.0 + Math.min(Math.max(0.0, linNow.y), 2.0);
                Vector3d torque = new Vector3d(up).mul(yaw * MID_AIR_YAW_TORQUE * factor * dt);
                var localTorque = pose.transformNormalInverse(torque, new Vector3d());
                dampHandle.applyLinearAndAngularImpulse(new Vector3d(), localTorque, true);
            }
            double dampF = 1.0 - Math.pow(0.96, dt * 20.0);
            Vector3d dragImpulse = new Vector3d(-linNow.x * dampF, 0.0, -linNow.z * dampF).mul(subLevel.getMassTracker().getMass());
            var localDrag = pose.transformNormalInverse(dragImpulse, new Vector3d());
            dampHandle.applyLinearAndAngularImpulse(localDrag, new Vector3d(), true);
            return;
        }

        double driveFactor = split[0] + split[1] * 0.35;
        double grip = Math.max(0.0, up.y) * driveFactor;
        RigidBodyHandle handle = dampHandle;
        if (split[1] > 0.0) {
            Vector3d dragImpulse = new Vector3d(-linNow.x, 0.0, -linNow.z).mul(split[1] * GROUND_DRAG * dt * subLevel.getMassTracker().getMass());
            var localDrag = pose.transformNormalInverse(dragImpulse, new Vector3d());
            handle.applyLinearAndAngularImpulse(localDrag, new Vector3d(), true);
        }

        if (split[0] > 0.0) {
            double frac = SUBMERGED_FRAC.get(subLevel.getUniqueId());
            double unweighted = Mth.clamp(1.0 - frac / 0.68, 0.0, 1.0);
            if (unweighted > 0.0) {
                double vh = Math.hypot(linNow.x, linNow.z);
                if (vh > 0.01) {
                    Vector3d dragImpulse = new Vector3d(-linNow.x, 0.0, -linNow.z)
                            .mul(WATER_DRAG * split[0] * unweighted * vh * dt * subLevel.getMassTracker().getMass());
                    var localDrag = pose.transformNormalInverse(dragImpulse, new Vector3d());
                    handle.applyLinearAndAngularImpulse(localDrag, new Vector3d(), true);
                }
            }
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

    private static void applyBuoyancy(RigidBodyHandle handle, ServerLevel level, ServerSubLevel subLevel, double dt, boolean useWaves) {
        var pose = subLevel.logicalPose();
        var plot = subLevel.getPlot();
        var comPlot = pose.rotationPoint();
        Vector3d com = pose.transformPosition(comPlot, new Vector3d());
        var linVel = handle.getLinearVelocity(new Vector3d());
        double g = Math.max(1.0, -DimensionPhysicsData.getGravity(level).y);
        double segBuoyancy = SEGMENT_DISPLACEMENT * g;
        double timeSec = level.getGameTime() / 20.0;
        float[] segRate = new float[1];
        var surfaceProvider = SailsnRailsApi.surfaceProvider();

        Vector3d totalImpulse = new Vector3d();
        Vector3d totalTorque = new Vector3d();
        Vector3d r = new Vector3d();
        Vector3d segImpulse = new Vector3d();
        Vector3d segTorque = new Vector3d();
        Vector3d segLocal = new Vector3d();
        Vector3d segWorld = new Vector3d();
        double fracSum = 0.0;
        BlockPos.MutableBlockPos scan = new BlockPos.MutableBlockPos();
        var centerBlock = plot.getCenterBlock();
        double cornerX = centerBlock.getX();
        double cornerY = centerBlock.getY();
        double cornerZ = centerBlock.getZ();
        double[] waveCache = new double[9];
        float[] rateCache = new float[9];
        int[] waveScanX = new int[9];
        int[] waveScanY = new int[9];
        int[] waveScanZ = new int[9];
        boolean[] waveReady = new boolean[9];
        double[] stillCache = new double[9];
        int[] stillBx = new int[9];
        int[] stillBy = new int[9];
        int[] stillBz = new int[9];
        int[] stillScanX = new int[9];
        int[] stillScanY = new int[9];
        int[] stillScanZ = new int[9];
        boolean[] stillReady = new boolean[9];
        for (int iy = 0; iy < 3; iy++) {
            for (int ix = 0; ix < 3; ix++) {
                for (int iz = 0; iz < 3; iz++) {
                    segLocal.set(cornerX + (ix - 1) * 0.55, cornerY + 0.09375 + iy * SEGMENT_HEIGHT, cornerZ + (iz - 1) * 0.85);
                    pose.transformPosition(segLocal, segWorld);
                    int col = ix * 3 + iz;
                    int bx = Mth.floor(segWorld.x);
                    int by = Mth.floor(segWorld.y);
                    int bz = Mth.floor(segWorld.z);
                    double still;
                    if (stillReady[col] && stillBx[col] == bx && stillBy[col] == by && stillBz[col] == bz) {
                        still = stillCache[col];
                        scan.set(stillScanX[col], stillScanY[col], stillScanZ[col]);
                    } else {
                        still = surfaceY(level, segWorld.x, segWorld.y, segWorld.z, scan);
                        stillCache[col] = still;
                        stillBx[col] = bx;
                        stillBy[col] = by;
                        stillBz[col] = bz;
                        stillScanX[col] = scan.getX();
                        stillScanY[col] = scan.getY();
                        stillScanZ[col] = scan.getZ();
                        stillReady[col] = true;
                    }
                    if (Double.isNaN(still)) {
                        continue;
                    }
                    double wave;
                    float rate;
                    if (waveReady[col] && waveScanX[col] == scan.getX() && waveScanY[col] == scan.getY() && waveScanZ[col] == scan.getZ()) {
                        wave = waveCache[col];
                        rate = rateCache[col];
                    } else if (useWaves && surfaceProvider != null) {
                        segRate[0] = 0.0F;
                        wave = surfaceProvider.waveHeight(segWorld.x, segWorld.z, timeSec, level, scan, segRate);
                        rate = segRate[0];
                        waveCache[col] = wave;
                        rateCache[col] = rate;
                        waveScanX[col] = scan.getX();
                        waveScanY[col] = scan.getY();
                        waveScanZ[col] = scan.getZ();
                        waveReady[col] = true;
                    } else {
                        wave = 0.0;
                        rate = 0.0F;
                    }
                    double frac = Mth.clamp((still + wave - (segWorld.y - SEGMENT_HEIGHT / 2.0)) / SEGMENT_HEIGHT, 0.0, 1.0);
                    fracSum += frac;
                    if (frac <= 0.0) {
                        continue;
                    }
                    r.set(segWorld.x - com.x, segWorld.y - com.y, segWorld.z - com.z);
                    double buoyForce = segBuoyancy * frac;
                    double dragForce = -SEGMENT_VERTICAL_DRAG * frac * (linVel.y - rate);
                    totalImpulse.add(0.0, (buoyForce + dragForce) * dt, 0.0);
                    totalTorque.add(r.cross(segImpulse.set(0.0, buoyForce * dt, 0.0), segTorque));
                }
            }
        }
        SUBMERGED_FRAC.put(subLevel.getUniqueId(), fracSum / 27.0);
        totalImpulse.y += -EXTRA_GRAVITY * subLevel.getMassTracker().getMass() * dt;
        if (totalImpulse.lengthSquared() > 0.0) {
            var localImpulse = pose.transformNormalInverse(totalImpulse, new Vector3d());
            var localTorque = pose.transformNormalInverse(totalTorque, new Vector3d());
            handle.applyLinearAndAngularImpulse(localImpulse, localTorque, true);
        }
    }

    private static double surfaceY(ServerLevel level, double worldX, double worldY, double worldZ, BlockPos.MutableBlockPos scan) {
        int bx = Mth.floor(worldX);
        int by = Mth.floor(worldY);
        int bz = Mth.floor(worldZ);
        scan.set(bx, by, bz);
        FluidState state = level.getFluidState(scan);
        if (state.is(FluidTags.WATER) && state.getHeight(level, scan) >= 0.8F) {
            int top = by;
            while (top < by + 16) {
                scan.set(bx, top + 1, bz);
                FluidState above = level.getFluidState(scan);
                if (!above.is(FluidTags.WATER) || above.getHeight(level, scan) < 0.8F) {
                    break;
                }
                top++;
            }
            scan.set(bx, top, bz);
            return top + level.getFluidState(scan).getHeight(level, scan);
        }
        for (int yy = by + 2; yy > by - 6; yy--) {
            scan.set(bx, yy, bz);
            state = level.getFluidState(scan);
            if (state.is(FluidTags.WATER) && state.getHeight(level, scan) >= 0.8F) {
                return yy + state.getHeight(level, scan);
            }
        }
        return Double.NaN;
    }

    static void jump(ServerLevel level, ServerSubLevel subLevel, int power) {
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
        double frac = SUBMERGED_FRAC.getOrDefault(subLevel.getUniqueId(), 0.0);
        double scale = Math.max(0.4, Math.min(1.0, power / 100.0));
        double vel = Math.sqrt(2.0 * g * 0.7) * scale * (1.0 + 2.6 * frac);
        handle.addLinearAndAngularVelocity(new Vector3d(0.0, Math.max(0.0, vel - linNow.y), 0.0), new Vector3d());
    }

    private static void applyStroke(RigidBodyHandle handle, Pose3dc pose, LevelPlot plot,
                                    double lateral, Vector3d fwd, double force) {
        if (force == 0.0) {
            return;
        }

        double comY = pose.rotationPoint().y() - Vec3.atLowerCornerOf(plot.getCenterBlock()).y;
        Vec3 bladePlot = SublevelBoats.plotPoint(plot, lateral, comY, -0.3);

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

    static void tickPaddleSounds(ServerLevel level, ServerSubLevel subLevel, double dt) {
        if (!(level.getBlockEntity(subLevel.getPlot().getCenterBlock()) instanceof BoatHullBlockEntity be)) {
            return;
        }
        int[] dirs = {be.paddleLeft, be.paddleRight};
        if (dirs[0] == 0 && dirs[1] == 0) {
            float[] parked = PADDLE_PHASE.get(subLevel.getUniqueId());
            if (parked != null) {
                parked[0] = 0.0F;
                parked[1] = 0.0F;
            }
            return;
        }
        float[] phases = PADDLE_PHASE.computeIfAbsent(subLevel.getUniqueId(), k -> new float[2]);
        var pose = subLevel.logicalPose();
        Vec3 pos = JOMLConversion.toMojang(pose.position());
        var orient = pose.orientation();
        double fwdX = 2.0 * (orient.x() * orient.z() + orient.w() * orient.y());
        double fwdZ = 1.0 - 2.0 * (orient.x() * orient.x() + orient.y() * orient.y());
        double fhLen = Math.hypot(fwdX, fwdZ);
        double fhx = fhLen > 1.0E-6 ? fwdX / fhLen : 0.0;
        double fhz = fhLen > 1.0E-6 ? fwdZ / fhLen : 1.0;
        double[] split = null;
        for (int i = 0; i < 2; i++) {
            if (dirs[i] == 0) {
                phases[i] = 0.0F;
                continue;
            }
            float prev = phases[i];
            float next = prev + (float) (Math.PI / 8.0) * (float) (dt * 20.0);
            phases[i] = next;
            double twoPi = Math.PI * 2.0;
            if (prev % twoPi > Math.PI / 4.0 || next % twoPi < Math.PI / 4.0) {
                continue;
            }
            if (split == null) {
                split = supportSplit(level, pose, subLevel.getPlot());
            }
            var event = split[0] > 0.0 ? SoundEvents.BOAT_PADDLE_WATER
                    : split[1] > 0.0 ? SoundEvents.BOAT_PADDLE_LAND : null;
            if (event == null) {
                continue;
            }
            double ox = i == 1 ? -fhz : fhz;
            double oz = i == 1 ? fhx : -fhx;
            level.playSound(null, pos.x + ox, pos.y + 0.3, pos.z + oz, event,
                    SoundSource.NEUTRAL, 1.0F, 0.8F + 0.4F * level.getRandom().nextFloat());
        }
    }

    static void clear(UUID id) {
        ANCHORS.remove(id);
        SUBMERGED_FRAC.remove(id);
        PADDLE_PHASE.remove(id);
    }

    static void clearAll() {
        ANCHORS.clear();
        SUBMERGED_FRAC.clear();
        PADDLE_PHASE.clear();
    }

    private static double[] supportSplit(ServerLevel level, Pose3dc pose, LevelPlot plot) {
        int fluidCount = 0;
        int ground = 0;
        for (double[] corner : KEEL_CORNERS) {
            Vec3 plotPos = SublevelBoats.plotPoint(plot, corner[0], corner[1], corner[2]);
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
