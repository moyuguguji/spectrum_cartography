package com.spectrumcartography.geode;

import com.spectrumcartography.SpectrumCartography;
import com.spectrumcartography.SpectrumCartographyConfig;
import com.spectrumcartography.portal.SafeLandingFinder;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.ServerOpListEntry;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.level.storage.ServerLevelData;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.server.permission.PermissionAPI;
import net.neoforged.neoforge.server.permission.nodes.PermissionNode;
import net.neoforged.neoforge.server.permission.nodes.PermissionTypes;

import java.util.Map;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Explorer's Compass Enhance-style teleportation for the Geode Compass:
 * - Respects server config (allowTeleport, teleportRequiresPrivilege, teleportCooldownSeconds)
 * - Supports Creative mode, OP / singleplayer cheats, and NeoForge PermissionAPI node
 * - Resolves a safe landing spot inside the located geode's hollow chamber when possible,
 *   or safely on the surface above it so the player never suffocates or falls into hazards.
 */
public final class GeodeTeleportHelper {
    public static final PermissionNode<Boolean> TELEPORT_PERMISSION = new PermissionNode<>(
            SpectrumCartography.MOD_ID,
            "geode_compass.teleport",
            PermissionTypes.BOOLEAN,
            (player, playerUUID, context) -> false
    );

    private static final Map<UUID, Long> LAST_TELEPORT_MS = new ConcurrentHashMap<>();

    private GeodeTeleportHelper() {
    }

    public static void clearCooldowns() {
        LAST_TELEPORT_MS.clear();
    }

    /**
     * Pure permission evaluator for deterministic unit testing.
     */
    public static boolean evaluateTeleportPermission(
            boolean allowTeleport,
            boolean requirePrivilege,
            boolean isCreative,
            boolean hasOpOrCheats,
            boolean hasPermissionNode
    ) {
        if (!allowTeleport) {
            return false;
        }
        if (!requirePrivilege) {
            return true;
        }
        return isCreative || hasOpOrCheats || hasPermissionNode;
    }

    /**
     * Pure cooldown evaluator returning remaining whole seconds (rounded up), or 0 when ready.
     */
    public static long remainingCooldownSeconds(long lastTeleportEpochMs, long nowEpochMs, int cooldownSeconds) {
        if (cooldownSeconds <= 0 || lastTeleportEpochMs <= 0L) {
            return 0L;
        }
        long elapsedMs = Math.max(0L, nowEpochMs - lastTeleportEpochMs);
        long cooldownMs = cooldownSeconds * 1000L;
        if (elapsedMs >= cooldownMs) {
            return 0L;
        }
        return (cooldownMs - elapsedMs + 999L) / 1000L;
    }

    public static boolean canPlayerTeleport(MinecraftServer server, ServerPlayer player) {
        boolean allowTeleport = SpectrumCartographyConfig.isGeodeTeleportAllowed();
        boolean requirePrivilege = SpectrumCartographyConfig.doesGeodeTeleportRequirePrivilege();
        boolean isCreative = player.isCreative();
        boolean hasOpOrCheats = isCheatModeEnabled(server, player) || isOp(server, player) || player.hasPermissions(2);
        boolean hasNode = Boolean.TRUE.equals(PermissionAPI.getPermission(player, TELEPORT_PERMISSION));
        return evaluateTeleportPermission(allowTeleport, requirePrivilege, isCreative, hasOpOrCheats, hasNode);
    }

    private static boolean isCheatModeEnabled(MinecraftServer server, ServerPlayer player) {
        if (server != null && server.isSingleplayer()) {
            ServerLevel level = server.getLevel(player.level().dimension());
            if (level != null) {
                LevelData data = level.getLevelData();
                if (data instanceof ServerLevelData serverLevelData) {
                    return serverLevelData.isAllowCommands();
                }
            }
        }
        return false;
    }

    private static boolean isOp(MinecraftServer server, ServerPlayer player) {
        if (server == null) {
            return false;
        }
        ServerOpListEntry entry = server.getPlayerList().getOps().get(player.getGameProfile());
        return entry != null;
    }

