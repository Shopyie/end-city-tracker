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
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Client-local data store for discovered End Cities, world seed, and navigation state.
 */
public final class EndCityDataStore {

    private static final Logger LOGGER = LoggerFactory.getLogger("EndTracker");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final int SCHEMA_VERSION = 1;

    /** Radius in blocks within which two detections are treated as the same End City. */
    public static final double DEDUP_RADIUS = 140.0;

    // In-memory entries
    private static final CopyOnWriteArrayList<EndCityEntry> entries = new CopyOnWriteArrayList<>();

    // Predicted target coordinates recently reached in continuous search (prevents re-targeting loops)
    private static final CopyOnWriteArrayList<long[]> reachedCandidates = new CopyOnWriteArrayList<>();

    // Current active world key (e.g., "sp_Новый мир", "mp_example.com")
    private static volatile String currentWorldKey = null;

    // Optional world seed for mathematical structure prediction
    private static volatile Long worldSeed = null;

    // Filter to target only End Cities with Ships (Elytra)
    private static volatile boolean onlyShips = false;

    // Navigation target (persisted per world)
    private static volatile boolean hasTarget = false;
    private static volatile int targetX, targetY, targetZ;
    private static volatile boolean targetHasShip = false;

    // Continuous auto-search mode (transient per session)
    private static volatile boolean continuousSearch = false;

    // HUD visibility toggle (persisted per world)
    private static volatile boolean hudEnabled = true;

