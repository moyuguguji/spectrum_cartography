package com.spectrumcartography.mixin;

import com.spectrumcartography.SpectrumCartographyConfig;
import com.spectrumcartography.block.ArtisansCartographyTableBlock;
import com.spectrumcartography.portal.InkPortalSpawner;
import com.spectrumcartography.portal.MapTargetResolver;
import de.dafuqs.spectrum.api.block.PaintbrushTriggered;
import de.dafuqs.spectrum.items.magic_items.PaintbrushItem;
import de.dafuqs.spectrum.registries.SpectrumSoundEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.UseAnim;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.AnvilBlock;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.CartographyTableBlock;
import net.minecraft.world.level.block.CraftingTableBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.NoteBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/**
 * Adds the Ink Portal ability to Spectrum's Paintbrush when holding an Explorer Map
 * or a marked Artisan's Atlas in the offhand.
 */
@Mixin(value = PaintbrushItem.class, remap = false)
public abstract class PaintbrushItemMixin extends Item {
    @Unique
    private static final DustParticleOptions SPECTRUM_CHANNEL_DUST =
            new DustParticleOptions(new Vector3f(0.608F, 0.188F, 1.0F), 1.2F);

    protected PaintbrushItemMixin(Properties properties) {
        super(properties);
    }

    @Inject(method = "appendClientTooltips", at = @At("TAIL"))
    private static void spectrumCartography$appendPortalAbilityTooltip(ItemStack stack, List<Component> tooltip, CallbackInfo ci) {
        if (InkPortalSpawner.isPortalUnlockedClient()) {
            tooltip.add(Component.translatable("item.spectrum_cartography.paintbrush.ability.ink_portal")
                    .withStyle(ChatFormatting.LIGHT_PURPLE));
        }
    }

    /**
     * When aiming at a block with a valid portal map in the offhand (and not sneaking or clicking
     * a PaintbrushTriggered block), start portal channeling directly here and return CONSUME so
     * the offhand Artisan's Atlas useOn() cannot swallow the click.
     */
    @Inject(method = "onItemUseFirst", at = @At("HEAD"), cancellable = true)
    private void spectrumCartography$startPortalOnBlockClick(
            ItemStack stack,
            UseOnContext context,
            CallbackInfoReturnable<InteractionResult> cir
    ) {
        Player player = context.getPlayer();
        if (player == null || player.isShiftKeyDown() || context.getHand() != InteractionHand.MAIN_HAND) {
            return;
        }
        if (player.getCooldowns().isOnCooldown(stack.getItem())) {
            return;
        }
        if (!InkPortalSpawner.isPortalUnlocked(player)) {
            return;
        }
        BlockState state = context.getLevel().getBlockState(context.getClickedPos());
        if (spectrumCartography$isInteractiveBlock(context.getLevel(), context.getClickedPos(), state)) {
            return;
        }
        if (!InkPortalSpawner.hasPortalMapInOffhand(player)) {
            return;
        }

        InteractionResult result = spectrumCartography$beginChannel(context.getLevel(), player, context.getHand());
        cir.setReturnValue(result);
    }

    @Unique
    private static boolean spectrumCartography$isInteractiveBlock(Level level, net.minecraft.core.BlockPos pos, BlockState state) {
        Block block = state.getBlock();
        if (block instanceof PaintbrushTriggered
                || block instanceof ArtisansCartographyTableBlock
                || block instanceof DoorBlock
                || block instanceof TrapDoorBlock
                || block instanceof ButtonBlock
                || block instanceof LeverBlock
                || block instanceof FenceGateBlock
                || block instanceof CraftingTableBlock
                || block instanceof CartographyTableBlock
                || block instanceof AnvilBlock
                || block instanceof BedBlock
                || block instanceof NoteBlock) {
            return true;
        }
        return level.getBlockEntity(pos) != null;
    }

    @Inject(method = "use", at = @At("HEAD"), cancellable = true)
    private void spectrumCartography$startPortalChannel(
            Level world,
            Player user,
            InteractionHand hand,
            CallbackInfoReturnable<InteractionResultHolder<ItemStack>> cir
    ) {
        if (user.isShiftKeyDown() || hand != InteractionHand.MAIN_HAND) {
            return;
        }
        ItemStack stack = user.getItemInHand(hand);
        if (user.getCooldowns().isOnCooldown(stack.getItem())) {
            return;
        }
        if (!InkPortalSpawner.isPortalUnlocked(user) || !InkPortalSpawner.hasPortalMapInOffhand(user)) {
            return;
        }

        InteractionResult result = spectrumCartography$beginChannel(world, user, hand);
        if (result == InteractionResult.CONSUME) {
            cir.setReturnValue(InteractionResultHolder.consume(stack));
        } else {
            cir.setReturnValue(InteractionResultHolder.fail(stack));
        }
    }

