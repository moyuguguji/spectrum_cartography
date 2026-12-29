package com.spectrumcartography.mixin;

import com.spectrumcartography.atlas.AtlasMarkedPoint;
import com.spectrumcartography.atlas.AtlasUpgradeHelper;
import com.spectrumcartography.atlas.ArtisansAtlasStateAccess;
import de.dafuqs.spectrum.items.map.ArtisansAtlasItem;
import de.dafuqs.spectrum.items.map.ArtisansAtlasState;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

@Mixin(value = ArtisansAtlasItem.class, remap = false)
public abstract class ArtisansAtlasItemMixin {
    /**
     * Preserves an Artisan's Atlas upgraded display scale, search radius, and previously explored
     * terrain whenever the player re-locates / binds a new structure or resets the atlas.
     */
    @Inject(method = "createAndSetState", at = @At("HEAD"), cancellable = true)
    private static void spectrumCartography$preserveUpgradedState(
            ItemStack stack,
            ServerLevel world,
            int centerX,
            int centerZ,
            @Nullable StructureStart target,
            @Nullable ResourceLocation targetId,
            CallbackInfo ci
    ) {
        int upgradeLevel = AtlasUpgradeHelper.getUpgradeLevel(stack);
        MapItemSavedData previousData = ArtisansAtlasItem.getSavedData(stack, world);
        ArtisansAtlasState previousAtlas = previousData instanceof ArtisansAtlasState a ? a : null;

        // If the atlas is upgraded OR already has explored terrain, preserve both scale and terrain
        if (upgradeLevel <= 0 && previousAtlas == null) {
            return;
        }

        byte scale = AtlasUpgradeHelper.scaleForLevel(upgradeLevel);
        int searchRadius = AtlasUpgradeHelper.searchRadiusChunksForLevel(upgradeLevel);

        ArtisansAtlasState state = new ArtisansAtlasState(centerX, centerZ, scale, true, true, false, world.dimension());
        if (state instanceof ArtisansAtlasStateAccess access) {
            access.spectrumCartography$setSearchRadiusChunks(searchRadius);
            if (previousAtlas instanceof ArtisansAtlasStateAccess prevAccess
                    && previousAtlas.dimension.equals(world.dimension())
                    && targetId != null
                    && targetId.equals(previousAtlas.getTargetId())) {
                for (BlockPos visited : prevAccess.spectrumCartography$getVisitedTargets()) {
                    access.spectrumCartography$markTargetVisited(visited);
                }
            }
        }
        if (previousAtlas != null) {
            AtlasUpgradeHelper.copyExploredColors(previousAtlas, state);
            previousAtlas.cancelLocator();
        }

        MapId id = world.getFreeMapId();
        state.setTargetId(targetId);
        if (targetId != null) {
            state.startLocator(world);
            if (target != null) {
                state.addTarget(world, target.getBoundingBox().getCenter());
            }
        } else {
            state.cancelLocator();
        }

        world.setMapData(id, state);
        stack.set(DataComponents.MAP_ID, id);
        ci.cancel();
    }

    /**
     * Guards against anything reverting an upgraded Artisan's Atlas back to a smaller scale.
     */
    @Inject(method = "inventoryTick", at = @At("HEAD"))
    private void spectrumCartography$ensureConsistentUpgradedScale(
            ItemStack stack,
            Level world,
            Entity entity,
            int slot,
            boolean selected,
            CallbackInfo ci
    ) {
        if (!world.isClientSide() && world instanceof ServerLevel serverLevel) {
            AtlasUpgradeHelper.ensureUpgradedStateConsistency(stack, serverLevel, entity.blockPosition());
        }
    }

