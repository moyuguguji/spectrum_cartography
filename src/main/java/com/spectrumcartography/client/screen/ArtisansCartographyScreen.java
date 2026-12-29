package com.spectrumcartography.client.screen;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.math.Axis;
import com.spectrumcartography.SpectrumCartography;
import com.spectrumcartography.atlas.AtlasMapMath;
import com.spectrumcartography.atlas.AtlasMarkedPoint;
import com.spectrumcartography.atlas.AtlasUpgradeHelper;
import com.spectrumcartography.compat.embersatlas.EmbersAtlasBridge;
import com.spectrumcartography.menu.ArtisansCartographyMenu;
import com.spectrumcartography.network.AtlasTableActionPayload;
import com.spectrumcartography.network.AtlasTableSyncPayload;
import com.spectrumcartography.portal.MapTargetResolver;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

public class ArtisansCartographyScreen extends AbstractContainerScreen<ArtisansCartographyMenu> {
    private static final ResourceLocation VANILLA_MAP_BACKGROUND =
            ResourceLocation.withDefaultNamespace("textures/map/map_background.png");
    private static final ResourceLocation TARGET_POINT_ICON =
            ResourceLocation.withDefaultNamespace("textures/map/decorations/target_point.png");
    private static final ResourceLocation VISITED_CHECK_ICON =
            ResourceLocation.fromNamespaceAndPath(SpectrumCartography.MOD_ID, "textures/map/decorations/visited_check.png");
    private static final ResourceLocation RED_X_ICON =
            ResourceLocation.withDefaultNamespace("textures/map/decorations/red_x.png");
    private static final ResourceLocation PLAYER_ICON =
            ResourceLocation.withDefaultNamespace("textures/map/decorations/player.png");
    private static final int GUI_WIDTH = 324;
    private static final int GUI_HEIGHT = 224;
    private static final int MAP_REL_X = 12;
    private static final int MAP_REL_Y = 22;
    private static final int MAP_SIZE = 128;

    private final DynamicTexture mapTexture;
    private final ResourceLocation mapTextureLocation;

    private boolean hasAtlas = false;
    private int upgradeLevel = 0;
    private byte scale = AtlasUpgradeHelper.BASE_SCALE;
    private int searchRadiusChunks = AtlasUpgradeHelper.BASE_SEARCH_RADIUS_CHUNKS;
    private BlockPos displayedCenter = BlockPos.ZERO;
    private ResourceLocation atlasDimension = ResourceLocation.withDefaultNamespace("overworld");
    private Optional<ResourceLocation> targetId = Optional.empty();
    private List<BlockPos> discoveredTargets = new ArrayList<>();
    private Set<BlockPos> visitedTargets = new HashSet<>();
    @Nullable
    private AtlasMarkedPoint serverMarkedPoint = null;

    private boolean hasSelection = false;
    private int selectedX = 0;
    private int selectedY = Integer.MIN_VALUE;
    private int selectedZ = 0;
    private int targetCycleIndex = -1;

    private EditBox nameBox;
    private Button upgradeButton;
    private Button markButton;
    private Button clearButton;
    private Button waypointButton;
    private Button prevTargetButton;
    private Button nextTargetButton;

    public ArtisansCartographyScreen(ArtisansCartographyMenu menu, Inventory playerInventory, Component title) {
        super(menu, playerInventory, title);
        this.imageWidth = GUI_WIDTH;
        this.imageHeight = GUI_HEIGHT;
        this.titleLabelX = 8;
        this.titleLabelY = 6;
        this.inventoryLabelX = ArtisansCartographyMenu.INV_X;
        this.inventoryLabelY = 130;

        this.mapTexture = new DynamicTexture(MAP_SIZE, MAP_SIZE, true);
        this.mapTextureLocation = Minecraft.getInstance().getTextureManager()
                .register(SpectrumCartography.MOD_ID + "_atlas_preview", this.mapTexture);
        clearMapTexture();
    }

