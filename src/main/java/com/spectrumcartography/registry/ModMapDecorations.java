package com.spectrumcartography.registry;

import com.spectrumcartography.SpectrumCartography;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.saveddata.maps.MapDecorationType;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * Custom vanilla map decoration types rendered on Artisan's Atlas maps and Item Frames.
 */
public final class ModMapDecorations {
    public static final DeferredRegister<MapDecorationType> MAP_DECORATIONS =
            DeferredRegister.create(Registries.MAP_DECORATION_TYPE, SpectrumCartography.MOD_ID);

    /**
     * Crisp green checkmark overlaid on visited structure targets (TARGET_POINT) on Artisan's Atlas.
     * Asset resolves to assets/spectrum_cartography/textures/map/decorations/visited_check.png via
     * Minecraft's map_decorations directory atlas.
     */
    public static final Holder<MapDecorationType> VISITED_CHECK = MAP_DECORATIONS.register(
            "visited_check",
            () -> new MapDecorationType(
                    ResourceLocation.fromNamespaceAndPath(SpectrumCartography.MOD_ID, "visited_check"),
                    true,  // showOnItemFrame
                    -1,    // mapColor (no tint)
                    false, // explorationMapElement
                    false  // trackCount (don't count against vanilla's 256 banner limit)
            )
    );

    private ModMapDecorations() {
    }
}
