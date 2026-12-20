package com.spectrumcartography.registry;

import com.spectrumcartography.SpectrumCartography;
import com.spectrumcartography.block.ArtisansCartographyTableBlockEntity;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class ModBlockEntities {
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, SpectrumCartography.MOD_ID);

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<ArtisansCartographyTableBlockEntity>> ARTISANS_CARTOGRAPHY_TABLE =
            BLOCK_ENTITIES.register("artisans_cartography_table", () -> BlockEntityType.Builder.of(
                    ArtisansCartographyTableBlockEntity::new,
                    ModBlocks.ARTISANS_CARTOGRAPHY_TABLE.get()
            ).build(null));

    private ModBlockEntities() {
    }
}
