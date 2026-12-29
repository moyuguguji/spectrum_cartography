package com.spectrumcartography.portal;

import com.spectrumcartography.SpectrumCartographyConfig;
import com.spectrumcartography.atlas.AtlasMarkedPoint;
import com.spectrumcartography.atlas.AtlasUpgradeHelper;
import de.dafuqs.spectrum.items.map.ArtisansAtlasItem;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.MapItem;
import net.minecraft.world.item.component.MapDecorations;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.maps.MapDecoration;
import net.minecraft.world.level.saveddata.maps.MapDecorationType;
import net.minecraft.world.level.saveddata.maps.MapDecorationTypes;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;

import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * Extracts portal destination targets from either a marked Spectrum Artisan's Atlas
 * or a vanilla/modded Explorer Map, and computes the Purple Ink cost (distance * 10).
 */
public final class MapTargetResolver {
    public static final long INK_PER_BLOCK = 10L;
    public static final long MIN_INK_COST = 10L;

    public record PortalTarget(
            ResourceKey<Level> dimension,
            int x,
            OptionalInt knownY,
            int z,
            String label
    ) {
    }

    private MapTargetResolver() {
    }

    public static double horizontalDistance(double x1, double z1, double x2, double z2) {
        return Math.hypot(x2 - x1, z2 - z1);
    }

    /**
     * Purple Ink cost = distance * inkCostPerBlock (default 10; 0 disables ink cost).
     */
    public static long calculatePurpleInkCost(double distance) {
        long perBlock = SpectrumCartographyConfig.getPortalInkCostPerBlock();
        if (perBlock <= 0L) {
            return 0L;
        }
        if (!Double.isFinite(distance) || distance <= 0.0) {
            return perBlock;
        }
        return Math.max(perBlock, Math.round(distance) * perBlock);
    }

    public static Optional<PortalTarget> resolve(ItemStack offhandStack, Level level) {
        if (offhandStack.isEmpty()) {
            return Optional.empty();
        }

        // 1. Marked Artisan's Atlas
        if (offhandStack.getItem() instanceof ArtisansAtlasItem) {
            AtlasMarkedPoint marked = AtlasUpgradeHelper.getMarkedPoint(offhandStack);
            if (marked == null) {
                return Optional.empty();
            }
            ResourceKey<Level> dimKey = ResourceKey.create(Registries.DIMENSION, marked.dimension());
            return Optional.of(new PortalTarget(
                    dimKey,
                    marked.pos().getX(),
                    OptionalInt.of(marked.pos().getY()),
                    marked.pos().getZ(),
                    marked.displayName()
            ));
        }

        // 2. Vanilla / Modded Explorer Map
        if (offhandStack.is(Items.FILLED_MAP)) {
            return resolveExplorerMap(offhandStack, level);
        }

        return Optional.empty();
    }

    private static Optional<PortalTarget> resolveExplorerMap(ItemStack mapStack, Level level) {
        MapItemSavedData savedData = MapItem.getSavedData(mapStack, level);
        ResourceKey<Level> dimension = savedData != null ? savedData.dimension : level.dimension();
        String mapLabel = mapStack.getHoverName().getString();

        // Preferred: DataComponents.MAP_DECORATIONS (used by all 1.21.1 Explorer Maps via addTargetDecoration)
        MapDecorations decorations = mapStack.get(DataComponents.MAP_DECORATIONS);
        if (decorations != null && !decorations.decorations().isEmpty()) {
            MapDecorations.Entry chosen = pickBestDecorationEntry(decorations.decorations());
            if (chosen != null) {
                return Optional.of(new PortalTarget(
                        dimension,
                        (int) Math.floor(chosen.x()),
                        OptionalInt.empty(),
                        (int) Math.floor(chosen.z()),
                        mapLabel
                ));
            }
        }

        // Fallback: check MapItemSavedData decorations for non-player target markers
        if (savedData != null) {
            for (MapDecoration dec : savedData.getDecorations()) {
                if (isExplorerTargetType(dec.type())) {
                    int blocksPerPixel = 1 << savedData.scale;
                    int worldX = savedData.centerX + (int) Math.round((dec.x() / 2.0) * blocksPerPixel);
                    int worldZ = savedData.centerZ + (int) Math.round((dec.y() / 2.0) * blocksPerPixel);
                    return Optional.of(new PortalTarget(
                            dimension,
                            worldX,
                            OptionalInt.empty(),
                            worldZ,
                            mapLabel
                    ));
                }
            }
        }

        return Optional.empty();
    }

    private static MapDecorations.Entry pickBestDecorationEntry(Map<String, MapDecorations.Entry> entries) {
        // Standard vanilla explorer maps use "+" as the target key
        if (entries.containsKey("+")) {
            return entries.get("+");
        }
        for (MapDecorations.Entry entry : entries.values()) {
            if (isExplorerTargetType(entry.type())) {
                return entry;
            }
        }
        return null;
    }

    private static boolean isExplorerTargetType(Holder<MapDecorationType> type) {
        return !type.is(MapDecorationTypes.PLAYER)
                && !type.is(MapDecorationTypes.PLAYER_OFF_MAP)
                && !type.is(MapDecorationTypes.PLAYER_OFF_LIMITS)
                && !type.is(MapDecorationTypes.FRAME);
    }
}
