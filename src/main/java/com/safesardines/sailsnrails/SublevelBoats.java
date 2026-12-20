package com.safesardines.sailsnrails;

import com.safesardines.sailsnrails.mixin.AbstractArrowAccessor;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.WaterAnimal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.entity.vehicle.ChestBoat;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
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
    static final double WATER_DRAG = 0.29;
    static final double ROT_DRAG = 2.6;
    static final double TILT_TORQUE = 1.15;
    static final double MID_AIR_YAW_TORQUE = 4.0;

    static final double SEGMENT_DISPLACEMENT = 0.090;
    static final double EXTRA_GRAVITY = 5.0;
    static final double SEGMENT_HEIGHT = 0.1875;
    static final double SEGMENT_VERTICAL_DRAG = 0.95;

    private static final Map<UUID, ServerSubLevel> BOATS = new HashMap<>();
    private static final Map<UUID, Long> RIDER_SYNC_TICKS = new HashMap<>();
    private static final List<Boat> PENDING_BOATS = new ArrayList<>();

    private static final class Anchor {
        final Vector3d pos = new Vector3d();
        final Quaterniond orient = new Quaterniond();
    }

    private static final Map<UUID, Anchor> ANCHORS = new HashMap<>();
    private static final Map<UUID, Float> DAMAGE = new HashMap<>();
    private static final Map<UUID, Double> SUBMERGED_FRAC = new HashMap<>();
    private static final Map<UUID, float[]> PADDLE_PHASE = new HashMap<>();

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
            accessor.setBlock(pos, SailsnRails.boatHullFor(boatType).defaultBlockState()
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
            if (boat instanceof ChestBoat || boat.getPassengers().isEmpty()) {
                convertBoat(level, boat);
            } else {
                PENDING_BOATS.add(boat);
            }
        } else if (event.getEntity() instanceof LivingEntity living) {
            for (ServerSubLevel sub : BOATS.values()) {
                if (sub.getLevel() != level || sub.isRemoved()) {
                    continue;
                }
                if (level.getBlockEntity(sub.getPlot().getCenterBlock()) instanceof BoatHullBlockEntity be && be.riderSlots.containsKey(living.getUUID())) {
                    syncBoatRiders(level, sub, true);
                }
            }
        }
    }

    private record ForeignBoat(String texture, String layer, boolean raft, String itemId, String particle) {
    }

    private static ForeignBoat foreignBoatType(Boat boat) {
        try {
            Object type = boat.getClass().getMethod("getBoatType").invoke(boat);
            if (type == null) {
                return null;
            }
            var typeClass = type.getClass();
            var texture = (ResourceLocation) typeClass.getMethod("getTexture").invoke(type);
            Object layerObj = typeClass.getMethod("getBoatModelLayerLocation").invoke(type);
            var layerLoc = (ResourceLocation) layerObj.getClass().getMethod("getModel").invoke(layerObj);
            var layerName = (String) layerObj.getClass().getMethod("getLayer").invoke(layerObj);
            boolean raft = (Boolean) typeClass.getMethod("isRaft").invoke(type);
            String itemId = null;
            String particle = null;
            try {
                Object item = typeClass.getMethod("getBoatItem").invoke(type);
                if (item != null) {
                    itemId = BuiltInRegistries.ITEM.getKey((Item) item).toString();
                }
            } catch (ReflectiveOperationException ignored) {
            }
            try {
                Object plankItem = typeClass.getMethod("getPlankItem").invoke(type);
                if (plankItem instanceof Item plank) {
                    var plankBlock = Block.byItem(plank);
                    if (plankBlock != Blocks.AIR) {
                        particle = BuiltInRegistries.BLOCK.getKey(plankBlock).toString();
                    }
                }
            } catch (ReflectiveOperationException ignored) {
            }
            return new ForeignBoat(texture.toString(), layerLoc + "#" + layerName, raft, itemId, particle);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    private static void convertBoat(ServerLevel level, Boat boat) {
        if (boat.isRemoved() || Sable.HELPER.getContaining(boat) != null) {
            return;
        }
        List<Entity> passengers = List.copyOf(boat.getPassengers());
        if (boat instanceof ChestBoat || boat.getClass().getSimpleName().contains("ChestBoat")) {
            for (Entity passenger : passengers) {
                passenger.stopRiding();
            }
            boat.discard();
            return;
        }
        String className = boat.getClass().getSimpleName();
        if (className.contains("FurnaceBoat") || className.contains("LargeBoat")) {
            return;
        }
        ForeignBoat foreign = foreignBoatType(boat);
        Boat.Type type = boat.getVariant();
        if (type == null) {
            type = Boat.Type.OAK;
        }
        Vec3 pos = boat.position();
        ServerSubLevel subLevel;
        try {
            subLevel = create(level, pos, boat.getYRot(), type);
            if (foreign != null && level.getBlockEntity(subLevel.getPlot().getCenterBlock()) instanceof BoatHullBlockEntity be) {
                be.boatTexture = foreign.texture();
                be.boatLayer = foreign.layer();
                be.boatRaft = foreign.raft();
                be.boatItemId = foreign.itemId();
                be.boatParticle = foreign.particle();
                be.setChanged();
                var center = subLevel.getPlot().getCenterBlock();
                level.sendBlockUpdated(center, be.getBlockState(), be.getBlockState(), 3);
            }
            var system = SubLevelPhysicsSystem.get(level);
            var handle = system != null ? system.getPhysicsHandle(subLevel) : null;
            if (handle != null) {
                Vec3 velocity = boat.getDeltaMovement();
                handle.addLinearAndAngularVelocity(new Vector3d(velocity.x, velocity.y, velocity.z), new Vector3d());
            }
        } catch (RuntimeException e) {
            return;
        }
        for (Entity passenger : passengers) {
            passenger.stopRiding();
        }
        boat.discard();
        BoatSeatEntity firstSeat = null;
        int seatCount = 0;
        for (Entity passenger : passengers) {
            if (!passenger.isAlive() || seatCount >= 2) {
                continue;
            }
            if (seatCount == 1 && firstSeat != null) {
                Vec3 firstPos = plotPoint(subLevel.getPlot(), 0.0, 0.19, 0.2);
                firstSeat.setPos(firstPos.x, firstPos.y, firstPos.z);
            }
            BoatSeatEntity seat = seatAt(level, subLevel, new Vec3(0.0, 0.19, seatCount == 0 ? 0.0 : -0.6));
            if (seatCount == 0) {
                firstSeat = seat;
            }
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

    private static final Map<UUID, List<BoatSeatEntity>> SEAT_CACHE = new HashMap<>();
    private static long seatCacheTick = Long.MIN_VALUE;

    private static List<BoatSeatEntity> seatsCached(ServerLevel level, ServerSubLevel subLevel) {
        long gt = level.getGameTime();
        if (gt != seatCacheTick) {
            SEAT_CACHE.clear();
            seatCacheTick = gt;
        }
        return SEAT_CACHE.computeIfAbsent(subLevel.getUniqueId(), id -> seats(level, subLevel));
    }

    private static BoatSeatEntity seatAt(ServerLevel level, ServerSubLevel subLevel, Vec3 localOffset) {
        BoatSeatEntity seat = new BoatSeatEntity(level);
        Vec3 pos = plotPoint(subLevel.getPlot(), localOffset.x, localOffset.y, localOffset.z);
        seat.setPos(pos.x, pos.y, pos.z);
        level.addFreshEntity(seat);
        return seat;
    }

    public static BoatSeatEntity driverSeat(ServerLevel level, ServerSubLevel subLevel) {
        BoatSeatEntity best = null;
        double bestZ = Double.NEGATIVE_INFINITY;
        double cornerZ = Vec3.atLowerCornerOf(subLevel.getPlot().getCenterBlock()).z;
        for (BoatSeatEntity candidate : seatsCached(level, subLevel)) {
            if (candidate.getControllingPassenger() instanceof ServerPlayer) {
                double z = candidate.getZ() - cornerZ;
                if (z > bestZ) {
                    bestZ = z;
                    best = candidate;
                }
            }
        }
        return best;
    }

    public static boolean isDriverSeat(ServerLevel level, ServerSubLevel subLevel, BoatSeatEntity seat) {
        return driverSeat(level, subLevel) == seat;
    }

    public static boolean board(Level level, BlockPos plotPos, Player player) {
        if (!(level instanceof ServerLevel serverLevel) || !(player instanceof ServerPlayer serverPlayer)) {
            return true;
        }
        ServerSubLevel subLevel = (ServerSubLevel) Sable.HELPER.getContaining(serverLevel, plotPos);
        if (subLevel == null || subLevel.isRemoved() || eyeSubmerged(serverLevel, subLevel)) {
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
        double offset = 0.0;
        if (others == 1) {
            double cornerZ = Vec3.atLowerCornerOf(subLevel.getPlot().getCenterBlock()).z;
            offset = -0.6;
            for (BoatSeatEntity seat : seats) {
                if (!seat.getPassengers().isEmpty()) {
                    double z = seat.getZ() - cornerZ;
                    if (z > -0.5) {
                        if (z < 0.1) {
                            Vec3 pos = plotPoint(subLevel.getPlot(), 0.0, 0.19, 0.2);
                            seat.setPos(pos.x, pos.y, pos.z);
                        }
                        offset = -0.6;
                    } else {
                        offset = 0.2;
                    }
                }
            }
        }
        for (BoatSeatEntity seat : seats) {
            if (seat.getPassengers().isEmpty()) {
                Vec3 pos = plotPoint(subLevel.getPlot(), 0.0, 0.19, offset);
                seat.setPos(pos.x, pos.y, pos.z);
                serverPlayer.startRiding(seat, true);
                return true;
            }
        }
        if (seats.size() >= 2) {
            return false;
        }
        BoatSeatEntity seat = seatAt(serverLevel, subLevel, new Vec3(0.0, 0.19, offset));
        serverPlayer.startRiding(seat, true);
        return true;
    }

    public static void tryBoardMob(ServerLevel level, BlockPos plotPos, LivingEntity mob) {
        if (mob.getVehicle() != null || mob instanceof WaterAnimal || mob.getBbWidth() >= 1.375F) {
            return;
        }
        ServerSubLevel subLevel = (ServerSubLevel) Sable.HELPER.getContaining(level, plotPos);
        if (subLevel == null || subLevel.isRemoved() || eyeSubmerged(level, subLevel)) {
            return;
        }
        if (driverSeat(level, subLevel) != null) {
            return;
        }
        BOATS.putIfAbsent(subLevel.getUniqueId(), subLevel);
        List<BoatSeatEntity> seats = seats(level, subLevel);
        int others = 0;
        for (BoatSeatEntity seat : seats) {
            others += seat.getPassengers().size();
        }
        if (others >= 2) {
            return;
        }
        double offset = 0.0;
        if (others == 1) {
            double cornerZ = Vec3.atLowerCornerOf(subLevel.getPlot().getCenterBlock()).z;
            offset = -0.6;
            for (BoatSeatEntity seat : seats) {
                if (!seat.getPassengers().isEmpty()) {
                    double z = seat.getZ() - cornerZ;
                    if (z > -0.5) {
                        if (z < 0.1) {
                            Vec3 pos = plotPoint(subLevel.getPlot(), 0.0, 0.19, 0.2);
                            seat.setPos(pos.x, pos.y, pos.z);
                        }
                        offset = -0.6;
                    } else {
                        offset = 0.2;
                    }
                }
            }
            if (mob instanceof Animal) {
                offset += 0.2;
            }
        }
        for (BoatSeatEntity seat : seats) {
            if (seat.getPassengers().isEmpty()) {
                Vec3 pos = plotPoint(subLevel.getPlot(), 0.0, 0.19, offset);
                seat.setPos(pos.x, pos.y, pos.z);
                mob.startRiding(seat, true);
                return;
            }
        }
        if (seats.size() < 2) {
            BoatSeatEntity seat = seatAt(level, subLevel, new Vec3(0.0, 0.19, offset));
            mob.startRiding(seat, true);
        }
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

    private static ItemStack boatDrop(ServerLevel level, ServerSubLevel subLevel) {
        if (level.getBlockEntity(subLevel.getPlot().getCenterBlock()) instanceof BoatHullBlockEntity be) {
            if (be.boatItemId != null) {
                var item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(be.boatItemId));
                if (item != null) {
                    return new ItemStack(item);
                }
                return new ItemStack(Items.OAK_BOAT);
            }
            return new ItemStack(SailsnRails.itemFor(be.boatType));
        }
        return new ItemStack(SailsnRails.itemFor(Boat.Type.OAK));
    }

    public static boolean pickup(Level level, BlockPos plotPos, Player player) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return true;
        }
        ServerSubLevel subLevel = (ServerSubLevel) Sable.HELPER.getContaining(serverLevel, plotPos);
        if (subLevel == null || subLevel.isRemoved()) {
            return false;
        }
        ItemStack stack = boatDrop(serverLevel, subLevel);
        removeBoat(serverLevel, subLevel);
        if (player instanceof ServerPlayer serverPlayer && !serverPlayer.getInventory().add(stack)) {
            serverPlayer.drop(stack, false);
        }
        return true;
    }

    private static void removeBoat(ServerLevel serverLevel, ServerSubLevel subLevel) {
        // this should stop duping i hope
        Vec3 corner = Vec3.atLowerCornerOf(subLevel.getPlot().getCenterBlock());
        var arrowBox = new AABB(corner.x - 2.5, corner.y - 1.0, corner.z - 2.5, corner.x + 2.5, corner.y + 2.5, corner.z + 2.5);
        for (AbstractArrow arrow : serverLevel.getEntitiesOfClass(AbstractArrow.class, arrowBox)) {
            if (Sable.HELPER.getContaining(serverLevel, arrow.position()) != subLevel) {
                continue;
            }
            var arrowAccessor = (AbstractArrowAccessor) arrow;
            if (!arrowAccessor.sailsnrails$inGround()) {
                continue;
            }
            if (arrow.pickup == AbstractArrow.Pickup.ALLOWED) {
                ItemStack stack = arrowAccessor.sailsnrails$getPickupItem();
                if (stack != null && !stack.isEmpty()) {
                    Vec3 worldPos = subLevel.logicalPose().transformPosition(arrow.position());
                    serverLevel.addFreshEntity(new ItemEntity(serverLevel, worldPos.x, worldPos.y, worldPos.z, stack.copy()));
                }
            }
            arrow.discard();
        }
        for (BoatSeatEntity seat : seats(serverLevel, subLevel)) {
            for (Entity passenger : List.copyOf(seat.getPassengers())) {
                passenger.stopRiding();
            }
            seat.discard();
        }
        BOATS.remove(subLevel.getUniqueId());
        RIDER_SYNC_TICKS.remove(subLevel.getUniqueId());
        ANCHORS.remove(subLevel.getUniqueId());
        DAMAGE.remove(subLevel.getUniqueId());
        SUBMERGED_FRAC.remove(subLevel.getUniqueId());
        PADDLE_PHASE.remove(subLevel.getUniqueId());
        SubLevelContainer.getContainer(serverLevel).removeSubLevel(subLevel, SubLevelRemovalReason.REMOVED);
    }

    private static void normalizeSeats(ServerSubLevel subLevel, List<BoatSeatEntity> seatList, double cornerZ) {
        int total = 0;
        int players = 0;
        BoatSeatEntity solo = null;
        BoatSeatEntity playerSeat = null;
        BoatSeatEntity otherSeat = null;
        for (BoatSeatEntity seat : seatList) {
            if (seat.getPassengers().isEmpty()) {
                continue;
            }
            total += seat.getPassengers().size();
            solo = seat;
            for (Entity passenger : seat.getPassengers()) {
                if (passenger instanceof Player) {
                    players++;
                    playerSeat = seat;
                } else if (otherSeat == null) {
                    otherSeat = seat;
                }
            }
        }
        if (total == 1 && solo != null) {
            if (Math.abs(solo.getZ() - cornerZ) > 0.05) {
                Vec3 pos = plotPoint(subLevel.getPlot(), 0.0, 0.19, 0.0);
                solo.setPos(pos.x, pos.y, pos.z);
            }
        } else if (total == 2 && players == 1 && playerSeat != null && otherSeat != null && playerSeat != otherSeat) {
            if (playerSeat.getZ() - cornerZ < otherSeat.getZ() - cornerZ) {
                Vec3 front = plotPoint(subLevel.getPlot(), 0.0, 0.19, 0.2);
                Vec3 back = plotPoint(subLevel.getPlot(), 0.0, 0.19, -0.6);
                playerSeat.setPos(front.x, front.y, front.z);
                otherSeat.setPos(back.x, back.y, back.z);
            }
        }
    }

    private static boolean eyeSubmerged(ServerLevel level, ServerSubLevel subLevel) {
        Vec3 eye = subLevel.logicalPose().transformPosition(plotPoint(subLevel.getPlot(), 0.5, 0.5625, 0.0));
        return level.getFluidState(BlockPos.containing(eye.x, eye.y, eye.z)).is(FluidTags.WATER);
    }

    private static void syncBoatRiders(ServerLevel level, ServerSubLevel subLevel, boolean forceRestore) {
        if (!(level.getBlockEntity(subLevel.getPlot().getCenterBlock()) instanceof BoatHullBlockEntity be)) {
            return;
        }
        long lastSync = RIDER_SYNC_TICKS.getOrDefault(subLevel.getUniqueId(), Long.MIN_VALUE);
        boolean window = forceRestore || lastSync != level.getGameTime() - 1;
        RIDER_SYNC_TICKS.put(subLevel.getUniqueId(), level.getGameTime());
        List<BoatSeatEntity> seatList = seatsCached(level, subLevel);
        double cornerZ = Vec3.atLowerCornerOf(subLevel.getPlot().getCenterBlock()).z;
        normalizeSeats(subLevel, seatList, cornerZ);
        Map<UUID, Double> live = new LinkedHashMap<>();
        Map<UUID, Boolean> liveFlags = new HashMap<>();
        for (BoatSeatEntity seat : seatList) {
            double z = seat.getZ() - cornerZ;
            for (Entity passenger : seat.getPassengers()) {
                live.put(passenger.getUUID(), z);
                liveFlags.put(passenger.getUUID(), passenger instanceof Player);
            }
        }
        if (window) {
            for (UUID stored : new ArrayList<>(be.riderSlots.keySet())) {
                if (live.containsKey(stored)) {
                    continue;
                }
                Entity entity = level.getEntity(stored);
                if (entity == null || entity.isRemoved() || entity.getVehicle() != null) {
                    continue;
                }
                double slotZ = be.riderSlots.get(stored);
                Vec3 seatPos = plotPoint(subLevel.getPlot(), 0.0, 0.19, slotZ);
                if (entity.position().distanceToSqr(seatPos) >= 16.0) {
                    continue;
                }
                BoatSeatEntity chosen = null;
                boolean occupied = false;
                for (BoatSeatEntity seat : seatList) {
                    if (Math.abs(seat.getZ() - cornerZ - slotZ) < 0.3) {
                        if (!seat.getPassengers().isEmpty()) {
                            occupied = true;
                        } else {
                            chosen = seat;
                        }
                    }
                }
                if (occupied) {
                    continue;
                }
                if (chosen == null) {
                    for (BoatSeatEntity seat : seatList) {
                        if (seat.getPassengers().isEmpty()) {
                            chosen = seat;
                            break;
                        }
                    }
                }
                if (chosen == null && seatList.size() < 2) {
                    chosen = seatAt(level, subLevel, new Vec3(0.0, 0.19, slotZ));
                    seatList.add(chosen);
                }
                if (chosen == null) {
                    continue;
                }
                chosen.setPos(seatPos.x, seatPos.y, seatPos.z);
                entity.startRiding(chosen, true);
                live.put(stored, slotZ);
                liveFlags.put(stored, entity instanceof Player);
            }
        }
        Map<UUID, Double> keep = new LinkedHashMap<>(live);
        for (var stored : be.riderSlots.entrySet()) {
            if (!live.containsKey(stored.getKey()) && be.riderPlayers.contains(stored.getKey()) && level.getServer().getPlayerList().getPlayer(stored.getKey()) == null) {
                keep.put(stored.getKey(), stored.getValue());
            }
        }
        if (!keep.equals(be.riderSlots)) {
            be.riderSlots.clear();
            be.riderSlots.putAll(keep);
            be.riderPlayers.clear();
            for (UUID rider : keep.keySet()) {
                if (liveFlags.getOrDefault(rider, true)) {
                    be.riderPlayers.add(rider);
                }
            }
            be.setChanged();
        }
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
            for (ServerSubLevel tracked : new ArrayList<>(BOATS.values())) {
                if (tracked.getLevel() == level && !tracked.isRemoved()) {
                    syncBoatRiders(level, tracked, false);
                }
            }
        }
    }

    public static void onServerStopping(ServerStoppingEvent event) {
        PENDING_BOATS.clear();
        BOATS.clear();
        SEAT_CACHE.clear();
        RIDER_SYNC_TICKS.clear();
        ANCHORS.clear();
        DAMAGE.clear();
        SUBMERGED_FRAC.clear();
        PADDLE_PHASE.clear();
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
            tickPaddleSounds(level, subLevel, dt);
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
        RigidBodyHandle handle = system.getPhysicsHandle(subLevel);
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
        double yawRad = Math.toRadians(in.yaw());
        Vector3d rowFwd = new Vector3d(-Math.sin(yawRad), 0.0, Math.cos(yawRad));
        applyStroke(handle, pose, plot, 0.55, rowFwd, base * grip * dt);
        applyStroke(handle, pose, plot, -0.55, rowFwd, base * grip * dt);
        applyStroke(handle, pose, plot, 0.55, fwd, diff / 2.0 * grip * dt);
        applyStroke(handle, pose, plot, -0.55, fwd, -diff / 2.0 * grip * dt);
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

    public static void tickPaddleSounds(ServerLevel level, ServerSubLevel subLevel, double dt) {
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

    public static void hurtProjectile(Level level, BlockPos plotPos, Player player, int vanillaDamage) {
        if (vanillaDamage > 0) {
            hurt(level, plotPos, player, vanillaDamage * 2.5F);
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
            ItemStack stack = boatDrop(serverLevel, serverSub);
            serverLevel.playSound(null, globalPos.x, globalPos.y + 0.3, globalPos.z,
                    serverLevel.getBlockState(serverSub.getPlot().getCenterBlock()).getSoundType().getBreakSound(),
                    SoundSource.BLOCKS, 1.0F, 1.0F);
            if (serverLevel.getBlockEntity(serverSub.getPlot().getCenterBlock()) instanceof BoatHullBlockEntity be && be.boatParticle != null) {
                var particleBlock = BuiltInRegistries.BLOCK.get(ResourceLocation.parse(be.boatParticle));
                if (particleBlock != null && particleBlock != Blocks.AIR) {
                    serverLevel.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, particleBlock.defaultBlockState()),
                            globalPos.x, globalPos.y + 0.3, globalPos.z, 30, 0.4, 0.3, 0.4, 0.05);
                }
            }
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
