package com.spectrumcartography;

import com.spectrumcartography.atlas.AtlasMapMath;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AtlasMapMathTest {
    @Test
    void pixelToWorldAndBackAtAllScales() {
        int centerX = 512;
        for (byte scale = 1; scale <= 4; scale++) {
            int sampleSize = AtlasMapMath.blocksPerPixel(scale);
            int worldCenter = AtlasMapMath.pixelToWorld(centerX, scale, 64);
            assertEquals(centerX + sampleSize / 2, worldCenter);

            double pixelBack = AtlasMapMath.worldToPixel(centerX, scale, worldCenter);
            assertEquals(64.5, pixelBack, 0.01);
        }
    }

    @Test
    void snapsToNearestDiscoveredStructureWithinRadius() {
        BlockPos s1 = new BlockPos(100, 64, 100);
        BlockPos s2 = new BlockPos(180, 64, 100);

        double s1Px = AtlasMapMath.worldToPixel(100, (byte) 1, s1.getX());
        double s1Pz = AtlasMapMath.worldToPixel(100, (byte) 1, s1.getZ());

        // Click 3 pixels away from s1 -> snaps to s1
        BlockPos snapped = AtlasMapMath.findNearestTargetAtPixel(List.of(s1, s2), 100, 100, (byte) 1, s1Px + 3.0, s1Pz, 6.0);
        assertEquals(s1, snapped);

        // Click far away -> does not snap
        BlockPos missed = AtlasMapMath.findNearestTargetAtPixel(List.of(s1, s2), 100, 100, (byte) 1, 10.0, 10.0, 6.0);
        assertNull(missed);
    }

    @Test
    void withinMapBoundsCheck() {
        assertTrue(AtlasMapMath.isWithinMap(0.0, 0.0));
        assertTrue(AtlasMapMath.isWithinMap(127.9, 64.0));
        assertFalse(AtlasMapMath.isWithinMap(-0.1, 64.0));
        assertFalse(AtlasMapMath.isWithinMap(128.0, 64.0));
    }

    @Test
    void checksHorizontalVisitedRadiusIgnoringHeightAndWithoutOverflow() {
        BlockPos structureCenter = new BlockPos(100, -20, 200);
        // Directly above on surface still counts as visited horizontally
        assertTrue(AtlasMapMath.isWithinHorizontalRadius(new BlockPos(100, 120, 200), structureCenter, 20));
        assertTrue(AtlasMapMath.isWithinHorizontalRadius(new BlockPos(112, 64, 216), structureCenter, 20)); // exact 3-4-5: 12^2 + 16^2 = 400
        assertFalse(AtlasMapMath.isWithinHorizontalRadius(new BlockPos(121, 64, 200), structureCenter, 20));
        assertFalse(AtlasMapMath.isWithinHorizontalRadius(new BlockPos(1_000_000, 64, -1_000_000), structureCenter, 20));
    }
}
