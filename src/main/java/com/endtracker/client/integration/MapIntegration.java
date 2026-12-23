package com.endtracker.client.integration;

import net.minecraft.client.resources.language.I18n;

/**
 * Facade dispatching waypoint operations to all installed map mods
 * (Xaero's Minimap / World Map and/or JourneyMap).
 */
public final class MapIntegration {

    private MapIntegration() {}

    public static boolean isAnyMapAvailable() {
        return XaeroIntegration.isXaeroAvailable() || JourneyMapIntegration.isJourneyMapAvailable();
    }

    public static String getActiveMapTag() {
        boolean xaero = XaeroIntegration.isXaeroAvailable();
        boolean jm = JourneyMapIntegration.isJourneyMapAvailable();
        if (xaero && jm) return I18n.get("endtracker.label.maps_active");
        if (xaero) return I18n.get("endtracker.label.xaero_active");
        if (jm) return I18n.get("endtracker.label.journeymap_active");
        return "";
    }

    public static boolean addWaypoint(String name, int x, int y, int z, boolean predicted) {
        return addWaypoint(name, x, y, z, predicted, false);
    }

    public static boolean addWaypoint(String name, int x, int y, int z, boolean predicted, boolean hasShip) {
        boolean xaeroOk = XaeroIntegration.addWaypoint(name, x, y, z, predicted, hasShip);
        boolean jmOk = JourneyMapIntegration.addWaypoint(name, x, y, z, predicted, hasShip);
        return xaeroOk || jmOk;
    }

    public static boolean markWaypointLooted(int x, int y, int z, boolean hasShip) {
        boolean xaeroOk = XaeroIntegration.markWaypointLooted(x, y, z, hasShip);
        boolean jmOk = JourneyMapIntegration.markWaypointLooted(x, y, z, hasShip);
        return xaeroOk || jmOk;
    }

    public static boolean setRouteWaypoint(int x, int y, int z) {
        boolean xaeroOk = XaeroIntegration.setRouteWaypoint(x, y, z);
        boolean jmOk = JourneyMapIntegration.setRouteWaypoint(x, y, z);
        return xaeroOk || jmOk;
    }

    public static void removeRouteWaypoints() {
        XaeroIntegration.removeRouteWaypoints();
        JourneyMapIntegration.removeRouteWaypoints();
    }

    public static void removeEstimatedWaypoints() {
        XaeroIntegration.removeEstimatedWaypoints();
        JourneyMapIntegration.removeEstimatedWaypoints();
    }

    public static void removeNearbyEstimatedWaypoint(int x, int z, double radius) {
        XaeroIntegration.removeNearbyEstimatedWaypoint(x, z, radius);
        JourneyMapIntegration.removeNearbyEstimatedWaypoint(x, z, radius);
    }

    public static void removeNearbyWaypoints(int x, int z, double radius, boolean includeConfirmedCity) {
        XaeroIntegration.removeNearbyWaypoints(x, z, radius, includeConfirmedCity);
        JourneyMapIntegration.removeNearbyWaypoints(x, z, radius, includeConfirmedCity);
    }
}
