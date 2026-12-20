package com.spectrumcartography;

import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * Common configuration for Spectrum Cartography (including Explorer's Compass Enhance-style
 * Geode Compass teleportation settings).
 */
public final class SpectrumCartographyConfig {
    private static final ModConfigSpec.Builder COMMON_BUILDER = new ModConfigSpec.Builder();

    public static final ModConfigSpec.BooleanValue ALLOW_GEODE_COMPASS_TELEPORT;
    public static final ModConfigSpec.BooleanValue GEODE_TELEPORT_REQUIRES_PRIVILEGE;
    public static final ModConfigSpec.IntValue GEODE_TELEPORT_COOLDOWN_SECONDS;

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
}
