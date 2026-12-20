package com.spectrumcartography.network;

import com.spectrumcartography.SpectrumCartography;
import com.spectrumcartography.compat.embersatlas.EmbersAtlasBridge;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * S2C payload instructing the client to create a waypoint in Ember's Atlas at the resolved coordinates.
 */
public record CreateEmbersAtlasWaypointPayload(
        String name,
        ResourceLocation dimension,
        int x,
        int y,
        int z,
        int rgb
) implements CustomPacketPayload {

    public static final Type<CreateEmbersAtlasWaypointPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(SpectrumCartography.MOD_ID, "create_atlas_waypoint"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CreateEmbersAtlasWaypointPayload> STREAM_CODEC =
            new StreamCodec<>() {
                @Override
                public CreateEmbersAtlasWaypointPayload decode(RegistryFriendlyByteBuf buf) {
                    String name = buf.readUtf(64);
                    ResourceLocation dim = buf.readResourceLocation();
                    int x = buf.readInt();
                    int y = buf.readInt();
                    int z = buf.readInt();
                    int rgb = buf.readInt();
                    return new CreateEmbersAtlasWaypointPayload(name, dim, x, y, z, rgb);
                }

                @Override
                public void encode(RegistryFriendlyByteBuf buf, CreateEmbersAtlasWaypointPayload payload) {
                    buf.writeUtf(payload.name == null ? "" : payload.name, 64);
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

    public static void handleClient(CreateEmbersAtlasWaypointPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            Minecraft mc = Minecraft.getInstance();
            EmbersAtlasBridge.WaypointCreationResult result = EmbersAtlasBridge.createWaypoint(
                    payload.name,
                    payload.dimension,
                    payload.x,
                    payload.y,
                    payload.z,
                    payload.rgb
            );
            if (mc.player != null) {
                switch (result) {
                    case SUCCESS -> mc.player.displayClientMessage(
                            Component.translatable(
                                    "message.spectrum_cartography.embersatlas.created",
                                    EmbersAtlasBridge.sanitizeWaypointName(payload.name, payload.x, payload.z),
                                    payload.x, payload.y, payload.z
                            ).withStyle(ChatFormatting.GREEN),
                            false
                    );
                    case NOT_INSTALLED -> mc.player.displayClientMessage(
                            Component.translatable("message.spectrum_cartography.embersatlas.not_installed")
                                    .withStyle(ChatFormatting.RED),
                            true
                    );
                    default -> mc.player.displayClientMessage(
                            Component.translatable("message.spectrum_cartography.embersatlas.failed")
                                    .withStyle(ChatFormatting.RED),
                            true
                    );
                }
            }
        });
    }
}
