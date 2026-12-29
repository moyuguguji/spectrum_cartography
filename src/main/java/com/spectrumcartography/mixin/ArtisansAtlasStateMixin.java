package com.spectrumcartography.mixin;

import com.spectrumcartography.atlas.AsyncAreaStructureScanner;
import com.spectrumcartography.atlas.AtlasMapMath;
import com.spectrumcartography.atlas.AtlasMarkedPoint;
import com.spectrumcartography.atlas.AtlasUpgradeHelper;
import com.spectrumcartography.atlas.ArtisansAtlasStateAccess;
import com.spectrumcartography.atlas.StructureLocatorRadiusAccess;
import com.spectrumcartography.registry.ModMapDecorations;
import de.dafuqs.spectrum.items.map.ArtisansAtlasState;
import de.dafuqs.spectrum.items.map.StructureLocatorAsync;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.saveddata.maps.MapDecorationType;
import net.minecraft.world.level.saveddata.maps.MapDecorationTypes;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Mixin(value = ArtisansAtlasState.class, remap = false)
public abstract class ArtisansAtlasStateMixin implements ArtisansAtlasStateAccess {
    @Unique
    private static final String TAG_SEARCH_RADIUS = "scSearchRadius";

    @Unique
    private static final String TAG_VISITED_TARGETS = "scVisitedTargets";

    @Unique
    private static final int VISITED_TRIGGER_RADIUS_BLOCKS = 20;

    @Unique
    private int spectrumCartography$searchRadiusChunks = AtlasUpgradeHelper.BASE_SEARCH_RADIUS_CHUNKS;

    @Unique
    private Set<BlockPos> spectrumCartography$visitedTargets = ConcurrentHashMap.newKeySet();

    @Shadow
    private BlockPos displayedCenter;

    @Shadow
    private Set<BlockPos> targets;

    @Shadow
    @Nullable
    private StructureLocatorAsync locator;

    @Shadow
    public abstract void addTarget(LevelAccessor world, BlockPos pos);

    @Shadow
    public abstract void addDecoration(
            Holder<MapDecorationType> type,
            @Nullable LevelAccessor world,
            String key,
            double x,
            double z,
            double rotation,
            @Nullable Component text
    );

    @Inject(
            method = "<init>(DDBZZZLnet/minecraft/resources/ResourceKey;)V",
            at = @At("TAIL")
    )
    private void spectrumCartography$makeTargetsConcurrentFresh(
            double centerX,
            double centerZ,
            byte scale,
            boolean showIcons,
            boolean unlimitedTracking,
            boolean locked,
            ResourceKey<Level> dimension,
            CallbackInfo ci
    ) {
        Set<BlockPos> concurrent = ConcurrentHashMap.newKeySet();
        concurrent.addAll(this.targets);
        this.targets = concurrent;
    }

    @Inject(
            method = "<init>(DDBZZZLnet/minecraft/resources/ResourceKey;Lnet/minecraft/nbt/CompoundTag;)V",
            at = @At("TAIL")
    )
    private void spectrumCartography$loadExtraNbt(
            double centerX,
            double centerZ,
            byte scale,
            boolean showIcons,
            boolean unlimitedTracking,
            boolean locked,
            ResourceKey<Level> dimension,
            CompoundTag nbt,
            CallbackInfo ci
    ) {
        Set<BlockPos> concurrent = ConcurrentHashMap.newKeySet();
        concurrent.addAll(this.targets);
        this.targets = concurrent;

        if (nbt.contains(TAG_SEARCH_RADIUS, 99)) {
            this.spectrumCartography$searchRadiusChunks = Math.max(
                    AtlasUpgradeHelper.BASE_SEARCH_RADIUS_CHUNKS,
                    nbt.getInt(TAG_SEARCH_RADIUS)
            );
        } else {
            int inferredLevel = Math.max(0, scale - AtlasUpgradeHelper.BASE_SCALE);
            this.spectrumCartography$searchRadiusChunks = AtlasUpgradeHelper.searchRadiusChunksForLevel(inferredLevel);
        }

        if (nbt.contains(TAG_VISITED_TARGETS, Tag.TAG_LIST)) {
            ListTag visitedList = nbt.getList(TAG_VISITED_TARGETS, Tag.TAG_COMPOUND);
            for (int i = 0; i < visitedList.size(); i++) {
                NbtUtils.readBlockPos(visitedList.getCompound(i), "pos")
                        .ifPresent(this.spectrumCartography$visitedTargets::add);
            }
        }
    }

    @Inject(method = "save", at = @At("RETURN"))
    private void spectrumCartography$saveExtraNbt(CompoundTag nbt, HolderLookup.Provider lookup, CallbackInfoReturnable<CompoundTag> cir) {
        CompoundTag result = cir.getReturnValue();
        if (result != null) {
            result.putInt(TAG_SEARCH_RADIUS, this.spectrumCartography$searchRadiusChunks);
            if (!this.spectrumCartography$visitedTargets.isEmpty()) {
                ListTag visitedList = new ListTag();
                for (BlockPos pos : this.spectrumCartography$visitedTargets) {
                    CompoundTag entry = new CompoundTag();
                    entry.put("pos", NbtUtils.writeBlockPos(pos));
                    visitedList.add(entry);
                }
                result.put(TAG_VISITED_TARGETS, visitedList);
            }
        }
    }

