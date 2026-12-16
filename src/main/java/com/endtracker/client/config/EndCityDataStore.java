package com.endtracker.client.config;

import com.endtracker.client.integration.XaeroIntegration;
import com.google.gson.*;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Client-local data store for discovered End Cities, swept corridor cells, world seed, and navigation state.
 */
public final class EndCityDataStore {

    private static final Logger LOGGER = LoggerFactory.getLogger("EndTracker");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final int SCHEMA_VERSION = 2;

    /** Radius in blocks within which two detections are treated as the same End City. */
    public static final double DEDUP_RADIUS = 140.0;

    /** Size of one corridor cell in blocks (128x128 = 8x8 chunks). */
    public static final int CORRIDOR_CELL_SIZE = 128;
    private static final int MAX_EXPLORED_CELLS = 50_000;
    private static final long DIRTY_CELL_FLUSH_INTERVAL_MS = 15_000L;

    public enum RadarMode {
        AUTO, ON, OFF
    }

    /** Transient live tracking state for an active nearby ship Elytra verification. */
    public static final class LiveLootState {
        public volatile boolean hasFramePos;
        public volatile int frameX, frameY, frameZ;
        public volatile int missingFrameChecks;
        public volatile int emptyShipChecks;
        public volatile boolean promptedAlreadyEmpty;
    }

    // In-memory entries
    private static final CopyOnWriteArrayList<EndCityEntry> entries = new CopyOnWriteArrayList<>();

    // Predicted target coordinates recently reached in continuous search (prevents re-targeting loops)
    private static final CopyOnWriteArrayList<long[]> reachedCandidates = new CopyOnWriteArrayList<>();

    // Persisted swept corridor cells packed as (cellX, cellZ)
    private static final Set<Long> exploredCells = ConcurrentHashMap.newKeySet();
    private static volatile boolean cellsDirty = false;
    private static volatile long lastSaveTimeMs = 0L;

    // Current active world key (e.g., "sp_world", "mp_example.com")
    private static volatile String currentWorldKey = null;

    // Optional world seed for mathematical structure prediction
    private static volatile Long worldSeed = null;

    // Filter to target only End Cities with Ships (Elytra)
    private static volatile boolean onlyShips = false;

    // Navigation target (persisted per world when targeting a city, transient when routing)
    private static volatile boolean hasTarget = false;
    private static volatile int targetX, targetY, targetZ;
    private static volatile boolean targetHasShip = false;
    private static volatile boolean targetIsRoute = false;
    private static volatile UUID targetEntryId = null;

    // Continuous auto-search (seed mode) and seedless corridor routing (transient per session)
    // Changed only on the client thread. An older prediction must never take over a new search.
    private static long searchRevision;
    private static final Set<UUID> skippedEntries = new HashSet<>();
    private static final List<long[]> skippedPredictions = new ArrayList<>();
    private static volatile boolean continuousSearch = false;
    private static volatile boolean seedlessRouting = false;
    private static final CopyOnWriteArrayList<long[]> skippedRouteNodes = new CopyOnWriteArrayList<>();
    private static volatile double lastRouteDirX = 0.0;
    private static volatile double lastRouteDirZ = 0.0;

    // Live per-entry loot tracking map (transient per session)
    private static final ConcurrentHashMap<UUID, LiveLootState> liveLootStates = new ConcurrentHashMap<>();

    // HUD visibility & radar display mode (persisted per world)
    private static volatile boolean hudEnabled = true;
    private static volatile RadarMode radarMode = RadarMode.AUTO;

    private EndCityDataStore() {}

    // =====================================================================
    // Corridor Cell Coordinate Utilities
    // =====================================================================

    public static int toCellCoord(double blockCoord) {
        return Math.floorDiv((int) Math.floor(blockCoord), CORRIDOR_CELL_SIZE);
    }

    public static long packCell(int cellX, int cellZ) {
        return (((long) cellX) << 32) | (cellZ & 0xFFFFFFFFL);
    }

    public static int unpackCellX(long packed) {
        return (int) (packed >> 32);
    }

    public static int unpackCellZ(long packed) {
        return (int) packed;
    }

    // =====================================================================
    // World Management & Persistence
    // =====================================================================

