package com.spectrumcartography;

import com.spectrumcartography.geode.GeodeCompassData;
import com.spectrumcartography.geode.GeodeFeatureRegistry;
import com.spectrumcartography.geode.GeodeSearchManager;
import com.spectrumcartography.geode.GeodeTeleportHelper;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GeodeCompassTest {
    @Test
    void quantizesCacheRegionsForPositiveAndNegativeCoords() {
        assertEquals(0, GeodeSearchManager.quantizeRegion(0, 8));
        assertEquals(0, GeodeSearchManager.quantizeRegion(7, 8));
        assertEquals(1, GeodeSearchManager.quantizeRegion(8, 8));
        assertEquals(-1, GeodeSearchManager.quantizeRegion(-1, 8));
        assertEquals(-1, GeodeSearchManager.quantizeRegion(-8, 8));
        assertEquals(-2, GeodeSearchManager.quantizeRegion(-9, 8));
    }

    @Test
    void buildsTranslationKeysAndPrettyFallbackNames() {
        ResourceLocation topaz = ResourceLocation.fromNamespaceAndPath("spectrum", "topaz_geode");
        assertEquals("geode.spectrum.topaz_geode", GeodeFeatureRegistry.translationKeyFor(topaz));
        assertEquals("Topaz Geode", GeodeFeatureRegistry.prettifyId(topaz));

        ResourceLocation modded = ResourceLocation.fromNamespaceAndPath("more_geodes", "overworld/emerald_geode");
        assertEquals("geode.more_geodes.overworld.emerald_geode", GeodeFeatureRegistry.translationKeyFor(modded));
        assertEquals("Emerald Geode", GeodeFeatureRegistry.prettifyId(modded));
    }

    @Test
    void transitionsGeodeCompassDataStatesCleanly() {
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath("spectrum", "citrine_geode");
        ResourceLocation dim = ResourceLocation.withDefaultNamespace("overworld");
        BlockPos pos = new BlockPos(120, 24, -340);

        GeodeCompassData searching = GeodeCompassData.EMPTY.withSearching(id);
        assertEquals(GeodeCompassData.SearchState.SEARCHING, searching.state());
        assertTrue(searching.foundPos().isEmpty());

        GeodeCompassData found = searching.withFound(id, pos, dim, 512);
        assertEquals(GeodeCompassData.SearchState.FOUND, found.state());
        assertEquals(pos, found.foundPos().orElseThrow());
        assertEquals(dim, found.foundDimension().orElseThrow());
        assertEquals(512, found.samplesChecked());

        GeodeCompassData notFound = searching.withNotFound(id, 4096);
        assertEquals(GeodeCompassData.SearchState.NOT_FOUND, notFound.state());
        assertTrue(notFound.foundPos().isEmpty());
    }

    @Test
    void evaluatesTeleportPermissionsMatchingExplorersCompassEnhance() {
        // Master toggle disabled -> always denied
        assertFalse(GeodeTeleportHelper.evaluateTeleportPermission(false, false, true, true, true));

        // Master toggle enabled & privilege required (default): requires Creative, OP/Cheats, or PermissionNode
        assertFalse(GeodeTeleportHelper.evaluateTeleportPermission(true, true, false, false, false));
        assertTrue(GeodeTeleportHelper.evaluateTeleportPermission(true, true, true, false, false));
        assertTrue(GeodeTeleportHelper.evaluateTeleportPermission(true, true, false, true, false));
        assertTrue(GeodeTeleportHelper.evaluateTeleportPermission(true, true, false, false, true));

        // Privilege check disabled in config -> allowed for all Survival players
        assertTrue(GeodeTeleportHelper.evaluateTeleportPermission(true, false, false, false, false));
    }

    @Test
    void calculatesTeleportCooldownRemainingSeconds() {
        assertEquals(0L, GeodeTeleportHelper.remainingCooldownSeconds(1000L, 2000L, 0));
        assertEquals(0L, GeodeTeleportHelper.remainingCooldownSeconds(0L, 5000L, 30));
        assertEquals(10L, GeodeTeleportHelper.remainingCooldownSeconds(1000L, 1000L, 10));
        assertEquals(6L, GeodeTeleportHelper.remainingCooldownSeconds(1000L, 5001L, 10));
        assertEquals(1L, GeodeTeleportHelper.remainingCooldownSeconds(1000L, 10999L, 10));
        assertEquals(0L, GeodeTeleportHelper.remainingCooldownSeconds(1000L, 11000L, 10));
    }

    @Test
    void detectsVisitRadiusIn3DWithoutOverflow() {
        BlockPos target = new BlockPos(100, -30, 200);
        // Exactly on 20-block boundary
        assertTrue(GeodeSearchManager.isWithinVisitRadius(new BlockPos(120, -30, 200), target, 20));
        assertTrue(GeodeSearchManager.isWithinVisitRadius(new BlockPos(112, -18, 208), target, 20)); // sqrt(144+144+64)=sqrt(352)<20
        // Outside 20-block boundary (including directly above on surface)
        assertFalse(GeodeSearchManager.isWithinVisitRadius(new BlockPos(121, -30, 200), target, 20));
        assertFalse(GeodeSearchManager.isWithinVisitRadius(new BlockPos(100, 64, 200), target, 20));
        // Very distant coordinates must not overflow int math
        assertFalse(GeodeSearchManager.isWithinVisitRadius(new BlockPos(1_000_000, 0, -1_000_000), target, 20));
    }

    @Test
    void excludesExactAndNearbyVisitedGeodePositions() {
        BlockPos visited = new BlockPos(50, -20, -80);
        java.util.List<BlockPos> set = java.util.List.of(visited);

        assertTrue(GeodeSearchManager.isExcludedPosition(set, new BlockPos(50, -20, -80), 16));
        assertTrue(GeodeSearchManager.isExcludedPosition(set, new BlockPos(60, -20, -80), 16));
        assertTrue(GeodeSearchManager.isExcludedPosition(set, new BlockPos(50, -4, -80), 16));
        assertFalse(GeodeSearchManager.isExcludedPosition(set, new BlockPos(67, -20, -80), 16));
        assertFalse(GeodeSearchManager.isExcludedPosition(set, new BlockPos(200, -20, -80), 16));
        // Zero radius matches only exact BlockPos
        assertTrue(GeodeSearchManager.isExcludedPosition(set, new BlockPos(50, -20, -80), 0));
        assertFalse(GeodeSearchManager.isExcludedPosition(set, new BlockPos(51, -20, -80), 0));
    }

    @Test
    void findsFloorLayersInNoiseColumnIgnoringBedrockAndLiquids() {
        // Y=0: bedrock, Y=1..2: air, Y=3: netherrack, Y=4: air, Y=5: lava, Y=6: netherrack, Y=7: netherrack, Y=8..11: air
        char[] column = {'B', '.', '.', 'S', '.', 'L', 'S', 'S', '.', '.', '.', '.'};
        java.util.function.IntPredicate isEmpty = y -> column[y] == '.' || column[y] == 'L';
        java.util.function.IntPredicate isBedrock = y -> column[y] == 'B';

        // Layer 0 (highest solid floor with empty space above): Y=8 (on top of netherrack at Y=7)
        assertEquals(8, GeodeSearchManager.findOnGroundY(0, 11, 0, isEmpty, isBedrock));
        // Layer 1 (next floor below lava/air gap): Y=4 (on top of netherrack at Y=3)
        assertEquals(4, GeodeSearchManager.findOnGroundY(0, 11, 1, isEmpty, isBedrock));
        // Bedrock at Y=0 must NOT count as a valid layer
        assertEquals(Integer.MAX_VALUE, GeodeSearchManager.findOnGroundY(0, 11, 2, isEmpty, isBedrock));
        // Edge case: minY >= maxY
        assertEquals(Integer.MAX_VALUE, GeodeSearchManager.findOnGroundY(5, 5, 0, isEmpty, isBedrock));
        assertEquals(Integer.MAX_VALUE, GeodeSearchManager.findOnGroundY(6, 5, 0, isEmpty, isBedrock));
    }
}
