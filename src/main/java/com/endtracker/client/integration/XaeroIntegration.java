package com.endtracker.client.integration;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Universal integration with Xaero's Minimap &amp; Xaero's World Map.
 *
 * <p>Supports color-coded waypoints for End Ships, regular End Cities,
 * looted markers, predicted targets, and seedless corridor route targets.</p>
 */
public final class XaeroIntegration {

    private static final Logger LOGGER = LoggerFactory.getLogger("EndTracker-Xaero");

    // Single-threaded sequential executor to guarantee FIFO ordering and zero disk file races
    private static final ExecutorService DISK_IO_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "EndTracker-Xaero-IO");
        t.setDaemon(true);
        return t;
    });

    // Xaero Color Indices (0-15 standard palette):
    // 3  = Aqua/Cyan (predicted End City candidate)
    // 5  = Magenta/Purple (confirmed End City without ship)
    // 6  = Gold (confirmed End Ship with Elytra)
    // 7  = Gray (looted End City / End Ship)
    // 11 = Bright Aqua/Cyan (seedless corridor route node)
    // 14 = Bright Yellow (predicted End Ship candidate)
    public static final int COLOR_LOOTED         = 7;
    public static final int COLOR_PREDICTED      = 3;
    public static final int COLOR_CONFIRMED      = 5;
    public static final int COLOR_CONFIRMED_SHIP = 6;
    public static final int COLOR_ROUTE          = 11;
    public static final int COLOR_PREDICTED_SHIP = 14;

    private enum RemoveFilter {
        ESTIMATED_ONLY,
        ESTIMATED_AND_CITY,
        ALL_CITY_MARKERS,
        ROUTE_ONLY
    }

    private static volatile Boolean xaeroPresent = null;

    private record MemoryResult(boolean injected, boolean savedByXaero) {}

    private XaeroIntegration() {}

    /**
     * Checks if Xaero's Minimap or World Map is available.
     */
    public static boolean isXaeroAvailable() {
        if (xaeroPresent == null) {
            FabricLoader loader = FabricLoader.getInstance();
            boolean hasMod = loader.isModLoaded("xaerominimap") ||
                             loader.isModLoaded("xaerominimapfair") ||
                             loader.isModLoaded("xaeroworldmap");

            if (!hasMod) {
                hasMod = loader.getAllMods().stream()
                        .anyMatch(m -> m.getMetadata().getId().toLowerCase(Locale.ROOT).contains("xaero"));
            }

            if (!hasMod) {
                try {
                    Class.forName("xaero.common.XaeroMinimapSession");
                    hasMod = true;
                } catch (ClassNotFoundException ignored) {}
            }

            xaeroPresent = hasMod;
            if (xaeroPresent) {
                LOGGER.info("[EndTracker-Xaero] Xaero Map detected. Active waypoint integration enabled.");
            }
        }
        return xaeroPresent;
    }

    private static boolean isPlayerInEnd() {
        Minecraft mc = Minecraft.getInstance();
        return mc != null && mc.level != null && mc.level.dimension().equals(Level.END);
    }

    public static boolean addWaypoint(String name, int x, int y, int z, boolean predicted) {
        return addWaypoint(name, x, y, z, predicted, false);
    }

    public static boolean addWaypoint(String name, int x, int y, int z, boolean predicted, boolean hasShip) {
        if (!isXaeroAvailable()) return false;

        String symbol;
        int color;
        if (hasShip) {
            symbol = predicted ? "★" : "S";
            color = predicted ? COLOR_PREDICTED_SHIP : COLOR_CONFIRMED_SHIP;
        } else {
            symbol = predicted ? "?" : "E";
            color = predicted ? COLOR_PREDICTED : COLOR_CONFIRMED;
        }

        if (!predicted) {
            removeMatchingWaypoints(x, z, 125.0, RemoveFilter.ALL_CITY_MARKERS);
        }

        return injectAndPersistWaypoint(name, symbol, x, y, z, color);
    }

    /**
     * Converts any active waypoint near (x, z) to a muted Gray Looted marker ([S] / [E]).
     */
    public static boolean markWaypointLooted(int x, int y, int z, boolean hasShip) {
        if (!isXaeroAvailable()) return false;
        removeMatchingWaypoints(x, z, 125.0, RemoveFilter.ALL_CITY_MARKERS);
        String name = hasShip ? "End Ship (Looted)" : "End City (Looted)";
        String symbol = hasShip ? "S" : "E";
        return injectAndPersistWaypoint(name, symbol, x, y, z, COLOR_LOOTED);
    }

    /**
     * Replaces the current seedless corridor route waypoint with a bright cyan [→] marker.
     */
    public static boolean setRouteWaypoint(int x, int y, int z) {
        if (!isXaeroAvailable()) return false;
        removeRouteWaypoints();
        return injectAndPersistWaypoint("Route (Unexplored)", "→", x, y, z, COLOR_ROUTE);
    }

    /**
     * Removes all seedless corridor route waypoints.
     */
    public static void removeRouteWaypoints() {
        if (!isXaeroAvailable()) return;
        removeMatchingWaypoints(-1, -1, -1, RemoveFilter.ROUTE_ONLY);
    }

    /**
     * Removes all estimated candidate waypoints ("End City (Est)" / "End Ship (Est)" / "?" / "★").
     */
    public static void removeEstimatedWaypoints() {
        if (!isXaeroAvailable()) return;
        removeMatchingWaypoints(-1, -1, -1, RemoveFilter.ESTIMATED_ONLY);
    }

    /**
     * Removes estimated candidate waypoints near a confirmed End City.
     */
    public static void removeNearbyEstimatedWaypoint(int x, int z, double radius) {
        removeNearbyWaypoints(x, z, radius, false);
    }

    /**
     * Removes nearby estimated waypoints, and optionally obsolete "End City" [E] markers
     * when upgrading a location to a confirmed End Ship [S].
     */
    public static void removeNearbyWaypoints(int x, int z, double radius, boolean includeConfirmedCity) {
        if (!isXaeroAvailable()) return;
        removeMatchingWaypoints(x, z, radius,
                includeConfirmedCity ? RemoveFilter.ESTIMATED_AND_CITY : RemoveFilter.ESTIMATED_ONLY);
    }

    private static void removeMatchingWaypoints(int x, int z, double radius, RemoveFilter filter) {
        Set<String> activeWorldNames = getActiveWorldNames();
        boolean savedInMem = isPlayerInEnd() && removeMatchingInMemory(x, z, radius, filter);
        if (!savedInMem) {
            DISK_IO_EXECUTOR.submit(() -> removeMatchingFromDisk(activeWorldNames, x, z, radius, filter));
        }
    }

    private static boolean injectAndPersistWaypoint(String name, String symbol, int x, int y, int z, int color) {
        Set<String> activeWorldNames = getActiveWorldNames();

        // 1. Live In-Memory injection ONLY when in The End (never pollute Overworld/Nether waypoint sets)
        MemoryResult memResult = isPlayerInEnd()
                ? addWaypointInMemory(name, symbol, x, y, z, color)
                : new MemoryResult(false, false);

        // 2. Direct On-Disk fallback ONLY if Xaero did not already persist via MinimapWorldManagerIO
        if (!memResult.savedByXaero()) {
            DISK_IO_EXECUTOR.submit(() -> addWaypointToFile(activeWorldNames, name, symbol, x, y, z, color));
        }

        if (memResult.injected()) {
            LOGGER.info("[EndTracker-Xaero] Waypoint '{}' [{}] registered at ({}, {}, {}) [memory=true, saved={}]",
                    name, symbol, x, y, z, memResult.savedByXaero());
        }
        return true;
    }

    private static boolean removeMatchingInMemory(int cx, int cz, double radius, RemoveFilter filter) {
        try {
            Class<?> sessionClass = Class.forName("xaero.common.XaeroMinimapSession");
            LocalPlayer player = Minecraft.getInstance().player;
            Object session = null;
            if (player != null) {
                try {
                    Method getForPlayer = sessionClass.getMethod("getForPlayer", LocalPlayer.class);
                    session = getForPlayer.invoke(null, player);
                } catch (Throwable ignored) {}
            }
            if (session == null) {
                try {
                    Method getCurrentSession = sessionClass.getMethod("getCurrentSession");
                    session = getCurrentSession.invoke(null);
                } catch (Throwable ignored) {}
            }
            if (session == null) return false;

            Object processor = session.getClass().getMethod("getMinimapProcessor").invoke(session);
            if (processor == null) return false;

            Object minimapSession = processor.getClass().getMethod("getSession").invoke(processor);
            if (minimapSession == null) return false;

            Object worldManager = minimapSession.getClass().getMethod("getWorldManager").invoke(minimapSession);
            if (worldManager == null) return false;

            Object currentWorld = worldManager.getClass().getMethod("getCurrentWorld").invoke(worldManager);
            if (currentWorld == null) return false;

            Object waypointSet = currentWorld.getClass().getMethod("getCurrentWaypointSet").invoke(currentWorld);
            if (waypointSet == null) return false;

            Object iterable = waypointSet.getClass().getMethod("getWaypoints").invoke(waypointSet);
            if (iterable instanceof Iterable<?> waypointsIterable) {
                List<Object> toRemove = new ArrayList<>();
                for (Object w : waypointsIterable) {
                    if (w == null) continue;
                    try {
                        String name = (String) w.getClass().getMethod("getName").invoke(w);
                        String initials = (String) w.getClass().getMethod("getInitials").invoke(w);
                        int wx = (int) w.getClass().getMethod("getX").invoke(w);
                        int wz = (int) w.getClass().getMethod("getZ").invoke(w);

                        if (shouldRemoveWaypoint(name, initials, filter)) {
                            if (radius < 0) {
                                toRemove.add(w);
                            } else {
                                double dx = wx - cx;
                                double dz = wz - cz;
                                if ((dx * dx + dz * dz) <= radius * radius) {
                                    toRemove.add(w);
                                }
                            }
                        }
                    } catch (Throwable ignored) {}
                }

                if (!toRemove.isEmpty()) {
                    Method removeMethod = waypointSet.getClass().getMethod("remove", Class.forName("xaero.common.minimap.waypoints.Waypoint"));
                    for (Object rem : toRemove) {
                        try {
                            removeMethod.invoke(waypointSet, rem);
                        } catch (Throwable ignored) {}
                    }
                    boolean saved = saveCurrentWorld(minimapSession, currentWorld);
                    LOGGER.info("[EndTracker-Xaero] Removed {} waypoints ({}) in-memory.", toRemove.size(), filter);
                    return saved;
                }
                return true;
            }
        } catch (Throwable t) {
            LOGGER.debug("[EndTracker-Xaero] Error removing waypoints in-memory: {}", t.getMessage());
        }
        return false;
    }

    private static boolean shouldRemoveWaypoint(String name, String initials, RemoveFilter filter) {
        // A symbol alone is not ownership: players also use S, E, stars and arrows.
        boolean isEst = ("End City (Est)".equals(name) && "?".equals(initials))
                || ("End Ship (Est)".equals(name) && "★".equals(initials));
        boolean isRoute = "Route (Unexplored)".equals(name) && "→".equals(initials);
        boolean isConfirmedCity = "End City".equals(name) && "E".equals(initials);
        boolean isConfirmedShip = "End Ship".equals(name) && "S".equals(initials);
        boolean isLooted = ("End Ship (Looted)".equals(name) && "S".equals(initials))
                || ("End City (Looted)".equals(name) && "E".equals(initials));

        return switch (filter) {
            case ESTIMATED_ONLY -> isEst;
            case ESTIMATED_AND_CITY -> isEst || isConfirmedCity;
            case ALL_CITY_MARKERS -> isEst || isConfirmedCity || isConfirmedShip || isLooted;
            case ROUTE_ONLY -> isRoute;
        };
    }

    private static boolean saveCurrentWorld(Object minimapSession, Object currentWorld) {
        try {
            Object io = minimapSession.getClass().getMethod("getWorldManagerIO").invoke(minimapSession);
            if (io != null) {
                Method saveWorld = io.getClass().getMethod("saveWorld", currentWorld.getClass());
                saveWorld.invoke(io, currentWorld);
                return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private static void removeMatchingFromDisk(Set<String> activeWorldNames, int cx, int cz, double radius, RemoveFilter filter) {
        Path gameDir = FabricLoader.getInstance().getGameDir();
        List<Path> baseDirs = List.of(
                gameDir.resolve("xaero").resolve("minimap"),
                gameDir.resolve("XaeroWaypoints")
        );

        String[] endDimNames = new String[]{"dim%1", "dim%minecraft~the_end", "dim%the_end"};

        for (Path base : baseDirs) {
            if (!Files.isDirectory(base)) continue;
            // Fallback aliases are alternatives, never edit multiple worlds for one request.
            for (String worldName : activeWorldNames) {
                Path worldDir = base.resolve(worldName);
                if (!Files.isDirectory(worldDir)) continue;

                for (String dimName : endDimNames) {
                    Path dimDir = worldDir.resolve(dimName);
                    if (!Files.isDirectory(dimDir)) continue;

                    Path[] targetFiles = new Path[]{
                            dimDir.resolve("mw$default.txt"),
                            dimDir.resolve("mw$default_1.txt"),
                            dimDir.resolve("waypoints.txt")
                    };

                    for (Path file : targetFiles) {
                        if (!Files.exists(file)) continue;
                        try {
                            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
                            List<String> preserved = new ArrayList<>();
                            boolean changed = false;

                            for (String line : lines) {
                                if (line.startsWith("waypoint:")) {
                                    String[] parts = line.split(":");
                                    if (parts.length >= 6) {
                                        String name = parts[1];
                                        String initials = parts[2];
                                        if (shouldRemoveWaypoint(name, initials, filter)) {
                                            if (radius < 0) {
                                                changed = true;
                                                continue;
                                            } else {
                                                try {
                                                    int wx = Integer.parseInt(parts[3]);
                                                    int wz = Integer.parseInt(parts[5]);
                                                    double dx = wx - cx;
                                                    double dz = wz - cz;
                                                    if ((dx * dx + dz * dz) <= radius * radius) {
                                                        changed = true;
                                                        continue;
                                                    }
                                                } catch (NumberFormatException ignored) {}
                                            }
                                        }
                                    }
                                }
                                preserved.add(line);
                            }

                            if (changed) {
                                Files.write(file, preserved, StandardCharsets.UTF_8,
                                        StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
                                LOGGER.debug("[EndTracker-Xaero] Updated {} on disk.", file.getFileName());
                            }
                        } catch (Exception e) {
                            LOGGER.warn("[EndTracker-Xaero] Could not update {}", file, e);
                        }
                    }
                }
                return;
            }
        }
    }

    // =========================================================================
    // Strategy 1: Live In-Memory Injection
    // =========================================================================

    private static MemoryResult addWaypointInMemory(String name, String symbol, int x, int y, int z, int color) {
        try {
            Class<?> waypointClass = Class.forName("xaero.common.minimap.waypoints.Waypoint");
            Object newWaypoint = createWaypointInstance(waypointClass, x, y, z, name, symbol, color);
            if (newWaypoint == null) return new MemoryResult(false, false);

            // Modern Xaero 26.x Architecture
            MemoryResult modern = tryModernMinimapInjection(newWaypoint, name, symbol, x, y, z);
            if (modern.injected()) {
                return modern;
            }

            // Fallback: Legacy Xaero Architecture
            if (tryLegacyMinimapInjection(newWaypoint, name, symbol, x, y, z)) {
                return new MemoryResult(true, false);
            }
        } catch (Throwable t) {
            LOGGER.warn("[EndTracker-Xaero] In-memory injection exception: {}", t.getMessage());
        }
        return new MemoryResult(false, false);
    }

    private static MemoryResult tryModernMinimapInjection(
            Object newWaypoint,
            String name,
            String symbol,
            int x, int y, int z
    ) {
        try {
            Class<?> sessionClass = Class.forName("xaero.common.XaeroMinimapSession");
            LocalPlayer player = Minecraft.getInstance().player;
            Object session = null;

            if (player != null) {
                try {
                    session = sessionClass.getMethod("getForPlayer", LocalPlayer.class).invoke(null, player);
                } catch (Throwable ignored) {}
            }
            if (session == null) {
                try {
                    session = sessionClass.getMethod("getCurrentSession").invoke(null);
                } catch (Throwable ignored) {}
            }
            if (session == null) return new MemoryResult(false, false);

            Object processor = session.getClass().getMethod("getMinimapProcessor").invoke(session);
            if (processor == null) return new MemoryResult(false, false);

            Object minimapSession = processor.getClass().getMethod("getSession").invoke(processor);
            if (minimapSession == null) return new MemoryResult(false, false);

            Object worldManager = minimapSession.getClass().getMethod("getWorldManager").invoke(minimapSession);
            if (worldManager == null) return new MemoryResult(false, false);

            Object currentWorld = worldManager.getClass().getMethod("getCurrentWorld").invoke(worldManager);
            if (currentWorld == null) return new MemoryResult(false, false);

            Object waypointSet = currentWorld.getClass().getMethod("getCurrentWaypointSet").invoke(currentWorld);
            if (waypointSet == null) return new MemoryResult(false, false);

            // Deduplicate existing waypoints in-memory before adding
            try {
                Object iterable = waypointSet.getClass().getMethod("getWaypoints").invoke(waypointSet);
                if (iterable instanceof Iterable<?> waypointsIterable) {
                    for (Object existing : waypointsIterable) {
                        if (existing == null) continue;
                        String exName = (String) existing.getClass().getMethod("getName").invoke(existing);
                        String exSym = (String) existing.getClass().getMethod("getInitials").invoke(existing);
                        int exX = (int) existing.getClass().getMethod("getX").invoke(existing);
                        int exZ = (int) existing.getClass().getMethod("getZ").invoke(existing);
                        if (Math.abs(exX - x) <= 4 && Math.abs(exZ - z) <= 4
                                && Objects.equals(exName, name) && Objects.equals(exSym, symbol)) {
                            return new MemoryResult(true, true);
                        }
                    }
                }
            } catch (Throwable ignored) {}

            Method addMethod = waypointSet.getClass().getMethod("add", newWaypoint.getClass());
            addMethod.invoke(waypointSet, newWaypoint);

            boolean saved = saveCurrentWorld(minimapSession, currentWorld);
            return new MemoryResult(true, saved);
        } catch (Throwable t) {
            LOGGER.debug("[EndTracker-Xaero] Modern injection failed: {}", t.getMessage());
            return new MemoryResult(false, false);
        }
    }

    private static boolean tryLegacyMinimapInjection(
            Object newWaypoint,
            String name,
            String symbol,
            int x, int y, int z
    ) {
        try {
            Class<?> sessionClass = Class.forName("xaero.common.XaeroMinimapSession");
            Object session = sessionClass.getMethod("getCurrentSession").invoke(null);
            if (session == null) return false;

            Object waypointsManager = session.getClass().getMethod("getWaypointsManager").invoke(session);
            if (waypointsManager == null) return false;

            Object currentWorld = waypointsManager.getClass().getMethod("getCurrentWorld").invoke(waypointsManager);
            if (currentWorld == null) return false;

            Object currentSet = currentWorld.getClass().getMethod("getCurrentSet").invoke(currentWorld);
            if (currentSet == null) return false;

            Object container = currentSet.getClass().getMethod("getList").invoke(currentSet);
            if (container instanceof Map map) {
                map.put(name + "_" + symbol + "_" + x + "_" + y + "_" + z, newWaypoint);
                return true;
            } else if (container instanceof Collection col) {
                col.add(newWaypoint);
                return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private static Object createWaypointInstance(
            Class<?> waypointClass,
            int x, int y, int z,
            String name, String symbol, int color
    ) {
        for (Constructor<?> ctor : waypointClass.getConstructors()) {
            Class<?>[] pTypes = ctor.getParameterTypes();
            if (pTypes.length >= 6 &&
                pTypes[0] == int.class && pTypes[1] == int.class && pTypes[2] == int.class &&
                pTypes[3] == String.class && pTypes[4] == String.class && pTypes[5] == int.class) {

                Object[] args = new Object[pTypes.length];
                args[0] = x;
                args[1] = y;
                args[2] = z;
                args[3] = name;
                args[4] = symbol;
                args[5] = color;

                for (int i = 6; i < pTypes.length; i++) {
                    if (pTypes[i] == boolean.class) args[i] = false;
                    else if (pTypes[i] == int.class) args[i] = 0;
                    else if (pTypes[i] == double.class) args[i] = 0.0;
                    else if (pTypes[i] == float.class) args[i] = 0.0f;
                    else if (pTypes[i] == String.class) args[i] = "";
                    else args[i] = null;
                }

                try {
                    return ctor.newInstance(args);
                } catch (Throwable ignored) {}
            }
        }
        return null;
    }

    // =========================================================================
    // Strategy 2: Direct On-Disk Fallback (Serialized Background Executor)
    // =========================================================================

    private static boolean addWaypointToFile(
            Set<String> activeWorldNames,
            String name, String symbol, int x, int y, int z, int color
    ) {
        Path gameDir = FabricLoader.getInstance().getGameDir();
        Path modernRoot = gameDir.resolve("xaero").resolve("minimap");
        Path legacyRoot = gameDir.resolve("XaeroWaypoints");

        List<Path> rootsToUse = new ArrayList<>();
        if (Files.isDirectory(modernRoot)) {
            rootsToUse.add(modernRoot);
        }
        if (Files.isDirectory(legacyRoot) && rootsToUse.isEmpty()) {
            rootsToUse.add(legacyRoot);
        }
        if (rootsToUse.isEmpty()) {
            rootsToUse.add(modernRoot);
        }

        String waypointLine = String.format(Locale.ROOT,
                "waypoint:%s:%s:%d:%d:%d:%d:false:0:gui.xaero_default:false:0:1:true",
                name, symbol, x, y, z, color
        );
        String header = "#\n#waypoint:name:initials:x:y:z:color:disabled:type:set:rotate_on_tp:tp_yaw:visibility_type:destination\n#\n";
        String coordNeedle = ":" + x + ":" + y + ":" + z + ":";

        boolean written = false;
        for (Path root : rootsToUse) {
            try {
                Files.createDirectories(root);
                Path chosenWorldDir = null;
                for (String wName : activeWorldNames) {
                    Path candidate = root.resolve(wName);
                    if (Files.isDirectory(candidate)) {
                        chosenWorldDir = candidate;
                        break;
                    }
                }
                if (chosenWorldDir == null && !activeWorldNames.isEmpty()) {
                    chosenWorldDir = root.resolve(activeWorldNames.iterator().next());
                }
                if (chosenWorldDir != null && writeToEndDimensionFiles(chosenWorldDir, waypointLine, header, coordNeedle)) {
                    written = true;
                }
            } catch (Throwable t) {
                LOGGER.warn("[EndTracker-Xaero] File writing error on root {}: {}", root, t.getMessage());
            }
        }
        return written;
    }

    private static boolean writeToEndDimensionFiles(
            Path worldDir,
            String waypointLine,
            String header,
            String coordNeedle
    ) {
        Path dimDir = worldDir.resolve("dim%1");
        try {
            Files.createDirectories(dimDir);
            Path targetFile = dimDir.resolve("mw$default_1.txt");
            if (!Files.exists(targetFile) && Files.exists(dimDir.resolve("mw$default.txt"))) {
                targetFile = dimDir.resolve("mw$default.txt");
            }
            if (!Files.exists(targetFile)) {
                Files.writeString(targetFile, header + waypointLine + "\n", StandardCharsets.UTF_8);
            } else {
                String existing = Files.readString(targetFile, StandardCharsets.UTF_8);
                if (!existing.contains(coordNeedle)) {
                    String toAppend = (existing.endsWith("\n") || existing.isEmpty() ? "" : "\n") + waypointLine + "\n";
                    Files.writeString(targetFile, toAppend, StandardCharsets.UTF_8, StandardOpenOption.APPEND);
                }
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static Set<String> getActiveWorldNames() {
        Set<String> names = new LinkedHashSet<>();

        try {
            Class<?> sessionClass = Class.forName("xaero.common.XaeroMinimapSession");
            LocalPlayer player = Minecraft.getInstance().player;
            Object session = null;
            if (player != null) {
                try {
                    session = sessionClass.getMethod("getForPlayer", LocalPlayer.class).invoke(null, player);
                } catch (Throwable ignored) {}
            }
            if (session == null) {
                session = sessionClass.getMethod("getCurrentSession").invoke(null);
            }
            if (session != null) {
                Object processor = session.getClass().getMethod("getMinimapProcessor").invoke(session);
                Object minimapSession = processor != null ? processor.getClass().getMethod("getSession").invoke(processor) : null;
                Object worldManager = minimapSession != null ? minimapSession.getClass().getMethod("getWorldManager").invoke(minimapSession) : null;
                Object rootContainer = worldManager != null ? worldManager.getClass().getMethod("getCurrentRootContainer").invoke(worldManager) : null;
                if (rootContainer != null) {
                    Path dirPath = (Path) rootContainer.getClass().getMethod("getDirectoryPath").invoke(rootContainer);
                    if (dirPath != null && dirPath.getFileName() != null) {
                        String folder = dirPath.getFileName().toString();
                        if (isWorldFolder(folder)) return Set.of(folder);
                    }
                }
            }
        } catch (Throwable ignored) {}

        try {
            Minecraft client = Minecraft.getInstance();
            if (client != null) {
                if (client.hasSingleplayerServer() && client.getSingleplayerServer() != null) {
                    Path rootPath = client.getSingleplayerServer().getWorldPath(LevelResource.ROOT);
                    if (rootPath != null) {
                        Path norm = rootPath.toAbsolutePath().normalize();
                        if (norm.getFileName() != null) {
                            String dirName = norm.getFileName().toString();
                            names.add(dirName);
                            names.add("Singleplayer_" + dirName);
                        }
                    }
                    String levelName = client.getSingleplayerServer().getWorldData().getLevelName();
                    names.add(levelName);
                    names.add("Singleplayer_" + levelName);
                    names.add(sanitize(levelName));
                    names.add("Singleplayer_" + sanitize(levelName));
                } else if (client.getCurrentServer() != null) {
                    String ip = client.getCurrentServer().ip;
                    names.add("Multiplayer_" + sanitize(ip));
                    names.add(sanitize(ip));
                    names.add(ip);
                }
            }
        } catch (Throwable ignored) {}

        names.removeIf(name -> !isWorldFolder(name));
        return names;
    }

    private static boolean isWorldFolder(String name) {
        if (name == null || name.isBlank() || name.equals(".") || name.equals("..")) return false;
        try {
            Path path = Path.of(name);
            return path.getRoot() == null && path.getNameCount() == 1;
        } catch (InvalidPathException invalid) {
            return false;
        }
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
}
