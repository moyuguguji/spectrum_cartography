package com.spectrumcartography;

import com.spectrumcartography.atlas.AsyncAreaStructureScanner;
import com.spectrumcartography.geode.GeodeFeatureRegistry;
import com.spectrumcartography.geode.GeodeSearchManager;
import com.spectrumcartography.geode.GeodeTeleportHelper;
import com.spectrumcartography.network.ModNetworking;
import com.spectrumcartography.registry.ModBlockEntities;
import com.spectrumcartography.registry.ModBlocks;
import com.spectrumcartography.registry.ModCreativeTabs;
import com.spectrumcartography.registry.ModDataComponents;
import com.spectrumcartography.registry.ModEntities;
import com.spectrumcartography.registry.ModItems;
import com.spectrumcartography.registry.ModMapDecorations;
import com.spectrumcartography.registry.ModMenuTypes;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.server.permission.events.PermissionGatherEvent;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Mod(SpectrumCartography.MOD_ID)
public final class SpectrumCartography {
    public static final String MOD_ID = "spectrum_cartography";
    public static final Logger LOGGER = LoggerFactory.getLogger("SpectrumCartography");

    public SpectrumCartography(IEventBus modEventBus, ModContainer modContainer) {
        modContainer.registerConfig(ModConfig.Type.COMMON, SpectrumCartographyConfig.COMMON_SPEC);

        ModDataComponents.DATA_COMPONENTS.register(modEventBus);
        ModBlocks.BLOCKS.register(modEventBus);
        ModItems.ITEMS.register(modEventBus);
        ModBlockEntities.BLOCK_ENTITIES.register(modEventBus);
        ModMenuTypes.MENUS.register(modEventBus);
        ModEntities.ENTITIES.register(modEventBus);
        ModMapDecorations.MAP_DECORATIONS.register(modEventBus);
        ModCreativeTabs.CREATIVE_TABS.register(modEventBus);

        modEventBus.addListener(ModNetworking::register);
        modEventBus.addListener(ModConfigEvent.Reloading.class, event -> {
            if (event.getConfig().getSpec() == SpectrumCartographyConfig.COMMON_SPEC) {
                GeodeSearchManager.clearCache();
            }
        });
        NeoForge.EVENT_BUS.addListener(PermissionGatherEvent.Nodes.class,
                event -> event.addNodes(GeodeTeleportHelper.TELEPORT_PERMISSION));
        NeoForge.EVENT_BUS.addListener(PlayerEvent.PlayerLoggedOutEvent.class, event -> {
            if (event.getEntity() instanceof ServerPlayer serverPlayer) {
                GeodeSearchManager.cancelPlayerSearch(serverPlayer);
                GeodeTeleportHelper.clearPlayerCooldown(serverPlayer.getUUID());
            }
        });
        NeoForge.EVENT_BUS.addListener(ServerStoppingEvent.class, event -> {
            AsyncAreaStructureScanner.cancelAllForServerStop();
            GeodeSearchManager.onServerStopping();
            GeodeFeatureRegistry.clearCache();
            GeodeTeleportHelper.clearCooldowns();
        });
    }
}
