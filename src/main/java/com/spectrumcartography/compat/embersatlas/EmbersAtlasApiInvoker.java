package com.spectrumcartography.compat.embersatlas;

import dev.tysontheember.embersatlas.api.AtlasClientApi;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

/**
 * Direct caller into Ember's Atlas client API.
 * Only class-loaded when ModList.get().isLoaded("embersatlas") is true.
 */
final class EmbersAtlasApiInvoker {
    private EmbersAtlasApiInvoker() {
    }

    static boolean isApiReady() {
        return AtlasClientApi.available();
    }

    static EmbersAtlasBridge.WaypointCreationResult createWaypoint(
            String sanitizedName,
            ResourceLocation dimension,
            int x,
            int y,
            int z,
            int rgb,
            String group
    ) {
        if (!AtlasClientApi.available()) {
            return EmbersAtlasBridge.WaypointCreationResult.API_NOT_READY;
        }
        ResourceKey<Level> dimKey = ResourceKey.create(Registries.DIMENSION, dimension);
        boolean ok = AtlasClientApi.addWaypoint(
                new BlockPos(x, y, z),
                sanitizedName,
                dimKey,
                group == null ? EmbersAtlasBridge.DEFAULT_GROUP : group,
                rgb & 0xFFFFFF
        );
        return ok
                ? EmbersAtlasBridge.WaypointCreationResult.SUCCESS
                : EmbersAtlasBridge.WaypointCreationResult.FAILED;
    }
}
