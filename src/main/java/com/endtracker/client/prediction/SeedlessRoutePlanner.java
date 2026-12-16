package com.endtracker.client.prediction;

import com.endtracker.client.config.EndCityDataStore;
import net.minecraft.client.multiplayer.ClientLevel;

import java.util.List;
import java.util.Set;

/**
 * Deterministic, zero-lag seedless corridor planner for The End.
 *
 * <p>Records 128x128 block cells that have actually been loaded around the player
 * and picks unexplored corridor nodes (spaced 256 blocks apart) while prioritizing
 * smooth forward headings and avoiding previously swept areas.</p>
 */
public final class SeedlessRoutePlanner {

    public record RouteTarget(int blockX, int blockY, int blockZ, double dirX, double dirZ, double distance) {}

    public static final int CELL_SIZE = EndCityDataStore.CORRIDOR_CELL_SIZE;
    public static final int NODE_SPACING_CELLS = 2;
    public static final int NODE_SPACING_BLOCKS = CELL_SIZE * NODE_SPACING_CELLS;
    public static final double MAIN_ISLAND_EXCLUSION_RADIUS = 1050.0;
    public static final double ARRIVAL_RADIUS = 110.0;
    public static final int CRUISE_Y = 100;

    private static final double CELL_SCAN_RADIUS_SQ = 120.0 * 120.0;
    private static final double SKIP_RADIUS_SQ = 140.0 * 140.0;

    private SeedlessRoutePlanner() {}

    /**
     * Marks the player's current cell and nearby loaded corridor cells as explored.
     */
    public static void recordLoadedCells(ClientLevel level, double px, double pz) {
        if (level == null) return;

        int pCellX = EndCityDataStore.toCellCoord(px);
        int pCellZ = EndCityDataStore.toCellCoord(pz);
        EndCityDataStore.markCellExplored(pCellX, pCellZ);

        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                int cx = pCellX + dx;
                int cz = pCellZ + dz;
                int centerX = cx * CELL_SIZE + (CELL_SIZE / 2);
                int centerZ = cz * CELL_SIZE + (CELL_SIZE / 2);
                double ddx = centerX - px;
                double ddz = centerZ - pz;
                if ((ddx * ddx + ddz * ddz) > CELL_SCAN_RADIUS_SQ) {
                    continue;
                }
                if (level.getChunkSource().getChunk(centerX >> 4, centerZ >> 4, false) != null) {
                    EndCityDataStore.markCellExplored(cx, cz);
                }
            }
        }
    }

    /**
     * Returns true if the corridor node (kx, kz) maps to a cell already marked explored.
     */
    public static boolean isNodeExplored(int kx, int kz, Set<Long> exploredCells) {
        if (exploredCells == null || exploredCells.isEmpty()) return false;
        int cellX = kx * NODE_SPACING_CELLS;
        int cellZ = kz * NODE_SPACING_CELLS;
        return exploredCells.contains(EndCityDataStore.packCell(cellX, cellZ));
    }

    /**
     * Picks the best unexplored corridor waypoint from the player's position and heading.
     */
    public static RouteTarget pickNextCorridorTarget(
            double px,
            double pz,
            float playerYawDeg,
            double lastDirX,
            double lastDirZ,
            Set<Long> exploredCells,
            List<long[]> skippedNodes
    ) {
        double refX;
        double refZ;
        double lastLenSq = lastDirX * lastDirX + lastDirZ * lastDirZ;
        if (lastLenSq > 0.01) {
            double len = Math.sqrt(lastLenSq);
            refX = lastDirX / len;
            refZ = lastDirZ / len;
        } else {
            double yawRad = Math.toRadians(playerYawDeg);
            refX = -Math.sin(yawRad);
            refZ = Math.cos(yawRad);
        }

        // When inside the inner void/main-island zone, steer radially outward first
        double playerOriginDist = Math.hypot(px, pz);
        if (playerOriginDist < 1100.0) {
            if (playerOriginDist > 1.0) {
                refX = px / playerOriginDist;
                refZ = pz / playerOriginDist;
            } else {
                refX = 1.0;
                refZ = 0.0;
            }
        }

        int baseKx = Math.floorDiv((int) Math.floor(px), NODE_SPACING_BLOCKS);
        int baseKz = Math.floorDiv((int) Math.floor(pz), NODE_SPACING_BLOCKS);

        RouteTarget best = searchRing(px, pz, refX, refZ, baseKx, baseKz, 14, exploredCells, skippedNodes);
        if (best != null) {
            return best;
        }
        return searchRing(px, pz, refX, refZ, baseKx, baseKz, 28, exploredCells, skippedNodes);
    }

    private static RouteTarget searchRing(
            double px,
            double pz,
            double refX,
            double refZ,
            int baseKx,
            int baseKz,
            int maxRing,
            Set<Long> exploredCells,
            List<long[]> skippedNodes
    ) {
        RouteTarget best = null;
        double bestScore = Double.MAX_VALUE;
        double minDistSq = (ARRIVAL_RADIUS + 10.0) * (ARRIVAL_RADIUS + 10.0);
        double exclusionSq = MAIN_ISLAND_EXCLUSION_RADIUS * MAIN_ISLAND_EXCLUSION_RADIUS;

        for (int dx = -maxRing; dx <= maxRing; dx++) {
            for (int dz = -maxRing; dz <= maxRing; dz++) {
                int kx = baseKx + dx;
                int kz = baseKz + dz;
                int nx = kx * NODE_SPACING_BLOCKS + (CELL_SIZE / 2);
                int nz = kz * NODE_SPACING_BLOCKS + (CELL_SIZE / 2);

                if ((double) nx * nx + (double) nz * nz < exclusionSq) {
                    continue;
                }

                double vx = nx - px;
                double vz = nz - pz;
                double distSq = vx * vx + vz * vz;
                if (distSq < minDistSq) {
                    continue;
                }

                if (isNodeExplored(kx, kz, exploredCells)) {
                    continue;
                }

                if (isSkippedNode(nx, nz, skippedNodes)) {
                    continue;
                }

                double dist = Math.sqrt(distSq);
                double ux = vx / dist;
                double uz = vz / dist;
                double cosAngle = ux * refX + uz * refZ;

                int exploredNeighbors = 0;
                if (isNodeExplored(kx + 1, kz, exploredCells)) exploredNeighbors++;
                if (isNodeExplored(kx - 1, kz, exploredCells)) exploredNeighbors++;
                if (isNodeExplored(kx, kz + 1, exploredCells)) exploredNeighbors++;
                if (isNodeExplored(kx, kz - 1, exploredCells)) exploredNeighbors++;

                double frontierBonus = (exploredNeighbors > 0 && exploredNeighbors < 4) ? -140.0 : 0.0;
                double turnPenalty = (1.0 - cosAngle) * 320.0;
                double idealAheadBonus = (dist >= 220.0 && dist <= 560.0 && cosAngle > 0.7) ? -120.0 : 0.0;
                double score = dist + turnPenalty + frontierBonus + idealAheadBonus;

                if (score < bestScore) {
                    bestScore = score;
                    best = new RouteTarget(nx, CRUISE_Y, nz, ux, uz, dist);
                }
            }
        }
        return best;
    }

    private static boolean isSkippedNode(int nx, int nz, List<long[]> skippedNodes) {
        if (skippedNodes == null || skippedNodes.isEmpty()) return false;
        for (long[] pt : skippedNodes) {
            double dx = pt[0] - nx;
            double dz = pt[1] - nz;
            if ((dx * dx + dz * dz) <= SKIP_RADIUS_SQ) {
                return true;
            }
        }
        return false;
    }
}
