package com.safesardines.sailsnrails.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.SheetedDecalTextureGenerator;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import com.safesardines.sailsnrails.BoatHullBlock;
import com.safesardines.sailsnrails.BoatHullBlockEntity;
import com.safesardines.sailsnrails.SailsnRails;
import com.safesardines.sailsnrails.mixin.LevelRendererDestroyAccessor;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.BoatModel;
import net.minecraft.client.model.ListModel;
import net.minecraft.client.model.RaftModel;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.ModelBakery;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.vehicle.Boat;

public class BoatHullRenderer implements BlockEntityRenderer<BoatHullBlockEntity> {

    private record Variant(ListModel<Boat> model, ModelPart leftPaddle, ModelPart rightPaddle, ModelPart waterPatch, ResourceLocation texture) {
    }

    private final EnumMap<Boat.Type, Variant> variants = new EnumMap<>(Boat.Type.class);
    private final Map<String, Variant> foreignVariants = new HashMap<>();
    private final BlockEntityRendererProvider.Context context;

    public BoatHullRenderer(BlockEntityRendererProvider.Context context) {
        this.context = context;
        Variant oak = null;
        try {
            oak = this.bakeVariant(context, Boat.Type.OAK);
            this.variants.put(Boat.Type.OAK, oak);
        } catch (RuntimeException e) {
        }
        for (Boat.Type type : Boat.Type.values()) {
            if (type == Boat.Type.OAK) {
                continue;
            }
            try {
                this.variants.put(type, this.bakeVariant(context, type));
            } catch (RuntimeException e) {
                if (oak != null) {
                    this.variants.put(type, oak);
                }
            }
        }
    }

    private Variant bakeVariant(BlockEntityRendererProvider.Context context, Boat.Type type) {
        var root = context.bakeLayer(ModelLayers.createBoatModelName(type));
        ListModel<Boat> model = type.isRaft() ? new RaftModel(root) : new BoatModel(root);
        ModelPart waterPatch = type.isRaft() ? null : root.getChild("water_patch");
        ModelPart leftPaddle = root.getChild("left_paddle");
        ModelPart rightPaddle = root.getChild("right_paddle");
        ResourceLocation texture = ResourceLocation.parse(type.getName()).withPrefix("textures/entity/boat/").withSuffix(".png");
        return new Variant(model, leftPaddle, rightPaddle, waterPatch, texture);
    }

    private Variant resolveVariant(BoatHullBlockEntity be) {
        if (be.boatTexture != null && be.boatLayer != null) {
            String key = be.boatTexture + "|" + be.boatLayer + "|" + be.boatRaft;
            Variant cached = this.foreignVariants.get(key);
            if (cached != null) {
                return cached;
            }
            try {
                int hash = be.boatLayer.indexOf('#');
                var root = this.context.bakeLayer(new ModelLayerLocation(ResourceLocation.parse(be.boatLayer.substring(0, hash)), be.boatLayer.substring(hash + 1)));
                ListModel<Boat> model = be.boatRaft ? new RaftModel(root) : new BoatModel(root);
                ModelPart waterPatch = null;
                try {
                    waterPatch = root.getChild("water_patch");
                } catch (RuntimeException ignored) {
                }
                ModelPart leftPaddle = root.getChild("left_paddle");
                ModelPart rightPaddle = root.getChild("right_paddle");
                Variant variant = new Variant(model, leftPaddle, rightPaddle, waterPatch, ResourceLocation.parse(be.boatTexture));
                this.foreignVariants.put(key, variant);
                return variant;
            } catch (RuntimeException e) {
                Variant oak = this.variants.get(Boat.Type.OAK);
                if (oak != null) {
                    this.foreignVariants.put(key, oak);
                }
                return oak;
            }
        }
        Variant variant = be.boatType != null ? this.variants.get(be.boatType) : null;
        return variant != null ? variant : this.variants.get(Boat.Type.OAK);
    }

