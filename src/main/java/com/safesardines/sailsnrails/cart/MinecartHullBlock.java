package com.safesardines.sailsnrails.cart;

import dev.ryanhcode.sable.api.block.BlockSubLevelCollisionShape;
import net.minecraft.core.BlockPos;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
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
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

public class MinecartHullBlock extends Block implements EntityBlock, BlockSubLevelCollisionShape {

    public enum Half implements StringRepresentable {
        FRONT("front"),
        BACK("back");

        private final String name;

        Half(String name) {
            this.name = name;
        }

        @Override
        public String getSerializedName() {
            return this.name;
        }
    }

    public static final EnumProperty<Half> HALF = EnumProperty.create("half", Half.class);

    private static final VoxelShape FRONT_SLICE = Shapes.or(
            Block.box(0.16, 2.24, 0.16, 15.84, 4.5, 10.0),
            Block.box(0.16, 4.5, 0.16, 2.16, 11.2, 10.0),
            Block.box(13.84, 4.5, 0.16, 15.84, 11.2, 10.0),
            Block.box(2.16, 4.5, 7.84, 13.84, 11.2, 10.0));

    private static final VoxelShape BACK_SLICE = Shapes.or(
            Block.box(0.16, 2.24, 6.0, 15.84, 4.5, 15.84),
            Block.box(0.16, 4.5, 6.0, 2.16, 11.2, 15.84),
            Block.box(13.84, 4.5, 6.0, 15.84, 11.2, 15.84),
            Block.box(2.16, 4.5, 6.0, 13.84, 11.2, 8.16));

    public MinecartHullBlock(Properties properties) {
        super(properties);
        this.registerDefaultState(this.stateDefinition.any().setValue(HALF, Half.FRONT));
    }

    private static final VoxelShape FRONT_OUTLINE = Block.box(0.16, 2.24, -10.0, 15.84, 11.2, 10.0);
    private static final VoxelShape BACK_OUTLINE = Block.box(0.16, 2.24, 6.0, 15.84, 11.2, 26.0);

    private static VoxelShape sliceFor(BlockState state) {
        return state.getValue(HALF) == Half.FRONT ? FRONT_SLICE : BACK_SLICE;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(HALF);
    }

    @Override
    public @Nullable BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return state.getValue(HALF) == Half.FRONT ? new MinecartHullBlockEntity(pos, state) : null;
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return state.getValue(HALF) == Half.FRONT ? FRONT_OUTLINE : BACK_OUTLINE;
    }

    @Override
    protected VoxelShape getVisualShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return sliceFor(state);
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return sliceFor(state);
    }

    @Override
    public VoxelShape getSubLevelCollisionShape(BlockGetter level, BlockState state) {
        return sliceFor(state);
    }

    @Override
    protected void attack(BlockState state, Level level, BlockPos pos, Player player) {
        SublevelCarts.hurtAttack(level, pos, player);
    }

    @Override
    protected float getDestroyProgress(BlockState state, Player player, BlockGetter level, BlockPos pos) {
        return 0.1F;
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit) {
        if (level.isClientSide) {
            return ItemInteractionResult.SUCCESS;
        }
        boolean done = player.isShiftKeyDown() && stack.isEmpty()
                ? SublevelCarts.unconvertAt(level, pos, player)
                : SublevelCarts.board(level, pos, player);
        return done ? ItemInteractionResult.SUCCESS : ItemInteractionResult.FAIL;
    }
}