    public static void tryTeleport(ServerPlayer player, ItemStack stack) {
        MinecraftServer server = player.getServer();
        if (server == null) {
            return;
        }

        if (!canPlayerTeleport(server, player)) {
            SpectrumCartography.LOGGER.warn("Player {} tried to teleport with Geode Compass without permission.",
                    player.getDisplayName().getString());
            player.displayClientMessage(
                    Component.translatable("message.spectrum_cartography.geode.teleport_denied")
                            .withStyle(ChatFormatting.RED),
                    true
            );
            return;
        }

        GeodeCompassData data = GeodeCompassItem.getData(stack);
        if (data.state() != GeodeCompassData.SearchState.FOUND
                || data.foundPos().isEmpty()
                || data.foundDimension().isEmpty()) {
            return;
        }

        int cooldownSeconds = SpectrumCartographyConfig.getGeodeTeleportCooldownSeconds();
        long now = System.currentTimeMillis();
        if (!player.isCreative() && cooldownSeconds > 0) {
            long last = LAST_TELEPORT_MS.getOrDefault(player.getUUID(), 0L);
            long remaining = remainingCooldownSeconds(last, now, cooldownSeconds);
            if (remaining > 0L) {
                player.displayClientMessage(
                        Component.translatable("message.spectrum_cartography.geode.teleport_cooldown", remaining)
                                .withStyle(ChatFormatting.YELLOW),
                        true
                );
                return;
            }
        }

        ResourceLocation dimId = data.foundDimension().get();
        ResourceKey<Level> targetDimKey = ResourceKey.create(Registries.DIMENSION, dimId);
        ServerLevel targetLevel = server.getLevel(targetDimKey);
        if (targetLevel == null) {
            player.displayClientMessage(
                    Component.translatable("message.spectrum_cartography.portal.wrong_dimension", dimId.toString())
                            .withStyle(ChatFormatting.RED),
                    true
            );
            return;
        }

        BlockPos foundPos = data.foundPos().get();
        Vec3 safeDest = findSafeGeodeTeleportPos(targetLevel, foundPos);

        player.stopRiding();
        player.fallDistance = 0.0F;
        if (targetLevel == player.serverLevel()) {
            player.connection.teleport(safeDest.x, safeDest.y, safeDest.z, player.getYRot(), player.getXRot());
        } else {
            player.teleportTo(targetLevel, safeDest.x, safeDest.y, safeDest.z, player.getYRot(), player.getXRot());
        }
        if (!player.isFallFlying()) {
            player.setDeltaMovement(player.getDeltaMovement().x(), 0.0, player.getDeltaMovement().z());
            player.setOnGround(true);
        }

        if (!player.isCreative() && cooldownSeconds > 0) {
            LAST_TELEPORT_MS.put(player.getUUID(), now);
        }

        // Record the geode as visited right away if the safe landing spot is within 20 blocks
        GeodeSearchManager.recordIfPlayerReachedTarget(targetLevel, player, stack);

        targetLevel.playSound(null, safeDest.x, safeDest.y, safeDest.z,
                SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.85F, 1.05F);
        targetLevel.playSound(null, safeDest.x, safeDest.y, safeDest.z,
                SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 1.0F, 1.15F);
        targetLevel.sendParticles(ParticleTypes.PORTAL, safeDest.x, safeDest.y + 1.0, safeDest.z,
                28, 0.45, 0.65, 0.45, 0.08);

        ResourceLocation geodeId = data.targetGeodeId().orElse(ResourceLocation.withDefaultNamespace("amethyst_geode"));
        Component geodeName = Component.translatableWithFallback(
                GeodeFeatureRegistry.translationKeyFor(geodeId),
                GeodeFeatureRegistry.prettifyId(geodeId)
        );
        player.displayClientMessage(
                Component.translatable("message.spectrum_cartography.geode.teleported",
                        geodeName,
                        (int) Math.floor(safeDest.x),
                        (int) Math.floor(safeDest.y),
                        (int) Math.floor(safeDest.z)
                ).withStyle(ChatFormatting.LIGHT_PURPLE),
                true
        );
    }

    /**
     * Resolves a safe teleport landing spot for a located geode:
     * 1. First searches the hollow interior / immediate vicinity of the geode (radius 5 horizontally, -4..+6 vertically)
     *    for the closest safe 2-block-tall standing spot on solid non-hazardous ground.
     * 2. Falls back to {@link SafeLandingFinder#findSafeDestination} (safe surface above the geode or ceiling pocket).
     */
    public static Vec3 findSafeGeodeTeleportPos(ServerLevel level, BlockPos foundPos) {
        int chunkX = SectionPos.blockToSectionCoord(foundPos.getX());
        int chunkZ = SectionPos.blockToSectionCoord(foundPos.getZ());
        level.getChunk(chunkX, chunkZ);

        // Load adjacent chunks only if the 5-block search box crosses a chunk border
        int minCx = SectionPos.blockToSectionCoord(foundPos.getX() - 5);
        int maxCx = SectionPos.blockToSectionCoord(foundPos.getX() + 5);
        int minCz = SectionPos.blockToSectionCoord(foundPos.getZ() - 5);
        int maxCz = SectionPos.blockToSectionCoord(foundPos.getZ() + 5);
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                if (cx != chunkX || cz != chunkZ) {
                    level.getChunk(cx, cz);
                }
            }
        }

        BlockPos bestSpot = null;
        double bestDistSq = Double.MAX_VALUE;
        for (int dy = -4; dy <= 6; dy++) {
            for (int dx = -5; dx <= 5; dx++) {
                for (int dz = -5; dz <= 5; dz++) {
                    BlockPos candidate = foundPos.offset(dx, dy, dz);
                    if (SafeLandingFinder.isSafeStandingSpot(level, candidate)) {
                        double distSq = candidate.distSqr(foundPos);
                        if (distSq < bestDistSq) {
                            bestDistSq = distSq;
                            bestSpot = candidate;
                        }
                    }
                }
            }
        }

        if (bestSpot != null) {
            return new Vec3(bestSpot.getX() + 0.5, bestSpot.getY(), bestSpot.getZ() + 0.5);
        }

        return SafeLandingFinder.findSafeDestination(
                level,
                foundPos.getX(),
                OptionalInt.of(foundPos.getY()),
                foundPos.getZ()
        );
    }
}