    /**
     * Replaces Spectrum's synchronous world.getChunk(cx, cz) in updateColor with non-blocking
     * getChunkNow(cx, cz) plus capped 2x2 sub-sampling for upgraded scales.
     * Never preloads or generates unloaded chunks; unexplored areas stay clean vanilla parchment.
     */
    @Inject(method = "updateColor", at = @At("HEAD"), cancellable = true)
    private void spectrumCartography$fastNonBlockingUpdateColor(
            Level world,
            ArtisansAtlasState state,
            int deltaX,
            int deltaZ,
            int x,
            int z,
            double previousHeight,
            CallbackInfoReturnable<Double> cir
    ) {
        int sampleSize = 1 << state.scale;
        int blockX = ((state.getDisplayedCenter().getX() >> state.scale) + deltaX + x - 64) * sampleSize;
        int blockZ = ((state.getDisplayedCenter().getZ() >> state.scale) + deltaZ + z - 64) * sampleSize;

        LevelChunk chunk = world.getChunkSource().getChunkNow(
                SectionPos.blockToSectionCoord(blockX),
                SectionPos.blockToSectionCoord(blockZ)
        );
        if (chunk == null || chunk.isEmpty()) {
            // When scrolling exposes new unloaded border strips, clear to parchment (0) instead of smearing
            if (state.getDisplayDelta() != null && (deltaX != 0 || deltaZ != 0)) {
                state.setColor(x, z, (byte) 0);
            }
            cir.setReturnValue(previousHeight);
            return;
        }

        int stride = Math.max(1, sampleSize >> 1);
        int samplesPerAxis = Math.max(1, sampleSize / stride);
        int sampleCount = samplesPerAxis * samplesPerAxis;

        int[] multiset = new int[64];
        int fluidDepth = 0;
        double height;

        if (world.dimensionType().hasCeiling()) {
            int hash = blockX + blockZ * 231871;
            hash = hash * hash * 31287121 + hash * 11;
            if ((hash >> 20 & 1) == 0) {
                multiset[Blocks.DIRT.defaultBlockState().getMapColor(world, BlockPos.ZERO).id] += 10;
            } else {
                multiset[Blocks.STONE.defaultBlockState().getMapColor(world, BlockPos.ZERO).id] += 100;
            }
            height = 100.0;
        } else {
            height = 0.0;
            int bottomY = world.getMinBuildHeight();
            BlockPos.MutableBlockPos samplePos = new BlockPos.MutableBlockPos();
            BlockPos.MutableBlockPos fluidPos = new BlockPos.MutableBlockPos();

            for (int sx = 0; sx < samplesPerAxis; sx++) {
                int posX = blockX + sx * stride;
                for (int sz = 0; sz < samplesPerAxis; sz++) {
                    int posZ = blockZ + sz * stride;
                    samplePos.set(posX, 0, posZ);
                    int sampleY = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, posX, posZ) + 1;
                    MapColor mapColor;
                    if (sampleY <= bottomY + 1) {
                        mapColor = Blocks.BEDROCK.defaultBlockState().getMapColor(world, samplePos);
                    } else {
                        BlockState blockState;
                        do {
                            samplePos.setY(--sampleY);
                            blockState = chunk.getBlockState(samplePos);
                            mapColor = blockState.getMapColor(world, samplePos);
                        } while (mapColor == MapColor.NONE && sampleY > bottomY);

                        if (sampleY > bottomY && !blockState.getFluidState().isEmpty()) {
                            int fluidY = sampleY - 1;
                            fluidPos.set(samplePos);
                            BlockState fluidBlockState;
                            do {
                                fluidPos.setY(fluidY--);
                                fluidBlockState = chunk.getBlockState(fluidPos);
                            } while (fluidY > bottomY && !fluidBlockState.getFluidState().isEmpty());

                            fluidDepth += sampleY - 1 - fluidY;
                            FluidState fluidState = blockState.getFluidState();
                            blockState = !fluidState.isEmpty() && !blockState.isFaceSturdy(world, samplePos, Direction.UP)
                                    ? fluidState.createLegacyBlock()
                                    : blockState;
                            mapColor = blockState.getMapColor(world, samplePos);
                        }
                    }

                    state.checkBanners(world, posX, posZ);
                    height += sampleY;
                    multiset[mapColor.id]++;
                }
            }

            height /= sampleCount;
            fluidDepth /= sampleCount;
        }

        int maxCount = 0;
        MapColor color = MapColor.NONE;
        for (int i = 0; i < multiset.length; i++) {
            if (multiset[i] > maxCount) {
                maxCount = multiset[i];
                color = MapColor.byId(i);
            }
        }

