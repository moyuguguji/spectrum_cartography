package com.spectrumcartography.portal;

import com.spectrumcartography.SpectrumCartographyConfig;
import com.spectrumcartography.registry.ModEntities;
import de.dafuqs.revelationary.api.advancements.AdvancementHelper;
import de.dafuqs.spectrum.api.ink.InkPowered;
import de.dafuqs.spectrum.api.ink.color.InkColors;
import de.dafuqs.spectrum.registries.SpectrumSoundEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.Comparator;
import java.util.Optional;
import java.util.UUID;

/**
 * Validates Paintbrush portal activation, preloads destination chunks asynchronously,
 * drains Purple Ink (distance * 10), and spawns the 2-minute Outgoing Portal in front of the player.
 * The 10-minute Return Portal is generated lazily at the destination once a player teleports through.
 */
public final class InkPortalSpawner {
    public static final int CHANNEL_DURATION_TICKS = 60; // 3.0 seconds
    public static final int COOLDOWN_TICKS = 30;
    public static final int PRELOAD_TICKET_RADIUS = 2;
    public static final ResourceLocation PORTAL_UNLOCK_ADVANCEMENT =
            ResourceLocation.fromNamespaceAndPath("spectrum", "collect_pigment");

    public static final TicketType<ChunkPos> CHANNEL_PRELOAD_TICKET =
            TicketType.create("sc_portal_channel", Comparator.comparingLong(ChunkPos::toLong), 240);
    public static final TicketType<ChunkPos> PORTAL_PRELOAD_TICKET =
            TicketType.create("sc_portal_dest", Comparator.comparingLong(ChunkPos::toLong), InkPortalEntity.OUTGOING_DURATION_TICKS);

    private InkPortalSpawner() {
    }

    /**
     * Adds a non-blocking region chunk ticket at the portal destination so background worker threads
     * preload the target chunks during the 3-second cast and while the outgoing portal is open.
     */
    public static void preloadDestinationChunks(ServerLevel destLevel, int targetX, int targetZ, boolean portalActive) {
        ChunkPos chunkPos = new ChunkPos(SectionPos.blockToSectionCoord(targetX), SectionPos.blockToSectionCoord(targetZ));
        TicketType<ChunkPos> ticket = portalActive ? PORTAL_PRELOAD_TICKET : CHANNEL_PRELOAD_TICKET;
        destLevel.getChunkSource().addRegionTicket(ticket, chunkPos, PRELOAD_TICKET_RADIUS, chunkPos);
    }

    public static void releaseDestinationPreload(ServerLevel destLevel, int targetX, int targetZ) {
        ChunkPos chunkPos = new ChunkPos(SectionPos.blockToSectionCoord(targetX), SectionPos.blockToSectionCoord(targetZ));
        destLevel.getChunkSource().removeRegionTicket(PORTAL_PRELOAD_TICKET, chunkPos, PRELOAD_TICKET_RADIUS, chunkPos);
    }

    public record CheckResult(
            boolean valid,
            @Nullable MapTargetResolver.PortalTarget target,
            double distance,
            long inkCost,
            @Nullable Component errorMessage
    ) {
        public static CheckResult ok(MapTargetResolver.PortalTarget target, double distance, long inkCost) {
            return new CheckResult(true, target, distance, inkCost, null);
        }

        public static CheckResult fail(@Nullable Component message) {
            return new CheckResult(false, null, 0.0, 0L, message);
        }
    }

    public static boolean isPortalUnlocked(Player player) {
        return AdvancementHelper.hasAdvancement(player, PORTAL_UNLOCK_ADVANCEMENT);
    }

    public static boolean isPortalUnlockedClient() {
        return AdvancementHelper.hasAdvancementClient(PORTAL_UNLOCK_ADVANCEMENT);
    }

    /**
     * Checks whether the offhand contains a valid portal map (Explorer Map or marked Artisan's Atlas).
     */
    public static boolean hasPortalMapInOffhand(Player player) {
        return MapTargetResolver.resolve(player.getOffhandItem(), player.level()).isPresent();
    }

    /**
     * Full validation before starting or completing the Paintbrush portal channel.
     */
    public static CheckResult validate(Player player) {
        if (!isPortalUnlocked(player)) {
            return CheckResult.fail(null);
        }
        ItemStack offhand = player.getOffhandItem();
        Optional<MapTargetResolver.PortalTarget> targetOpt = MapTargetResolver.resolve(offhand, player.level());
        if (targetOpt.isEmpty()) {
            return CheckResult.fail(null);
        }

        MapTargetResolver.PortalTarget target = targetOpt.get();
        if (!target.dimension().equals(player.level().dimension())) {
            return CheckResult.fail(Component.translatable(
                    "message.spectrum_cartography.portal.wrong_dimension",
                    target.dimension().location().toString()
            ).withStyle(ChatFormatting.RED));
        }

        double distance = MapTargetResolver.horizontalDistance(
                player.getX(), player.getZ(),
                target.x() + 0.5, target.z() + 0.5
        );
        long inkCost = MapTargetResolver.calculatePurpleInkCost(distance);

        if (!player.isCreative()) {
            if (!InkPowered.canUse(player)) {
                return CheckResult.fail(Component.translatable(
                        "message.spectrum_cartography.portal.ink_locked"
                ).withStyle(ChatFormatting.RED));
            }
            if (!InkPowered.hasAvailableInk(player, InkColors.PURPLE, inkCost)) {
                long available = InkPowered.getAvailableInk(player, InkColors.PURPLE);
                return CheckResult.fail(Component.translatable(
                        "message.spectrum_cartography.portal.insufficient_ink",
                        inkCost, available, Math.round(distance)
                ).withStyle(ChatFormatting.RED));
            }
        }

        return CheckResult.ok(target, distance, inkCost);
    }

