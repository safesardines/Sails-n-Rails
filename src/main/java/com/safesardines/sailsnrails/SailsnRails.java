package com.safesardines.sailsnrails;

import com.safesardines.sailsnrails.client.BoatHullRenderer;
import com.safesardines.sailsnrails.client.BoatSeatRenderer;
import com.safesardines.sailsnrails.client.MinecartHullRenderer;
import com.safesardines.sailsnrails.client.MinecartSeatRenderer;
import dev.ryanhcode.sable.neoforge.event.ForgeSablePrePhysicsTickEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderers;
import net.minecraft.client.renderer.entity.EntityRenderers;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

@Mod(SailsnRails.MODID)
public class SailsnRails {

    public static final String MODID = "sailsnrails";

    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(MODID);
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(MODID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITY_TYPES = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, MODID);
    public static final DeferredRegister<EntityType<?>> ENTITY_TYPES = DeferredRegister.create(Registries.ENTITY_TYPE, MODID);

    public static final DeferredBlock<BoatHullBlock> BOAT_HULL = BLOCKS.register("boat_hull",
            () -> new BoatHullBlock(BlockBehaviour.Properties.of().mapColor(MapColor.WOOD).sound(SoundType.WOOD).strength(-1.0F, 3600000.0F).noOcclusion(), Boat.Type.OAK));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<BoatHullBlockEntity>> BOAT_HULL_BE = BLOCK_ENTITY_TYPES.register("boat_hull",
            () -> BlockEntityType.Builder.of(BoatHullBlockEntity::new, BOAT_HULL.get()).build(null));
    public static final DeferredHolder<EntityType<?>, EntityType<BoatSeatEntity>> BOAT_SEAT = ENTITY_TYPES.register("boat_seat",
            () -> EntityType.Builder.<BoatSeatEntity>of(BoatSeatEntity::new, MobCategory.MISC).sized(0.4F, 0.4F).clientTrackingRange(10).build("sailsnrails:boat_seat"));

    public static final DeferredBlock<MinecartHullBlock> MINECART_HULL = BLOCKS.register("minecart_hull",
            () -> new MinecartHullBlock(BlockBehaviour.Properties.of().mapColor(MapColor.METAL).sound(SoundType.METAL).strength(-1.0F, 3600000.0F).noOcclusion()));
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<MinecartHullBlockEntity>> MINECART_HULL_BE = BLOCK_ENTITY_TYPES.register("minecart_hull",
            () -> BlockEntityType.Builder.of(MinecartHullBlockEntity::new, MINECART_HULL.get()).build(null));
    public static final DeferredHolder<EntityType<?>, EntityType<MinecartSeatEntity>> MINECART_SEAT = ENTITY_TYPES.register("minecart_seat",
            () -> EntityType.Builder.<MinecartSeatEntity>of(MinecartSeatEntity::new, MobCategory.MISC).sized(0.98F, 0.7F).passengerAttachments(0.1875F).clientTrackingRange(8).build("sailsnrails:minecart_seat"));

    public SailsnRails(IEventBus modEventBus, ModContainer modContainer) {
        BLOCKS.register(modEventBus);
        ITEMS.register(modEventBus);
        BLOCK_ENTITY_TYPES.register(modEventBus);
        ENTITY_TYPES.register(modEventBus);
        NeoForge.EVENT_BUS.addListener(BlockEvent.BreakEvent.class, event -> {
            switch (event.getState().getBlock()) {
                case BoatHullBlock boat -> {
                    if (event.getLevel() instanceof Level level) {
                        SublevelBoats.hurt(level, event.getPos(), event.getPlayer(), 10.0F);
                    }
                    event.setCanceled(true);
                }
                case MinecartHullBlock cart -> {
                    if (event.getLevel() instanceof Level level) {
                        SublevelCarts.hurt(level, event.getPos(), event.getPlayer(), 10.0F);
                    }
                    event.setCanceled(true);
                }
                default -> {
                }
            }
        });
        modEventBus.addListener(BoatInput::registerPayloads);

        NeoForge.EVENT_BUS.addListener(ForgeSablePrePhysicsTickEvent.class, SublevelBoats::prePhysicsTick);
        NeoForge.EVENT_BUS.addListener(ServerTickEvent.Post.class, SublevelBoats::onServerTick);
        NeoForge.EVENT_BUS.addListener(ServerStoppingEvent.class, SublevelBoats::onServerStopping);
        NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class, SublevelBoats::onEntityJoin);
        NeoForge.EVENT_BUS.addListener(ForgeSablePrePhysicsTickEvent.class, SublevelCarts::prePhysicsTick);
        NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class, SublevelCarts::onEntityJoin);
        NeoForge.EVENT_BUS.addListener(ServerTickEvent.Post.class, SublevelCarts::onServerTick);
        NeoForge.EVENT_BUS.addListener(ServerTickEvent.Pre.class, SublevelCarts::onServerTickPre);
        NeoForge.EVENT_BUS.addListener(ServerStoppingEvent.class, SublevelCarts::onServerStopping);
    }

    // can someone tell me why eventbus is deprecated
    @EventBusSubscriber(modid = MODID, value = Dist.CLIENT)
    public static class ClientModEvents {
        @SubscribeEvent
        public static void onClientSetup(FMLClientSetupEvent event) {
            BlockEntityRenderers.register(BOAT_HULL_BE.get(), BoatHullRenderer::new);
            BlockEntityRenderers.register(MINECART_HULL_BE.get(), MinecartHullRenderer::new);
            EntityRenderers.register(BOAT_SEAT.get(), BoatSeatRenderer::new);
            EntityRenderers.register(MINECART_SEAT.get(), MinecartSeatRenderer::new);
            NeoForge.EVENT_BUS.addListener(ClientTickEvent.Post.class, clientTick -> {
                var player = Minecraft.getInstance().player;
                if (player != null && (player.getVehicle() instanceof BoatSeatEntity || player.getVehicle() instanceof MinecartSeatEntity)) {
                    BoatInput.send(new BoatInputPayload(player.input.up, player.input.down, player.input.left, player.input.right));
                }
            });
        }
    }
}