    private void animatePaddle(BoatHullBlockEntity be, float partialTick, Variant variant) {
        double now = be.getLevel() != null ? be.getLevel().getGameTime() + partialTick : 0.0;
        double dt = be.lastAnimTime < 0.0 ? 0.0 : Math.max(0.0, now - be.lastAnimTime);
        be.lastAnimTime = now;
        double speedScale = be.supported ? 1.0 : 0.5;
        double settle = 1.0 - Math.pow(0.75, dt);
        be.speedLeft += (targetSpeed(be.paddleLeft) * speedScale - be.speedLeft) * settle;
        be.speedRight += (targetSpeed(be.paddleRight) * speedScale - be.speedRight) * settle;
        be.phaseLeft += be.speedLeft * dt;
        be.phaseRight += be.speedRight * dt;
        double syncPull = 1.0 - Math.pow(0.85, dt);
        if (be.paddleLeft == be.paddleRight) {
            double diff = Math.atan2(Math.sin(be.phaseLeft - be.phaseRight), Math.cos(be.phaseLeft - be.phaseRight));
            double pull = diff * syncPull * 0.5;
            be.phaseLeft -= pull;
            be.phaseRight += pull;
        } else if (be.paddleLeft == 0) {
            double diff = Math.atan2(Math.sin(be.phaseLeft - be.phaseRight), Math.cos(be.phaseLeft - be.phaseRight));
            be.phaseLeft -= diff * syncPull;
        } else if (be.paddleRight == 0) {
            double diff = Math.atan2(Math.sin(be.phaseLeft - be.phaseRight), Math.cos(be.phaseLeft - be.phaseRight));
            be.phaseRight += diff * syncPull;
        }
        applyPhase(variant.leftPaddle(), be.phaseLeft, false);
        applyPhase(variant.rightPaddle(), be.phaseRight, true);
    }

    private static double targetSpeed(int dir) {
        if (dir == 0) {
            return 0.0;
        }
        return Math.signum(dir) * (Math.PI / 8.0) * (Math.abs(dir) == 2 ? 1.8 : 1.0);
    }

    private void applyPhase(ModelPart part, double phase, boolean right) {
        part.xRot = Mth.clampedLerp((float) (-Math.PI / 3), (float) (-Math.PI / 12), (float) ((Math.sin(-phase) + 1.0) / 2.0));
        part.yRot = Mth.clampedLerp((float) (-Math.PI / 4), (float) (Math.PI / 4), (float) ((Math.sin(-phase + 1.0) + 1.0) / 2.0));
        if (right) {
            part.yRot = (float) Math.PI - part.yRot;
        }
    }

    static int breakingStage(BlockPos... positions) {
        var mc = Minecraft.getInstance();
        if (mc.levelRenderer == null) {
            return -1;
        }
        var map = ((LevelRendererDestroyAccessor) mc.levelRenderer).sailsnrails$destructionProgress();
        int stage = -1;
        for (BlockPos pos : positions) {
            var set = map.get(pos.asLong());
            if (set != null && !set.isEmpty()) {
                stage = Math.max(stage, set.last().getProgress());
            }
        }
        return stage;
    }

    static VertexConsumer decalConsumer(MultiBufferSource buffer, PoseStack.Pose basePose, int stage) {
        if (stage < 0) {
            return null;
        }
        return new SheetedDecalTextureGenerator(buffer.getBuffer(ModelBakery.DESTROY_TYPES.get(Math.min(stage, 9))), basePose, 1.0F);
    }

    @Override
    public void render(BoatHullBlockEntity be, float partialTick, PoseStack pose, MultiBufferSource buffer, int packedLight, int packedOverlay) {
        if (be.getBlockState().getValue(BoatHullBlock.PART) != BoatHullBlock.Part.STARBOARD_BOW) {
            return;
        }
        Variant variant = this.resolveVariant(be);
        if (variant == null) {
            return;
        }
        var center = be.getBlockPos();
        VertexConsumer decal = decalConsumer(buffer, pose.last(), breakingStage(
                center, center.offset(-1, 0, -1), center.offset(-1, 0, 0), center.offset(0, 0, -1)));
        this.animatePaddle(be, partialTick, variant);
        pose.pushPose();
        pose.translate(0.0F, 0.375F, 0.0F);
        pose.scale(-1.0F, -1.0F, 1.0F);

        pose.mulPose(Axis.YP.rotationDegrees(-90.0F));
        VertexConsumer consumer = buffer.getBuffer(variant.model().renderType(variant.texture()));
        for (ModelPart part : variant.model().parts()) {
            part.render(pose, consumer, packedLight, OverlayTexture.NO_OVERLAY);
        }
        if (decal != null) {
            for (ModelPart part : variant.model().parts()) {
                part.render(pose, decal, packedLight, OverlayTexture.NO_OVERLAY);
            }
        }

        if (variant.waterPatch() != null && be.getLevel() != null) {
            var blockPos = be.getBlockPos();
            if (!be.getLevel().getFluidState(blockPos).is(FluidTags.WATER)) {
                VertexConsumer patchConsumer = buffer.getBuffer(RenderType.waterMask());
                variant.waterPatch().render(pose, patchConsumer, packedLight, OverlayTexture.NO_OVERLAY);
            }
        }
        pose.popPose();
    }
}
