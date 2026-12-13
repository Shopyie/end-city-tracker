package com.endtracker.client.render;

import com.endtracker.client.EndTrackerClient;
import com.endtracker.client.config.EndCityDataStore;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;
import org.joml.Matrix3x2fStack;

/**
 * Renders the localized EndTracker navigation &amp; standby HUD overlay in Minecraft 26.3.
 */
public final class EndTrackerHud implements HudElement {

    private static final int MIN_PANEL_WIDTH = 152;
    private static final int ACTIVE_PANEL_HEIGHT = 82;
    private static final int STANDBY_PANEL_HEIGHT = 60;
    private static final int MARGIN = 10;

    // Colors (ARGB)
    private static final int BG_COLOR      = 0x90000000;
    private static final int BORDER_COLOR  = 0xFF4A90D9;
    private static final int SHIP_COLOR    = 0xFFFFAA00;
    private static final int TEXT_COLOR    = 0xFFFFFFFF;
    private static final int ACCENT_COLOR  = 0xFF55FF55;
    private static final int ARROW_COLOR   = 0xFF4A90D9;
    private static final int TITLE_COLOR   = 0xFFFFAA00;
    private static final int DIM_COLOR     = 0xFFAAAAAA;

    // Brief preview window when toggling HUD on outside The End with no active target
    private static volatile long standbyPreviewUntilMs = 0L;

    public static void toggleHud() {
        setHudEnabled(!EndCityDataStore.isHudEnabled());
    }

    public static void setHudEnabled(boolean enabled) {
        EndCityDataStore.setHudEnabled(enabled);
        if (enabled) {
            standbyPreviewUntilMs = System.currentTimeMillis() + 12_000L;
        }

        Minecraft client = Minecraft.getInstance();
        if (client != null && client.player != null) {
            if (enabled) {
                if (EndCityDataStore.hasTarget()) {
                    client.player.sendSystemMessage(Component.literal(I18n.get(
                            "endtracker.msg.hud_on_target",
                            EndCityDataStore.getTargetX(), EndCityDataStore.getTargetY(), EndCityDataStore.getTargetZ()
                    )));
                } else {
                    client.player.sendSystemMessage(Component.literal(I18n.get("endtracker.msg.hud_on_empty")));
                }
            } else {
                client.player.sendSystemMessage(Component.literal(I18n.get("endtracker.msg.hud_off")));
            }
        }
    }

    private static String getToggleKeyLabel() {
        try {
            String key = EndTrackerClient.TOGGLE_HUD_KEY.getTranslatedKeyMessage().getString();
            if (key != null && !key.isBlank()) {
                return key;
            }
        } catch (Throwable ignored) {}
        return "H";
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor extractor, DeltaTracker deltaTracker) {
        if (!EndCityDataStore.isHudEnabled()) return;

        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.level == null) return;
        if (client.debugEntries != null && client.debugEntries.isOverlayVisible()) return;

        boolean hasTarget = EndCityDataStore.hasTarget();
        boolean inEnd = client.level.dimension().equals(Level.END);

        if (!hasTarget && !inEnd && System.currentTimeMillis() > standbyPreviewUntilMs) {
            return;
        }

        extractor.nextStratum();

