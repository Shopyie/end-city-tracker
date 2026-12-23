package com.endtracker.client.integration;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Pure-reflection optional integration with JourneyMap (v6 / API v2).
 *
 * <p>Works without any compile-time dependency on JourneyMap across Minecraft
 * 1.21.1, 26.2, 26.3, and 26.4 (Fabric &amp; NeoForge). Strictly scopes all
 * mutations and removals to waypoints owned by {@code modId = "endtracker"}
 * in {@code minecraft:the_end} so player-created markers are never touched.</p>
 */
public final class JourneyMapIntegration {

    private static final Logger LOGGER = LoggerFactory.getLogger("EndTracker-JourneyMap");
    public static final String MOD_ID = "endtracker";
    private static final String END_DIMENSION = "minecraft:the_end";

    // RGB colors (0xRRGGBB) matching Xaero palette semantics
    public static final int COLOR_CONFIRMED_SHIP = 0xFFAA00; // Gold / Orange
    public static final int COLOR_CONFIRMED      = 0xAA55FF; // Purple / Magenta
    public static final int COLOR_LOOTED         = 0x888888; // Muted Gray
    public static final int COLOR_PREDICTED_SHIP = 0xFFFF55; // Bright Yellow
    public static final int COLOR_PREDICTED      = 0x55FFFF; // Aqua / Cyan
    public static final int COLOR_ROUTE          = 0x00FFFF; // Bright Cyan

    public enum RemoveFilter {
        ESTIMATED_ONLY,
        ESTIMATED_AND_CITY,
        ALL_CITY_MARKERS,
        ROUTE_ONLY
    }

    public record ReflectionHandles(
            Method createWaypoint,
            Method storeGetInstance,
            Method storeGetAll,
            Method storeSave,
            boolean saveUsesScope,
            Method storeRemove,
            boolean removeUsesScope,
            Method scopeSelf
    ) {}

    private static volatile Boolean jmPresent = null;
    private static volatile ReflectionHandles cachedHandles = null;
    private static volatile boolean handlesLookupAttempted = false;

    private JourneyMapIntegration() {}

    public static boolean isJourneyMapAvailable() {
        if (jmPresent == null) {
            boolean hasMod = FabricLoader.getInstance().isModLoaded("journeymap");
            if (!hasMod) {
                try {
                    Class.forName("journeymap.common.waypoint.WaypointStore");
                    hasMod = true;
                } catch (ClassNotFoundException ignored) {}
            }
            if (!hasMod) {
                try {
                    Class.forName("journeymap.client.waypoint.WaypointStore");
                    hasMod = true;
                } catch (ClassNotFoundException ignored) {}
            }
            jmPresent = hasMod;
            if (jmPresent) {
                LOGGER.info("[EndTracker-JourneyMap] JourneyMap detected. Active waypoint integration enabled.");
            }
        }
        return jmPresent;
    }

    public static int resolveColor(boolean predicted, boolean hasShip) {
        if (hasShip) {
            return predicted ? COLOR_PREDICTED_SHIP : COLOR_CONFIRMED_SHIP;
        }
        return predicted ? COLOR_PREDICTED : COLOR_CONFIRMED;
    }

    public static boolean shouldRemoveWaypoint(String modId, String name, RemoveFilter filter) {
        if (!MOD_ID.equals(modId) || name == null) return false;
        boolean isEst = "End City (Est)".equals(name) || "End Ship (Est)".equals(name);
        boolean isRoute = "Route (Unexplored)".equals(name);
        boolean isConfirmedCity = "End City".equals(name);
        boolean isConfirmedShip = "End Ship".equals(name);
        boolean isLooted = "End Ship (Looted)".equals(name) || "End City (Looted)".equals(name);

        return switch (filter) {
            case ESTIMATED_ONLY -> isEst;
            case ESTIMATED_AND_CITY -> isEst || isConfirmedCity;
            case ALL_CITY_MARKERS -> isEst || isConfirmedCity || isConfirmedShip || isLooted;
            case ROUTE_ONLY -> isRoute;
        };
    }

    public static boolean addWaypoint(String name, int x, int y, int z, boolean predicted) {
        return addWaypoint(name, x, y, z, predicted, false);
    }

    public static boolean addWaypoint(String name, int x, int y, int z, boolean predicted, boolean hasShip) {
        if (!isJourneyMapAvailable()) return false;
        int color = resolveColor(predicted, hasShip);
        boolean persistent = !predicted;
        runOnClientThread(() -> {
            if (!predicted) {
                removeMatchingInternal(x, z, 125.0, RemoveFilter.ALL_CITY_MARKERS);
            }
            saveWaypointInternal(name, x, y, z, color, persistent);
        });
        return true;
    }

