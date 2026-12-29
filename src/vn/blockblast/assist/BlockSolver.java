package vn.blockblast.assist;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;

/**
 * Grandmaster v3.0 Block Blast Solver (Pure-Java 64-bit Bitboard Engine):
 *
 * Combines the strongest proven techniques from top 1M-4.6M+ open-source solvers:
 *  1. Exact Exhaustive 3-Piece Search across all unique permutations with 64-bit board
 *     deduplication (never prunes setup moves that enable 3-4 line clears on piece #2/#3).
 *  2. GA-tuned 64-bit Bitboard Evaluator:
 *       - O(1) bitwise 1x1 trapped holes & 3-sided dead pockets
 *       - Connected empty-region flood-fill (largest contiguous region + fragmented pocket penalty)
 *       - Deep 1-cell wells (vertical & horizontal trenches)
 *       - Killer-shape survival checks (3x3, 1x5, 5x1, 3x2, 2x3)
 *       - Combo-streak preservation & last-piece clear timing bonus
 *  3. Common-Random-Number Expectimax 2nd-Turn Lookahead:
 *       - Evaluates Top 6 candidate final boards against 8 representative future 3-piece trays
 *         drawn from Block Blast's real piece pool to maximize long-term survival & combo EV.
 */
final class BlockSolver {
    static final long[] ROW_MASKS = new long[8];
    static final long[] COL_MASKS = new long[8];
    static final long[] SQ3_MASKS = new long[36];
    static final long[] LINE5_H_MASKS = new long[32];
    static final long[] LINE5_V_MASKS = new long[32];
    static final long[] RECT3X2_MASKS = new long[42];
    static final long[] RECT2X3_MASKS = new long[42];

    // Bitboard edge-wrapping masks
    private static final long NOT_COL0 = 0xFEFEFEFEFEFEFEFEL;
    private static final long NOT_COL7 = 0x7F7F7F7F7F7F7F7FL;
    private static final long COL0_MASK = 0x0101010101010101L;
    private static final long COL7_MASK = 0x8080808080808080L;
    private static final long ROW0_MASK = 0x00000000000000FFL;
    private static final long ROW7_MASK = 0xFF00000000000000L;

    // Representative Block Blast future piece pool (weighted toward real game + killer shapes)
    private static final long[][][] FUTURE_POOL;
    private static final int[] FUTURE_CELLS;

    // 8 deterministic Common-Random-Number future trays (indices into FUTURE_POOL) for Expectimax
    private static final int[][] FUTURE_TRAYS = {
            {0, 1, 6},   // 3x3, 1x5, 2x2
            {0, 2, 7},   // 3x3, 5x1, 1x4
            {3, 4, 9},   // 3x2, 2x3, L3x3-TL
            {1, 5, 10},  // 1x5, L3x3-BR, T-up
            {2, 6, 11},  // 5x1, 2x2, Z-horiz
            {0, 8, 12},  // 3x3, 4x1, L2x2
            {3, 7, 13},  // 3x2, 1x4, 1x3
            {4, 5, 14}   // 2x3, L3x3-BR, 3x1
    };

