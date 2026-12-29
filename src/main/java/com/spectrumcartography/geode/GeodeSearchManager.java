package com.spectrumcartography.geode;

import com.spectrumcartography.SpectrumCartography;
import com.spectrumcartography.SpectrumCartographyConfig;
import com.spectrumcartography.mixin.CountOnEveryLayerPlacementAccessor;
import com.spectrumcartography.mixin.CountPlacementAccessor;
import com.spectrumcartography.mixin.HeightRangePlacementAccessor;
import com.spectrumcartography.mixin.RarityFilterAccessor;
import com.spectrumcartography.network.GeodeSearchStatusPayload;
import com.spectrumcartography.registry.ModDataComponents;
import com.spectrumcartography.registry.ModItems;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.SectionPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.WorldGenerationContext;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.XoroshiroRandomSource;
import net.minecraft.world.level.levelgen.feature.configurations.GeodeConfiguration;
import net.minecraft.world.level.levelgen.placement.BiomeFilter;
import net.minecraft.world.level.levelgen.placement.CountOnEveryLayerPlacement;
import net.minecraft.world.level.levelgen.placement.CountPlacement;
import net.minecraft.world.level.levelgen.placement.HeightRangePlacement;
import net.minecraft.world.level.levelgen.placement.InSquarePlacement;
import net.minecraft.world.level.levelgen.placement.PlacementModifier;
import net.minecraft.world.level.levelgen.placement.RarityFilter;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.IntPredicate;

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
            long worldSeed,
            ResourceLocation dimension,
            ResourceLocation geodeId,
            int regionX,
            int regionZ,
            int maxRadiusChunks,
            int maxSamples
    ) {
    }

    private record CachedResult(boolean found, @Nullable BlockPos pos, int samplesChecked) {
        static CachedResult notFound(int samples) {
            return new CachedResult(false, null, samples);
        }
    }

    private static final Map<CacheKey, CachedResult> RESULT_CACHE = Collections.synchronizedMap(
            new LinkedHashMap<>(256, 0.75F, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<CacheKey, CachedResult> eldest) {
                    return size() > MAX_CACHE_ENTRIES;
                }
            }
    );
    private static final Map<UUID, AtomicBoolean> PLAYER_ACTIVE_CANCEL = new ConcurrentHashMap<>();

    private static final AtomicInteger THREAD_COUNTER = new AtomicInteger(1);
    private static final AtomicLong SERVER_EPOCH = new AtomicLong(0L);

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "spectrum-cartography-geode-scanner-" + THREAD_COUNTER.getAndIncrement());
        thread.setDaemon(true);
        thread.setPriority(Math.max(Thread.MIN_PRIORITY, Thread.NORM_PRIORITY - 1));
        return thread;
    });

    private GeodeSearchManager() {
    }

    public static void clearCache() {
        RESULT_CACHE.clear();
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
        synchronized (RESULT_CACHE) {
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

        int maxRadiusChunks = SpectrumCartographyConfig.getGeodeMaxSearchRadiusChunks();
        int maxSamples = SpectrumCartographyConfig.getGeodeMaxSamples();
        long worldSeed = level.getSeed();

        // 1. Check region-quantized result cache (Explorer's Compass Enhance instant hit), skipping visited positions
        CacheKey cacheKey = new CacheKey(
                worldSeed,
                dimId,
                geodeId,
                quantizeRegion(centerChunkX, CACHE_REGION_CHUNKS),
                quantizeRegion(centerChunkZ, CACHE_REGION_CHUNKS),
                maxRadiusChunks,
                maxSamples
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
                applyNotFoundResult(player, hand, geodeId, cached.samplesChecked(), maxRadiusChunks);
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
        BiomeManager voronoiBiomes = level.getBiomeManager().withDifferentSource(
                (qx, qy, qz) -> biomeSource.getNoiseBiome(qx, qy, qz, sampler)
        );
        WorldGenerationContext genContext = new WorldGenerationContext(generator, level);

        EXECUTOR.execute(() -> {
            try {
                runSpiralScan(
                        level, player, hand, target, cacheKey, visitedSnapshot,
                        maxRadiusChunks, maxSamples,
                        worldSeed, generator, voronoiBiomes, randomState, genContext,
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
            int maxRadiusChunks,
            int maxSamples,
            long worldSeed,
            ChunkGenerator generator,
            BiomeManager voronoiBiomes,
            RandomState randomState,
            WorldGenerationContext genContext,
            int centerChunkX,
            int centerChunkZ,
            ResourceLocation dimId,
            long epoch,
            AtomicBoolean cancelToken
    ) {
        WorldgenRandom random = new WorldgenRandom(new XoroshiroRandomSource(0L));
        List<PlacementModifier> modifiers = target.placedFeature().placement();
        int outerLayerRadius = Math.max(1, (int) target.geodeConfig().geodeLayerSettings.outerLayer);

        int samples = 0;
        long lastProgressMs = System.currentTimeMillis();

        for (int ring = 0; ring <= maxRadiusChunks; ring++) {
            for (int dx = -ring; dx <= ring; dx++) {
                for (int dz = -ring; dz <= ring; dz++) {
                    if (ring > 0 && Math.abs(dx) != ring && Math.abs(dz) != ring) {
                        continue;
                    }
                    if (isCancelled(cancelToken, epoch, level)) {
                        return;
                    }
                    if (samples >= maxSamples) {
                        if (!isCancelled(cancelToken, epoch, level)) {
                            putCache(cacheKey, CachedResult.notFound(samples));
                        }
                        final int finalSamples = samples;
                        level.getServer().execute(() -> {
                            if (!isCancelled(cancelToken, epoch, level) && !player.hasDisconnected() && !player.isRemoved()) {
                                applyNotFoundResult(player, hand, target.id(), finalSamples, maxRadiusChunks);
                            }
                        });
                        return;
                    }

                    int cx = centerChunkX + dx;
                    int cz = centerChunkZ + dz;
                    samples++;

                    BlockPos found = evaluateChunk(
                            random, worldSeed, cx, cz,
                            target, modifiers, outerLayerRadius,
                            level, generator, voronoiBiomes, randomState, genContext
                    );
                    if (found != null) {
                        BlockPos immutable = found.immutable();
                        if (!visitedPositions.isEmpty() && isExcludedPosition(visitedPositions, immutable, VISIT_EXCLUDE_RADIUS)) {
                            continue;
                        }
                        // If the chunk is already loaded in memory, verify the target geode's actual blocks
                        // exist there (catches mined-out geodes, structure/cave overwrites, and exclusions_lib rejections)
                        if (!verifyIfChunkLoaded(level, immutable, target, cancelToken, epoch)) {
                            continue;
                        }
                        if (isCancelled(cancelToken, epoch, level)) {
                            return;
                        }
                        putCache(cacheKey, new CachedResult(true, immutable, samples));
                        final int finalSamples = samples;
                        level.getServer().execute(() -> {
                            if (!isCancelled(cancelToken, epoch, level) && !player.hasDisconnected() && !player.isRemoved()) {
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
                            if (!isCancelled(cancelToken, epoch, level) && !player.hasDisconnected() && !player.isRemoved()) {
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

        if (isCancelled(cancelToken, epoch, level)) {
            return;
        }
        putCache(cacheKey, CachedResult.notFound(samples));
        final int finalSamples = samples;
        level.getServer().execute(() -> {
            if (!isCancelled(cancelToken, epoch, level) && !player.hasDisconnected() && !player.isRemoved()) {
                applyNotFoundResult(player, hand, target.id(), finalSamples, maxRadiusChunks);
            }
        });
    }

    /**
     * Simulates vanilla's PlacedFeature modifier pipeline + SolidBlockCheckGeodeFeature (Spectrum)
     * + GeodeFeature distribution-point invalid-block threshold checks purely from world seed and
     * 3D noise columns (zero chunk loading), returning the actual geode chamber center.
     */
    @Nullable
    private static BlockPos evaluateChunk(
            WorldgenRandom random,
            long worldSeed,
            int chunkX,
            int chunkZ,
            GeodeFeatureRegistry.ResolvedGeodeTarget target,
            List<PlacementModifier> modifiers,
            int outerLayerRadius,
            ServerLevel level,
            ChunkGenerator generator,
            BiomeManager voronoiBiomes,
            RandomState randomState,
            WorldGenerationContext genContext
    ) {
        int minBlockX = chunkX << 4;
        int minBlockZ = chunkZ << 4;

        // Exact vanilla decoration + feature seed calculation
        long decSeed = random.setDecorationSeed(worldSeed, minBlockX, minBlockZ);
        random.setFeatureSeed(decSeed, target.featureIndex(), target.stepIndex());

        // Lazily populated per-candidate (x, z) -> NoiseColumn cache (only allocated if placement passes filters)
        Map<Long, NoiseColumn> columnCache = null;

        List<BlockPos> candidates = new ArrayList<>(1);
        candidates.add(new BlockPos(minBlockX, level.getMinBuildHeight(), minBlockZ));

        for (PlacementModifier modifier : modifiers) {
            if (candidates.isEmpty()) {
                return null;
            }
            if (modifier instanceof RarityFilter rarityFilter) {
                int chance = ((RarityFilterAccessor) rarityFilter).spectrumCartography$getChance();
                List<BlockPos> next = new ArrayList<>(candidates.size());
                for (BlockPos pos : candidates) {
                    // Vanilla RarityFilter.shouldPlace always consumes nextFloat(), even when chance == 1
                    float roll = random.nextFloat();
                    if (chance <= 1 || roll < 1.0F / (float) chance) {
                        next.add(pos);
                    }
                }
                candidates = next;
            } else if (modifier instanceof CountPlacement countPlacement) {
                List<BlockPos> next = new ArrayList<>();
                for (BlockPos pos : candidates) {
                    int count = ((CountPlacementAccessor) countPlacement).spectrumCartography$getCount().sample(random);
                    for (int i = 0; i < count; i++) {
                        next.add(pos);
                    }
                }
                candidates = next;
            } else if (modifier instanceof InSquarePlacement) {
                List<BlockPos> next = new ArrayList<>(candidates.size());
                for (BlockPos pos : candidates) {
                    int px = pos.getX() + random.nextInt(16);
                    int pz = pos.getZ() + random.nextInt(16);
                    next.add(new BlockPos(px, pos.getY(), pz));
                }
                candidates = next;
            } else if (modifier instanceof HeightRangePlacement heightRange) {
                List<BlockPos> next = new ArrayList<>(candidates.size());
                for (BlockPos pos : candidates) {
                    int py = ((HeightRangePlacementAccessor) heightRange).spectrumCartography$getHeight().sample(random, genContext);
                    next.add(new BlockPos(pos.getX(), py, pos.getZ()));
                }
                candidates = next;
            } else if (modifier instanceof CountOnEveryLayerPlacement col) {
                if (columnCache == null) {
                    columnCache = new HashMap<>(8);
                }
                List<BlockPos> next = new ArrayList<>();
                for (BlockPos origin : candidates) {
                    int layer = 0;
                    boolean foundAny;
                    do {
                        foundAny = false;
                        int count = ((CountOnEveryLayerPlacementAccessor) col).spectrumCartography$getCount().sample(random);
                        for (int j = 0; j < count; j++) {
                            int px = origin.getX() + random.nextInt(16);
                            int pz = origin.getZ() + random.nextInt(16);
                            NoiseColumn column = getCachedColumn(columnCache, generator, level, randomState, px, pz);
                            int y = findOnGroundYInNoiseColumn(column, level.getMinBuildHeight(), level.getMaxBuildHeight() - 1, layer);
                            if (y != Integer.MAX_VALUE) {
                                next.add(new BlockPos(px, y, pz));
                                foundAny = true;
                            }
                        }
                        layer++;
                    } while (foundAny && layer < 16);
                }
                candidates = next;
            } else if (modifier instanceof BiomeFilter) {
                List<BlockPos> next = new ArrayList<>(candidates.size());
                for (BlockPos pos : candidates) {
                    Holder<Biome> biome = voronoiBiomes.getBiome(pos);
                    if (target.validBiomes().contains(biome)) {
                        next.add(pos);
                    }
                }
                candidates = next;
            }
            // Custom predicates like exclusions_lib:overlaps_structure cannot be evaluated without chunks
        }

        if (candidates.isEmpty()) {
            return null;
        }

        if (columnCache == null) {
            columnCache = new HashMap<>(12);
        }

        for (BlockPos origin : candidates) {
            BlockPos verifiedCenter = simulateGeodeFeaturePlacement(
                    origin, random, target, outerLayerRadius, level, generator, randomState, columnCache
            );
            if (verifiedCenter != null) {
                return verifiedCenter;
            }
        }
        return null;
    }

    /**
     * Simulates Spectrum's SolidBlockCheckGeodeFeature (when applicable) and vanilla GeodeFeature.place
     * distribution-point validation using 3D NoiseColumns, returning the actual geode center
     * (average of distribution points, typically origin + ~5 on each axis) if placement succeeds.
     */
    @Nullable
    private static BlockPos simulateGeodeFeaturePlacement(
            BlockPos origin,
            WorldgenRandom random,
            GeodeFeatureRegistry.ResolvedGeodeTarget target,
            int outerLayerRadius,
            ServerLevel level,
            ChunkGenerator generator,
            RandomState randomState,
            Map<Long, NoiseColumn> columnCache
    ) {
        int minY = level.getMinBuildHeight();
        int maxY = level.getMaxBuildHeight() - 1;
        GeodeConfiguration config = target.geodeConfig();

        // 1. Spectrum SolidBlockCheckGeodeFeature check (7 points around origin, aborts if > 3 are air/non-solid)
        if (target.requiresSolidCheck()) {
            int nonSolid = 0;
            for (Direction dir : Direction.values()) {
                BlockPos p = origin.relative(dir, outerLayerRadius);
                if (!isSolidInNoiseColumn(columnCache, generator, level, randomState, p, minY, maxY)) {
                    if (++nonSolid > 3) {
                        return null;
                    }
                }
            }
            BlockPos upperPos = origin.above(outerLayerRadius + 4);
            if (!isSolidInNoiseColumn(columnCache, generator, level, randomState, upperPos, minY, maxY)) {
                if (++nonSolid > 3) {
                    return null;
                }
            }
        }

        // 2. Vanilla GeodeFeature.place exact RNG sequence & invalidBlocksThreshold check
        int distributionPointCount = config.distributionPoints.sample(random);
        random.nextDouble(); // crack base size jitter
        random.nextFloat();  // generateCrackChance roll

        int invalidBlocks = 0;
        int sumX = 0;
        int sumY = 0;
        int sumZ = 0;
        int maxInvalid = config.invalidBlocksThreshold;

        for (int i = 0; i < distributionPointCount; i++) {
            int ox = config.outerWallDistance.sample(random);
            int oy = config.outerWallDistance.sample(random);
            int oz = config.outerWallDistance.sample(random);
            BlockPos pt = origin.offset(ox, oy, oz);
            if (isGeodeInvalidInNoiseColumn(columnCache, generator, level, randomState, pt, minY, maxY, config)) {
                if (++invalidBlocks > maxInvalid) {
                    return null;
                }
            }
            config.pointOffset.sample(random); // Keep RNG synchronized for subsequent points
            sumX += pt.getX();
            sumY += pt.getY();
            sumZ += pt.getZ();
        }

        if (distributionPointCount <= 0) {
            return origin;
        }
        return new BlockPos(
                Math.round((float) sumX / distributionPointCount),
                Math.round((float) sumY / distributionPointCount),
                Math.round((float) sumZ / distributionPointCount)
        );
    }

    private static NoiseColumn getCachedColumn(
            Map<Long, NoiseColumn> cache,
            ChunkGenerator generator,
            ServerLevel level,
            RandomState randomState,
            int x,
            int z
    ) {
        long key = (((long) x) << 32) ^ (z & 0xFFFFFFFFL);
        return cache.computeIfAbsent(key, ignored -> generator.getBaseColumn(x, z, level, randomState));
    }

    private static boolean isSolidInNoiseColumn(
            Map<Long, NoiseColumn> cache,
            ChunkGenerator generator,
            ServerLevel level,
            RandomState randomState,
            BlockPos pos,
            int minY,
            int maxY
    ) {
        int y = pos.getY();
        if (y < minY || y > maxY) {
            return false;
        }
        BlockState state = getCachedColumn(cache, generator, level, randomState, pos.getX(), pos.getZ()).getBlock(y);
        return !state.isAir() && state.getFluidState().isEmpty() && state.blocksMotion();
    }

    private static boolean isGeodeInvalidInNoiseColumn(
            Map<Long, NoiseColumn> cache,
            ChunkGenerator generator,
            ServerLevel level,
            RandomState randomState,
            BlockPos pos,
            int minY,
            int maxY,
            GeodeConfiguration config
    ) {
        int y = pos.getY();
        // Out of world bounds or inside bottom bedrock floor (bedrock is in #minecraft:geode_invalid_blocks)
        if (y <= minY + 4 || y > maxY) {
            return true;
        }
        BlockState state = getCachedColumn(cache, generator, level, randomState, pos.getX(), pos.getZ()).getBlock(y);
        return state.isAir()
                || !state.getFluidState().isEmpty()
                || state.is(BlockTags.GEODE_INVALID_BLOCKS)
                || state.is(config.geodeBlockSettings.invalidBlocks);
    }

    /**
     * Pure helper mirroring CountOnEveryLayerPlacement.findOnGroundYPosition on a NoiseColumn.
     */
    public static int findOnGroundYInNoiseColumn(NoiseColumn column, int minY, int maxY, int targetLayer) {
        return findOnGroundY(
                minY,
                maxY,
                targetLayer,
                y -> isCountLayerEmpty(column.getBlock(y)),
                y -> column.getBlock(y).is(Blocks.BEDROCK)
        );
    }

    public static int findOnGroundY(int minY, int maxY, int targetLayer, IntPredicate isEmpty, IntPredicate isBedrock) {
        if (maxY <= minY) {
            return Integer.MAX_VALUE;
        }
        int layerFound = 0;
        boolean aboveEmpty = isEmpty.test(maxY);
        for (int y = maxY; y >= minY + 1; y--) {
            boolean belowEmpty = isEmpty.test(y - 1);
            if (!belowEmpty && aboveEmpty && !isBedrock.test(y - 1)) {
                if (layerFound == targetLayer) {
                    return y;
                }
                layerFound++;
            }
            aboveEmpty = belowEmpty;
        }
        return Integer.MAX_VALUE;
    }

    private static boolean isCountLayerEmpty(BlockState state) {
        return state.isAir() || state.is(Blocks.WATER) || state.is(Blocks.LAVA);
    }

    /**
     * If the candidate chunk is already loaded in memory, inspects it non-blockingly on the server
     * main thread to verify the expected geode's inner-layer crystal block actually exists there.
     * Returns true immediately (without loading anything) if the chunk is unloaded.
     */
    private static boolean verifyIfChunkLoaded(
            ServerLevel level,
            BlockPos centerPos,
            GeodeFeatureRegistry.ResolvedGeodeTarget target,
            AtomicBoolean cancelToken,
            long epoch
    ) {
        int cx = SectionPos.blockToSectionCoord(centerPos.getX());
        int cz = SectionPos.blockToSectionCoord(centerPos.getZ());
        if (!level.getChunkSource().hasChunk(cx, cz)) {
            return true;
        }

        CompletableFuture<Boolean> future = new CompletableFuture<>();
        level.getServer().execute(() -> {
            if (isCancelled(cancelToken, epoch, level)) {
                future.complete(false);
                return;
            }
            try {
                LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) {
                    future.complete(true);
                    return;
                }
                Block expectedInner = target.geodeConfig().geodeBlockSettings.innerLayerProvider
                        .getState(level.getRandom(), centerPos).getBlock();
                Block expectedAlt = target.geodeConfig().geodeBlockSettings.alternateInnerLayerProvider
                        .getState(level.getRandom(), centerPos).getBlock();
                boolean checkAlt = expectedAlt != expectedInner
                        && expectedAlt != Blocks.ICE
                        && expectedAlt != Blocks.PACKED_ICE
                        && expectedAlt != Blocks.STONE
                        && expectedAlt != Blocks.DEEPSLATE;

                int minY = Math.max(level.getMinBuildHeight(), centerPos.getY() - 7);
                int maxY = Math.min(level.getMaxBuildHeight() - 1, centerPos.getY() + 7);
                BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
                for (int y = minY; y <= maxY; y++) {
                    for (int dx = -7; dx <= 7; dx++) {
                        int bx = centerPos.getX() + dx;
                        for (int dz = -7; dz <= 7; dz++) {
                            int bz = centerPos.getZ() + dz;
                            LevelChunk localChunk = (SectionPos.blockToSectionCoord(bx) == cx && SectionPos.blockToSectionCoord(bz) == cz)
                                    ? chunk
                                    : level.getChunkSource().getChunkNow(SectionPos.blockToSectionCoord(bx), SectionPos.blockToSectionCoord(bz));
                            if (localChunk == null) {
                                continue;
                            }
                            cursor.set(bx, y, bz);
                            Block foundBlock = localChunk.getBlockState(cursor).getBlock();
                            if (foundBlock == expectedInner || (checkAlt && foundBlock == expectedAlt)) {
                                future.complete(true);
                                return;
                            }
                        }
                    }
                }
                future.complete(false);
            } catch (Throwable t) {
                future.complete(true);
            }
        });

        try {
            return future.get(250, TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            return !isCancelled(cancelToken, epoch, level);
        }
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

    private static void applyNotFoundResult(ServerPlayer player, InteractionHand hand, ResourceLocation geodeId, int samples, int maxRadiusChunks) {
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
                name, maxRadiusChunks * 16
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
        RESULT_CACHE.put(key, value);
    }
}
