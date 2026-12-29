package com.spectrumcartography.menu;

import com.spectrumcartography.atlas.ArtisansAtlasStateAccess;
import com.spectrumcartography.atlas.AtlasMapMath;
import com.spectrumcartography.atlas.AtlasMarkedPoint;
import com.spectrumcartography.atlas.AtlasUpgradeHelper;
import com.spectrumcartography.block.ArtisansCartographyTableBlockEntity;
import com.spectrumcartography.compat.embersatlas.EmbersAtlasBridge;
import com.spectrumcartography.network.AtlasTableActionPayload;
import com.spectrumcartography.network.AtlasTableSyncPayload;
import com.spectrumcartography.network.CreateEmbersAtlasWaypointPayload;
import com.spectrumcartography.registry.ModBlocks;
import com.spectrumcartography.registry.ModMenuTypes;
import de.dafuqs.spectrum.items.map.ArtisansAtlasItem;
import de.dafuqs.spectrum.items.map.ArtisansAtlasState;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import net.neoforged.neoforge.items.ItemStackHandler;
import net.neoforged.neoforge.items.SlotItemHandler;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public class ArtisansCartographyMenu extends AbstractContainerMenu {
    public static final int SLOT_ATLAS_X = 152;
    public static final int SLOT_ATLAS_Y = 22;
    public static final int SLOT_MAP_X = 184;
    public static final int SLOT_MAP_Y = 22;
    public static final int INV_X = 152;
    public static final int INV_Y = 140;
    public static final int HOTBAR_Y = 198;

    @Nullable
    private final ArtisansCartographyTableBlockEntity blockEntity;
    private final ContainerLevelAccess levelAccess;
    private final Player player;
    private final ItemStackHandler handler;

    private ItemStack lastSyncedAtlas = ItemStack.EMPTY;
    private int lastSyncedTargetsHash = 0;
    private int syncTickCounter = 18;

    public ArtisansCartographyMenu(int containerId, Inventory playerInventory, FriendlyByteBuf extraData) {
        this(containerId, playerInventory, resolveBlockEntity(playerInventory, extraData.readBlockPos()));
    }

    public ArtisansCartographyMenu(int containerId, Inventory playerInventory, @Nullable ArtisansCartographyTableBlockEntity be) {
        super(ModMenuTypes.ARTISANS_CARTOGRAPHY.get(), containerId);
        this.blockEntity = be;
        this.player = playerInventory.player;
        this.levelAccess = be != null && be.getLevel() != null
                ? ContainerLevelAccess.create(be.getLevel(), be.getBlockPos())
                : ContainerLevelAccess.NULL;
        this.handler = be != null ? be.getInventory() : new ItemStackHandler(ArtisansCartographyTableBlockEntity.SLOT_COUNT);

        // Slot 0: Artisan's Atlas
        this.addSlot(new SlotItemHandler(handler, ArtisansCartographyTableBlockEntity.SLOT_ATLAS, SLOT_ATLAS_X, SLOT_ATLAS_Y) {
            @Override
            public boolean mayPlace(ItemStack stack) {
                return stack.getItem() instanceof ArtisansAtlasItem;
            }

            @Override
            public void setChanged() {
                super.setChanged();
                onAtlasSlotChanged();
            }
        });

        // Slot 1: Empty Map
        this.addSlot(new SlotItemHandler(handler, ArtisansCartographyTableBlockEntity.SLOT_EMPTY_MAP, SLOT_MAP_X, SLOT_MAP_Y) {
            @Override
            public boolean mayPlace(ItemStack stack) {
                return stack.is(Items.MAP);
            }
        });

        // Player Inventory (3x9)
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                this.addSlot(new Slot(playerInventory, col + row * 9 + 9, INV_X + col * 18, INV_Y + row * 18));
            }
        }

        // Player Hotbar (1x9)
        for (int col = 0; col < 9; col++) {
            this.addSlot(new Slot(playerInventory, col, INV_X + col * 18, HOTBAR_Y));
        }

        if (player instanceof ServerPlayer serverPlayer) {
            syncAtlasToClient(serverPlayer, true);
        }
    }

    @Nullable
    private static ArtisansCartographyTableBlockEntity resolveBlockEntity(Inventory inv, BlockPos pos) {
        BlockEntity be = inv.player.level().getBlockEntity(pos);
        return be instanceof ArtisansCartographyTableBlockEntity tableBe ? tableBe : null;
    }

    public ItemStack getAtlasStack() {
        return handler.getStackInSlot(ArtisansCartographyTableBlockEntity.SLOT_ATLAS);
    }

    public ItemStack getEmptyMapStack() {
        return handler.getStackInSlot(ArtisansCartographyTableBlockEntity.SLOT_EMPTY_MAP);
    }

    private void onAtlasSlotChanged() {
        if (player instanceof ServerPlayer serverPlayer) {
            syncAtlasToClient(serverPlayer, true);
        }
    }

    @Override
    public void broadcastChanges() {
        super.broadcastChanges();
        if (player instanceof ServerPlayer serverPlayer) {
            syncTickCounter++;
            ItemStack atlas = getAtlasStack();
            boolean itemChanged = !ItemStack.matches(atlas, lastSyncedAtlas);
            if (itemChanged) {
                syncTickCounter = 0;
                syncAtlasToClient(serverPlayer, false);
            } else if (syncTickCounter >= 5) {
                syncTickCounter = 0;
                int targetsHash = computeTargetsHash(atlas, serverPlayer.serverLevel());
                if (targetsHash != lastSyncedTargetsHash) {
                    syncAtlasToClient(serverPlayer, false);
                }
            }
        }
    }

    private int computeTargetsHash(ItemStack atlas, ServerLevel level) {
        if (atlas.isEmpty() || !(atlas.getItem() instanceof ArtisansAtlasItem)) {
            return 0;
        }
        MapItemSavedData data = ArtisansAtlasItem.getSavedData(atlas, level);
        if (data instanceof ArtisansAtlasState state && state instanceof ArtisansAtlasStateAccess access) {
            return access.spectrumCartography$getTargets().hashCode()
                    ^ (access.spectrumCartography$getVisitedTargets().hashCode() * 31)
                    ^ (access.spectrumCartography$getSearchRadiusChunks() * 17)
                    ^ Objects.hashCode(state.getTargetId())
                    ^ state.getDisplayedCenter().hashCode()
                    ^ (state.scale << 24)
                    ^ Arrays.hashCode(state.colors);
        }
        return 0;
    }

    public void syncAtlasToClient(ServerPlayer serverPlayer, boolean forceRenderRefresh) {
        ItemStack atlas = getAtlasStack();
        lastSyncedAtlas = atlas.copy();

        ServerLevel level = serverPlayer.serverLevel();
        if (atlas.isEmpty() || !(atlas.getItem() instanceof ArtisansAtlasItem atlasItem)) {
            lastSyncedTargetsHash = 0;
            PacketDistributor.sendToPlayer(serverPlayer, new AtlasTableSyncPayload(
                    this.containerId,
                    false,
                    0,
                    AtlasUpgradeHelper.BASE_SCALE,
                    AtlasUpgradeHelper.BASE_SEARCH_RADIUS_CHUNKS,
                    serverPlayer.blockPosition(),
                    level.dimension().location(),
                    Optional.empty(),
                    List.of(),
                    List.of(),
                    Optional.empty(),
                    new byte[0]
            ));
            return;
        }

        int upgradeLevel = AtlasUpgradeHelper.getUpgradeLevel(atlas);
        byte scale = AtlasUpgradeHelper.scaleForLevel(upgradeLevel);
        int searchRadius = AtlasUpgradeHelper.searchRadiusChunksForLevel(upgradeLevel);
        BlockPos center = serverPlayer.blockPosition();
        ResourceLocation dim = level.dimension().location();
        Optional<ResourceLocation> targetId = Optional.empty();
        List<BlockPos> discovered = new ArrayList<>();
        List<BlockPos> visited = new ArrayList<>();
        byte[] colors = new byte[0];

        AtlasUpgradeHelper.ensureUpgradedStateConsistency(atlas, level, serverPlayer.blockPosition());
        MapItemSavedData savedData = ArtisansAtlasItem.getSavedData(atlas, level);
        if (savedData instanceof ArtisansAtlasState atlasState) {
            scale = atlasState.scale;
            center = atlasState.getDisplayedCenter();
            dim = atlasState.dimension.location();
            targetId = Optional.ofNullable(atlasState.getTargetId());
            if (atlasState instanceof ArtisansAtlasStateAccess access) {
                searchRadius = Math.max(searchRadius, access.spectrumCartography$getSearchRadiusChunks());
                if (atlasState.getTargetId() != null && atlasState.dimension.equals(level.dimension())) {
                    if (access.spectrumCartography$getSearchRadiusChunks() < searchRadius) {
                        access.spectrumCartography$setSearchRadiusChunks(searchRadius);
                    }
                    if (forceRenderRefresh) {
                        atlasState.startLocator(level);
                    }
                    access.spectrumCartography$pingLocatorNow(center);
                }
                discovered.addAll(access.spectrumCartography$getTargets());
                visited.addAll(access.spectrumCartography$getVisitedTargets());
            }
            if (forceRenderRefresh && atlasState.dimension.equals(level.dimension())) {
                if (isColorBufferEmpty(atlasState.colors)) {
                    atlasItem.update(level, serverPlayer, atlasState);
                }
            }
            colors = atlasState.colors.clone();
        }

        BlockPos sortRef = center;
        discovered.sort(Comparator.comparingDouble(p -> p.distSqr(sortRef)));

        lastSyncedTargetsHash = computeTargetsHash(atlas, level);

        Optional<AtlasMarkedPoint> marked = Optional.ofNullable(AtlasUpgradeHelper.getMarkedPoint(atlas));

        PacketDistributor.sendToPlayer(serverPlayer, new AtlasTableSyncPayload(
                this.containerId,
                true,
                upgradeLevel,
                scale,
                searchRadius,
                center,
                dim,
                targetId,
                discovered,
                visited,
                marked,
                colors
        ));
    }

    private static boolean isColorBufferEmpty(byte[] colors) {
        if (colors == null || colors.length == 0) {
            return true;
        }
        for (byte b : colors) {
            if (b != 0) {
                return false;
            }
        }
        return true;
    }

    public void handleClientAction(ServerPlayer serverPlayer, AtlasTableActionPayload payload) {
        if (!stillValid(serverPlayer)) {
            return;
        }
        ItemStack atlas = getAtlasStack();
        if (atlas.isEmpty() || !(atlas.getItem() instanceof ArtisansAtlasItem)) {
            return;
        }
        ServerLevel level = serverPlayer.serverLevel();
        BlockPos tablePos = blockEntity != null ? blockEntity.getBlockPos() : serverPlayer.blockPosition();

        switch (payload.action()) {
            case UPGRADE -> handleUpgrade(serverPlayer, level, tablePos, atlas);
            case MARK_POINT -> handleMarkPoint(serverPlayer, level, tablePos, atlas, payload);
            case CLEAR_MARK -> handleClearMark(serverPlayer, level, tablePos, atlas);
            case REQUEST_WAYPOINT -> handleWaypointRequest(serverPlayer, level, atlas, payload);
        }
    }

    private void handleUpgrade(ServerPlayer serverPlayer, ServerLevel level, BlockPos tablePos, ItemStack atlas) {
        ItemStack emptyMaps = getEmptyMapStack();
        if (!AtlasUpgradeHelper.canUpgrade(atlas)) {
            return;
        }
        if (!serverPlayer.isCreative() && (emptyMaps.isEmpty() || !emptyMaps.is(Items.MAP))) {
            return;
        }

        if (AtlasUpgradeHelper.upgradeAtlas(atlas, level, serverPlayer.blockPosition())) {
            if (!serverPlayer.isCreative()) {
                emptyMaps.shrink(1);
                handler.setStackInSlot(ArtisansCartographyTableBlockEntity.SLOT_EMPTY_MAP, emptyMaps);
            }
            handler.setStackInSlot(ArtisansCartographyTableBlockEntity.SLOT_ATLAS, atlas);
            if (blockEntity != null) {
                blockEntity.setChanged();
            }
            level.playSound(null, tablePos, SoundEvents.UI_CARTOGRAPHY_TABLE_TAKE_RESULT, SoundSource.BLOCKS, 1.0F, 1.15F);
            syncAtlasToClient(serverPlayer, true);
        }
    }

    private void handleMarkPoint(
            ServerPlayer serverPlayer,
            ServerLevel level,
            BlockPos tablePos,
            ItemStack atlas,
            AtlasTableActionPayload payload
    ) {
        if (!isPointAllowedForAtlas(atlas, level, payload.x(), payload.z())) {
            return;
        }
        ResourceLocation dim = resolveAtlasDimension(atlas, level);
        int y = resolveBestY(level, dim, payload.x(), payload.y(), payload.z(), serverPlayer);
        String cleanName = AtlasMarkedPoint.sanitizeName(payload.name());
        AtlasMarkedPoint point = new AtlasMarkedPoint(new BlockPos(payload.x(), y, payload.z()), dim, cleanName);
        AtlasUpgradeHelper.setMarkedPoint(atlas, point);
        handler.setStackInSlot(ArtisansCartographyTableBlockEntity.SLOT_ATLAS, atlas);
        if (blockEntity != null) {
            blockEntity.setChanged();
        }
        level.playSound(null, tablePos, SoundEvents.BOOK_PAGE_TURN, SoundSource.BLOCKS, 0.9F, 1.2F);
        syncAtlasToClient(serverPlayer, false);
    }

    private void handleClearMark(ServerPlayer serverPlayer, ServerLevel level, BlockPos tablePos, ItemStack atlas) {
        AtlasUpgradeHelper.setMarkedPoint(atlas, null);
        handler.setStackInSlot(ArtisansCartographyTableBlockEntity.SLOT_ATLAS, atlas);
        if (blockEntity != null) {
            blockEntity.setChanged();
        }
        level.playSound(null, tablePos, SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.BLOCKS, 0.6F, 0.9F);
        syncAtlasToClient(serverPlayer, false);
    }

    private void handleWaypointRequest(
            ServerPlayer serverPlayer,
            ServerLevel level,
            ItemStack atlas,
            AtlasTableActionPayload payload
    ) {
        if (!isPointAllowedForAtlas(atlas, level, payload.x(), payload.z())) {
            return;
        }
        ResourceLocation dim = resolveAtlasDimension(atlas, level);
        int y = resolveBestY(level, dim, payload.x(), payload.y(), payload.z(), serverPlayer);
        String waypointName = EmbersAtlasBridge.sanitizeWaypointName(payload.name(), payload.x(), payload.z());
        PacketDistributor.sendToPlayer(serverPlayer, new CreateEmbersAtlasWaypointPayload(
                waypointName,
                "",
                dim,
                payload.x(),
                y,
                payload.z(),
                EmbersAtlasBridge.SPECTRUM_PURPLE_RGB
        ));
    }

    /**
     * Prevents crafted C2S packets from marking or teleporting to arbitrary out-of-bounds coordinates.
     */
    private static boolean isPointAllowedForAtlas(ItemStack atlas, ServerLevel level, int x, int z) {
        if (!level.isInWorldBounds(new BlockPos(x, level.getMinBuildHeight(), z))) {
            return false;
        }
        MapItemSavedData savedData = ArtisansAtlasItem.getSavedData(atlas, level);
        if (!(savedData instanceof ArtisansAtlasState atlasState)) {
            return false;
        }
        if (atlasState instanceof ArtisansAtlasStateAccess access) {
            for (BlockPos target : access.spectrumCartography$getTargets()) {
                if (AtlasMapMath.isWithinHorizontalRadius(new BlockPos(x, 0, z), target, 4)) {
                    return true;
                }
            }
        }
        BlockPos center = atlasState.getDisplayedCenter();
        double px = AtlasMapMath.worldToPixel(center.getX(), atlasState.scale, x);
        double pz = AtlasMapMath.worldToPixel(center.getZ(), atlasState.scale, z);
        return px >= -2.0 && px < AtlasMapMath.MAP_SIZE + 2.0 && pz >= -2.0 && pz < AtlasMapMath.MAP_SIZE + 2.0;
    }

    private static ResourceLocation resolveAtlasDimension(ItemStack atlas, ServerLevel fallbackLevel) {
        MapItemSavedData savedData = ArtisansAtlasItem.getSavedData(atlas, fallbackLevel);
        if (savedData != null) {
            return savedData.dimension.location();
        }
        return fallbackLevel.dimension().location();
    }

    private static int resolveBestY(ServerLevel level, ResourceLocation dim, int x, int hintY, int z, ServerPlayer player) {
        if (level.dimension().location().equals(dim) && level.isLoaded(new BlockPos(x, 64, z))) {
            int surfaceY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            if (surfaceY > level.getMinBuildHeight()) {
                return surfaceY;
            }
        }
        if (hintY != Integer.MIN_VALUE) {
            return Math.max(level.getMinBuildHeight(), Math.min(level.getMaxBuildHeight() - 1, hintY));
        }
        return Math.max(level.getMinBuildHeight() + 1, player.blockPosition().getY());
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        ItemStack result = ItemStack.EMPTY;
        Slot slot = this.slots.get(index);
        if (slot != null && slot.hasItem()) {
            ItemStack stackInSlot = slot.getItem();
            result = stackInSlot.copy();
            int containerSlots = ArtisansCartographyTableBlockEntity.SLOT_COUNT;
            int totalSlots = this.slots.size();

            if (index < containerSlots) {
                if (!this.moveItemStackTo(stackInSlot, containerSlots, totalSlots, true)) {
                    return ItemStack.EMPTY;
                }
            } else {
                if (stackInSlot.getItem() instanceof ArtisansAtlasItem) {
                    if (!this.moveItemStackTo(stackInSlot, ArtisansCartographyTableBlockEntity.SLOT_ATLAS, ArtisansCartographyTableBlockEntity.SLOT_ATLAS + 1, false)) {
                        return ItemStack.EMPTY;
                    }
                } else if (stackInSlot.is(Items.MAP)) {
                    if (!this.moveItemStackTo(stackInSlot, ArtisansCartographyTableBlockEntity.SLOT_EMPTY_MAP, ArtisansCartographyTableBlockEntity.SLOT_EMPTY_MAP + 1, false)) {
                        return ItemStack.EMPTY;
                    }
                } else if (index < containerSlots + 27) {
                    if (!this.moveItemStackTo(stackInSlot, containerSlots + 27, totalSlots, false)) {
                        return ItemStack.EMPTY;
                    }
                } else if (!this.moveItemStackTo(stackInSlot, containerSlots, containerSlots + 27, false)) {
                    return ItemStack.EMPTY;
                }
            }

            if (stackInSlot.isEmpty()) {
                slot.setByPlayer(ItemStack.EMPTY);
            } else {
                slot.setChanged();
            }

            if (stackInSlot.getCount() == result.getCount()) {
                return ItemStack.EMPTY;
            }
            slot.onTake(player, stackInSlot);
        }
        return result;
    }

    @Override
    public boolean stillValid(Player player) {
        return stillValid(this.levelAccess, player, ModBlocks.ARTISANS_CARTOGRAPHY_TABLE.get());
    }
}
