package com.endtracker.client.render;

import com.endtracker.client.EndTrackerClient;
import com.endtracker.client.config.EndCityDataStore;
import com.endtracker.client.config.EndCityEntry;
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
 * Renders the localized EndTracker navigation, standby, and corridor radar HUD overlays in Minecraft 26.2.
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
    private static final int ROUTE_COLOR   = 0xFF33DDDD;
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
        return EndTrackerClient.getEnglishKeyLabel(EndTrackerClient.TOGGLE_HUD_KEY, "H");
    }

    private static String getMarkLootedKeyLabel() {
        return EndTrackerClient.getEnglishKeyLabel(EndTrackerClient.MARK_LOOTED_KEY, "K");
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

        int panelBottomY = hasTarget
                ? renderActiveTargetPanel(extractor, client.player, client.font)
                : renderStandbyPanel(extractor, client.font, inEnd);

        if (inEnd && EndCityDataStore.shouldShowRadar()) {
            renderCorridorRadar(extractor, client.player, client.font, panelBottomY + 6);
        }
    }

    private static int renderActiveTargetPanel(GuiGraphicsExtractor extractor, LocalPlayer player, Font font) {
        int tx = EndCityDataStore.getTargetX();
        int ty = EndCityDataStore.getTargetY();
        int tz = EndCityDataStore.getTargetZ();

        double dx = tx - player.getX();
        double dz = tz - player.getZ();
        double dy = ty - player.getY();
        double distance3D = Math.sqrt(dx * dx + dy * dy + dz * dz);
        double distanceHorizontal = Math.sqrt(dx * dx + dz * dz);

        double targetAngleDeg = Math.toDegrees(Math.atan2(-dx, dz));
        double playerYaw = player.getYRot();
        float relativeAngle = (float) (targetAngleDeg - playerYaw);

        boolean isRoute = EndCityDataStore.isTargetRoute();
        boolean isShip = EndCityDataStore.isTargetShip();

        int currentBorder;
        int currentArrow;
        int titleColor;
        String titleLine;
        String distLine = I18n.get("endtracker.hud.blocks", Math.round(distance3D));
        String coordLine = String.format("(%d, %d, %d)", tx, ty, tz);
        String line3;
        String hintLine;

        if (isRoute) {
            currentBorder = ROUTE_COLOR;
            currentArrow = ROUTE_COLOR;
            titleColor = ROUTE_COLOR;
            titleLine = I18n.get("endtracker.hud.title_route");
            line3 = I18n.get("endtracker.hud.route_swept", EndCityDataStore.getExploredCellCount());
            hintLine = I18n.get("endtracker.hud.route_footer", getToggleKeyLabel());
        } else {
            currentBorder = isShip ? SHIP_COLOR : BORDER_COLOR;
            currentArrow = isShip ? SHIP_COLOR : ARROW_COLOR;

            String titlePrefix = I18n.get(isShip ? "endtracker.hud.title_ship" : "endtracker.hud.title_city");
            titleColor = isShip ? SHIP_COLOR : (EndCityDataStore.isContinuousSearch() ? 0xFF55FFFF : TITLE_COLOR);
            String modeSuffix = EndCityDataStore.isContinuousSearch()
                    ? " [AUTO]"
                    : (EndCityDataStore.isSeedlessRouting() ? " [ROUTE]" : "");
            titleLine = titlePrefix + modeSuffix;

            EndCityEntry targetEntry = EndCityDataStore.findEntryById(EndCityDataStore.getTargetEntryId());
            if (targetEntry == null) {
                targetEntry = EndCityDataStore.findEntryNear(tx, tz, EndCityDataStore.DEDUP_RADIUS);
            }

            String typeLabel;
            if (targetEntry != null && targetEntry.hasShip()) {
                typeLabel = I18n.get(targetEntry.elytraSeen() ? "endtracker.hud.tag_ready" : "endtracker.hud.tag_elytra");
            } else if (targetEntry != null) {
                typeLabel = I18n.get("endtracker.hud.tag_no_ship");
            } else {
                typeLabel = I18n.get(isShip ? "endtracker.hud.tag_elytra" : "endtracker.hud.tag_no_ship");
            }

            line3 = String.format("H: %d  %s", Math.round(distanceHorizontal), typeLabel);

            if (targetEntry != null && !targetEntry.visited()) {
                hintLine = I18n.get("endtracker.hud.loot_hint", getToggleKeyLabel(), getMarkLootedKeyLabel());
            } else {
                hintLine = I18n.get("endtracker.hud.toggle_hint", getToggleKeyLabel());
            }
        }

        int leftTextMax = Math.max(
                Math.max(font.width(distLine), font.width(coordLine)),
                Math.max(font.width(line3), font.width(hintLine))
        );
        int neededWidth = Math.max(MIN_PANEL_WIDTH, Math.max(font.width(titleLine) + 12, leftTextMax + 46));
        int screenWidth = extractor.guiWidth();
        int panelWidth = Math.min(neededWidth, Math.max(MIN_PANEL_WIDTH, screenWidth - MARGIN * 2));
        int panelX = Math.max(MARGIN, screenWidth - panelWidth - MARGIN);
        int panelY = MARGIN;

        extractor.fill(panelX - 1, panelY - 1, panelX + panelWidth + 1, panelY + ACTIVE_PANEL_HEIGHT + 1, currentBorder);
        extractor.fill(panelX, panelY, panelX + panelWidth, panelY + ACTIVE_PANEL_HEIGHT, BG_COLOR);

        extractor.text(font, titleLine, panelX + 5, panelY + 4, titleColor, true);
        extractor.fill(panelX + 4, panelY + 16, panelX + panelWidth - 4, panelY + 17, currentBorder);

        extractor.text(font, distLine, panelX + 5, panelY + 22, ACCENT_COLOR, true);
        extractor.text(font, coordLine, panelX + 5, panelY + 34, TEXT_COLOR, true);
        extractor.text(font, line3, panelX + 5, panelY + 46, DIM_COLOR, true);

        int arrowCenterX = panelX + panelWidth - 20;
        int arrowCenterY = panelY + 42;
        drawCompassArrow(extractor, arrowCenterX, arrowCenterY, relativeAngle, currentArrow);

        extractor.text(font, hintLine, panelX + 5, panelY + ACTIVE_PANEL_HEIGHT - 14, DIM_COLOR, true);
        return panelY + ACTIVE_PANEL_HEIGHT + 1;
    }

    private static int renderStandbyPanel(GuiGraphicsExtractor extractor, Font font, boolean inEnd) {
        boolean onlyShips = EndCityDataStore.isOnlyShips();
        boolean hasSeed = EndCityDataStore.getCachedWorldSeed() != null;
        int totalSaved = EndCityDataStore.getEntryCount();
        long unvisited = EndCityDataStore.getUnvisitedCount(true);

        int border = onlyShips ? SHIP_COLOR : BORDER_COLOR;
        String title = I18n.get(onlyShips ? "endtracker.hud.standby_ships" : "endtracker.hud.standby_all");
        int titleColor = onlyShips ? SHIP_COLOR : 0xFF55FFFF;

        String seedTag = I18n.get(hasSeed ? "endtracker.hud.seed_ok" : "endtracker.hud.seed_none");
        String statusLine = I18n.get("endtracker.hud.saved_status", totalSaved, unvisited, seedTag);
        String actionLine = I18n.get(hasSeed ? "endtracker.hud.hint_start" : "endtracker.hud.hint_seedless");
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
        return panelY + STANDBY_PANEL_HEIGHT + 1;
    }

    private static void renderCorridorRadar(GuiGraphicsExtractor extractor, LocalPlayer player, Font font, int startY) {
        int availH = extractor.guiHeight() - startY - MARGIN;
        if (availH < 90) {
            return;
        }
        int cellPx = availH >= 138 ? 6 : 4;

        final int radius = 8;
        final int gridCells = radius * 2 + 1; // 17x17 cells = 2176x2176 blocks
        int gridPx = gridCells * cellPx;

        String titleText = I18n.get("endtracker.hud.radar_title");
        String countText = String.valueOf(EndCityDataStore.getExploredCellCount());
        int headerW = font.width(titleText) + font.width(countText) + 14;

        String legSwept = I18n.get("endtracker.hud.radar_swept");
        String legShip = I18n.get("endtracker.hud.radar_ship");
        String legNext = I18n.get("endtracker.hud.radar_next");
        int legendW = 5 + font.width(legSwept) + 8 + font.width(legShip) + 8 + font.width(legNext) + 8 + 10;

        int boxW = Math.max(gridPx + 8, Math.max(114, Math.max(headerW, legendW)));
        int boxH = 14 + gridPx + 13;
        int boxX = Math.max(MARGIN, extractor.guiWidth() - boxW - MARGIN);
        int gridX = boxX + (boxW - gridPx) / 2;
        int gridY = startY + 14;

        int borderColor = EndCityDataStore.isSeedlessRouting() ? ROUTE_COLOR : BORDER_COLOR;
        extractor.fill(boxX - 1, startY - 1, boxX + boxW + 1, startY + boxH + 1, borderColor);
        extractor.fill(boxX, startY, boxX + boxW, startY + boxH, 0xAA080B14);

        // Header
        extractor.text(font, titleText, boxX + 4, startY + 3, ROUTE_COLOR, true);
        extractor.text(font, countText, boxX + boxW - font.width(countText) - 4, startY + 3, 0xFFCCCCCC, true);
        extractor.fill(boxX + 3, startY + 12, boxX + boxW - 3, startY + 13, 0x55336688);

        double px = player.getX();
        double pz = player.getZ();
        int pCellX = EndCityDataStore.toCellCoord(px);
        int pCellZ = EndCityDataStore.toCellCoord(pz);
        int cellSize = EndCityDataStore.CORRIDOR_CELL_SIZE;

        // 17x17 corridor cells
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                int cx = pCellX + dx;
                int cz = pCellZ + dz;
                int rx = gridX + (dx + radius) * cellPx;
                int ry = gridY + (dz + radius) * cellPx;

                int wx = cx * cellSize + (cellSize / 2);
                int wz = cz * cellSize + (cellSize / 2);

                if (EndCityDataStore.isCellExplored(cx, cz)) {
                    extractor.fill(rx, ry, rx + cellPx, ry + cellPx, 0xBB1E8F5E);
                    if (cellPx >= 4) {
                        extractor.fill(rx + 1, ry + 1, rx + cellPx - 1, ry + cellPx - 1, 0xDD2EB872);
                    }
                } else if ((long) wx * wx + (long) wz * wz < 1020L * 1020L) {
                    extractor.fill(rx, ry, rx + cellPx, ry + cellPx, 0x553B162C);
                } else {
                    extractor.fill(rx, ry, rx + cellPx, ry + cellPx, 0x55101420);
                    if ((cx & 1) == 0 && (cz & 1) == 0) {
                        int dotX = rx + cellPx / 2;
                        int dotY = ry + cellPx / 2;
                        extractor.fill(dotX, dotY, dotX + 1, dotY + 1, 0x44446688);
                    }
                }
            }
        }

        double minBlockX = (pCellX - radius) * (double) cellSize;
        double minBlockZ = (pCellZ - radius) * (double) cellSize;
        double blocksPerCell = cellSize;

        // Discovered city/ship dots
        for (EndCityEntry entry : EndCityDataStore.getEntries()) {
            int dotX = (int) Math.round(gridX + ((entry.x() - minBlockX) / blocksPerCell) * cellPx);
            int dotZ = (int) Math.round(gridY + ((entry.z() - minBlockZ) / blocksPerCell) * cellPx);
            if (dotX < gridX || dotX >= gridX + gridPx || dotZ < gridY || dotZ >= gridY + gridPx) {
                continue;
            }
            if (entry.hasShip() && !entry.visited()) {
                int sx = clamp(dotX - 2, gridX, gridX + gridPx - 4);
                int sz = clamp(dotZ - 2, gridY, gridY + gridPx - 4);
                extractor.fill(sx, sz, sx + 4, sz + 4, 0xFFFFBB00);
                extractor.fill(sx + 1, sz + 1, sx + 3, sz + 3, 0xFFFFFFAA);
            } else if (entry.hasShip()) {
                int sx = clamp(dotX - 1, gridX, gridX + gridPx - 3);
                int sz = clamp(dotZ - 1, gridY, gridY + gridPx - 3);
                extractor.fill(sx, sz, sx + 3, sz + 3, 0xFF999999);
            } else if (!entry.visited()) {
                int sx = clamp(dotX - 1, gridX, gridX + gridPx - 3);
                int sz = clamp(dotZ - 1, gridY, gridY + gridPx - 3);
                extractor.fill(sx, sz, sx + 3, sz + 3, 0xFFCC44FF);
            } else {
                int sx = clamp(dotX - 1, gridX, gridX + gridPx - 2);
                int sz = clamp(dotZ - 1, gridY, gridY + gridPx - 2);
                extractor.fill(sx, sz, sx + 2, sz + 2, 0xFF777777);
            }
        }

        int pDotX = clamp((int) Math.round(gridX + ((px - minBlockX) / blocksPerCell) * cellPx), gridX + 1, gridX + gridPx - 2);
        int pDotZ = clamp((int) Math.round(gridY + ((pz - minBlockZ) / blocksPerCell) * cellPx), gridY + 1, gridY + gridPx - 2);

        // Active navigation target overlay
        if (EndCityDataStore.hasTarget()) {
            int tx = EndCityDataStore.getTargetX();
            int tz = EndCityDataStore.getTargetZ();
            int rawTx = (int) Math.round(gridX + ((tx - minBlockX) / blocksPerCell) * cellPx);
            int rawTz = (int) Math.round(gridY + ((tz - minBlockZ) / blocksPerCell) * cellPx);
            int clampedTx = clamp(rawTx, gridX + 1, gridX + gridPx - 3);
            int clampedTz = clamp(rawTz, gridY + 1, gridY + gridPx - 3);

            int targetColor;
            int lineColor;
            if (EndCityDataStore.isTargetRoute()) {
                targetColor = 0xFF00FFFF;
                lineColor = 0xAA00FFFF;
            } else if (EndCityDataStore.isTargetShip()) {
                targetColor = 0xFFFFDD33;
                lineColor = 0xAAFFDD33;
            } else {
                targetColor = 0xFF55FFFF;
                lineColor = 0xAA55FFFF;
            }

            for (int step = 1; step <= 4; step++) {
                double t = step * 0.2;
                int lx = (int) Math.round(pDotX + (clampedTx - pDotX) * t);
                int lz = (int) Math.round(pDotZ + (clampedTz - pDotZ) * t);
                extractor.fill(lx, lz, lx + 1, lz + 1, lineColor);
            }

            int boxTx = clamp(clampedTx - 1, gridX, gridX + gridPx - 4);
            int boxTz = clamp(clampedTz - 1, gridY, gridY + gridPx - 4);
            extractor.fill(boxTx, boxTz, boxTx + 4, boxTz + 4, targetColor);
        }

        // Player center marker + yaw heading dot
        extractor.fill(pDotX - 1, pDotZ - 1, pDotX + 2, pDotZ + 2, 0xFFFFFFFF);
        extractor.fill(pDotX, pDotZ, pDotX + 1, pDotZ + 1, 0xFFFF3333);
        double yawRad = Math.toRadians(player.getYRot());
        int tipX = (int) Math.round(pDotX - Math.sin(yawRad) * 4.0);
        int tipZ = (int) Math.round(pDotZ + Math.cos(yawRad) * 4.0);
        if (tipX >= gridX && tipX < gridX + gridPx && tipZ >= gridY && tipZ < gridY + gridPx) {
            extractor.fill(tipX, tipZ, tipX + 1, tipZ + 1, 0xFFFFFFFF);
        }

        // Compact legend
        int legY = startY + boxH - 10;
        int curX = boxX + 4;
        extractor.fill(curX, legY + 2, curX + 4, legY + 6, 0xDD2EB872);
        curX += 6;
        extractor.text(font, legSwept, curX, legY, DIM_COLOR, false);
        curX += font.width(legSwept) + 5;

        extractor.fill(curX, legY + 2, curX + 4, legY + 6, 0xFFFFBB00);
        curX += 6;
        extractor.text(font, legShip, curX, legY, DIM_COLOR, false);
        curX += font.width(legShip) + 5;

        extractor.fill(curX, legY + 2, curX + 4, legY + 6, 0xFF00FFFF);
        curX += 6;
        extractor.text(font, legNext, curX, legY, DIM_COLOR, false);
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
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
