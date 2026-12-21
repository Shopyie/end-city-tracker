package com.endtracker.client.detection;

import com.endtracker.client.EndTrackerClient;
import com.endtracker.client.config.EndCityDataStore;
import com.endtracker.client.config.EndCityEntry;
import com.endtracker.client.integration.XaeroIntegration;
import com.endtracker.client.prediction.EndCityPredictor;
import com.endtracker.client.prediction.SeedlessRoutePlanner;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Client-side End City detector, live Elytra/Shulker loot verifier,
 * and continuous navigation controller (both seed-based and seedless corridor routing).
 */
public final class ClientEndCityDetector {

    private static final Logger LOGGER = LoggerFactory.getLogger("EndTracker");

    /** Loot verification cadence: 5 ticks = 0.25s for responsive Elytra pickup detection. */
    private static final int FAST_LOOT_INTERVAL_TICKS = 5;

    /** Chunk scan & route cadence: 40 ticks = 2.0s. */
    private static final int SCAN_INTERVAL_TICKS = 40;

    /** Horizontal scan radius around the player in blocks (~8 chunks). */
    public static final int SCAN_RADIUS = 128;

    /** Minimum distance from (0, 0) to ignore player-built purpur/end rods on the main island. */
    private static final long MIN_CITY_RADIUS_SQ = 900L * 900L;

    public enum LootCheckOutcome {
        NONE,
        LOOTED_ELYTRA,
        PROMPT_EMPTY_SHIP
    }

    private static int fastTickCounter = 0;
    private static int scanTickCounter = 0;
    private static int emptyPredictionChecks = 0;
    private static int lastCheckedTargetX = Integer.MIN_VALUE;
    private static int lastCheckedTargetZ = Integer.MIN_VALUE;
    private static long pendingRevision = -1;
    private static long emptyRevision = -1;
    private static double emptyX, emptyZ;

    private ClientEndCityDetector() {}

    /**
     * Called every client tick from EndTrackerClient.
     */
    public static void onClientTick(Minecraft client) {
        LocalPlayer player = client.player;
        ClientLevel level = client.level;
        if (player == null || level == null) return;

        // End Cities only generate in The End dimension
        if (!level.dimension().equals(Level.END)) return;

        if (++fastTickCounter >= FAST_LOOT_INTERVAL_TICKS) {
            fastTickCounter = 0;
            EndCityDataStore.checkWorldChange();
            scanNearbyLootState(player, level);
        }

        if (++scanTickCounter < SCAN_INTERVAL_TICKS) return;
        scanTickCounter = 0;

        EndCityDataStore.checkWorldChange();

        double px = player.getX();
        double pz = player.getZ();
        int playerX = player.getBlockX();
        int playerZ = player.getBlockZ();

        // 1. Record swept 128x128 corridor cells & flush dirty cell data periodically
        SeedlessRoutePlanner.recordLoadedCells(level, px, pz);
        EndCityDataStore.flushDirtyCellsIfNeeded();

        // 2. Scan loaded chunk sections for End Cities and upgrade late-loading ships
        scanForEndCities(player, level, playerX, playerZ);
        upgradeNearbyShipStatuses(level, px, pz);

        // 3. Active navigation updates (seed prediction OR seedless corridor routing)
        if (EndCityDataStore.isContinuousSearch()) {
            checkContinuousSearch(player, px, pz);
        } else if (EndCityDataStore.isSeedlessRouting()) {
            checkSeedlessRouting(player, px, pz);
        }
    }

    // =====================================================================
    // Live Elytra & Shulker Loot Verification
    // =====================================================================