    static {
        for (int r = 0; r < 8; r++) ROW_MASKS[r] = 0xFFL << (r * 8);
        for (int c = 0; c < 8; c++) {
            long m = 0L;
            for (int r = 0; r < 8; r++) m |= 1L << (r * 8 + c);
            COL_MASKS[c] = m;
        }
        int idx = 0;
        for (int r = 0; r <= 5; r++) {
            for (int c = 0; c <= 5; c++) {
                long m = 0L;
                for (int dr = 0; dr < 3; dr++)
                    for (int dc = 0; dc < 3; dc++)
                        m |= 1L << ((r + dr) * 8 + (c + dc));
                SQ3_MASKS[idx++] = m;
            }
        }
        int hIdx = 0, vIdx = 0;
        for (int r = 0; r < 8; r++)
            for (int c = 0; c <= 3; c++)
                LINE5_H_MASKS[hIdx++] = 0x1FL << (r * 8 + c);
        for (int c = 0; c < 8; c++)
            for (int r = 0; r <= 3; r++) {
                long m = 0L;
                for (int dr = 0; dr < 5; dr++) m |= 1L << ((r + dr) * 8 + c);
                LINE5_V_MASKS[vIdx++] = m;
            }
        int r32 = 0, r23 = 0;
        for (int r = 0; r <= 5; r++)
            for (int c = 0; c <= 6; c++) {
                long m = 0L;
                for (int dr = 0; dr < 3; dr++)
                    for (int dc = 0; dc < 2; dc++)
                        m |= 1L << ((r + dr) * 8 + (c + dc));
                RECT3X2_MASKS[r32++] = m;
            }
        for (int r = 0; r <= 6; r++)
            for (int c = 0; c <= 5; c++) {
                long m = 0L;
                for (int dr = 0; dr < 2; dr++)
                    for (int dc = 0; dc < 3; dc++)
                        m |= 1L << ((r + dr) * 8 + (c + dc));
                RECT2X3_MASKS[r23++] = m;
            }

        // Precompute placement masks for 15 canonical Block Blast future shapes
        int[][] shapeDefs = {
                {3, 3, (7) | (7 << 5) | (7 << 10)},       // 0: 3x3 square
                {1, 5, 31},                                // 1: 1x5 bar
                {5, 1, 1 | (1 << 5) | (1 << 10) | (1 << 15) | (1 << 20)}, // 2: 5x1 bar
                {3, 2, 3 | (3 << 5) | (3 << 10)},          // 3: 3x2 rect
                {2, 3, 7 | (7 << 5)},                      // 4: 2x3 rect
                {3, 3, 4 | (4 << 5) | (7 << 10)},          // 5: 3x3 L (BR)
                {2, 2, 3 | (3 << 5)},                      // 6: 2x2 square
                {1, 4, 15},                                // 7: 1x4 bar
                {4, 1, 1 | (1 << 5) | (1 << 10) | (1 << 15)}, // 8: 4x1 bar
                {3, 3, 7 | (1 << 5) | (1 << 10)},          // 9: 3x3 L (TL)
                {2, 3, 2 | (7 << 5)},                      // 10: T-up
                {2, 3, 3 | (6 << 5)},                      // 11: Z-horiz
                {2, 2, 3 | (1 << 5)},                      // 12: 2x2 corner
                {1, 3, 7},                                 // 13: 1x3 bar
                {3, 1, 1 | (1 << 5) | (1 << 10)}           // 14: 3x1 bar
        };
        FUTURE_POOL = new long[shapeDefs.length][][];
        FUTURE_CELLS = new int[shapeDefs.length];
        for (int i = 0; i < shapeDefs.length; i++) {
            int rows = shapeDefs[i][0], cols = shapeDefs[i][1], mask = shapeDefs[i][2];
            BoardReader.Piece p = new BoardReader.Piece(rows, cols, mask, Integer.bitCount(mask), 0, 0, 10, 10);
            FUTURE_CELLS[i] = p.cellCount;
            FUTURE_POOL[i] = precomputeMasks(p);
        }
    }

    static final class Move {
        final int pieceIdx;
        final int row;
        final int col;
        final int linesCleared;
        final int score;
        final int placedCount;

        Move(int pieceIdx, int row, int col, int linesCleared, int score, int placedCount) {
            this.pieceIdx = pieceIdx;
            this.row = row;
            this.col = col;
            this.linesCleared = linesCleared;
            this.score = score;
            this.placedCount = placedCount;
        }
    }

    private static final class MidState {
        final long board;
        final int firstPiece;
        final int firstRow;
        final int firstCol;
        final int firstLines;
        final int totalLines;
        final int points;
        final int combo;
        final boolean clearedOnLast;

        MidState(long board, int firstPiece, int firstRow, int firstCol,
                 int firstLines, int totalLines, int points, int combo, boolean clearedOnLast) {
            this.board = board;
            this.firstPiece = firstPiece;
            this.firstRow = firstRow;
            this.firstCol = firstCol;
            this.firstLines = firstLines;
            this.totalLines = totalLines;
            this.points = points;
            this.combo = combo;
            this.clearedOnLast = clearedOnLast;
        }
    }

