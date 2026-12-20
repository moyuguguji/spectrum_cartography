package com.spectrumcartography.registry;

import com.spectrumcartography.SpectrumCartography;
import com.spectrumcartography.geode.GeodeCompassItem;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Rarity;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class ModItems {
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(SpectrumCartography.MOD_ID);

    public static final DeferredItem<BlockItem> ARTISANS_CARTOGRAPHY_TABLE = ITEMS.registerSimpleBlockItem(
            "artisans_cartography_table",
            ModBlocks.ARTISANS_CARTOGRAPHY_TABLE,
            new Item.Properties()
    );

    public static final DeferredItem<GeodeCompassItem> GEODE_COMPASS = ITEMS.register(
            "geode_compass",
            () -> new GeodeCompassItem(new Item.Properties().stacksTo(1).rarity(Rarity.UNCOMMON))
    );

    private ModItems() {
    }
}