    public static boolean markWaypointLooted(int x, int y, int z, boolean hasShip) {
        if (!isJourneyMapAvailable()) return false;
        String name = hasShip ? "End Ship (Looted)" : "End City (Looted)";
        runOnClientThread(() -> {
            removeMatchingInternal(x, z, 125.0, RemoveFilter.ALL_CITY_MARKERS);
            saveWaypointInternal(name, x, y, z, COLOR_LOOTED, true);
        });
        return true;
    }

    public static boolean setRouteWaypoint(int x, int y, int z) {
        if (!isJourneyMapAvailable()) return false;
        runOnClientThread(() -> {
            removeMatchingInternal(-1, -1, -1, RemoveFilter.ROUTE_ONLY);
            saveWaypointInternal("Route (Unexplored)", x, y, z, COLOR_ROUTE, false);
        });
        return true;
    }

    public static void removeRouteWaypoints() {
        if (!isJourneyMapAvailable()) return;
        runOnClientThread(() -> removeMatchingInternal(-1, -1, -1, RemoveFilter.ROUTE_ONLY));
    }

    public static void removeEstimatedWaypoints() {
        if (!isJourneyMapAvailable()) return;
        runOnClientThread(() -> removeMatchingInternal(-1, -1, -1, RemoveFilter.ESTIMATED_ONLY));
    }

    public static void removeNearbyEstimatedWaypoint(int x, int z, double radius) {
        removeNearbyWaypoints(x, z, radius, false);
    }

    public static void removeNearbyWaypoints(int x, int z, double radius, boolean includeConfirmedCity) {
        if (!isJourneyMapAvailable()) return;
        RemoveFilter filter = includeConfirmedCity ? RemoveFilter.ESTIMATED_AND_CITY : RemoveFilter.ESTIMATED_ONLY;
        runOnClientThread(() -> removeMatchingInternal(x, z, radius, filter));
    }

