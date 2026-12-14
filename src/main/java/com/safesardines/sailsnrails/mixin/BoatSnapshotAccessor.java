package com.safesardines.sailsnrails.mixin;

import dev.ryanhcode.sable.network.client.ClientSableInterpolationState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ClientSableInterpolationState.class)
public interface BoatSnapshotAccessor {

    @Accessor("mostRecentTick")
    double sailsnrails$mostRecentTick();
}
