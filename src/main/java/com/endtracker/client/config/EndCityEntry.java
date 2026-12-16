package com.endtracker.client.config;

import com.google.gson.JsonObject;
import net.minecraft.client.resources.language.I18n;

import java.util.UUID;

/**
 * Immutable record representing a single discovered End City or End Ship.
 */
public record EndCityEntry(
        UUID id,
        int x, int y, int z,
        long timestamp,
        boolean visited,
        boolean hasShip,
        boolean elytraSeen,
        boolean elytraLooted
) {

    /** Backward-compatible 7-argument constructor. */
    public EndCityEntry(UUID id, int x, int y, int z, long timestamp, boolean visited, boolean hasShip) {
        this(id, x, y, z, timestamp, visited, hasShip, false, visited && hasShip);
    }

    // =====================================================================
    // Factory Methods
    // =====================================================================

    public static EndCityEntry create(int x, int y, int z) {
        return new EndCityEntry(UUID.randomUUID(), x, y, z, System.currentTimeMillis(), false, false, false, false);
    }

    public static EndCityEntry create(int x, int y, int z, boolean hasShip) {
        return new EndCityEntry(UUID.randomUUID(), x, y, z, System.currentTimeMillis(), false, hasShip, false, false);
    }

    public EndCityEntry withVisited(boolean visited) {
        return new EndCityEntry(id, x, y, z, timestamp, visited, hasShip, elytraSeen, elytraLooted);
    }

    public EndCityEntry withShip(boolean hasShip) {
        return new EndCityEntry(id, x, y, z, timestamp, visited, hasShip, elytraSeen, elytraLooted);
    }

    public EndCityEntry withPosition(int nx, int ny, int nz) {
        return new EndCityEntry(id, nx, ny, nz, timestamp, visited, hasShip, elytraSeen, elytraLooted);
    }

    public EndCityEntry withElytraSeen(boolean seen) {
        return new EndCityEntry(id, x, y, z, timestamp, visited, hasShip, seen, elytraLooted);
    }

    public EndCityEntry withLooted(boolean visited, boolean elytraLooted) {
        return new EndCityEntry(id, x, y, z, timestamp, visited, hasShip, elytraSeen, elytraLooted);
    }

    // =====================================================================
    // JSON Serialization (backward-compatible with schema v1 & v2)
    // =====================================================================

    /** Serializes this entry to a Gson {@link JsonObject}. */
    public JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("id", id.toString());
        json.addProperty("x", x);
        json.addProperty("y", y);
        json.addProperty("z", z);
        json.addProperty("timestamp", timestamp);
        json.addProperty("visited", visited);
        json.addProperty("hasShip", hasShip);
        json.addProperty("elytraSeen", elytraSeen);
        json.addProperty("elytraLooted", elytraLooted);
        return json;
    }

    /** Deserializes an entry from a Gson {@link JsonObject}. */
    public static EndCityEntry fromJson(JsonObject json) {
        boolean visited = json.get("visited").getAsBoolean();
        boolean hasShip = json.has("hasShip") && json.get("hasShip").getAsBoolean();
        boolean elytraSeen = json.has("elytraSeen") && json.get("elytraSeen").getAsBoolean();
        boolean elytraLooted = json.has("elytraLooted")
                ? json.get("elytraLooted").getAsBoolean()
                : (visited && hasShip);
        return new EndCityEntry(
                UUID.fromString(json.get("id").getAsString()),
                json.get("x").getAsInt(),
                json.get("y").getAsInt(),
                json.get("z").getAsInt(),
                json.get("timestamp").getAsLong(),
                visited,
                hasShip,
                elytraSeen,
                elytraLooted
        );
    }

    // =====================================================================
    // Utility
    // =====================================================================

    /** 3D Euclidean distance from this entry to the given position. */
    public double distanceTo(double px, double py, double pz) {
        double dx = x - px;
        double dy = y - py;
        double dz = z - pz;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** 2D horizontal (XZ) distance from this entry to the given position. */
    public double distanceHorizontalTo(double px, double pz) {
        double dx = x - px;
        double dz = z - pz;
        return Math.sqrt(dx * dx + dz * dz);
    }

    /**
     * Formatted string for display in chat messages (localized via client I18n).
     */
    public String toDisplayString() {
        String statusKey = hasShip
                ? (visited ? "endtracker.label.looted" : "endtracker.label.unlooted")
                : (visited ? "endtracker.label.visited" : "endtracker.label.unvisited");
        String status = I18n.get(statusKey);
        String ship = I18n.get(hasShip ? "endtracker.label.ship_tag" : "endtracker.label.no_ship_tag");
        return String.format("%s %s §7[§e%d§7, §e%d§7, §e%d§7]", status, ship, x, y, z);
    }
}
