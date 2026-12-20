package com.spectrumcartography;

import com.spectrumcartography.portal.InkPortalEntity;
import com.spectrumcartography.portal.MapTargetResolver;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MapTargetResolverTest {
    @Test
    void computesHorizontalDistanceAndPurpleInkCost() {
        double dist = MapTargetResolver.horizontalDistance(0.0, 0.0, 300.0, 400.0);
        assertEquals(500.0, dist, 1e-6);
        assertEquals(5000L, MapTargetResolver.calculatePurpleInkCost(dist));

        // Zero / very small / invalid distances respect minimum cost floor
        assertEquals(MapTargetResolver.MIN_INK_COST, MapTargetResolver.calculatePurpleInkCost(0.0));
        assertEquals(MapTargetResolver.MIN_INK_COST, MapTargetResolver.calculatePurpleInkCost(0.4));
        assertEquals(MapTargetResolver.MIN_INK_COST, MapTargetResolver.calculatePurpleInkCost(-10.0));
        assertEquals(MapTargetResolver.MIN_INK_COST, MapTargetResolver.calculatePurpleInkCost(Double.NaN));

        // Rounding check
        assertEquals(1230L, MapTargetResolver.calculatePurpleInkCost(123.4));
        assertEquals(1240L, MapTargetResolver.calculatePurpleInkCost(123.6));
    }

    @Test
    void portalDurationsMatchSpec() {
        assertEquals(2 * 60 * 20, InkPortalEntity.OUTGOING_DURATION_TICKS);
        assertEquals(10 * 60 * 20, InkPortalEntity.RETURN_DURATION_TICKS);
    }
}