    /**
     * Drains Purple Ink and spawns the 2-minute Outgoing Portal in front of the player.
     * Does NOT load destination chunks yet; the 10-minute Return Portal spawns at the destination
     * once a player actually teleports through.
     */
    public static boolean spawnPortalPair(ServerPlayer player) {
        CheckResult check = validate(player);
        if (!check.valid() || check.target() == null) {
            if (check.errorMessage() != null) {
                player.displayClientMessage(check.errorMessage(), true);
            }
            player.level().playSound(null, player.blockPosition(), SpectrumSoundEvents.USE_FAIL, SoundSource.PLAYERS, 1.0F, 1.0F);
            return false;
        }

        MapTargetResolver.PortalTarget target = check.target();
        long inkCost = check.inkCost();

        // Always verify full availability BEFORE draining so partial ink is never wasted
        if (!player.isCreative()) {
            if (!InkPowered.hasAvailableInk(player, InkColors.PURPLE, inkCost)
                    || !InkPowered.tryDrainEnergy(player, InkColors.PURPLE, inkCost)) {
                long available = InkPowered.getAvailableInk(player, InkColors.PURPLE);
                player.displayClientMessage(Component.translatable(
                        "message.spectrum_cartography.portal.insufficient_ink",
                        inkCost, available, Math.round(check.distance())
                ).withStyle(ChatFormatting.RED), true);
                player.level().playSound(null, player.blockPosition(), SpectrumSoundEvents.USE_FAIL, SoundSource.PLAYERS, 1.0F, 1.0F);
                return false;
            }
        }

        ServerLevel originLevel = player.serverLevel();
        ServerLevel destLevel = originLevel.getServer().getLevel(target.dimension());
        if (destLevel == null) {
            return false;
        }

        Vec3 outgoingPos = SafeLandingFinder.findPortalSpawnInFrontOf(originLevel, player);

        // Face the outgoing portal toward the caster; arriving travelers face the caster's original direction
        float outgoingYaw = Mth.wrapDegrees(player.getYRot() + 180.0F);
        float arrivalYaw = Mth.wrapDegrees(player.getYRot());

        Vec3 originOffset = outgoingPos.add(
                -Mth.sin(outgoingYaw * Mth.DEG_TO_RAD) * 1.35,
                0.0,
                Mth.cos(outgoingYaw * Mth.DEG_TO_RAD) * 1.35
        );
        Vec3 originArrivalPos = SafeLandingFinder.isSafeStandingSpot(originLevel, BlockPos.containing(originOffset))
                ? originOffset
                : outgoingPos;

        UUID pairId = UUID.randomUUID();

        // Keep destination chunks preloaded in the background while the 2-minute outgoing portal is open
        preloadDestinationChunks(destLevel, target.x(), target.z(), true);

        // Spawn ONLY the 2-minute Outgoing Portal; the 10-minute Return Portal spawns lazily upon player teleport
        InkPortalEntity outgoingPortal = new InkPortalEntity(ModEntities.INK_PORTAL.get(), originLevel);
        outgoingPortal.moveTo(outgoingPos.x, outgoingPos.y, outgoingPos.z, outgoingYaw, 0.0F);
        outgoingPortal.configureOutgoingDeferred(
                destLevel.dimension(),
                target.x(),
                target.knownY(),
                target.z(),
                arrivalYaw,
                originLevel.dimension(),
                originArrivalPos,
                outgoingYaw,
                SpectrumCartographyConfig.getPortalOutgoingDurationTicks(),
                target.label(),
                pairId
        );
        originLevel.addFreshEntity(outgoingPortal);
        outgoingPortal.spawnTeleportBurst(originLevel, outgoingPos.add(0, 1.2, 0));

        originLevel.playSound(null, outgoingPos.x, outgoingPos.y + 1.0, outgoingPos.z,
                SoundEvents.PORTAL_TRIGGER, SoundSource.PLAYERS, 0.85F, 1.2F);
        originLevel.playSound(null, outgoingPos.x, outgoingPos.y + 1.0, outgoingPos.z,
                SpectrumSoundEvents.PAINTBRUSH_TRIGGER, SoundSource.PLAYERS, 1.0F, 1.0F);

        player.displayClientMessage(Component.translatable(
                "message.spectrum_cartography.portal.opened",
                target.label(),
                target.x(),
                target.z(),
                inkCost
        ).withStyle(ChatFormatting.LIGHT_PURPLE), false);

        return true;
    }
}
