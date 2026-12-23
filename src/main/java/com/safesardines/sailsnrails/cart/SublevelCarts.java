package com.safesardines.sailsnrails.cart;

import com.safesardines.sailsnrails.SailsnRails;
import com.safesardines.sailsnrails.boat.BoatPhysics;
import com.safesardines.sailsnrails.network.BoatInput;
import com.safesardines.sailsnrails.network.BoatInputPayload;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.JOMLConversion;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.neoforge.event.ForgeSablePrePhysicsTickEvent;
import dev.ryanhcode.sable.physics.config.dimension_physics.DimensionPhysicsData;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.plot.LevelPlot;
import dev.ryanhcode.sable.sublevel.plot.ServerLevelPlot;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.level.block.PoweredRailBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.RailShape;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.joml.Quaterniond;
import org.joml.Vector3d;

public final class SublevelCarts {

    static final double CONTACT_OFFSET = 0.4;
    static final double SPEED_SCALE = 0.75;
    static final double LAND_SPEED_BPT = 0.35 * SPEED_SCALE;
    static final double WATER_SPEED_BPT = 0.2 * SPEED_SCALE;
    static final double MAX_SPEED_WATER_MS = 4.0 * SPEED_SCALE;
    static final double DERAIL_FLIP_RATE = 4.0;
    static final double CART_GRAVITY_MS2 = 0.05 * 400.0;
    static final double CART_GRAVITY_WATER_MS2 = 0.005 * 400.0;
    static final String KEEP_VANILLA = "sailsnrails_keep_vanilla";

    private static final Map<RailShape, Vec3i[]> EXITS = new EnumMap<>(RailShape.class);

    static {
        EXITS.put(RailShape.NORTH_SOUTH, new Vec3i[]{new Vec3i(0, 0, -1), new Vec3i(0, 0, 1)});
        EXITS.put(RailShape.EAST_WEST, new Vec3i[]{new Vec3i(-1, 0, 0), new Vec3i(1, 0, 0)});
        EXITS.put(RailShape.ASCENDING_EAST, new Vec3i[]{new Vec3i(-1, -1, 0), new Vec3i(1, 0, 0)});
        EXITS.put(RailShape.ASCENDING_WEST, new Vec3i[]{new Vec3i(-1, 0, 0), new Vec3i(1, -1, 0)});
        EXITS.put(RailShape.ASCENDING_NORTH, new Vec3i[]{new Vec3i(0, 0, -1), new Vec3i(0, -1, 1)});
        EXITS.put(RailShape.ASCENDING_SOUTH, new Vec3i[]{new Vec3i(0, -1, -1), new Vec3i(0, 0, 1)});
        EXITS.put(RailShape.SOUTH_EAST, new Vec3i[]{new Vec3i(0, 0, 1), new Vec3i(1, 0, 0)});
        EXITS.put(RailShape.SOUTH_WEST, new Vec3i[]{new Vec3i(0, 0, 1), new Vec3i(-1, 0, 0)});
        EXITS.put(RailShape.NORTH_WEST, new Vec3i[]{new Vec3i(0, 0, -1), new Vec3i(-1, 0, 0)});
        EXITS.put(RailShape.NORTH_EAST, new Vec3i[]{new Vec3i(0, 0, -1), new Vec3i(1, 0, 0)});
    }

    private static final Map<UUID, ServerSubLevel> CARTS = new HashMap<>();

    private static final class FrameState {
        double axisSign = 1.0;
        boolean facingBack;
        final Vector3d simPos = new Vector3d();
        final Vector3d simDelta = new Vector3d();
        final Vector3d lastBottom = new Vector3d();
        boolean simInit;
        boolean onRail;
        boolean occupied;
        Player driver;
        AbstractMinecart passDummy;
        final Quaterniond quat = new Quaterniond();
        boolean quatInit;
        final Vector3d desiredVel = new Vector3d();
        final Quaterniond prevQuat = new Quaterniond();
        boolean desiredInit;
        long lastSimTick = -1;
        long lastSyncTick = -1;
        double substepAccum;
        double prevComLocalY = Double.NaN;
        boolean comJumped;
        boolean recoverPending;
        boolean jumpAirborne;
        boolean jumpArmed;
        boolean jumpLandWide;
        double jumpStartY;
        double jumpSurfaceOff;
        double jumpPrevGap = Double.NaN;
    }

    private static final Map<UUID, FrameState> FRAMES = new HashMap<>();
    private static final List<AbstractMinecart> PENDING = new ArrayList<>();

    private SublevelCarts() {
    }

    private record TrackInfo(Vec3 projected, BlockPos railPos, BlockState state, RailShape shape, Vec3i exit1, Vec3i exit2) {
    }

    private static Vec3 projectOnRail(int i, int j, int k, Vec3i e1, Vec3i e2, double x, double z) {
        double d0 = i + 0.5 + e1.getX() * 0.5;
        double d1 = j + 0.0625 + e1.getY() * 0.5;
        double d2 = k + 0.5 + e1.getZ() * 0.5;
        double d3 = i + 0.5 + e2.getX() * 0.5;
        double d4 = j + 0.0625 + e2.getY() * 0.5;
        double d5 = k + 0.5 + e2.getZ() * 0.5;
        double d6 = d3 - d0;
        double d7 = (d4 - d1) * 2.0;
        double d8 = d5 - d2;
        double d9;
        if (d6 == 0.0) {
            d9 = z - k;
        } else if (d8 == 0.0) {
            d9 = x - i;
        } else {
            d9 = ((x - d0) * d6 + (z - d2) * d8) * 2.0;
        }
        d9 = Mth.clamp(d9, 0.0, 1.0);
        double py = d1 + d7 * d9;
        if (d7 < 0.0) {
            py++;
        } else if (d7 > 0.0) {
            py += 0.5;
        }
        return new Vec3(d0 + d6 * d9, py, d2 + d8 * d9);
    }

    private static TrackInfo trackAt(Level level, double x, double y, double z) {
        int i = Mth.floor(x);
        int j0 = Mth.floor(y);
        int k = Mth.floor(z);
        var probe = new BlockPos.MutableBlockPos();
        int vanillaJ = level.getBlockState(probe.set(i, j0 - 1, k)).is(BlockTags.RAILS) ? j0 - 1 : j0;
        for (int n = 0; n < 3; n++) {
            int j = n == 0 ? vanillaJ : (n == 1 ? j0 + 1 : j0 - 1);
            BlockState state = level.getBlockState(probe.set(i, j, k));
            if (BaseRailBlock.isRail(state)) {
                BlockPos pos = new BlockPos(i, j, k);
                RailShape shape = ((BaseRailBlock) state.getBlock()).getRailDirection(state, level, pos, null);
                Vec3i[] exits = EXITS.get(shape);
                return new TrackInfo(projectOnRail(i, j, k, exits[0], exits[1], x, z), pos, state, shape, exits[0], exits[1]);
            }
        }
        return null;
    }

    private static TrackInfo vanillaTrackAt(Level level, double x, double y, double z) {
        int i = Mth.floor(x);
        int j = Mth.floor(y);
        int k = Mth.floor(z);
        var probe = new BlockPos.MutableBlockPos();
        if (level.getBlockState(probe.set(i, j - 1, k)).is(BlockTags.RAILS)) {
            j--;
        }
        BlockState state = level.getBlockState(probe.set(i, j, k));
        if (!BaseRailBlock.isRail(state)) {
            return null;
        }
        BlockPos pos = new BlockPos(i, j, k);
        RailShape shape = ((BaseRailBlock) state.getBlock()).getRailDirection(state, level, pos, null);
        Vec3i[] exits = EXITS.get(shape);
        return new TrackInfo(projectOnRail(i, j, k, exits[0], exits[1], x, z), pos, state, shape, exits[0], exits[1]);
    }

