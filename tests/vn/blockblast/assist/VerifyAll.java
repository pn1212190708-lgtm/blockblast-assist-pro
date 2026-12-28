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

    public static void main(String[] args) throws Exception {
        // 1. Real Block Blast! tutorial screenshot (cross + ghost preview + white hand + 2x2 tray piece)
        BoardReader.Pixels px = load("tests/fixtures/tutorial_cross.png");
        long t0 = System.nanoTime();
        BoardReader.State st = BoardReader.read(px);
        long t1 = System.nanoTime();
        if (st == null) throw new AssertionError("Tutorial board read returned NULL!");
        BlockSolver.Move m = BlockSolver.solve(st);
        long t2 = System.nanoTime();
        long readMs = (t1 - t0) / 1_000_000L;
        long solveMs = (t2 - t1) / 1_000_000L;

        // Cross has 4 arms of 2x3 = 24 filled cells; center 2x2 is empty (ghost + hand ignored!)
        if (st.filledCount != 24) {
            throw new AssertionError("Expected 24 filled cells on cross board, got " + st.filledCount);
        }
        if (st.pieces.length != 1 || st.pieces[0].rows != 2 || st.pieces[0].cols != 2 || st.pieces[0].cellCount != 4) {
            throw new AssertionError("Expected 1 tray 2x2 piece, got count=" + st.pieces.length);
        }
        if (m == null || m.row != 3 || m.col != 3 || m.linesCleared != 4) {
            throw new AssertionError("Expected move (3,3) clearing 4 lines, got "
                    + (m == null ? "null" : "(" + m.row + "," + m.col + ") lines=" + m.linesCleared));
        }
        System.out.printf("[PASS] %-28s filled=%2d pieces=%d move=(%d,%d) clear=%d lines (%2dms+%2dms)%n",
                "Real Tutorial (Cross+Hand)", st.filledCount, st.pieces.length, m.row, m.col, m.linesCleared, readMs, solveMs);

        // 2. Synthetic 3-Piece Permutation Lookahead Test:
        //    Piece 0 = 3x3 square (cannot fit initially!)
        //    Piece 1 = 1x2 horizontal bar (completes row 0 + row 1? Here fills col 6..7 of row 0,1,2 -> wait:
        //    fill row 0 cols 0..5, row 1 cols 0..7, row 2 cols 0..7 except col 6..7 on row 0;
        //    actually fill every 3x3 region with 1 blocker in row 0..7 except clear row 0..2 opens a 3x3!)
        long board = 0L;
        // Put 1 blocker in every 3x3 unless row 2 is cleared!
        // Put blockers at (2,0..5) and (5,2), (5,5) so NO 3x3 exists until row 2 is cleared!
        for (int c = 0; c < 6; c++) board |= 1L << (2 * 8 + c);
        board |= (1L << (5 * 8 + 2)) | (1L << (5 * 8 + 5));
        // Now NO 3x3 fits anywhere on the board (rows 0..2 blocked by row 2; rows 3..5 blocked by (5,2)&(5,5); rows 5..7 blocked by (5,2)&(5,5))!
        BoardReader.Piece p3x3 = new BoardReader.Piece(3, 3, (7) | (7 << 5) | (7 << 10), 9, 0, 0, 60, 60);
        BoardReader.Piece p1x2 = new BoardReader.Piece(1, 2, 3, 2, 100, 0, 140, 20);
        BoardReader.Piece p1x1 = new BoardReader.Piece(1, 1, 1, 1, 200, 0, 220, 20);
        BoardReader.State syn = new BoardReader.State(0, 0, 640, 640, board, Long.bitCount(board),
                new BoardReader.Piece[]{p3x3, p1x2, p1x1});
        long st0 = System.nanoTime();
        BlockSolver.Move sm = BlockSolver.solve(syn);
        long st1 = System.nanoTime();
        if (sm == null || sm.pieceIdx != 1 || sm.row != 2 || sm.col != 6 || sm.placedCount != 3) {
            throw new AssertionError("3-piece permutation lookahead failed! Got: "
                    + (sm == null ? "null" : "piece=" + sm.pieceIdx + " (" + sm.row + "," + sm.col + ") placed=" + sm.placedCount));
        }
        System.out.printf("[PASS] %-28s reordered piece #%d -> (%d,%d) placed=3/3 (%2dms)%n",
                "3-Piece Lookahead Reorder", sm.pieceIdx + 1, sm.row, sm.col, (st1 - st0) / 1_000_000L);

        // 3. Ad-redirect & Forbidden Guard Test
        if (!ScreenActions.isAdRedirectPkg("com.android.vending")
                || !ScreenActions.isAdRedirectPkg("com.android.chrome")
                || ScreenActions.isAdRedirectPkg("com.block.juggle")
                || !ScreenActions.isForbidden("cài đặt")
                || !ScreenActions.isForbidden("Install now")) {
            throw new AssertionError("ScreenActions safety guard failed!");
        }
        System.out.println("[PASS] Ad-redirect recovery & Install/Shop forbidden guards verified!");
    }
}
