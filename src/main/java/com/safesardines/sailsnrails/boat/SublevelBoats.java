package com.safesardines.sailsnrails.boat;

import com.safesardines.sailsnrails.SailsnRails;
import com.safesardines.sailsnrails.mixin.AbstractArrowAccessor;
import com.safesardines.sailsnrails.network.BoatInput;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.JOMLConversion;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.neoforge.event.ForgeSablePrePhysicsTickEvent;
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
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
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
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.joml.Quaterniond;
import org.joml.Vector3d;

public final class SublevelBoats {

    private static final Map<UUID, ServerSubLevel> BOATS = new HashMap<>();
    private static final List<Boat> PENDING_BOATS = new ArrayList<>();
    private static final Map<UUID, Float> DAMAGE = new HashMap<>();

    private SublevelBoats() {
    }

    static Vec3 plotPoint(LevelPlot plot, double x, double y, double z) {
        Vec3 corner = Vec3.atLowerCornerOf(plot.getCenterBlock());
        return new Vec3(corner.x + x, corner.y + y, corner.z + z);
    }

    static void track(ServerSubLevel subLevel) {
        BOATS.putIfAbsent(subLevel.getUniqueId(), subLevel);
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
                    BoatRiders.syncBoatRiders(level, sub, true);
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
            BoatSeatEntity seat = BoatRiders.seatAt(level, subLevel, new Vec3(0.0, 0.19, seatCount == 0 ? 0.0 : -0.6));
            if (seatCount == 0) {
                firstSeat = seat;
            }
            passenger.startRiding(seat, true);
            seatCount++;
        }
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
        for (BoatSeatEntity seat : BoatRiders.seats(serverLevel, subLevel)) {
            for (Entity passenger : List.copyOf(seat.getPassengers())) {
                passenger.stopRiding();
            }
            seat.discard();
        }
        clearBoatState(subLevel);
        SubLevelContainer.getContainer(serverLevel).removeSubLevel(subLevel, SubLevelRemovalReason.REMOVED);
    }

    private static void clearBoatState(ServerSubLevel subLevel) {
        UUID id = subLevel.getUniqueId();
        BOATS.remove(id);
        DAMAGE.remove(id);
        BoatRiders.clear(id);
        BoatPhysics.clear(id);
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
                if (tracked.isRemoved()) {
                    clearBoatState(tracked);
                    continue;
                }
                if (tracked.getLevel() != level) {
                    continue;
                }
                if (container.getSubLevel(tracked.getUniqueId()) == null) {
                    clearBoatState(tracked);
                    continue;
                }
                BoatRiders.syncBoatRiders(level, tracked, false);
            }
        }
    }

    public static void onServerStopping(ServerStoppingEvent event) {
        PENDING_BOATS.clear();
        BOATS.clear();
        DAMAGE.clear();
        BoatRiders.clearAll();
        BoatPhysics.clearAll();
        BoatInput.clear();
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
            BoatPhysics.tickPaddleSounds(level, subLevel, dt);
            BoatPhysics.applyThrust(system, level, subLevel, dt);
        }
    }

    public static void jump(ServerLevel level, ServerSubLevel subLevel, int power) {
        if (!BOATS.containsKey(subLevel.getUniqueId())) {
            return;
        }
        BoatPhysics.jump(level, subLevel, power);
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
}
