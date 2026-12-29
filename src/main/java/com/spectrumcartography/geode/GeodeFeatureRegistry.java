package com.spectrumcartography.geode;

import com.spectrumcartography.mixin.ChunkGeneratorAccessor;
import com.spectrumcartography.mixin.RarityFilterAccessor;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeGenerationSettings;
import net.minecraft.world.level.biome.FeatureSorter;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import net.minecraft.world.level.levelgen.feature.configurations.GeodeConfiguration;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.levelgen.placement.PlacementModifier;
import net.minecraft.world.level.levelgen.placement.RarityFilter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * Discovers all geode PlacedFeatures (vanilla Amethyst, Spectrum Topaz/Citrine/Moonstone/Ash,
 * and any modded GeodeConfiguration features) available in a given ServerLevel dimension,
 * along with their exact global FeatureSorter step/index and allowed biome set.
 */
public final class GeodeFeatureRegistry {
    public record GeodeEntry(
            ResourceLocation id,
            String displayNameKey,
            String fallbackName,
            int rarityChance,
            int biomeCount,
            boolean requiresSolidCheck
    ) {
    }

    public record ResolvedGeodeTarget(
            ResourceLocation id,
            PlacedFeature placedFeature,
            GeodeConfiguration geodeConfig,
            int stepIndex,
            int featureIndex,
            Set<Holder<Biome>> validBiomes,
            boolean requiresSolidCheck,
            int rarityChance
    ) {
    }

    private record CachedDimensionGeodes(
            Map<ResourceLocation, ResolvedGeodeTarget> targets,
            List<GeodeEntry> sortedEntries
    ) {
    }

    private static final Map<ResourceLocation, CachedDimensionGeodes> DIMENSION_CACHE = new ConcurrentHashMap<>();

    private GeodeFeatureRegistry() {
    }

    public static void clearCache() {
        DIMENSION_CACHE.clear();
    }

    public static List<GeodeEntry> listGeodesForLevel(ServerLevel level) {
        return getOrCompute(level).sortedEntries();
    }

    public static Map<ResourceLocation, ResolvedGeodeTarget> discoverGeodes(ServerLevel level) {
        return getOrCompute(level).targets();
    }

    private static CachedDimensionGeodes getOrCompute(ServerLevel level) {
        return DIMENSION_CACHE.computeIfAbsent(level.dimension().location(), ignored -> computeForLevel(level));
    }

    private static CachedDimensionGeodes computeForLevel(ServerLevel level) {
        ChunkGenerator generator = level.getChunkSource().getGenerator();
        ChunkGeneratorAccessor accessor = (ChunkGeneratorAccessor) generator;
        List<FeatureSorter.StepFeatureData> featuresPerStep = accessor.spectrumCartography$getFeaturesPerStep().get();
        Function<Holder<Biome>, BiomeGenerationSettings> settingsGetter = accessor.spectrumCartography$getGenerationSettingsGetter();
        Registry<PlacedFeature> placedRegistry = level.registryAccess().registryOrThrow(Registries.PLACED_FEATURE);

        // Map each geode PlacedFeature -> set of biomes in this dimension that can spawn it
        Map<PlacedFeature, Set<Holder<Biome>>> biomesByFeature = new HashMap<>();
        Map<PlacedFeature, ResourceLocation> idByFeature = new HashMap<>();

        for (Holder<Biome> biome : generator.getBiomeSource().possibleBiomes()) {
            BiomeGenerationSettings settings = settingsGetter.apply(biome);
            for (HolderSet<PlacedFeature> stepSet : settings.features()) {
                for (Holder<PlacedFeature> featureHolder : stepSet) {
                    PlacedFeature placed = featureHolder.value();
                    ConfiguredFeature<?, ?> configured = placed.feature().value();
                    if (!(configured.config() instanceof GeodeConfiguration)) {
                        continue;
                    }
                    ResourceLocation id = featureHolder.unwrapKey()
                            .map(net.minecraft.resources.ResourceKey::location)
                            .orElseGet(() -> placedRegistry.getKey(placed));
                    if (id == null) {
                        continue;
                    }
                    biomesByFeature.computeIfAbsent(placed, k -> new HashSet<>()).add(biome);
                    idByFeature.putIfAbsent(placed, id);
                }
            }
        }

        // Resolve exact (stepIndex, featureIndex) from ChunkGenerator's global FeatureSorter table
        Map<ResourceLocation, ResolvedGeodeTarget> result = new HashMap<>();
        for (int step = 0; step < featuresPerStep.size(); step++) {
            List<PlacedFeature> stepFeatures = featuresPerStep.get(step).features();
            for (int idx = 0; idx < stepFeatures.size(); idx++) {
                PlacedFeature pf = stepFeatures.get(idx);
                Set<Holder<Biome>> biomes = biomesByFeature.get(pf);
                if (biomes == null || biomes.isEmpty()) {
                    continue;
                }
                ResourceLocation id = idByFeature.get(pf);
                ConfiguredFeature<?, ?> configured = pf.feature().value();
                GeodeConfiguration geodeConfig = (GeodeConfiguration) configured.config();

                ResourceLocation featureTypeId = BuiltInRegistries.FEATURE.getKey(configured.feature());
                boolean requiresSolidCheck = featureTypeId != null
                        && featureTypeId.getNamespace().equals("spectrum")
                        && featureTypeId.getPath().contains("air_check_geode");

                int chance = extractRarityChance(pf.placement());
                result.put(id, new ResolvedGeodeTarget(
                        id,
                        pf,
                        geodeConfig,
                        step,
                        idx,
                        Set.copyOf(biomes),
                        requiresSolidCheck,
                        chance
                ));
            }
        }

        Map<ResourceLocation, ResolvedGeodeTarget> immutableTargets = Collections.unmodifiableMap(result);
        List<GeodeEntry> entries = new ArrayList<>(immutableTargets.size());
        for (ResolvedGeodeTarget target : immutableTargets.values()) {
            entries.add(new GeodeEntry(
                    target.id(),
                    translationKeyFor(target.id()),
                    prettifyId(target.id()),
                    target.rarityChance(),
                    target.validBiomes().size(),
                    target.requiresSolidCheck()
            ));
        }
        entries.sort(Comparator.comparing(GeodeEntry::id));
        return new CachedDimensionGeodes(immutableTargets, List.copyOf(entries));
    }

    private static int extractRarityChance(List<PlacementModifier> modifiers) {
        for (PlacementModifier m : modifiers) {
            if (m instanceof RarityFilter rarityFilter) {
                return Math.max(1, ((RarityFilterAccessor) rarityFilter).spectrumCartography$getChance());
            }
        }
        return 1;
    }

    public static String translationKeyFor(ResourceLocation id) {
        return "geode." + id.getNamespace() + "." + id.getPath().replace('/', '.');
    }

    public static String prettifyId(ResourceLocation id) {
        String path = id.getPath();
        int slash = path.lastIndexOf('/');
        if (slash >= 0) {
            path = path.substring(slash + 1);
        }
        String[] parts = path.split("[_-]+");
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            if (part.isEmpty()) {
                continue;
            }
            if (!sb.isEmpty()) {
                sb.append(' ');
            }
            sb.append(Character.toUpperCase(part.charAt(0)));
            if (part.length() > 1) {
                sb.append(part.substring(1).toLowerCase(Locale.ROOT));
            }
        }
        return sb.isEmpty() ? id.toString() : sb.toString();
    }
}
