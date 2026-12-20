package com.spectrumcartography.network;

import com.spectrumcartography.SpectrumCartography;
import com.spectrumcartography.atlas.AtlasMarkedPoint;
import com.spectrumcartography.client.screen.ArtisansCartographyScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * S2C payload synchronizing the Artisan's Atlas state (map pixels, upgrade tier, scale,
 * search radius, displayed center, discovered structure targets, and current marked point)
 * to the open Artisan's Cartography Table GUI.
 */
public record AtlasTableSyncPayload(
        int containerId,
        boolean hasAtlas,
        int upgradeLevel,
        byte scale,
        int searchRadiusChunks,
        BlockPos displayedCenter,
        ResourceLocation dimension,
        Optional<ResourceLocation> targetId,
        List<BlockPos> discoveredTargets,
        List<BlockPos> visitedTargets,
        Optional<AtlasMarkedPoint> markedPoint,
        byte[] colors
) implements CustomPacketPayload {

    public static final Type<AtlasTableSyncPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(SpectrumCartography.MOD_ID, "atlas_table_sync"));

    public static final StreamCodec<RegistryFriendlyByteBuf, AtlasTableSyncPayload> STREAM_CODEC =
            new StreamCodec<>() {
                @Override
                public AtlasTableSyncPayload decode(RegistryFriendlyByteBuf buf) {
                    int containerId = buf.readVarInt();
                    boolean hasAtlas = buf.readBoolean();
                    int upgradeLevel = buf.readVarInt();
                    byte scale = buf.readByte();
                    int searchRadiusChunks = buf.readVarInt();
                    BlockPos displayedCenter = buf.readBlockPos();
                    ResourceLocation dimension = buf.readResourceLocation();
                    Optional<ResourceLocation> targetId = buf.readOptional(FriendlyByteBuf::readResourceLocation);

                    int targetCount = buf.readVarInt();
                    List<BlockPos> targets = new ArrayList<>(Math.min(targetCount, 256));
                    for (int i = 0; i < targetCount; i++) {
                        targets.add(buf.readBlockPos());
                    }

                    int visitedCount = buf.readVarInt();
                    List<BlockPos> visited = new ArrayList<>(Math.min(visitedCount, 512));
                    for (int i = 0; i < visitedCount; i++) {
                        visited.add(buf.readBlockPos());
                    }

                    Optional<AtlasMarkedPoint> marked = buf.readOptional(b -> AtlasMarkedPoint.STREAM_CODEC.decode(b));

                    int colorLen = buf.readVarInt();
                    byte[] colors = new byte[colorLen];
                    if (colorLen > 0) {
                        buf.readBytes(colors);
                    }

                    return new AtlasTableSyncPayload(
                            containerId,
                            hasAtlas,
                            upgradeLevel,
                            scale,
                            searchRadiusChunks,
                            displayedCenter,
                            dimension,
                            targetId,
                            targets,
                            visited,
                            marked,
                            colors
                    );
                }

                @Override
                public void encode(RegistryFriendlyByteBuf buf, AtlasTableSyncPayload payload) {
                    buf.writeVarInt(payload.containerId);
                    buf.writeBoolean(payload.hasAtlas);
                    buf.writeVarInt(payload.upgradeLevel);
                    buf.writeByte(payload.scale);
                    buf.writeVarInt(payload.searchRadiusChunks);
                    buf.writeBlockPos(payload.displayedCenter);
                    buf.writeResourceLocation(payload.dimension);
                    buf.writeOptional(payload.targetId, FriendlyByteBuf::writeResourceLocation);

                    buf.writeVarInt(payload.discoveredTargets.size());
                    for (BlockPos pos : payload.discoveredTargets) {
                        buf.writeBlockPos(pos);
                    }

                    buf.writeVarInt(payload.visitedTargets.size());
                    for (BlockPos pos : payload.visitedTargets) {
                        buf.writeBlockPos(pos);
                    }

                    buf.writeOptional(payload.markedPoint, (b, pt) -> AtlasMarkedPoint.STREAM_CODEC.encode(b, pt));

                    buf.writeVarInt(payload.colors.length);
                    if (payload.colors.length > 0) {
                        buf.writeBytes(payload.colors);
                    }
                }
            };

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleClient(AtlasTableSyncPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            Minecraft mc = Minecraft.getInstance();
            if (mc.screen instanceof ArtisansCartographyScreen screen
                    && screen.getMenu().containerId == payload.containerId) {
                screen.applyServerSync(payload);
            }
        });
    }
}
