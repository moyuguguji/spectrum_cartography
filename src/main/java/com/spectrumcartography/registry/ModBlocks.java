package com.spectrumcartography.registry;

import com.spectrumcartography.SpectrumCartography;
import com.spectrumcartography.block.ArtisansCartographyTableBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class ModBlocks {
    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(SpectrumCartography.MOD_ID);

    public static final DeferredBlock<ArtisansCartographyTableBlock> ARTISANS_CARTOGRAPHY_TABLE = BLOCKS.register(
            "artisans_cartography_table",
            () -> new ArtisansCartographyTableBlock(
                    BlockBehaviour.Properties.of()
                            .mapColor(MapColor.COLOR_PURPLE)
                            .strength(2.5F, 6.0F)
                            .sound(SoundType.WOOD)
                            .lightLevel(state -> 4)
            )
    );

    private ModBlocks() {
    }
}
