package com.safesardines.sailsnrails.boat;

import com.safesardines.sailsnrails.SailsnRails;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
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
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

public class BoatHullBlockEntity extends BlockEntity {

    public int paddleLeft;
    public int paddleRight;
    public Boat.Type boatType = Boat.Type.OAK;
    public String boatTexture;
    public String boatLayer;
    public boolean boatRaft;
    public String boatItemId;
    public String boatParticle;
    public boolean supported;
    public double phaseLeft;
    public double phaseRight;
    public double speedLeft;
    public double speedRight;
    public double lastAnimTime = -1.0;
    public final Map<UUID, Double> riderSlots = new LinkedHashMap<>();
    public final Set<UUID> riderPlayers = new HashSet<>();

    public BoatHullBlockEntity(BlockPos pos, BlockState state) {
        super(SailsnRails.BOAT_HULL_BE.get(), pos, state);
    }

    public void setPaddleState(int left, int right) {
        if (this.paddleLeft == left && this.paddleRight == right) {
            return;
        }
        this.paddleLeft = left;
        this.paddleRight = right;
        this.setChanged();
        if (this.level != null && !this.level.isClientSide) {
            this.level.sendBlockUpdated(this.getBlockPos(), this.getBlockState(), this.getBlockState(), 3);
        }
    }

    public void setSupported(boolean supported) {
        if (this.supported == supported) {
            return;
        }
        this.supported = supported;
        this.setChanged();
        if (this.level != null && !this.level.isClientSide) {
            this.level.sendBlockUpdated(this.getBlockPos(), this.getBlockState(), this.getBlockState(), 3);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putInt("PaddleLeft", this.paddleLeft);
        tag.putInt("PaddleRight", this.paddleRight);
        tag.putBoolean("Supported", this.supported);
        tag.putString("BoatType", this.boatType.getSerializedName());
        if (this.boatTexture != null) {
            tag.putString("BoatTexture", this.boatTexture);
        }
        if (this.boatLayer != null) {
            tag.putString("BoatLayer", this.boatLayer);
        }
        tag.putBoolean("BoatRaft", this.boatRaft);
        if (this.boatItemId != null) {
            tag.putString("BoatItemId", this.boatItemId);
        }
        if (this.boatParticle != null) {
            tag.putString("BoatParticle", this.boatParticle);
        }
        var riderList = new ListTag();
        for (var entry : this.riderSlots.entrySet()) {
            var riderTag = new CompoundTag();
            riderTag.putUUID("Id", entry.getKey());
            riderTag.putDouble("Z", entry.getValue());
            riderTag.putBoolean("Player", this.riderPlayers.contains(entry.getKey()));
            riderList.add(riderTag);
        }
        tag.put("Riders", riderList);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        this.paddleLeft = tag.getInt("PaddleLeft");
        this.paddleRight = tag.getInt("PaddleRight");
        this.supported = tag.getBoolean("Supported");
        String typeName = tag.getString("BoatType");
        for (Boat.Type type : Boat.Type.values()) {
            if (type.getSerializedName().equals(typeName)) {
                this.boatType = type;
                break;
            }
        }
        String texture = tag.getString("BoatTexture");
        this.boatTexture = texture.isEmpty() ? null : texture;
        String layer = tag.getString("BoatLayer");
        this.boatLayer = layer.isEmpty() ? null : layer;
        this.boatRaft = tag.getBoolean("BoatRaft");
        String itemId = tag.getString("BoatItemId");
        this.boatItemId = itemId.isEmpty() ? null : itemId;
        String particle = tag.getString("BoatParticle");
        this.boatParticle = particle.isEmpty() ? null : particle;
        this.riderSlots.clear();
        this.riderPlayers.clear();
        if (tag.contains("Riders", Tag.TAG_LIST)) {
            for (Tag entryTag : tag.getList("Riders", Tag.TAG_COMPOUND)) {
                var entry = (CompoundTag) entryTag;
                UUID rider = entry.getUUID("Id");
                this.riderSlots.put(rider, entry.getDouble("Z"));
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
        return this.saveWithoutMetadata(registries);
    }
}
