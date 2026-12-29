package com.spectrumcartography;

import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * Common configuration for Spectrum Cartography (editable in-game via Neo Mod Menu / Better ModList / NeoForge Config Screen).
 */
public final class SpectrumCartographyConfig {
    private static final ModConfigSpec.Builder COMMON_BUILDER = new ModConfigSpec.Builder();

    public static final ModConfigSpec.BooleanValue ALLOW_GEODE_COMPASS_TELEPORT;
    public static final ModConfigSpec.BooleanValue GEODE_TELEPORT_REQUIRES_PRIVILEGE;
    public static final ModConfigSpec.IntValue GEODE_TELEPORT_COOLDOWN_SECONDS;
    public static final ModConfigSpec.IntValue GEODE_MAX_SEARCH_RADIUS_CHUNKS;
    public static final ModConfigSpec.IntValue GEODE_MAX_SAMPLES;

    public static final ModConfigSpec.IntValue PORTAL_CHANNEL_DURATION_TICKS;
    public static final ModConfigSpec.IntValue PORTAL_OUTGOING_DURATION_SECONDS;
    public static final ModConfigSpec.IntValue PORTAL_RETURN_DURATION_SECONDS;
    public static final ModConfigSpec.IntValue PORTAL_INK_COST_PER_BLOCK;

    public static final ModConfigSpec COMMON_SPEC;

    static {
        COMMON_BUILDER.push("GeodeCompass");

        ALLOW_GEODE_COMPASS_TELEPORT = COMMON_BUILDER
                .comment("Allows a player to teleport to a located geode via the Geode Compass Teleport button (matches Explorer's Compass Enhance).")
                .define("allowTeleport", true);

        GEODE_TELEPORT_REQUIRES_PRIVILEGE = COMMON_BUILDER
                .comment("When true (default, matching Explorer's Compass Enhance), teleportation requires Creative mode, OP / cheat permissions, or the 'spectrum_cartography.geode_compass.teleport' permission node. Set to false to allow all Survival players to teleport.")
                .define("teleportRequiresPrivilege", true);

        GEODE_TELEPORT_COOLDOWN_SECONDS = COMMON_BUILDER
                .comment("Cooldown in seconds between Geode Compass teleports for non-Creative players (0 disables cooldown).")
                .defineInRange("teleportCooldownSeconds", 0, 0, 3600);

        GEODE_MAX_SEARCH_RADIUS_CHUNKS = COMMON_BUILDER
                .comment("Maximum search radius in chunks for the Geode Compass (128 chunks = 2048 blocks).")
                .defineInRange("maxSearchRadiusChunks", 128, 16, 512);

        GEODE_MAX_SAMPLES = COMMON_BUILDER
                .comment("Maximum candidate chunks inspected per Geode Compass scan.")
                .defineInRange("maxSamples", 4096, 256, 32768);

        COMMON_BUILDER.pop();

        COMMON_BUILDER.push("InkPortal");

        PORTAL_CHANNEL_DURATION_TICKS = COMMON_BUILDER
                .comment("Paintbrush channeling duration in ticks to open an Ink Portal (20 ticks = 1 second, default 60 = 3s).")
                .defineInRange("channelDurationTicks", 60, 10, 200);

        PORTAL_OUTGOING_DURATION_SECONDS = COMMON_BUILDER
                .comment("Lifetime of the outgoing Ink Portal in seconds (default 120 = 2 minutes).")
                .defineInRange("outgoingDurationSeconds", 120, 15, 3600);

        PORTAL_RETURN_DURATION_SECONDS = COMMON_BUILDER
                .comment("Lifetime of the return Ink Portal spawned on arrival in seconds (default 600 = 10 minutes).")
                .defineInRange("returnDurationSeconds", 600, 30, 7200);

        PORTAL_INK_COST_PER_BLOCK = COMMON_BUILDER
                .comment("Purple Ink cost per block of horizontal distance (default 10).")
                .defineInRange("inkCostPerBlock", 10, 0, 1000);

        COMMON_BUILDER.pop();
        COMMON_SPEC = COMMON_BUILDER.build();
    }

    private SpectrumCartographyConfig() {
    }

    public static boolean isGeodeTeleportAllowed() {
        return COMMON_SPEC.isLoaded() ? ALLOW_GEODE_COMPASS_TELEPORT.get() : true;
    }

    public static boolean doesGeodeTeleportRequirePrivilege() {
        return COMMON_SPEC.isLoaded() ? GEODE_TELEPORT_REQUIRES_PRIVILEGE.get() : true;
    }

    public static int getGeodeTeleportCooldownSeconds() {
        return COMMON_SPEC.isLoaded() ? GEODE_TELEPORT_COOLDOWN_SECONDS.get() : 0;
    }

    public static int getGeodeMaxSearchRadiusChunks() {
        return COMMON_SPEC.isLoaded() ? GEODE_MAX_SEARCH_RADIUS_CHUNKS.get() : 128;
    }

    public static int getGeodeMaxSamples() {
        return COMMON_SPEC.isLoaded() ? GEODE_MAX_SAMPLES.get() : 4096;
    }

    public static int getPortalChannelDurationTicks() {
        return COMMON_SPEC.isLoaded() ? PORTAL_CHANNEL_DURATION_TICKS.get() : 60;
    }

    public static int getPortalOutgoingDurationTicks() {
        return (COMMON_SPEC.isLoaded() ? PORTAL_OUTGOING_DURATION_SECONDS.get() : 120) * 20;
    }

    public static int getPortalReturnDurationTicks() {
        return (COMMON_SPEC.isLoaded() ? PORTAL_RETURN_DURATION_SECONDS.get() : 600) * 20;
    }

    public static long getPortalInkCostPerBlock() {
        return COMMON_SPEC.isLoaded() ? PORTAL_INK_COST_PER_BLOCK.get() : 10L;
    }
}
