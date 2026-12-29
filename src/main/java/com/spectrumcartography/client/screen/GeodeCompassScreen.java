package com.spectrumcartography.client.screen;

import com.spectrumcartography.compat.embersatlas.EmbersAtlasBridge;
import com.spectrumcartography.geode.GeodeCompassData;
import com.spectrumcartography.geode.GeodeFeatureRegistry;
import com.spectrumcartography.network.GeodeCompassActionPayload;
import com.spectrumcartography.network.GeodeSearchStatusPayload;
import com.spectrumcartography.network.OpenGeodeCompassPayload;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Full-screen translucent UI matching Explorer's Compass Enhance / Nature's Compass layout:
 * - Left column: Start Search, Reset, Sort by, Ember's Atlas Waypoint, live status, Cancel
 * - Top right: translucent filter box (supports name and @modid filtering)
 * - Main area: scrollable translucent geode list with rarity, source ID, and found coordinates
 */
public class GeodeCompassScreen extends Screen {
    private static final int LEFT_COL_X = 10;
    private static final int LEFT_COL_W = 110;
    private static final int LIST_X = 130;
    private static final int LIST_TOP = 40;
    private static final int ROW_HEIGHT = 40;

    private enum SortMode {
        NAME("gui.spectrum_cartography.geode.sort.name"),
        SOURCE("gui.spectrum_cartography.geode.sort.source"),
        RARITY("gui.spectrum_cartography.geode.sort.rarity");

        final String langKey;

        SortMode(String langKey) {
            this.langKey = langKey;
        }

        SortMode next() {
            SortMode[] vals = values();
            return vals[(this.ordinal() + 1) % vals.length];
        }
    }

    private final boolean mainHand;
    private final ResourceLocation dimensionId;
    private final boolean canTeleport;
    private final List<GeodeFeatureRegistry.GeodeEntry> allGeodes;
    private final List<GeodeFeatureRegistry.GeodeEntry> filteredGeodes = new ArrayList<>();

    private GeodeCompassData currentData;
    @Nullable
    private ResourceLocation selectedGeodeId;
    private SortMode sortMode = SortMode.NAME;
    private double scrollAmount = 0.0;

    private EditBox searchTextField;
    private TransparentButton startSearchButton;
    private TransparentButton resetButton;
    private TransparentButton sortByButton;
    private TransparentButton waypointButton;
    private TransparentButton teleportButton;
    private TransparentButton cancelButton;

    public GeodeCompassScreen(OpenGeodeCompassPayload payload) {
        super(Component.translatable("item.spectrum_cartography.geode_compass"));
        this.mainHand = payload.mainHand();
        this.dimensionId = payload.dimensionId();
        this.canTeleport = payload.canTeleport();
        this.allGeodes = new ArrayList<>(payload.geodes());
        this.currentData = payload.currentData();
        this.selectedGeodeId = currentData.targetGeodeId()
                .orElse(allGeodes.isEmpty() ? null : allGeodes.getFirst().id());
        rebuildList("");
    }