    private EndCityDataStore() {}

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
            LOGGER.info("[EndTracker] World changed from '{}' to '{}'. Loading world data.", currentWorldKey, active);
            currentWorldKey = active;
            entries.clear();
            reachedCandidates.clear();
            worldSeed = null;
            hasTarget = false;
            targetHasShip = false;
            continuousSearch = false;
            onlyShips = false;
            hudEnabled = true;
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
                worldSeed = root.get("seed").getAsLong();
            }

            if (root.has("onlyShips") && !root.get("onlyShips").isJsonNull()) {
                onlyShips = root.get("onlyShips").getAsBoolean();
            } else {
                onlyShips = false;
            }

            if (root.has("hudEnabled") && !root.get("hudEnabled").isJsonNull()) {
                hudEnabled = root.get("hudEnabled").getAsBoolean();
            } else {
                hudEnabled = true;
            }

            if (root.has("target") && root.get("target").isJsonObject()) {
                try {
                    JsonObject t = root.getAsJsonObject("target");
                    targetX = t.get("x").getAsInt();
                    targetY = t.get("y").getAsInt();
                    targetZ = t.get("z").getAsInt();
                    targetHasShip = t.has("hasShip") && t.get("hasShip").getAsBoolean();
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
            LOGGER.info("[EndTracker] Loaded {} entries (seed={}, onlyShips={}, hudEnabled={}, hasTarget={}) for world '{}'.",
                    entries.size(), worldSeed != null ? worldSeed : "none", onlyShips, hudEnabled, hasTarget, worldKey);
        } catch (IOException | JsonParseException e) {
            LOGGER.error("[EndTracker] Failed to load data for world '{}': {}", worldKey, e.getMessage(), e);
        }
    }

    public static synchronized void save() {
        String worldKey = currentWorldKey != null ? currentWorldKey : getActiveWorldKey();
        if ("default".equals(worldKey) && entries.isEmpty() && worldSeed == null && !hasTarget) {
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

            if (hasTarget) {
                JsonObject t = new JsonObject();
                t.addProperty("x", targetX);
                t.addProperty("y", targetY);
                t.addProperty("z", targetZ);
                t.addProperty("hasShip", targetHasShip);
                root.add("target", t);
            }

            JsonArray arr = new JsonArray();
            for (EndCityEntry entry : entries) {
                arr.add(entry.toJson());
            }
            root.add("cities", arr);

            Path temp = path.resolveSibling(path.getFileName().toString() + ".tmp");
            try (Writer writer = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) {
                GSON.toJson(root, writer);
            }
            try {
                Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException | AccessDeniedException e) {
                Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            LOGGER.error("[EndTracker] Failed to save data for world '{}': {}", worldKey, e.getMessage(), e);
        }
    }

    public static boolean addEntry(int x, int y, int z) {
        return addEntry(x, y, z, false);
    }

    public static boolean addEntry(int x, int y, int z, boolean hasShip) {
        checkWorldChange();
        for (int i = 0; i < entries.size(); i++) {
            EndCityEntry existing = entries.get(i);
            if (existing.distanceHorizontalTo(x, z) < DEDUP_RADIUS) {
                if (hasShip && !existing.hasShip()) {
                    entries.set(i, existing.withShip(true));
                    save();
                    // Update Xaero waypoint from End City to End Ship
                    XaeroIntegration.addWaypoint("End Ship", existing.x(), existing.y(), existing.z(), false, true);
                    return true;
                }
                return false;
            }
        }

        entries.add(EndCityEntry.create(x, y, z, hasShip));
        save();

        // Automatically inject waypoint into Xaero's map if installed
        String name = hasShip ? "End Ship" : "End City";
        XaeroIntegration.addWaypoint(name, x, y, z, false, hasShip);

        return true;
    }

    /**
     * Checks if a structure at (x, z) is already logged in the list within horizontal radius.
     */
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

    /**
     * Records a predicted candidate coordinate that was reached during continuous search
     * so auto-navigation does not loop back to it before blocks are logged.
     */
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
                .filter(e -> !onlyShips || e.hasShip())
                .min(Comparator.comparingDouble(e -> e.distanceHorizontalTo(px, pz)))
                .orElse(null);
    }

    public static void markVisited(UUID id) {
        checkWorldChange();
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i).id().equals(id)) {
                entries.set(i, entries.get(i).withVisited(true));
                save();
                return;
            }
        }
    }

    public static void clearAll() {
        checkWorldChange();
        entries.clear();
        reachedCandidates.clear();
        hasTarget = false;
        targetHasShip = false;
        continuousSearch = false;
        save();
    }

    // Continuous Search
    public static boolean isContinuousSearch() {
        return continuousSearch;
    }

    public static void setContinuousSearch(boolean active) {
        continuousSearch = active;
    }

    // Only Ships Filter
    public static boolean isOnlyShips() {
        return onlyShips;
    }

    public static void setOnlyShips(boolean only) {
        checkWorldChange();
        onlyShips = only;
        save();
    }

    // World Seed
    public static Long getWorldSeed() {
        checkWorldChange();

        // In Singleplayer, the integrated server is the absolute authority
        try {
            net.minecraft.client.server.IntegratedServer server = Minecraft.getInstance().getSingleplayerServer();
            if (server != null && server.overworld() != null) {
                long spSeed = server.overworld().getSeed();
                if (worldSeed == null || worldSeed != spSeed) {
                    worldSeed = spSeed;
                    save();
                    LOGGER.info("[EndTracker] Singleplayer world seed synchronized to: {}", spSeed);
                }
                return spSeed;
            }
        } catch (Throwable ignored) {}

        return worldSeed;
    }

    public static Long getCachedWorldSeed() {
        return worldSeed;
    }

    public static void setWorldSeed(Long seed) {
        checkWorldChange();
        worldSeed = seed;
        save();
    }

    // Navigation Target (independent from HUD visibility!)
    public static void setTarget(int x, int y, int z, boolean hasShip) {
        targetX = x;
        targetY = y;
        targetZ = z;
        targetHasShip = hasShip;
        hasTarget = true;
        save();
    }

    public static void setTarget(int x, int y, int z) {
        setTarget(x, y, z, false);
    }

    public static void clearTarget() {
        if (hasTarget) {
            hasTarget = false;
            targetHasShip = false;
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

    public static int getTargetX() { return targetX; }
    public static int getTargetY() { return targetY; }
    public static int getTargetZ() { return targetZ; }

    // HUD Toggle
    public static boolean isHudEnabled() { return hudEnabled; }

    public static void setHudEnabled(boolean enabled) {
        hudEnabled = enabled;
        save();
    }

    public static void toggleHud() {
        hudEnabled = !hudEnabled;
        save();
    }

    /**
     * Pushes all saved End Cities to Xaero waypoints.
     */
    public static int syncAllToXaero() {
        checkWorldChange();
        int count = 0;
        for (EndCityEntry entry : entries) {
            String name = entry.hasShip() ? "End Ship" : "End City";
            boolean ok = XaeroIntegration.addWaypoint(name, entry.x(), entry.y(), entry.z(), false, entry.hasShip());
            if (ok) count++;
        }
        return count;
    }
}
