package com.spectrumcartography.atlas;

import net.minecraft.core.BlockPos;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Pure coordinate conversion math between Artisan's Atlas 128x128 map pixels and world (X, Z) coordinates.
 */
public final class AtlasMapMath {
    public static final int MAP_SIZE = 128;

    private AtlasMapMath() {
    }

    public static int blocksPerPixel(byte scale) {
        return 1 << Math.max(0, Math.min(4, scale));
    }

    /**
     * Converts a 0..127 map pixel coordinate into the corresponding world block coordinate
     * matching ArtisansAtlasItem.updateColor's sampling formula.
     */
    public static int pixelToWorld(int centerCoord, byte scale, int pixel) {
        int clampedPixel = Math.max(0, Math.min(MAP_SIZE - 1, pixel));
        int sampleSize = blocksPerPixel(scale);
        int base = ((centerCoord >> scale) + clampedPixel - 64) * sampleSize;
        return base + sampleSize / 2;
    }

    /**
     * Converts a world coordinate into floating-point map pixel coordinates (0..128),
     * which may lie outside [0, 128) if the point is beyond the visible map area.
     */
    public static double worldToPixel(int centerCoord, byte scale, double worldCoord) {
        int sampleSize = blocksPerPixel(scale);
        return (worldCoord - centerCoord) / (double) sampleSize + 64.0;
    }

    public static boolean isWithinMap(double pixelX, double pixelZ) {
        return pixelX >= 0.0 && pixelX < MAP_SIZE && pixelZ >= 0.0 && pixelZ < MAP_SIZE;
    }

    /**
     * Checks horizontal (X/Z) distance using long arithmetic to avoid integer overflow.
     */
    public static boolean isWithinHorizontalRadius(BlockPos a, BlockPos b, int radiusBlocks) {
        long dx = (long) a.getX() - b.getX();
        long dz = (long) a.getZ() - b.getZ();
        long r = radiusBlocks;
        return dx * dx + dz * dz <= r * r;
    }

    public static double clampPixel(double pixel) {
        return Math.max(2.0, Math.min(MAP_SIZE - 3.0, pixel));
    }

    /**
     * Finds the nearest discovered structure target whose projected position on the 128x128 map
     * lies within {@code snapRadiusPixels} of the clicked pixel.
     */
    @Nullable
    public static BlockPos findNearestTargetAtPixel(
            List<BlockPos> targets,
            int centerX,
            int centerZ,
            byte scale,
            double clickPixelX,
            double clickPixelZ,
            double snapRadiusPixels
    ) {
        BlockPos best = null;
        double bestDistSq = snapRadiusPixels * snapRadiusPixels;
        for (BlockPos target : targets) {
            double px = clampPixel(worldToPixel(centerX, scale, target.getX()));
            double pz = clampPixel(worldToPixel(centerZ, scale, target.getZ()));
            double dx = px - clickPixelX;
            double dz = pz - clickPixelZ;
            double distSq = dx * dx + dz * dz;
            if (distSq <= bestDistSq) {
                bestDistSq = distSq;
                best = target;
            }
        }
        return best;
    }
}
