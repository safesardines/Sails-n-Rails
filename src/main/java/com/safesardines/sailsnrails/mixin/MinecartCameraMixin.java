package com.safesardines.sailsnrails.mixin;

import com.safesardines.sailsnrails.client.MinecartCamera;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.mixinhelpers.camera.camera_rotation.EntitySubLevelRotationHelper;
import dev.ryanhcode.sable.sublevel.SubLevel;
import java.util.function.Function;
import net.minecraft.world.entity.Entity;
import org.joml.Quaterniond;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = EntitySubLevelRotationHelper.class, remap = false)
public class MinecartCameraMixin {

    @Inject(method = "getEntityOrientation", at = @At("RETURN"), cancellable = true, remap = false)
    private static void sailsnrails$dampMinecartCamera(Entity cameraEntity, Function<SubLevel, Pose3dc> poseProvider, float partialTicks, EntitySubLevelRotationHelper.Type type, CallbackInfoReturnable<Quaterniond> cir) {
        if (type != EntitySubLevelRotationHelper.Type.CAMERA || cir.getReturnValue() == null) {
            return;
        }
        Quaterniond orientation = MinecartCamera.orientation(cameraEntity);
        if (orientation != null) {
            cir.setReturnValue(orientation);
        }
    }
}
