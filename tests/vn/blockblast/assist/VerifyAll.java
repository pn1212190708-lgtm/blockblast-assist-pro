package vn.blockblast.assist;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;

public class VerifyAll {
    static BoardReader.Pixels load(String path) throws Exception {
        BufferedImage img = ImageIO.read(new File(path));
        int w = img.getWidth(), h = img.getHeight();
        int[] data = img.getRGB(0, 0, w, h, null, 0, w);
        return new BoardReader.Pixels(data, w, h);
    }

    static BoardReader.State verifyFixture(String label, String path,
                                           int expectedFilled, int expectedPieces,
                                           int[] expectedRows, int[] expectedCols,
                                           int expectedMinPlaced) throws Exception {
        BoardReader.Pixels px = load(path);
        long t0 = System.nanoTime();
        BoardReader.State st = BoardReader.read(px);
        long t1 = System.nanoTime();
        if (st == null) throw new AssertionError(label + ": BoardReader.read returned NULL!");
        BlockSolver.Move m = BlockSolver.solve(st);
        long t2 = System.nanoTime();
        long readMs = (t1 - t0) / 1_000_000L;
        long solveMs = (t2 - t1) / 1_000_000L;

        if (st.filledCount != expectedFilled) {
            throw new AssertionError(label + ": expected filled=" + expectedFilled + ", got " + st.filledCount);
        }
        if (st.pieces.length != expectedPieces) {
            throw new AssertionError(label + ": expected pieces=" + expectedPieces + ", got " + st.pieces.length);
        }
        for (int i = 0; i < expectedPieces; i++) {
            BoardReader.Piece p = st.pieces[i];
            if (p.rows != expectedRows[i] || p.cols != expectedCols[i]) {
                throw new AssertionError(label + ": piece #" + i + " expected "
                        + expectedRows[i] + "x" + expectedCols[i] + ", got " + p.rows + "x" + p.cols);
            }
        }
        if (m == null || m.placedCount < expectedMinPlaced) {
            throw new AssertionError(label + ": solver failed! move=" + m);
        }
        long pm = st.pieces[m.pieceIdx].placementMask(m.row, m.col);
        if ((st.boardMask & pm) != 0L) {
            throw new AssertionError(label + ": solver produced overlapping move!");
        }
        if (readMs + solveMs > 120L) {
            throw new AssertionError(label + ": latency budget exceeded: " + (readMs + solveMs) + "ms");
        }
        System.out.printf("[PASS] %-28s filled=%2d pieces=%d move=#%d->(%d,%d) clear=%d (%2dms+%2dms)%n",
                label, st.filledCount, st.pieces.length, m.pieceIdx + 1, m.row, m.col, m.linesCleared, readMs, solveMs);
        return st;
    }

