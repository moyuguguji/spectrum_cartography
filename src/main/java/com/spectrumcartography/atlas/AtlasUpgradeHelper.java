package com.spectrumcartography.atlas;

import com.spectrumcartography.registry.ModDataComponents;
import de.dafuqs.spectrum.items.map.ArtisansAtlasItem;
import de.dafuqs.spectrum.items.map.ArtisansAtlasState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Defines upgrade tiers for Spectrum's Artisan's Atlas (upgraded with Empty Maps).
 * Upgrades expand ONLY the structure search radius (100 -> 200 -> 300 -> 400 chunks),
 * keeping the map's display scale at Spectrum's default (scale 1 = 256x256).
 */
public final class AtlasUpgradeHelper {
    public static final int MIN_UPGRADE_LEVEL = 0;
    public static final int MAX_UPGRADE_LEVEL = 3;

    public static final byte BASE_SCALE = 1;
    public static final int BASE_SEARCH_RADIUS_CHUNKS = 100;
    public static final int SEARCH_RADIUS_STEP_CHUNKS = 100;

    private AtlasUpgradeHelper() {
    }

    public static int clampLevel(int level) {
        return Math.max(MIN_UPGRADE_LEVEL, Math.min(MAX_UPGRADE_LEVEL, level));
    }

    public static int getUpgradeLevel(ItemStack stack) {
        Integer raw = stack.get(ModDataComponents.ATLAS_UPGRADE_LEVEL.get());
        return raw == null ? 0 : clampLevel(raw);
    }

    /**
     * Display scale stays fixed at Spectrum's default (scale 1 = 256x256);
     * upgrades only increase structure search radius.
     */
    public static byte scaleForLevel(int upgradeLevel) {
        return BASE_SCALE;
    }

    public static int displaySpanBlocks(byte scale) {
        return 128 * (1 << Math.max(0, Math.min(4, scale)));
    }

    public static int displaySpanBlocksForLevel(int upgradeLevel) {
        return displaySpanBlocks(scaleForLevel(upgradeLevel));
    }

    public static int searchRadiusChunksForLevel(int upgradeLevel) {
        return BASE_SEARCH_RADIUS_CHUNKS + clampLevel(upgradeLevel) * SEARCH_RADIUS_STEP_CHUNKS;
    }

    public static int searchRadiusBlocksForLevel(int upgradeLevel) {
        return searchRadiusChunksForLevel(upgradeLevel) * 16;
    }

    public static boolean canUpgrade(ItemStack stack) {
        return stack.getItem() instanceof ArtisansAtlasItem && getUpgradeLevel(stack) < MAX_UPGRADE_LEVEL;
    }

    /**
     * Upgrades the given Artisan's Atlas stack by 1 search-range tier on the server.
     * Updates the existing ArtisansAtlasState in-place when already at BASE_SCALE so explored
     * terrain is untouched, and immediately triggers a wider async structure scan.
     */
    public static boolean upgradeAtlas(ItemStack atlasStack, ServerLevel level, BlockPos fallbackCenter) {
        if (!canUpgrade(atlasStack)) {
            return false;
        }
        int newLevel = getUpgradeLevel(atlasStack) + 1;
        int newSearchRadius = searchRadiusChunksForLevel(newLevel);
        atlasStack.set(ModDataComponents.ATLAS_UPGRADE_LEVEL.get(), newLevel);

        MapItemSavedData existingData = ArtisansAtlasItem.getSavedData(atlasStack, level);
        if (existingData instanceof ArtisansAtlasState atlasState && atlasState.scale == BASE_SCALE) {
            if (atlasState instanceof ArtisansAtlasStateAccess access) {
                access.spectrumCartography$setSearchRadiusChunks(newSearchRadius);
                if (atlasState.getTargetId() != null && atlasState.dimension.equals(level.dimension())) {
                    atlasState.startLocator(level);
                    access.spectrumCartography$pingLocatorNow(atlasState.getDisplayedCenter());
                }
            }
            return true;
        }

        // Initialize or normalize state to BASE_SCALE while preserving explored terrain & targets
        rebuildStateAtLevel(atlasStack, level, fallbackCenter, newLevel);
        return true;
    }

    /**
     * Ensures an upgraded Artisan's Atlas keeps its upgraded search radius.
     */
    public static void ensureUpgradedStateConsistency(ItemStack atlasStack, ServerLevel level, BlockPos fallbackCenter) {
        int levelTier = getUpgradeLevel(atlasStack);
        if (levelTier <= 0 || !(atlasStack.getItem() instanceof ArtisansAtlasItem)) {
            return;
        }
        MapItemSavedData existing = ArtisansAtlasItem.getSavedData(atlasStack, level);
        if (!(existing instanceof ArtisansAtlasState atlasState)) {
            return;
        }
        int expectedSearch = searchRadiusChunksForLevel(levelTier);
        if (atlasState instanceof ArtisansAtlasStateAccess access
                && access.spectrumCartography$getSearchRadiusChunks() < expectedSearch) {
            access.spectrumCartography$setSearchRadiusChunks(expectedSearch);
        }
    }

