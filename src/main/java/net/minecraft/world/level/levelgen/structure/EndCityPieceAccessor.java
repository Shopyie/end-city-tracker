package net.minecraft.world.level.levelgen.structure;

import net.minecraft.core.BlockPos;

/**
 * Accessor residing in package net.minecraft.world.level.levelgen.structure
 * to access protected fields of TemplateStructurePiece without reflection.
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

