package com.spectrumcartography.compat.embersatlas;

import com.spectrumcartography.SpectrumCartography;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.fml.ModList;

/**
 * Safe bridge for optional Ember's Atlas mod waypoint integration.
 * All calls into dev.tysontheember.embersatlas.api.* are isolated behind a ModList check.
 */
public final class EmbersAtlasBridge {
    public static final String MOD_ID = "embersatlas";
    public static final String DEFAULT_GROUP = "Spectrum";
    public static final int MAX_WAYPOINT_NAME_LENGTH = 64;
    public static final int SPECTRUM_PURPLE_RGB = 0x9B30FF;

    private EmbersAtlasBridge() {
    }

    public enum WaypointCreationResult {
        SUCCESS,
        NOT_INSTALLED,
        API_NOT_READY,
        FAILED
    }

    public static boolean isLoaded() {
        return ModList.get().isLoaded(MOD_ID);
    }

    public static boolean isReady() {
        if (!isLoaded()) {
            return false;
        }
        try {
            return EmbersAtlasApiInvoker.isApiReady();
        } catch (Throwable t) {
            SpectrumCartography.LOGGER.warn("Failed to query Ember's Atlas API readiness", t);
            return false;
        }
    }

    /**
     * Sanitizes a waypoint name to conform to Ember's Atlas Marker.NAME_LENGTH (64 chars, non-blank).
     */
    public static String sanitizeWaypointName(String raw, int x, int z) {
        String trimmed = raw == null ? "" : raw.strip();
        if (trimmed.isEmpty()) {
            trimmed = "Atlas (" + x + ", " + z + ")";
        }
        if (trimmed.length() > MAX_WAYPOINT_NAME_LENGTH) {
            trimmed = trimmed.substring(0, MAX_WAYPOINT_NAME_LENGTH).strip();
        }
        if (trimmed.isEmpty()) {
            return "Atlas";
        }
        return trimmed;
    }

    public static int sanitizeRgb(int color) {
        return color & 0xFFFFFF;
    }

    /**
     * Must be invoked on the Minecraft client main thread.
     */
    public static WaypointCreationResult createWaypoint(
            String rawName,
            ResourceLocation dimension,
            int x,
            int y,
            int z,
            int rgb
    ) {
        return createWaypoint(rawName, dimension, x, y, z, rgb, DEFAULT_GROUP);
    }

    public static WaypointCreationResult createWaypoint(
            String rawName,
            ResourceLocation dimension,
            int x,
            int y,
            int z,
            int rgb,
            String group
    ) {
        if (!isLoaded()) {
            return WaypointCreationResult.NOT_INSTALLED;
        }
        String cleanName = sanitizeWaypointName(rawName, x, z);
        int cleanRgb = sanitizeRgb(rgb);
        try {
            return EmbersAtlasApiInvoker.createWaypoint(cleanName, dimension, x, y, z, cleanRgb, group);
        } catch (Throwable t) {
            SpectrumCartography.LOGGER.error("Failed to create Ember's Atlas waypoint '{}' at ({}, {}, {})", cleanName, x, y, z, t);
            return WaypointCreationResult.FAILED;
        }
    }
}