    private static void rebuildStateAtLevel(ItemStack atlasStack, ServerLevel level, BlockPos fallbackCenter, int targetLevel) {
        byte newScale = scaleForLevel(targetLevel);
        int newSearchRadius = searchRadiusChunksForLevel(targetLevel);

        MapItemSavedData existingData = ArtisansAtlasItem.getSavedData(atlasStack, level);
        BlockPos center = fallbackCenter;
        ResourceLocation targetId = null;
        List<BlockPos> existingTargets = new ArrayList<>();
        List<BlockPos> existingVisited = new ArrayList<>();
        var dimension = level.dimension();
        ArtisansAtlasState oldAtlasState = null;

        if (existingData instanceof ArtisansAtlasState oldState) {
            oldAtlasState = oldState;
            center = oldState.getDisplayedCenter();
            targetId = oldState.getTargetId();
            dimension = oldState.dimension;
            if (oldState instanceof ArtisansAtlasStateAccess access) {
                existingTargets.addAll(access.spectrumCartography$getTargets());
                existingVisited.addAll(access.spectrumCartography$getVisitedTargets());
            }
        }

        ArtisansAtlasState newState = new ArtisansAtlasState(
                center.getX(),
                center.getZ(),
                newScale,
                true,
                true,
                false,
                dimension
        );
        if (newState instanceof ArtisansAtlasStateAccess access) {
            access.spectrumCartography$setSearchRadiusChunks(newSearchRadius);
            for (BlockPos visited : existingVisited) {
                access.spectrumCartography$markTargetVisited(visited);
            }
        }
        if (oldAtlasState != null) {
            copyExploredColors(oldAtlasState, newState);
            oldAtlasState.cancelLocator();
        }

        newState.setTargetId(targetId);

        for (BlockPos target : existingTargets) {
            newState.addTarget(level, target);
        }

        if (targetId != null && dimension.equals(level.dimension())) {
            newState.startLocator(level);
            if (newState instanceof ArtisansAtlasStateAccess access) {
                access.spectrumCartography$pingLocatorNow(center);
            }
        } else {
            newState.cancelLocator();
        }

        MapId newId = level.getFreeMapId();
        level.setMapData(newId, newState);
        atlasStack.set(DataComponents.MAP_ID, newId);
    }

    /**
     * Copies previously explored terrain pixels from {@code oldState} into {@code newState}
     * when dimension matches and scale is compatible.
     */
    public static void copyExploredColors(ArtisansAtlasState oldState, ArtisansAtlasState newState) {
        if (!oldState.dimension.equals(newState.dimension) || oldState.scale > newState.scale) {
            return;
        }
        int oldSampleSize = 1 << oldState.scale;
        int newSampleSize = 1 << newState.scale;
        int oldOriginX = ((oldState.getDisplayedCenter().getX() >> oldState.scale) - 64) * oldSampleSize;
        int oldOriginZ = ((oldState.getDisplayedCenter().getZ() >> oldState.scale) - 64) * oldSampleSize;
        int newOriginX = ((newState.getDisplayedCenter().getX() >> newState.scale) - 64) * newSampleSize;
        int newOriginZ = ((newState.getDisplayedCenter().getZ() >> newState.scale) - 64) * newSampleSize;

        for (int oldZ = 0; oldZ < 128; oldZ++) {
            int worldZ = oldOriginZ + oldZ * oldSampleSize + oldSampleSize / 2;
            int newZ = Math.floorDiv(worldZ - newOriginZ, newSampleSize);
            if (newZ < 0 || newZ >= 128) {
                continue;
            }
            for (int oldX = 0; oldX < 128; oldX++) {
                byte color = oldState.colors[oldX + oldZ * 128];
                if (color == 0) {
                    continue;
                }
                int worldX = oldOriginX + oldX * oldSampleSize + oldSampleSize / 2;
                int newX = Math.floorDiv(worldX - newOriginX, newSampleSize);
                if (newX >= 0 && newX < 128 && newState.colors[newX + newZ * 128] == 0) {
                    newState.setColor(newX, newZ, color);
                }
            }
        }
    }

    @Nullable
    public static AtlasMarkedPoint getMarkedPoint(ItemStack stack) {
        return stack.get(ModDataComponents.ATLAS_MARKED_POINT.get());
    }

    public static void setMarkedPoint(ItemStack stack, @Nullable AtlasMarkedPoint point) {
        if (point == null) {
            stack.remove(ModDataComponents.ATLAS_MARKED_POINT.get());
        } else {
            stack.set(ModDataComponents.ATLAS_MARKED_POINT.get(), point);
        }
    }
}