    @Override
    protected void init() {
        this.startSearchButton = this.addRenderableWidget(new TransparentButton(
                LEFT_COL_X, 40, LEFT_COL_W, 20,
                Component.translatable("gui.spectrum_cartography.geode.search"),
                btn -> {
                    if (selectedGeodeId != null) {
                        PacketDistributor.sendToServer(new GeodeCompassActionPayload(
                                mainHand,
                                GeodeCompassActionPayload.Action.SEARCH,
                                selectedGeodeId
                        ));
                        this.currentData = this.currentData.withSearching(selectedGeodeId);
                        updateButtons();
                    }
                }
        ));

        this.resetButton = this.addRenderableWidget(new TransparentButton(
                LEFT_COL_X, 65, LEFT_COL_W, 20,
                Component.translatable("gui.spectrum_cartography.geode.reset"),
                btn -> {
                    ResourceLocation id = selectedGeodeId != null ? selectedGeodeId : ResourceLocation.withDefaultNamespace("amethyst_geode");
                    PacketDistributor.sendToServer(new GeodeCompassActionPayload(
                            mainHand,
                            GeodeCompassActionPayload.Action.RESET,
                            id
                    ));
                    this.currentData = GeodeCompassData.EMPTY;
                    updateButtons();
                }
        ));

        this.sortByButton = this.addRenderableWidget(new TransparentButton(
                LEFT_COL_X, 90, LEFT_COL_W, 20,
                sortLabel(),
                btn -> {
                    this.sortMode = this.sortMode.next();
                    btn.setMessage(sortLabel());
                    rebuildList(searchTextField != null ? searchTextField.getValue() : "");
                }
        ));

        this.waypointButton = this.addRenderableWidget(new TransparentButton(
                LEFT_COL_X, 115, LEFT_COL_W, 20,
                Component.translatable("gui.spectrum_cartography.geode.waypoint"),
                btn -> {
                    ResourceLocation targetId = currentData.targetGeodeId().orElse(selectedGeodeId);
                    if (targetId != null) {
                        PacketDistributor.sendToServer(new GeodeCompassActionPayload(
                                mainHand,
                                GeodeCompassActionPayload.Action.CREATE_WAYPOINT,
                                targetId
                        ));
                    }
                }
        ));

        this.cancelButton = this.addRenderableWidget(new TransparentButton(
                LEFT_COL_X, this.height - 30, LEFT_COL_W, 20,
                Component.translatable("gui.cancel"),
                btn -> this.onClose()
        ));

        // Top-right Teleport button (matches Explorer's Compass Enhance / Nature's Compass placement)
        this.teleportButton = this.addRenderableWidget(new TransparentButton(
                this.width - 120, 10, 110, 20,
                Component.translatable("gui.spectrum_cartography.geode.teleport"),
                btn -> {
                    ResourceLocation targetId = currentData.targetGeodeId()
                            .orElse(selectedGeodeId != null ? selectedGeodeId : ResourceLocation.withDefaultNamespace("amethyst_geode"));
                    PacketDistributor.sendToServer(new GeodeCompassActionPayload(
                            mainHand,
                            GeodeCompassActionPayload.Action.TELEPORT,
                            targetId
                    ));
                    this.onClose();
                }
        ));
        this.teleportButton.visible = this.canTeleport;

        int rightReserve = this.canTeleport ? 130 : 10;
        int searchW = Math.max(120, this.width - LIST_X - rightReserve);
        this.searchTextField = new EditBox(
                this.font,
                LIST_X + 6, 16, searchW - 12, 12,
                Component.translatable("gui.spectrum_cartography.geode.filter_hint")
        ) {
            @Override
            public void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
                graphics.fill(LIST_X, 10, LIST_X + searchW, 30, 0x80000000);
                super.renderWidget(graphics, mouseX, mouseY, partialTick);
            }
        };
        this.searchTextField.setBordered(false);
        this.searchTextField.setHint(Component.translatable("gui.spectrum_cartography.geode.filter_hint"));
        this.searchTextField.setResponder(this::rebuildList);
        this.searchTextField.setTextColor(0xFFFFFF);
        this.addRenderableWidget(this.searchTextField);

