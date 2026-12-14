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
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.BoatModel;
import net.minecraft.client.model.ListModel;
import net.minecraft.client.model.RaftModel;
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
import net.minecraft.world.entity.vehicle.Boat;

public class BoatHullRenderer implements BlockEntityRenderer<BoatHullBlockEntity> {

    private record Variant(ListModel<Boat> model, ModelPart leftPaddle, ModelPart rightPaddle, ModelPart waterPatch, ResourceLocation texture) {
    }

    private final EnumMap<Boat.Type, Variant> variants = new EnumMap<>(Boat.Type.class);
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
        Variant variant = be.boatType != null ? this.variants.get(be.boatType) : null;
        return variant != null ? variant : this.variants.get(Boat.Type.OAK);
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
