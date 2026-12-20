package com.spectrumcartography.network;

import com.spectrumcartography.SpectrumCartography;
import com.spectrumcartography.client.screen.GeodeCompassScreen;
import com.spectrumcartography.geode.GeodeCompassData;
import com.spectrumcartography.geode.GeodeFeatureRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.ArrayList;
import java.util.List;

/**
 * S2C payload opening the Geode Compass selection screen with all geodes available in the player's current dimension.
 */
public record OpenGeodeCompassPayload(
        boolean mainHand,
        ResourceLocation dimensionId,
        boolean canTeleport,
        GeodeCompassData currentData,
        List<GeodeFeatureRegistry.GeodeEntry> geodes
) implements CustomPacketPayload {

    public static final Type<OpenGeodeCompassPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(SpectrumCartography.MOD_ID, "open_geode_compass"));

    public static final StreamCodec<RegistryFriendlyByteBuf, OpenGeodeCompassPayload> STREAM_CODEC =
            new StreamCodec<>() {
                @Override
                public OpenGeodeCompassPayload decode(RegistryFriendlyByteBuf buf) {
                    boolean mainHand = buf.readBoolean();
                    ResourceLocation dimId = buf.readResourceLocation();
                    boolean canTeleport = buf.readBoolean();
                    GeodeCompassData data = GeodeCompassData.STREAM_CODEC.decode(buf);
                    int count = buf.readVarInt();
                    List<GeodeFeatureRegistry.GeodeEntry> geodes = new ArrayList<>(Math.min(count, 256));
                    for (int i = 0; i < count; i++) {
                        ResourceLocation id = buf.readResourceLocation();
                        String key = buf.readUtf(128);
                        String fallback = buf.readUtf(128);
                        int chance = buf.readVarInt();
                        int biomeCount = buf.readVarInt();
                        boolean solidCheck = buf.readBoolean();
                        geodes.add(new GeodeFeatureRegistry.GeodeEntry(id, key, fallback, chance, biomeCount, solidCheck));
                    }
                    return new OpenGeodeCompassPayload(mainHand, dimId, canTeleport, data, geodes);
                }

                @Override
                public void encode(RegistryFriendlyByteBuf buf, OpenGeodeCompassPayload payload) {
                    buf.writeBoolean(payload.mainHand);
                    buf.writeResourceLocation(payload.dimensionId);
                    buf.writeBoolean(payload.canTeleport);
                    GeodeCompassData.STREAM_CODEC.encode(buf, payload.currentData);
                    buf.writeVarInt(payload.geodes.size());
                    for (GeodeFeatureRegistry.GeodeEntry entry : payload.geodes) {
                        buf.writeResourceLocation(entry.id());
                        buf.writeUtf(entry.displayNameKey(), 128);
                        buf.writeUtf(entry.fallbackName(), 128);
                        buf.writeVarInt(entry.rarityChance());
                        buf.writeVarInt(entry.biomeCount());
                        buf.writeBoolean(entry.requiresSolidCheck());
                    }
                }
            };

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleClient(OpenGeodeCompassPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> Minecraft.getInstance().setScreen(new GeodeCompassScreen(payload)));
    }
}
