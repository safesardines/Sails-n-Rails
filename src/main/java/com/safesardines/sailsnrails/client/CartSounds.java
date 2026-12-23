package com.safesardines.sailsnrails.client;

import com.safesardines.sailsnrails.cart.MinecartHullBlockEntity;
import com.safesardines.sailsnrails.cart.MinecartSeatEntity;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.SubLevel;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import org.joml.Vector3d;

public final class CartSounds {

    private static final Map<UUID, Vector3d> POS = new HashMap<>();
    private static final Map<UUID, Float> SPEED = new HashMap<>();
    private static final Map<UUID, Ambient> AMBIENT = new HashMap<>();
    private static Riding ridingDry;
    private static Riding ridingWet;
    private static UUID ridingCart;

    private CartSounds() {
    }

    private static final class Ambient extends AbstractTickableSoundInstance {
        private final UUID id;

        Ambient(UUID id, Vector3d pos) {
            super(SoundEvents.MINECART_RIDING, SoundSource.NEUTRAL, SoundInstance.createUnseededRandom());
            this.id = id;
            this.looping = true;
            this.delay = 0;
            this.volume = 0.0F;
            this.x = pos.x();
            this.y = pos.y();
            this.z = pos.z();
        }

        @Override
        public boolean canPlaySound() {
            return true;
        }

        @Override
        public boolean canStartSilent() {
            return true;
        }

        @Override
        public void tick() {
            Vector3d pos = POS.get(this.id);
            Float speed = SPEED.get(this.id);
            if (pos == null || speed == null) {
                this.stop();
                return;
            }
            this.x = pos.x();
            this.y = pos.y();
            this.z = pos.z();
            float f = speed;
            var mc = Minecraft.getInstance();
            if (f >= 0.01F && mc.level != null && mc.level.tickRateManager().runsNormally()) {
                this.volume = Mth.lerp(Mth.clamp(f, 0.0F, 0.5F), 0.0F, 0.7F);
            } else {
                this.volume = 0.0F;
            }
        }
    }

    private static final class Riding extends AbstractTickableSoundInstance {
        private final UUID cartId;
        private final boolean underwater;

        Riding(UUID cartId, boolean underwater) {
            super(underwater ? SoundEvents.MINECART_INSIDE_UNDERWATER : SoundEvents.MINECART_INSIDE, SoundSource.NEUTRAL, SoundInstance.createUnseededRandom());
            this.cartId = cartId;
            this.underwater = underwater;
            this.attenuation = SoundInstance.Attenuation.NONE;
            this.looping = true;
            this.delay = 0;
            this.volume = 0.0F;
        }

        @Override
        public boolean canPlaySound() {
            return true;
        }

        @Override
        public boolean canStartSilent() {
            return true;
        }

        @Override
        public void tick() {
            var mc = Minecraft.getInstance();
            Player player = mc.player;
            if (player == null || !this.cartId.equals(ridingCartOf(player)) || this.underwater != player.isUnderWater()) {
                this.volume = 0.0F;
                if (player == null || !this.cartId.equals(ridingCartOf(player))) {
                    this.stop();
                }
                return;
            }
            float f = SPEED.getOrDefault(this.cartId, 0.0F);
            this.volume = f >= 0.01F ? Mth.clampedLerp(0.0F, 0.75F, f) : 0.0F;
        }
    }

    private static UUID ridingCartOf(Player player) {
        if (player == null || !(player.getVehicle() instanceof MinecartSeatEntity seat)) {
            return null;
        }
        SubLevel subLevel = Sable.HELPER.getContaining(seat);
        return subLevel != null ? subLevel.getUniqueId() : null;
    }

    private static void stopRiding() {
        var soundManager = Minecraft.getInstance().getSoundManager();
        if (ridingDry != null) {
            soundManager.stop(ridingDry);
            ridingDry = null;
        }
        if (ridingWet != null) {
            soundManager.stop(ridingWet);
            ridingWet = null;
        }
        ridingCart = null;
    }

    public static void tick() {
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            for (Ambient amb : AMBIENT.values()) {
                mc.getSoundManager().stop(amb);
            }
            AMBIENT.clear();
            POS.clear();
            SPEED.clear();
            stopRiding();
            return;
        }
        var container = SubLevelContainer.getContainer(mc.level);
        if (container == null) {
            return;
        }
        Set<UUID> seen = new HashSet<>();
        for (SubLevel sub : container.getAllSubLevels()) {
            if (!(mc.level.getBlockEntity(sub.getPlot().getCenterBlock()) instanceof MinecartHullBlockEntity)) {
                continue;
            }
            UUID id = sub.getUniqueId();
            Vector3d pos = sub.logicalPose().position();
            Vector3d prev = POS.put(id, new Vector3d(pos));
            float speed = 0.0F;
            if (prev != null) {
                speed = (float) Math.hypot(pos.x() - prev.x(), pos.z() - prev.z());
            }
            SPEED.put(id, speed);
            seen.add(id);
            if (!AMBIENT.containsKey(id)) {
                Ambient amb = new Ambient(id, pos);
                AMBIENT.put(id, amb);
                mc.getSoundManager().play(amb);
            }
        }
        for (Iterator<Map.Entry<UUID, Ambient>> it = AMBIENT.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            if (!seen.contains(e.getKey())) {
                mc.getSoundManager().stop(e.getValue());
                it.remove();
            }
        }
        POS.keySet().retainAll(seen);
        SPEED.keySet().retainAll(seen);

        UUID current = ridingCartOf(mc.player);
        if (current == null) {
            stopRiding();
        } else if (!current.equals(ridingCart)) {
            stopRiding();
            ridingCart = current;
            ridingDry = new Riding(current, false);
            ridingWet = new Riding(current, true);
            mc.getSoundManager().play(ridingDry);
            mc.getSoundManager().play(ridingWet);
        }
    }
}
