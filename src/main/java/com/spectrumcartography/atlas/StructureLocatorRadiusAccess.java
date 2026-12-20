package com.spectrumcartography.atlas;

/**
 * Bridge interface mixed into Spectrum's StructureLocatorAsync.
 */
public interface StructureLocatorRadiusAccess {
    int spectrumCartography$getSearchRadius();

    void spectrumCartography$setSearchRadius(int radiusChunks);

    void spectrumCartography$cancelActiveScan();
}
