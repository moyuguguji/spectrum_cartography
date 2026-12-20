package com.spectrumcartography.registry;

import com.spectrumcartography.SpectrumCartography;
import com.spectrumcartography.portal.InkPortalEntity;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class ModEntities {
    public static final DeferredRegister<EntityType<?>> ENTITIES =
            DeferredRegister.create(Registries.ENTITY_TYPE, SpectrumCartography.MOD_ID);

    public static final DeferredHolder<EntityType<?>, EntityType<InkPortalEntity>> INK_PORTAL =
            ENTITIES.register("ink_portal", () -> EntityType.Builder.of(InkPortalEntity::new, MobCategory.MISC)
                    .sized(1.25F, 2.4F)
                    .clientTrackingRange(10)
                    .updateInterval(5)
                    .fireImmune()
                    .build("ink_portal"));

    private ModEntities() {
    }
}