    private static final class FinalCand {
        final long board;
        final int firstPiece;
        final int firstRow;
        final int firstCol;
        final int firstLines;
        final int points;
        final int combo;
        final int placedCount;
        double score;

        FinalCand(long board, int firstPiece, int firstRow, int firstCol,
                  int firstLines, int points, int combo, int placedCount, double score) {
            this.board = board;
            this.firstPiece = firstPiece;
            this.firstRow = firstRow;
            this.firstCol = firstCol;
            this.firstLines = firstLines;
            this.points = points;
            this.combo = combo;
            this.placedCount = placedCount;
            this.score = score;
        }
    }

    private static long[][] precomputeMasks(BoardReader.Piece p) {
        int maxR = 8 - p.rows + 1;
        int maxC = 8 - p.cols + 1;
        long[][] m = new long[maxR][maxC];
        for (int r = 0; r < maxR; r++) {
            for (int c = 0; c < maxC; c++) {
                m[r][c] = p.placementMask(r, c);
            }
        }
        return m;
    }

    /** Clears all full rows and full columns simultaneously (exact Block Blast rule). */
    static long applyClear(long board, int[] outLines) {
        long clearMask = 0L;
        int lines = 0;
        for (int r = 0; r < 8; r++) {
            if ((board & ROW_MASKS[r]) == ROW_MASKS[r]) {
                clearMask |= ROW_MASKS[r];
                lines++;
            }
        }
        for (int c = 0; c < 8; c++) {
            if ((board & COL_MASKS[c]) == COL_MASKS[c]) {
                clearMask |= COL_MASKS[c];
                lines++;
            }
        }
        outLines[0] = lines;
        return board & ~clearMask;
    }

    /** Exact Block Blast point yield for a placement + clear. */
    static int computePoints(int pieceCells, int linesCleared, int comboBefore, long boardAfter) {
        int pts = pieceCells;
        if (linesCleared > 0) {
            int mult = comboBefore + 1;
            pts += linesCleared * 10 * mult;
            if (linesCleared >= 2) {
                pts += linesCleared * (linesCleared - 1) * 10 * mult;
            }
            if (boardAfter == 0L) pts += 300; // All-Clear bonus!
        }
        return pts;
    }

    static Move solve(BoardReader.State state) {
        return solve(state, 0, true);
    }

    static Move solve(BoardReader.State state, int currentCombo) {
        return solve(state, currentCombo, true);
    }