    public static String getActiveWorldKey() {
        Minecraft client = Minecraft.getInstance();
        if (client != null) {
            try {
                if (client.hasSingleplayerServer() && client.getSingleplayerServer() != null) {
                    Path rootPath = client.getSingleplayerServer().getWorldPath(LevelResource.ROOT);
                    if (rootPath != null) {
                        Path norm = rootPath.toAbsolutePath().normalize();
                        if (norm.getFileName() != null) {
                            return "sp_" + sanitize(norm.getFileName().toString());
                        }
                    }
                    return "sp_" + sanitize(client.getSingleplayerServer().getWorldData().getLevelName());
                } else if (client.getCurrentServer() != null) {
                    return "mp_" + sanitize(client.getCurrentServer().ip);
                }
            } catch (Throwable ignored) {}
        }
        return "default";
    }

    public static String getCurrentWorldKey() {
        return currentWorldKey;
    }

    private static String sanitize(String raw) {
        if (raw == null || raw.isBlank()) return "default";
        return raw.trim()
                .replace(':', '_')
                .replace('/', '_')
                .replace('\\', '_')
                .replace('?', '_')
                .replace('*', '_');
    }

    private static Path getDataPath(String worldKey) {
        return FabricLoader.getInstance()
                .getConfigDir()
                .resolve("endtracker")
                .resolve("worlds")
                .resolve(worldKey + ".json");
    }

    public static synchronized void checkWorldChange() {
        String active = getActiveWorldKey();
        if (!Objects.equals(active, currentWorldKey)) {
            if (currentWorldKey != null && cellsDirty) {
                save();
            }
            LOGGER.info("[EndTracker] World changed from '{}' to '{}'. Loading world data.", currentWorldKey, active);
            currentWorldKey = active;
            entries.clear();
            resetSearchHistory();
            exploredCells.clear();
            skippedRouteNodes.clear();
            liveLootStates.clear();
            cellsDirty = false;
            lastSaveTimeMs = 0L;
            worldSeed = null;
            hasTarget = false;
            targetHasShip = false;
            targetIsRoute = false;
            targetEntryId = null;
            continuousSearch = false;
            seedlessRouting = false;
            lastRouteDirX = 0.0;
            lastRouteDirZ = 0.0;
            onlyShips = false;
            hudEnabled = true;
            radarMode = RadarMode.AUTO;
            loadForWorld(active);
        }
    }

    public static void load() {
        checkWorldChange();
    }

