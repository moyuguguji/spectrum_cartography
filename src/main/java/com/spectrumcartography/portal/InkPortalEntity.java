package com.spectrumcartography.portal;

import com.spectrumcartography.SpectrumCartographyConfig;
import com.spectrumcartography.registry.ModEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.portal.DimensionTransition;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import java.util.List;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

/**
 * Temporary physical portal entity summoned by Spectrum's Paintbrush (inspired by Waystones' Portal Scroll).
 *
 * Outgoing portals last 2 minutes (2400 ticks). The paired 10-minute (12000 ticks) Return Portal
 * is generated lazily at the destination only once a player actually teleports through.
 */
public class InkPortalEntity extends Entity {
    public static final int OUTGOING_DURATION_TICKS = 2 * 60 * 20;  // 2 minutes
    public static final int RETURN_DURATION_TICKS = 10 * 60 * 20;   // 10 minutes
    public static final int TELEPORT_COOLDOWN_TICKS = 60;           // 3 seconds anti-bounce cooldown

    public static final int COLOR_OUTGOING = 0x9B30FF;
    public static final int COLOR_RETURN = 0xE066FF;

    private static final DustParticleOptions DUST_AMBIENT_OUTGOING = makeDust(COLOR_OUTGOING, 1.15F);
    private static final DustParticleOptions DUST_AMBIENT_RETURN = makeDust(COLOR_RETURN, 1.15F);
    private static final DustParticleOptions DUST_BURST_OUTGOING = makeDust(COLOR_OUTGOING, 1.35F);
    private static final DustParticleOptions DUST_BURST_RETURN = makeDust(COLOR_RETURN, 1.35F);

    private static DustParticleOptions makeDust(int rgb, float scale) {
        return new DustParticleOptions(new Vector3f(
                ((rgb >> 16) & 0xFF) / 255.0F,
                ((rgb >> 8) & 0xFF) / 255.0F,
                (rgb & 0xFF) / 255.0F
        ), scale);
    }

    private static final String COOLDOWN_TAG = "spectrum_cartography:portal_cooldown_until";

