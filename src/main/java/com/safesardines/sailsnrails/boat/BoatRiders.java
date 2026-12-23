package com.safesardines.sailsnrails.boat;

import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.WaterAnimal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class BoatRiders {

    private static final Map<UUID, Long> RIDER_SYNC_TICKS = new HashMap<>();
    private static final Map<UUID, List<BoatSeatEntity>> SEAT_CACHE = new HashMap<>();
    private static ServerLevel seatCacheLevel;
    private static long seatCacheTick = Long.MIN_VALUE;

    private BoatRiders() {
    }

    static List<BoatSeatEntity> seats(ServerLevel level, ServerSubLevel subLevel) {
        Vec3 corner = Vec3.atLowerCornerOf(subLevel.getPlot().getCenterBlock());
        List<BoatSeatEntity> out = new ArrayList<>();
        for (BoatSeatEntity seat : level.getEntitiesOfClass(BoatSeatEntity.class, new AABB(corner.x - 2, corner.y - 1, corner.z - 2, corner.x + 2, corner.y + 2, corner.z + 2))) {
            if (Sable.HELPER.getContaining(seat) == subLevel) {
                out.add(seat);
            }
        }
        return out;
    }

    private static List<BoatSeatEntity> seatsCached(ServerLevel level, ServerSubLevel subLevel) {
        long gt = level.getGameTime();
        if (level != seatCacheLevel || gt != seatCacheTick) {
            SEAT_CACHE.clear();
            seatCacheLevel = level;
            seatCacheTick = gt;
        }
        return SEAT_CACHE.computeIfAbsent(subLevel.getUniqueId(), id -> seats(level, subLevel));
    }

    static BoatSeatEntity seatAt(ServerLevel level, ServerSubLevel subLevel, Vec3 localOffset) {
        BoatSeatEntity seat = new BoatSeatEntity(level);
        Vec3 pos = SublevelBoats.plotPoint(subLevel.getPlot(), localOffset.x, localOffset.y, localOffset.z);
        seat.setPos(pos.x, pos.y, pos.z);
        level.addFreshEntity(seat);
        return seat;
    }

    static BoatSeatEntity driverSeat(ServerLevel level, ServerSubLevel subLevel) {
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

    private static double seatOffset(ServerSubLevel subLevel, List<BoatSeatEntity> seats) {
        double cornerZ = Vec3.atLowerCornerOf(subLevel.getPlot().getCenterBlock()).z;
        double offset = -0.6;
        for (BoatSeatEntity seat : seats) {
            if (!seat.getPassengers().isEmpty()) {
                double z = seat.getZ() - cornerZ;
                if (z > -0.5) {
                    if (z < 0.1) {
                        Vec3 pos = SublevelBoats.plotPoint(subLevel.getPlot(), 0.0, 0.19, 0.2);
                        seat.setPos(pos.x, pos.y, pos.z);
                    }
                    offset = -0.6;
                } else {
                    offset = 0.2;
                }
            }
        }
        return offset;
    }

    public static boolean board(Level level, BlockPos plotPos, Player player) {
        if (!(level instanceof ServerLevel serverLevel) || !(player instanceof ServerPlayer serverPlayer)) {
            return true;
        }
        ServerSubLevel subLevel = (ServerSubLevel) Sable.HELPER.getContaining(serverLevel, plotPos);
        if (subLevel == null || subLevel.isRemoved() || eyeSubmerged(serverLevel, subLevel)) {
            return false;
        }
        SublevelBoats.track(subLevel);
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
        double offset = others == 1 ? seatOffset(subLevel, seats) : 0.0;
        for (BoatSeatEntity seat : seats) {
            if (seat.getPassengers().isEmpty()) {
                Vec3 pos = SublevelBoats.plotPoint(subLevel.getPlot(), 0.0, 0.19, offset);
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
        SublevelBoats.track(subLevel);
        List<BoatSeatEntity> seats = seats(level, subLevel);
        int others = 0;
        for (BoatSeatEntity seat : seats) {
            others += seat.getPassengers().size();
        }
        if (others >= 2) {
            return;
        }
        double offset = others == 1 ? seatOffset(subLevel, seats) : 0.0;
        if (others == 1 && mob instanceof Animal) {
            offset += 0.2;
        }
        for (BoatSeatEntity seat : seats) {
            if (seat.getPassengers().isEmpty()) {
                Vec3 pos = SublevelBoats.plotPoint(subLevel.getPlot(), 0.0, 0.19, offset);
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
                Vec3 pos = SublevelBoats.plotPoint(subLevel.getPlot(), 0.0, 0.19, 0.0);
                solo.setPos(pos.x, pos.y, pos.z);
            }
        } else if (total == 2 && players == 1 && playerSeat != null && otherSeat != null && playerSeat != otherSeat) {
            if (playerSeat.getZ() - cornerZ < otherSeat.getZ() - cornerZ) {
                Vec3 front = SublevelBoats.plotPoint(subLevel.getPlot(), 0.0, 0.19, 0.2);
                Vec3 back = SublevelBoats.plotPoint(subLevel.getPlot(), 0.0, 0.19, -0.6);
                playerSeat.setPos(front.x, front.y, front.z);
                otherSeat.setPos(back.x, back.y, back.z);
            }
        }
    }

    private static boolean eyeSubmerged(ServerLevel level, ServerSubLevel subLevel) {
        Vec3 eye = subLevel.logicalPose().transformPosition(SublevelBoats.plotPoint(subLevel.getPlot(), 0.5, 0.5625, 0.0));
        return level.getFluidState(BlockPos.containing(eye.x, eye.y, eye.z)).is(FluidTags.WATER);
    }

    static void syncBoatRiders(ServerLevel level, ServerSubLevel subLevel, boolean forceRestore) {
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
                Vec3 seatPos = SublevelBoats.plotPoint(subLevel.getPlot(), 0.0, 0.19, slotZ);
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

    static void clear(UUID id) {
        RIDER_SYNC_TICKS.remove(id);
        SEAT_CACHE.remove(id);
    }

    static void clearAll() {
        RIDER_SYNC_TICKS.clear();
        SEAT_CACHE.clear();
        seatCacheLevel = null;
        seatCacheTick = Long.MIN_VALUE;
    }
}