    private static void loadForWorld(String worldKey) {
        Path path = getDataPath(worldKey);
        if (!Files.exists(path)) {
            LOGGER.info("[EndTracker] No data file for world '{}'. Starting fresh.", worldKey);
            return;
        }

        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            JsonObject root = GSON.fromJson(reader, JsonObject.class);
            if (root == null) return;

            if (root.has("seed") && !root.get("seed").isJsonNull()) {
                try {
                    worldSeed = root.get("seed").getAsLong();
                } catch (RuntimeException e) {
                    LOGGER.warn("[EndTracker] Ignoring invalid seed for world '{}'", worldKey);
                }
            }

            if (root.has("onlyShips") && root.get("onlyShips").isJsonPrimitive()) {
                onlyShips = root.get("onlyShips").getAsBoolean();
            } else {
                onlyShips = false;
            }

            if (root.has("hudEnabled") && root.get("hudEnabled").isJsonPrimitive()) {
                hudEnabled = root.get("hudEnabled").getAsBoolean();
            } else {
                hudEnabled = true;
            }

            if (root.has("radarMode") && !root.get("radarMode").isJsonNull()) {
                try {
                    radarMode = RadarMode.valueOf(root.get("radarMode").getAsString().toUpperCase(Locale.ROOT));
                } catch (RuntimeException e) {
                    radarMode = RadarMode.AUTO;
                }
            } else {
                radarMode = RadarMode.AUTO;
            }

            if (root.has("target") && root.get("target").isJsonObject()) {
                try {
                    JsonObject t = root.getAsJsonObject("target");
                    targetX = t.get("x").getAsInt();
                    targetY = t.get("y").getAsInt();
                    targetZ = t.get("z").getAsInt();
                    targetHasShip = t.has("hasShip") && t.get("hasShip").getAsBoolean();
                    targetIsRoute = false;
                    targetEntryId = null;
                    hasTarget = true;
                } catch (Exception e) {
                    hasTarget = false;
                }
            }

            if (root.has("cities") && root.get("cities").isJsonArray()) {
                JsonArray arr = root.getAsJsonArray("cities");
                for (JsonElement el : arr) {
                    try {
                        entries.add(EndCityEntry.fromJson(el.getAsJsonObject()));
                    } catch (Exception e) {
                        LOGGER.warn("[EndTracker] Skipping malformed entry: {}", e.getMessage());
                    }
                }
            }

            if (hasTarget) {
                JsonObject target = root.getAsJsonObject("target");
                EndCityEntry saved = null;
                if (target.has("entryId")) {
                    try {
                        saved = findEntryById(UUID.fromString(target.get("entryId").getAsString()));
                    } catch (RuntimeException ignored) {
                        // Stale or invalid IDs cannot designate a new prediction.
                    }
                    if (saved == null) hasTarget = false;
                } else {
                    // Older saves stored only coordinates for both real and predicted targets.
                    saved = findEntryNear(targetX, targetZ, 0.0);
                }
                if (saved != null) {
                    if (saved.visited() || (onlyShips && !saved.hasShip())) hasTarget = false;
                    else selectEntry(saved);
                }
            }

            if (root.has("exploredCells") && root.get("exploredCells").isJsonArray()) {
                JsonArray cellArr = root.getAsJsonArray("exploredCells");
                for (int i = 0; i + 1 < cellArr.size() && exploredCells.size() < MAX_EXPLORED_CELLS; i += 2) {
                    try {
                        int cx = cellArr.get(i).getAsInt();
                        int cz = cellArr.get(i + 1).getAsInt();
                        exploredCells.add(packCell(cx, cz));
                    } catch (Exception ignored) {}
                }
            }

            cellsDirty = false;
            lastSaveTimeMs = System.currentTimeMillis();
            LOGGER.info("[EndTracker] Loaded {} entries, {} swept cells (seed={}, onlyShips={}, hudEnabled={}, radar={}) for world '{}'.",
                    entries.size(), exploredCells.size(), worldSeed != null ? worldSeed : "none",
                    onlyShips, hudEnabled, radarMode, worldKey);
        } catch (IOException | JsonParseException e) {
            LOGGER.error("[EndTracker] Failed to load data for world '{}': {}", worldKey, e.getMessage(), e);
        }
    }

    public static synchronized void save() {
        String worldKey = currentWorldKey != null ? currentWorldKey : getActiveWorldKey();
        if ("default".equals(worldKey)
                && entries.isEmpty()
                && exploredCells.isEmpty()
                && worldSeed == null
                && !(hasTarget && !targetIsRoute)) {
            return;
        }
        Path path = getDataPath(worldKey);
        try {
            Files.createDirectories(path.getParent());

            JsonObject root = new JsonObject();
            root.addProperty("version", SCHEMA_VERSION);
            if (worldSeed != null) {
                root.addProperty("seed", worldSeed);
            }
            root.addProperty("onlyShips", onlyShips);
            root.addProperty("hudEnabled", hudEnabled);
            root.addProperty("radarMode", radarMode.name());

            if (hasTarget && !targetIsRoute) {
                JsonObject t = new JsonObject();
                t.addProperty("x", targetX);
                t.addProperty("y", targetY);
                t.addProperty("z", targetZ);
                t.addProperty("hasShip", targetHasShip);
                if (targetEntryId != null) t.addProperty("entryId", targetEntryId.toString());
                root.add("target", t);
            }

            JsonArray arr = new JsonArray();
            for (EndCityEntry entry : entries) {
                arr.add(entry.toJson());
            }
            root.add("cities", arr);

            JsonArray cellArr = new JsonArray();
            for (long packed : exploredCells) {
                cellArr.add(unpackCellX(packed));
                cellArr.add(unpackCellZ(packed));
            }
            root.add("exploredCells", cellArr);

            Path temp = path.resolveSibling(path.getFileName().toString() + ".tmp");
            try (Writer writer = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) {
                GSON.toJson(root, writer);
            }
            try {
                Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException | AccessDeniedException e) {
                Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING);
            }

            cellsDirty = false;
            lastSaveTimeMs = System.currentTimeMillis();
        } catch (IOException e) {
            LOGGER.error("[EndTracker] Failed to save data for world '{}': {}", worldKey, e.getMessage(), e);
        }
    }

    // =====================================================================
    // Swept Corridor Cells (Seedless Routing)
    // =====================================================================

    public static boolean markCellExplored(int cellX, int cellZ) {
        checkWorldChange();
        if (exploredCells.size() >= MAX_EXPLORED_CELLS) {
            return false;
        }
        if (exploredCells.add(packCell(cellX, cellZ))) {
            cellsDirty = true;
            return true;
        }
        return false;
    }

    public static void flushDirtyCellsIfNeeded() {
        if (cellsDirty && (System.currentTimeMillis() - lastSaveTimeMs) >= DIRTY_CELL_FLUSH_INTERVAL_MS) {
            save();
        }
    }

    public static boolean isCellExplored(int cellX, int cellZ) {
        return exploredCells.contains(packCell(cellX, cellZ));
    }

    public static int getExploredCellCount() {
        return exploredCells.size();
    }

    public static Set<Long> getExploredCellsSnapshot() {
        return new HashSet<>(exploredCells);
    }

    public static void clearExploredCells() {
        checkWorldChange();
        exploredCells.clear();
        skippedRouteNodes.clear();
        cellsDirty = false;
        if (hasTarget && targetIsRoute) {
            clearTarget();
        }
        save();
    }

    // =====================================================================
    // End City Entries & Loot State
    // =====================================================================

    public static boolean addEntry(int x, int y, int z) {
        return addEntry(x, y, z, false);
    }

    public static boolean addEntry(int x, int y, int z, boolean hasShip) {
        checkWorldChange();
        for (int i = 0; i < entries.size(); i++) {
            EndCityEntry existing = entries.get(i);
            if (existing.distanceHorizontalTo(x, z) < DEDUP_RADIUS) {
                if (hasShip && !existing.hasShip()) {
                    upgradeEntryToShip(existing.id(), x, y, z);
                    return true;
                }
                return false;
            }
        }

        entries.add(EndCityEntry.create(x, y, z, hasShip));
        save();

        String name = hasShip ? "End Ship" : "End City";
        XaeroIntegration.addWaypoint(name, x, y, z, false, hasShip);

        return true;
    }

    public static EndCityEntry findEntryById(UUID id) {
        if (id == null) return null;
        for (EndCityEntry entry : entries) {
            if (entry.id().equals(id)) {
                return entry;
            }
        }
        return null;
    }

    public static EndCityEntry findEntryNear(double x, double z, double radius) {
        EndCityEntry best = null;
        double bestDistSq = radius * radius;
        for (EndCityEntry entry : entries) {
            double dx = entry.x() - x;
            double dz = entry.z() - z;
            double distSq = dx * dx + dz * dz;
            if (distSq <= bestDistSq) {
                bestDistSq = distSq;
                best = entry;
            }
        }
        return best;
    }

    public static EndCityEntry findNearestUnvisitedWithin(double px, double pz, double maxRadius, boolean respectShipFilter) {
        checkWorldChange();
        double maxDistSq = maxRadius * maxRadius;
        EndCityEntry best = null;
        double bestDistSq = Double.MAX_VALUE;
        for (EndCityEntry entry : entries) {
            if (entry.visited()) continue;
            if (respectShipFilter && ((onlyShips && !entry.hasShip()) || isSkipped(entry))) continue;
            double dx = entry.x() - px;
            double dz = entry.z() - pz;
            double distSq = dx * dx + dz * dz;
            if (distSq <= maxDistSq && distSq < bestDistSq) {
                bestDistSq = distSq;
                best = entry;
            }
        }
        return best;
    }

    public static boolean isAlreadyLogged(int x, int z, double radius) {
        double rSq = radius * radius;
        for (EndCityEntry existing : entries) {
            double dx = existing.x() - x;
            double dz = existing.z() - z;
            if (dx * dx + dz * dz < rSq) {
                return true;
            }
        }
        return false;
    }

    public static void resetSearchHistory() {
        searchRevision++;
        reachedCandidates.clear();
        skippedEntries.clear();
        skippedPredictions.clear();
    }

    public static long getSearchRevision() {
        return searchRevision;
    }

    public static void skipCity(int x, int z, UUID id) {
        markCandidateReached(x, z);
        EndCityEntry entry = id == null ? findEntryNear(x, z, DEDUP_RADIUS) : findEntryById(id);
        if (entry != null) skippedEntries.add(entry.id());
        else skippedPredictions.add(new long[]{x, z});
    }

    public static boolean isSkipped(EndCityEntry entry) {
        if (skippedEntries.contains(entry.id())) return true;
        for (long[] pt : skippedPredictions) {
            if (entry.distanceHorizontalTo(pt[0], pt[1]) < DEDUP_RADIUS) return true;
        }
        return false;
    }

    public static void markCandidateReached(int x, int z) {
        for (long[] pt : reachedCandidates) {
            long dx = pt[0] - x;
            long dz = pt[1] - z;
            if (dx * dx + dz * dz < (long) (DEDUP_RADIUS * DEDUP_RADIUS)) {
                return;
            }
        }
        reachedCandidates.add(new long[]{x, z});
    }

    public static List<long[]> getReachedCandidatesSnapshot() {
        return new ArrayList<>(reachedCandidates);
    }

    public static List<EndCityEntry> getEntries() {
        checkWorldChange();
        return Collections.unmodifiableList(new ArrayList<>(entries));
    }

    public static int getEntryCount() {
        return entries.size();
    }

    public static long getUnvisitedCount(boolean respectShipFilter) {
        return entries.stream()
                .filter(e -> !e.visited())
                .filter(e -> !respectShipFilter || !onlyShips || e.hasShip())
                .count();
    }

    public static EndCityEntry findNearestUnvisited(double px, double py, double pz) {
        checkWorldChange();
        return entries.stream()
                .filter(e -> !e.visited())
                .filter(e -> !isSkipped(e))
                .filter(e -> !onlyShips || e.hasShip())
                .min(Comparator.comparingDouble(e -> e.distanceHorizontalTo(px, pz)))
                .orElse(null);
    }

    /**
     * Marks an entry as looted/visited, clears transient loot tracking, saves,
     * and converts its Xaero waypoint to the green Looted marker.
     *
     * @return the updated entry, or {@code null} if not found or already visited
     */
    public static EndCityEntry markLooted(UUID id, boolean elytraLooted) {
        checkWorldChange();
        for (int i = 0; i < entries.size(); i++) {
            EndCityEntry existing = entries.get(i);
            if (existing.id().equals(id)) {
                if (existing.visited()) {
                    if (elytraLooted && !existing.elytraLooted()) {
                        EndCityEntry updated = existing.withLooted(true, true);
                        entries.set(i, updated);
                        liveLootStates.remove(id);
                        save();
                        XaeroIntegration.markWaypointLooted(updated.x(), updated.y(), updated.z(), updated.hasShip());
                    }
                    return null;
                }
                EndCityEntry updated = existing.withLooted(true, elytraLooted || existing.elytraLooted());
                entries.set(i, updated);
                liveLootStates.remove(id);
                save();
                XaeroIntegration.markWaypointLooted(updated.x(), updated.y(), updated.z(), updated.hasShip());
                return updated;
            }
        }
        return null;
    }

    public static void markVisited(UUID id) {
        checkWorldChange();
        EndCityEntry existing = findEntryById(id);
        if (existing != null) {
            markLooted(id, existing.elytraLooted());
        }
    }

    public static void markElytraSeen(UUID id) {
        for (int i = 0; i < entries.size(); i++) {
            EndCityEntry existing = entries.get(i);
            if (existing.id().equals(id)) {
                if (!existing.elytraSeen()) {
                    entries.set(i, existing.withElytraSeen(true));
                    save();
                }
                return;
            }
        }
    }

    public static EndCityEntry updateEntryPosition(UUID id, int nx, int ny, int nz) {
        for (int i = 0; i < entries.size(); i++) {
            EndCityEntry existing = entries.get(i);
            if (existing.id().equals(id)) {
                double dx = existing.x() - nx;
                double dz = existing.z() - nz;
                EndCityEntry updated = existing.withPosition(nx, ny, nz);
                entries.set(i, updated);
                if (Objects.equals(targetEntryId, id)) {
                    targetX = nx;
                    targetY = ny;
                    targetZ = nz;
                }
                save();
                if ((dx * dx + dz * dz) > 16.0 * 16.0) {
                    if (updated.visited()) {
                        XaeroIntegration.markWaypointLooted(nx, ny, nz, updated.hasShip());
                    } else {
                        String name = updated.hasShip() ? "End Ship" : "End City";
                        XaeroIntegration.addWaypoint(name, nx, ny, nz, false, updated.hasShip());
                    }
                }
                return updated;
            }
        }
        return null;
    }

    public static EndCityEntry upgradeEntryToShip(UUID id, int shipX, int shipY, int shipZ) {
        for (int i = 0; i < entries.size(); i++) {
            EndCityEntry existing = entries.get(i);
            if (existing.id().equals(id) && !existing.hasShip()) {
                // Visiting a city before its ship loaded does not mean the Elytra was taken.
                EndCityEntry updated = existing.withShip(true).withVisited(existing.elytraLooted())
                        .withPosition(shipX, shipY, shipZ);
                entries.set(i, updated);
                if (Objects.equals(targetEntryId, id)) {
                    targetX = shipX;
                    targetY = shipY;
                    targetZ = shipZ;
                    targetHasShip = true;
                }
                save();
                if (updated.visited()) {
                    XaeroIntegration.markWaypointLooted(shipX, shipY, shipZ, true);
                } else {
                    XaeroIntegration.addWaypoint("End Ship", shipX, shipY, shipZ, false, true);
                }
                return updated;
            }
        }
        return null;
    }

    public static LiveLootState getOrCreateLootState(UUID id) {
        return liveLootStates.computeIfAbsent(id, k -> new LiveLootState());
    }

    public static LiveLootState getLootState(UUID id) {
        return id != null ? liveLootStates.get(id) : null;
    }

    public static void clearAll() {
        checkWorldChange();
        entries.clear();
        resetSearchHistory();
        exploredCells.clear();
        skippedRouteNodes.clear();
        liveLootStates.clear();
        cellsDirty = false;
        hasTarget = false;
        targetHasShip = false;
        targetIsRoute = false;
        targetEntryId = null;
        continuousSearch = false;
        seedlessRouting = false;
        lastRouteDirX = 0.0;
        lastRouteDirZ = 0.0;
        save();
    }

    // =====================================================================
    // Search & Routing Modes
    // =====================================================================

    public static boolean isContinuousSearch() {
        return continuousSearch;
    }

    public static void setContinuousSearch(boolean active) {
        searchRevision++;
        continuousSearch = active;
    }

    public static boolean isSeedlessRouting() {
        return seedlessRouting;
    }

    public static void setSeedlessRouting(boolean active) {
        seedlessRouting = active;
    }

    public static double getLastRouteDirX() {
        return lastRouteDirX;
    }

    public static double getLastRouteDirZ() {
        return lastRouteDirZ;
    }

    public static void setLastRouteDir(double dx, double dz) {
        lastRouteDirX = dx;
        lastRouteDirZ = dz;
    }

    public static void markRouteNodeSkipped(int x, int z) {
        for (long[] pt : skippedRouteNodes) {
            long dx = pt[0] - x;
            long dz = pt[1] - z;
            if (dx * dx + dz * dz < 140L * 140L) {
                return;
            }
        }
        skippedRouteNodes.add(new long[]{x, z});
    }

    public static List<long[]> getSkippedRouteNodesSnapshot() {
        return new ArrayList<>(skippedRouteNodes);
    }

    // Only Ships Filter
    public static boolean isOnlyShips() {
        return onlyShips;
    }

    public static void setOnlyShips(boolean only) {
        checkWorldChange();
        if (onlyShips != only) searchRevision++;
        onlyShips = only;
        save();
    }

    // World Seed (opt-in only; singleplayer seed is only pulled via /et seed)
    public static Long getWorldSeed() {
        checkWorldChange();
        return worldSeed;
    }

    public static Long syncSingleplayerSeed() {
        checkWorldChange();
        try {
            net.minecraft.client.server.IntegratedServer server = Minecraft.getInstance().getSingleplayerServer();
            if (server != null && server.overworld() != null) {
                long spSeed = server.overworld().getSeed();
                setWorldSeed(spSeed);
                LOGGER.info("[EndTracker] Singleplayer world seed loaded by user command: {}", spSeed);
                return spSeed;
            }
        } catch (Throwable ignored) {}
        return null;
    }

    public static void clearWorldSeed() {
        checkWorldChange();
        resetSearchHistory();
        worldSeed = null;
        if (continuousSearch) {
            continuousSearch = false;
        }
        if (hasTarget && !targetIsRoute && targetEntryId == null) {
            hasTarget = false;
            targetHasShip = false;
        }
        XaeroIntegration.removeEstimatedWaypoints();
        save();
        LOGGER.info("[EndTracker] World seed cleared; seed-based search disabled.");
    }

    public static Long getCachedWorldSeed() {
        return worldSeed;
    }

    public static void setWorldSeed(Long seed) {
        checkWorldChange();
        if (!Objects.equals(seed, worldSeed)) {
            resetSearchHistory();
            if (hasTarget && !targetIsRoute && targetEntryId == null) {
                hasTarget = false;
                targetHasShip = false;
            }
            XaeroIntegration.removeEstimatedWaypoints();
        }
        worldSeed = seed;
        save();
    }

    // =====================================================================
    // Navigation Target (independent from HUD visibility!)
    // =====================================================================

    public static void setTarget(int x, int y, int z, boolean hasShip) {
        targetX = x;
        targetY = y;
        targetZ = z;
        targetHasShip = hasShip;
        targetIsRoute = false;
        targetEntryId = null;
        hasTarget = true;
        save();
    }

    public static void setTarget(int x, int y, int z) {
        setTarget(x, y, z, false);
    }

    public static void setEntryTarget(EndCityEntry entry) {
        if (entry == null) return;
        selectEntry(entry);
        save();
    }

    private static void selectEntry(EndCityEntry entry) {
        targetX = entry.x();
        targetY = entry.y();
        targetZ = entry.z();
        targetHasShip = entry.hasShip();
        targetIsRoute = false;
        targetEntryId = entry.id();
        hasTarget = true;
    }

    public static void setRouteTarget(int x, int y, int z) {
        if (hasTarget && !targetIsRoute) clearTarget();
        targetX = x;
        targetY = y;
        targetZ = z;
        targetHasShip = false;
        targetIsRoute = true;
        targetEntryId = null;
        hasTarget = true;
    }

    public static void clearTarget() {
        boolean wasPersistedTarget = hasTarget && !targetIsRoute;
        hasTarget = false;
        targetHasShip = false;
        targetIsRoute = false;
        targetEntryId = null;
        if (wasPersistedTarget) {
            save();
        }
    }

    /** Returns true if a navigation target is currently set (regardless of HUD visibility). */
    public static boolean hasTarget() {
        return hasTarget;
    }

    public static boolean isTargetShip() {
        return targetHasShip;
    }

    public static boolean isTargetRoute() {
        return targetIsRoute;
    }

    public static UUID getTargetEntryId() {
        return targetEntryId;
    }

    public static int getTargetX() { return targetX; }
    public static int getTargetY() { return targetY; }
    public static int getTargetZ() { return targetZ; }

    // =====================================================================
    // HUD & Corridor Radar Controls
    // =====================================================================

    public static boolean isHudEnabled() { return hudEnabled; }

    public static void setHudEnabled(boolean enabled) {
        hudEnabled = enabled;
        save();
    }

    public static void toggleHud() {
        hudEnabled = !hudEnabled;
        save();
    }

    public static RadarMode getRadarMode() {
        return radarMode;
    }

    public static void setRadarMode(RadarMode mode) {
        checkWorldChange();
        radarMode = mode != null ? mode : RadarMode.AUTO;
        save();
    }

    public static RadarMode toggleRadarMode() {
        checkWorldChange();
        RadarMode next = switch (radarMode) {
            case AUTO -> RadarMode.ON;
            case ON -> RadarMode.OFF;
            case OFF -> RadarMode.AUTO;
        };
        radarMode = next;
        save();
        return next;
    }

    public static boolean shouldShowRadar() {
        if (radarMode == RadarMode.ON) return true;
        if (radarMode == RadarMode.OFF) return false;
        return seedlessRouting || worldSeed == null;
    }

    /**
     * Pushes all saved End Cities to Xaero waypoints.
     */
    public static int syncAllToXaero() {
        checkWorldChange();
        int count = 0;
        for (EndCityEntry entry : entries) {
            boolean ok;
            if (entry.visited()) {
                ok = XaeroIntegration.markWaypointLooted(entry.x(), entry.y(), entry.z(), entry.hasShip());
            } else {
                String name = entry.hasShip() ? "End Ship" : "End City";
                ok = XaeroIntegration.addWaypoint(name, entry.x(), entry.y(), entry.z(), false, entry.hasShip());
            }
            if (ok) count++;
        }
        return count;
    }
}