    @Override
    protected void init() {
        super.init();

        this.upgradeButton = this.addRenderableWidget(Button.builder(
                Component.translatable("gui.spectrum_cartography.upgrade"),
                btn -> sendAction(AtlasTableActionPayload.Action.UPGRADE, 0, 0, 0, "")
        ).bounds(leftPos + 208, topPos + 21, 106, 18).build());

        this.nameBox = new EditBox(
                this.font,
                leftPos + 152,
                topPos + 68,
                162,
                16,
                Component.translatable("gui.spectrum_cartography.marker_name")
        );
        this.nameBox.setMaxLength(AtlasMarkedPoint.MAX_NAME_LENGTH);
        this.nameBox.setHint(Component.translatable("gui.spectrum_cartography.marker_name_hint"));
        this.addRenderableWidget(this.nameBox);

        this.markButton = this.addRenderableWidget(Button.builder(
                Component.translatable("gui.spectrum_cartography.mark_point"),
                btn -> {
                    if (hasSelection) {
                        sendAction(
                                AtlasTableActionPayload.Action.MARK_POINT,
                                selectedX,
                                selectedY,
                                selectedZ,
                                nameBox.getValue()
                        );
                    }
                }
        ).bounds(leftPos + 152, topPos + 88, 96, 18).build());

        this.clearButton = this.addRenderableWidget(Button.builder(
                Component.translatable("gui.spectrum_cartography.clear_mark"),
                btn -> sendAction(AtlasTableActionPayload.Action.CLEAR_MARK, 0, 0, 0, "")
        ).bounds(leftPos + 252, topPos + 88, 62, 18).build());

        this.waypointButton = this.addRenderableWidget(Button.builder(
                Component.translatable("gui.spectrum_cartography.create_embersatlas_waypoint"),
                btn -> {
                    if (hasSelection) {
                        sendAction(
                                AtlasTableActionPayload.Action.REQUEST_WAYPOINT,
                                selectedX,
                                selectedY,
                                selectedZ,
                                nameBox.getValue()
                        );
                    }
                }
        ).bounds(leftPos + 152, topPos + 110, 162, 18).build());

        this.prevTargetButton = this.addRenderableWidget(Button.builder(
                Component.literal("<"),
                btn -> cycleTarget(-1)
        ).bounds(leftPos + 8, topPos + 194, 18, 18).build());

        this.nextTargetButton = this.addRenderableWidget(Button.builder(
                Component.literal(">"),
                btn -> cycleTarget(1)
        ).bounds(leftPos + 122, topPos + 194, 18, 18).build());

        updateButtonStates();
    }

    @Override
    public void removed() {
        super.removed();
        Minecraft.getInstance().getTextureManager().release(this.mapTextureLocation);
    }

    public void applyServerSync(AtlasTableSyncPayload payload) {
        boolean previouslyHadAtlas = this.hasAtlas;
        this.hasAtlas = payload.hasAtlas();
        this.upgradeLevel = payload.upgradeLevel();
        this.scale = payload.scale();
        this.searchRadiusChunks = payload.searchRadiusChunks();
        this.displayedCenter = payload.displayedCenter();
        this.atlasDimension = payload.dimension();
        this.targetId = payload.targetId();
        this.discoveredTargets = new ArrayList<>(payload.discoveredTargets());
        this.visitedTargets = new HashSet<>(payload.visitedTargets());
        this.serverMarkedPoint = payload.markedPoint().orElse(null);

        updateMapTexture(payload.colors());

        if (!this.hasAtlas) {
            this.hasSelection = false;
            this.targetCycleIndex = -1;
            if (this.nameBox != null) {
                this.nameBox.setValue("");
            }
        } else if (!previouslyHadAtlas || !this.hasSelection) {
            if (this.serverMarkedPoint != null) {
                this.hasSelection = true;
                this.selectedX = this.serverMarkedPoint.pos().getX();
                this.selectedY = this.serverMarkedPoint.pos().getY();
                this.selectedZ = this.serverMarkedPoint.pos().getZ();
                if (this.nameBox != null) {
                    this.nameBox.setValue(this.serverMarkedPoint.name());
                }
            } else if (!this.discoveredTargets.isEmpty()) {
                this.targetCycleIndex = 0;
                selectTarget(this.discoveredTargets.getFirst());
            }
        }

        updateButtonStates();
    }