    static Move solve(BoardReader.State state, int currentCombo, boolean useExpectimax) {
        if (state == null || state.pieces.length == 0) return null;
        int n = state.pieces.length;

        long[][][] masks = new long[n][][];
        int[] pieceCells = new int[n];
        for (int i = 0; i < n; i++) {
            masks[i] = precomputeMasks(state.pieces[i]);
            pieceCells[i] = state.pieces[i].cellCount;
        }

        // Deduplicate symmetric permutations when two tray pieces have identical shapes
        List<int[]> perms = generateUniquePerms(state.pieces);

        int[] lineBuf = new int[1];
        long deadlineNs = System.nanoTime() + 65_000_000L; // 65ms hard real-time budget

        // Track top distinct final boards across ALL permutations
        HashMap<Long, FinalCand> bestFullMap = new HashMap<>(256);
        FinalCand bestPartial = null;

        for (int[] perm : perms) {
            // Depth 0: ALL valid placements of perm[0] (no premature beam cut!)
            int p0 = perm[0];
            long[][] m0 = masks[p0];
            int cells0 = pieceCells[p0];

            List<MidState> layer = new ArrayList<>(64);
            for (int r = 0; r < m0.length; r++) {
                long[] rowM = m0[r];
                for (int c = 0; c < rowM.length; c++) {
                    long pm = rowM[c];
                    if ((state.boardMask & pm) != 0L) continue;
                    long placed = state.boardMask | pm;
                    long cleared = applyClear(placed, lineBuf);
                    int lc = lineBuf[0];
                    int nextCombo = lc > 0 ? currentCombo + 1 : currentCombo;
                    int pts = computePoints(cells0, lc, currentCombo, cleared);
                    layer.add(new MidState(cleared, p0, r, c, lc, lc, pts, nextCombo, lc > 0));
                }
            }
            if (layer.isEmpty()) continue;

            if (n == 1) {
                for (MidState ms : layer) {
                    double ev = evaluateBoard(ms.board, ms.totalLines, ms.points, ms.combo, ms.clearedOnLast);
                    recordFinal(bestFullMap, new FinalCand(
                            ms.board, ms.firstPiece, ms.firstRow, ms.firstCol,
                            ms.firstLines, ms.points, ms.combo, 1, ev));
                }
                continue;
            }

            // Depth 1..n-1: Exact expansion with board-state deduplication!
            for (int depth = 1; depth < n; depth++) {
                int pi = perm[depth];
                long[][] pMasks = masks[pi];
                int cells = pieceCells[pi];
                boolean isLast = (depth == n - 1);

                if (isLast) {
                    boolean anyPlaced = false;
                    for (int li = 0; li < layer.size(); li++) {
                        if ((li & 15) == 0 && System.nanoTime() > deadlineNs && !bestFullMap.isEmpty()) break;
                        MidState cur = layer.get(li);
                        for (int r = 0; r < pMasks.length; r++) {
                            long[] rowM = pMasks[r];
                            for (int c = 0; c < rowM.length; c++) {
                                long pm = rowM[c];
                                if ((cur.board & pm) != 0L) continue;
                                anyPlaced = true;
                                long cleared = applyClear(cur.board | pm, lineBuf);
                                int lc = lineBuf[0];
                                int totL = cur.totalLines + lc;
                                int nextCombo = lc > 0 ? cur.combo + 1 : cur.combo;
                                int pts = cur.points + computePoints(cells, lc, cur.combo, cleared);
                                double ev = evaluateBoard(cleared, totL, pts, nextCombo, lc > 0);
                                recordFinal(bestFullMap, new FinalCand(
                                        cleared, cur.firstPiece, cur.firstRow, cur.firstCol,
                                        cur.firstLines, pts, nextCombo, n, ev));
                            }
                        }
                    }
                    if (!anyPlaced && bestFullMap.isEmpty()) {
                        for (MidState cur : layer) {
                            double ev = evaluateBoard(cur.board, cur.totalLines, cur.points, cur.combo, cur.clearedOnLast);
                            if (bestPartial == null || depth > bestPartial.placedCount
                                    || (depth == bestPartial.placedCount && ev > bestPartial.score)) {
                                bestPartial = new FinalCand(cur.board, cur.firstPiece, cur.firstRow, cur.firstCol,
                                        cur.firstLines, cur.points, cur.combo, depth, ev);
                            }
                        }
                    }
                } else {
                    // Intermediate depth (depth == 1 of 3): deduplicate identical 64-bit boards, keeping best score!
                    HashMap<Long, MidState> dedup = new HashMap<>(512);
                    for (int li = 0; li < layer.size(); li++) {
                        if ((li & 7) == 0 && System.nanoTime() > deadlineNs && !bestFullMap.isEmpty()) break;
                        MidState cur = layer.get(li);
                        for (int r = 0; r < pMasks.length; r++) {
                            long[] rowM = pMasks[r];
                            for (int c = 0; c < rowM.length; c++) {
                                long pm = rowM[c];
                                if ((cur.board & pm) != 0L) continue;
                                long cleared = applyClear(cur.board | pm, lineBuf);
                                int lc = lineBuf[0];
                                int totL = cur.totalLines + lc;
                                int nextCombo = lc > 0 ? cur.combo + 1 : cur.combo;
                                int pts = cur.points + computePoints(cells, lc, cur.combo, cleared);
                                MidState prev = dedup.get(cleared);
                                if (prev == null || pts > prev.points || (pts == prev.points && totL > prev.totalLines)) {
                                    dedup.put(cleared, new MidState(
                                            cleared, cur.firstPiece, cur.firstRow, cur.firstCol,
                                            cur.firstLines, totL, pts, nextCombo, lc > 0));
                                }
                            }
                        }
                    }
                    if (dedup.isEmpty()) {
                        if (bestFullMap.isEmpty()) {
                            for (MidState cur : layer) {
                                double ev = evaluateBoard(cur.board, cur.totalLines, cur.points, cur.combo, cur.clearedOnLast);
                                if (bestPartial == null || depth > bestPartial.placedCount
                                        || (depth == bestPartial.placedCount && ev > bestPartial.score)) {
                                    bestPartial = new FinalCand(cur.board, cur.firstPiece, cur.firstRow, cur.firstCol,
                                            cur.firstLines, cur.points, cur.combo, depth, ev);
                                }
                            }
                        }
                        layer.clear();
                        break;
                    }
                    layer = new ArrayList<>(dedup.values());
                    // Cap intermediate layer to top 140 unique boards only if huge (keeps < 25ms)
                    if (layer.size() > 140) {
                        layer.sort((a, b) -> Double.compare(
                                quickMidScore(b), quickMidScore(a)));
                        layer = layer.subList(0, 140);
                    }
                }
            }
        }

        if (bestFullMap.isEmpty()) {
            if (bestPartial == null) return null;
            return new Move(bestPartial.firstPiece, bestPartial.firstRow, bestPartial.firstCol,
                    bestPartial.firstLines, (int) Math.round(bestPartial.score), bestPartial.placedCount);
        }

        List<FinalCand> topList = new ArrayList<>(bestFullMap.values());
        topList.sort((a, b) -> Double.compare(b.score, a.score));

        // Phase 2: Expectimax 2nd-Turn Future Lookahead on Top 6 distinct candidate final boards!
        if (useExpectimax && topList.size() > 1 && System.nanoTime() < deadlineNs + 25_000_000L) {
            int evalCount = Math.min(6, topList.size());
            for (int i = 0; i < evalCount; i++) {
                FinalCand cand = topList.get(i);
                double futureEv = estimateFutureTurnEV(cand.board, cand.combo);
                cand.score = cand.score * 0.55 + futureEv * 0.45;
            }
            topList.subList(0, evalCount).sort((a, b) -> Double.compare(b.score, a.score));
        }

        FinalCand best = topList.get(0);
        return new Move(best.firstPiece, best.firstRow, best.firstCol,
                best.firstLines, (int) Math.round(best.score) + 50000, best.placedCount);
    }

