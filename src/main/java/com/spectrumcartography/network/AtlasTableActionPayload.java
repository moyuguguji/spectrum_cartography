package com.spectrumcartography.network;

import com.spectrumcartography.SpectrumCartography;
import com.spectrumcartography.menu.ArtisansCartographyMenu;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * C2S payload sent from the Artisan's Cartography Table GUI when the player upgrades the atlas,
 * marks or clears a destination point, or requests creating a Diorama waypoint.
 */
public record AtlasTableActionPayload(
        int containerId,
        Action action,
        int x,
        int y,
        int z,
        String name
) implements CustomPacketPayload {

    public enum Action {
        UPGRADE,
        MARK_POINT,
        CLEAR_MARK,
        REQUEST_WAYPOINT
    }

    public static final Type<AtlasTableActionPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(SpectrumCartography.MOD_ID, "atlas_table_action"));

    public static final StreamCodec<RegistryFriendlyByteBuf, AtlasTableActionPayload> STREAM_CODEC =
            new StreamCodec<>() {
                @Override
                public AtlasTableActionPayload decode(RegistryFriendlyByteBuf buf) {
                    int containerId = buf.readVarInt();
                    Action action = buf.readEnum(Action.class);
                    int x = buf.readInt();
                    int y = buf.readInt();
                    int z = buf.readInt();
                    String name = buf.readUtf(64);
                    return new AtlasTableActionPayload(containerId, action, x, y, z, name);
                }

                @Override
                public void encode(RegistryFriendlyByteBuf buf, AtlasTableActionPayload payload) {
                    buf.writeVarInt(payload.containerId);
                    buf.writeEnum(payload.action);
                    buf.writeInt(payload.x);
                    buf.writeInt(payload.y);
                    buf.writeInt(payload.z);
                    buf.writeUtf(payload.name == null ? "" : payload.name, 64);
                }
            };

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleServer(AtlasTableActionPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() instanceof ServerPlayer serverPlayer
                    && serverPlayer.containerMenu instanceof ArtisansCartographyMenu menu
                    && menu.containerId == payload.containerId) {
                menu.handleClientAction(serverPlayer, payload);
            }
        });
    }
}
