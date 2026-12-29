package com.spectrumcartography.portal;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import java.util.OptionalInt;

/**
 * Finds safe, solid-ground placement spots for outgoing portals (in front of the caster,
 * inspired by Waystones' Portal Scroll) and safe landing positions at distant map targets.
 */
public final class SafeLandingFinder {
    private SafeLandingFinder() {
    }

    /**
     * Finds a clear solid-ground position ~2.2 blocks in front of the player,
     * falling back to closer spots or the player's feet if obstructed.
     */
    public static Vec3 findPortalSpawnInFrontOf(ServerLevel level, Player player) {
        float yawRad = player.getYRot() * Mth.DEG_TO_RAD;
        double forwardX = -Mth.sin(yawRad);
        double forwardZ = Mth.cos(yawRad);

        double[] distances = {2.4, 1.8, 3.0, 1.2};
        int baseY = Mth.floor(player.getY());

        for (double dist : distances) {
            int bx = Mth.floor(player.getX() + forwardX * dist);
            int bz = Mth.floor(player.getZ() + forwardZ * dist);
            for (int dy = 0; dy <= 3; dy++) {
                BlockPos up = new BlockPos(bx, baseY + dy, bz);
                if (isSafeStandingSpot(level, up)) {
                    return new Vec3(bx + 0.5, up.getY(), bz + 0.5);
                }
                if (dy > 0) {
                    BlockPos down = new BlockPos(bx, baseY - dy, bz);
                    if (isSafeStandingSpot(level, down)) {
                        return new Vec3(bx + 0.5, down.getY(), bz + 0.5);
                    }
                }
            }
        }

        // Fallback: directly in front at player's feet level
        return new Vec3(player.getX() + forwardX * 1.4, player.getY(), player.getZ() + forwardZ * 1.4);
    }

    /**
     * Loads the destination chunk and resolves a safe landing spot near (targetX, targetZ).
     */
    public static Vec3 findSafeDestination(ServerLevel level, int targetX, OptionalInt knownY, int targetZ) {
        // Ensure chunk is loaded so heightmap & block states are accurate
        level.getChunk(SectionPos.blockToSectionCoord(targetX), SectionPos.blockToSectionCoord(targetZ));

        boolean hasCeiling = level.dimensionType().hasCeiling();
        if (hasCeiling) {
            return findSafeInCeilingDimension(level, targetX, knownY.orElse(96), targetZ);
        }

        // 1. Search within a tight radius (avoiding loading unnecessary surrounding chunks)
        Vec3 drySpot = spiralSearchDrySurface(level, targetX, targetZ, 5);
        if (drySpot != null) {
            return drySpot;
        }

        // 2. If the area is all ocean (e.g., Ocean Monument), place safely at water surface
        int surfaceY = level.getHeight(Heightmap.Types.WORLD_SURFACE, targetX, targetZ);
        if (surfaceY > level.getMinBuildHeight() + 1) {
            BlockPos waterCheck = new BlockPos(targetX, surfaceY - 1, targetZ);
            if (level.getFluidState(waterCheck).is(FluidTags.WATER)) {
                return new Vec3(targetX + 0.5, surfaceY + 0.1, targetZ + 0.5);
            }
        }

        // 3. Fallback: safe motion-blocking height or known Y (avoids Y=2 void drops in The End)
        int motionY = level.getHeight(Heightmap.Types.MOTION_BLOCKING, targetX, targetZ);
        int fallbackY;
        if (motionY <= level.getMinBuildHeight() && knownY.isPresent()) {
            fallbackY = Mth.clamp(knownY.getAsInt(), level.getMinBuildHeight() + 2, level.getMaxBuildHeight() - 2);
        } else {
            fallbackY = Math.max(level.getMinBuildHeight() + 2, motionY);
        }
        return new Vec3(targetX + 0.5, fallbackY, targetZ + 0.5);
    }

    private static Vec3 spiralSearchDrySurface(ServerLevel level, int originX, int originZ, int maxRadius) {
        for (int r = 0; r <= maxRadius; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (r > 0 && Math.abs(dx) != r && Math.abs(dz) != r) {
                        continue;
                    }
                    int x = originX + dx;
                    int z = originZ + dz;
                    level.getChunk(SectionPos.blockToSectionCoord(x), SectionPos.blockToSectionCoord(z));
                    int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
                    BlockPos candidate = new BlockPos(x, y, z);
                    if (isSafeStandingSpot(level, candidate)) {
                        return new Vec3(x + 0.5, y, z + 0.5);
                    }
                }
            }
        }
        return null;
    }

    private static Vec3 findSafeInCeilingDimension(ServerLevel level, int originX, int preferredY, int originZ) {
        int minY = level.getMinBuildHeight() + 4;
        int maxY = Math.min(level.getMaxBuildHeight() - 4, 122);
        int startY = Mth.clamp(preferredY, minY, maxY);

        for (int r = 0; r <= 8; r += 2) {
            for (int dx = -r; dx <= r; dx += (r == 0 ? 1 : r)) {
                for (int dz = -r; dz <= r; dz += (r == 0 ? 1 : r)) {
                    int x = originX + dx;
                    int z = originZ + dz;
                    level.getChunk(SectionPos.blockToSectionCoord(x), SectionPos.blockToSectionCoord(z));
                    for (int dy = 0; dy <= (maxY - minY); dy++) {
                        int upY = startY + dy;
                        if (upY <= maxY && isSafeStandingSpot(level, new BlockPos(x, upY, z))) {
                            return new Vec3(x + 0.5, upY, z + 0.5);
                        }
                        int downY = startY - dy;
                        if (dy > 0 && downY >= minY && isSafeStandingSpot(level, new BlockPos(x, downY, z))) {
                            return new Vec3(x + 0.5, downY, z + 0.5);
                        }
                    }
                }
            }
        }

        return new Vec3(originX + 0.5, startY, originZ + 0.5);
    }

    public static boolean isSafeStandingSpot(ServerLevel level, BlockPos feetPos) {
        if (feetPos.getY() <= level.getMinBuildHeight() + 1 || feetPos.getY() >= level.getMaxBuildHeight() - 2) {
            return false;
        }
        BlockPos below = feetPos.below();
        BlockPos head = feetPos.above();

        BlockState floorState = level.getBlockState(below);
        BlockState feetState = level.getBlockState(feetPos);
        BlockState headState = level.getBlockState(head);

        if (floorState.isAir() || !floorState.getFluidState().isEmpty() || isHazardous(floorState)) {
            return false;
        }
        if (!floorState.blocksMotion()) {
            return false;
        }
        if (feetState.blocksMotion() || !feetState.getFluidState().isEmpty() || isHazardous(feetState)) {
            return false;
        }
        if (headState.blocksMotion() || !headState.getFluidState().isEmpty() || isHazardous(headState)) {
            return false;
        }
        return true;
    }

    private static boolean isHazardous(BlockState state) {
        return state.is(Blocks.LAVA)
                || state.is(Blocks.FIRE)
                || state.is(Blocks.SOUL_FIRE)
                || state.is(Blocks.MAGMA_BLOCK)
                || state.is(Blocks.CACTUS)
                || state.is(Blocks.SWEET_BERRY_BUSH)
                || state.is(Blocks.POWDER_SNOW)
                || state.is(Blocks.CAMPFIRE)
                || state.is(Blocks.SOUL_CAMPFIRE);
    }
}