    private static void runOnClientThread(Runnable task) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.isSameThread()) {
            task.run();
        } else {
            mc.execute(task);
        }
    }

    public static ReflectionHandles resolveApiHandles() throws Exception {
        Class<?> factoryClass = Class.forName("journeymap.api.v2.common.waypoint.WaypointFactory");
        Method createWaypoint = factoryClass.getMethod(
                "createWaypoint", String.class, BlockPos.class, String.class, String.class, boolean.class
        );

        Class<?> storeClass;
        try {
            storeClass = Class.forName("journeymap.common.waypoint.WaypointStore");
        } catch (ClassNotFoundException ignored) {
            storeClass = Class.forName("journeymap.client.waypoint.WaypointStore");
        }

        Method getInstance = storeClass.getMethod("getInstance");
        Method getAll = storeClass.getMethod("getAll");

        Class<?> wpClass = Class.forName("journeymap.client.waypoint.ClientWaypointImpl");
        Class<?> scopeClass = null;
        Method scopeSelf = null;
        try {
            scopeClass = Class.forName("journeymap.common.waypoint.WaypointScope");
            scopeSelf = scopeClass.getMethod("self");
        } catch (ClassNotFoundException | NoSuchMethodException ignored) {}

        Method saveMethod = null;
        boolean saveUsesScope = false;
        if (scopeClass != null && scopeSelf != null) {
            try {
                saveMethod = storeClass.getMethod("save", wpClass, boolean.class, scopeClass);
                saveUsesScope = true;
            } catch (NoSuchMethodException ignored) {}
        }
        if (saveMethod == null) {
            saveMethod = storeClass.getMethod("save", wpClass, boolean.class);
        }

        Method removeMethod = null;
        boolean removeUsesScope = false;
        if (scopeClass != null && scopeSelf != null) {
            try {
                removeMethod = storeClass.getMethod("remove", wpClass, boolean.class, scopeClass);
                removeUsesScope = true;
            } catch (NoSuchMethodException ignored) {}
        }
        if (removeMethod == null) {
            removeMethod = storeClass.getMethod("remove", wpClass, boolean.class);
        }

        return new ReflectionHandles(
                createWaypoint, getInstance, getAll,
                saveMethod, saveUsesScope,
                removeMethod, removeUsesScope,
                scopeSelf
        );
    }

    private static ReflectionHandles getHandles() {
        ReflectionHandles h = cachedHandles;
        if (h != null) return h;
        if (handlesLookupAttempted) return null;
        synchronized (JourneyMapIntegration.class) {
            if (cachedHandles != null) return cachedHandles;
            if (handlesLookupAttempted) return null;
            handlesLookupAttempted = true;
            try {
                cachedHandles = resolveApiHandles();
                return cachedHandles;
            } catch (Throwable t) {
                LOGGER.warn("[EndTracker-JourneyMap] Could not bind JourneyMap API v2: {}", t.getMessage());
                return null;
            }
        }
    }

    private static void saveWaypointInternal(String name, int x, int y, int z, int colorRgb, boolean persistent) {
        ReflectionHandles h = getHandles();
        if (h == null) return;
        try {
            Object store = h.storeGetInstance().invoke(null);
            if (store == null) return;

            Object wp = h.createWaypoint().invoke(null, MOD_ID, new BlockPos(x, y, z), name, END_DIMENSION, persistent);
            if (wp == null) return;

            invokeIfPresent(wp, "setColor", new Class<?>[]{int.class}, colorRgb);
            invokeIfPresent(wp, "setEnabled", new Class<?>[]{boolean.class}, true);
            invokeIfPresent(wp, "setPersistent", new Class<?>[]{boolean.class}, persistent);
            invokeIfPresent(wp, "setDirty", new Class<?>[]{boolean.class}, true);

            if (h.saveUsesScope() && h.scopeSelf() != null) {
                Object scope = h.scopeSelf().invoke(null);
                h.storeSave().invoke(store, wp, true, scope);
            } else {
                h.storeSave().invoke(store, wp, true);
            }
        } catch (Throwable t) {
            LOGGER.debug("[EndTracker-JourneyMap] Could not save waypoint '{}' at ({},{},{}): {}",
                    name, x, y, z, t.getMessage());
        }
    }

    private static void removeMatchingInternal(int cx, int cz, double radius, RemoveFilter filter) {
        ReflectionHandles h = getHandles();
        if (h == null) return;
        try {
            Object store = h.storeGetInstance().invoke(null);
            if (store == null) return;

            Object raw = h.storeGetAll().invoke(store);
            if (!(raw instanceof Collection<?> all)) return;

            List<Object> snapshot = new ArrayList<>(all);
            Object selfScope = (h.removeUsesScope() && h.scopeSelf() != null) ? h.scopeSelf().invoke(null) : null;

            for (Object wp : snapshot) {
                if (wp == null) continue;
                String modId = safeString(wp, "getModId");
                String name = safeString(wp, "getName");
                if (!shouldRemoveWaypoint(modId, name, filter)) continue;

                if (!isEndWaypoint(wp)) continue;

                if (radius > 0) {
                    Integer wx = safeInt(wp, "getX");
                    Integer wz = safeInt(wp, "getZ");
                    if (wx == null || wz == null) continue;
                    double dx = wx - cx;
                    double dz = wz - cz;
                    if ((dx * dx + dz * dz) > (radius * radius)) continue;
                }

                if (h.removeUsesScope() && selfScope != null) {
                    h.storeRemove().invoke(store, wp, true, selfScope);
                } else {
                    h.storeRemove().invoke(store, wp, true);
                }
            }
        } catch (Throwable t) {
            LOGGER.debug("[EndTracker-JourneyMap] Could not remove waypoints ({}): {}", filter, t.getMessage());
        }
    }

    private static boolean isEndWaypoint(Object wp) {
        try {
            Method getDims = wp.getClass().getMethod("getDimensions");
            Object res = getDims.invoke(wp);
            if (res instanceof Collection<?> dims && !dims.isEmpty()) {
                for (Object d : dims) {
                    String s = String.valueOf(d);
                    if (END_DIMENSION.equals(s) || "the_end".equals(s)) {
                        return true;
                    }
                }
                return false;
            }
        } catch (Throwable ignored) {}
        return true;
    }

    private static void invokeIfPresent(Object target, String name, Class<?>[] paramTypes, Object arg) {
        try {
            Method m = target.getClass().getMethod(name, paramTypes);
            m.invoke(target, arg);
        } catch (Throwable ignored) {}
    }

    private static String safeString(Object target, String method) {
        try {
            Object val = target.getClass().getMethod(method).invoke(target);
            return val != null ? val.toString() : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Integer safeInt(Object target, String method) {
        try {
            Object val = target.getClass().getMethod(method).invoke(target);
            return (val instanceof Number n) ? n.intValue() : null;
        } catch (Throwable ignored) {
            return null;
        }
    }
}
