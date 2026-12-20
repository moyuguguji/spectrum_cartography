package com.spectrumcartography.geode;

import com.spectrumcartography.SpectrumCartography;
import com.spectrumcartography.mixin.CountOnEveryLayerPlacementAccessor;
import com.spectrumcartography.mixin.CountPlacementAccessor;
import com.spectrumcartography.mixin.HeightRangePlacementAccessor;
import com.spectrumcartography.mixin.RarityFilterAccessor;
import com.spectrumcartography.network.GeodeSearchStatusPayload;
import com.spectrumcartography.registry.ModDataComponents;
import com.spectrumcartography.registry.ModItems;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.WorldGenerationContext;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.XoroshiroRandomSource;
import net.minecraft.world.level.levelgen.placement.BiomeFilter;
import net.minecraft.world.level.levelgen.placement.CountOnEveryLayerPlacement;
import net.minecraft.world.level.levelgen.placement.CountPlacement;
import net.minecraft.world.level.levelgen.placement.HeightRangePlacement;
import net.minecraft.world.level.levelgen.placement.InSquarePlacement;
import net.minecraft.world.level.levelgen.placement.PlacementModifier;
import net.minecraft.world.level.levelgen.placement.RarityFilter;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Explorer's Compass Enhance-style asynchronous, zero-chunk-loading geode searcher with
 * multi-tier region caching, cancellation tokens, and live progress feedback.
 *
 * Uses Minecraft's exact ChunkGenerator.applyBiomeDecoration seed math:
 *   decSeed = random.setDecorationSeed(worldSeed, chunkMinX, chunkMinZ)
 *   random.setFeatureSeed(decSeed, featureIndex, stepIndex)
 * Never loads or generates any chunks and never blocks the server main thread.
 */
public final class GeodeSearchManager {
    public static final int DEFAULT_MAX_RADIUS_CHUNKS = 128; // 2048 blocks radius
    public static final int DEFAULT_MAX_SAMPLES = 4096;
    public static final int CACHE_REGION_CHUNKS = 8;
    public static final int VISIT_TRIGGER_RADIUS = 20;
    public static final int VISIT_EXCLUDE_RADIUS = 16;
    private static final int MAX_CACHE_ENTRIES = 2048;
    private static final long PROGRESS_INTERVAL_MS = 200L;

    private record CacheKey(
            ResourceLocation dimension,
            ResourceLocation geodeId,
            int regionX,
            int regionZ,
            int maxRadiusChunks
    ) {
    }

    private record CachedResult(boolean found, @Nullable BlockPos pos, int samplesChecked) {
        static CachedResult notFound(int samples) {
            return new CachedResult(false, null, samples);
        }
    }

    private static final Map<CacheKey, CachedResult> RESULT_CACHE = new ConcurrentHashMap<>();
    private static final Map<UUID, AtomicBoolean> PLAYER_ACTIVE_CANCEL = new ConcurrentHashMap<>();

    private static final AtomicInteger THREAD_COUNTER = new AtomicInteger(1);
    private static final AtomicLong SERVER_EPOCH = new AtomicLong(0L);

    private static final ExecutorService EXECUTOR = Executors.newFixedThreadPool(2, runnable -> {
        Thread thread = new Thread(runnable, "spectrum-cartography-geode-scanner-" + THREAD_COUNTER.getAndIncrement());
        thread.setDaemon(true);
        thread.setPriority(Math.max(Thread.MIN_PRIORITY, Thread.NORM_PRIORITY - 1));
        return thread;
    });

    private GeodeSearchManager() {
    }

    public static void onServerStopping() {
        SERVER_EPOCH.incrementAndGet();
        for (AtomicBoolean token : PLAYER_ACTIVE_CANCEL.values()) {
            token.set(true);
        }
        PLAYER_ACTIVE_CANCEL.clear();
        RESULT_CACHE.clear();
    }

    public static int quantizeRegion(int chunkCoord, int regionSize) {
        int safe = Math.max(1, regionSize);
        return Math.floorDiv(chunkCoord, safe);
    }