    private static Vec3 plotPoint(LevelPlot plot, double x, double y, double z) {
        Vec3 corner = Vec3.atLowerCornerOf(plot.getCenterBlock());
        return new Vec3(corner.x + x, corner.y + y, corner.z + z);
    }

    private static List<MinecartSeatEntity> seats(ServerLevel level, ServerSubLevel subLevel) {
        Vec3 corner = Vec3.atLowerCornerOf(subLevel.getPlot().getCenterBlock());
        List<MinecartSeatEntity> out = new ArrayList<>();
        for (MinecartSeatEntity seat : level.getEntitiesOfClass(MinecartSeatEntity.class, new AABB(corner.x - 2, corner.y - 1, corner.z - 2, corner.x + 2, corner.y + 2, corner.z + 2))) {
            if (Sable.HELPER.getContaining(seat) == subLevel) {
                out.add(seat);
            }
        }
        return out;
    }

    private static MinecartSeatEntity seatAt(ServerLevel level, ServerSubLevel subLevel, Vec3 localOffset) {
        MinecartSeatEntity seat = new MinecartSeatEntity(level);
        Vec3 pos = plotPoint(subLevel.getPlot(), localOffset.x, localOffset.y, localOffset.z);
        seat.setPos(pos.x, pos.y, pos.z);
        level.addFreshEntity(seat);
        return seat;
    }

