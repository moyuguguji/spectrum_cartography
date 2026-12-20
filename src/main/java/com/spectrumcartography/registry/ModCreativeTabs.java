package com.spectrumcartography.registry;

import com.spectrumcartography.SpectrumCartography;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class ModCreativeTabs {
    public static final DeferredRegister<CreativeModeTab> CREATIVE_TABS =
            DeferredRegister.create(Registries.CREATIVE_MODE_TAB, SpectrumCartography.MOD_ID);

    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> MAIN_TAB = CREATIVE_TABS.register(
            "main",
            () -> CreativeModeTab.builder()
                    .title(Component.translatable("itemGroup.spectrum_cartography"))
                    .icon(() -> ModItems.ARTISANS_CARTOGRAPHY_TABLE.get().getDefaultInstance())
                    .displayItems((params, output) -> {
                        output.accept(ModItems.ARTISANS_CARTOGRAPHY_TABLE.get());
                        output.accept(ModItems.GEODE_COMPASS.get());
                    })
                    .build()
    );

    private ModCreativeTabs() {
    }
}