    private void cycleTarget(int delta) {
        if (discoveredTargets.isEmpty()) {
            return;
        }
        if (targetCycleIndex < 0) {
            targetCycleIndex = 0;
        } else {
            targetCycleIndex = Math.floorMod(targetCycleIndex + delta, discoveredTargets.size());
        }
        selectTarget(discoveredTargets.get(targetCycleIndex));
    }

    private void selectTarget(BlockPos pos) {
        this.hasSelection = true;
        this.selectedX = pos.getX();
        this.selectedY = pos.getY();
        this.selectedZ = pos.getZ();
        if (this.nameBox != null) {
            String suggested = targetId
                    .map(id -> Component.translatable(id.toLanguageKey("structure")).getString())
                    .orElse("");
            this.nameBox.setValue(AtlasMarkedPoint.sanitizeName(suggested));
        }
        updateButtonStates();
    }

    private void sendAction(AtlasTableActionPayload.Action action, int x, int y, int z, String name) {
        PacketDistributor.sendToServer(new AtlasTableActionPayload(
                this.menu.containerId,
                action,
                x,
                y,
                z,
                name
        ));
    }

    private void clearMapTexture() {
        NativeImage pixels = this.mapTexture.getPixels();
        if (pixels == null) {
            return;
        }
        for (int z = 0; z < MAP_SIZE; z++) {
            for (int x = 0; x < MAP_SIZE; x++) {
                // Transparent so the authentic vanilla parchment map background shows through
                pixels.setPixelRGBA(x, z, 0x00000000);
            }
        }
        this.mapTexture.upload();
    }

    private void updateMapTexture(byte[] colors) {
        if (colors == null || colors.length < MAP_SIZE * MAP_SIZE) {
            clearMapTexture();
            return;
        }
        NativeImage pixels = this.mapTexture.getPixels();
        if (pixels == null) {
            return;
        }
        for (int z = 0; z < MAP_SIZE; z++) {
            for (int x = 0; x < MAP_SIZE; x++) {
                int packed = colors[x + z * MAP_SIZE] & 0xFF;
                int abgr = packed == 0 ? 0x00000000 : MapColor.getColorFromPackedId(packed);
                pixels.setPixelRGBA(x, z, abgr);
            }
        }
        this.mapTexture.upload();
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        updateButtonStates();
    }

