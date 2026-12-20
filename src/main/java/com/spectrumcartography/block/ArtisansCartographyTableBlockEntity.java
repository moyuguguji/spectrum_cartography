package com.spectrumcartography.block;

import com.spectrumcartography.menu.ArtisansCartographyMenu;
import com.spectrumcartography.registry.ModBlockEntities;
import de.dafuqs.spectrum.items.map.ArtisansAtlasItem;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.items.ItemStackHandler;
import org.jetbrains.annotations.Nullable;

public class ArtisansCartographyTableBlockEntity extends BlockEntity implements MenuProvider {
    public static final int SLOT_ATLAS = 0;
    public static final int SLOT_EMPTY_MAP = 1;
    public static final int SLOT_COUNT = 2;

    private final ItemStackHandler inventory = new ItemStackHandler(SLOT_COUNT) {
        @Override
        protected void onContentsChanged(int slot) {
            setChanged();
        }

        @Override
        public boolean isItemValid(int slot, ItemStack stack) {
            if (slot == SLOT_ATLAS) {
                return stack.getItem() instanceof ArtisansAtlasItem;
            }
            if (slot == SLOT_EMPTY_MAP) {
                return stack.is(Items.MAP);
            }
            return false;
        }

        @Override
        public int getSlotLimit(int slot) {
            return slot == SLOT_ATLAS ? 1 : 64;
        }
    };

    public ArtisansCartographyTableBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.ARTISANS_CARTOGRAPHY_TABLE.get(), pos, state);
    }

    public ItemStackHandler getInventory() {
        return inventory;
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.put("Inventory", inventory.serializeNBT(registries));
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        if (tag.contains("Inventory")) {
            inventory.deserializeNBT(registries, tag.getCompound("Inventory"));
        }
    }

    @Override
    public Component getDisplayName() {
        return Component.translatable("block.spectrum_cartography.artisans_cartography_table");
    }

    @Override
    public @Nullable AbstractContainerMenu createMenu(int containerId, Inventory playerInventory, Player player) {
        return new ArtisansCartographyMenu(containerId, playerInventory, this);
    }
}
