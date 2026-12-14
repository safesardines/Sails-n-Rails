package com.safesardines.sailsnrails;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

public final class SailsnRailsApi {

    @FunctionalInterface
    public interface SurfaceProvider {
        float waveHeight(double x, double z, double timeSec, Level level, BlockPos pos, float[] rate);
    }

    private static volatile SurfaceProvider surfaceProvider;

    private SailsnRailsApi() {
    }

    public static void setSurfaceProvider(SurfaceProvider provider) {
        surfaceProvider = provider;
    }

    public static SurfaceProvider surfaceProvider() {
        return surfaceProvider;
    }
}