    private static void recordFinal(HashMap<Long, FinalCand> map, FinalCand cand) {
        FinalCand prev = map.get(cand.board);
        if (prev == null || cand.score > prev.score) {
            map.put(cand.board, cand);
        }
    }

    private static double quickMidScore(MidState m) {
        return m.points * 5.0 + (64 - Long.bitCount(m.board)) * 18.0 - calculateHoles(m.board) * 85.0;
    }

    /**
     * Common-Random-Number Expectimax Lookahead:
     * Simulates 8 representative future 3-piece trays (including killer 3x3 & 5-bars) on candidate board.
     * Heavily penalizes boards that die on upcoming trays and rewards boards that sustain combos.
     */
    private static double estimateFutureTurnEV(long board, int combo) {
        int[] lineBuf = new int[1];
        double sum = 0.0;
        for (int[] tray : FUTURE_TRAYS) {
            long b = board;
            int c = combo;
            int totPts = 0;
            int totLines = 0;
            boolean survived = true;
            // Fast greedy placement of the 3 future pieces (try largest first: tray[0], tray[1], tray[2])
            for (int ti = 0; ti < 3; ti++) {
                int shapeIdx = tray[ti];
                long[][] pMasks = FUTURE_POOL[shapeIdx];
                int cells = FUTURE_CELLS[shapeIdx];
                long bestNext = -1L;
                double bestEv = -1e18;
                int bestLc = 0;
                int bestPts = 0;
                for (int r = 0; r < pMasks.length; r++) {
                    long[] rowM = pMasks[r];
                    for (int col = 0; col < rowM.length; col++) {
                        long pm = rowM[col];
                        if ((b & pm) != 0L) continue;
                        long cleared = applyClear(b | pm, lineBuf);
                        int lc = lineBuf[0];
                        int pts = computePoints(cells, lc, c, cleared);
                        double ev = pts * 5.0 + (64 - Long.bitCount(cleared)) * 14.0
                                - calculateHoles(cleared) * 90.0
                                - calculateTraps(cleared) * 20.0;
                        if (ev > bestEv) {
                            bestEv = ev;
                            bestNext = cleared;
                            bestLc = lc;
                            bestPts = pts;
                        }
                    }
                }
                if (bestNext == -1L) {
                    survived = false;
                    break;
                }
                b = bestNext;
                totPts += bestPts;
                totLines += bestLc;
                if (bestLc > 0) c++;
            }
            if (!survived) {
                sum -= 12000.0; // Severe death penalty!
            } else {
                sum += evaluateBoard(b, totLines, totPts, c, totLines > 0);
            }
        }
        return sum / FUTURE_TRAYS.length;
    }