    private static void scanNearbyLootState(LocalPlayer player, ClientLevel level) {
        double px = player.getX();
        double py = player.getY();
        double pz = player.getZ();

        List<EndCityEntry> nearbyUnvisited = new ArrayList<>();
        for (EndCityEntry entry : EndCityDataStore.getEntries()) {
            if (!entry.visited() && entry.distanceHorizontalTo(px, pz) <= 120.0) {
                nearbyUnvisited.add(entry);
            }
        }
        if (nearbyUnvisited.isEmpty()) {
            return;
        }

        List<BlockPos> elytraFrames = new ArrayList<>();
        try {
            for (Entity entity : level.entitiesForRendering()) {
                if (entity == null || !entity.isAlive()) continue;
                if (entity instanceof ItemFrame frame) {
                    if (!frame.getItem().isEmpty() && frame.getItem().getItem() == Items.ELYTRA) {
                        elytraFrames.add(frame.blockPosition());
                    }
                }
            }
        } catch (RuntimeException failure) {
            LOGGER.warn("[EndTracker] Incomplete entity scan, skipping loot check", failure);
            return;
        }

        for (int idx = 0; idx < nearbyUnvisited.size(); idx++) {
            EndCityEntry entry = nearbyUnvisited.get(idx);

            // Find closest loaded Elytra ItemFrame near this entry
            BlockPos framePos = findClosestPosWithin(elytraFrames, entry.x(), entry.z(), 110.0);
            if (!entry.hasShip() && framePos != null) {
                EndCityEntry upgraded = EndCityDataStore.upgradeEntryToShip(
                        entry.id(), framePos.getX(), framePos.getY(), framePos.getZ());
                if (upgraded != null) {
                    entry = upgraded;
                }
            }

            if (!entry.hasShip()) {
                continue;
            }

            EndCityDataStore.LiveLootState state = EndCityDataStore.getOrCreateLootState(entry.id());
            BlockPos shipFramePos = findClosestPosWithin(elytraFrames, entry.x(), entry.z(), 96.0);
            if (shipFramePos != null) {
                state.hasFramePos = true;
                state.frameX = shipFramePos.getX();
                state.frameY = shipFramePos.getY();
                state.frameZ = shipFramePos.getZ();
                state.missingFrameChecks = 0;
                state.emptyShipChecks = 0;
                EndCityDataStore.markElytraSeen(entry.id());

                double moveDistSq = (double) (entry.x() - shipFramePos.getX()) * (entry.x() - shipFramePos.getX())
                        + (double) (entry.z() - shipFramePos.getZ()) * (entry.z() - shipFramePos.getZ());
                if (moveDistSq > 16.0 * 16.0) {
                    EndCityDataStore.updateEntryPosition(
                            entry.id(), shipFramePos.getX(), shipFramePos.getY(), shipFramePos.getZ());
                }
            } else {
                double frameDist3D = state.hasFramePos
                        ? Math.sqrt(Math.pow(state.frameX - px, 2)
                                + Math.pow(state.frameY - py, 2)
                                + Math.pow(state.frameZ - pz, 2))
                        : Double.MAX_VALUE;
                boolean frameChunkLoaded = state.hasFramePos
                        && level.getChunkSource().getChunk(state.frameX >> 4, state.frameZ >> 4, false) != null;
                double horizDist = entry.distanceHorizontalTo(px, pz);
                double dy = entry.y() - py;
                boolean shipChunkLoaded = level.getChunkSource().getChunk(entry.x() >> 4, entry.z() >> 4, false) != null;

                LootCheckOutcome outcome = evaluateShipMissingFrame(
                        state, entry.elytraSeen(), frameDist3D, frameChunkLoaded, horizDist, dy, shipChunkLoaded);
                if (outcome == LootCheckOutcome.LOOTED_ELYTRA) {
                    completeLootAndAdvance(player, entry, true, "endtracker.msg.looted_elytra");
                } else if (outcome == LootCheckOutcome.PROMPT_EMPTY_SHIP) {
                    sendAlreadyLootedPrompt(player);
                }
            }
        }
    }

    /**
     * Pure testable loot state transition for End Ships when no live Elytra ItemFrame is visible.
     */
    public static LootCheckOutcome evaluateShipMissingFrame(
            EndCityDataStore.LiveLootState state,
            boolean elytraSeenInEntry,
            double playerDistToFrame3D,
            boolean frameChunkLoaded,
            double playerHorizDistToShip,
            double playerDyToShip,
            boolean shipChunkLoaded
    ) {
        if (state == null) return LootCheckOutcome.NONE;

        // Case 1: We previously observed the live Elytra ItemFrame and are still within tracking range
        if (state.hasFramePos) {
            if (playerDistToFrame3D <= 40.0 && frameChunkLoaded) {
                state.missingFrameChecks++;
                if (state.missingFrameChecks >= 2) {
                    return LootCheckOutcome.LOOTED_ELYTRA;
                }
            } else {
                state.missingFrameChecks = 0;
            }
            return LootCheckOutcome.NONE;
        }

        // Case 2: Player is standing right on a ship whose Elytra was already gone
        if (playerHorizDistToShip <= 28.0 && Math.abs(playerDyToShip) <= 36.0 && shipChunkLoaded) {
            state.emptyShipChecks++;
            if (state.emptyShipChecks >= 6 && !state.promptedAlreadyEmpty) {
                state.promptedAlreadyEmpty = true;
                return LootCheckOutcome.PROMPT_EMPTY_SHIP;
            }
        } else {
            state.emptyShipChecks = 0;
        }
        return LootCheckOutcome.NONE;
    }