        updateButtons();
    }

    private Component sortLabel() {
        return Component.translatable("gui.spectrum_cartography.geode.sort_by",
                Component.translatable(sortMode.langKey));
    }

    public void applyStatusUpdate(GeodeSearchStatusPayload payload) {
        this.currentData = switch (payload.state()) {
            case SEARCHING -> this.currentData.withProgress(payload.geodeId(), payload.samplesChecked());
            case FOUND -> this.currentData.withFound(payload.geodeId(), payload.foundPos(), dimensionId, payload.samplesChecked());
            case NOT_FOUND -> this.currentData.withNotFound(payload.geodeId(), payload.samplesChecked());
            case IDLE -> GeodeCompassData.EMPTY;
        };
        updateButtons();
    }

    private void rebuildList(String query) {
        String q = query == null ? "" : query.strip().toLowerCase(Locale.ROOT);
        this.filteredGeodes.clear();
        for (GeodeFeatureRegistry.GeodeEntry entry : allGeodes) {
            if (q.isEmpty()) {
                filteredGeodes.add(entry);
            } else if (q.startsWith("@")) {
                if (entry.id().getNamespace().toLowerCase(Locale.ROOT).contains(q.substring(1))) {
                    filteredGeodes.add(entry);
                }
            } else {
                String display = displayNameOf(entry).toLowerCase(Locale.ROOT);
                if (display.contains(q) || entry.id().toString().toLowerCase(Locale.ROOT).contains(q)) {
                    filteredGeodes.add(entry);
                }
            }
        }

        Comparator<GeodeFeatureRegistry.GeodeEntry> comparator = switch (sortMode) {
            case NAME -> Comparator.comparing(e -> displayNameOf(e).toLowerCase(Locale.ROOT));
            case SOURCE -> Comparator.comparing((GeodeFeatureRegistry.GeodeEntry e) -> e.id().getNamespace())
                    .thenComparing(e -> displayNameOf(e).toLowerCase(Locale.ROOT));
            case RARITY -> Comparator.comparingInt(GeodeFeatureRegistry.GeodeEntry::rarityChance)
                    .thenComparing(e -> displayNameOf(e).toLowerCase(Locale.ROOT));
        };
        this.filteredGeodes.sort(comparator);

        clampScroll();
        if (selectedGeodeId != null && filteredGeodes.stream().noneMatch(e -> e.id().equals(selectedGeodeId))) {
            selectedGeodeId = filteredGeodes.isEmpty() ? null : filteredGeodes.getFirst().id();
        }
        updateButtons();
    }

    private static String displayNameOf(GeodeFeatureRegistry.GeodeEntry entry) {
        return Component.translatableWithFallback(entry.displayNameKey(), entry.fallbackName()).getString();
    }

    private void updateButtons() {
        if (startSearchButton == null) {
            return;
        }
        startSearchButton.active = selectedGeodeId != null;
        resetButton.active = currentData.state() != GeodeCompassData.SearchState.IDLE;

        boolean found = currentData.state() == GeodeCompassData.SearchState.FOUND && currentData.foundPos().isPresent();
        boolean selectedIsFound = found
                && selectedGeodeId != null
                && currentData.targetGeodeId().map(selectedGeodeId::equals).orElse(false);
        boolean atlasLoaded = EmbersAtlasBridge.isLoaded();
        waypointButton.active = selectedIsFound && atlasLoaded;
        if (!atlasLoaded) {
            waypointButton.setTooltip(Tooltip.create(Component.translatable("gui.spectrum_cartography.tooltip.embersatlas_missing")));
        } else {
            waypointButton.setTooltip(Tooltip.create(Component.translatable("gui.spectrum_cartography.tooltip.embersatlas_ready")));
        }

        if (teleportButton != null) {
            teleportButton.visible = this.canTeleport;
            teleportButton.active = this.canTeleport && selectedIsFound;
            if (selectedIsFound) {
                BlockPos pos = currentData.foundPos().get();
                teleportButton.setTooltip(Tooltip.create(Component.translatable(
                        "gui.spectrum_cartography.geode.teleport_tooltip",
                        pos.getX(), pos.getY(), pos.getZ()
                )));
            } else {
                teleportButton.setTooltip(Tooltip.create(Component.translatable(
                        "gui.spectrum_cartography.geode.teleport_disabled_tooltip"
                )));
            }
        }
    }

    private int listWidth() {
        return Math.max(120, this.width - LIST_X - 10);
    }

    private int listHeight() {
        return Math.max(ROW_HEIGHT, this.height - LIST_TOP - 10);
    }

    private int maxScroll() {
        return Math.max(0, filteredGeodes.size() * ROW_HEIGHT - listHeight());
    }

    private void clampScroll() {
        scrollAmount = Math.max(0.0, Math.min(maxScroll(), scrollAmount));
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0) {
            int lw = listWidth();
            int lh = listHeight();
            if (mouseX >= LIST_X && mouseX < LIST_X + lw && mouseY >= LIST_TOP && mouseY < LIST_TOP + lh) {
                int idx = (int) ((mouseY - LIST_TOP + scrollAmount) / ROW_HEIGHT);
                if (idx >= 0 && idx < filteredGeodes.size()) {
                    selectedGeodeId = filteredGeodes.get(idx).id();
                    updateButtons();
                    return true;
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (maxScroll() > 0) {
            scrollAmount -= scrollY * 22.0;
            clampScroll();
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == 256) { // Esc
            this.onClose();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        // No-op: background is drawn explicitly at the very start of render() so MC 1.21.1's
        // Gaussian blur pass NEVER blurs our custom title, status, or geode list.
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        // Blur only the game world behind the UI (keeps all text, list rows, and buttons razor sharp)
        super.renderBackground(graphics, mouseX, mouseY, partialTick);

        int listW = listWidth();
        int listH = listHeight();

        // Title above left button column
        graphics.drawCenteredString(this.font, this.title, LEFT_COL_X + LEFT_COL_W / 2, 14, 0xFFFFFF);
        Component dimLabel = Component.literal(dimensionId.getPath()).withStyle(ChatFormatting.GRAY);
        graphics.drawCenteredString(this.font, dimLabel, LEFT_COL_X + LEFT_COL_W / 2, 25, 0xBBBBBB);

        // Status readout in left column below buttons
        renderLeftStatus(graphics);

        // Scrollable translucent list panel
        graphics.fill(LIST_X, LIST_TOP, LIST_X + listW, LIST_TOP + listH, 0x70000000);
        graphics.enableScissor(LIST_X, LIST_TOP, LIST_X + listW, LIST_TOP + listH);

        if (filteredGeodes.isEmpty()) {
            Component empty = Component.translatable("gui.spectrum_cartography.geode.none_available");
            graphics.drawCenteredString(this.font, empty, LIST_X + listW / 2, LIST_TOP + listH / 2 - 4, 0xBBBBBB);
        } else {
            int firstVisible = Math.max(0, (int) (scrollAmount / ROW_HEIGHT));
            int lastVisible = Math.min(filteredGeodes.size() - 1, (int) ((scrollAmount + listH) / ROW_HEIGHT));
            for (int i = firstVisible; i <= lastVisible; i++) {
                GeodeFeatureRegistry.GeodeEntry entry = filteredGeodes.get(i);
                int rowTop = LIST_TOP + (int) Math.round(i * ROW_HEIGHT - scrollAmount);
                boolean selected = entry.id().equals(selectedGeodeId);
                boolean hovered = mouseX >= LIST_X && mouseX < LIST_X + listW && mouseY >= rowTop && mouseY < rowTop + ROW_HEIGHT;
                boolean isCurrentTarget = currentData.targetGeodeId().isPresent() && currentData.targetGeodeId().get().equals(entry.id());

                int bg = selected ? 0xA0000000 : (hovered ? 0x65000000 : 0x30000000);
                graphics.fill(LIST_X + 2, rowTop + 2, LIST_X + listW - 6, rowTop + ROW_HEIGHT - 2, bg);
                if (selected) {
                    graphics.renderOutline(LIST_X + 2, rowTop + 2, listW - 8, ROW_HEIGHT - 4, 0xFFD0D0D0);
                }

                Component name = Component.translatableWithFallback(entry.displayNameKey(), entry.fallbackName());
                int nameColor = isCurrentTarget && currentData.state() == GeodeCompassData.SearchState.FOUND ? 0x55FF55 : 0xFFFFFF;
                graphics.drawString(this.font, name, LIST_X + 8, rowTop + 6, nameColor, true);

                // Source mod / registry ID
                graphics.drawString(this.font, entry.id().toString(), LIST_X + 8, rowTop + 17, 0xB8B8B8, false);

                // Right side: rarity chance
                String rarity = "1/" + entry.rarityChance();
                graphics.drawString(this.font, rarity, LIST_X + listW - 12 - this.font.width(rarity), rowTop + 6, 0xDDDDDD, false);

                // If this entry is the current found/searching target, show status & coords on line 3
                if (isCurrentTarget) {
                    Component detail = buildEntryStatus(entry);
                    if (detail != null) {
                        graphics.drawString(this.font, detail, LIST_X + 8, rowTop + 28, 0xEEEEEE, false);
                    }
                }
            }
        }

        graphics.disableScissor();

        // Subtle scrollbar
        int max = maxScroll();
        if (max > 0) {
            int trackX = LIST_X + listW - 4;
            graphics.fill(trackX, LIST_TOP, trackX + 3, LIST_TOP + listH, 0x40000000);
            int thumbH = Math.max(18, (int) ((double) listH * listH / (filteredGeodes.size() * ROW_HEIGHT)));
            int thumbY = LIST_TOP + (int) ((scrollAmount / max) * (listH - thumbH));
            graphics.fill(trackX, thumbY, trackX + 3, thumbY + thumbH, 0xCCFFFFFF);
        }

        // Draw all widgets (buttons + search box) crisply on top
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private void renderLeftStatus(GuiGraphics graphics) {
        int y = 148;
        int w = LEFT_COL_W;
        Component status = switch (currentData.state()) {
            case SEARCHING -> Component.translatable("gui.spectrum_cartography.geode.status_searching", currentData.samplesChecked())
                    .withStyle(ChatFormatting.AQUA);
            case FOUND -> {
                if (currentData.foundPos().isPresent()) {
                    BlockPos pos = currentData.foundPos().get();
                    long dist = this.minecraft != null && this.minecraft.player != null
                            ? Math.round(Math.sqrt(this.minecraft.player.blockPosition().distSqr(pos)))
                            : 0L;
                    yield Component.translatable("gui.spectrum_cartography.geode.status_found",
                            pos.getX(), pos.getY(), pos.getZ(), dist).withStyle(ChatFormatting.GREEN);
                }
                yield Component.translatable("gui.spectrum_cartography.geode.status_idle").withStyle(ChatFormatting.GRAY);
            }
            case NOT_FOUND -> Component.translatable("gui.spectrum_cartography.geode.status_not_found")
                    .withStyle(ChatFormatting.RED);
            default -> Component.translatable("gui.spectrum_cartography.geode.status_idle").withStyle(ChatFormatting.GRAY);
        };
        graphics.drawWordWrap(this.font, status, LEFT_COL_X, y, w, 0xFFFFFF);
    }

    @Nullable
    private Component buildEntryStatus(GeodeFeatureRegistry.GeodeEntry entry) {
        return switch (currentData.state()) {
            case SEARCHING -> Component.translatable("gui.spectrum_cartography.geode.status_searching", currentData.samplesChecked())
                    .withStyle(ChatFormatting.AQUA);
            case FOUND -> {
                if (currentData.foundPos().isPresent()) {
                    BlockPos pos = currentData.foundPos().get();
                    long dist = this.minecraft != null && this.minecraft.player != null
                            ? Math.round(Math.sqrt(this.minecraft.player.blockPosition().distSqr(pos)))
                            : 0L;
                    yield Component.translatable("gui.spectrum_cartography.geode.status_found",
                            pos.getX(), pos.getY(), pos.getZ(), dist).withStyle(ChatFormatting.GREEN);
                }
                yield null;
            }
            case NOT_FOUND -> Component.translatable("gui.spectrum_cartography.geode.status_not_found")
                    .withStyle(ChatFormatting.RED);
            default -> null;
        };
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    /**
     * Flat translucent button matching Explorer's Compass / Nature's Compass visual style.
     */
    private static final class TransparentButton extends Button {
        TransparentButton(int x, int y, int width, int height, Component message, OnPress onPress) {
            super(x, y, width, height, message, onPress, DEFAULT_NARRATION);
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            if (!this.visible) {
                return;
            }
            int bg;
            int textColor;
            if (!this.active) {
                bg = 0x45000000;
                textColor = 0x808080;
            } else if (this.isHoveredOrFocused()) {
                bg = 0xB0000000;
                textColor = 0xFFFFA0;
            } else {
                bg = 0x80000000;
                textColor = 0xFFFFFF;
            }
            graphics.fill(this.getX(), this.getY(), this.getX() + this.getWidth(), this.getY() + this.getHeight(), bg);
            graphics.drawCenteredString(
                    Minecraft.getInstance().font,
                    this.getMessage(),
                    this.getX() + this.getWidth() / 2,
                    this.getY() + (this.getHeight() - 8) / 2,
                    textColor
            );
        }
    }
}