    private void updateButtonStates() {
        if (upgradeButton == null) {
            return;
        }
        boolean isCreative = minecraft != null && minecraft.player != null && minecraft.player.isCreative();
        boolean hasMapItem = menu.getEmptyMapStack().is(Items.MAP) && !menu.getEmptyMapStack().isEmpty();
        boolean canUpgradeTier = hasAtlas && upgradeLevel < AtlasUpgradeHelper.MAX_UPGRADE_LEVEL;

        upgradeButton.active = canUpgradeTier && (hasMapItem || isCreative);
        if (!hasAtlas) {
            upgradeButton.setTooltip(Tooltip.create(Component.translatable("gui.spectrum_cartography.tooltip.insert_atlas")));
        } else if (upgradeLevel >= AtlasUpgradeHelper.MAX_UPGRADE_LEVEL) {
            upgradeButton.setTooltip(Tooltip.create(Component.translatable("gui.spectrum_cartography.tooltip.max_level")));
        } else {
            int nextChunks = AtlasUpgradeHelper.searchRadiusChunksForLevel(upgradeLevel + 1);
            int nextSearch = AtlasUpgradeHelper.searchRadiusBlocksForLevel(upgradeLevel + 1);
            upgradeButton.setTooltip(Tooltip.create(Component.translatable(
                    "gui.spectrum_cartography.tooltip.next_upgrade",
                    nextChunks, nextSearch
            )));
        }

        markButton.active = hasAtlas && hasSelection;
        clearButton.active = hasAtlas && serverMarkedPoint != null;

        boolean atlasModInstalled = EmbersAtlasBridge.isLoaded();
        waypointButton.active = hasAtlas && hasSelection && atlasModInstalled;
        if (!atlasModInstalled) {
            waypointButton.setTooltip(Tooltip.create(Component.translatable("gui.spectrum_cartography.tooltip.embersatlas_missing")));
        } else {
            waypointButton.setTooltip(Tooltip.create(Component.translatable("gui.spectrum_cartography.tooltip.embersatlas_ready")));
        }

        boolean hasTargets = hasAtlas && !discoveredTargets.isEmpty();
        prevTargetButton.active = hasTargets;
        nextTargetButton.active = hasTargets;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && hasAtlas) {
            int mapLeft = leftPos + MAP_REL_X;
            int mapTop = topPos + MAP_REL_Y;
            if (mouseX >= mapLeft && mouseX < mapLeft + MAP_SIZE && mouseY >= mapTop && mouseY < mapTop + MAP_SIZE) {
                double relX = mouseX - mapLeft;
                double relZ = mouseY - mapTop;
                BlockPos snapped = AtlasMapMath.findNearestTargetAtPixel(
                        discoveredTargets,
                        displayedCenter.getX(),
                        displayedCenter.getZ(),
                        scale,
                        relX,
                        relZ,
                        6.0
                );
                if (snapped != null) {
                    targetCycleIndex = discoveredTargets.indexOf(snapped);
                    selectTarget(snapped);
                } else {
                    int worldX = AtlasMapMath.pixelToWorld(displayedCenter.getX(), scale, (int) relX);
                    int worldZ = AtlasMapMath.pixelToWorld(displayedCenter.getZ(), scale, (int) relZ);
                    this.hasSelection = true;
                    this.selectedX = worldX;
                    this.selectedY = Integer.MIN_VALUE;
                    this.selectedZ = worldZ;
                    this.targetCycleIndex = -1;
                    updateButtonStates();
                }
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (this.nameBox != null && this.nameBox.isFocused()) {
            if (keyCode == 256) { // Escape closes screen
                return super.keyPressed(keyCode, scanCode, modifiers);
            }
            if (this.nameBox.keyPressed(keyCode, scanCode, modifiers)) {
                return true;
            }
            // Prevent inventory key 'E' from closing screen while typing
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        int x = this.leftPos;
        int y = this.topPos;

        // Main panel frame (clean Spectrum-inspired dark amethyst slate with light border)
        graphics.fill(x, y, x + imageWidth, y + imageHeight, 0xFF1F1A2B);
        graphics.fill(x + 2, y + 2, x + imageWidth - 2, y + imageHeight - 2, 0xFF2B243B);
        graphics.renderOutline(x, y, imageWidth, imageHeight, 0xFF7B5EA7);

        // Authentic vanilla parchment map background (140x140 around the 128x128 map pixels)
        int mapLeft = x + MAP_REL_X;
        int mapTop = y + MAP_REL_Y;
        graphics.blit(VANILLA_MAP_BACKGROUND, mapLeft - 6, mapTop - 6, 0, 0, MAP_SIZE + 12, MAP_SIZE + 12, MAP_SIZE + 12, MAP_SIZE + 12);
        graphics.blit(this.mapTextureLocation, mapLeft, mapTop, 0, 0, MAP_SIZE, MAP_SIZE, MAP_SIZE, MAP_SIZE);

        // Render slot backgrounds
        drawSlotBg(graphics, x + ArtisansCartographyMenu.SLOT_ATLAS_X, y + ArtisansCartographyMenu.SLOT_ATLAS_Y);
        drawSlotBg(graphics, x + ArtisansCartographyMenu.SLOT_MAP_X, y + ArtisansCartographyMenu.SLOT_MAP_Y);

        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                drawSlotBg(graphics, x + ArtisansCartographyMenu.INV_X + col * 18, y + ArtisansCartographyMenu.INV_Y + row * 18);
            }
        }
        for (int col = 0; col < 9; col++) {
            drawSlotBg(graphics, x + ArtisansCartographyMenu.INV_X + col * 18, y + ArtisansCartographyMenu.HOTBAR_Y);
        }

        // "+" between atlas and empty map slots
        graphics.drawString(this.font, "+", x + 173, y + 26, 0xFFD8C8FF, false);

        if (hasAtlas) {
            renderMapOverlays(graphics, mapLeft, mapTop);
        } else {
            Component hint = Component.translatable("gui.spectrum_cartography.place_atlas_hint");
            int textW = this.font.width(hint);
            graphics.drawString(this.font, hint, mapLeft + (MAP_SIZE - textW) / 2, mapTop + MAP_SIZE / 2 - 4, 0xFF3A2E4D, false);
        }
    }

