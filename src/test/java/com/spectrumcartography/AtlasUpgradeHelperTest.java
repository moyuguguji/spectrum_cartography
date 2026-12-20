package com.spectrumcartography;

import com.spectrumcartography.atlas.AtlasUpgradeHelper;
import com.spectrumcartography.portal.InkPortalSpawner;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AtlasUpgradeHelperTest {
    @Test
    void upgradeTiersKeepDefaultScaleAndExpandSearchRange() {
        assertEquals(AtlasUpgradeHelper.BASE_SCALE, AtlasUpgradeHelper.scaleForLevel(0));
        assertEquals(AtlasUpgradeHelper.BASE_SCALE, AtlasUpgradeHelper.scaleForLevel(1));
        assertEquals(AtlasUpgradeHelper.BASE_SCALE, AtlasUpgradeHelper.scaleForLevel(2));
        assertEquals(AtlasUpgradeHelper.BASE_SCALE, AtlasUpgradeHelper.scaleForLevel(3));

        assertEquals(256, AtlasUpgradeHelper.displaySpanBlocksForLevel(0));
        assertEquals(256, AtlasUpgradeHelper.displaySpanBlocksForLevel(3));

        assertEquals(100, AtlasUpgradeHelper.searchRadiusChunksForLevel(0));
        assertEquals(200, AtlasUpgradeHelper.searchRadiusChunksForLevel(1));
        assertEquals(300, AtlasUpgradeHelper.searchRadiusChunksForLevel(2));
        assertEquals(400, AtlasUpgradeHelper.searchRadiusChunksForLevel(3));

        assertEquals(1600, AtlasUpgradeHelper.searchRadiusBlocksForLevel(0));
        assertEquals(6400, AtlasUpgradeHelper.searchRadiusBlocksForLevel(3));
    }

    @Test
    void clampsOutOfBoundsLevelsAndChecksChannelDuration() {
        assertEquals(0, AtlasUpgradeHelper.clampLevel(-5));
        assertEquals(AtlasUpgradeHelper.MAX_UPGRADE_LEVEL, AtlasUpgradeHelper.clampLevel(99));
        assertEquals(AtlasUpgradeHelper.BASE_SCALE, AtlasUpgradeHelper.scaleForLevel(50));
        assertEquals(400, AtlasUpgradeHelper.searchRadiusChunksForLevel(50));
        assertEquals(60, InkPortalSpawner.CHANNEL_DURATION_TICKS);
        assertEquals("spectrum:collect_pigment", InkPortalSpawner.PORTAL_UNLOCK_ADVANCEMENT.toString());
    }
}