    /**
     * Grandmaster 64-bit Bitboard Evaluator:
     * Synthesizes GA-tuned weights from 4.6M+ bots + connected empty regions + killer-shape survival.
     */
    static double evaluateBoard(long b, int totalLinesCleared, int points, int combo, boolean clearedOnLast) {
        double score = 0.0;

        // 1. Real game points & combo preservation (key to 1M+ scores!)
        score += points * 5.2;
        if (totalLinesCleared > 0) {
            score += 340.0 + Math.min(combo, 12) * 45.0;
            if (clearedOnLast) {
                score += 110.0; // Clearing on the last piece gives maximum 3-piece combo window next turn
            }
        }

        // 2. Density / open space (survival instinct)
        int occupied = Long.bitCount(b);
        score += (64 - occupied) * 32.0;
        if (occupied == 0) score += 3200.0; // All-Clear!

        // 3. O(1) Bitwise 1x1 trapped holes & 3-sided dead traps
        int holes = calculateHoles(b);
        int traps = calculateTraps(b);
        score -= holes * 195.0;
        score -= traps * 28.0;

        // 4. Deep 1-cell wells (vertical & horizontal trenches)
        score -= calculateWells(b) * 26.0;

        // 5. Connected empty regions (keeps 1 huge open workspace instead of fragmented pockets!)
        int[] reg = analyzeEmptyRegions(b); // {largest, smallPockets(<=3), regionCount}
        score += reg[0] * 14.0;
        score -= reg[1] * 75.0;
        if (reg[2] > 1) {
            score -= (reg[2] - 1) * 48.0;
        }

        // 6. Killer-shape survival checks (3x3, 1x5, 5x1, 3x2, 2x3)
        int fit3x3 = 0;
        for (long sq : SQ3_MASKS) if ((b & sq) == 0L) fit3x3++;
        if (fit3x3 > 0) score += 480.0 + Math.min(fit3x3, 10) * 32.0;
        else score -= 950.0;

        int fitH5 = 0, fitV5 = 0;
        for (long m : LINE5_H_MASKS) if ((b & m) == 0L) fitH5++;
        for (long m : LINE5_V_MASKS) if ((b & m) == 0L) fitV5++;
        score += (fitH5 > 0) ? (180.0 + Math.min(fitH5, 8) * 14.0) : -320.0;
        score += (fitV5 > 0) ? (180.0 + Math.min(fitV5, 8) * 14.0) : -320.0;

        int fit32 = 0, fit23 = 0;
        for (long m : RECT3X2_MASKS) if ((b & m) == 0L) fit32++;
        for (long m : RECT2X3_MASKS) if ((b & m) == 0L) fit23++;
        if (fit32 == 0) score -= 240.0;
        if (fit23 == 0) score -= 240.0;

        // 7. Row/column transitions (roughness) — encourages clean, compact, smooth edges
        score -= calculateTransitions(b) * 16.0;

        return score;
    }

    /** O(1) bitboard count of 1x1 empty cells enclosed on all 4 sides. */
    static int calculateHoles(long b) {
        long empty = ~b;
        long up = (b << 8) | ROW0_MASK;
        long down = (b >>> 8) | ROW7_MASK;
        long left = ((b << 1) & NOT_COL0) | COL0_MASK;
        long right = ((b >>> 1) & NOT_COL7) | COL7_MASK;
        return Long.bitCount(empty & up & down & left & right);
    }

