package com.spectrumcartography;

import com.spectrumcartography.compat.embersatlas.EmbersAtlasBridge;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EmbersAtlasBridgeTest {
    @Test
    void sanitizesWaypointNamesToEmbersAtlasLimits() {
        assertEquals("Atlas (120, -45)", EmbersAtlasBridge.sanitizeWaypointName("", 120, -45));
        assertEquals("Atlas (120, -45)", EmbersAtlasBridge.sanitizeWaypointName("   ", 120, -45));
        assertEquals("Atlas (120, -45)", EmbersAtlasBridge.sanitizeWaypointName(null, 120, -45));
        assertEquals("Topaz Geode", EmbersAtlasBridge.sanitizeWaypointName("  Topaz Geode  ", 0, 0));

        String longName = "A".repeat(80);
        String sanitized = EmbersAtlasBridge.sanitizeWaypointName(longName, 0, 0);
        assertTrue(sanitized.length() <= EmbersAtlasBridge.MAX_WAYPOINT_NAME_LENGTH);
        assertEquals(64, sanitized.length());
    }

    @Test
    void stripsAlphaFromRgb() {
        assertEquals(0x9B30FF, EmbersAtlasBridge.sanitizeRgb(0xFF9B30FF));
        assertEquals(0x123456, EmbersAtlasBridge.sanitizeRgb(0xAA123456));
    }
}
