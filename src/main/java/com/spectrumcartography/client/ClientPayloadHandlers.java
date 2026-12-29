package com.spectrumcartography.client;

import com.spectrumcartography.client.screen.ArtisansCartographyScreen;
import com.spectrumcartography.client.screen.GeodeCompassScreen;
import com.spectrumcartography.compat.embersatlas.EmbersAtlasBridge;
import com.spectrumcartography.network.AtlasTableSyncPayload;
import com.spectrumcartography.network.CreateEmbersAtlasWaypointPayload;
import com.spectrumcartography.network.GeodeSearchStatusPayload;
import com.spectrumcartography.network.OpenGeodeCompassPayload;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * Client-only S2C payload handlers isolated from common payload classes so dedicated servers
 * never trigger JVM class verification against {@code net.minecraft.client.*} classes.
 */
public final class ClientPayloadHandlers {
    private ClientPayloadHandlers() {
    }

    public static void handleAtlasTableSync(AtlasTableSyncPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            Minecraft mc = Minecraft.getInstance();
            if (mc.screen instanceof ArtisansCartographyScreen screen
                    && screen.getMenu().containerId == payload.containerId()) {
                screen.applyServerSync(payload);
            }
        });
    }

    public static void handleCreateEmbersAtlasWaypoint(CreateEmbersAtlasWaypointPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            Minecraft mc = Minecraft.getInstance();
            String rawName = payload.translationKey().isEmpty()
                    ? payload.name()
                    : Component.translatableWithFallback(payload.translationKey(), payload.name()).getString();
            String cleanName = EmbersAtlasBridge.sanitizeWaypointName(rawName, payload.x(), payload.z());

            EmbersAtlasBridge.WaypointCreationResult result = EmbersAtlasBridge.createWaypoint(
                    cleanName,
                    payload.dimension(),
                    payload.x(),
                    payload.y(),
                    payload.z(),
                    payload.rgb()
            );
            if (mc.player != null) {
                switch (result) {
                    case SUCCESS -> mc.player.displayClientMessage(
                            Component.translatable(
                                    "message.spectrum_cartography.embersatlas.created",
                                    cleanName,
                                    payload.x(), payload.y(), payload.z()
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

    public static void handleOpenGeodeCompass(OpenGeodeCompassPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> Minecraft.getInstance().setScreen(new GeodeCompassScreen(payload)));
    }

    public static void handleGeodeSearchStatus(GeodeSearchStatusPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (Minecraft.getInstance().screen instanceof GeodeCompassScreen screen) {
                screen.applyStatusUpdate(payload);
            }
        });
    }
}