    private static final EntityDataAccessor<Boolean> DATA_IS_RETURN =
            SynchedEntityData.defineId(InkPortalEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Integer> DATA_REMAINING_TICKS =
            SynchedEntityData.defineId(InkPortalEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<String> DATA_LABEL =
            SynchedEntityData.defineId(InkPortalEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<Integer> DATA_COLOR =
            SynchedEntityData.defineId(InkPortalEntity.class, EntityDataSerializers.INT);

    private long expireGameTime = -1L;
    private ResourceKey<Level> targetDimension = Level.OVERWORLD;
    private double targetX;
    private double targetY;
    private double targetZ;
    private float targetYaw;
    private UUID pairId = UUID.randomUUID();
    private int ageTicks = 0;

    // Deferred destination resolution & lazy Return Portal fields (used by Outgoing Portals)
    private boolean destinationResolved = true;
    private int rawTargetBlockX;
    private int rawTargetBlockZ;
    private boolean hasKnownTargetY = false;
    private int rawKnownTargetY;
    private double destPortalX;
    private double destPortalY;
    private double destPortalZ;

    private boolean returnPortalSpawned = false;
    private ResourceKey<Level> returnOriginDim = Level.OVERWORLD;
    private double returnOriginX;
    private double returnOriginY;
    private double returnOriginZ;
    private float returnOriginYaw;

    public InkPortalEntity(EntityType<? extends InkPortalEntity> type, Level level) {
        super(type, level);
        this.noPhysics = true;
    }

    /**
     * Configures an Outgoing Portal (2 minutes) whose destination safe spot and 10-minute Return Portal
     * are resolved/spawned lazily when a player teleports through (zero destination chunk loading at cast time).
     */
    public void configureOutgoingDeferred(
            ResourceKey<Level> targetDimension,
            int targetBlockX,
            OptionalInt knownTargetY,
            int targetBlockZ,
            float arrivalYaw,
            ResourceKey<Level> originDimension,
            Vec3 originArrivalPos,
            float originArrivalYaw,
            int durationTicks,
            String label,
            UUID pairId
    ) {
        this.targetDimension = targetDimension;
        this.rawTargetBlockX = targetBlockX;
        this.rawTargetBlockZ = targetBlockZ;
        this.hasKnownTargetY = knownTargetY.isPresent();
        this.rawKnownTargetY = knownTargetY.orElse(64);
        this.destinationResolved = false;

        this.targetX = targetBlockX + 0.5;
        this.targetY = this.rawKnownTargetY;
        this.targetZ = targetBlockZ + 0.5;
        this.targetYaw = arrivalYaw;

        this.returnPortalSpawned = false;
        this.returnOriginDim = originDimension;
        this.returnOriginX = originArrivalPos.x;
        this.returnOriginY = originArrivalPos.y;
        this.returnOriginZ = originArrivalPos.z;
        this.returnOriginYaw = originArrivalYaw;

        this.expireGameTime = this.level().getGameTime() + durationTicks;
        this.pairId = pairId;

        this.entityData.set(DATA_IS_RETURN, false);
        this.entityData.set(DATA_REMAINING_TICKS, durationTicks);
        this.entityData.set(DATA_LABEL, label == null ? "" : label);
        this.entityData.set(DATA_COLOR, COLOR_OUTGOING);
    }

    /**
     * Configures a Return Portal (10 minutes) pointing straight back to the origin arrival spot.
     */
    public void configureReturn(
            ResourceKey<Level> originDimension,
            Vec3 originArrivalPos,
            float originArrivalYaw,
            int durationTicks,
            String label,
            UUID pairId
    ) {
        this.targetDimension = originDimension;
        this.targetX = originArrivalPos.x;
        this.targetY = originArrivalPos.y;
        this.targetZ = originArrivalPos.z;
        this.targetYaw = originArrivalYaw;
        this.destinationResolved = true;
        this.returnPortalSpawned = true;
        this.expireGameTime = this.level().getGameTime() + durationTicks;
        this.pairId = pairId;

        this.entityData.set(DATA_IS_RETURN, true);
        this.entityData.set(DATA_REMAINING_TICKS, durationTicks);
        this.entityData.set(DATA_LABEL, label == null ? "" : label);
        this.entityData.set(DATA_COLOR, COLOR_RETURN);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        builder.define(DATA_IS_RETURN, false);
        builder.define(DATA_REMAINING_TICKS, OUTGOING_DURATION_TICKS);
        builder.define(DATA_LABEL, "");
        builder.define(DATA_COLOR, COLOR_OUTGOING);
    }

    public boolean isReturnPortal() {
        return this.entityData.get(DATA_IS_RETURN);
    }

    public int getRemainingTicks() {
        return this.entityData.get(DATA_REMAINING_TICKS);
    }

    public String getPortalLabel() {
        return this.entityData.get(DATA_LABEL);
    }

    public int getPortalColor() {
        return this.entityData.get(DATA_COLOR);
    }

    public int getAgeTicks() {
        return this.ageTicks;
    }

    public UUID getPairId() {
        return this.pairId;
    }

    public boolean isReturnPortalSpawned() {
        return this.returnPortalSpawned;
    }

    @Override
    public void tick() {
        super.tick();
        this.ageTicks++;

        if (this.level().isClientSide()) {
            spawnClientParticles();
            return;
        }

        ServerLevel serverLevel = (ServerLevel) this.level();
        if (this.expireGameTime < 0L) {
            this.expireGameTime = serverLevel.getGameTime() + OUTGOING_DURATION_TICKS;
        }

        long remaining = this.expireGameTime - serverLevel.getGameTime();
        if (remaining <= 0L) {
            closePortal(serverLevel);
            return;
        }

        // Throttle entityData sync to once per second (every tick only during the final 25-tick shrink animation)
        int clampedRemaining = (int) Math.min(Integer.MAX_VALUE, remaining);
        if (clampedRemaining <= 25 || (this.ageTicks % 20 == 0)) {
            this.entityData.set(DATA_REMAINING_TICKS, clampedRemaining);
        }

        // Refresh destination preload ticket periodically for outgoing portals with long configured lifetimes
        if (!isReturnPortal() && remaining > 400L && (this.ageTicks % 1200 == 0)) {
            ServerLevel destLevel = serverLevel.getServer().getLevel(this.targetDimension);
            if (destLevel != null) {
                InkPortalSpawner.preloadDestinationChunks(destLevel, this.rawTargetBlockX, this.rawTargetBlockZ, true);
            }
        }

        // Ambient portal hum every 3 seconds
        if (this.ageTicks % 60 == 0) {
            serverLevel.playSound(null, this.getX(), this.getY() + 1.2, this.getZ(),
                    SoundEvents.PORTAL_AMBIENT, SoundSource.AMBIENT, 0.25F, isReturnPortal() ? 1.35F : 1.05F);
        }

        // Check for entities stepping into the portal every 2 ticks
        if (this.ageTicks >= 10 && (this.ageTicks & 1) == 0) {
            checkAndTeleportEntities(serverLevel);
        }
    }

    private void checkAndTeleportEntities(ServerLevel serverLevel) {
        AABB box = this.getBoundingBox().inflate(0.15, 0.05, 0.15);
        List<Entity> candidates = serverLevel.getEntities(this, box, this::canTeleportEntity);
        if (candidates.isEmpty()) {
            return;
        }

        ServerLevel destLevel = serverLevel.getServer().getLevel(this.targetDimension);
        if (destLevel == null) {
            return;
        }

        long now = serverLevel.getGameTime();
        for (Entity entity : candidates) {
            if (isOnPortalCooldown(entity, now)) {
                continue;
            }
            teleportEntity(serverLevel, destLevel, entity);
        }
    }

    private boolean canTeleportEntity(Entity entity) {
        if (entity == this || entity instanceof InkPortalEntity || !entity.isAlive() || entity.isPassenger()) {
            return false;
        }
        return entity instanceof ServerPlayer || entity instanceof LivingEntity || entity instanceof ItemEntity;
    }

    private static boolean isOnPortalCooldown(Entity entity, long nowGameTime) {
        long until = entity.getPersistentData().getLong(COOLDOWN_TAG);
        return nowGameTime < until;
    }

    private static void applyPortalCooldown(Entity entity, long destGameTime) {
        entity.getPersistentData().putLong(COOLDOWN_TAG, destGameTime + TELEPORT_COOLDOWN_TICKS);
        for (Entity passenger : entity.getPassengers()) {
            passenger.getPersistentData().putLong(COOLDOWN_TAG, destGameTime + TELEPORT_COOLDOWN_TICKS);
        }
    }

    private void ensureDestinationResolved(ServerLevel destLevel) {
        if (this.destinationResolved) {
            return;
        }
        OptionalInt knownY = this.hasKnownTargetY ? OptionalInt.of(this.rawKnownTargetY) : OptionalInt.empty();
        Vec3 destPortalPos = SafeLandingFinder.findSafeDestination(destLevel, this.rawTargetBlockX, knownY, this.rawTargetBlockZ);
        this.destPortalX = destPortalPos.x;
        this.destPortalY = destPortalPos.y;
        this.destPortalZ = destPortalPos.z;

        // Offset arrival slightly in front of the Return Portal spot if safe; otherwise arrive cleanly on it
        Vec3 destOffset = destPortalPos.add(
                -Mth.sin(this.targetYaw * Mth.DEG_TO_RAD) * 1.35,
                0.0,
                Mth.cos(this.targetYaw * Mth.DEG_TO_RAD) * 1.35
        );
        Vec3 arrivalPos = SafeLandingFinder.isSafeStandingSpot(destLevel, BlockPos.containing(destOffset))
                ? destOffset
                : destPortalPos;

        this.targetX = arrivalPos.x;
        this.targetY = arrivalPos.y;
        this.targetZ = arrivalPos.z;
        this.destinationResolved = true;
    }

    private void ensureReturnPortalSpawned(ServerLevel destLevel) {
        if (isReturnPortal() || this.returnPortalSpawned) {
            return;
        }
        InkPortalEntity returnPortal = new InkPortalEntity(ModEntities.INK_PORTAL.get(), destLevel);
        returnPortal.moveTo(this.destPortalX, this.destPortalY, this.destPortalZ, this.targetYaw, 0.0F);
        returnPortal.configureReturn(
                this.returnOriginDim,
                new Vec3(this.returnOriginX, this.returnOriginY, this.returnOriginZ),
                this.returnOriginYaw,
                SpectrumCartographyConfig.getPortalReturnDurationTicks(),
                "",
                this.pairId
        );
        destLevel.addFreshEntity(returnPortal);
        returnPortal.spawnTeleportBurst(destLevel, new Vec3(this.destPortalX, this.destPortalY + 1.2, this.destPortalZ));
        destLevel.playSound(null, this.destPortalX, this.destPortalY + 1.0, this.destPortalZ,
                SoundEvents.PORTAL_TRIGGER, SoundSource.PLAYERS, 0.75F, 1.3F);
        this.returnPortalSpawned = true;
    }

    private void teleportEntity(ServerLevel sourceLevel, ServerLevel destLevel, Entity entity) {
        // Resolve the destination safe spot lazily on first teleport
        ensureDestinationResolved(destLevel);

        double destX = this.targetX;
        double destY = this.targetY;
        double destZ = this.targetZ;

        // Burst particles & sound at departure
        spawnTeleportBurst(sourceLevel, entity.position().add(0, entity.getBbHeight() * 0.5, 0));
        sourceLevel.playSound(null, entity.getX(), entity.getY(), entity.getZ(),
                SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.85F, isReturnPortal() ? 1.25F : 0.95F);

        long destTime = destLevel.getGameTime();
        applyPortalCooldown(entity, destTime);
        entity.resetFallDistance();

        boolean hasPlayerPassenger = false;
        for (Entity passenger : entity.getIndirectPassengers()) {
            if (passenger instanceof ServerPlayer) {
                hasPlayerPassenger = true;
                break;
            }
        }
        if (entity instanceof ServerPlayer serverPlayer) {
            serverPlayer.teleportTo(destLevel, destX, destY, destZ, Set.of(), this.targetYaw, serverPlayer.getXRot());
            applyPortalCooldown(serverPlayer, destTime);
            // Spawn the 10-minute Return Portal once the player has arrived at the destination
            ensureReturnPortalSpawned(destLevel);
        } else if (sourceLevel == destLevel) {
            entity.teleportTo(destX, destY, destZ);
            entity.setYRot(this.targetYaw);
            if (hasPlayerPassenger) {
                ensureReturnPortalSpawned(destLevel);
            }
        } else {
            DimensionTransition transition = new DimensionTransition(
                    destLevel,
                    new Vec3(destX, destY, destZ),
                    Vec3.ZERO,
                    this.targetYaw,
                    entity.getXRot(),
                    DimensionTransition.DO_NOTHING
            );
            Entity moved = entity.changeDimension(transition);
            if (moved != null) {
                applyPortalCooldown(moved, destTime);
            }
            if (hasPlayerPassenger) {
                ensureReturnPortalSpawned(destLevel);
            }
        }

        // Burst particles & sound at arrival
        spawnTeleportBurst(destLevel, new Vec3(destX, destY + 1.0, destZ));
        destLevel.playSound(null, destX, destY, destZ,
                SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.85F, isReturnPortal() ? 1.25F : 0.95F);
    }

    private void closePortal(ServerLevel serverLevel) {
        if (!isReturnPortal()) {
            ServerLevel destLevel = serverLevel.getServer().getLevel(this.targetDimension);
            if (destLevel != null) {
                InkPortalSpawner.releaseDestinationPreload(destLevel, this.rawTargetBlockX, this.rawTargetBlockZ);
            }
        }
        spawnTeleportBurst(serverLevel, this.position().add(0, 1.2, 0));
        serverLevel.playSound(null, this.getX(), this.getY() + 1.2, this.getZ(),
                SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.BLOCKS, 0.9F, 0.65F);
        this.discard();
    }

    @Override
    public void onRemovedFromLevel() {
        super.onRemovedFromLevel();
        if (!this.level().isClientSide() && !isReturnPortal() && this.level() instanceof ServerLevel serverLevel) {
            ServerLevel destLevel = serverLevel.getServer().getLevel(this.targetDimension);
            if (destLevel != null) {
                InkPortalSpawner.releaseDestinationPreload(destLevel, this.rawTargetBlockX, this.rawTargetBlockZ);
            }
        }
    }

    public void spawnTeleportBurst(ServerLevel level, Vec3 center) {
        DustParticleOptions dust = isReturnPortal() ? DUST_BURST_RETURN : DUST_BURST_OUTGOING;
        level.sendParticles(dust, center.x, center.y, center.z, 24, 0.55, 0.9, 0.55, 0.04);
        level.sendParticles(ParticleTypes.PORTAL, center.x, center.y, center.z, 20, 0.45, 0.85, 0.45, 0.25);
    }

    private void spawnClientParticles() {
        DustParticleOptions dust = isReturnPortal() ? DUST_AMBIENT_RETURN : DUST_AMBIENT_OUTGOING;

        float yawRad = this.getYRot() * Mth.DEG_TO_RAD;
        double rightX = Mth.cos(yawRad);
        double rightZ = Mth.sin(yawRad);

        for (int i = 0; i < 2; i++) {
            double angle = this.random.nextDouble() * Math.PI * 2.0;
            double rx = Math.cos(angle) * 0.65;
            double ry = Math.sin(angle) * 1.1;
            double px = this.getX() + rightX * rx + (this.random.nextDouble() - 0.5) * 0.15;
            double py = this.getY() + 1.2 + ry;
            double pz = this.getZ() + rightZ * rx + (this.random.nextDouble() - 0.5) * 0.15;
            this.level().addParticle(dust, px, py, pz, 0.0, 0.02, 0.0);
        }

        if (this.random.nextFloat() < 0.65F) {
            double ox = (this.random.nextDouble() - 0.5) * 0.9;
            double oy = this.random.nextDouble() * 2.2;
            double oz = (this.random.nextDouble() - 0.5) * 0.9;
            this.level().addParticle(
                    ParticleTypes.PORTAL,
                    this.getX() + ox,
                    this.getY() + oy,
                    this.getZ() + oz,
                    -ox * 0.35,
                    (1.1 - oy) * 0.15,
                    -oz * 0.35
            );
        }
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        this.expireGameTime = tag.getLong("ExpireGameTime");
        if (tag.contains("TargetDim")) {
            ResourceLocation dimLoc = ResourceLocation.tryParse(tag.getString("TargetDim"));
            if (dimLoc != null) {
                this.targetDimension = ResourceKey.create(Registries.DIMENSION, dimLoc);
            }
        }
        this.targetX = tag.getDouble("TargetX");
        this.targetY = tag.getDouble("TargetY");
        this.targetZ = tag.getDouble("TargetZ");
        this.targetYaw = tag.getFloat("TargetYaw");
        if (tag.hasUUID("PairId")) {
            this.pairId = tag.getUUID("PairId");
        }

        boolean isReturn = tag.getBoolean("IsReturn");
        this.entityData.set(DATA_IS_RETURN, isReturn);
        this.entityData.set(DATA_LABEL, tag.getString("Label"));
        this.entityData.set(DATA_COLOR, isReturn ? COLOR_RETURN : COLOR_OUTGOING);

        this.destinationResolved = !tag.contains("DestResolved") || tag.getBoolean("DestResolved");
        this.rawTargetBlockX = tag.getInt("RawTargetX");
        this.rawTargetBlockZ = tag.getInt("RawTargetZ");
        this.hasKnownTargetY = tag.getBoolean("HasKnownTargetY");
        this.rawKnownTargetY = tag.getInt("RawKnownTargetY");
        this.destPortalX = tag.getDouble("DestPortalX");
        this.destPortalY = tag.getDouble("DestPortalY");
        this.destPortalZ = tag.getDouble("DestPortalZ");

        this.returnPortalSpawned = tag.getBoolean("ReturnPortalSpawned");
        if (tag.contains("ReturnOriginDim")) {
            ResourceLocation originDimLoc = ResourceLocation.tryParse(tag.getString("ReturnOriginDim"));
            if (originDimLoc != null) {
                this.returnOriginDim = ResourceKey.create(Registries.DIMENSION, originDimLoc);
            }
        }
        this.returnOriginX = tag.getDouble("ReturnOriginX");
        this.returnOriginY = tag.getDouble("ReturnOriginY");
        this.returnOriginZ = tag.getDouble("ReturnOriginZ");
        this.returnOriginYaw = tag.getFloat("ReturnOriginYaw");
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
        tag.putLong("ExpireGameTime", this.expireGameTime);
        tag.putString("TargetDim", this.targetDimension.location().toString());
        tag.putDouble("TargetX", this.targetX);
        tag.putDouble("TargetY", this.targetY);
        tag.putDouble("TargetZ", this.targetZ);
        tag.putFloat("TargetYaw", this.targetYaw);
        tag.putUUID("PairId", this.pairId);
        tag.putBoolean("IsReturn", isReturnPortal());
        tag.putString("Label", getPortalLabel());

        tag.putBoolean("DestResolved", this.destinationResolved);
        tag.putInt("RawTargetX", this.rawTargetBlockX);
        tag.putInt("RawTargetZ", this.rawTargetBlockZ);
        tag.putBoolean("HasKnownTargetY", this.hasKnownTargetY);
        tag.putInt("RawKnownTargetY", this.rawKnownTargetY);
        tag.putDouble("DestPortalX", this.destPortalX);
        tag.putDouble("DestPortalY", this.destPortalY);
        tag.putDouble("DestPortalZ", this.destPortalZ);

        tag.putBoolean("ReturnPortalSpawned", this.returnPortalSpawned);
        tag.putString("ReturnOriginDim", this.returnOriginDim.location().toString());
        tag.putDouble("ReturnOriginX", this.returnOriginX);
        tag.putDouble("ReturnOriginY", this.returnOriginY);
        tag.putDouble("ReturnOriginZ", this.returnOriginZ);
        tag.putFloat("ReturnOriginYaw", this.returnOriginYaw);
    }

    @Override
    public boolean isPickable() {
        return false;
    }

    @Override
    public boolean isPushable() {
        return false;
    }

    @Override
    public boolean shouldBeSaved() {
        return true;
    }
}