    private void drawSlotBg(GuiGraphics graphics, int slotX, int slotY) {
        graphics.fill(slotX - 1, slotY - 1, slotX + 17, slotY + 17, 0xFF14101E);
        graphics.fill(slotX, slotY, slotX + 16, slotY + 16, 0xFF3E3554);
    }

    private void renderMapOverlays(GuiGraphics graphics, int mapLeft, int mapTop) {
        // Center / player marker (vanilla player icon)
        int centerPx = mapLeft + MAP_SIZE / 2;
        int centerPz = mapTop + MAP_SIZE / 2;
        graphics.blit(PLAYER_ICON, centerPx - 4, centerPz - 4, 0, 0, 8, 8, 8, 8);

        // Discovered structure targets: exact vanilla red inverted triangle (target_point.png)
        // matching ArtisansAtlasState's MapDecorationTypes.TARGET_POINT icon and border rotation
        for (BlockPos target : discoveredTargets) {
            double rawPx = AtlasMapMath.worldToPixel(displayedCenter.getX(), scale, target.getX());
            double rawPz = AtlasMapMath.worldToPixel(displayedCenter.getZ(), scale, target.getZ());
            boolean onMap = AtlasMapMath.isWithinMap(rawPx, rawPz);
            int px = mapLeft + (int) Math.round(AtlasMapMath.clampPixel(rawPx));
            int pz = mapTop + (int) Math.round(AtlasMapMath.clampPixel(rawPz));

            float rotDegrees = onMap ? 0.0F : computeOffMapRotationDegrees(rawPx - 64.0, rawPz - 64.0);
            drawRotatedIcon(graphics, TARGET_POINT_ICON, px, pz, rotDegrees);
            if (visitedTargets.contains(target)) {
                // Keep the green checkmark upright directly on top of the red triangle marker
                graphics.blit(VISITED_CHECK_ICON, px - 4, pz - 4, 0, 0, 8, 8, 8, 8);
            }
        }

        // Saved marked point on the atlas (vanilla red_x.png matching MapDecorationTypes.RED_X)
        if (serverMarkedPoint != null && serverMarkedPoint.dimension().equals(atlasDimension)) {
            double rawPx = AtlasMapMath.worldToPixel(displayedCenter.getX(), scale, serverMarkedPoint.pos().getX());
            double rawPz = AtlasMapMath.worldToPixel(displayedCenter.getZ(), scale, serverMarkedPoint.pos().getZ());
            int px = mapLeft + (int) Math.round(AtlasMapMath.clampPixel(rawPx));
            int pz = mapTop + (int) Math.round(AtlasMapMath.clampPixel(rawPz));
            graphics.blit(RED_X_ICON, px - 4, pz - 4, 0, 0, 8, 8, 8, 8);
        }

        // Current selected cursor crosshair (glowing purple selection indicator)
        if (hasSelection) {
            double rawPx = AtlasMapMath.worldToPixel(displayedCenter.getX(), scale, selectedX);
            double rawPz = AtlasMapMath.worldToPixel(displayedCenter.getZ(), scale, selectedZ);
            int px = mapLeft + (int) Math.round(AtlasMapMath.clampPixel(rawPx));
            int pz = mapTop + (int) Math.round(AtlasMapMath.clampPixel(rawPz));
            drawCrosshair(graphics, px, pz, 5, 0xFFD46BFF);
        }
    }

