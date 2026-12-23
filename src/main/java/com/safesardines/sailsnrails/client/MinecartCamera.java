package com.safesardines.sailsnrails.client;

import com.safesardines.sailsnrails.cart.MinecartSeatEntity;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.joml.Quaterniond;

public final class MinecartCamera {

    private static final double FOLLOW_RATE = 8.0;
    private static final double TICK_SECONDS = 0.05;

    private static final Quaterniond PREV = new Quaterniond();
    private static final Quaterniond CURRENT = new Quaterniond();
    private static UUID cartId;
    private static boolean active;

    private MinecartCamera() {
    }

    public static void tick() {
        Player player = Minecraft.getInstance().player;
        if (player == null || !(player.getVehicle() instanceof MinecartSeatEntity seat)) {
            active = false;
            cartId = null;
            return;
        }
        ClientSubLevel subLevel = Sable.HELPER.getContainingClient(seat);
        if (subLevel == null) {
            active = false;
            cartId = null;
            return;
        }
        Quaterniond target = subLevel.logicalPose().orientation();
        if (!active || !subLevel.getUniqueId().equals(cartId)) {
            cartId = subLevel.getUniqueId();
            PREV.set(target);
            CURRENT.set(target);
            active = true;
            return;
        }
        PREV.set(CURRENT);
        double follow = 1.0 - Math.exp(-FOLLOW_RATE * TICK_SECONDS);
        CURRENT.slerp(target, follow, CURRENT);
    }

    public static Quaterniond orientation(Entity cameraEntity) {
        if (!active || cameraEntity != Minecraft.getInstance().player || !(cameraEntity.getVehicle() instanceof MinecartSeatEntity)) {
            return null;
        }
        float partialTick = Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(true);
        return new Quaterniond(PREV).slerp(CURRENT, partialTick, new Quaterniond());
    }
}
