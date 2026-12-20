package com.spectrumcartography.network;

import com.spectrumcartography.SpectrumCartography;
import com.spectrumcartography.compat.embersatlas.EmbersAtlasBridge;
import com.spectrumcartography.geode.GeodeCompassData;
import com.spectrumcartography.geode.GeodeFeatureRegistry;
import com.spectrumcartography.geode.GeodeSearchManager;
import com.spectrumcartography.geode.GeodeTeleportHelper;
import com.spectrumcartography.registry.ModDataComponents;
import com.spectrumcartography.registry.ModItems;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * C2S payload sent from GeodeCompassScreen when starting a search, resetting, creating an Ember's Atlas waypoint,
 * or teleporting to the located geode (Explorer's Compass Enhance style).
 */
public record GeodeCompassActionPayload(
        boolean mainHand,
        Action action,
        ResourceLocation geodeId
) implements CustomPacketPayload {

    public enum Action {
        SEARCH,
        RESET,
        CREATE_WAYPOINT,
        TELEPORT
    }

    public static final Type<GeodeCompassActionPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(SpectrumCartography.MOD_ID, "geode_compass_action"));

    public static final StreamCodec<RegistryFriendlyByteBuf, GeodeCompassActionPayload> STREAM_CODEC =
            new StreamCodec<>() {
                @Override
                public GeodeCompassActionPayload decode(RegistryFriendlyByteBuf buf) {
                    boolean mainHand = buf.readBoolean();
                    Action action = buf.readEnum(Action.class);
                    ResourceLocation id = buf.readResourceLocation();
                    return new GeodeCompassActionPayload(mainHand, action, id);
                }

                @Override
                public void encode(RegistryFriendlyByteBuf buf, GeodeCompassActionPayload payload) {
                    buf.writeBoolean(payload.mainHand);
                    buf.writeEnum(payload.action);
                    buf.writeResourceLocation(payload.geodeId);
                }
            };

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleServer(GeodeCompassActionPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            InteractionHand hand = payload.mainHand ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
            ItemStack stack = player.getItemInHand(hand);
            if (!stack.is(ModItems.GEODE_COMPASS.get())) {
                return;
            }

            switch (payload.action) {
                case SEARCH -> GeodeSearchManager.startSearch(player, hand, payload.geodeId);
                case RESET -> {
                    GeodeSearchManager.cancelPlayerSearch(player);
                    stack.set(ModDataComponents.GEODE_COMPASS_DATA.get(), GeodeCompassData.EMPTY);
                    PacketDistributor.sendToPlayer(player, new GeodeSearchStatusPayload(
                            GeodeCompassData.SearchState.IDLE,
                            payload.geodeId,
                            BlockPos.ZERO,
                            false,
                            0
                    ));
                }
                case CREATE_WAYPOINT -> {
                    GeodeCompassData data = stack.getOrDefault(ModDataComponents.GEODE_COMPASS_DATA.get(), GeodeCompassData.EMPTY);
                    if (data.state() == GeodeCompassData.SearchState.FOUND
                            && data.foundPos().isPresent()
                            && data.foundDimension().isPresent()) {
                        BlockPos pos = data.foundPos().get();
                        ResourceLocation geodeId = data.targetGeodeId().orElse(payload.geodeId);
                        String rawName = Component.translatableWithFallback(
                                GeodeFeatureRegistry.translationKeyFor(geodeId),
                                GeodeFeatureRegistry.prettifyId(geodeId)
                        ).getString();
                        String cleanName = EmbersAtlasBridge.sanitizeWaypointName(rawName, pos.getX(), pos.getZ());
                        PacketDistributor.sendToPlayer(player, new CreateEmbersAtlasWaypointPayload(
                                cleanName,
                                data.foundDimension().get(),
                                pos.getX(),
                                pos.getY(),
                                pos.getZ(),
                                EmbersAtlasBridge.SPECTRUM_PURPLE_RGB
                        ));
                    }
                }
                case TELEPORT -> GeodeTeleportHelper.tryTeleport(player, stack);
            }
        });
    }
}
