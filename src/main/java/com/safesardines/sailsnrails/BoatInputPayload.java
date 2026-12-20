package com.safesardines.sailsnrails;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

public record BoatInputPayload(boolean up, boolean down, boolean left, boolean right, float yaw) implements CustomPacketPayload {

    public static final Type<BoatInputPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(SailsnRails.MODID, "boat_input"));

    public static final StreamCodec<RegistryFriendlyByteBuf, BoatInputPayload> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.BOOL, BoatInputPayload::up,
            ByteBufCodecs.BOOL, BoatInputPayload::down,
            ByteBufCodecs.BOOL, BoatInputPayload::left,
            ByteBufCodecs.BOOL, BoatInputPayload::right,
            ByteBufCodecs.FLOAT, BoatInputPayload::yaw,
            BoatInputPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
