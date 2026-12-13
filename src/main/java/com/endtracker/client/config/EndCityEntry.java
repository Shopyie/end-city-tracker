package com.endtracker.client.config;

import com.google.gson.JsonObject;

import java.util.UUID;

/**
 * Immutable record representing a single discovered End City.
 *
 * <p>Uses Java 21 record syntax — the compiler generates the constructor,
 * accessors, {@code equals()}, {@code hashCode()}, and {@code toString()}.</p>
 *
 * <h2>Fields</h2>
 * <ul>
 *   <li>{@code id} — Unique identifier for targeted updates (mark-visited).</li>
 *   <li>{@code x, y, z} — Block coordinates of the detected purpur/endrod block.
 *       Not necessarily the exact center of the city, but within its footprint.</li>
 *   <li>{@code timestamp} — Unix millis when this entry was created.</li>
 *   <li>{@code visited} — Whether the player has marked this city as visited.
 *       Unvisited cities are candidates for the {@code /endtracker next} command.</li>
 * </ul>
 *
 * <h2>Serialization</h2>
 * Supports JSON (Gson) for local file persistence. No network serialization
 * is needed since this is a client-only mod.
 */
public record EndCityEntry(
        UUID id,
        int x, int y, int z,
        long timestamp,
        boolean visited,
        boolean hasShip
) {

    // =====================================================================
    // Factory Methods
    // =====================================================================

    /**
     * Creates a new entry with an auto-generated UUID and current timestamp.
     * This is the primary factory used during gameplay (auto-detection and /add).
     */
    public static EndCityEntry create(int x, int y, int z) {
        return new EndCityEntry(UUID.randomUUID(), x, y, z, System.currentTimeMillis(), false, false);
    }

    public static EndCityEntry create(int x, int y, int z, boolean hasShip) {
        return new EndCityEntry(UUID.randomUUID(), x, y, z, System.currentTimeMillis(), false, hasShip);
    }

    /**
     * Returns a copy with the visited flag changed.
     * Records are immutable, so a new instance is created.
     */
    public EndCityEntry withVisited(boolean visited) {
        return new EndCityEntry(id, x, y, z, timestamp, visited, hasShip);
    }

    public EndCityEntry withShip(boolean hasShip) {
        return new EndCityEntry(id, x, y, z, timestamp, visited, hasShip);
    }

    // =====================================================================
    // JSON Serialization (for local file persistence)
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
        return json;
    }

    /** Deserializes an entry from a Gson {@link JsonObject}. */
    public static EndCityEntry fromJson(JsonObject json) {
        return new EndCityEntry(
                UUID.fromString(json.get("id").getAsString()),
                json.get("x").getAsInt(),
                json.get("y").getAsInt(),
                json.get("z").getAsInt(),
                json.get("timestamp").getAsLong(),
                json.get("visited").getAsBoolean(),
                json.has("hasShip") && json.get("hasShip").getAsBoolean()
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
        String status = net.minecraft.client.resources.language.I18n.get(
                visited ? "endtracker.label.visited" : "endtracker.label.unvisited");
        String ship = net.minecraft.client.resources.language.I18n.get(
                hasShip ? "endtracker.label.ship_tag" : "endtracker.label.no_ship_tag");
        return String.format("%s %s §7[§e%d§7, §e%d§7, §e%d§7]", status, ship, x, y, z);
    }
}
