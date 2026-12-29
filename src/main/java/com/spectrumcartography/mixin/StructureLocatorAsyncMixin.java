package com.spectrumcartography.mixin;

import com.spectrumcartography.atlas.AsyncAreaStructureScanner;
import com.spectrumcartography.atlas.AtlasUpgradeHelper;
import com.spectrumcartography.atlas.StructureLocatorRadiusAccess;
import de.dafuqs.spectrum.items.map.StructureLocatorAsync;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.levelgen.structure.Structure;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;

/**
 * Replaces Spectrum's single-target, chunk-generating findNearestMapStructure call
 * with AsyncAreaStructureScanner: discovers ALL matching structures across the full
 * map/search range asynchronously without loading or generating any chunks.
 */
@Mixin(value = StructureLocatorAsync.class, remap = false)
public abstract class StructureLocatorAsyncMixin implements StructureLocatorRadiusAccess {
    @Shadow
    @Final
    private ServerLevel world;

    @Shadow
    @Final
    private Optional<HolderSet<Structure>> structures;

    @Shadow
    @Final
    private AtomicBoolean pinging;

    @Unique
    private int spectrumCartography$searchRadius = AtlasUpgradeHelper.BASE_SEARCH_RADIUS_CHUNKS;

    @Unique
    private boolean spectrumCartography$hasScanned = false;

    @Unique
    private int spectrumCartography$lastChunkX = 0;

    @Unique
    private int spectrumCartography$lastChunkZ = 0;

    @Unique
    private int spectrumCartography$lastRadius = 0;

    @Unique
    private volatile AtomicBoolean spectrumCartography$activeCancel = new AtomicBoolean(false);

    @Override
    public int spectrumCartography$getSearchRadius() {
        return this.spectrumCartography$searchRadius;
    }

    @Override
    public void spectrumCartography$setSearchRadius(int radiusChunks) {
        int clamped = Math.max(AtlasUpgradeHelper.BASE_SEARCH_RADIUS_CHUNKS, radiusChunks);
        if (clamped != this.spectrumCartography$searchRadius) {
            this.spectrumCartography$searchRadius = clamped;
            // Cancel any smaller-radius scan and force a fresh scan on next ping
            this.spectrumCartography$activeCancel.set(true);
            this.spectrumCartography$hasScanned = false;
            this.pinging.set(false);
        }
    }

    @Override
    public void spectrumCartography$cancelActiveScan() {
        this.spectrumCartography$activeCancel.set(true);
        this.pinging.set(false);
    }

    @Inject(method = "ping", at = @At("HEAD"), cancellable = true)
    private void spectrumCartography$asyncAreaPing(BlockPos pos, BiConsumer<LevelAccessor, BlockPos> acceptor, CallbackInfo ci) {
        ci.cancel();

        if (this.structures.isEmpty() || this.pinging.get()) {
            return;
        }

        HolderSet<Structure> holderSet = this.structures.get();
        if (holderSet.size() == 0) {
            return;
        }

        int chunkX = SectionPos.blockToSectionCoord(pos.getX());
        int chunkZ = SectionPos.blockToSectionCoord(pos.getZ());
        int radius = this.spectrumCartography$searchRadius;

        if (!AsyncAreaStructureScanner.shouldRescan(
                this.spectrumCartography$hasScanned,
                this.spectrumCartography$lastChunkX,
                this.spectrumCartography$lastChunkZ,
                this.spectrumCartography$lastRadius,
                chunkX,
                chunkZ,
                radius
        )) {
            return;
        }

        if (!this.pinging.compareAndSet(false, true)) {
            return;
        }

        this.spectrumCartography$hasScanned = true;
        this.spectrumCartography$lastChunkX = chunkX;
        this.spectrumCartography$lastChunkZ = chunkZ;
        this.spectrumCartography$lastRadius = radius;

        this.spectrumCartography$activeCancel.set(true);
        AtomicBoolean token = new AtomicBoolean(false);
        this.spectrumCartography$activeCancel = token;

        Holder<Structure> targetStructure = holderSet.get(0);
        AsyncAreaStructureScanner.scanAsync(
                this.world,
                targetStructure,
                pos,
                radius,
                token,
                acceptor,
                () -> {
                    if (this.spectrumCartography$activeCancel == token) {
                        this.pinging.set(false);
                    }
                }
        );
    }
}
