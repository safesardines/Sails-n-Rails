package com.safesardines.sailsnrails;

import dev.ryanhcode.sable.api.block.BlockSubLevelCollisionShape;
import java.util.EnumMap;
import net.minecraft.core.BlockPos;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

public class BoatHullBlock extends Block implements EntityBlock, BlockSubLevelCollisionShape {

    public enum Part implements StringRepresentable {
        PORT_STERN("port_stern", -1, -1),
        PORT_BOW("port_bow", -1, 0),
        STARBOARD_STERN("starboard_stern", 0, -1),
        STARBOARD_BOW("starboard_bow", 0, 0);

        private final String name;
        final int dx;
        final int dz;

        Part(String name, int dx, int dz) {
            this.name = name;
            this.dx = dx;
            this.dz = dz;
        }

        @Override
        public String getSerializedName() {
            return this.name;
        }

        public int dx() {
            return this.dx;
        }

        public int dz() {
            return this.dz;
        }
    }

    public static final EnumProperty<Part> PART = EnumProperty.create("part", Part.class);

    private static final EnumMap<Part, VoxelShape> SLICES = new EnumMap<>(Part.class);
    private static final EnumMap<Part, VoxelShape> FULL_SLICES = new EnumMap<>(Part.class);

    static {
        for (Part part : Part.values()) {
            SLICES.put(part, computeSlice(part));
        }
        for (Part part : Part.values()) {
            VoxelShape full = Shapes.empty();
            for (Part other : Part.values()) {
                full = Shapes.or(full, slice(other).move(other.dx - part.dx, 0, other.dz - part.dz));
            }
            FULL_SLICES.put(part, full);
        }
    }

    private static VoxelShape slice(Part part) {
        return SLICES.get(part);
    }

    private static VoxelShape fullSlice(Part part) {
        return FULL_SLICES.get(part);
    }

    private static VoxelShape computeSlice(Part part) {
        boolean port = part == Part.PORT_STERN || part == Part.PORT_BOW;
        boolean bow = part == Part.PORT_BOW || part == Part.STARBOARD_BOW;
        double x0 = port ? 6.0 : 0.0;
        double x1 = port ? 16.0 : 10.0;
        VoxelShape shape = Block.box(x0, 0.0, 0.0, x1, 3.0, 16.0);
        shape = Shapes.or(shape, port
                ? Block.box(6.0, 3.0, 0.0, 8.0, 9.0, 16.0)
                : Block.box(8.0, 3.0, 0.0, 10.0, 9.0, 16.0));
        shape = Shapes.or(shape, bow
                ? Block.box(x0, 3.0, 14.0, x1, 9.0, 16.0)
                : Block.box(x0, 3.0, 0.0, x1, 9.0, 2.0));
        VoxelShape keep = Shapes.or(
                Block.box((-0.5 - part.dx) * 16.0, 0.0, (-1.0 - part.dz) * 16.0, (0.5 - part.dx) * 16.0, 16.0, (1.0 - part.dz) * 16.0),
                Block.box((-0.625 - part.dx) * 16.0, 0.0, (-0.75 - part.dz) * 16.0, (0.625 - part.dx) * 16.0, 16.0, (0.75 - part.dz) * 16.0));
        return Shapes.join(shape, keep, BooleanOp.AND);
    }

    public final Boat.Type boatType;

    @Override
    protected void spawnDestroyParticles(Level level, Player player, BlockPos pos, BlockState state) {
        var part = state.getValue(PART);
        var center = pos.offset(-part.dx(), 0, -part.dz());
        if (level.getBlockEntity(center) instanceof BoatHullBlockEntity be && be.boatParticle != null) {
            return;
        }
        super.spawnDestroyParticles(level, player, pos, state);
    }

    public BoatHullBlock(Properties properties, Boat.Type boatType) {
        super(properties);
        this.boatType = boatType;
        this.registerDefaultState(this.stateDefinition.any().setValue(PART, Part.PORT_STERN));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(PART);
    }

    @Override
    public @Nullable BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new BoatHullBlockEntity(pos, state);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return fullSlice(state.getValue(PART));
    }

    @Override
    protected VoxelShape getVisualShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return slice(state.getValue(PART));
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return slice(state.getValue(PART));
    }

    @Override
    public VoxelShape getSubLevelCollisionShape(BlockGetter level, BlockState state) {
        return slice(state.getValue(PART));
    }

    @Override
    protected void attack(BlockState state, Level level, BlockPos pos, Player player) {
        SublevelBoats.hurt(level, pos, player, 1.0F);
    }

    @Override
    protected float getDestroyProgress(BlockState state, Player player, BlockGetter level, BlockPos pos) {
        return 0.1F;
    }

    @Override
    protected void entityInside(BlockState state, Level level, BlockPos pos, Entity entity) {
        if (!level.isClientSide() && level instanceof ServerLevel serverLevel && entity instanceof LivingEntity living && !(entity instanceof Player)) {
            SublevelBoats.tryBoardMob(serverLevel, pos, living);
        }
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit) {
        if (level.isClientSide) {
            return ItemInteractionResult.SUCCESS;
        }
        boolean done = player.isShiftKeyDown() && stack.isEmpty()
                ? SublevelBoats.pickup(level, pos, player)
                : SublevelBoats.board(level, pos, player);
        return done ? ItemInteractionResult.SUCCESS : ItemInteractionResult.FAIL;
    }
}
