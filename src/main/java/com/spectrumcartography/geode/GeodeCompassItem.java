package com.spectrumcartography.geode;

import com.spectrumcartography.network.OpenGeodeCompassPayload;
import com.spectrumcartography.registry.ModDataComponents;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.List;

/**
 * Geode Compass: right-click to open the geode selector and asynchronously search for any
 * vanilla, Spectrum, or modded geode in the current dimension using Explorer's Compass Enhance-style
 * region caching and zero-chunk-loading seed/noise scanning.
 */
public class GeodeCompassItem extends Item {
    public GeodeCompassItem(Properties properties) {
        super(properties);
    }

    public static GeodeCompassData getData(ItemStack stack) {
        return stack.getOrDefault(ModDataComponents.GEODE_COMPASS_DATA.get(), GeodeCompassData.EMPTY);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (!level.isClientSide() && player instanceof ServerPlayer serverPlayer && level instanceof ServerLevel serverLevel) {
            GeodeSearchManager.recordIfPlayerReachedTarget(serverLevel, serverPlayer, stack);
            GeodeCompassData data = getData(stack);
            if (player.isShiftKeyDown() && data.targetGeodeId().isPresent()) {
                // Quick re-search for the currently selected geode from the player's new position
                GeodeSearchManager.startSearch(serverPlayer, hand, data.targetGeodeId().get());
            } else {
                List<GeodeFeatureRegistry.GeodeEntry> geodes = GeodeFeatureRegistry.listGeodesForLevel(serverLevel);
                boolean canTeleport = GeodeTeleportHelper.canPlayerTeleport(serverLevel.getServer(), serverPlayer);
                PacketDistributor.sendToPlayer(serverPlayer, new OpenGeodeCompassPayload(
                        hand == InteractionHand.MAIN_HAND,
                        serverLevel.dimension().location(),
                        canTeleport,
                        data,
                        geodes
                ));
            }
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        GeodeCompassData data = getData(stack);
        tooltip.add(Component.translatable("tooltip.spectrum_cartography.geode_compass.hint")
                .withStyle(ChatFormatting.GRAY));

        if (data.targetGeodeId().isEmpty()) {
            tooltip.add(Component.translatable("tooltip.spectrum_cartography.geode_compass.none_selected")
                    .withStyle(ChatFormatting.DARK_GRAY));
            return;
        }

        Component geodeName = Component.translatableWithFallback(
                GeodeFeatureRegistry.translationKeyFor(data.targetGeodeId().get()),
                GeodeFeatureRegistry.prettifyId(data.targetGeodeId().get())
        );

        switch (data.state()) {
            case SEARCHING -> tooltip.add(Component.translatable(
                    "tooltip.spectrum_cartography.geode_compass.searching", geodeName
            ).withStyle(ChatFormatting.AQUA));
            case FOUND -> {
                if (data.foundPos().isPresent()) {
                    BlockPos pos = data.foundPos().get();
                    tooltip.add(Component.translatable(
                            "tooltip.spectrum_cartography.geode_compass.found",
                            geodeName, pos.getX(), pos.getY(), pos.getZ()
                    ).withStyle(ChatFormatting.LIGHT_PURPLE));
                }
            }
            case NOT_FOUND -> tooltip.add(Component.translatable(
                    "tooltip.spectrum_cartography.geode_compass.not_found", geodeName
            ).withStyle(ChatFormatting.RED));
            default -> tooltip.add(Component.translatable(
                    "tooltip.spectrum_cartography.geode_compass.selected", geodeName
            ).withStyle(ChatFormatting.GRAY));
        }
    }
}
