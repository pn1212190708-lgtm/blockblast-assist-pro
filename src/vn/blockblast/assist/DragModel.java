package vn.blockblast.assist;

/**
 * Pure-Java 2D Drag Physics & Closed-Loop Self-Calibration Model for Block Blast Lite & Block Blast!.
 *
 * Empirically calibrated from 64s of live 720x1600 Block Blast Lite gameplay with touch-dot tracking:
 *   - Both horizontal (X) and vertical (Y) drags have ~1.43x-1.52x game gain:
 *       dstX = startX + (targetX - startX) * xScale          (default xScale = 0.70)
 *       dstY = startY - max(0, (startY - targetY) - liftCells * cellH) * yScale
 *                                                            (default liftCells = 1.70, yScale = 0.66)
 *   - Achieves <= 0.15 cells max error across the entire 8x8 board (rows 0..7, cols 0..7).
 *
 * Closed-loop landing verification:
 *   After any non-clearing drop, we match (boardAfter & ~boardBefore) against the placed piece
 *   to find the EXACT (actualRow, actualCol) where the piece landed, and apply a damped gradient
 *   update to (liftCells, xScale, yScale) whenever actual != intended.
 */
final class DragModel {
    static final float DEFAULT_LIFT_CELLS = 1.70f;
    static final float DEFAULT_X_SCALE = 0.70f;
    static final float DEFAULT_Y_SCALE = 0.66f;

    static final float MIN_LIFT = 0.60f;
    static final float MAX_LIFT = 3.20f;
    static final float MIN_SCALE = 0.55f;
    static final float MAX_SCALE = 1.05f;

    // Fallback tuples {liftCells, xScale, yScale} if a drag snaps back
    static final float[][] SNAPBACK_CANDIDATES = {
            {1.70f, 0.70f, 0.66f},
            {1.90f, 0.72f, 0.68f},
            {1.50f, 0.68f, 0.64f},
            {2.00f, 0.76f, 0.72f},
            {1.60f, 0.82f, 0.78f},
            {2.20f, 1.00f, 0.85f},
            {2.40f, 1.00f, 1.00f}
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
        final float xScale;
        final float yScale;
        final boolean adjusted;
        final int actualRow;
        final int actualCol;
        final int errRow;
        final int errCol;

        Calibration(float liftCells, float xScale, float yScale, boolean adjusted,
                    int actualRow, int actualCol, int errRow, int errCol) {
            this.liftCells = liftCells;
            this.xScale = xScale;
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

    static float clampScale(float v) {
        return Math.max(MIN_SCALE, Math.min(MAX_SCALE, Math.round(v * 1000f) / 1000f));
    }

    /** Compute exact 2D finger drag coordinates and distance-proportional smooth timing. */
    static Plan compute(BoardReader.State state, BoardReader.Piece piece,
                        int targetRow, int targetCol,
                        float liftCells, float xScale, float yScale,
                        int baseDragMs, int holdMs,
                        int screenW, int screenH) {
        int startX = piece.cx;
        int startY = piece.cy;
        int targetX = state.targetCenterX(piece, targetCol);
        int targetY = state.targetCenterY(piece, targetRow);

        float rawDx = targetX - startX;
        int dstX = Math.round(startX + rawDx * xScale);
        dstX = Math.max(24, Math.min(screenW - 24, dstX));

        float rawUp = Math.max(0f, (startY - targetY) - liftCells * state.cellH);
        int dstY = Math.round(startY - rawUp * yScale);
        dstY = Math.max(80, Math.min(screenH - 40, dstY));

        double distCells = Math.hypot(dstX - startX, dstY - startY) / Math.max(1.0, state.cellH);
        int moveMs = Math.max(240, Math.round((float) (baseDragMs * Math.max(0.65, distCells / 5.5))));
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
     * Closed-loop 2D update of (liftCells, xScale, yScale) from observed piece landing error.
     * - errRow < 0: landed TOO HIGH -> finger moved too far up -> increase lift / decrease yScale.
     * - errRow > 0: landed TOO LOW  -> finger didn't move far enough up -> decrease lift / increase yScale.
     * - errCol same sign as (targetX - startX): overshot horizontally -> decrease xScale.
     * - errCol opposite sign of (targetX - startX): undershot horizontally -> increase xScale.
     */
    static Calibration refineFromLanding(BoardReader.State stateBefore, long afterMask,
                                         BoardReader.Piece piece,
                                         int intendedRow, int intendedCol,
                                         float curLift, float curXScale, float curYScale) {
        if (stateBefore == null || piece == null) {
            return new Calibration(curLift, curXScale, curYScale, false, -1, -1, 0, 0);
        }
        int[] landed = detectLandedPosition(stateBefore.boardMask, afterMask, piece);
        if (landed == null) {
            return new Calibration(curLift, curXScale, curYScale, false, -1, -1, 0, 0);
        }
        int ar = landed[0];
        int ac = landed[1];
        int errRow = ar - intendedRow;
        int errCol = ac - intendedCol;
        if (errRow == 0 && errCol == 0) {
            return new Calibration(curLift, curXScale, curYScale, false, ar, ac, 0, 0);
        }

        float nextLift = curLift;
        float nextXScale = curXScale;
        float nextYScale = curYScale;
        boolean adjusted = false;

        if (errRow != 0) {
            float sign = errRow > 0 ? 1f : -1f;
            int absErr = Math.abs(errRow);
            if (intendedRow <= 2) {
                nextYScale = clampScale(curYScale + sign * Math.min(0.045f, absErr * 0.025f));
                nextLift = clampLift(curLift - sign * 0.05f);
            } else if (intendedRow >= 5) {
                nextLift = clampLift(curLift - sign * Math.min(0.32f, absErr * 0.18f));
            } else {
                nextLift = clampLift(curLift - sign * Math.min(0.20f, absErr * 0.12f));
                nextYScale = clampScale(curYScale + sign * Math.min(0.025f, absErr * 0.015f));
            }
            adjusted = true;
        }

        if (errCol != 0) {
            int targetX = stateBefore.targetCenterX(piece, intendedCol);
            float dx = targetX - piece.cx;
            if (Math.abs(dx) >= stateBefore.cellW * 1.2f) {
                // Overshot if errCol has same sign as dx; undershot if opposite sign
                boolean overshot = (dx > 0 && errCol > 0) || (dx < 0 && errCol < 0);
                float step = Math.min(0.045f, Math.abs(errCol) * 0.025f);
                nextXScale = clampScale(curXScale + (overshot ? -step : step));
                adjusted = true;
            }
        }

        return new Calibration(nextLift, nextXScale, nextYScale, adjusted, ar, ac, errRow, errCol);
    }
}
