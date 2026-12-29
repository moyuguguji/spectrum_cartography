package com.spectrumcartography.atlas;

import com.spectrumcartography.SpectrumCartography;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.placement.ConcentricRingsStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.StructurePlacement;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;

/**
 * Asynchronous, zero-chunk-loading multi-structure area scanner inspired by Explorer's Compass Enhance.
 *
 * Uses StructurePlacement math + Structure.findValidGenerationPoint() purely from world seed/noise
 * on a dedicated low-priority background thread pool. Never loads chunks, never generates chunks,
 * never touches region files, and never blocks the server main thread or chunk worker threads.
 */
public final class AsyncAreaStructureScanner {
    public static final int MAX_TARGETS_PER_SCAN = 64;
    public static final int MAX_CANDIDATE_CHECKS = 4096;
    public static final int DEDUP_BLOCK_RADIUS = 32;
    private static final int CUSTOM_PLACEMENT_MAX_CHUNK_RADIUS = 48;

    private static final AtomicInteger THREAD_COUNTER = new AtomicInteger(1);
    private static final AtomicLong SERVER_EPOCH = new AtomicLong(0L);

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "spectrum-cartography-scanner-" + THREAD_COUNTER.getAndIncrement());
        thread.setDaemon(true);
        thread.setPriority(Math.max(Thread.MIN_PRIORITY, Thread.NORM_PRIORITY - 1));
        return thread;
    });

    private AsyncAreaStructureScanner() {
    }

    /**
     * Cancels all in-flight scans when the server stops / player exits a world.
     */
    public static void cancelAllForServerStop() {
        SERVER_EPOCH.incrementAndGet();
    }

    /**
     * Launches a background spiral scan around {@code center} up to {@code radiusChunks} for all
     * valid instances of {@code structureHolder}, streaming each discovered BlockPos back onto the
     * server main thread via {@code acceptor}.
     */
    public static void scanAsync(
            ServerLevel level,
            Holder<Structure> structureHolder,
            BlockPos center,
            int radiusChunks,
            AtomicBoolean cancelToken,
            BiConsumer<LevelAccessor, BlockPos> acceptor,
            Runnable onComplete
    ) {
        long epoch = SERVER_EPOCH.get();
        int clampedRadius = Math.max(16, Math.min(512, radiusChunks));
        int centerChunkX = SectionPos.blockToSectionCoord(center.getX());
        int centerChunkZ = SectionPos.blockToSectionCoord(center.getZ());

        // Capture read-only generator references up front on the calling thread and ensure placement state is initialized
        ChunkGeneratorStructureState structureState = level.getChunkSource().getGeneratorState();
        structureState.ensureStructuresGenerated();
        ChunkGenerator generator = level.getChunkSource().getGenerator();
        BiomeSource biomeSource = generator.getBiomeSource();
        RandomState randomState = level.getChunkSource().randomState();
        StructureTemplateManager templateManager = level.getStructureManager();
        long seed = structureState.getLevelSeed();
        var registryAccess = level.registryAccess();

        List<StructurePlacement> placements = structureState.getPlacementsForStructure(structureHolder);
        if (placements.isEmpty()) {
            onComplete.run();
            return;
        }

        // Map each placement to its owning StructureSet so multi-structure sets perform vanilla weighted rolls
        Map<StructurePlacement, List<StructureSet>> setsByPlacement = new HashMap<>();
        for (Holder<StructureSet> setHolder : structureState.possibleStructureSets()) {
            StructureSet set = setHolder.value();
            if (placements.contains(set.placement())) {
                setsByPlacement.computeIfAbsent(set.placement(), k -> new ArrayList<>()).add(set);
            }
        }

        EXECUTOR.execute(() -> {
            try {
                if (isCancelled(cancelToken, epoch, level)) {
                    return;
                }

                Structure structure = structureHolder.value();
                List<ChunkPos> candidates = collectSpiralCandidates(
                        placements, structureState, seed, centerChunkX, centerChunkZ, clampedRadius
                );

                List<BlockPos> discoveredThisScan = new ArrayList<>();
                int checked = 0;

                for (ChunkPos candidate : candidates) {
                    if (isCancelled(cancelToken, epoch, level)) {
                        return;
                    }
                    if (discoveredThisScan.size() >= MAX_TARGETS_PER_SCAN || checked >= MAX_CANDIDATE_CHECKS) {
                        break;
                    }
                    checked++;

                    BlockPos found = resolveCandidateForStructure(
                            structureHolder,
                            structure,
                            placements,
                            setsByPlacement,
                            registryAccess,
                            generator,
                            biomeSource,
                            randomState,
                            templateManager,
                            seed,
                            level,
                            candidate,
                            structureState
                    );
                    if (found != null && !isNearAny(discoveredThisScan, found, DEDUP_BLOCK_RADIUS)) {
                        discoveredThisScan.add(found);
                        BlockPos delivered = found.immutable();
                        level.getServer().execute(() -> {
                            if (!isCancelled(cancelToken, epoch, level)) {
                                acceptor.accept(level, delivered);
                            }
                        });
                    }
                }
            } catch (Throwable t) {
                SpectrumCartography.LOGGER.warn("Async structure area scan aborted due to error", t);
            } finally {
                onComplete.run();
            }
        });
    }

    private static boolean isCancelled(AtomicBoolean cancelToken, long epoch, ServerLevel level) {
        return cancelToken.get() || SERVER_EPOCH.get() != epoch || !level.getServer().isRunning();
    }

    /**
     * Collects all placement-valid candidate ChunkPos values within {@code radiusChunks},
     * ordered by ascending distance from {@code (centerChunkX, centerChunkZ)} so structures
     * inside the visible map appear first.
     */
    static List<ChunkPos> collectSpiralCandidates(
            List<StructurePlacement> placements,
            ChunkGeneratorStructureState structureState,
            long seed,
            int centerChunkX,
            int centerChunkZ,
            int radiusChunks
    ) {
        Set<Long> seenChunks = new HashSet<>();
        List<ChunkPos> candidates = new ArrayList<>();
        long maxDistSq = (long) radiusChunks * (long) radiusChunks;

        for (StructurePlacement placement : placements) {
            if (placement instanceof ConcentricRingsStructurePlacement rings) {
                List<ChunkPos> ringPositions = structureState.getRingPositionsFor(rings);
                if (ringPositions != null) {
                    for (ChunkPos pos : ringPositions) {
                        long dx = pos.x - centerChunkX;
                        long dz = pos.z - centerChunkZ;
                        if (dx * dx + dz * dz <= maxDistSq && seenChunks.add(pos.toLong())) {
                            candidates.add(pos);
                        }
                    }
                }
            } else if (placement instanceof RandomSpreadStructurePlacement spread) {
                int spacing = Math.max(1, spread.spacing());
                int centerCellX = Math.floorDiv(centerChunkX, spacing);
                int centerCellZ = Math.floorDiv(centerChunkZ, spacing);
                int maxCellRing = (radiusChunks / spacing) + 1;

                for (int ring = 0; ring <= maxCellRing; ring++) {
                    for (int dxCell = -ring; dxCell <= ring; dxCell++) {
                        for (int dzCell = -ring; dzCell <= ring; dzCell++) {
                            if (ring > 0 && Math.abs(dxCell) != ring && Math.abs(dzCell) != ring) {
                                continue;
                            }
                            int sampleChunkX = (centerCellX + dxCell) * spacing;
                            int sampleChunkZ = (centerCellZ + dzCell) * spacing;
                            ChunkPos potential = spread.getPotentialStructureChunk(seed, sampleChunkX, sampleChunkZ);
                            long dx = potential.x - centerChunkX;
                            long dz = potential.z - centerChunkZ;
                            if (dx * dx + dz * dz <= maxDistSq
                                    && seenChunks.add(potential.toLong())
                                    && spread.isStructureChunk(structureState, potential.x, potential.z)) {
                                candidates.add(potential);
                            }
                        }
                    }
                }
            } else {
                // Fallback for custom modded StructurePlacement subclasses: capped spiral scan
                int cap = Math.min(radiusChunks, CUSTOM_PLACEMENT_MAX_CHUNK_RADIUS);
                for (int ring = 0; ring <= cap; ring++) {
                    for (int dx = -ring; dx <= ring; dx++) {
                        for (int dz = -ring; dz <= ring; dz++) {
                            if (ring > 0 && Math.abs(dx) != ring && Math.abs(dz) != ring) {
                                continue;
                            }
                            int cx = centerChunkX + dx;
                            int cz = centerChunkZ + dz;
                            long key = ChunkPos.asLong(cx, cz);
                            if (seenChunks.add(key) && placement.isStructureChunk(structureState, cx, cz)) {
                                candidates.add(new ChunkPos(cx, cz));
                            }
                        }
                    }
                }
            }
        }

        candidates.sort(Comparator.comparingLong(pos -> {
            long dx = pos.x - centerChunkX;
            long dz = pos.z - centerChunkZ;
            return dx * dx + dz * dz;
        }));
        return candidates;
    }

    private static BlockPos resolveCandidateForStructure(
            Holder<Structure> targetHolder,
            Structure targetStructure,
            List<StructurePlacement> placements,
            Map<StructurePlacement, List<StructureSet>> setsByPlacement,
            net.minecraft.core.RegistryAccess registryAccess,
            ChunkGenerator generator,
            BiomeSource biomeSource,
            RandomState randomState,
            StructureTemplateManager templateManager,
            long seed,
            ServerLevel heightAccessor,
            ChunkPos chunkPos,
            ChunkGeneratorStructureState structureState
    ) {
        for (StructurePlacement placement : placements) {
            if (!placement.isStructureChunk(structureState, chunkPos.x, chunkPos.z)) {
                continue;
            }
            List<StructureSet> sets = setsByPlacement.get(placement);
            if (sets != null) {
                for (StructureSet set : sets) {
                    List<StructureSet.StructureSelectionEntry> entries = set.structures();
                    if (entries.size() > 1) {
                        BlockPos winnerPos = resolveMultiStructureSetWinner(
                                targetHolder, entries, registryAccess, generator, biomeSource,
                                randomState, templateManager, seed, heightAccessor, chunkPos
                        );
                        if (winnerPos != null) {
                            return winnerPos;
                        }
                        continue;
                    }
                    BlockPos direct = checkCandidateWithoutLoadingChunk(
                            targetStructure, registryAccess, generator, biomeSource,
                            randomState, templateManager, seed, heightAccessor, chunkPos
                    );
                    if (direct != null) {
                        return direct;
                    }
                }
            } else {
                BlockPos direct = checkCandidateWithoutLoadingChunk(
                        targetStructure, registryAccess, generator, biomeSource,
                        randomState, templateManager, seed, heightAccessor, chunkPos
                );
                if (direct != null) {
                    return direct;
                }
            }
        }
        return null;
    }

    /**
     * Replicates vanilla ChunkGenerator.createStructures weighted draw without replacement
     * for multi-structure StructureSets (e.g. Nether Fortress + Bastion Remnant).
     */
    private static BlockPos resolveMultiStructureSetWinner(
            Holder<Structure> targetHolder,
            List<StructureSet.StructureSelectionEntry> entries,
            net.minecraft.core.RegistryAccess registryAccess,
            ChunkGenerator generator,
            BiomeSource biomeSource,
            RandomState randomState,
            StructureTemplateManager templateManager,
            long seed,
            ServerLevel heightAccessor,
            ChunkPos chunkPos
    ) {
        int totalWeight = 0;
        for (StructureSet.StructureSelectionEntry entry : entries) {
            totalWeight += entry.weight();
        }
        if (totalWeight <= 0) {
            return null;
        }

        WorldgenRandom random = new WorldgenRandom(new LegacyRandomSource(0L));
        random.setLargeFeatureSeed(seed, chunkPos.x, chunkPos.z);
        List<StructureSet.StructureSelectionEntry> remaining = new ArrayList<>(entries);

        while (!remaining.isEmpty() && totalWeight > 0) {
            int roll = random.nextInt(totalWeight);
            int pickedIdx = 0;
            for (int i = 0; i < remaining.size(); i++) {
                roll -= remaining.get(i).weight();
                if (roll < 0) {
                    pickedIdx = i;
                    break;
                }
            }
            StructureSet.StructureSelectionEntry picked = remaining.remove(pickedIdx);
            totalWeight -= picked.weight();
            BlockPos pos = checkCandidateWithoutLoadingChunk(
                    picked.structure().value(), registryAccess, generator, biomeSource,
                    randomState, templateManager, seed, heightAccessor, chunkPos
            );
            if (pos != null) {
                return picked.structure().equals(targetHolder) ? pos : null;
            }
        }
        return null;
    }

    private static BlockPos checkCandidateWithoutLoadingChunk(
            Structure structure,
            net.minecraft.core.RegistryAccess registryAccess,
            ChunkGenerator generator,
            BiomeSource biomeSource,
            RandomState randomState,
            StructureTemplateManager templateManager,
            long seed,
            ServerLevel heightAccessor,
            ChunkPos chunkPos
    ) {
        try {
            Structure.GenerationContext ctx = new Structure.GenerationContext(
                    registryAccess,
                    generator,
                    biomeSource,
                    randomState,
                    templateManager,
                    seed,
                    chunkPos,
                    heightAccessor,
                    structure.biomes()::contains
            );
            Optional<Structure.GenerationStub> stub = structure.findValidGenerationPoint(ctx);
            return stub.map(Structure.GenerationStub::position).orElse(null);
        } catch (Throwable ignored) {
            // Gracefully skip third-party structures that assume main-thread/loaded-chunk state
            return null;
        }
    }

    /**
     * Checks whether {@code candidate} is horizontally within {@code radiusBlocks} of any existing position.
     */
    public static boolean isNearAny(Iterable<BlockPos> existing, BlockPos candidate, int radiusBlocks) {
        long radiusSq = (long) radiusBlocks * (long) radiusBlocks;
        for (BlockPos pos : existing) {
            long dx = pos.getX() - candidate.getX();
            long dz = pos.getZ() - candidate.getZ();
            if (dx * dx + dz * dz <= radiusSq) {
                return true;
            }
        }
        return false;
    }

    /**
     * Determines whether a new scan is needed given the previous scan's center chunk and radius.
     */
    public static boolean shouldRescan(
            boolean hasScannedBefore,
            int lastCenterChunkX,
            int lastCenterChunkZ,
            int lastRadiusChunks,
            int newCenterChunkX,
            int newCenterChunkZ,
            int newRadiusChunks
    ) {
        if (!hasScannedBefore || newRadiusChunks > lastRadiusChunks) {
            return true;
        }
        int dx = newCenterChunkX - lastCenterChunkX;
        int dz = newCenterChunkZ - lastCenterChunkZ;
        return dx * dx + dz * dz >= 64; // Rescan once player moved >= 8 chunks (128 blocks)
    }
}