    public static void onEntityJoin(EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide() || !(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        if (event.getEntity() instanceof AbstractMinecart cart
                && cart.getType() == EntityType.MINECART) {
            CompoundTag persistent = cart.getPersistentData();
            if (persistent.getBoolean(KEEP_VANILLA)) {
                return;
            }
            PENDING.add(cart);
        } else if (event.getEntity() instanceof LivingEntity living) {
            for (ServerSubLevel sub : CARTS.values()) {
                if (sub.getLevel() != level || sub.isRemoved()) {
                    continue;
                }
                if (level.getBlockEntity(sub.getPlot().getCenterBlock()) instanceof MinecartHullBlockEntity be && be.riders.contains(living.getUUID())) {
                    syncRiders(level, sub, be, seats(level, sub), FRAMES.get(sub.getUniqueId()), true);
                }
            }
        }
    }

    public static boolean convert(ServerLevel level, AbstractMinecart cart) {
        if (cart.isRemoved() || cart.getType() != EntityType.MINECART) {
            return false;
        }
        CompoundTag persistent = cart.getPersistentData();
        if (persistent.getBoolean(KEEP_VANILLA)) {
            return false;
        }
        if (Sable.HELPER.getContaining(cart) != null) {
            return false;
        }
        CompoundTag tag = cart.saveWithoutId(new CompoundTag());
        List<Entity> passengers = List.copyOf(cart.getPassengers());
        Vec3 delta = cart.getDeltaMovement();
        Vec3 pos = cart.position();
        float yaw = cart.getYRot();
        float damage = cart.getDamage();
        int hurtTime = cart.getHurtTime();
        int hurtDir = cart.getHurtDir();
        Quaterniond orientation = new Quaterniond().rotateY(-Math.toRadians(yaw));
        TrackInfo atSpawn = trackAt(level, pos.x, pos.y, pos.z);
        if (atSpawn != null) {
            Vector3d axisU = new Vector3d(atSpawn.exit2().getX() - atSpawn.exit1().getX(), 0, atSpawn.exit2().getZ() - atSpawn.exit1().getZ()).normalize();
            Vector3d f0 = orientation.transform(new Vector3d(0, 0, 1), new Vector3d());
            if (f0.dot(axisU) < 0.0) {
                axisU.negate();
            }
            Vec3 fs = sampleAlongTrack(level, atSpawn.projected(), CONTACT_OFFSET, axisU);
            Vec3 bs = sampleAlongTrack(level, atSpawn.projected(), -CONTACT_OFFSET, axisU);
            Vector3d tanDiff = new Vector3d(fs.x - bs.x, fs.y - bs.y, fs.z - bs.z);
            if (tanDiff.lengthSquared() > 1.0E-6 && Double.isFinite(tanDiff.x + tanDiff.y + tanDiff.z)) {
                Vector3d tan = tanDiff.normalize();
                orientation = new Quaterniond().rotateY(Math.atan2(tan.x, tan.z))
                        .mul(new Quaterniond().rotateX(-Math.asin(Mth.clamp(tan.y, -1.0, 1.0))));
            }
        }
        Pose3d pose = new Pose3d();
        pose.position().set(pos.x, pos.y + 0.4, pos.z);
        pose.orientation().set(orientation);

        SubLevelContainer container = SubLevelContainer.getContainer(level);
        ServerSubLevel subLevel = (ServerSubLevel) container.allocateNewSubLevel(pose);
        LevelPlot plot = subLevel.getPlot();
        plot.newEmptyChunk(plot.getCenterChunk());
        BlockPos centerBlock = plot.getCenterBlock();
        subLevel.logicalPose().rotationPoint().set(centerBlock.getX() + 0.5, centerBlock.getY() + 0.4, centerBlock.getZ());
        plot.getEmbeddedLevelAccessor().setBlock(new BlockPos(0, 0, -1), SailsnRails.MINECART_HULL.get().defaultBlockState().setValue(MinecartHullBlock.HALF, MinecartHullBlock.Half.BACK), 3);
        plot.getEmbeddedLevelAccessor().setBlock(new BlockPos(0, 0, 0), SailsnRails.MINECART_HULL.get().defaultBlockState().setValue(MinecartHullBlock.HALF, MinecartHullBlock.Half.FRONT), 3);
        subLevel.updateLastPose();
        subLevel.updateMergedMassData(1.0f);
        var convertSystem = SubLevelPhysicsSystem.get(level);
        if (convertSystem != null) {
            convertSystem.getPipeline().onStatsChanged(subLevel);
        }
        if (!(level.getBlockEntity(plot.getCenterBlock()) instanceof MinecartHullBlockEntity be)) {
            container.removeSubLevel(subLevel, SubLevelRemovalReason.REMOVED);
            return false;
        }
        be.cartTag = tag;
        be.damage = damage;
        be.hurtTime = hurtTime;
        be.hurtDir = hurtDir;
        be.deltaX = delta.x;
        be.deltaZ = delta.z;
        be.setChanged();
        for (Entity passenger : passengers) {
            passenger.stopRiding();
        }
        cart.discard();
        CARTS.put(subLevel.getUniqueId(), subLevel);

        MinecartSeatEntity seat = seatAt(level, subLevel, new Vec3(0.5, 0.094, 0.0));
        for (Entity passenger : passengers) {
            if (!passenger.isRemoved()) {
                passenger.startRiding(seat, true);
            }
        }
        var system = SubLevelPhysicsSystem.get(level);
        if (system != null) {
            var handle = system.getPhysicsHandle(subLevel);
            if (handle != null) {
                handle.addLinearAndAngularVelocity(new Vector3d(delta.x * 20.0, delta.y * 20.0, delta.z * 20.0), new Vector3d());
            }
        }
        return true;
    }

    public static boolean board(Level level, BlockPos plotPos, Player player) {
        if (!(level instanceof ServerLevel serverLevel) || !(player instanceof ServerPlayer serverPlayer)) {
            return true;
        }
        ServerSubLevel subLevel = (ServerSubLevel) Sable.HELPER.getContaining(serverLevel, plotPos);
        if (subLevel == null || subLevel.isRemoved()) {
            return false;
        }
        CARTS.putIfAbsent(subLevel.getUniqueId(), subLevel);
        if (serverPlayer.getVehicle() instanceof MinecartSeatEntity) {
            return true;
        }
        Vec3 pos = plotPoint(subLevel.getPlot(), 0.5, 0.094, 0.0);
        List<MinecartSeatEntity> existing = seats(serverLevel, subLevel);
        MinecartSeatEntity seat = existing.isEmpty() ? seatAt(serverLevel, subLevel, new Vec3(0.5, 0.094, 0.0)) : existing.get(0);
        seat.setPos(pos.x, pos.y, pos.z);
        serverPlayer.startRiding(seat, true);
        return true;
    }

    public static void jump(ServerLevel level, ServerSubLevel subLevel, int power) {
        FrameState frame = FRAMES.get(subLevel.getUniqueId());
        if (frame == null || subLevel.isRemoved() || frame.jumpAirborne) {
            return;
        }
        if (!(level.getBlockEntity(subLevel.getPlot().getCenterBlock()) instanceof MinecartHullBlockEntity be)) {
            return;
        }
        var pose = subLevel.logicalPose();
        Vec3 bottom = pose.transformPosition(plotPoint(subLevel.getPlot(), 0.5, 0.0, 0.0));
        double frac = 0.0;
        boolean supported = frame.onRail;
        if (!supported) {
            for (double lx : new double[]{0.2, 0.5, 0.8}) {
                for (double lz : new double[]{-0.3, 0.0, 0.3}) {
                    Vec3 sample = pose.transformPosition(plotPoint(subLevel.getPlot(), lx, 0.0, lz));
                    BlockPos below = BlockPos.containing(sample.x, sample.y - 0.3, sample.z);
                    var fluid = level.getFluidState(below);
                    if (fluid.is(FluidTags.WATER) || fluid.is(FluidTags.LAVA)) {
                        supported = true;
                        frac = Math.max(frac, Mth.clamp(fluid.getHeight(level, below), 0.0, 1.0));
                    } else {
                        var shape = level.getBlockState(below).getCollisionShape(level, below);
                        if (!shape.isEmpty() && sample.y - (below.getY() + shape.max(Direction.Axis.Y)) <= 0.35) {
                            supported = true;
                        }
                    }
                }
            }
        }
        if (!supported) {
            return;
        }
        var system = SubLevelPhysicsSystem.get(level);
        if (system == null) {
            return;
        }
        var handle = system.getPhysicsHandle(subLevel);
        double scale = Math.max(0.4, Math.min(1.0, power / 100.0));
        double vel = Math.sqrt(2.0 * CART_GRAVITY_MS2 * 1.4) * scale * (1.0 + 2.6 * frac);
        var angNow = handle.getAngularVelocity(new Vector3d());
        handle.addLinearAndAngularVelocity(new Vector3d(0.0, vel, 0.0), angNow.negate());
        TrackInfo atJump = vanillaTrackAt(level, bottom.x, bottom.y, bottom.z);
        frame.jumpAirborne = true;
        frame.jumpArmed = false;
        frame.jumpPrevGap = Double.NaN;
        frame.jumpStartY = bottom.y;
        frame.jumpSurfaceOff = atJump != null ? bottom.y - atJump.projected().y : 0.0;
    }

    private static List<Entity> takePassengers(ServerLevel level, ServerSubLevel subLevel) {
        List<Entity> passengers = new ArrayList<>();
        for (MinecartSeatEntity seat : seats(level, subLevel)) {
            passengers.addAll(seat.getPassengers());
        }
        for (Entity passenger : passengers) {
            passenger.stopRiding();
        }
        return passengers;
    }

    private static void removeCart(ServerLevel level, ServerSubLevel subLevel) {
        for (MinecartSeatEntity seat : seats(level, subLevel)) {
            for (Entity passenger : List.copyOf(seat.getPassengers())) {
                passenger.stopRiding();
            }
            seat.discard();
        }
        CARTS.remove(subLevel.getUniqueId());
        FRAMES.remove(subLevel.getUniqueId());
        SubLevelContainer.getContainer(level).removeSubLevel(subLevel, SubLevelRemovalReason.REMOVED);
    }

    // todo: remove this once shit don't suck
    public static boolean unconvertAt(Level level, BlockPos plotPos, Player player) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return true;
        }
        ServerSubLevel subLevel = (ServerSubLevel) Sable.HELPER.getContaining(serverLevel, plotPos);
        if (subLevel == null || subLevel.isRemoved()) {
            return false;
        }
        unconvert(serverLevel, subLevel, false);
        return true;
    }

    private static void unconvert(ServerLevel level, ServerSubLevel subLevel, boolean destroyed) {
        var plot = subLevel.getPlot();
        if (!(level.getBlockEntity(plot.getCenterBlock()) instanceof MinecartHullBlockEntity be) || be.cartTag == null) {
            removeCart(level, subLevel);
            return;
        }
        CompoundTag tag = be.cartTag.copy();
        tag.remove("Passengers");
        Vec3 entityPos = subLevel.logicalPose().transformPosition(plotPoint(plot, 0.5, 0.0, 0.0));
        TrackInfo atPos = trackAt(level, entityPos.x, entityPos.y, entityPos.z);
        if (atPos != null) {
            entityPos = atPos.projected();
        }
        Vector3d fwd = subLevel.logicalPose().orientation().transform(new Vector3d(0, 0, 1), new Vector3d());
        float yaw = (float) Math.toDegrees(Math.atan2(-fwd.x, fwd.z));
        double deltaY = 0.0;
        var system0 = SubLevelPhysicsSystem.get(level);
        if (system0 != null) {
            var handle0 = system0.getPhysicsHandle(subLevel);
            if (handle0 != null) {
                deltaY = handle0.getLinearVelocity(new Vector3d()).y / 20.0;
            }
        }
        double savedDeltaX = be.deltaX;
        double savedDeltaZ = be.deltaZ;
        var cart = EntityType.MINECART.create(level);
        if (cart == null) {
            return;
        }
        cart.load(tag);
        List<Entity> passengers = takePassengers(level, subLevel);
        removeCart(level, subLevel);

        cart.setPos(entityPos.x, entityPos.y, entityPos.z);
        cart.setDeltaMovement(savedDeltaX, deltaY, savedDeltaZ);
        cart.setYRot(yaw);
        cart.setDamage(be.damage);
        cart.setHurtTime(be.hurtTime);
        cart.setHurtDir(be.hurtDir);
        if (destroyed) {
            var name = cart.getCustomName();
            cart.discard();
            if (level.getGameRules().getBoolean(GameRules.RULE_DOENTITYDROPS)) {
                ItemStack stack = new ItemStack(Items.MINECART);
                if (name != null) {
                    stack.set(DataComponents.CUSTOM_NAME, name);
                }
                level.addFreshEntity(new ItemEntity(level, entityPos.x, entityPos.y + 0.5, entityPos.z, stack));
            }
            return;
        }
        cart.getPersistentData().putBoolean(KEEP_VANILLA, true);
        level.addFreshEntity(cart);
        for (Entity passenger : passengers) {
            if (!passenger.isRemoved()) {
                passenger.startRiding(cart, true);
            }
        }
    }

    public static void hurtAttack(Level level, BlockPos pos, Player player) {
        float scale = player.getAttackStrengthScale(0.5F);
        float amount = (float) (player.getAttributeValue(Attributes.ATTACK_DAMAGE) * (0.2 + 0.8 * scale * scale));
        hurt(level, pos, player, amount);
    }

    public static void hurt(Level level, BlockPos plotPos, Player player, float amount) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return;
        }
        ServerSubLevel subLevel = (ServerSubLevel) Sable.HELPER.getContaining(serverLevel, plotPos);
        if (subLevel == null || subLevel.isRemoved()) {
            return;
        }
        CARTS.putIfAbsent(subLevel.getUniqueId(), subLevel);
        if (!(serverLevel.getBlockEntity(subLevel.getPlot().getCenterBlock()) instanceof MinecartHullBlockEntity be)) {
            return;
        }
        be.hurtDir = -be.hurtDir;
        be.hurtTime = 10;
        be.damage += amount * 10.0F;
        be.syncClient();
        boolean creative = player != null && player.getAbilities().instabuild;
        if (creative) {
            takePassengers(serverLevel, subLevel);
            removeCart(serverLevel, subLevel);
        } else if (be.damage > 40.0F) {
            Vec3 breakPos = JOMLConversion.toMojang(subLevel.logicalPose().position());
            serverLevel.playSound(null, breakPos.x, breakPos.y + 0.3, breakPos.z,
                    serverLevel.getBlockState(subLevel.getPlot().getCenterBlock()).getSoundType().getBreakSound(),
                    SoundSource.BLOCKS, 1.0F, 1.0F);
            unconvert(serverLevel, subLevel, true);
        }
    }

    private static AbstractMinecart passCart(ServerLevel level, ServerSubLevel subLevel) {
        FrameState frame = FRAMES.computeIfAbsent(subLevel.getUniqueId(), id -> new FrameState());
        if (frame.passDummy == null || frame.passDummy.level() != level || frame.passDummy.isRemoved()) {
            frame.passDummy = EntityType.MINECART.create(level);
        }
        return frame.passDummy;
    }

    public static AbstractMinecart detectorDummy(ServerLevel level, BlockPos pos) {
        AABB box = new AABB(pos.getX() + 0.2, pos.getY(), pos.getZ() + 0.2, pos.getX() + 0.8, pos.getY() + 0.8, pos.getZ() + 0.8);
        for (ServerSubLevel subLevel : CARTS.values()) {
            if (subLevel.getLevel() != level || subLevel.isRemoved()) {
                continue;
            }
            Vec3 origin = subLevel.logicalPose().transformPosition(plotPoint(subLevel.getPlot(), 0.5, 0.0, 0.0));
            if (box.contains(origin.x, origin.y, origin.z)) {
                var cart = passCart(level, subLevel);
                if (cart != null) {
                    cart.moveTo(origin.x, origin.y, origin.z);
                }
                return cart;
            }
        }
        return null;
    }

    public static void onServerTick(ServerTickEvent.Post event) {
        List<AbstractMinecart> pending = new ArrayList<>(PENDING);
        PENDING.clear();
        for (AbstractMinecart cart : pending) {
            if (!cart.isRemoved() && cart.level() instanceof ServerLevel cartLevel) {
                convert(cartLevel, cart);
            }
        }
        for (ServerLevel level : event.getServer().getAllLevels()) {
            var container = SubLevelContainer.getContainer(level);
            if (container == null) {
                continue;
            }
            for (SubLevel sub : container.getAllSubLevels()) {
                if (sub instanceof ServerSubLevel serverSub
                        && level.getBlockEntity(serverSub.getPlot().getCenterBlock()) instanceof MinecartHullBlockEntity) {
                    CARTS.putIfAbsent(serverSub.getUniqueId(), serverSub);
                }
            }
            for (ServerSubLevel subLevel : new ArrayList<>(CARTS.values())) {
                if (subLevel.isRemoved()) {
                    CARTS.remove(subLevel.getUniqueId());
                    FRAMES.remove(subLevel.getUniqueId());
                    continue;
                }
                if (subLevel.getLevel() != level) {
                    continue;
                }
                if (container.getSubLevel(subLevel.getUniqueId()) == null) {
                    CARTS.remove(subLevel.getUniqueId());
                    FRAMES.remove(subLevel.getUniqueId());
                    continue;
                }
                if (!(level.getBlockEntity(subLevel.getPlot().getCenterBlock()) instanceof MinecartHullBlockEntity be)) {
                    CARTS.remove(subLevel.getUniqueId());
                    FRAMES.remove(subLevel.getUniqueId());
                    continue;
                }
                boolean changed = false;
                if (be.damage > 0.0F) {
                    be.damage = Math.max(0.0F, be.damage - 1.0F);
                    changed = true;
                }
                if (be.hurtTime > 0) {
                    be.hurtTime--;
                    be.syncClient();
                    changed = true;
                }
                FrameState fs = FRAMES.get(subLevel.getUniqueId());
                if (Math.abs(be.deltaX) > 1.0E-4 || Math.abs(be.deltaZ) > 1.0E-4) {
                    changed = true;
                }
                if (fs != null && fs.recoverPending) {
                    var sys = SubLevelPhysicsSystem.get(level);
                    if (sys != null) {
                        try {
                            var pipeline = sys.getPipeline();
                            pipeline.remove(subLevel);
                            subLevel.buildMassTracker();
                            pipeline.add(subLevel, subLevel.logicalPose());
                            if (subLevel.getPlot() instanceof ServerLevelPlot serverPlot) {
                                for (var holder : serverPlot.getLoadedChunks()) {
                                    var chunk = holder.getChunk();
                                    var global = chunk.getPos();
                                    var sections = chunk.getSections();
                                    for (int si = 0; si < chunk.getSectionsCount(); si++) {
                                        var section = sections[si];
                                        if (!section.hasOnlyAir()) {
                                            pipeline.handleChunkSectionAddition(section, global.x, chunk.getSectionYFromSectionIndex(si), global.z, true);
                                        }
                                    }
                                }
                            }
                            fs.recoverPending = false;
                        } catch (RuntimeException e) {
                        }
                    }
                }
                if (changed) {
                    be.setChanged();
                }
            }
        }
    }

    public static void onServerStopping(ServerStoppingEvent event) {
        CARTS.clear();
        FRAMES.clear();
        PENDING.clear();
    }

    public static void onServerTickPre(ServerTickEvent.Pre event) {
        for (ServerLevel level : event.getServer().getAllLevels()) {
            var container = SubLevelContainer.getContainer(level);
            if (container == null) {
                continue;
            }
            var system = SubLevelPhysicsSystem.get(level);
            for (ServerSubLevel tracked : new ArrayList<>(CARTS.values())) {
                ServerSubLevel subLevel = (ServerSubLevel) container.getSubLevel(tracked.getUniqueId());
                if (subLevel == null || subLevel.isRemoved() || subLevel.getLevel() != level) {
                    continue;
                }
                if (!(level.getBlockEntity(subLevel.getPlot().getCenterBlock()) instanceof MinecartHullBlockEntity be)) {
                    continue;
                }
                FrameState frame = FRAMES.computeIfAbsent(subLevel.getUniqueId(), id -> new FrameState());
                var handle = system != null ? system.getPhysicsHandle(subLevel) : null;
                stepSim(level, subLevel, frame, be, handle);
            }
        }
    }

    private static boolean jumpSupported(ServerLevel level, ServerSubLevel subLevel, MinecartHullBlockEntity be) {
        var pose = subLevel.logicalPose();
        var plot = subLevel.getPlot();
        for (double lx : new double[]{0.2, 0.5, 0.8}) {
            for (double lz : new double[]{-0.3, 0.0, 0.3}) {
                Vec3 sample = pose.transformPosition(plotPoint(plot, lx, 0.0, lz));
                BlockPos below = BlockPos.containing(sample.x, sample.y - 0.3, sample.z);
                var belowFluid = level.getFluidState(below);
                if (belowFluid.is(FluidTags.WATER) || belowFluid.is(FluidTags.LAVA)) {
                    return true;
                }
                var shape = level.getBlockState(below).getCollisionShape(level, below);
                if (!shape.isEmpty() && sample.y - (below.getY() + shape.max(Direction.Axis.Y)) <= 0.35) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void syncRiders(ServerLevel level, ServerSubLevel subLevel, MinecartHullBlockEntity be, List<MinecartSeatEntity> seatList, FrameState frame, boolean forceRestore) {
        boolean window = forceRestore || frame == null || frame.lastSyncTick != level.getGameTime() - 1;
        if (frame != null) {
            frame.lastSyncTick = level.getGameTime();
        }
        Map<UUID, Boolean> live = new LinkedHashMap<>();
        for (MinecartSeatEntity seat : seatList) {
            for (Entity passenger : seat.getPassengers()) {
                live.put(passenger.getUUID(), passenger instanceof Player);
            }
        }
        if (window) {
            Vec3 seatPos = plotPoint(subLevel.getPlot(), 0.5, 0.094, 0.0);
            for (UUID stored : new ArrayList<>(be.riders)) {
                if (live.containsKey(stored)) {
                    continue;
                }
                Entity entity = level.getEntity(stored);
                if (entity == null || entity.isRemoved() || entity.getVehicle() != null) {
                    continue;
                }
                if (entity.position().distanceToSqr(seatPos) >= 16.0) {
                    continue;
                }
                MinecartSeatEntity seat = seatList.isEmpty() ? seatAt(level, subLevel, new Vec3(0.5, 0.094, 0.0)) : seatList.get(0);
                seat.setPos(seatPos.x, seatPos.y, seatPos.z);
                entity.startRiding(seat, true);
                live.put(stored, entity instanceof Player);
            }
        }
        List<UUID> keep = new ArrayList<>(live.keySet());
        for (UUID stored : be.riders) {
            if (!live.containsKey(stored) && be.riderPlayers.contains(stored) && level.getServer().getPlayerList().getPlayer(stored) == null) {
                keep.add(stored);
            }
        }
        if (!keep.equals(be.riders)) {
            be.riders.clear();
            be.riders.addAll(keep);
            be.riderPlayers.clear();
            for (UUID rider : keep) {
                if (live.getOrDefault(rider, true)) {
                    be.riderPlayers.add(rider);
                }
            }
            be.setChanged();
        }
    }

    private static void stepSim(ServerLevel level, ServerSubLevel subLevel, FrameState frame, MinecartHullBlockEntity be, RigidBodyHandle handle) {
        var plot = subLevel.getPlot();
        Vec3 originWorld = subLevel.logicalPose().transformPosition(plotPoint(plot, 0.5, 0.0, 0.0));
        if (frame.jumpAirborne) {
            TrackInfo below = trackAt(level, originWorld.x, originWorld.y, originWorld.z);
            double gap = below != null ? originWorld.y - (below.projected().y + frame.jumpSurfaceOff) : Double.NaN;
            if (!frame.jumpArmed && (originWorld.y > frame.jumpStartY + 0.02 || gap > 0.02)) {
                frame.jumpArmed = true;
            }
            if (handle != null) {
                double vy = handle.getLinearVelocity(new Vector3d()).y;
                boolean landed = false;
                if (below != null) {
                    if (vy < 0.5 && !Double.isNaN(frame.jumpPrevGap) && frame.jumpPrevGap > 0.0 && gap <= 0.0) {
                        landed = true;
                        frame.jumpLandWide = true;
                    }
                    frame.jumpPrevGap = gap;
                } else {
                    frame.jumpPrevGap = Double.NaN;
                }
                if (!landed && vy < 0.5 && (below == null || gap <= 0.02) && jumpSupported(level, subLevel, be)) {
                    landed = true;
                    frame.jumpLandWide = below != null && originWorld.y > below.projected().y - 1.0;
                }
                if (landed) {
                    frame.jumpAirborne = false;
                    frame.jumpArmed = false;
                }
            }
            if (frame.jumpAirborne) {
                frame.onRail = false;
                return;
            }
        }
        if (!frame.simInit) {
            if (handle != null) {
                Vector3d v = handle.getLinearVelocity(new Vector3d());
                frame.simDelta.set(v.x / 20.0, 0.0, v.z / 20.0);
            } else {
                frame.simDelta.set(0.0, 0.0, 0.0);
            }
            frame.simInit = true;
        }
        boolean occupied = false;
        Player pushPlayer = null;
        List<MinecartSeatEntity> seatList = seats(level, subLevel);
        for (MinecartSeatEntity seat : seatList) {
            if (!seat.getPassengers().isEmpty()) {
                occupied = true;
                if (pushPlayer == null && seat.getFirstPassenger() instanceof Player p) {
                    pushPlayer = p;
                }
            }
        }
        double lastFactor = frame.occupied ? 0.75 : 1.0;
        frame.occupied = occupied;
        frame.driver = pushPlayer;
        syncRiders(level, subLevel, be, seatList, frame, false);
        boolean isWideLand = frame.jumpLandWide;
        frame.jumpLandWide = false;
        TrackInfo info = isWideLand || !frame.onRail
                ? trackAt(level, originWorld.x, originWorld.y, originWorld.z)
                : vanillaTrackAt(level, originWorld.x, originWorld.y, originWorld.z);
        boolean hasFallback = false;
        if (info == null && frame.onRail && !isWideLand) {
            TrackInfo retry = vanillaTrackAt(level, frame.simPos.x, frame.simPos.y, frame.simPos.z);
            if (retry != null) {
                double ex = retry.exit2().getX() - retry.exit1().getX();
                double ez = retry.exit2().getZ() - retry.exit1().getZ();
                double len2 = ex * ex + ez * ez;
                if (len2 > 0.0) {
                    double p1x = retry.railPos().getX() + 0.5 + retry.exit1().getX() * 0.5;
                    double p1z = retry.railPos().getZ() + 0.5 + retry.exit1().getZ() * 0.5;
                    double t = ((originWorld.x - p1x) * ex + (originWorld.z - p1z) * ez) * 2.0 / len2;
                    if (t > 0.0 && t < 1.0) {
                        info = retry;
                        hasFallback = true;
                    }
                }
            }
        }
        if (info == null) {
            if (frame.onRail && handle != null) {
                double massFactor = 1.0 / (1.0 + Math.max(0.0, subLevel.getMassTracker().getMass() - 0.325));
                var fluid = level.getFluidState(BlockPos.containing(originWorld.x, originWorld.y + 0.3, originWorld.z));
                double capBpt = (fluid.is(FluidTags.WATER) || fluid.is(FluidTags.LAVA) ? WATER_SPEED_BPT : LAND_SPEED_BPT) * massFactor;
                var vel = handle.getLinearVelocity(new Vector3d());
                handle.addLinearAndAngularVelocity(new Vector3d(
                        Mth.clamp(frame.simDelta.x, -capBpt, capBpt) * 20.0 - vel.x,
                        0.0,
                        Mth.clamp(frame.simDelta.z, -capBpt, capBpt) * 20.0 - vel.z), new Vector3d());
            }
            frame.onRail = false;
            return;
        }
        if (!hasFallback) {
            frame.simPos.set(originWorld.x, originWorld.y, originWorld.z);
        }
        if (frame.onRail && handle != null) {
            frame.simDelta.set((originWorld.x - frame.lastBottom.x) / lastFactor, 0.0, (originWorld.z - frame.lastBottom.z) / lastFactor);
        } else if (handle != null) {
            Vector3d v = handle.getLinearVelocity(new Vector3d());
            frame.simDelta.set(v.x / 20.0, 0.0, v.z / 20.0);
            frame.desiredInit = false;
            frame.quatInit = false;
        }
        frame.lastBottom.set(originWorld.x, originWorld.y, originWorld.z);
        frame.onRail = true;

        var simFluid = level.getFluidState(BlockPos.containing(frame.simPos.x, frame.simPos.y + 0.3, frame.simPos.z));
        boolean inFluid = simFluid.is(FluidTags.WATER) || simFluid.is(FluidTags.LAVA);
        double mass = subLevel.getMassTracker().getMass();
        double massFactor = 1.0 / (1.0 + Math.max(0.0, mass - 0.325));
        Vector3d delta = frame.simDelta;
        Vec3 startGetPos = info.projected();
        double slopeAdj = 0.0078125 * (inFluid ? 0.2 : 1.0);
        switch (info.shape()) {
            case ASCENDING_EAST -> delta.x -= slopeAdj;
            case ASCENDING_WEST -> delta.x += slopeAdj;
            case ASCENDING_NORTH -> delta.z += slopeAdj;
            case ASCENDING_SOUTH -> delta.z -= slopeAdj;
            default -> {
            }
        }
        double dx = info.exit2().getX() - info.exit1().getX();
        double dz = info.exit2().getZ() - info.exit1().getZ();
        double len = Math.hypot(dx, dz);
        if (len < 1.0E-6) {
            return;
        }
        double refX = delta.x;
        double refZ = delta.z;
        double refLen = Math.hypot(refX, refZ);
        double refDot = refX * dx + refZ * dz;
        if (refLen > 1.0E-6 && Math.abs(refDot) < 1.0E-4 * refLen * len) {
            var proj = info.projected();
            double x1 = info.railPos().getX() + 0.5 + info.exit1().getX() * 0.5;
            double z1 = info.railPos().getZ() + 0.5 + info.exit1().getZ() * 0.5;
            double x2 = info.railPos().getX() + 0.5 + info.exit2().getX() * 0.5;
            double z2 = info.railPos().getZ() + 0.5 + info.exit2().getZ() * 0.5;
            double d1 = (proj.x - x1) * (proj.x - x1) + (proj.z - z1) * (proj.z - z1);
            double d2 = (proj.x - x2) * (proj.x - x2) + (proj.z - z2) * (proj.z - z2);
            if (d2 < d1) {
                dx = -dx;
                dz = -dz;
            }
        } else if (refDot < 0.0) {
            dx = -dx;
            dz = -dz;
        }
        double horiz = Math.hypot(delta.x, delta.z);
        double capped = Math.min(2.0, horiz);
        delta.x = capped * dx / len;
        delta.z = capped * dz / len;

        boolean poweredRail = info.state().getBlock() instanceof PoweredRailBlock prb && !prb.isActivatorRail();
        boolean powered = poweredRail && info.state().getValue(PoweredRailBlock.POWERED);
        boolean brakingRail = poweredRail && !powered;
        boolean pushOff = false;
        if (pushPlayer != null) {
            Vec3 pd = pushPlayer.getDeltaMovement();
            double pdSq = pd.x * pd.x + pd.z * pd.z;
            double dSq = delta.x * delta.x + delta.z * delta.z;
            if (pdSq > 1.0E-4 && dSq < 0.01) {
                var pdWorld = subLevel.logicalPose().orientation().transform(new Vector3d(pd.x, 0.0, pd.z), new Vector3d());
                double axisX = dx / len;
                double axisZ = dz / len;
                double along = pdWorld.x * axisX + pdWorld.z * axisZ;
                if (Math.abs(along) > 1.0E-4) {
                    delta.x += axisX * along * 0.1;
                    delta.z += axisZ * along * 0.1;
                    pushOff = true;
                }
            }
        }

        if (brakingRail && !pushOff) {
            double hd = Math.hypot(delta.x, delta.z);
            if (hd < 0.03) {
                delta.set(0.0, 0.0, 0.0);
            } else {
                delta.x *= 0.5;
                delta.z *= 0.5;
            }
        }

        double slowFactor = 0.997;
        if (inFluid) {
            slowFactor *= 0.95;
        }
        delta.x *= slowFactor;
        delta.z *= slowFactor;
        delta.y = 0.0;

        Vec3 snapped = projectOnRail(info.railPos().getX(), info.railPos().getY(), info.railPos().getZ(), info.exit1(), info.exit2(), frame.simPos.x, frame.simPos.z);
        frame.simPos.set(snapped.x, snapped.y, snapped.z);
        double capBpt = (inFluid ? WATER_SPEED_BPT : LAND_SPEED_BPT) * massFactor;
        double factor = occupied ? 0.75 : 1.0;
        double moveX = Math.max(-capBpt, Math.min(capBpt, factor * delta.x));
        double moveZ = Math.max(-capBpt, Math.min(capBpt, factor * delta.z));
        Vec3 newGetPos = projectOnRail(info.railPos().getX(), info.railPos().getY(), info.railPos().getZ(), info.exit1(), info.exit2(), snapped.x + moveX, snapped.z + moveZ);
        double hd2 = Math.hypot(delta.x, delta.z);
        if (hd2 > 0.0) {
            double d17 = (startGetPos.y - newGetPos.y) * 0.05;
            double scale = (hd2 + d17) / hd2;
            delta.x *= scale;
            delta.z *= scale;
        }

        if (powered) {
            double speed = Math.hypot(delta.x, delta.z);
            if (speed > 0.01) {
                delta.x += delta.x / speed * 0.06 * massFactor;
                delta.z += delta.z / speed * 0.06 * massFactor;
            } else if (info.shape() == RailShape.EAST_WEST) {
                if (isConductor(level, info.railPos().west())) {
                    delta.x = 0.02 * massFactor;
                } else if (isConductor(level, info.railPos().east())) {
                    delta.x = -0.02 * massFactor;
                }
            } else if (info.shape() == RailShape.NORTH_SOUTH) {
                if (isConductor(level, info.railPos().north())) {
                    delta.z = 0.02 * massFactor;
                } else if (isConductor(level, info.railPos().south())) {
                    delta.z = -0.02 * massFactor;
                }
            }
        }

        moveX = Math.max(-capBpt, Math.min(capBpt, factor * delta.x));
        moveZ = Math.max(-capBpt, Math.min(capBpt, factor * delta.z));
        frame.simPos.x = snapped.x + moveX;
        frame.simPos.z = snapped.z + moveZ;
        newGetPos = projectOnRail(info.railPos().getX(), info.railPos().getY(), info.railPos().getZ(), info.exit1(), info.exit2(), frame.simPos.x, frame.simPos.z);
        TrackInfo movedInfo = vanillaTrackAt(level, frame.simPos.x, newGetPos.y, frame.simPos.z);
        if (movedInfo != null) {
            newGetPos = movedInfo.projected();
        }
        TrackInfo currentInfo = movedInfo != null ? movedInfo : info;
        frame.simPos.y = newGetPos.y + 0.06;

        int bx = Mth.floor(frame.simPos.x) - info.railPos().getX();
        int bz = Mth.floor(frame.simPos.z) - info.railPos().getZ();
        if (bx != 0 || bz != 0) {
            double hd3 = Math.hypot(delta.x, delta.z);
            delta.x = hd3 * bx;
            delta.z = hd3 * bz;
        }

        if (info.state().getBlock() instanceof BaseRailBlock railBlock) {
            passCart(level, subLevel);
            if (frame.passDummy != null) {
                double fwdX;
                double fwdZ;
                if (frame.quatInit) {
                    fwdX = 2.0 * (frame.quat.x() * frame.quat.z() + frame.quat.w() * frame.quat.y());
                    fwdZ = 1.0 - 2.0 * (frame.quat.x() * frame.quat.x() + frame.quat.y() * frame.quat.y());
                } else {
                    fwdX = delta.x;
                    fwdZ = delta.z;
                }
                frame.passDummy.setPos(frame.simPos.x, frame.simPos.y, frame.simPos.z);
                frame.passDummy.setYRot((float) Math.toDegrees(Math.atan2(-fwdX, fwdZ)));
                frame.passDummy.setDeltaMovement(delta.x, 0.0, delta.z);
                railBlock.onMinecartPass(info.state(), level, info.railPos(), frame.passDummy);
                if (Double.isFinite(frame.passDummy.getDeltaMovement().x) && Double.isFinite(frame.passDummy.getDeltaMovement().z)) {
                    delta.x = frame.passDummy.getDeltaMovement().x;
                    delta.z = frame.passDummy.getDeltaMovement().z;
                }
            }
        }

        be.deltaX = delta.x;
        be.deltaZ = delta.z;

        if (info.state().getBlock() instanceof PoweredRailBlock prb && prb.isActivatorRail() && info.state().getValue(PoweredRailBlock.POWERED)) {
            for (MinecartSeatEntity seat : seatList) {
                for (Entity passenger : List.copyOf(seat.getPassengers())) {
                    passenger.stopRiding();
                }
            }
            if (be.hurtTime == 0) {
                be.hurtDir = -be.hurtDir;
                be.hurtTime = 10;
                be.damage = 50.0F;
                be.syncClient();
            }
        }

        if (handle != null) {
            var pose = subLevel.logicalPose();
            Vec3 corner = Vec3.atLowerCornerOf(plot.getCenterBlock());
            var comPlot = pose.rotationPoint();
            double comLocalY = comPlot.y() - corner.y;
            var orientNow = pose.orientation();
            double fwdX = 2.0 * (orientNow.x() * orientNow.z() + orientNow.w() * orientNow.y());
            double fwdZ = 1.0 - 2.0 * (orientNow.x() * orientNow.x() + orientNow.y() * orientNow.y());
            double axisX = currentInfo.exit2().getX() - currentInfo.exit1().getX();
            double axisZ = currentInfo.exit2().getZ() - currentInfo.exit1().getZ();
            double axisLen = Math.sqrt(axisX * axisX + axisZ * axisZ);
            axisX /= axisLen;
            axisZ /= axisLen;
            double axisDot = fwdX * axisX + fwdZ * axisZ;
            if (!frame.quatInit) {
                frame.facingBack = false;
            }
            double dLen = Math.hypot(delta.x, delta.z);
            if (!frame.quatInit || Math.abs(axisDot) < 0.2) {
                if (dLen > 1.0E-4) {
                    double travelDot = delta.x * axisX + delta.z * axisZ;
                    axisDot = (frame.facingBack ? -travelDot : travelDot) / dLen;
                }
                if (Math.abs(axisDot) < 0.2) {
                    var proj = newGetPos;
                    double x1 = currentInfo.railPos().getX() + 0.5 + currentInfo.exit1().getX() * 0.5;
                    double z1 = currentInfo.railPos().getZ() + 0.5 + currentInfo.exit1().getZ() * 0.5;
                    double x2 = currentInfo.railPos().getX() + 0.5 + currentInfo.exit2().getX() * 0.5;
                    double z2 = currentInfo.railPos().getZ() + 0.5 + currentInfo.exit2().getZ() * 0.5;
                    double d1 = (proj.x - x1) * (proj.x - x1) + (proj.z - z1) * (proj.z - z1);
                    double d2 = (proj.x - x2) * (proj.x - x2) + (proj.z - z2) * (proj.z - z2);
                    double dir = d2 < d1 ? -1.0 : 1.0;
                    if (frame.facingBack) {
                        dir = -dir;
                    }
                    axisDot = dir;
                }
            }
            if (axisDot < -0.2) {
                frame.axisSign = -1.0;
            } else if (axisDot > 0.2) {
                frame.axisSign = 1.0;
            }
            axisX *= frame.axisSign;
            axisZ *= frame.axisSign;
            if (dLen > 1.0E-4) {
                frame.facingBack = axisX * delta.x + axisZ * delta.z < 0.0;
            }
            Quaterniond prevQuatCopy = new Quaterniond(frame.quat);
            if (!frame.quatInit || Math.hypot(delta.x, delta.z) >= 1.0E-4) {
                Vector3d axisSigned = new Vector3d(axisX, 0.0, axisZ);
                Vec3 frontSample = sampleAlongTrack(level, newGetPos, CONTACT_OFFSET, axisSigned);
                Vec3 backSample = sampleAlongTrack(level, newGetPos, -CONTACT_OFFSET, axisSigned);
                Vector3d tangentDiff = new Vector3d(frontSample.x - backSample.x, frontSample.y - backSample.y, frontSample.z - backSample.z);
                Vector3d rawTangent = tangentDiff.lengthSquared() > 1.0E-6 && Double.isFinite(tangentDiff.x + tangentDiff.y + tangentDiff.z)
                        ? tangentDiff.normalize() : new Vector3d(axisSigned);
                Quaterniond rawQuat = new Quaterniond().rotateY(Math.atan2(rawTangent.x, rawTangent.z))
                        .mul(new Quaterniond().rotateX(-Math.asin(Mth.clamp(rawTangent.y, -1.0, 1.0))));
                if (!Double.isFinite(rawQuat.x()) || !Double.isFinite(rawQuat.y()) || !Double.isFinite(rawQuat.z()) || !Double.isFinite(rawQuat.w())) {
                    rawQuat = new Quaterniond().rotateY(Math.atan2(axisSigned.x, axisSigned.z));
                }
                double pitchSin = Math.abs(Mth.clamp(rawTangent.y, -1.0, 1.0));
                double pitchCos = Math.sqrt(1.0 - pitchSin * pitchSin);
                double clearY = currentInfo.railPos().getY() + 0.03 - 0.14 * pitchCos + 0.625 * pitchSin;
                if (frame.simPos.y < clearY) {
                    frame.simPos.y = clearY;
                }
                if (!frame.quatInit) {
                    frame.quat.set(rawQuat);
                    frame.quatInit = true;
                } else {
                    double qDot = Math.abs(frame.quat.x() * rawQuat.x() + frame.quat.y() * rawQuat.y() + frame.quat.z() * rawQuat.z() + frame.quat.w() * rawQuat.w());
                    if (qDot < 0.924) {
                        frame.quat.set(rawQuat);
                    } else {
                        frame.quat.slerp(rawQuat, 1.0 - Math.exp(-0.05 * 30.0), frame.quat);
                    }
                }
            }
            Vector3d offsetLocal = new Vector3d(comPlot.x() - corner.x - 0.5, comLocalY, comPlot.z() - corner.z);
            frame.desiredVel.set(frame.simPos).sub(pose.position());
            frame.quat.transform(offsetLocal);
            frame.desiredVel.add(offsetLocal).mul(20.0);
            if (frame.desiredInit) {
                frame.prevQuat.set(prevQuatCopy);
            } else {
                frame.prevQuat.set(frame.quat);
                frame.desiredInit = true;
            }
        }
    }

    public static void prePhysicsTick(ForgeSablePrePhysicsTickEvent event) {
        SubLevelPhysicsSystem system = event.getPhysicsSystem();
        ServerLevel level = system.getLevel();
        double dt = event.getTimeStep();
        SubLevelContainer container = SubLevelContainer.getContainer(level);

        for (ServerSubLevel tracked : new ArrayList<>(CARTS.values())) {
            ServerSubLevel subLevel = (ServerSubLevel) container.getSubLevel(tracked.getUniqueId());
            if (subLevel == null || subLevel.isRemoved() || subLevel.getLevel() != level) {
                continue;
            }
            applyCart(system, level, subLevel, dt);
        }
    }

    private static boolean isConductor(Level level, BlockPos pos) {
        return level.getBlockState(pos).isRedstoneConductor(level, pos);
    }

    private static Vec3 sampleAlongTrack(Level level, Vec3 from, double signedDist, Vector3d axisSigned) {
        Vec3 p = from;
        double remaining = signedDist;
        for (int iter = 0; iter < 6 && Math.abs(remaining) > 1.0E-4; iter++) {
            TrackInfo seg = trackAt(level, p.x, p.y, p.z);
            if (seg == null) {
                break;
            }
            double sx = seg.railPos().getX() + 0.5 + seg.exit1().getX() * 0.5;
            double sz = seg.railPos().getZ() + 0.5 + seg.exit1().getZ() * 0.5;
            double ex = seg.railPos().getX() + 0.5 + seg.exit2().getX() * 0.5;
            double ez = seg.railPos().getZ() + 0.5 + seg.exit2().getZ() * 0.5;
            double d1 = seg.railPos().getY() + 0.0625 + seg.exit1().getY() * 0.5;
            double d4 = seg.railPos().getY() + 0.0625 + seg.exit2().getY() * 0.5;
            double d7 = (d4 - d1) * 2.0;
            double adj = d7 < 0.0 ? 1.0 : (d7 > 0.0 ? 0.5 : 0.0);
            double sy = d1 + adj;
            double ey = d1 + d7 + adj;
            double dx = ex - sx;
            double dz = ez - sz;
            double len = Math.hypot(dx, dz);
            if (len < 1.0E-6) {
                break;
            }
            double dot = dx * axisSigned.x + dz * axisSigned.z;
            double travelSign = Math.signum(remaining);
            double t = ((p.x - sx) * dx + (p.z - sz) * dz) / (len * len);
            double effDir;
            if (Math.abs(dot) > 1.0E-6) {
                double dirSign = dot >= 0.0 ? 1.0 : -1.0;
                effDir = dirSign * travelSign;
            } else {
                effDir = t < 0.5 ? 1.0 : -1.0;
            }
            double toEnd = effDir > 0.0 ? (1.0 - t) * len : t * len;
            if (toEnd < 0.0) {
                toEnd = 0.0;
            }
            if (Math.abs(remaining) <= toEnd) {
                double nt = t + effDir * Math.abs(remaining) / len;
                nt = Math.max(0.0, Math.min(1.0, nt));
                return projectOnRail(seg.railPos().getX(), seg.railPos().getY(), seg.railPos().getZ(), seg.exit1(), seg.exit2(), sx + dx * nt, sz + dz * nt);
            }
            double endT = effDir > 0.0 ? 1.0 : 0.0;
            double ux = dx / len * effDir;
            double uz = dz / len * effDir;
            p = new Vec3(sx + dx * endT + ux * 0.02, sy + (ey - sy) * endT, sz + dz * endT + uz * 0.02);
            remaining -= travelSign * toEnd;
        }
        return p;
    }

    private static void applyCart(SubLevelPhysicsSystem system, ServerLevel level, ServerSubLevel subLevel, double dt) {
        var plot = subLevel.getPlot();
        if (!(level.getBlockEntity(plot.getCenterBlock()) instanceof MinecartHullBlockEntity be)) {
            FRAMES.remove(subLevel.getUniqueId());
            return;
        }
        var handle = system.getPhysicsHandle(subLevel);
        if (handle == null) {
            return;
        }
        var pose = subLevel.logicalPose();
        Vec3 corner = Vec3.atLowerCornerOf(plot.getCenterBlock());
        var comPlot = pose.rotationPoint();
        Vec3 com = pose.transformPosition(new Vec3(comPlot.x(), comPlot.y(), comPlot.z()));
        if (!Double.isFinite(com.x) || !Double.isFinite(com.y) || !Double.isFinite(com.z)) {
            FRAMES.remove(subLevel.getUniqueId());
            return;
        }
        double comLocalY = comPlot.y() - corner.y;
        double mass = subLevel.getMassTracker().getMass();
        if (mass <= 0.0) {
            return;
        }
        FrameState frame = FRAMES.computeIfAbsent(subLevel.getUniqueId(), id -> new FrameState());
        if (!Double.isNaN(frame.prevComLocalY) && Math.abs(comLocalY - frame.prevComLocalY) > 0.1) {
            frame.comJumped = true;
        }
        frame.prevComLocalY = comLocalY;
        if (frame.comJumped) {
            frame.comJumped = false;
            frame.recoverPending = true;
            system.getPipeline().onStatsChanged(subLevel);
        }
        Vec3 entityOrigin = pose.transformPosition(plotPoint(plot, 0.5, 0.0, 0.0));
        Vector3d bottom = new Vector3d(entityOrigin.x, entityOrigin.y, entityOrigin.z);
        Vector3d linVel = handle.getLinearVelocity(new Vector3d());
        be.deltaX = linVel.x / 20.0;
        be.deltaZ = linVel.z / 20.0;
        double g = Math.max(1.0, -DimensionPhysicsData.getGravity(level).y);
        double sdt = Math.min(dt, 0.05);
        if (!frame.onRail || !frame.simInit) {
            frame.onRail = false;
            frame.simInit = false;
            var fluidPos = BlockPos.containing(bottom.x, bottom.y + 0.3, bottom.z);
            var fluid = level.getFluidState(fluidPos);
            boolean water = fluid.is(FluidTags.WATER);
            boolean lava = fluid.is(FluidTags.LAVA);
            double cartGravity = (water || lava) ? CART_GRAVITY_WATER_MS2 : CART_GRAVITY_MS2;
            Vector3d impulse = new Vector3d(0, -(cartGravity - g) * mass * sdt, 0);
            if (lava) {
                double submerged = fluidPos.getY() + fluid.getHeight(level, fluidPos) - bottom.y;
                if (submerged > 0.0) {
                    impulse.y += Mth.clamp(submerged * 24.0 - linVel.y * 6.0, 0.0, 20.0) * mass * sdt;
                }
            }
            double cap = (water || lava) ? MAX_SPEED_WATER_MS : Double.POSITIVE_INFINITY;
            double clampedX = Mth.clamp(linVel.x, -cap, cap);
            double clampedZ = Mth.clamp(linVel.z, -cap, cap);
            impulse.x += (clampedX - linVel.x) * mass;
            impulse.z += (clampedZ - linVel.z) * mass;
            double scale = Math.pow(0.95, sdt * 20.0) - 1.0;
            if (frame.jumpAirborne) {
                impulse.y += linVel.y * scale * mass;
            } else {
                impulse.add(new Vector3d(clampedX, linVel.y, clampedZ).mul(scale * mass));
            }
            var local = pose.transformNormalInverse(impulse, new Vector3d());
            handle.applyLinearAndAngularImpulse(local, new Vector3d(), true);
            if (frame.occupied) {
                BoatInputPayload in = frame.driver instanceof ServerPlayer sp ? BoatInput.latest(sp) : null;
                double pitchIn = in == null ? 0.0 : (in.down() ? 1.0 : 0.0) - (in.up() ? 1.0 : 0.0);
                double rollIn = in == null ? 0.0 : (in.right() ? 1.0 : 0.0) - (in.left() ? 1.0 : 0.0);
                if (pitchIn != 0.0 || rollIn != 0.0) {
                    var orient = pose.orientation();
                    Vector3d desiredAng = new Vector3d();
                    if (pitchIn != 0.0) {
                        desiredAng.add(orient.transform(new Vector3d(1, 0, 0), new Vector3d()).mul(pitchIn * DERAIL_FLIP_RATE));
                    }
                    if (rollIn != 0.0) {
                        desiredAng.add(orient.transform(new Vector3d(0, 0, 1), new Vector3d()).mul(rollIn * DERAIL_FLIP_RATE));
                    }
                    Vector3d curAng = handle.getAngularVelocity(new Vector3d());
                    double f = 1.0 - Math.exp(-BoatPhysics.ROT_DRAG * sdt * 3.0);
                    handle.addLinearAndAngularVelocity(new Vector3d(), desiredAng.sub(curAng).mul(f, new Vector3d()));
                }
            }
            return;
        }

        long gt = level.getGameTime();
        if (gt != frame.lastSimTick) {
            frame.lastSimTick = gt;
            frame.substepAccum = 0.0;
        }
        frame.substepAccum += sdt;
        double alpha = Math.max(0.0, Math.min(1.0, frame.substepAccum * 20.0));
        Quaterniond interpQuat = new Quaterniond(frame.prevQuat).slerp(frame.quat, alpha, new Quaterniond());
        handle.teleport(pose.position(), interpQuat);
        Vector3d desiredVel = new Vector3d(frame.desiredVel);
        Vector3d curVel = handle.getLinearVelocity(new Vector3d());
        Vector3d curAng = handle.getAngularVelocity(new Vector3d());
        handle.addLinearAndAngularVelocity(desiredVel.sub(curVel, new Vector3d()), curAng.negate(new Vector3d()));
        var localUp = pose.transformNormalInverse(new Vector3d(0.0, g * mass * sdt, 0.0), new Vector3d());
        handle.applyLinearAndAngularImpulse(localUp, new Vector3d(), true);
        return;
    }
}