        if (hasTarget) {
            renderActiveTargetPanel(extractor, client.player, client.font);
        } else {
            renderStandbyPanel(extractor, client.font, inEnd);
        }
    }

    private static void renderActiveTargetPanel(GuiGraphicsExtractor extractor, LocalPlayer player, Font font) {
        double dx = EndCityDataStore.getTargetX() - player.getX();
        double dz = EndCityDataStore.getTargetZ() - player.getZ();
        double dy = EndCityDataStore.getTargetY() - player.getY();
        double distance3D = Math.sqrt(dx * dx + dy * dy + dz * dz);
        double distanceHorizontal = Math.sqrt(dx * dx + dz * dz);

        double targetAngleDeg = Math.toDegrees(Math.atan2(-dx, dz));
        double playerYaw = player.getYRot();
        float relativeAngle = (float) (targetAngleDeg - playerYaw);

        boolean isShip = EndCityDataStore.isTargetShip();
        int currentBorder = isShip ? SHIP_COLOR : BORDER_COLOR;
        int currentArrow = isShip ? SHIP_COLOR : ARROW_COLOR;

        String titlePrefix = I18n.get(isShip ? "endtracker.hud.title_ship" : "endtracker.hud.title_city");
        int titleColor = isShip ? SHIP_COLOR : (EndCityDataStore.isContinuousSearch() ? 0xFF55FFFF : TITLE_COLOR);
        String titleLine = titlePrefix + (EndCityDataStore.isContinuousSearch() ? " [AUTO]" : "");

        String distLine = I18n.get("endtracker.hud.blocks", Math.round(distance3D));
        String coordLine = String.format("(%d, %d, %d)",
                EndCityDataStore.getTargetX(), EndCityDataStore.getTargetY(), EndCityDataStore.getTargetZ());
        String typeLabel = I18n.get(isShip ? "endtracker.hud.tag_elytra" : "endtracker.hud.tag_no_ship");
        String horizLine = String.format("H: %d  %s", Math.round(distanceHorizontal), typeLabel);
        String hintLine = I18n.get("endtracker.hud.toggle_hint", getToggleKeyLabel());

        // Size panel dynamically so long coordinates never overlap the compass arrow
        int leftTextMax = Math.max(
                Math.max(font.width(distLine), font.width(coordLine)),
                Math.max(font.width(horizLine), font.width(hintLine))
        );
        int neededWidth = Math.max(MIN_PANEL_WIDTH, Math.max(font.width(titleLine) + 12, leftTextMax + 46));
        int screenWidth = extractor.guiWidth();
        int panelWidth = Math.min(neededWidth, Math.max(MIN_PANEL_WIDTH, screenWidth - MARGIN * 2));
        int panelX = Math.max(MARGIN, screenWidth - panelWidth - MARGIN);
        int panelY = MARGIN;

        // Border & Background
        extractor.fill(panelX - 1, panelY - 1, panelX + panelWidth + 1, panelY + ACTIVE_PANEL_HEIGHT + 1, currentBorder);
        extractor.fill(panelX, panelY, panelX + panelWidth, panelY + ACTIVE_PANEL_HEIGHT, BG_COLOR);

        // Title & Separator
        extractor.text(font, titleLine, panelX + 5, panelY + 4, titleColor, true);
        extractor.fill(panelX + 4, panelY + 16, panelX + panelWidth - 4, panelY + 17, currentBorder);

        // Distance & Coords
        extractor.text(font, distLine, panelX + 5, panelY + 22, ACCENT_COLOR, true);
        extractor.text(font, coordLine, panelX + 5, panelY + 34, TEXT_COLOR, true);
        extractor.text(font, horizLine, panelX + 5, panelY + 46, DIM_COLOR, true);

        // Compass arrow on the right
        int arrowCenterX = panelX + panelWidth - 20;
        int arrowCenterY = panelY + 42;
        drawCompassArrow(extractor, arrowCenterX, arrowCenterY, relativeAngle, currentArrow);

        // Keybind hint
        extractor.text(font, hintLine, panelX + 5, panelY + ACTIVE_PANEL_HEIGHT - 14, DIM_COLOR, true);
    }

    private static void renderStandbyPanel(GuiGraphicsExtractor extractor, Font font, boolean inEnd) {
        boolean onlyShips = EndCityDataStore.isOnlyShips();
        boolean hasSeed = EndCityDataStore.getCachedWorldSeed() != null;
        int totalSaved = EndCityDataStore.getEntryCount();
        long unvisited = EndCityDataStore.getUnvisitedCount(true);

        int border = onlyShips ? SHIP_COLOR : BORDER_COLOR;
        String title = I18n.get(onlyShips ? "endtracker.hud.standby_ships" : "endtracker.hud.standby_all");
        int titleColor = onlyShips ? SHIP_COLOR : 0xFF55FFFF;

        String seedTag = I18n.get(hasSeed ? "endtracker.hud.seed_ok" : "endtracker.hud.seed_none");
        String statusLine = I18n.get("endtracker.hud.saved_status", totalSaved, unvisited, seedTag);
        String actionLine = I18n.get(hasSeed ? "endtracker.hud.hint_start" : "endtracker.hud.hint_seed");
        String footerLine = I18n.get(
                inEnd ? "endtracker.hud.footer_no_target" : "endtracker.hud.footer_standby",
                getToggleKeyLabel()
        );

        int maxLineW = Math.max(
                Math.max(font.width(title), font.width(statusLine)),
                Math.max(font.width(actionLine), font.width(footerLine))
        );
        int screenWidth = extractor.guiWidth();
        int panelWidth = Math.min(Math.max(MIN_PANEL_WIDTH, maxLineW + 12), Math.max(MIN_PANEL_WIDTH, screenWidth - MARGIN * 2));
        int panelX = Math.max(MARGIN, screenWidth - panelWidth - MARGIN);
        int panelY = MARGIN;

        extractor.fill(panelX - 1, panelY - 1, panelX + panelWidth + 1, panelY + STANDBY_PANEL_HEIGHT + 1, border);
        extractor.fill(panelX, panelY, panelX + panelWidth, panelY + STANDBY_PANEL_HEIGHT, BG_COLOR);

        extractor.text(font, title, panelX + 5, panelY + 4, titleColor, true);
        extractor.fill(panelX + 4, panelY + 16, panelX + panelWidth - 4, panelY + 17, border);

        extractor.text(font, statusLine, panelX + 5, panelY + 21, TEXT_COLOR, true);
        extractor.text(font, actionLine, panelX + 5, panelY + 33, ACCENT_COLOR, true);
        extractor.text(font, footerLine, panelX + 5, panelY + STANDBY_PANEL_HEIGHT - 13, DIM_COLOR, true);
    }

    private static void drawCompassArrow(GuiGraphicsExtractor extractor, int cx, int cy, float angle, int color) {
        Matrix3x2fStack pose = extractor.pose();

        pose.pushMatrix();
        pose.translate(cx, cy);
        pose.rotate((float) Math.toRadians(angle));

        // Arrow tip
        extractor.fill(-1, -12, 2, -9, color);
        // Arrow head
        extractor.fill(-3, -9, 4, -6, color);
        extractor.fill(-5, -6, 6, -3, color);
        // Arrow shaft
        extractor.fill(-2, -3, 3, 8, color);
        // Arrow tail
        extractor.fill(-4, 8, 5, 10, color);

        pose.popMatrix();
    }
}
