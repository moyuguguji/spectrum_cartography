package com.spectrumcartography.network;

import com.spectrumcartography.SpectrumCartography;
import com.spectrumcartography.client.screen.GeodeCompassScreen;
import com.spectrumcartography.geode.GeodeCompassData;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * S2C payload pushing live Geode Compass search progress and completion status to an open GeodeCompassScreen.
 */
public record GeodeSearchStatusPayload(
        GeodeCompassData.SearchState state,
        ResourceLocation geodeId,
        BlockPos foundPos,
        boolean hasPos,
        int samplesChecked
) implements CustomPacketPayload {

    public static final Type<GeodeSearchStatusPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(SpectrumCartography.MOD_ID, "geode_search_status"));

    public static final StreamCodec<RegistryFriendlyByteBuf, GeodeSearchStatusPayload> STREAM_CODEC =
            new StreamCodec<>() {
                @Override
                public GeodeSearchStatusPayload decode(RegistryFriendlyByteBuf buf) {
                    GeodeCompassData.SearchState state = GeodeCompassData.SearchState.byId(buf.readVarInt());
                    ResourceLocation id = buf.readResourceLocation();
                    BlockPos pos = buf.readBlockPos();
                    boolean hasPos = buf.readBoolean();
                    int samples = buf.readVarInt();
                    return new GeodeSearchStatusPayload(state, id, pos, hasPos, samples);
                }

                @Override
                public void encode(RegistryFriendlyByteBuf buf, GeodeSearchStatusPayload payload) {
                    buf.writeVarInt(payload.state.id());
                    buf.writeResourceLocation(payload.geodeId);
                    buf.writeBlockPos(payload.foundPos);
                    buf.writeBoolean(payload.hasPos);
                    buf.writeVarInt(payload.samplesChecked);
                }
            };

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleClient(GeodeSearchStatusPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (Minecraft.getInstance().screen instanceof GeodeCompassScreen screen) {
                screen.applyStatusUpdate(payload);
            }
        });
    }
}
