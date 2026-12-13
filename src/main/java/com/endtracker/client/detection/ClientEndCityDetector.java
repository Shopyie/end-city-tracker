package com.endtracker.client.detection;

import com.endtracker.client.config.EndCityDataStore;
import com.endtracker.client.config.EndCityEntry;
import com.endtracker.client.integration.XaeroIntegration;
import com.endtracker.client.prediction.EndCityPredictor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Client-side auto-detection of End Cities by fast chunk-section palette scanning,
 * plus auto-marking visited structures and continuous auto-navigation.
 */
public final class ClientEndCityDetector {

    private static final Logger LOGGER = LoggerFactory.getLogger("EndTracker");

    /** Ticks between scans. 40 ticks = 2 seconds at 20 TPS (responsive for Elytra flight). */
    private static final int SCAN_INTERVAL_TICKS = 40;

    /** Horizontal scan radius around the player in blocks (~8 chunks). */
    public static final int SCAN_RADIUS = 128;

    /** Minimum distance from (0, 0) to ignore player-built purpur/end rods on the main island. */
    private static final long MIN_CITY_RADIUS_SQ = 900L * 900L;

    /** Horizontal distance within which a saved unvisited End City is auto-marked as visited. */
    public static final double VISIT_AUTO_RADIUS = 90.0;

    private static int tickCounter = 0;
    private static final AtomicBoolean isSearchingAsync = new AtomicBoolean(false);

    private ClientEndCityDetector() {}

    /**
     * Called every client tick from EndTrackerClient.
     */
    public static void onClientTick(Minecraft client) {
        tickCounter++;
        if (tickCounter < SCAN_INTERVAL_TICKS) return;
        tickCounter = 0;

        LocalPlayer player = client.player;
        ClientLevel level = client.level;
        if (player == null || level == null) return;

        // End Cities only generate in the End dimension
        if (!level.dimension().equals(Level.END)) return;

        EndCityDataStore.checkWorldChange();

        double px = player.getX();
        double pz = player.getZ();
        int playerX = player.getBlockX();
        int playerZ = player.getBlockZ();

        // 1. Auto-mark nearby unvisited saved cities as visited (2D horizontal distance)
        checkNearbyVisited(player, px, pz);

        // 2. Scan loaded chunk sections via fast palette lookup for End City blocks
        scanForEndCities(player, level, playerX, playerZ);

        // 3. Continuous Search / Auto-Navigation to unvisited predicted End Cities
        if (EndCityDataStore.isContinuousSearch()) {
            checkContinuousSearch(player, px, pz);
        }
    }

    /**
     * Immediately triggers a continuous-search target refresh (e.g. after /et skip or /et ships on).
     */
    public static void triggerContinuousSearchNow(LocalPlayer player) {
        if (player == null) return;
        checkContinuousSearch(player, player.getX(), player.getZ());
    }

    private static void checkContinuousSearch(LocalPlayer player, double px, double pz) {
        Long seed = EndCityDataStore.getWorldSeed();
        if (seed == null) return;

        // Check if active target exists (independent of HUD visibility)
        if (EndCityDataStore.hasTarget()) {
            int tx = EndCityDataStore.getTargetX();
            int tz = EndCityDataStore.getTargetZ();
            double dx = tx - px;
            double dz = tz - pz;
            double dist = Math.sqrt(dx * dx + dz * dz);

            if (dist <= VISIT_AUTO_RADIUS) {
                EndCityDataStore.markCandidateReached(tx, tz);
                XaeroIntegration.removeNearbyEstimatedWaypoint(tx, tz, 140.0);
                EndCityDataStore.clearTarget();
            } else {
                return;
            }
        }

        // Target was reached or cleared: find the NEXT closest candidate asynchronously
        if (isSearchingAsync.compareAndSet(false, true)) {
            final String worldKeySnapshot = EndCityDataStore.getCurrentWorldKey();
            final boolean onlyShipsSnapshot = EndCityDataStore.isOnlyShips();
            final List<EndCityEntry> existingSnapshot = EndCityDataStore.getEntries();
            final List<long[]> reachedSnapshot = EndCityDataStore.getReachedCandidatesSnapshot();

            EndCityPredictor.findNearbyPredictionsAsync(
                            seed, px, pz, 15, 3, existingSnapshot, onlyShipsSnapshot, reachedSnapshot
                    )
                    .thenAccept(candidates -> {
                        Minecraft mc = Minecraft.getInstance();
                        if (mc != null) {
                            mc.execute(() -> {
                                try {
                                    LocalPlayer currentPlayer = mc.player;
                                    if (currentPlayer == null
                                            || !EndCityDataStore.isContinuousSearch()
                                            || !Objects.equals(worldKeySnapshot, EndCityDataStore.getCurrentWorldKey())) {
                                        return;
                                    }

                                    if (!candidates.isEmpty()) {
                                        EndCityPredictor.PredictedCity next = candidates.get(0);
                                        EndCityDataStore.setTarget(next.blockX(), next.blockY(), next.blockZ(), next.hasShip());

                                        // Refresh Xaero estimated waypoints
                                        XaeroIntegration.removeEstimatedWaypoints();
                                        for (EndCityPredictor.PredictedCity p : candidates) {
                                            String name = p.hasShip() ? "End Ship (Est)" : "End City (Est)";
                                            XaeroIntegration.addWaypoint(name, p.blockX(), p.blockY(), p.blockZ(), true, p.hasShip());
                                        }

                                        String shipLabel = I18n.get(next.hasShip() ? "endtracker.label.ship" : "endtracker.label.city");
                                        currentPlayer.sendSystemMessage(Component.literal(I18n.get(
                                                "endtracker.msg.next_target",
                                                shipLabel,
                                                next.blockX(), next.blockY(), next.blockZ(),
                                                Math.round(next.distanceToPlayer())
                                        )));
                                    } else {
                                        currentPlayer.sendSystemMessage(Component.literal(I18n.get("endtracker.msg.none_nearby")));
                                    }
                                } finally {
                                    isSearchingAsync.set(false);
                                }
                            });
                        } else {
                            isSearchingAsync.set(false);
                        }
                    })
                    .exceptionally(t -> {
                        isSearchingAsync.set(false);
                        LOGGER.error("[EndTracker] Error during async search: {}", t.getMessage());
                        return null;
                    });
        }
    }

