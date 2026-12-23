package com.safesardines.sailsnrails.cart;

import com.safesardines.sailsnrails.SailsnRails;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

public class MinecartHullBlockEntity extends BlockEntity {

    public CompoundTag cartTag;
    public float damage;
    public int hurtTime;
    public int hurtDir = 1;
    public double deltaX;
    public double deltaZ;
    public final List<UUID> riders = new ArrayList<>();
    public final Set<UUID> riderPlayers = new HashSet<>();

    public MinecartHullBlockEntity(BlockPos pos, BlockState state) {
        super(SailsnRails.MINECART_HULL_BE.get(), pos, state);
    }

    public void syncClient() {
        this.setChanged();
        if (this.level != null && !this.level.isClientSide) {
            this.level.sendBlockUpdated(this.getBlockPos(), this.getBlockState(), this.getBlockState(), 3);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (this.cartTag != null) {
            tag.put("CartTag", this.cartTag);
        }
        tag.putFloat("Damage", this.damage);
        tag.putInt("HurtTime", this.hurtTime);
        tag.putInt("HurtDir", this.hurtDir);
        tag.putDouble("DeltaX", this.deltaX);
        tag.putDouble("DeltaZ", this.deltaZ);
        var riderList = new ListTag();
        for (UUID rider : this.riders) {
            var entry = new CompoundTag();
            entry.putUUID("Id", rider);
            entry.putBoolean("Player", this.riderPlayers.contains(rider));
            riderList.add(entry);
        }
        tag.put("Riders", riderList);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        if (tag.contains("CartTag", Tag.TAG_COMPOUND)) {
            this.cartTag = tag.getCompound("CartTag");
        }
        this.damage = tag.getFloat("Damage");
        this.hurtTime = tag.getInt("HurtTime");
        this.hurtDir = tag.getInt("HurtDir");
        this.deltaX = tag.getDouble("DeltaX");
        this.deltaZ = tag.getDouble("DeltaZ");
        this.riders.clear();
        this.riderPlayers.clear();
        if (tag.contains("Riders", Tag.TAG_LIST)) {
            for (Tag entryTag : tag.getList("Riders", Tag.TAG_COMPOUND)) {
                var entry = (CompoundTag) entryTag;
                UUID rider = entry.getUUID("Id");
                this.riders.add(rider);
                if (entry.getBoolean("Player")) {
                    this.riderPlayers.add(rider);
                }
            }
        }
    }

    @Override
    public @Nullable Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag tag = new CompoundTag();
        tag.putFloat("Damage", this.damage);
        tag.putInt("HurtTime", this.hurtTime);
        tag.putInt("HurtDir", this.hurtDir);
        return tag;
    }
}
