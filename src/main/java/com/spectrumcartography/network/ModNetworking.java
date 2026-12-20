package com.spectrumcartography.network;

import com.spectrumcartography.SpectrumCartography;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

public final class ModNetworking {
    private ModNetworking() {
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar(SpectrumCartography.MOD_ID).versioned("1");
        registrar.playToClient(
                AtlasTableSyncPayload.TYPE,
                AtlasTableSyncPayload.STREAM_CODEC,
                AtlasTableSyncPayload::handleClient
        );
        registrar.playToServer(
                AtlasTableActionPayload.TYPE,
                AtlasTableActionPayload.STREAM_CODEC,
                AtlasTableActionPayload::handleServer
        );
        registrar.playToClient(
                CreateEmbersAtlasWaypointPayload.TYPE,
                CreateEmbersAtlasWaypointPayload.STREAM_CODEC,
                CreateEmbersAtlasWaypointPayload::handleClient
        );
        registrar.playToClient(
                OpenGeodeCompassPayload.TYPE,
                OpenGeodeCompassPayload.STREAM_CODEC,
                OpenGeodeCompassPayload::handleClient
        );
        registrar.playToServer(
                GeodeCompassActionPayload.TYPE,
                GeodeCompassActionPayload.STREAM_CODEC,
                GeodeCompassActionPayload::handleServer
        );
        registrar.playToClient(
                GeodeSearchStatusPayload.TYPE,
                GeodeSearchStatusPayload.STREAM_CODEC,
                GeodeSearchStatusPayload::handleClient
        );
    }
}
