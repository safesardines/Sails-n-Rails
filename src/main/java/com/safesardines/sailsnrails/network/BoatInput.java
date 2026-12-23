package com.safesardines.sailsnrails.network;

import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

public final class BoatInput {

    private static final Map<ServerPlayer, BoatInputPayload> LATEST = new WeakHashMap<>();

    private BoatInput() {
    }

    public static void registerPayloads(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToServer(BoatInputPayload.TYPE, BoatInputPayload.STREAM_CODEC, BoatInput::onServerPayload);
    }

    private static void onServerPayload(BoatInputPayload payload, IPayloadContext ctx) {

        if (ctx.player() instanceof ServerPlayer player) {
            LATEST.put(player, payload);
        }
    }

    public static BoatInputPayload latest(ServerPlayer player) {
        return LATEST.get(player);
    }

    public static void clear() {
        LATEST.clear();
    }

    public static void send(BoatInputPayload payload) {
        PacketDistributor.sendToServer(payload);
    }

}
