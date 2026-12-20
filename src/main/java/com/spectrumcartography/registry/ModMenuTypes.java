package com.spectrumcartography.registry;

import com.spectrumcartography.SpectrumCartography;
import com.spectrumcartography.menu.ArtisansCartographyMenu;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.inventory.MenuType;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class ModMenuTypes {
    public static final DeferredRegister<MenuType<?>> MENUS =
            DeferredRegister.create(Registries.MENU, SpectrumCartography.MOD_ID);

    public static final DeferredHolder<MenuType<?>, MenuType<ArtisansCartographyMenu>> ARTISANS_CARTOGRAPHY =
            MENUS.register("artisans_cartography", () -> IMenuTypeExtension.create(ArtisansCartographyMenu::new));

    private ModMenuTypes() {
    }
}