    private static void drawRotatedIcon(GuiGraphics graphics, ResourceLocation texture, int centerX, int centerY, float degrees) {
        var pose = graphics.pose();
        pose.pushPose();
        pose.translate(centerX, centerY, 0.0F);
        if (degrees != 0.0F) {
            pose.mulPose(Axis.ZP.rotationDegrees(degrees));
        }
        graphics.blit(texture, -4, -4, 0, 0, 8, 8, 8, 8);
        pose.popPose();
    }

    /**
     * Matches ArtisansAtlasState.addDecoration border rotation for off-map TARGET_POINT icons.
     */
    private static float computeOffMapRotationDegrees(double scaledX, double scaledZ) {
        double borderRotation;
        if (scaledZ >= 63.0) {
            if (scaledX <= -63.0) {
                borderRotation = -135.0;
            } else if (scaledX >= 63.0) {
                borderRotation = 135.0;
            } else {
                borderRotation = 180.0;
            }
        } else if (scaledZ <= -63.0) {
            if (scaledX <= -63.0) {
                borderRotation = -45.0;
            } else if (scaledX >= 63.0) {
                borderRotation = 45.0;
            } else {
                borderRotation = 0.0;
            }
        } else if (scaledX <= -63.0) {
            borderRotation = -90.0;
        } else {
            borderRotation = 90.0;
        }
        return (float) (borderRotation - 180.0);
    }

