package com.spectrumcartography.atlas;

import net.minecraft.core.BlockPos;

import java.util.Set;

/**
 * Bridge interface mixed into Spectrum's ArtisansAtlasState.
 */
public interface ArtisansAtlasStateAccess {
    int spectrumCartography$getSearchRadiusChunks();

    void spectrumCartography$setSearchRadiusChunks(int radiusChunks);

    Set<BlockPos> spectrumCartography$getTargets();

    Set<BlockPos> spectrumCartography$getVisitedTargets();

    void spectrumCartography$markTargetVisited(BlockPos pos);

    void spectrumCartography$pingLocatorNow(BlockPos center);
}