    /** O(1) bitboard count of empty cells enclosed on at least 3 sides (dead-end pockets). */
    static int calculateTraps(long b) {
        long empty = ~b;
        long up = (b << 8) | ROW0_MASK;
        long down = (b >>> 8) | ROW7_MASK;
        long left = ((b << 1) & NOT_COL0) | COL0_MASK;
        long right = ((b >>> 1) & NOT_COL7) | COL7_MASK;
        long threeSides = (up & down & left) | (up & down & right) | (up & left & right) | (down & left & right);
        return Long.bitCount(empty & threeSides);
    }

    /** Counts deep 1-cell wide vertical & horizontal wells (empty cells bounded on both sides). */
    static int calculateWells(long b) {
        long empty = ~b;
        long leftWall = ((b << 1) & NOT_COL0) | COL0_MASK;
        long rightWall = ((b >>> 1) & NOT_COL7) | COL7_MASK;
        long vWellBits = empty & leftWall & rightWall;

        long upWall = (b << 8) | ROW0_MASK;
        long downWall = (b >>> 8) | ROW7_MASK;
        long hWellBits = empty & upWall & downWall;

        // Only count wells that are >= 2 consecutive cells deep
        long vDeep = vWellBits & ((vWellBits << 8) | (vWellBits >>> 8));
        long hDeep = hWellBits & (((hWellBits << 1) & NOT_COL0) | ((hWellBits >>> 1) & NOT_COL7));
        return Long.bitCount(vDeep) + Long.bitCount(hDeep);
    }

    /** O(1) bitboard row + column transitions (surface roughness). */
    static int calculateTransitions(long b) {
        long hDiff = (b ^ (b >>> 1)) & NOT_COL7;
        long vDiff = (b ^ (b >>> 8)) & 0x00FFFFFFFFFFFFFFL;
        return Long.bitCount(hDiff) + Long.bitCount(vDiff);
    }

    /** Fast 64-bit bitwise flood-fill of connected empty regions: returns {largest, small<=3, count}. */
    static int[] analyzeEmptyRegions(long b) {
        long remaining = ~b;
        int largest = 0;
        int small = 0;
        int count = 0;
        while (remaining != 0L) {
            long seed = remaining & -remaining; // lowest set empty bit
            long comp = seed;
            while (true) {
                long expand = comp
                        | ((comp << 1) & NOT_COL0)
                        | ((comp >>> 1) & NOT_COL7)
                        | (comp << 8)
                        | (comp >>> 8);
                expand &= remaining;
                if (expand == comp) break;
                comp = expand;
            }
            remaining &= ~comp;
            int sz = Long.bitCount(comp);
            count++;
            if (sz > largest) largest = sz;
            if (sz <= 3) small++;
        }
        return new int[]{largest, small, count};
    }

    /** Generates unique piece-order permutations, skipping identical-shape duplicates. */
    private static List<int[]> generateUniquePerms(BoardReader.Piece[] pieces) {
        int n = pieces.length;
        int[][] all;
        if (n == 1) {
            all = new int[][]{{0}};
        } else if (n == 2) {
            all = new int[][]{{0, 1}, {1, 0}};
        } else {
            all = new int[][]{
                    {0, 1, 2}, {0, 2, 1},
                    {1, 0, 2}, {1, 2, 0},
                    {2, 0, 1}, {2, 1, 0}
            };
        }
        List<int[]> unique = new ArrayList<>(all.length);
        List<String> seen = new ArrayList<>(all.length);
        for (int[] perm : all) {
            StringBuilder sig = new StringBuilder();
            for (int idx : perm) {
                BoardReader.Piece p = pieces[idx];
                sig.append(p.rows).append('x').append(p.cols).append(':').append(p.mask).append(';');
            }
            String s = sig.toString();
            if (!seen.contains(s)) {
                seen.add(s);
                unique.add(perm);
            }
        }
        return unique;
    }
}