    private static BlockPos findClosestPosWithin(List<BlockPos> positions, int cx, int cz, double radius) {
        double bestSq = radius * radius;
        BlockPos best = null;
        for (BlockPos p : positions) {
            double dx = p.getX() - cx;
            double dz = p.getZ() - cz;
            double dSq = dx * dx + dz * dz;
            if (dSq <= bestSq) {
                bestSq = dSq;
                best = p;
            }
        }
        return best;
    }

    private static void sendAlreadyLootedPrompt(LocalPlayer player) {
        if (player == null) return;
        String keyLabel = getMarkLootedKeyLabel();
        MutableComponent msg = Component.literal(I18n.get("endtracker.msg.already_looted_prompt", keyLabel) + " ")
                .append(Component.literal(I18n.get("endtracker.msg.btn_done")).setStyle(
                        Style.EMPTY
                                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/et done"))
                                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(I18n.get("endtracker.msg.hover_done"))))
                ));
        player.sendSystemMessage(msg);
    }

    private static String getMarkLootedKeyLabel() {
        return EndTrackerClient.getEnglishKeyLabel(EndTrackerClient.MARK_LOOTED_KEY, "K");
    }

    /**
     * Marks an entry looted, clears active target if it matches, and advances navigation if enabled.
     */
    public static void completeLootAndAdvance(LocalPlayer player, EndCityEntry entry, boolean elytraLooted, String msgKey) {
        if (entry == null) return;

        EndCityEntry updated = EndCityDataStore.markLooted(entry.id(), elytraLooted);
        EndCityEntry ref = updated != null ? updated : entry;

        if (player != null) {
            String label = I18n.get(ref.hasShip() ? "endtracker.label.ship" : "endtracker.label.city").trim();
            player.sendSystemMessage(Component.literal(I18n.get(
                    msgKey,
                    label, ref.x(), ref.y(), ref.z()
            )));
        }

        if (EndCityDataStore.hasTarget() && !EndCityDataStore.isTargetRoute()) {
            boolean matchesId = Objects.equals(EndCityDataStore.getTargetEntryId(), ref.id());
            double tdx = EndCityDataStore.getTargetX() - ref.x();
            double tdz = EndCityDataStore.getTargetZ() - ref.z();
            if (matchesId || (EndCityDataStore.getTargetEntryId() == null
                    && (tdx * tdx + tdz * tdz) < EndCityDataStore.DEDUP_RADIUS * EndCityDataStore.DEDUP_RADIUS)) {
                EndCityDataStore.markCandidateReached(EndCityDataStore.getTargetX(), EndCityDataStore.getTargetZ());
                EndCityDataStore.markCandidateReached(ref.x(), ref.z());
                XaeroIntegration.removeNearbyEstimatedWaypoint(ref.x(), ref.z(), EndCityDataStore.DEDUP_RADIUS);
                EndCityDataStore.clearTarget();

                if (player != null) {
                    if (EndCityDataStore.isContinuousSearch()) {
                        triggerContinuousSearchNow(player);
                    } else if (EndCityDataStore.isSeedlessRouting()) {
                        triggerSeedlessRoutingNow(player);
                    }
                }
            }
        }
    }

    /**
     * Manually confirms that the active or nearest End Ship/City has been looted (/et done or K).
     */
    public static boolean confirmManualLoot(LocalPlayer player) {
        if (player == null || !player.level().dimension().equals(Level.END)) return false;

        EndCityEntry targetEntry = null;
        UUID targetId = EndCityDataStore.getTargetEntryId();
        if (targetId != null) {
            EndCityEntry candidate = EndCityDataStore.findEntryById(targetId);
            if (candidate != null && !candidate.visited()) {
                targetEntry = candidate;
            }
        }
        if (targetEntry == null && EndCityDataStore.hasTarget() && !EndCityDataStore.isTargetRoute()) {
            EndCityEntry candidate = EndCityDataStore.findEntryNear(
                    EndCityDataStore.getTargetX(), EndCityDataStore.getTargetZ(), EndCityDataStore.DEDUP_RADIUS);
            if (candidate != null && !candidate.visited()) {
                targetEntry = candidate;
            }
        }
        if (targetEntry == null || targetEntry.distanceHorizontalTo(player.getX(), player.getZ()) > 160.0) {
            EndCityEntry nearby = EndCityDataStore.findNearestUnvisitedWithin(player.getX(), player.getZ(), 160.0, false);
            if (nearby != null) targetEntry = nearby;
        }

        if (targetEntry != null) {
            completeLootAndAdvance(player, targetEntry, targetEntry.hasShip(), "endtracker.msg.looted_manual");
            return true;
        }

        if (EndCityDataStore.hasTarget() && !EndCityDataStore.isTargetRoute()) {
            int tx = EndCityDataStore.getTargetX();
            int ty = EndCityDataStore.getTargetY();
            int tz = EndCityDataStore.getTargetZ();
            EndCityDataStore.markCandidateReached(tx, tz);
            XaeroIntegration.removeNearbyEstimatedWaypoint(tx, tz, EndCityDataStore.DEDUP_RADIUS);
            EndCityDataStore.clearTarget();
            player.sendSystemMessage(Component.literal(I18n.get("endtracker.msg.looted_manual_target", tx, ty, tz)));
            if (EndCityDataStore.isContinuousSearch()) {
                triggerContinuousSearchNow(player);
            } else if (EndCityDataStore.isSeedlessRouting()) {
                triggerSeedlessRoutingNow(player);
            }
            return true;
        }

        player.sendSystemMessage(Component.literal(I18n.get("endtracker.msg.done_none_nearby")));
        return false;
    }

    // =====================================================================
    // Seed-Based Continuous Auto-Search
    // =====================================================================

    public static void triggerContinuousSearchNow(LocalPlayer player) {
        if (player == null) return;
        checkContinuousSearch(player, player.getX(), player.getZ());
    }

    private static void checkContinuousSearch(LocalPlayer player, double px, double pz) {
        Long seed = EndCityDataStore.getWorldSeed();
        if (seed == null) return;

        if (EndCityDataStore.hasTarget()) {
            if (EndCityDataStore.isTargetRoute()) {
                EndCityDataStore.clearTarget();
            } else if (EndCityDataStore.getTargetEntryId() != null) {
                EndCityEntry entry = EndCityDataStore.findEntryById(EndCityDataStore.getTargetEntryId());
                if (entry != null && !entry.visited() && (!EndCityDataStore.isOnlyShips() || entry.hasShip())) {
                    return; // Stay locked until looted or skipped
                }
                EndCityDataStore.markCandidateReached(EndCityDataStore.getTargetX(), EndCityDataStore.getTargetZ());
                EndCityDataStore.clearTarget();
                emptyPredictionChecks = 0;
            } else {
                int tx = EndCityDataStore.getTargetX();
                int tz = EndCityDataStore.getTargetZ();
                if (tx != lastCheckedTargetX || tz != lastCheckedTargetZ) {
                    lastCheckedTargetX = tx;
                    lastCheckedTargetZ = tz;
                    emptyPredictionChecks = 0;
                }

                EndCityEntry near = EndCityDataStore.findEntryNear(tx, tz, EndCityDataStore.DEDUP_RADIUS);
                if (near != null) {
                    if (!near.visited() && (!EndCityDataStore.isOnlyShips() || near.hasShip())) {
                        EndCityDataStore.setEntryTarget(near);
                        XaeroIntegration.removeNearbyEstimatedWaypoint(tx, tz, EndCityDataStore.DEDUP_RADIUS);
                        emptyPredictionChecks = 0;
                        return; // Locked onto real city until looted
                    } else {
                        EndCityDataStore.markCandidateReached(tx, tz);
                        XaeroIntegration.removeNearbyEstimatedWaypoint(tx, tz, EndCityDataStore.DEDUP_RADIUS);
                        EndCityDataStore.clearTarget();
                        emptyPredictionChecks = 0;
                    }
                } else {
                    double dist = Math.hypot(tx - px, tz - pz);
                    if (dist <= 45.0 && player.level().getChunkSource().hasChunk(tx >> 4, tz >> 4)) {
                        emptyPredictionChecks++;
                        if (emptyPredictionChecks < 3) {
                            return;
                        }
                        EndCityDataStore.markCandidateReached(tx, tz);
                        XaeroIntegration.removeNearbyEstimatedWaypoint(tx, tz, EndCityDataStore.DEDUP_RADIUS);
                        EndCityDataStore.clearTarget();
                        emptyPredictionChecks = 0;
                    } else {
                        emptyPredictionChecks = 0;
                        return;
                    }
                }
            }
        }

        requestPrediction(player, seed, false);
    }

    public static void startPrediction(LocalPlayer player) {
        Long seed = EndCityDataStore.getWorldSeed();
        if (seed != null) requestPrediction(player, seed, true);
    }

    private static void requestPrediction(LocalPlayer player, long seed, boolean initial) {
        long revision = EndCityDataStore.getSearchRevision();
        double px = player.getX(), pz = player.getZ();
        if (pendingRevision == revision) return;
        if (emptyRevision == revision && Math.hypot(px - emptyX, pz - emptyZ) < 128.0
                && EndCityDataStore.findNearestUnvisitedWithin(px, pz, 350.0, true) == null) return;

        Minecraft mc = Minecraft.getInstance();
        boolean ships = EndCityDataStore.isOnlyShips();
        pendingRevision = revision;
        EndCityPredictor.findNearbyPredictionsAsync(seed, px, pz, 15, 3,
                EndCityDataStore.getEntries(), ships, EndCityDataStore.getReachedCandidatesSnapshot())
                .whenCompleteAsync((candidates, error) -> {
                    if (pendingRevision == revision) pendingRevision = -1;
                    if (mc.player != player || !EndCityDataStore.isContinuousSearch()
                            || revision != EndCityDataStore.getSearchRevision() || EndCityDataStore.hasTarget()) return;
                    if (error != null) {
                        LOGGER.error("[EndTracker] Prediction failed", error);
                        return;
                    }
                    // The player may have discovered or looted a city while the worker was running.
                    List<EndCityPredictor.PredictedCity> fresh = candidates.stream()
                            .filter(p -> !EndCityDataStore.isAlreadyLogged(p.blockX(), p.blockZ(), EndCityDataStore.DEDUP_RADIUS))
                            .toList();
                    EndCityEntry saved = EndCityDataStore.findNearestUnvisitedWithin(px, pz,
                            fresh.isEmpty() ? 4800.0 : fresh.getFirst().distanceToPlayer(), true);
                    XaeroIntegration.removeEstimatedWaypoints();
                    if (saved != null) {
                        EndCityDataStore.setEntryTarget(saved);
                        String label = I18n.get(saved.hasShip() ? "endtracker.label.ship" : "endtracker.label.city");
                        player.sendSystemMessage(Component.literal(I18n.get("endtracker.msg.start_saved_target",
                                label, saved.x(), saved.y(), saved.z(), Math.round(saved.distanceHorizontalTo(px, pz)))));
                        return;
                    }
                    if (fresh.isEmpty()) {
                        if (candidates.isEmpty()) {
                            emptyRevision = revision;
                            emptyX = px;
                            emptyZ = pz;
                            player.sendSystemMessage(Component.literal(I18n.get("endtracker.msg.none_nearby")));
                        }
                        return;
                    }
                    EndCityPredictor.PredictedCity next = fresh.getFirst();
                    EndCityDataStore.setTarget(next.blockX(), next.blockY(), next.blockZ(), next.hasShip());
                    emptyPredictionChecks = 0;
                    lastCheckedTargetX = next.blockX();
                    lastCheckedTargetZ = next.blockZ();
                    for (EndCityPredictor.PredictedCity p : fresh) {
                        String name = p.hasShip() ? "End Ship (Est)" : "End City (Est)";
                        XaeroIntegration.addWaypoint(name, p.blockX(), p.blockY(), p.blockZ(), true, p.hasShip());
                    }
                    String label = I18n.get(next.hasShip() ? "endtracker.label.ship" : "endtracker.label.city");
                    String xaero = XaeroIntegration.isXaeroAvailable() ? I18n.get("endtracker.label.xaero_active") : "";
                    player.sendSystemMessage(Component.literal(I18n.get(
                            initial ? "endtracker.msg.start_target_set" : "endtracker.msg.next_target",
                            label, next.blockX(), next.blockY(), next.blockZ(), Math.round(next.distanceToPlayer()), xaero)));
                    if (initial) {
                        player.sendSystemMessage(Component.literal(I18n.get("endtracker.msg.start_auto_hint", getMarkLootedKeyLabel())));
                    }
                }, mc);
    }

    // =====================================================================
    // Seedless Corridor Routing
    // =====================================================================

    public static void triggerSeedlessRoutingNow(LocalPlayer player) {
        if (player == null) return;
        checkSeedlessRouting(player, player.getX(), player.getZ());
    }

    private static void checkSeedlessRouting(LocalPlayer player, double px, double pz) {
        if (EndCityDataStore.hasTarget() && !EndCityDataStore.isTargetRoute()) {
            UUID targetId = EndCityDataStore.getTargetEntryId();
            if (targetId != null) {
                EndCityEntry entry = EndCityDataStore.findEntryById(targetId);
                if (entry != null && !entry.visited() && (!EndCityDataStore.isOnlyShips() || entry.hasShip())) {
                    return; // Stay locked until looted or skipped
                }
            } else {
                EndCityEntry near = EndCityDataStore.findEntryNear(
                        EndCityDataStore.getTargetX(), EndCityDataStore.getTargetZ(), EndCityDataStore.DEDUP_RADIUS);
                if (near != null && !near.visited() && !EndCityDataStore.isSkipped(near) && (!EndCityDataStore.isOnlyShips() || near.hasShip())) {
                    EndCityDataStore.setEntryTarget(near);
                    return;
                }
            }
            EndCityDataStore.clearTarget();
        }

        // Priority: lock onto any nearby unlooted discovered city/ship matching filter
        EndCityEntry nearest = EndCityDataStore.findNearestUnvisitedWithin(px, pz, 350.0, true);
        if (nearest != null) {
            EndCityDataStore.setEntryTarget(nearest);
            XaeroIntegration.removeRouteWaypoints();
            String label = I18n.get(nearest.hasShip() ? "endtracker.label.ship" : "endtracker.label.city").trim();
            player.sendSystemMessage(Component.literal(I18n.get(
                    "endtracker.msg.route_found_city",
                    label, nearest.x(), nearest.y(), nearest.z(),
                    Math.round(nearest.distanceHorizontalTo(px, pz))
            )));
            return;
        }

        boolean needNewRoute = !EndCityDataStore.hasTarget();
        if (!needNewRoute && EndCityDataStore.isTargetRoute()) {
            int tx = EndCityDataStore.getTargetX();
            int tz = EndCityDataStore.getTargetZ();
            double dist = Math.hypot(tx - px, tz - pz);
            boolean nodeSwept = EndCityDataStore.isCellExplored(
                    EndCityDataStore.toCellCoord(tx), EndCityDataStore.toCellCoord(tz));
            if (dist <= SeedlessRoutePlanner.ARRIVAL_RADIUS || nodeSwept) {
                needNewRoute = true;
            }
        }

        if (needNewRoute) {
            SeedlessRoutePlanner.RouteTarget rt = SeedlessRoutePlanner.pickNextCorridorTarget(
                    px, pz,
                    player.getYRot(),
                    EndCityDataStore.getLastRouteDirX(),
                    EndCityDataStore.getLastRouteDirZ(),
                    EndCityDataStore.getExploredCellsSnapshot(),
                    EndCityDataStore.getSkippedRouteNodesSnapshot()
            );
            if (rt != null) {
                EndCityDataStore.setLastRouteDir(rt.dirX(), rt.dirZ());
                EndCityDataStore.setRouteTarget(rt.blockX(), rt.blockY(), rt.blockZ());
                XaeroIntegration.setRouteWaypoint(rt.blockX(), rt.blockY(), rt.blockZ());
            } else {
                XaeroIntegration.removeRouteWaypoints();
                EndCityDataStore.clearTarget();
                player.sendSystemMessage(Component.literal(I18n.get("endtracker.msg.route_none_left")));
            }
        }
    }

    // =====================================================================
    // Chunk Block Scanning
    // =====================================================================

    private static boolean isEndCityBlock(BlockState state) {
        Block b = state.getBlock();
        return b == Blocks.PURPUR_BLOCK
                || b == Blocks.PURPUR_PILLAR
                || b == Blocks.PURPUR_STAIRS
                || b == Blocks.END_ROD
                || b == Blocks.DRAGON_HEAD
                || b == Blocks.DRAGON_WALL_HEAD;
    }

    private static void scanForEndCities(LocalPlayer player, ClientLevel level, int playerX, int playerZ) {
        Minecraft mc = Minecraft.getInstance();
        Long worldSeed = EndCityDataStore.getWorldSeed();
        net.minecraft.server.level.ServerLevel endLevel = null;
        if (mc != null && mc.getSingleplayerServer() != null) {
            endLevel = mc.getSingleplayerServer().getLevel(Level.END);
        }

        int minCx = (playerX - SCAN_RADIUS) >> 4;
        int maxCx = (playerX + SCAN_RADIUS) >> 4;
        int minCz = (playerZ - SCAN_RADIUS) >> 4;
        int maxCz = (playerZ + SCAN_RADIUS) >> 4;

        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                int chunkCenterX = (cx << 4) + 8;
                int chunkCenterZ = (cz << 4) + 8;

                // Ignore central End island to prevent false positives from player-placed End Rods/Purpur
                long distOriginSq = (long) chunkCenterX * chunkCenterX + (long) chunkCenterZ * chunkCenterZ;
                if (distOriginSq < MIN_CITY_RADIUS_SQ) {
                    continue;
                }

                // Skip chunks already inside a logged city's deduplication radius
                if (EndCityDataStore.isAlreadyLogged(chunkCenterX, chunkCenterZ, EndCityDataStore.DEDUP_RADIUS)) {
                    continue;
                }

                LevelChunk chunk = level.getChunkSource().getChunk(cx, cz, false);
                if (chunk == null) {
                    continue;
                }

                LevelChunkSection[] sections = chunk.getSections();
                int minY = chunk.getMinBuildHeight();
                boolean foundInChunk = false;

                for (int sIdx = 0; sIdx < sections.length && !foundInChunk; sIdx++) {
                    LevelChunkSection section = sections[sIdx];
                    if (section == null || section.hasOnlyAir()) continue;
                    int sectionBaseY = minY + (sIdx << 4);
                    if (sectionBaseY + 16 < 48) continue;

                    // Fast O(1) section palette check
                    if (!section.maybeHas(ClientEndCityDetector::isEndCityBlock)) {
                        continue;
                    }

                    // Locate a characteristic block inside this matching section
                    for (int ly = 0; ly < 16 && !foundInChunk; ly++) {
                        for (int lx = 0; lx < 16 && !foundInChunk; lx++) {
                            for (int lz = 0; lz < 16; lz++) {
                                BlockState state = section.getBlockState(lx, ly, lz);
                                if (isEndCityBlock(state)) {
                                    int targetX = (cx << 4) + lx;
                                    int targetY = sectionBaseY + ly;
                                    int targetZ = (cz << 4) + lz;
                                    Block block = state.getBlock();
                                    boolean hasShip = (block == Blocks.DRAGON_HEAD || block == Blocks.DRAGON_WALL_HEAD);

                                    if (worldSeed != null) {
                                        java.util.Optional<EndCityPredictor.ValidationResult> val =
                                                EndCityPredictor.findValidationNearBlock(endLevel, worldSeed, targetX, targetZ);
                                        if (val.isPresent()) {
                                            hasShip = hasShip || val.get().hasShip();
                                            targetX = val.get().cityPos().getX();
                                            targetY = Math.max(val.get().cityPos().getY(), targetY);
                                            targetZ = val.get().cityPos().getZ();
                                        }
                                    }

                                    if (!hasShip) {
                                        BlockPos shipPos = findLoadedShipPosNear(level, targetX, targetZ);
                                        if (shipPos != null) {
                                            hasShip = true;
                                            if (worldSeed == null) {
                                                targetX = shipPos.getX();
                                                targetY = Math.max(shipPos.getY(), 60);
                                                targetZ = shipPos.getZ();
                                            }
                                        }
                                    }

                                    boolean isNew = EndCityDataStore.addEntry(targetX, targetY, targetZ, hasShip);
                                    if (isNew) {
                                        int dist = (int) Math.sqrt(
                                                (targetX - player.getX()) * (targetX - player.getX()) +
                                                (targetZ - player.getZ()) * (targetZ - player.getZ())
                                        );
                                        LOGGER.info("[EndTracker] Auto-detected End City (hasShip={}) near ({}, {}, {}) at ~{} blocks away",
                                                hasShip, targetX, targetY, targetZ, dist);

                                        String label = I18n.get(hasShip ? "endtracker.label.ship" : "endtracker.label.city").trim();
                                        player.sendSystemMessage(Component.literal(I18n.get(
                                                "endtracker.msg.discovered",
                                                label, targetX, targetY, targetZ, dist
                                        )));

                                        // Play quiet discovery chime ONLY when an End City is found
                                        playNotificationSound();

                                        // Immediately snap seedless router onto matching new discovery
                                        if (EndCityDataStore.isSeedlessRouting()
                                                && (!EndCityDataStore.isOnlyShips() || hasShip)
                                                && (!EndCityDataStore.hasTarget() || EndCityDataStore.isTargetRoute())) {
                                            EndCityEntry created = EndCityDataStore.findEntryNear(targetX, targetZ, 24.0);
                                            if (created != null && !created.visited() && !EndCityDataStore.isSkipped(created)) {
                                                EndCityDataStore.setEntryTarget(created);
                                                XaeroIntegration.removeRouteWaypoints();
                                            }
                                        }
                                    }

                                    foundInChunk = true;
                                    break;
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * Checks nearby logged entries without ships to see if the ship's Dragon Head chunks loaded late.
     */
    private static void upgradeNearbyShipStatuses(ClientLevel level, double px, double pz) {
        for (EndCityEntry entry : EndCityDataStore.getEntries()) {
            if (!entry.hasShip() && entry.distanceHorizontalTo(px, pz) <= 140.0) {
                BlockPos shipPos = findLoadedShipPosNear(level, entry.x(), entry.z());
                if (shipPos != null) {
                    EndCityDataStore.upgradeEntryToShip(entry.id(), shipPos.getX(), shipPos.getY(), shipPos.getZ());
                }
            }
        }
    }

    /**
     * Finds the exact block position of a Dragon Head on an End Ship near (centerX, centerZ).
     */
    public static BlockPos findLoadedShipPosNear(ClientLevel level, int centerX, int centerZ) {
        if (level == null) return null;
        int minCx = (centerX - 80) >> 4;
        int maxCx = (centerX + 80) >> 4;
        int minCz = (centerZ - 80) >> 4;
        int maxCz = (centerZ + 80) >> 4;

        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                LevelChunk chunk = level.getChunkSource().getChunk(cx, cz, false);
                if (chunk == null) continue;
                LevelChunkSection[] sections = chunk.getSections();
                int minY = chunk.getMinBuildHeight();
                for (int sIdx = 0; sIdx < sections.length; sIdx++) {
                    LevelChunkSection section = sections[sIdx];
                    if (section == null || section.hasOnlyAir()) continue;
                    if (!section.maybeHas(s -> s.is(Blocks.DRAGON_HEAD) || s.is(Blocks.DRAGON_WALL_HEAD))) {
                        continue;
                    }
                    int sectionBaseY = minY + (sIdx << 4);
                    for (int lx = 0; lx < 16; lx++) {
                        for (int ly = 0; ly < 16; ly++) {
                            for (int lz = 0; lz < 16; lz++) {
                                Block b = section.getBlockState(lx, ly, lz).getBlock();
                                if (b == Blocks.DRAGON_HEAD || b == Blocks.DRAGON_WALL_HEAD) {
                                    return new BlockPos((cx << 4) + lx, sectionBaseY + ly, (cz << 4) + lz);
                                }
                            }
                        }
                    }
                }
            }
        }
        return null;
    }

    /**
     * Checks loaded chunk sections near (centerX, centerZ) for End Ship dragon heads.
     */
    public static boolean hasLoadedShipNear(ClientLevel level, int centerX, int centerZ) {
        return findLoadedShipPosNear(level, centerX, centerZ) != null;
    }

    /**
     * Plays a soft, non-intrusive chime when an End City is discovered.
     */
    public static void playNotificationSound() {
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.getSoundManager() != null) {
                mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_CHIME.value(), 1.1f, 0.35f));
            }
        } catch (Throwable ignored) {}
    }
}
