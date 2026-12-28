package vn.blockblast.assist;

/**
 * Pure-Java Physics & Closed-Loop Self-Calibration Model for Block Blast! / Block Blast Lite.
 *
 * Block Blast applies a vertical drag gain (~1.25x, i.e., finger Y-scale ~0.80) plus a fixed
 * finger-lift offset (~1.60 cells) above the thumb so players can reach Row 0 comfortably:
 *
 *   fingerUpPx = max(0, (startY - targetY) - liftCells * cellH) * yScale
 *   dstY       = startY - fingerUpPx
 *
 * Closed-loop landing verification:
 *   After any non-clearing drop, we match (boardAfter & ~boardBefore) against the placed piece
 *   to find the EXACT (actualRow, actualCol) where the piece landed. If actualRow != intendedRow,
 *   we apply a damped gradient step to (liftCells, yScale) so subsequent drops hit 100% on-target.
 */
final class DragModel {
    static final float DEFAULT_LIFT_CELLS = 1.60f;
    static final float DEFAULT_Y_SCALE = 0.80f;

    static final float MIN_LIFT = 0.60f;
    static final float MAX_LIFT = 3.00f;
    static final float MIN_Y_SCALE = 0.65f;
    static final float MAX_Y_SCALE = 1.05f;

    // Fallback pairs (liftCells, yScale) if a drag snaps back
    static final float[][] SNAPBACK_CANDIDATES = {
            {1.60f, 0.80f},
            {1.80f, 0.80f},
            {1.40f, 0.80f},
            {1.60f, 0.85f},
            {1.60f, 0.75f},
            {2.00f, 0.85f},
            {2.40f, 1.00f}
    };

    static final class Plan {
        final int startX, startY;
        final int dstX, dstY;
        final int moveMs;
        final int holdMs;

        Plan(int startX, int startY, int dstX, int dstY, int moveMs, int holdMs) {
            this.startX = startX;
            this.startY = startY;
            this.dstX = dstX;
            this.dstY = dstY;
            this.moveMs = moveMs;
            this.holdMs = holdMs;
        }
    }

    static final class Calibration {
        final float liftCells;
        final float yScale;
        final boolean adjusted;
        final int actualRow;
        final int actualCol;
        final int errRow;
        final int errCol;

        Calibration(float liftCells, float yScale, boolean adjusted,
                    int actualRow, int actualCol, int errRow, int errCol) {
            this.liftCells = liftCells;
            this.yScale = yScale;
            this.adjusted = adjusted;
            this.actualRow = actualRow;
            this.actualCol = actualCol;
            this.errRow = errRow;
            this.errCol = errCol;
        }
    }

    static float clampLift(float v) {
        return Math.max(MIN_LIFT, Math.min(MAX_LIFT, Math.round(v * 100f) / 100f));
    }

    static float clampYScale(float v) {
        return Math.max(MIN_Y_SCALE, Math.min(MAX_Y_SCALE, Math.round(v * 1000f) / 1000f));
    }

    /** Compute exact finger drag coordinates and distance-proportional smooth timing. */
    static Plan compute(BoardReader.State state, BoardReader.Piece piece,
                        int targetRow, int targetCol,
                        float liftCells, float yScale,
                        int baseDragMs, int holdMs,
                        int screenW, int screenH) {
        int startX = piece.cx;
        int startY = piece.cy;
        int targetX = state.targetCenterX(piece, targetCol);
        int targetY = state.targetCenterY(piece, targetRow);

        float rawUp = Math.max(0f, (startY - targetY) - liftCells * state.cellH);
        int dstX = Math.max(24, Math.min(screenW - 24, targetX));
        int dstY = Math.round(startY - rawUp * yScale);
        dstY = Math.max(80, Math.min(screenH - 40, dstY));

        double distCells = Math.hypot(dstX - startX, dstY - startY) / Math.max(1.0, state.cellH);
        int moveMs = Math.max(220, Math.round((float) (baseDragMs * Math.max(0.60, distCells / 6.0))));
        return new Plan(startX, startY, dstX, dstY, moveMs, holdMs);
    }

    /**
     * Find exact (row, col) where {@code piece} landed between {@code beforeMask} and {@code afterMask}.
     * Returns null if a line clear occurred or the diff does not uniquely match the piece shape.
     */
    static int[] detectLandedPosition(long beforeMask, long afterMask, BoardReader.Piece piece) {
        if (piece == null) return null;
        long removed = beforeMask & ~afterMask;
        if (removed != 0L) return null; // line clear occurred
        long added = afterMask & ~beforeMask;
        if (Long.bitCount(added) != piece.cellCount) return null;

        int maxR = 8 - piece.rows;
        int maxC = 8 - piece.cols;
        for (int r = 0; r <= maxR; r++) {
            for (int c = 0; c <= maxC; c++) {
                if (piece.placementMask(r, c) == added) {
                    return new int[]{r, c};
                }
            }
        }
        return null;
    }

    /**
     * Closed-loop update of (liftCells, yScale) from observed piece landing error.
     * errRow < 0 means piece landed TOO HIGH -> finger moved too far up -> increase lift / decrease yScale.
     * errRow > 0 means piece landed TOO LOW  -> finger didn't move far enough up -> decrease lift / increase yScale.
     */
    static Calibration refineFromLanding(long beforeMask, long afterMask,
                                         BoardReader.Piece piece,
                                         int intendedRow, int intendedCol,
                                         float curLift, float curYScale) {
        int[] landed = detectLandedPosition(beforeMask, afterMask, piece);
        if (landed == null) {
            return new Calibration(curLift, curYScale, false, -1, -1, 0, 0);
        }
        int ar = landed[0];
        int ac = landed[1];
        int errRow = ar - intendedRow;
        int errCol = ac - intendedCol;
        if (errRow == 0) {
            return new Calibration(curLift, curYScale, false, ar, ac, 0, errCol);
        }

        float sign = errRow > 0 ? 1f : -1f;
        int absErr = Math.abs(errRow);
        float nextLift = curLift;
        float nextScale = curYScale;

        if (intendedRow <= 2) {
            // Long upward drag: yScale dominates
            nextScale = clampYScale(curYScale + sign * Math.min(0.045f, absErr * 0.025f));
            nextLift = clampLift(curLift - sign * 0.05f);
        } else if (intendedRow >= 5) {
            // Short upward drag: liftCells dominates
            nextLift = clampLift(curLift - sign * Math.min(0.32f, absErr * 0.18f));
        } else {
            // Mid-board: split correction smoothly
            nextLift = clampLift(curLift - sign * Math.min(0.20f, absErr * 0.12f));
            nextScale = clampYScale(curYScale + sign * Math.min(0.025f, absErr * 0.015f));
        }
        return new Calibration(nextLift, nextScale, true, ar, ac, errRow, errCol);
    }
}