    public static void main(String[] args) throws Exception {
        // 1. Real Golden Dataset Screenshots (com.block.juggle + com.blockblast.lite)
        BoardReader.State tut = verifyFixture(
                "Tutorial (Cross+Hand)", "tests/fixtures/tutorial_cross.png",
                24, 1, new int[]{2}, new int[]{2}, 1);
        BlockSolver.Move tm = BlockSolver.solve(tut);
        if (tm.row != 3 || tm.col != 3 || tm.linesCleared != 4) {
            throw new AssertionError("Tutorial must clear 4 lines at (3,3), got (" + tm.row + "," + tm.col + ")");
        }

        verifyFixture(
                "Lite Cross (2 pieces)", "tests/fixtures/lite_cross_2pieces.png",
                33, 2, new int[]{2, 3}, new int[]{2, 3}, 2);

        verifyFixture(
                "Lite Empty (2x 3x3)", "tests/fixtures/lite_empty_2pieces.png",
                0, 2, new int[]{3, 3}, new int[]{3, 3}, 2);

        BoardReader.State mid = verifyFixture(
                "Lite Midgame (3 pieces)", "tests/fixtures/lite_midgame_3pieces.png",
                18, 3, new int[]{3, 2, 3}, new int[]{3, 2, 3}, 3);

        verifyFixture(
                "Lite Pink Theme (1x4)", "tests/fixtures/lite_pink_theme.png",
                8, 1, new int[]{1}, new int[]{4}, 1);

        verifyFixture(
                "Lite Green/Beige (2 pcs)", "tests/fixtures/lite_green_beige_theme.png",
                34, 2, new int[]{2, 3}, new int[]{2, 3}, 2);

        verifyFixture(
                "Lite Light Mint (3 pcs)", "tests/fixtures/lite_light_mint_theme.png",
                0, 3, new int[]{3, 3, 3}, new int[]{2, 3, 3}, 3);

        // 2. DragModel 2D physics & closed-loop X/Y landing-error self-calibration test
        BoardReader.Piece p3x3 = mid.pieces[0];
        DragModel.Plan planTop = DragModel.compute(mid, p3x3, 0, 5,
                DragModel.DEFAULT_LIFT_CELLS, DragModel.DEFAULT_X_SCALE, DragModel.DEFAULT_Y_SCALE,
                620, 95, 720, 1600);
        DragModel.Plan planBot = DragModel.compute(mid, p3x3, 5, 0,
                DragModel.DEFAULT_LIFT_CELLS, DragModel.DEFAULT_X_SCALE, DragModel.DEFAULT_Y_SCALE,
                620, 95, 720, 1600);
        if (planTop.dstY >= planBot.dstY || planTop.moveMs <= planBot.moveMs) {
            throw new AssertionError("DragModel projection/timing monotonic invariant failed!");
        }
        // Horizontal gain must scale dstX inward (less than raw targetCenterX when dragging right from slot 0)
        if (planTop.dstX >= mid.targetCenterX(p3x3, 5)) {
            throw new AssertionError("DragModel 2D xScale did not scale horizontal travel!");
        }
        // Simulate landing 1 row TOO HIGH on row 1 and 1 col TOO FAR RIGHT on col 4 (overshot X & Y):
        BoardReader.State emptyState = new BoardReader.State(
                mid.boardLeft, mid.boardTop, mid.boardRight, mid.boardBottom, 0L, 0, mid.pieces);
        long afterOvershoot = p3x3.placementMask(0, 5);
        DragModel.Calibration calOver = DragModel.refineFromLanding(
                emptyState, afterOvershoot, p3x3, 1, 4, 1.70f, 0.78f, 0.78f);
        if (!calOver.adjusted || calOver.actualRow != 0 || calOver.actualCol != 5
                || calOver.yScale >= 0.78f || calOver.xScale >= 0.78f) {
            throw new AssertionError("Closed-loop 2D calibration failed to reduce xScale & yScale on overshoot!");
        }
        // Simulate landing 1 row TOO LOW on row 5 (landed at row 6 -> errRow = +1): liftCells must decrease
        BoardReader.Piece p2x2 = new BoardReader.Piece(2, 2, 3 | (3 << 5), 4, 300, 1180, 370, 1250);
        long afterLow = p2x2.placementMask(6, 2);
        DragModel.Calibration calLow = DragModel.refineFromLanding(
                emptyState, afterLow, p2x2, 5, 2, 2.00f, 0.70f, 0.66f);
        if (!calLow.adjusted || calLow.actualRow != 6 || calLow.liftCells >= 2.00f) {
            throw new AssertionError("Closed-loop calibration failed to reduce liftCells on low landing!");
        }
        System.out.printf("[PASS] %-28s topDst=(%d,%d) calOver=(X:%.3f,Y:%.3f) calLowLift=%.2f%n",
                "DragModel 2D + Closed-Loop", planTop.dstX, planTop.dstY, calOver.xScale, calOver.yScale, calLow.liftCells);

        // 3. Synthetic 3-Piece Permutation Lookahead Test
        long board = 0L;
        for (int c = 0; c < 6; c++) board |= 1L << (2 * 8 + c);
        board |= (1L << (5 * 8 + 2)) | (1L << (5 * 8 + 5));
        BoardReader.Piece sp3x3 = new BoardReader.Piece(3, 3, (7) | (7 << 5) | (7 << 10), 9, 0, 0, 60, 60);
        BoardReader.Piece sp1x2 = new BoardReader.Piece(1, 2, 3, 2, 100, 0, 140, 20);
        BoardReader.Piece sp1x1 = new BoardReader.Piece(1, 1, 1, 1, 200, 0, 220, 20);
        BoardReader.State syn = new BoardReader.State(0, 0, 640, 640, board, Long.bitCount(board),
                new BoardReader.Piece[]{sp3x3, sp1x2, sp1x1});
        long st0 = System.nanoTime();
        BlockSolver.Move sm = BlockSolver.solve(syn);
        long st1 = System.nanoTime();
        if (sm == null || sm.pieceIdx != 1 || sm.row != 2 || sm.col != 6 || sm.placedCount != 3) {
            throw new AssertionError("3-piece permutation lookahead failed! Got: "
                    + (sm == null ? "null" : "piece=" + sm.pieceIdx + " (" + sm.row + "," + sm.col + ") placed=" + sm.placedCount));
        }
        System.out.printf("[PASS] %-28s reordered piece #%d -> (%d,%d) placed=3/3 (%2dms)%n",
                "3-Piece Lookahead Reorder", sm.pieceIdx + 1, sm.row, sm.col, (st1 - st0) / 1_000_000L);

        // 4. Bitboard Feature Unit Tests (Holes + Connected Empty Regions)
        long holeBoard = (1L << 10) | (1L << 17) | (1L << 19) | (1L << 26); // plus shape around (2,2)
        if (BlockSolver.calculateHoles(holeBoard) != 1) {
            throw new AssertionError("Expected 1 hole in plus shape, got " + BlockSolver.calculateHoles(holeBoard));
        }
        int[] regs = BlockSolver.analyzeEmptyRegions(holeBoard);
        if (regs[0] != 59 || regs[1] != 1 || regs[2] != 2) {
            throw new AssertionError("Connected empty regions failed: " + java.util.Arrays.toString(regs));
        }

        // 5. Headless Self-Play Endurance Benchmark (50 turns = 150 random Block Blast pieces)
        int[][] pool = {
                {1, 1, 1}, {1, 2, 3}, {2, 1, 1 | (1 << 5)}, {1, 3, 7}, {3, 1, 1 | (1 << 5) | (1 << 10)},
                {1, 4, 15}, {4, 1, 1 | (1 << 5) | (1 << 10) | (1 << 15)},
                {1, 5, 31}, {5, 1, 1 | (1 << 5) | (1 << 10) | (1 << 15) | (1 << 20)},
                {2, 2, 3 | (3 << 5)}, {3, 3, 7 | (7 << 5) | (7 << 10)},
                {2, 3, 7 | (7 << 5)}, {3, 2, 3 | (3 << 5) | (3 << 10)},
                {2, 2, 3 | (1 << 5)}, {2, 2, 3 | (2 << 5)}, {2, 3, 2 | (7 << 5)}, {2, 3, 3 | (6 << 5)},
                {3, 3, 7 | (1 << 5) | (1 << 10)}, {3, 3, 4 | (4 << 5) | (7 << 10)}
        };
        java.util.Random rng = new java.util.Random(42L);
        long simBoard = 0L;
        int simCombo = 0, simNoClear = 0, simScore = 0, simPieces = 0, simLines = 0;
        int[] lb = new int[1];
        long simT0 = System.nanoTime();
        for (int turn = 0; turn < 50; turn++) {
            BoardReader.Piece[] tray = new BoardReader.Piece[3];
            for (int i = 0; i < 3; i++) {
                int[] d = pool[rng.nextInt(pool.length)];
                tray[i] = new BoardReader.Piece(d[0], d[1], d[2], Integer.bitCount(d[2]), 0, 0, 10, 10);
            }
            java.util.List<BoardReader.Piece> rem = new java.util.ArrayList<>(java.util.Arrays.asList(tray));
            boolean dead = false;
            while (!rem.isEmpty()) {
                BoardReader.State sst = new BoardReader.State(0, 0, 640, 640, simBoard, Long.bitCount(simBoard),
                        rem.toArray(new BoardReader.Piece[0]));
                BlockSolver.Move mv = BlockSolver.solve(sst, simCombo, true);
                if (mv == null) { dead = true; break; }
                BoardReader.Piece chosen = rem.remove(mv.pieceIdx);
                simBoard = BlockSolver.applyClear(simBoard | chosen.placementMask(mv.row, mv.col), lb);
                simScore += BlockSolver.computePoints(chosen.cellCount, lb[0], simCombo, simBoard);
                simLines += lb[0];
                simPieces++;
                if (lb[0] > 0) { simCombo++; simNoClear = 0; }
                else { simNoClear++; if (simNoClear >= 3) simCombo = 0; }
            }
            if (dead) break;
        }
        long simMs = (System.nanoTime() - simT0) / 1_000_000L;
        if (simPieces < 150) {
            throw new AssertionError("Grandmaster self-play died early at piece " + simPieces + "/150!");
        }
        System.out.printf("[PASS] %-28s survived=%d/150 pieces lines=%d score=%d (avg %.1fms/move)%n",
                "Grandmaster Self-Play 50T", simPieces, simLines, simScore, simMs / (double) simPieces);

        // 6. Locked Board Geometry + Ad SDK Whitelist, Secondary Activities & Forbidden Guards
        BoardReader.Pixels midPx = load("tests/fixtures/lite_midgame_3pieces.png");
        int[] lock = {36, 386, 684, 1030, 720, 1600};
        BoardReader.State lockedSt = BoardReader.read(midPx, lock);
        if (lockedSt == null || lockedSt.boardLeft != 36 || lockedSt.boardRight != 684 || lockedSt.filledCount != 18) {
            throw new AssertionError("Locked board rect snapping failed!");
        }
        if (!ScreenActions.isGamePkg("com.blockblast.lite")
                || !ScreenActions.isGamePkg("com.block.juggle")
                || !ScreenActions.isGameSecondaryActivity("org.cocos2dx.javascript.h5.tryplay.H5TryPlayActivity")
                || !ScreenActions.isGameSecondaryActivity("org.cocos2dx.javascript.season.SeasonActivity")
                || !ScreenActions.isGameSecondaryActivity("org.cocos2dx.javascript.MoreSettingActivity")
                || ScreenActions.isGameSecondaryActivity("org.cocos2dx.javascript.AppActivity")
                || !ScreenActions.isAdWindow("com.amazon.aps.ads.activity.ApsInterstitialActivity")
                || !ScreenActions.isAdWindow("com.hs.adx.hella.activity.FullScreenActivity")
                || !ScreenActions.isAdWindow("org.cocos2dx.javascript.fillad.FillAdActivity")
                || !ScreenActions.isAdWindow("com.facebook.ads.AudienceNetworkActivity")
                || !ScreenActions.isAdRedirectPkg("com.android.vending")
                || !ScreenActions.isAdRedirectPkg("com.android.chrome")
                || ScreenActions.isAdRedirectPkg("com.blockblast.lite")
                || !ScreenActions.isForbidden("cài đặt")
                || !ScreenActions.isForbidden("Install now")) {
            throw new AssertionError("ScreenActions safety/ad/secondary guard failed!");
        }
        System.out.println("[PASS] Locked board rect, Secondary activities, Ad SDK whitelist & Forbidden guards verified!");
    }
}
