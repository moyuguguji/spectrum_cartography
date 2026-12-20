package com.spectrumcartography.registry;

import com.mojang.serialization.Codec;
import com.spectrumcartography.SpectrumCartography;
import com.spectrumcartography.atlas.AtlasMarkedPoint;
import com.spectrumcartography.geode.GeodeCompassData;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.codec.ByteBufCodecs;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class ModDataComponents {
    public static final DeferredRegister.DataComponents DATA_COMPONENTS =
            DeferredRegister.createDataComponents(Registries.DATA_COMPONENT_TYPE, SpectrumCartography.MOD_ID);

    /**
     * Upgrade level of an Artisan's Atlas (0..3).
     * Each Empty Map upgrade increases display scale (+1, from 1 to 4) and structure search radius (+100 chunks).
     */
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<Integer>> ATLAS_UPGRADE_LEVEL =
            DATA_COMPONENTS.registerComponentType("atlas_upgrade_level", builder -> builder
                    .persistent(Codec.INT)
                    .networkSynchronized(ByteBufCodecs.VAR_INT));

    /**
     * Marked destination point on an Artisan's Atlas.
     */
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<AtlasMarkedPoint>> ATLAS_MARKED_POINT =
            DATA_COMPONENTS.registerComponentType("atlas_marked_point", builder -> builder
                    .persistent(AtlasMarkedPoint.CODEC)
                    .networkSynchronized(AtlasMarkedPoint.STREAM_CODEC));

    /**
     * Persisted target and search status for the Geode Compass.
     */
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<GeodeCompassData>> GEODE_COMPASS_DATA =
            DATA_COMPONENTS.registerComponentType("geode_compass_data", builder -> builder
                    .persistent(GeodeCompassData.CODEC)
                    .networkSynchronized(GeodeCompassData.STREAM_CODEC));

    private ModDataComponents() {
    }
}
