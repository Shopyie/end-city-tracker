package com.endtracker.client.prediction;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.TemplateStructurePiece;

/**
 * Accessor residing in com.endtracker.client.prediction using NeoForge Access Transformer
 * for TemplateStructurePiece.templateName and templatePosition without split packages.
 */
public final class EndCityPieceAccessor {

    private EndCityPieceAccessor() {}

    public static boolean isShipPiece(StructurePiece piece) {
        if (piece instanceof TemplateStructurePiece tsp) {
            return "ship".equals(tsp.templateName);
        }
        return false;
    }

    public static BlockPos getTemplatePosition(StructurePiece piece) {
        if (piece instanceof TemplateStructurePiece tsp) {
            return tsp.templatePosition;
        }
        return null;
    }
}
