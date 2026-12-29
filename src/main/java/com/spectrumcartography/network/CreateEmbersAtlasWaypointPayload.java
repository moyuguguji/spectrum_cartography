package com.spectrumcartography.network;

import com.spectrumcartography.SpectrumCartography;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * S2C payload instructing the client to create a waypoint in Ember's Atlas at the resolved coordinates.
 * When {@code translationKey} is non-empty, the client resolves it in its own locale with {@code name} as fallback.
 */
public record CreateEmbersAtlasWaypointPayload(
        String name,
        String translationKey,
        ResourceLocation dimension,
        int x,
        int y,
        int z,
        int rgb
) implements CustomPacketPayload {

    public CreateEmbersAtlasWaypointPayload(String name, ResourceLocation dimension, int x, int y, int z, int rgb) {
        this(name, "", dimension, x, y, z, rgb);
    }

    public static final Type<CreateEmbersAtlasWaypointPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(SpectrumCartography.MOD_ID, "create_atlas_waypoint"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CreateEmbersAtlasWaypointPayload> STREAM_CODEC =
            new StreamCodec<>() {
                @Override
                public CreateEmbersAtlasWaypointPayload decode(RegistryFriendlyByteBuf buf) {
                    String name = buf.readUtf(64);
                    String translationKey = buf.readUtf(128);
                    ResourceLocation dim = buf.readResourceLocation();
                    int x = buf.readInt();
                    int y = buf.readInt();
                    int z = buf.readInt();
                    int rgb = buf.readInt();
                    return new CreateEmbersAtlasWaypointPayload(name, translationKey, dim, x, y, z, rgb);
                }

                @Override
                public void encode(RegistryFriendlyByteBuf buf, CreateEmbersAtlasWaypointPayload payload) {
                    buf.writeUtf(payload.name == null ? "" : payload.name, 64);
                    buf.writeUtf(payload.translationKey == null ? "" : payload.translationKey, 128);
                    buf.writeResourceLocation(payload.dimension);
                    buf.writeInt(payload.x);
                    buf.writeInt(payload.y);
                    buf.writeInt(payload.z);
                    buf.writeInt(payload.rgb);
                }
            };

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