    @Inject(method = "startLocator", at = @At("TAIL"))
    private void spectrumCartography$applyLocatorRadius(ServerLevel world, CallbackInfo ci) {
        if (this.locator instanceof StructureLocatorRadiusAccess access) {
            access.spectrumCartography$setSearchRadius(this.spectrumCartography$searchRadiusChunks);
        }
        if (this.locator != null && this.displayedCenter != null) {
            this.locator.ping(this.displayedCenter, this::addTarget);
        }
    }

    @Inject(method = "cancelLocator", at = @At("HEAD"))
    private void spectrumCartography$cancelActiveLocator(CallbackInfo ci) {
        if (this.locator instanceof StructureLocatorRadiusAccess access) {
            access.spectrumCartography$cancelActiveScan();
        }
    }

    @Inject(method = "addTarget", at = @At("HEAD"), cancellable = true)
    private void spectrumCartography$deduplicateTarget(LevelAccessor world, BlockPos pos, CallbackInfo ci) {
        if (pos != null && AsyncAreaStructureScanner.isNearAny(this.targets, pos, AsyncAreaStructureScanner.DEDUP_BLOCK_RADIUS)) {
            ci.cancel();
        }
    }

    @Inject(method = "updateDimension", at = @At("HEAD"))
    private void spectrumCartography$cancelLocatorOnDimensionChange(ResourceKey<Level> dimension, CallbackInfo ci) {
        MapItemSavedData self = (MapItemSavedData) (Object) this;
        if (!self.dimension.equals(dimension) && this.locator instanceof StructureLocatorRadiusAccess access) {
            access.spectrumCartography$cancelActiveScan();
        }
    }

    @Inject(method = "updateDimension", at = @At("TAIL"))
    private void spectrumCartography$clearVisitedOnDimensionChange(ResourceKey<Level> dimension, CallbackInfo ci) {
        if (this.targets.isEmpty() && !this.spectrumCartography$visitedTargets.isEmpty()) {
            this.spectrumCartography$visitedTargets.clear();
        }
    }

    @Inject(method = "tickCarriedBy", at = @At("TAIL"))
    private void spectrumCartography$addOverlaysAndTrackVisited(Player player, ItemStack stack, CallbackInfo ci) {
        MapItemSavedData self = (MapItemSavedData) (Object) this;
        boolean sameDim = self.dimension.equals(player.level().dimension());
        BlockPos playerPos = player.blockPosition();

        // Mark discovered structure targets as visited once player enters within 20 blocks (horizontal)
        // and overlay a crisp green checkmark decoration on top of their red triangle marker
        for (BlockPos target : this.targets) {
            if (target == null) {
                continue;
            }
            if (sameDim
                    && !this.spectrumCartography$visitedTargets.contains(target)
                    && AtlasMapMath.isWithinHorizontalRadius(playerPos, target, VISITED_TRIGGER_RADIUS_BLOCKS)) {
                this.spectrumCartography$visitedTargets.add(target.immutable());
                self.setDirty();
            }
            if (this.spectrumCartography$visitedTargets.contains(target)) {
                String key = "sc-visited-" + target.getX() + "-" + target.getY() + "-" + target.getZ();
                this.addDecoration(
                        ModMapDecorations.VISITED_CHECK,
                        player.level(),
                        key,
                        target.getX(),
                        target.getZ(),
                        0.0,
                        null
                );
            }
        }

        AtlasMarkedPoint marked = AtlasUpgradeHelper.getMarkedPoint(stack);
        if (marked != null && marked.dimension().equals(self.dimension.location())) {
            Component label = marked.name().isEmpty() ? null : Component.literal(marked.name());
            this.addDecoration(
                    MapDecorationTypes.RED_X,
                    player.level(),
                    "sc-marked-point",
                    marked.pos().getX() + 0.5,
                    marked.pos().getZ() + 0.5,
                    180.0,
                    label
            );
        }
    }

    @Override
    public int spectrumCartography$getSearchRadiusChunks() {
        return this.spectrumCartography$searchRadiusChunks;
    }

    @Override
    public void spectrumCartography$setSearchRadiusChunks(int radiusChunks) {
        this.spectrumCartography$searchRadiusChunks = Math.max(AtlasUpgradeHelper.BASE_SEARCH_RADIUS_CHUNKS, radiusChunks);
        if (this.locator instanceof StructureLocatorRadiusAccess access) {
            access.spectrumCartography$setSearchRadius(this.spectrumCartography$searchRadiusChunks);
        }
        ((MapItemSavedData) (Object) this).setDirty();
    }

    @Override
    public Set<BlockPos> spectrumCartography$getTargets() {
        return Collections.unmodifiableSet(this.targets);
    }

    @Override
    public Set<BlockPos> spectrumCartography$getVisitedTargets() {
        return Collections.unmodifiableSet(this.spectrumCartography$visitedTargets);
    }

    @Override
    public void spectrumCartography$markTargetVisited(BlockPos pos) {
        if (pos != null && this.spectrumCartography$visitedTargets.add(pos.immutable())) {
            ((MapItemSavedData) (Object) this).setDirty();
        }
    }

    @Override
    public void spectrumCartography$pingLocatorNow(BlockPos center) {
        if (this.locator != null) {
            this.locator.ping(center, this::addTarget);
        }
    }
}