    private static void drawCrosshair(GuiGraphics graphics, int cx, int cy, int r, int color) {
        graphics.fill(cx - r, cy, cx + r + 1, cy + 1, color);
        graphics.fill(cx, cy - r, cx + 1, cy + r + 1, color);
        graphics.fill(cx - 1, cy - 1, cx + 2, cy + 2, 0xFFFFFFFF);
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        graphics.drawString(this.font, this.title, this.titleLabelX, this.titleLabelY, 0xFFEEDDFF, false);
        graphics.drawString(this.font, this.playerInventoryTitle, this.inventoryLabelX, this.inventoryLabelY, 0xFFC5B8E0, false);

        if (hasAtlas) {
            int span = AtlasUpgradeHelper.displaySpanBlocks(scale);
            int searchBlocks = searchRadiusChunks * 16;
            graphics.drawString(
                    this.font,
                    Component.translatable("gui.spectrum_cartography.stats_display", upgradeLevel, AtlasUpgradeHelper.MAX_UPGRADE_LEVEL, span, span),
                    152, 44, 0xFFB8E8FF, false
            );
            graphics.drawString(
                    this.font,
                    Component.translatable("gui.spectrum_cartography.stats_search", searchRadiusChunks, searchBlocks),
                    152, 55, 0xFFB8E8FF, false
            );

            // Coordinates + ink cost readout under map
            int mapLeft = leftPos + MAP_REL_X;
            int mapTop = topPos + MAP_REL_Y;
            boolean hoveringMap = mouseX >= mapLeft && mouseX < mapLeft + MAP_SIZE && mouseY >= mapTop && mouseY < mapTop + MAP_SIZE;

            if (hoveringMap) {
                int hx = AtlasMapMath.pixelToWorld(displayedCenter.getX(), scale, mouseX - mapLeft);
                int hz = AtlasMapMath.pixelToWorld(displayedCenter.getZ(), scale, mouseY - mapTop);
                graphics.drawString(
                        this.font,
                        Component.translatable("gui.spectrum_cartography.hover_coords", hx, hz),
                        8, 158, 0xFFE0D0FF, false
                );
            } else if (hasSelection) {
                graphics.drawString(
                        this.font,
                        Component.translatable("gui.spectrum_cartography.selected_coords", selectedX, selectedZ),
                        8, 158, 0xFFE0A8FF, false
                );
            } else {
                graphics.drawString(
                        this.font,
                        Component.translatable("gui.spectrum_cartography.click_map_hint"),
                        8, 158, 0xFFA89CC0, false
                );
            }

            if (hasSelection && minecraft != null && minecraft.player != null) {
                double dist = MapTargetResolver.horizontalDistance(
                        minecraft.player.getX(), minecraft.player.getZ(),
                        selectedX + 0.5, selectedZ + 0.5
                );
                long inkCost = MapTargetResolver.calculatePurpleInkCost(dist);
                graphics.drawString(
                        this.font,
                        Component.translatable("gui.spectrum_cartography.distance_ink", Math.round(dist), inkCost),
                        8, 169, 0xFFD080FF, false
                );
            }

            if (targetId.isPresent()) {
                Component structName = Component.translatable(targetId.get().toLanguageKey("structure"));
                graphics.drawString(
                        this.font,
                        Component.translatable("gui.spectrum_cartography.structure_label", structName),
                        8, 180, 0xFFFFE082, false
                );
            }

            // Target cycle label
            Component cycleLabel = discoveredTargets.isEmpty()
                    ? Component.translatable("gui.spectrum_cartography.no_targets")
                    : Component.translatable(
                            "gui.spectrum_cartography.target_index",
                            (targetCycleIndex >= 0 ? targetCycleIndex + 1 : 0),
                            discoveredTargets.size()
                    );
            int cw = this.font.width(cycleLabel);
            graphics.drawString(this.font, cycleLabel, 8 + (132 - cw) / 2, 199, 0xFFE8DDFF, false);
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        this.renderTooltip(graphics, mouseX, mouseY);

        // Hover tooltip for snapped structure targets on the map
        if (hasAtlas) {
            int mapLeft = leftPos + MAP_REL_X;
            int mapTop = topPos + MAP_REL_Y;
            if (mouseX >= mapLeft && mouseX < mapLeft + MAP_SIZE && mouseY >= mapTop && mouseY < mapTop + MAP_SIZE) {
                BlockPos hoveredTarget = AtlasMapMath.findNearestTargetAtPixel(
                        discoveredTargets,
                        displayedCenter.getX(),
                        displayedCenter.getZ(),
                        scale,
                        mouseX - mapLeft,
                        mouseY - mapTop,
                        5.0
                );
                if (hoveredTarget != null) {
                    List<Component> lines = new ArrayList<>();
                    targetId.ifPresent(id -> lines.add(Component.translatable(id.toLanguageKey("structure")).withStyle(ChatFormatting.GOLD)));
                    lines.add(Component.literal("X: " + hoveredTarget.getX() + ", Z: " + hoveredTarget.getZ()).withStyle(ChatFormatting.GRAY));
                    if (visitedTargets.contains(hoveredTarget)) {
                        lines.add(Component.translatable("gui.spectrum_cartography.target_visited").withStyle(ChatFormatting.GREEN));
                    }
                    lines.add(Component.translatable("gui.spectrum_cartography.click_to_select").withStyle(ChatFormatting.LIGHT_PURPLE));
                    graphics.renderComponentTooltip(this.font, lines, mouseX, mouseY);
                }
            }
        }
    }
}