    /**
     * Checks 3D distance without integer overflow to determine whether a player has entered
     * within {@code radiusBlocks} of a located target.
     */
    public static boolean isWithinVisitRadius(BlockPos playerPos, BlockPos targetPos, int radiusBlocks) {
        long dx = (long) playerPos.getX() - targetPos.getX();
        long dy = (long) playerPos.getY() - targetPos.getY();
        long dz = (long) playerPos.getZ() - targetPos.getZ();
        long radiusSq = (long) radiusBlocks * (long) radiusBlocks;
        return dx * dx + dy * dy + dz * dz <= radiusSq;
    }

    /**
     * Returns true if {@code candidate} matches a visited position or lies within {@code excludeRadiusBlocks} (3D).
     */
    public static boolean isExcludedPosition(Iterable<BlockPos> visitedPositions, BlockPos candidate, int excludeRadiusBlocks) {
        long radiusSq = excludeRadiusBlocks > 0 ? (long) excludeRadiusBlocks * (long) excludeRadiusBlocks : 0L;
        for (BlockPos visited : visitedPositions) {
            if (visited.equals(candidate)) {
                return true;
            }
            if (radiusSq > 0L) {
                long dx = (long) visited.getX() - candidate.getX();
                long dy = (long) visited.getY() - candidate.getY();
                long dz = (long) visited.getZ() - candidate.getZ();
                if (dx * dx + dy * dy + dz * dz <= radiusSq) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Removes any region-cache entries in the same dimension/geode whose cached position matches
     * or lies near the newly visited geode position.
     */
    public static void invalidateCachedPosition(ResourceLocation dimId, ResourceLocation geodeId, BlockPos visitedPos) {
        List<BlockPos> single = List.of(visitedPos);
        RESULT_CACHE.entrySet().removeIf(entry -> {
            CacheKey key = entry.getKey();
            CachedResult value = entry.getValue();
            return key.dimension().equals(dimId)
                    && key.geodeId().equals(geodeId)
                    && value.found()
                    && value.pos() != null
                    && isExcludedPosition(single, value.pos(), VISIT_EXCLUDE_RADIUS);
        });
    }

    /**
     * Silently records the compass's located geode in the persistent visited cache once the player
     * is within {@link #VISIT_TRIGGER_RADIUS} blocks (3D), invalidating matching region cache entries.
     * Called on-demand during search, compass open, and teleport (zero tick overhead).
     */
    public static boolean recordIfPlayerReachedTarget(ServerLevel level, ServerPlayer player, ItemStack stack) {
        GeodeCompassData data = GeodeCompassItem.getData(stack);
        if (data.state() != GeodeCompassData.SearchState.FOUND
                || data.targetGeodeId().isEmpty()
                || data.foundPos().isEmpty()
                || data.foundDimension().isEmpty()) {
            return false;
        }

        ResourceLocation dimId = level.dimension().location();
        if (!data.foundDimension().get().equals(dimId)) {
            return false;
        }

        BlockPos foundPos = data.foundPos().get();
        if (!isWithinVisitRadius(player.blockPosition(), foundPos, VISIT_TRIGGER_RADIUS)) {
            return false;
        }

        ResourceLocation geodeId = data.targetGeodeId().get();
        boolean newlyAdded = GeodeVisitedSavedData.get(level).markVisited(geodeId, foundPos);
        if (newlyAdded) {
            invalidateCachedPosition(dimId, geodeId, foundPos);
        }
        return newlyAdded;
    }

    public static void cancelPlayerSearch(ServerPlayer player) {
        AtomicBoolean prev = PLAYER_ACTIVE_CANCEL.remove(player.getUUID());
        if (prev != null) {
            prev.set(true);
        }
    }

    public static void startSearch(ServerPlayer player, InteractionHand hand, ResourceLocation geodeId) {
        cancelPlayerSearch(player);

        ServerLevel level = player.serverLevel();
        ItemStack stack = player.getItemInHand(hand);
        if (!stack.is(ModItems.GEODE_COMPASS.get())) {
            return;
        }

        Map<ResourceLocation, GeodeFeatureRegistry.ResolvedGeodeTarget> geodes = GeodeFeatureRegistry.discoverGeodes(level);
        GeodeFeatureRegistry.ResolvedGeodeTarget target = geodes.get(geodeId);
        if (target == null) {
            player.displayClientMessage(Component.translatable(
                    "message.spectrum_cartography.geode.not_in_dimension",
                    geodeId.toString()
            ).withStyle(ChatFormatting.RED), true);
            return;
        }

        BlockPos origin = player.blockPosition();
        int centerChunkX = SectionPos.blockToSectionCoord(origin.getX());
        int centerChunkZ = SectionPos.blockToSectionCoord(origin.getZ());
        ResourceLocation dimId = level.dimension().location();

        // Ensure current target is marked visited before searching if the player is already within 20 blocks
        recordIfPlayerReachedTarget(level, player, stack);
        Set<BlockPos> visitedSnapshot = GeodeVisitedSavedData.get(level).getVisitedSnapshot(geodeId);

        // 1. Check region-quantized result cache (Explorer's Compass Enhance instant hit), skipping visited positions
        CacheKey cacheKey = new CacheKey(
                dimId,
                geodeId,
                quantizeRegion(centerChunkX, CACHE_REGION_CHUNKS),
                quantizeRegion(centerChunkZ, CACHE_REGION_CHUNKS),
                DEFAULT_MAX_RADIUS_CHUNKS
        );
        CachedResult cached = RESULT_CACHE.get(cacheKey);
        if (cached != null) {
            if (cached.found() && cached.pos() != null) {
                if (!isExcludedPosition(visitedSnapshot, cached.pos(), VISIT_EXCLUDE_RADIUS)) {
                    applyFoundResult(player, hand, geodeId, dimId, cached.pos(), cached.samplesChecked(), true);
                    return;
                }
                RESULT_CACHE.remove(cacheKey, cached);
            } else {
                applyNotFoundResult(player, hand, geodeId, cached.samplesChecked());
                return;
            }
        }

        // 2. Mark compass as SEARCHING and kick off background spiral scan
        stack.set(ModDataComponents.GEODE_COMPASS_DATA.get(), GeodeCompassData.EMPTY.withSearching(geodeId));
        PacketDistributor.sendToPlayer(player, new GeodeSearchStatusPayload(
                GeodeCompassData.SearchState.SEARCHING,
                geodeId,
                BlockPos.ZERO,
                false,
                0
        ));

        long epoch = SERVER_EPOCH.get();
        AtomicBoolean cancelToken = new AtomicBoolean(false);
        PLAYER_ACTIVE_CANCEL.put(player.getUUID(), cancelToken);

        ChunkGenerator generator = level.getChunkSource().getGenerator();
        BiomeSource biomeSource = generator.getBiomeSource();
        RandomState randomState = level.getChunkSource().randomState();
        Climate.Sampler sampler = randomState.sampler();
        long worldSeed = level.getSeed();
        WorldGenerationContext genContext = new WorldGenerationContext(generator, level);

        EXECUTOR.execute(() -> {
            try {
                runSpiralScan(
                        level, player, hand, target, cacheKey, visitedSnapshot,
                        worldSeed, generator, biomeSource, randomState, sampler, genContext,
                        centerChunkX, centerChunkZ, dimId, epoch, cancelToken
                );
            } catch (Throwable t) {
                SpectrumCartography.LOGGER.warn("Geode search aborted for {}", geodeId, t);
            } finally {
                PLAYER_ACTIVE_CANCEL.remove(player.getUUID(), cancelToken);
            }
        });
    }

    private static void runSpiralScan(
            ServerLevel level,
            ServerPlayer player,
            InteractionHand hand,
            GeodeFeatureRegistry.ResolvedGeodeTarget target,
            CacheKey cacheKey,
            Set<BlockPos> visitedPositions,
            long worldSeed,
            ChunkGenerator generator,
            BiomeSource biomeSource,
            RandomState randomState,
            Climate.Sampler sampler,
            WorldGenerationContext genContext,
            int centerChunkX,
            int centerChunkZ,
            ResourceLocation dimId,
            long epoch,
            AtomicBoolean cancelToken
    ) {
        WorldgenRandom random = new WorldgenRandom(new XoroshiroRandomSource(0L));
        List<PlacementModifier> modifiers = target.placedFeature().placement();
        boolean hasCountOnEveryLayer = modifiers.stream().anyMatch(m -> m instanceof CountOnEveryLayerPlacement);
        int outerLayerRadius = Math.max(1, (int) target.geodeConfig().geodeLayerSettings.outerLayer);

        int samples = 0;
        long lastProgressMs = System.currentTimeMillis();

        for (int ring = 0; ring <= DEFAULT_MAX_RADIUS_CHUNKS; ring++) {
            for (int dx = -ring; dx <= ring; dx++) {
                for (int dz = -ring; dz <= ring; dz++) {
                    if (ring > 0 && Math.abs(dx) != ring && Math.abs(dz) != ring) {
                        continue;
                    }
                    if (isCancelled(cancelToken, epoch, level)) {
                        return;
                    }
                    if (samples >= DEFAULT_MAX_SAMPLES) {
                        putCache(cacheKey, CachedResult.notFound(samples));
                        final int finalSamples = samples;
                        level.getServer().execute(() -> {
                            if (!isCancelled(cancelToken, epoch, level)) {
                                applyNotFoundResult(player, hand, target.id(), finalSamples);
                            }
                        });
                        return;
                    }

                    int cx = centerChunkX + dx;
                    int cz = centerChunkZ + dz;
                    samples++;

                    BlockPos found = evaluateChunk(
                            random, worldSeed, cx, cz,
                            target, modifiers, hasCountOnEveryLayer, outerLayerRadius,
                            level, generator, biomeSource, randomState, sampler, genContext
                    );
                    if (found != null) {
                        BlockPos immutable = found.immutable();
                        if (!visitedPositions.isEmpty() && isExcludedPosition(visitedPositions, immutable, VISIT_EXCLUDE_RADIUS)) {
                            continue;
                        }
                        putCache(cacheKey, new CachedResult(true, immutable, samples));
                        final int finalSamples = samples;
                        level.getServer().execute(() -> {
                            if (!isCancelled(cancelToken, epoch, level)) {
                                applyFoundResult(player, hand, target.id(), dimId, immutable, finalSamples, false);
                            }
                        });
                        return;
                    }

                    long now = System.currentTimeMillis();
                    if (now - lastProgressMs >= PROGRESS_INTERVAL_MS) {
                        lastProgressMs = now;
                        final int progressSamples = samples;
                        level.getServer().execute(() -> {
                            if (!isCancelled(cancelToken, epoch, level)) {
                                PacketDistributor.sendToPlayer(player, new GeodeSearchStatusPayload(
                                        GeodeCompassData.SearchState.SEARCHING,
                                        target.id(),
                                        BlockPos.ZERO,
                                        false,
                                        progressSamples
                                ));
                            }
                        });
                    }
                }
            }
        }

        putCache(cacheKey, CachedResult.notFound(samples));
        final int finalSamples = samples;
        level.getServer().execute(() -> {
            if (!isCancelled(cancelToken, epoch, level)) {
                applyNotFoundResult(player, hand, target.id(), finalSamples);
            }
        });
    }

    @Nullable
    private static BlockPos evaluateChunk(
            WorldgenRandom random,
            long worldSeed,
            int chunkX,
            int chunkZ,
            GeodeFeatureRegistry.ResolvedGeodeTarget target,
            List<PlacementModifier> modifiers,
            boolean hasCountOnEveryLayer,
            int outerLayerRadius,
            ServerLevel level,
            ChunkGenerator generator,
            BiomeSource biomeSource,
            RandomState randomState,
            Climate.Sampler sampler,
            WorldGenerationContext genContext
    ) {
        int minBlockX = chunkX << 4;
        int minBlockZ = chunkZ << 4;

        // Exact vanilla decoration + feature seed calculation
        long decSeed = random.setDecorationSeed(worldSeed, minBlockX, minBlockZ);
        random.setFeatureSeed(decSeed, target.featureIndex(), target.stepIndex());

        if (hasCountOnEveryLayer) {
            return evaluateCountOnEveryLayer(
                    random, minBlockX, minBlockZ, target, modifiers, outerLayerRadius,
                    level, generator, biomeSource, randomState, sampler
            );
        }

        int posX = minBlockX;
        int posY = level.getMinBuildHeight();
        int posZ = minBlockZ;
        int repeatCount = 1;

        for (PlacementModifier modifier : modifiers) {
            if (modifier instanceof RarityFilter rarityFilter) {
                int chance = ((RarityFilterAccessor) rarityFilter).spectrumCartography$getChance();
                if (chance > 1 && random.nextFloat() >= 1.0F / (float) chance) {
                    return null;
                }
            } else if (modifier instanceof CountPlacement countPlacement) {
                repeatCount = Math.max(1, ((CountPlacementAccessor) countPlacement).spectrumCartography$getCount().sample(random));
            } else if (modifier instanceof InSquarePlacement) {
                posX = minBlockX + random.nextInt(16);
                posZ = minBlockZ + random.nextInt(16);
            } else if (modifier instanceof HeightRangePlacement heightRange) {
                posY = ((HeightRangePlacementAccessor) heightRange).spectrumCartography$getHeight().sample(random, genContext);
            } else if (modifier instanceof BiomeFilter) {
                Holder<Biome> biome = biomeSource.getNoiseBiome(
                        QuartPos.fromBlock(posX),
                        QuartPos.fromBlock(posY),
                        QuartPos.fromBlock(posZ),
                        sampler
                );
                if (!target.validBiomes().contains(biome)) {
                    return null;
                }
            }
            // Custom predicates like exclusions_lib:overlaps_structure are skipped (zero chunk load)
        }

        if (repeatCount <= 0) {
            return null;
        }

        // For Spectrum's SolidBlockCheckGeodeFeature (e.g. mountain Topaz geodes),
        // filter out candidates floating in empty sky using zero-chunk noise height
        if (target.requiresSolidCheck() && !level.dimensionType().hasCeiling()) {
            int groundY = generator.getBaseHeight(posX, posZ, Heightmap.Types.OCEAN_FLOOR_WG, level, randomState);
            if (posY + outerLayerRadius > groundY) {
                return null;
            }
        }

        return new BlockPos(posX, posY, posZ);
    }

    @Nullable
    private static BlockPos evaluateCountOnEveryLayer(
            WorldgenRandom random,
            int minBlockX,
            int minBlockZ,
            GeodeFeatureRegistry.ResolvedGeodeTarget target,
            List<PlacementModifier> modifiers,
            int outerLayerRadius,
            ServerLevel level,
            ChunkGenerator generator,
            BiomeSource biomeSource,
            RandomState randomState,
            Climate.Sampler sampler
    ) {
        int chance = 1;
        int count = 1;
        for (PlacementModifier modifier : modifiers) {
            if (modifier instanceof RarityFilter rf) {
                chance = Math.max(1, ((RarityFilterAccessor) rf).spectrumCartography$getChance());
            } else if (modifier instanceof CountOnEveryLayerPlacement col) {
                count = Math.max(1, ((CountOnEveryLayerPlacementAccessor) col).spectrumCartography$getCount().sample(random));
            }
        }

        if (chance > 1 && random.nextFloat() >= 1.0F / (float) chance) {
            return null;
        }

        int posX = minBlockX + random.nextInt(16);
        int posZ = minBlockZ + random.nextInt(16);
        int minY = level.getMinBuildHeight() + 8;
        int maxY = level.getMaxBuildHeight() - 8;
        int posY = level.dimensionType().hasCeiling()
                ? minY + random.nextInt(Math.max(1, maxY - minY))
                : Math.max(minY, generator.getBaseHeight(posX, posZ, Heightmap.Types.OCEAN_FLOOR_WG, level, randomState) - outerLayerRadius - 4);

        Holder<Biome> biome = biomeSource.getNoiseBiome(
                QuartPos.fromBlock(posX),
                QuartPos.fromBlock(posY),
                QuartPos.fromBlock(posZ),
                sampler
        );
        if (!target.validBiomes().contains(biome)) {
            return null;
        }

        return count > 0 ? new BlockPos(posX, posY, posZ) : null;
    }

    private static void applyFoundResult(
            ServerPlayer player,
            InteractionHand hand,
            ResourceLocation geodeId,
            ResourceLocation dimId,
            BlockPos foundPos,
            int samples,
            boolean fromCache
    ) {
        ItemStack stack = findPlayerGeodeCompass(player, hand);
        if (!stack.isEmpty()) {
            stack.set(ModDataComponents.GEODE_COMPASS_DATA.get(),
                    GeodeCompassData.EMPTY.withFound(geodeId, foundPos, dimId, samples));
        }

        double dist = Math.sqrt(player.blockPosition().distSqr(foundPos));
        String key = fromCache ? "message.spectrum_cartography.geode.found_cached" : "message.spectrum_cartography.geode.found";
        Component name = Component.translatableWithFallback(
                GeodeFeatureRegistry.translationKeyFor(geodeId),
                GeodeFeatureRegistry.prettifyId(geodeId)
        );
        player.displayClientMessage(Component.translatable(
                key, name, foundPos.getX(), foundPos.getY(), foundPos.getZ(), Math.round(dist)
        ).withStyle(ChatFormatting.LIGHT_PURPLE), false);

        PacketDistributor.sendToPlayer(player, new GeodeSearchStatusPayload(
                GeodeCompassData.SearchState.FOUND,
                geodeId,
                foundPos,
                true,
                samples
        ));
    }

    private static void applyNotFoundResult(ServerPlayer player, InteractionHand hand, ResourceLocation geodeId, int samples) {
        ItemStack stack = findPlayerGeodeCompass(player, hand);
        if (!stack.isEmpty()) {
            stack.set(ModDataComponents.GEODE_COMPASS_DATA.get(),
                    GeodeCompassData.EMPTY.withNotFound(geodeId, samples));
        }
        Component name = Component.translatableWithFallback(
                GeodeFeatureRegistry.translationKeyFor(geodeId),
                GeodeFeatureRegistry.prettifyId(geodeId)
        );
        player.displayClientMessage(Component.translatable(
                "message.spectrum_cartography.geode.not_found",
                name, DEFAULT_MAX_RADIUS_CHUNKS * 16
        ).withStyle(ChatFormatting.RED), true);

        PacketDistributor.sendToPlayer(player, new GeodeSearchStatusPayload(
                GeodeCompassData.SearchState.NOT_FOUND,
                geodeId,
                BlockPos.ZERO,
                false,
                samples
        ));
    }

    private static ItemStack findPlayerGeodeCompass(ServerPlayer player, InteractionHand preferredHand) {
        ItemStack preferred = player.getItemInHand(preferredHand);
        if (preferred.is(ModItems.GEODE_COMPASS.get())) {
            return preferred;
        }
        for (InteractionHand h : InteractionHand.values()) {
            ItemStack s = player.getItemInHand(h);
            if (s.is(ModItems.GEODE_COMPASS.get())) {
                return s;
            }
        }
        return ItemStack.EMPTY;
    }

    private static boolean isCancelled(AtomicBoolean cancelToken, long epoch, ServerLevel level) {
        return cancelToken.get() || SERVER_EPOCH.get() != epoch || !level.getServer().isRunning();
    }

    private static void putCache(CacheKey key, CachedResult value) {
        if (RESULT_CACHE.size() >= MAX_CACHE_ENTRIES) {
            RESULT_CACHE.clear();
        }
        RESULT_CACHE.put(key, value);
    }
}
