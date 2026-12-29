package com.spectrumcartography.client;

import com.spectrumcartography.SpectrumCartography;
import com.spectrumcartography.client.renderer.InkPortalRenderer;
import com.spectrumcartography.client.screen.ArtisansCartographyScreen;
import com.spectrumcartography.geode.GeodeCompassData;
import com.spectrumcartography.geode.GeodeCompassItem;
import com.spectrumcartography.registry.ModEntities;
import com.spectrumcartography.registry.ModItems;
import com.spectrumcartography.registry.ModMenuTypes;
import net.minecraft.client.renderer.item.CompassItemPropertyFunction;
import net.minecraft.client.renderer.item.ItemProperties;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;

@Mod(value = SpectrumCartography.MOD_ID, dist = Dist.CLIENT)
public final class SpectrumCartographyClient {
    public SpectrumCartographyClient(IEventBus modEventBus, ModContainer modContainer) {
        modContainer.registerExtensionPoint(IConfigScreenFactory.class, ConfigurationScreen::new);
        modEventBus.addListener(this::onClientSetup);
        modEventBus.addListener(this::registerScreens);
        modEventBus.addListener(this::registerEntityRenderers);
    }

    private void onClientSetup(FMLClientSetupEvent event) {
        event.enqueueWork(() -> {
            CompassItemPropertyFunction compassFn = new CompassItemPropertyFunction((level, stack, entity) -> {
                GeodeCompassData data = GeodeCompassItem.getData(stack);
                if (data.state() == GeodeCompassData.SearchState.FOUND
                        && data.foundPos().isPresent()
                        && data.foundDimension().isPresent()) {
                    ResourceKey<Level> dimKey = ResourceKey.create(Registries.DIMENSION, data.foundDimension().get());
                    return GlobalPos.of(dimKey, data.foundPos().get());
                }
                return null;
            });

            ItemProperties.register(
                    ModItems.GEODE_COMPASS.get(),
                    ResourceLocation.withDefaultNamespace("angle"),
                    (stack, level, entity, seed) -> {
                        GeodeCompassData data = GeodeCompassItem.getData(stack);
                        if (data.state() == GeodeCompassData.SearchState.SEARCHING) {
                            Level world = level != null ? level : (entity != null ? entity.level() : null);
                            if (world != null) {
                                return Mth.positiveModulo((world.getGameTime() % 24L) / 24.0F, 1.0F);
                            }
                        }
                        return compassFn.unclampedCall(stack, level, entity, seed);
                    }
            );
        });
    }

    private void registerScreens(RegisterMenuScreensEvent event) {
        event.register(ModMenuTypes.ARTISANS_CARTOGRAPHY.get(), ArtisansCartographyScreen::new);
    }

    private void registerEntityRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(ModEntities.INK_PORTAL.get(), InkPortalRenderer::new);
    }
}