        int odd = ((blockX ^ blockZ) / sampleSize) & 1;
        MapColor.Brightness brightness;
        if (color == MapColor.WATER) {
            double depth = fluidDepth * 0.1 + odd * 0.2;
            if (depth < 0.5) {
                brightness = MapColor.Brightness.HIGH;
            } else if (depth > 0.9) {
                brightness = MapColor.Brightness.LOW;
            } else {
                brightness = MapColor.Brightness.NORMAL;
            }
        } else {
            double f = (height - previousHeight) * 4.0 / (sampleSize + 4.0) + (odd - 0.5) * 0.4;
            if (f > 0.6) {
                brightness = MapColor.Brightness.HIGH;
            } else if (f < -0.6) {
                brightness = MapColor.Brightness.LOW;
            } else {
                brightness = MapColor.Brightness.NORMAL;
            }
        }

        state.setColor(x, z, color.getPackedId(brightness));
        cir.setReturnValue(height);
    }

    /**
     * Non-blocking, sub-sampled counterpart for getHeight so unloaded chunks are never force-generated.
     */
    @Inject(method = "getHeight", at = @At("HEAD"), cancellable = true)
    private void spectrumCartography$fastNonBlockingGetHeight(
            Level world,
            ArtisansAtlasState state,
            int deltaX,
            int deltaZ,
            int x,
            int z,
            CallbackInfoReturnable<Double> cir
    ) {
        int sampleSize = 1 << state.scale;
        int blockX = ((state.getDisplayedCenter().getX() >> state.scale) + deltaX + x - 64) * sampleSize;
        int blockZ = ((state.getDisplayedCenter().getZ() >> state.scale) + deltaZ + z - 64) * sampleSize;

        LevelChunk chunk = world.getChunkSource().getChunkNow(
                SectionPos.blockToSectionCoord(blockX),
                SectionPos.blockToSectionCoord(blockZ)
        );
        if (chunk == null || chunk.isEmpty()) {
            cir.setReturnValue(0.0);
            return;
        }

        if (world.dimensionType().hasCeiling()) {
            cir.setReturnValue(100.0);
            return;
        }

        int stride = Math.max(1, sampleSize >> 1);
        int samplesPerAxis = Math.max(1, sampleSize / stride);
        int sampleCount = samplesPerAxis * samplesPerAxis;
        int bottomY = world.getMinBuildHeight();
        BlockPos.MutableBlockPos samplePos = new BlockPos.MutableBlockPos();
        double height = 0.0;

        for (int sx = 0; sx < samplesPerAxis; sx++) {
            int posX = blockX + sx * stride;
            for (int sz = 0; sz < samplesPerAxis; sz++) {
                int posZ = blockZ + sz * stride;
                samplePos.set(posX, 0, posZ);
                int sampleY = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, posX, posZ) + 1;
                if (sampleY > bottomY + 1) {
                    BlockState blockState;
                    do {
                        samplePos.setY(--sampleY);
                        blockState = chunk.getBlockState(samplePos);
                    } while (blockState.getMapColor(world, samplePos) == MapColor.NONE && sampleY > bottomY);
                }
                height += sampleY;
            }
        }

        cir.setReturnValue(height / sampleCount);
    }

    @Inject(method = "appendHoverText", at = @At("TAIL"))
    private void spectrumCartography$appendTooltip(
            ItemStack stack,
            Item.TooltipContext context,
            List<Component> tooltip,
            TooltipFlag type,
            CallbackInfo ci
    ) {
        int upgradeLevel = AtlasUpgradeHelper.getUpgradeLevel(stack);
        if (upgradeLevel > 0) {
            int searchChunks = AtlasUpgradeHelper.searchRadiusChunksForLevel(upgradeLevel);
            int searchBlocks = AtlasUpgradeHelper.searchRadiusBlocksForLevel(upgradeLevel);
            tooltip.add(Component.translatable(
                    "tooltip.spectrum_cartography.atlas.upgrade_level",
                    upgradeLevel,
                    AtlasUpgradeHelper.MAX_UPGRADE_LEVEL
            ).withStyle(ChatFormatting.AQUA));
            tooltip.add(Component.translatable(
                    "tooltip.spectrum_cartography.atlas.search_range",
                    searchChunks, searchBlocks
            ).withStyle(ChatFormatting.GRAY));
        }

        AtlasMarkedPoint marked = AtlasUpgradeHelper.getMarkedPoint(stack);
        if (marked != null) {
            tooltip.add(Component.translatable(
                    "tooltip.spectrum_cartography.atlas.marked_point",
                    marked.displayName(),
                    marked.pos().getX(),
                    marked.pos().getZ()
            ).withStyle(ChatFormatting.LIGHT_PURPLE));
        }
    }
}
