package com.spectrumcartography;

import com.spectrumcartography.atlas.AsyncAreaStructureScanner;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AsyncAreaStructureScannerTest {
    @Test
    void deduplicatesNearbyStructurePositions() {
        List<BlockPos> existing = List.of(new BlockPos(100, 64, 200));

        assertTrue(AsyncAreaStructureScanner.isNearAny(existing, new BlockPos(110, 70, 210), 32));
        assertTrue(AsyncAreaStructureScanner.isNearAny(existing, new BlockPos(132, 64, 200), 32));
        assertFalse(AsyncAreaStructureScanner.isNearAny(existing, new BlockPos(133, 64, 200), 32));
        assertFalse(AsyncAreaStructureScanner.isNearAny(existing, new BlockPos(500, 64, 500), 32));
    }

    @Test
    void rescansOnFirstRunRadiusUpgradeOrMovement() {
        // First scan always triggers
        assertTrue(AsyncAreaStructureScanner.shouldRescan(false, 0, 0, 100, 0, 0, 100));

        // Same spot & same radius -> cached
        assertFalse(AsyncAreaStructureScanner.shouldRescan(true, 10, 20, 100, 10, 20, 100));
        assertFalse(AsyncAreaStructureScanner.shouldRescan(true, 10, 20, 100, 15, 25, 100));

        // Radius upgraded -> always rescan
        assertTrue(AsyncAreaStructureScanner.shouldRescan(true, 10, 20, 100, 10, 20, 200));

        // Player moved >= 8 chunks -> rescan
        assertTrue(AsyncAreaStructureScanner.shouldRescan(true, 10, 20, 100, 18, 20, 100));
        assertTrue(AsyncAreaStructureScanner.shouldRescan(true, 10, 20, 100, 16, 26, 100));
    }
}