    /**
     * Starts portal channeling reliably on both sides:
     * - Client checks cooldown and dimension match before starting the bow animation (avoiding visual desync),
     *   while deferring ink checks to the server to avoid false Curios/Advancement sync rejections.
     * - Server performs authoritative Purple Ink & dimension validation.
     */
    @Unique
    private InteractionResult spectrumCartography$beginChannel(Level world, Player user, InteractionHand hand) {
        if (world.isClientSide()) {
            if (user.getCooldowns().isOnCooldown(user.getItemInHand(hand).getItem())) {
                return InteractionResult.FAIL;
            }
            var targetOpt = MapTargetResolver.resolve(user.getOffhandItem(), world);
            if (targetOpt.isEmpty() || !targetOpt.get().dimension().equals(world.dimension())) {
                return InteractionResult.FAIL;
            }
            user.startUsingItem(hand);
            return InteractionResult.CONSUME;
        }

        InkPortalSpawner.CheckResult check = InkPortalSpawner.validate(user);
        if (!check.valid()) {
            if (check.errorMessage() != null) {
                user.displayClientMessage(check.errorMessage(), true);
            }
            world.playSound(null, user.blockPosition(), SpectrumSoundEvents.USE_FAIL, SoundSource.PLAYERS, 1.0F, 1.0F);
            return InteractionResult.FAIL;
        }

        // Begin preloading destination chunks in the background during the 3-second channel
        if (check.target() != null && world instanceof net.minecraft.server.level.ServerLevel originLevel) {
            net.minecraft.server.level.ServerLevel destLevel = originLevel.getServer().getLevel(check.target().dimension());
            if (destLevel != null) {
                InkPortalSpawner.preloadDestinationChunks(destLevel, check.target().x(), check.target().z(), false);
            }
        }

        user.startUsingItem(hand);
        user.displayClientMessage(Component.translatable(
                "message.spectrum_cartography.portal.channeling",
                check.inkCost()
        ).withStyle(ChatFormatting.LIGHT_PURPLE), true);
        return InteractionResult.CONSUME;
    }

    @Override
    public int getUseDuration(ItemStack stack, LivingEntity entity) {
        if (entity instanceof Player player
                && InkPortalSpawner.isPortalUnlocked(player)
                && InkPortalSpawner.hasPortalMapInOffhand(player)) {
            return SpectrumCartographyConfig.getPortalChannelDurationTicks();
        }
        return super.getUseDuration(stack, entity);
    }

    @Override
    public UseAnim getUseAnimation(ItemStack stack) {
        return UseAnim.BOW;
    }

    @Override
    public void onUseTick(Level level, LivingEntity livingEntity, ItemStack stack, int remainingUseDuration) {
        if (!(livingEntity instanceof Player player)
                || !InkPortalSpawner.isPortalUnlocked(player)
                || !InkPortalSpawner.hasPortalMapInOffhand(player)) {
            return;
        }

        int channelDuration = SpectrumCartographyConfig.getPortalChannelDurationTicks();
        int elapsed = channelDuration - remainingUseDuration;
        if (level.isClientSide()) {
            float yawRad = player.getYRot() * Mth.DEG_TO_RAD;
            double cx = player.getX() - Mth.sin(yawRad) * 2.0;
            double cy = player.getY() + 1.15;
            double cz = player.getZ() + Mth.cos(yawRad) * 2.0;
            double angle = elapsed * 0.55;
            double radius = 0.75 * (1.0 - Math.min(0.6, elapsed / (double) channelDuration));

            level.addParticle(SPECTRUM_CHANNEL_DUST, cx + Math.cos(angle) * radius, cy + Math.sin(angle) * radius, cz + Math.sin(angle) * radius, 0, 0.02, 0);
            level.addParticle(ParticleTypes.PORTAL, cx, cy, cz,
                    (level.random.nextDouble() - 0.5) * 0.4,
                    (level.random.nextDouble() - 0.5) * 0.4,
                    (level.random.nextDouble() - 0.5) * 0.4);
        } else if (elapsed % 6 == 0) {
            float pitch = 0.85F + 0.55F * (elapsed / (float) channelDuration);
            level.playSound(null, player.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.6F, pitch);
        }
    }

    @Override
    public ItemStack finishUsingItem(ItemStack stack, Level level, LivingEntity livingEntity) {
        if (!level.isClientSide() && livingEntity instanceof ServerPlayer serverPlayer
                && InkPortalSpawner.isPortalUnlocked(serverPlayer)
                && InkPortalSpawner.hasPortalMapInOffhand(serverPlayer)) {
            if (InkPortalSpawner.spawnPortalPair(serverPlayer)) {
                serverPlayer.getCooldowns().addCooldown(this, InkPortalSpawner.COOLDOWN_TICKS);
            }
        }
        return stack;
    }
}