    private static void checkNearbyVisited(LocalPlayer player, double px, double pz) {
        for (EndCityEntry entry : EndCityDataStore.getEntries()) {
            if (!entry.visited() && entry.distanceHorizontalTo(px, pz) <= VISIT_AUTO_RADIUS) {
                EndCityDataStore.markVisited(entry.id());

                String label = I18n.get(entry.hasShip() ? "endtracker.label.ship" : "endtracker.label.city").trim();
                player.sendSystemMessage(Component.literal(I18n.get(
                        "endtracker.msg.reached",
                        label, entry.x(), entry.y(), entry.z()
                )));

                // If currently navigating to this city (regardless of HUD visibility), clear the target
                if (EndCityDataStore.hasTarget()) {
                    double tdx = EndCityDataStore.getTargetX() - entry.x();
                    double tdz = EndCityDataStore.getTargetZ() - entry.z();
                    if (tdx * tdx + tdz * tdz < 110.0 * 110.0) {
                        EndCityDataStore.markCandidateReached(EndCityDataStore.getTargetX(), EndCityDataStore.getTargetZ());
                        EndCityDataStore.clearTarget();
                    }
                }
            }
        }
    }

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
                int minY = chunk.getMinY();
                boolean foundInChunk = false;

                for (int sIdx = 0; sIdx < sections.length && !foundInChunk; sIdx++) {
                    LevelChunkSection section = sections[sIdx];
                    if (section == null || section.hasOnlyAir()) continue;
                    int sectionBaseY = minY + (sIdx << 4);
                    if (sectionBaseY + 16 < 48) continue;

                    // Fast O(1) section palette check — skips 99.9% of chunks with zero allocation
                    if (!section.maybeHas(ClientEndCityDetector::isEndCityBlock)) {
                        continue;
                    }

                    // Locate a characteristic block inside this matching section
                    for (int ly = 0; ly < 16 && !foundInChunk; ly += 2) {
                        for (int lx = 0; lx < 16 && !foundInChunk; lx += 2) {
                            for (int lz = 0; lz < 16; lz += 2) {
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
                                            hasShip = val.get().hasShip();
                                            targetX = val.get().cityPos().getX();
                                            targetY = Math.max(val.get().cityPos().getY(), targetY);
                                            targetZ = val.get().cityPos().getZ();
                                        }
                                    }

                                    if (!hasShip && hasLoadedShipNear(level, targetX, targetZ)) {
                                        hasShip = true;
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
     * Checks loaded chunk sections near (centerX, centerZ) via fast palette lookup for
     * End Ship dragon heads (fallback when world seed is unknown on multiplayer servers).
     */
    public static boolean hasLoadedShipNear(ClientLevel level, int centerX, int centerZ) {
        if (level == null) return false;
        int minCx = (centerX - 80) >> 4;
        int maxCx = (centerX + 80) >> 4;
        int minCz = (centerZ - 80) >> 4;
        int maxCz = (centerZ + 80) >> 4;

        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                LevelChunk chunk = level.getChunkSource().getChunk(cx, cz, false);
                if (chunk == null) continue;
                for (LevelChunkSection section : chunk.getSections()) {
                    if (section == null || section.hasOnlyAir()) continue;
                    if (!section.maybeHas(s -> s.is(Blocks.DRAGON_HEAD) || s.is(Blocks.DRAGON_WALL_HEAD))) {
                        continue;
                    }
                    for (int lx = 0; lx < 16; lx++) {
                        for (int ly = 0; ly < 16; ly++) {
                            for (int lz = 0; lz < 16; lz++) {
                                Block b = section.getBlockState(lx, ly, lz).getBlock();
                                if (b == Blocks.DRAGON_HEAD || b == Blocks.DRAGON_WALL_HEAD) {
                                    return true;
                                }
                            }
                        }
                    }
                }
            }
        }
        return false;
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
