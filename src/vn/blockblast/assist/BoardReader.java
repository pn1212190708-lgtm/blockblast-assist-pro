package vn.blockblast.assist;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Pure-Java Vision Engine for Block Blast! (com.block.juggle):
 * - Resolution-independent 8x8 dark-navy board localization
 * - 64-bit board bitmask (distinguishes real 3D blocks from empty navy, dim ghost previews, and white tutorial hands)
 * - 1..3 tray polyomino piece detector with diagonal-piece merging and mini-cell quantization (0.438 * boardCell)
 */
final class BoardReader {
    static final int GRID = 8;

    static final class Pixels {
        final int[] data;
        final int w;
        final int h;

        Pixels(int[] data, int w, int h) {
            this.data = data;
            this.w = w;
            this.h = h;
        }

        int at(int x, int y) {
            return data[y * w + x];
        }
    }

    static final class Piece {
        final int rows;
        final int cols;
        final int mask;      // bit (r * 5 + c) for 0 <= r < rows, 0 <= c < cols
        final int cellCount;
        final int left, top, right, bottom;
        final int cx, cy;

        Piece(int rows, int cols, int mask, int cellCount, int left, int top, int right, int bottom) {
            this.rows = rows;
            this.cols = cols;
            this.mask = mask;
            this.cellCount = cellCount;
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
            this.cx = (left + right) / 2;
            this.cy = (top + bottom) / 2;
        }

        boolean has(int r, int c) {
            return (mask & (1 << (r * 5 + c))) != 0;
        }

        /** Precomputed 64-bit board placement mask when top-left is placed at (br, bc). */
        long placementMask(int br, int bc) {
            long m = 0L;
            for (int r = 0; r < rows; r++) {
                for (int c = 0; c < cols; c++) {
                    if (has(r, c)) {
                        m |= 1L << ((br + r) * 8 + (bc + c));
                    }
                }
            }
            return m;
        }
    }

    static final class State {
        final int boardLeft, boardTop, boardRight, boardBottom;
        final float cellW, cellH;
        final long boardMask; // bit (r * 8 + c) = 1 if occupied
        final int filledCount;
        final Piece[] pieces; // 1..3 pieces currently in tray

        State(int boardLeft, int boardTop, int boardRight, int boardBottom,
              long boardMask, int filledCount, Piece[] pieces) {
            this.boardLeft = boardLeft;
            this.boardTop = boardTop;
            this.boardRight = boardRight;
            this.boardBottom = boardBottom;
            this.cellW = (boardRight - boardLeft + 1) / 8.0f;
            this.cellH = (boardBottom - boardTop + 1) / 8.0f;
            this.boardMask = boardMask;
            this.filledCount = filledCount;
            this.pieces = pieces;
        }

        /** Center X on screen of a piece placed with top-left at (br, bc). */
        int targetCenterX(Piece p, int bc) {
            return Math.round(boardLeft + (bc + p.cols * 0.5f) * cellW);
        }

        /** Center Y on screen of a piece placed with top-left at (br, bc). */
        int targetCenterY(Piece p, int br) {
            return Math.round(boardTop + (br + p.rows * 0.5f) * cellH);
        }

        boolean sameBoard(State other) {
            if (other == null) return false;
            if (boardMask != other.boardMask || pieces.length != other.pieces.length) return false;
            for (int i = 0; i < pieces.length; i++) {
                if (pieces[i].mask != other.pieces[i].mask
                        || pieces[i].rows != other.pieces[i].rows
                        || pieces[i].cols != other.pieces[i].cols) {
                    return false;
                }
            }
            return true;
        }
    }

    static State read(Pixels px) {
        return read(px, null);
    }

    /**
     * Reads the 8x8 board and 1..3 tray pieces.
     * When {@code lockedRect} ({left, top, right, bottom, screenW, screenH}) is provided from
     * prior stable frames, glowing combo-butterfly borders or low-space blinking edges cannot
     * stretch cellW/cellH by even 1 pixel.
     */
    static State read(Pixels px, int[] lockedRect) {
        int w = px.w, h = px.h;
        if (w < 300 || h < w || h > w * 4) return null;

        int[] bg = estimateOuterBg(px);
        if (bg == null) return null;
        int bgR = bg[0], bgG = bg[1], bgB = bg[2];

        // 1. Universal theme-agnostic 8x8 board localization (works on Blue, Pink, Green, Purple, Dark, Light themes)
        int scanY0 = (int) (h * 0.16f);
        int scanY1 = (int) (h * 0.72f);
        int scanX0 = (int) (w * 0.02f);
        int scanX1 = (int) (w * 0.98f);
        int maxRows = (scanY1 - scanY0) / 2 + 2;
        int[] rowMinXs = new int[maxRows];
        int[] rowMaxXs = new int[maxRows];
        boolean[] rowOk = new boolean[maxRows];
        int nRows = 0;

        for (int y = scanY0; y < scanY1; y += 2) {
            int rowOff = y * w;
            int rowMinX = w, rowMaxX = -1, insideCnt = 0;
            for (int x = scanX0; x < scanX1; x += 2) {
                int rgb = px.data[rowOff + x];
                if (isBoardInteriorPixel(rgb, bgR, bgG, bgB)) {
                    insideCnt++;
                    if (x < rowMinX) rowMinX = x;
                    if (x > rowMaxX) rowMaxX = x;
                }
            }
            if (insideCnt >= (w * 0.60f) / 2) {
                rowOk[nRows] = true;
                rowMinXs[nRows] = rowMinX;
                rowMaxXs[nRows] = rowMaxX;
            }
            nRows++;
        }

        // Find longest contiguous run of valid board rows (tolerate up to ~0.4 cell gap for seams/tutorial hand)
        int maxGap = Math.max(14, w / 48);
        int bestStart = -1, bestEnd = -1, bestLen = 0;
        int curStart = -1, curEnd = -1, gap = 0;
        for (int i = 0; i < nRows; i++) {
            if (rowOk[i]) {
                if (curStart < 0) curStart = i;
                curEnd = i;
                gap = 0;
            } else if (curStart >= 0) {
                gap++;
                if (gap > maxGap) {
                    int len = curEnd - curStart + 1;
                    if (len > bestLen) {
                        bestLen = len;
                        bestStart = curStart;
                        bestEnd = curEnd;
                    }
                    curStart = -1;
                    curEnd = -1;
                    gap = 0;
                }
            }
        }
        if (curStart >= 0) {
            int len = curEnd - curStart + 1;
            if (len > bestLen) {
                bestLen = len;
                bestStart = curStart;
                bestEnd = curEnd;
            }
        }
        int bMinX, bMinY, bMaxX, bMaxY;
        int validCnt = 0;
        if (bestLen >= 40) {
            bMinY = scanY0 + bestStart * 2;
            bMaxY = scanY0 + bestEnd * 2;
            int[] xsL = new int[bestLen];
            int[] xsR = new int[bestLen];
            for (int i = bestStart; i <= bestEnd; i++) {
                if (rowOk[i]) {
                    xsL[validCnt] = rowMinXs[i];
                    xsR[validCnt] = rowMaxXs[i];
                    validCnt++;
                }
            }
            Arrays.sort(xsL, 0, validCnt);
            Arrays.sort(xsR, 0, validCnt);
            bMinX = xsL[validCnt / 10];
            bMaxX = xsR[validCnt - 1 - validCnt / 10];
        } else {
            bMinX = bMinY = bMaxX = bMaxY = -1;
        }

        // Tier-2 fallback for Light / Pastel themes (e.g. Light Mint/White) where empty cells are
        // close to outerBG, so we localize the crisp solid 8x8 border frame directly!
        if (validCnt < 40
                || (bMaxX - bMinX + 1) < w * 0.72f
                || Math.abs((bMaxX - bMinX) - (bMaxY - bMinY)) > w * 0.07f) {
            int[] borderBox = locateBoardByBorder(px, bgR, bgG, bgB);
            if (borderBox == null) return null;
            bMinX = borderBox[0];
            bMinY = borderBox[1];
            bMaxX = borderBox[2];
            bMaxY = borderBox[3];
        }

        // Snap to locked board geometry if glowing ComboButterfly / Blink border slightly expanded edges
        if (lockedRect != null && lockedRect.length >= 6 && lockedRect[4] == w && lockedRect[5] == h) {
            int tol = Math.max(24, w / 16);
            if (Math.abs(bMinX - lockedRect[0]) <= tol
                    && Math.abs(bMinY - lockedRect[1]) <= tol
                    && Math.abs(bMaxX - lockedRect[2]) <= tol
                    && Math.abs(bMaxY - lockedRect[3]) <= tol) {
                bMinX = lockedRect[0];
                bMinY = lockedRect[1];
                bMaxX = lockedRect[2];
                bMaxY = lockedRect[3];
            }
        }

        int bw = bMaxX - bMinX + 1;
        int bh = bMaxY - bMinY + 1;
        if (bw < w * 0.72f || bw > w * 0.98f) return null;
        if (Math.abs(bw - bh) > w * 0.07f) return null;

        // 2. Dynamically estimate empty-cell RGB for ANY theme from the 12 flattest (lowest-bevel) cells
        float cellW = bw / 8.0f;
        float cellH = bh / 8.0f;
        int[] emptyBg = estimateEmptyCellBg(px, bMinX, bMinY, cellW, cellH);
        int ebR = emptyBg[0], ebG = emptyBg[1], ebB = emptyBg[2];
        int ebLum = (ebR * 3 + ebG * 6 + ebB) / 10;

        // 3. Sample 8x8 board cells into 64-bit bitmask + guard against large white Combo/SSS splash text
        long boardMask = 0L;
        int filledCount = 0;
        int whiteTextCells = 0;
        for (int r = 0; r < 8; r++) {
            float cy = bMinY + (r + 0.5f) * cellH;
            for (int c = 0; c < 8; c++) {
                float cx = bMinX + (c + 0.5f) * cellW;
                int blockPx = 0;
                int whitePx = 0;
                for (int dy = -2; dy <= 2; dy++) {
                    int sy = Math.min(h - 1, Math.max(0, Math.round(cy + dy * cellH * 0.11f)));
                    int rowOff = sy * w;
                    for (int dx = -2; dx <= 2; dx++) {
                        int sx = Math.min(w - 1, Math.max(0, Math.round(cx + dx * cellW * 0.11f)));
                        int rgb = px.data[rowOff + sx];
                        if (isRealBlockPixel(rgb, ebR, ebG, ebB)) {
                            blockPx++;
                        } else if (ebLum < 160 && isWhiteSplashPixel(rgb)) {
                            whitePx++;
                        }
                    }
                }
                if (whitePx >= 7 && r >= 2 && r <= 5 && c >= 1 && c <= 6) {
                    whiteTextCells++;
                }
                if (blockPx >= 11) {
                    boardMask |= 1L << (r * 8 + c);
                    filledCount++;
                }
            }
        }
        // Reject transient frames where huge "Combo!" / "SSS" white text covers >= 4 center cells (dark themes)
        if (whiteTextCells >= 4) return null;

        // 4. Detect 1..3 tray pieces below the board
        Piece[] pieces = readTrayPieces(px, bMaxY, cellW, cellH, bgR, bgG, bgB);
        if (pieces.length == 0) return null;

        return new State(bMinX, bMinY, bMaxX, bMaxY, boardMask, filledCount, pieces);
    }

    /**
     * Tier-2 board localization for Light / Pastel themes (e.g. Light Mint / White board):
     * Detects the crisp solid 8x8 frame border lines (top, bottom, left, right) that contrast
     * sharply with outerBG even when empty cells inside the board are nearly the same brightness as outerBG.
     */
    private static int[] locateBoardByBorder(Pixels px, int bgR, int bgG, int bgB) {
        int w = px.w, h = px.h;
        int yStart = (int) (h * 0.18f);
        int yEnd = (int) (h * 0.72f);
        int xProbe0 = (int) (w * 0.10f);
        int xProbe1 = (int) (w * 0.90f);
        int xCount = (xProbe1 - xProbe0) / 2;

        int topY = -1, botY = -1;
        for (int y = yStart; y < yEnd; y += 2) {
            int rowOff = y * w;
            int hits = 0;
            for (int x = xProbe0; x < xProbe1; x += 2) {
                if (isBoardInteriorPixel(px.data[rowOff + x], bgR, bgG, bgB)) hits++;
            }
            if (hits >= xCount * 0.72f) {
                if (topY < 0) topY = y;
                botY = y;
            }
        }
        if (topY < 0 || botY - topY < w * 0.72f) return null;

        int yProbe0 = topY + Math.max(10, (botY - topY) / 10);
        int yProbe1 = botY - Math.max(10, (botY - topY) / 10);
        int yCount = (yProbe1 - yProbe0) / 2;
        int leftX = -1, rightX = -1;
        for (int x = (int) (w * 0.01f); x < (int) (w * 0.99f); x += 2) {
            int hits = 0;
            for (int y = yProbe0; y < yProbe1; y += 2) {
                if (isBoardInteriorPixel(px.data[y * w + x], bgR, bgG, bgB)) hits++;
            }
            if (hits >= yCount * 0.72f) {
                if (leftX < 0) leftX = x;
                rightX = x;
            }
        }
        if (leftX < 0 || rightX - leftX < w * 0.72f) return null;

        // Inset by border stroke thickness (~1% of width) so grid lines align cleanly with the 8x8 cells
        int inset = Math.max(4, w / 105);
        int bMinX = leftX + inset;
        int bMinY = topY + inset;
        int bMaxX = rightX - inset;
        int bMaxY = botY - inset;
        int bw = bMaxX - bMinX + 1;
        int bh = bMaxY - bMinY + 1;
        if (bw < w * 0.72f || bw > w * 0.98f) return null;
        if (Math.abs(bw - bh) > w * 0.07f) return null;
        return new int[]{bMinX, bMinY, bMaxX, bMaxY};
    }

    private static boolean isWhiteSplashPixel(int rgb) {
        int r = (rgb >> 16) & 255;
        int g = (rgb >> 8) & 255;
        int b = rgb & 255;
        int mx = Math.max(r, Math.max(g, b));
        int mn = Math.min(r, Math.min(g, b));
        return mn >= 205 && (mx - mn) < 35;
    }

    private static Piece[] readTrayPieces(Pixels px, int boardBottom, float cellW, float cellH,
                                          int bgR, int bgG, int bgB) {
        int w = px.w, h = px.h;
        int y0 = Math.min(h - 10, boardBottom + Math.round(cellH * 0.85f));
        // Clamp bottom ceiling above NewBottomOfferTrait banner / nav bar
        int y1 = Math.min(h - 4, Math.min((int) (h * 0.90f), boardBottom + Math.round(cellH * 3.60f)));
        int x0 = (int) (w * 0.03f);
        int x1 = (int) (w * 0.97f);
        if (y1 <= y0 + 20) return new Piece[0];

        int step = Math.max(2, w / 360);
        int gw = (x1 - x0) / step;
        int gh = (y1 - y0) / step;
        boolean[] fg = new boolean[gw * gh];
        for (int gy = 0; gy < gh; gy++) {
            int rowOff = (y0 + gy * step) * w;
            int gRow = gy * gw;
            for (int gx = 0; gx < gw; gx++) {
                int rgb = px.data[rowOff + x0 + gx * step];
                if (isTrayBlockPixel(rgb, bgR, bgG, bgB)) {
                    fg[gRow + gx] = true;
                }
            }
        }

        // BFS connected components
        boolean[] vis = new boolean[gw * gh];
        int[] q = new int[gw * gh];
        List<int[]> boxes = new ArrayList<>(); // {left, top, right, bottom, pxCnt}
        for (int i = 0; i < fg.length; i++) {
            if (!fg[i] || vis[i]) continue;
            int head = 0, tail = 0;
            q[tail++] = i;
            vis[i] = true;
            int minX = i % gw, maxX = minX, minY = i / gw, maxY = minY;
            while (head < tail) {
                int p = q[head++];
                int gx = p % gw, gy = p / gw;
                if (gx < minX) minX = gx;
                if (gx > maxX) maxX = gx;
                if (gy < minY) minY = gy;
                if (gy > maxY) maxY = gy;
                for (int dy = -1; dy <= 1; dy++) {
                    int ny = gy + dy;
                    if (ny < 0 || ny >= gh) continue;
                    for (int dx = -1; dx <= 1; dx++) {
                        int nx = gx + dx;
                        if (nx < 0 || nx >= gw) continue;
                        int np = ny * gw + nx;
                        if (fg[np] && !vis[np]) {
                            vis[np] = true;
                            q[tail++] = np;
                        }
                    }
                }
            }
            if (tail < 25) continue;
            boxes.add(new int[]{
                    x0 + minX * step,
                    y0 + minY * step,
                    x0 + (maxX + 1) * step,
                    y0 + (maxY + 1) * step,
                    tail
            });
        }
        if (boxes.isEmpty()) return new Piece[0];

        // Merge nearby components belonging to the same piece (e.g. diagonal 2x2 / 3x3 pieces)
        float miniCell = 0.438f * cellW;
        int mergeGap = Math.max(6, Math.round(miniCell * 0.42f));
        boolean merged = true;
        while (merged) {
            merged = false;
            for (int i = 0; i < boxes.size() && !merged; i++) {
                for (int j = i + 1; j < boxes.size(); j++) {
                    int[] a = boxes.get(i);
                    int[] b = boxes.get(j);
                    if (a[0] <= b[2] + mergeGap && b[0] <= a[2] + mergeGap
                            && a[1] <= b[3] + mergeGap && b[1] <= a[3] + mergeGap) {
                        a[0] = Math.min(a[0], b[0]);
                        a[1] = Math.min(a[1], b[1]);
                        a[2] = Math.max(a[2], b[2]);
                        a[3] = Math.max(a[3], b[3]);
                        a[4] += b[4];
                        boxes.remove(j);
                        merged = true;
                        break;
                    }
                }
            }
        }

        // Sort left-to-right and quantize each box into a 1..5 x 1..5 polyomino
        boxes.sort((a, b) -> Integer.compare(a[0], b[0]));
        List<Piece> result = new ArrayList<>();
        for (int[] box : boxes) {
            int pw = box[2] - box[0] + 1;
            int ph = box[3] - box[1] + 1;
            int boxCy = (box[1] + box[3]) / 2;
            if (boxCy < boardBottom + cellH * 1.45f) continue;
            if (pw < miniCell * 0.55f || ph < miniCell * 0.55f) continue;
            if (pw > miniCell * 5.8f || ph > miniCell * 5.8f) continue;

            int cols = Math.max(1, Math.min(5, Math.round(pw / miniCell)));
            int rows = Math.max(1, Math.min(5, Math.round(ph / miniCell)));
            float mcW = pw / (float) cols;
            float mcH = ph / (float) rows;

            int mask = 0;
            int count = 0;
            for (int r = 0; r < rows; r++) {
                float cy = box[1] + (r + 0.5f) * mcH;
                for (int c = 0; c < cols; c++) {
                    float cx = box[0] + (c + 0.5f) * mcW;
                    int hits = 0;
                    for (int dy = -1; dy <= 1; dy++) {
                        int sy = Math.min(h - 1, Math.max(0, Math.round(cy + dy * mcH * 0.18f)));
                        int rowOff = sy * w;
                        for (int dx = -1; dx <= 1; dx++) {
                            int sx = Math.min(w - 1, Math.max(0, Math.round(cx + dx * mcW * 0.18f)));
                            if (isTrayBlockPixel(px.data[rowOff + sx], bgR, bgG, bgB)) {
                                hits++;
                            }
                        }
                    }
                    if (hits >= 4) {
                        mask |= 1 << (r * 5 + c);
                        count++;
                    }
                }
            }
            if (count > 0) {
                result.add(new Piece(rows, cols, mask, count, box[0], box[1], box[2], box[3]));
            }
            if (result.size() == 3) break;
        }
        return result.toArray(new Piece[0]);
    }

    /**
     * Universal theme-agnostic board interior pixel:
     * In every Block Blast theme (Blue, Pink, Green, Purple, Gold, Dark, Light), the 8x8 board
     * empty cells AND 3D blocks contrast sharply with the outer background margin.
     */
    private static boolean isBoardInteriorPixel(int rgb, int bgR, int bgG, int bgB) {
        int r = (rgb >> 16) & 255;
        int g = (rgb >> 8) & 255;
        int b = rgb & 255;
        return Math.abs(r - bgR) + Math.abs(g - bgG) + Math.abs(b - bgB) >= 48;
    }

    /**
     * Dynamically estimate the exact empty-cell RGB of the current theme (works for Dark Navy,
     * Dark Maroon/Pink, Dark Green, Purple, Wood, Light, etc.) by taking the median RGB of the
     * 12 flattest (lowest 3D-bevel contrast) cells on the 8x8 board.
     */
    private static int[] estimateEmptyCellBg(Pixels px, int bMinX, int bMinY, float cellW, float cellH) {
        int w = px.w, h = px.h;
        int[][] cells = new int[64][4]; // {bevelContrast, r, g, b}
        int idx = 0;
        for (int r = 0; r < 8; r++) {
            float cy = bMinY + (r + 0.5f) * cellH;
            int yTop = Math.min(h - 1, Math.max(0, Math.round(cy - cellH * 0.34f)));
            int yBot = Math.min(h - 1, Math.max(0, Math.round(cy + cellH * 0.34f)));
            int yMid = Math.min(h - 1, Math.max(0, Math.round(cy)));
            for (int c = 0; c < 8; c++) {
                float cx = bMinX + (c + 0.5f) * cellW;
                int xL = Math.min(w - 1, Math.max(0, Math.round(cx - cellW * 0.34f)));
                int xR = Math.min(w - 1, Math.max(0, Math.round(cx + cellW * 0.34f)));
                int xMid = Math.min(w - 1, Math.max(0, Math.round(cx)));

                int cRgb = px.at(xMid, yMid);
                int tRgb = px.at(xMid, yTop);
                int bRgb = px.at(xMid, yBot);
                int lRgb = px.at(xL, yMid);
                int rRgb = px.at(xR, yMid);

                int contrast = rgbDist(tRgb, bRgb) + rgbDist(lRgb, rRgb) + rgbDist(tRgb, cRgb);
                cells[idx][0] = contrast;
                cells[idx][1] = (cRgb >> 16) & 255;
                cells[idx][2] = (cRgb >> 8) & 255;
                cells[idx][3] = cRgb & 255;
                idx++;
            }
        }
        Arrays.sort(cells, (a, b) -> Integer.compare(a[0], b[0]));
        int k = 12;
        int[] rs = new int[k], gs = new int[k], bs = new int[k];
        for (int i = 0; i < k; i++) {
            rs[i] = cells[i][1];
            gs[i] = cells[i][2];
            bs[i] = cells[i][3];
        }
        Arrays.sort(rs);
        Arrays.sort(gs);
        Arrays.sort(bs);
        return new int[]{rs[k / 2], gs[k / 2], bs[k / 2]};
    }

    private static int rgbDist(int rgb1, int rgb2) {
        int r1 = (rgb1 >> 16) & 255, g1 = (rgb1 >> 8) & 255, b1 = rgb1 & 255;
        int r2 = (rgb2 >> 16) & 255, g2 = (rgb2 >> 8) & 255, b2 = rgb2 & 255;
        return Math.abs(r1 - r2) + Math.abs(g1 - g2) + Math.abs(b1 - b2);
    }

    /**
     * Real 3D-beveled Block Blast tile on ANY theme:
     * - Strongly distinct from the theme's empty-cell background (ebR, ebG, ebB)
     * - High brightness + vivid saturation, excluding dim translucent blue tutorial ghosts
     *   (max <= 145) and white tutorial gloves (min >= 175).
     */
    private static boolean isRealBlockPixel(int rgb, int ebR, int ebG, int ebB) {
        int r = (rgb >> 16) & 255;
        int g = (rgb >> 8) & 255;
        int b = rgb & 255;
        if (Math.abs(r - ebR) + Math.abs(g - ebG) + Math.abs(b - ebB) < 58) return false;
        int mx = Math.max(r, Math.max(g, b));
        int mn = Math.min(r, Math.min(g, b));
        int lum = (r * 3 + g * 6 + b) / 10;
        int ebLum = (ebR * 3 + ebG * 6 + ebB) / 10;
        if (ebLum >= 160) {
            // Light / pastel board: real 3D blocks are darker and more saturated than the pale empty cells
            return lum <= ebLum - 25 && (mx - mn) >= 35 && mn < 185;
        }
        // Dark board: accept bright blocks OR darker muted-theme blocks (e.g. forest green on brown)
        return (mx >= 145 || (mx >= 105 && lum >= ebLum + 38)) && (mx - mn) >= 40 && mn < 175;
    }

    /** Saturated mini-block in tray that clearly stands out from the theme's outer background (dark or light). */
    private static boolean isTrayBlockPixel(int rgb, int bgR, int bgG, int bgB) {
        int r = (rgb >> 16) & 255;
        int g = (rgb >> 8) & 255;
        int b = rgb & 255;
        if (Math.abs(r - bgR) + Math.abs(g - bgG) + Math.abs(b - bgB) < 55) return false;
        int mx = Math.max(r, Math.max(g, b));
        int mn = Math.min(r, Math.min(g, b));
        return mx >= 95 && (mx - mn) >= 38 && mn < 188;
    }

    private static int[] estimateOuterBg(Pixels px) {
        int w = px.w, h = px.h;
        int[] xs = {14, 26, w - 15, w - 27};
        int[] ys = {(int) (h * 0.14f), (int) (h * 0.74f), (int) (h * 0.86f), (int) (h * 0.92f)};
        int[] rs = new int[xs.length * ys.length];
        int[] gs = new int[rs.length];
        int[] bs = new int[rs.length];
        int k = 0;
        for (int x : xs) {
            for (int y : ys) {
                int rgb = px.at(x, y);
                rs[k] = (rgb >> 16) & 255;
                gs[k] = (rgb >> 8) & 255;
                bs[k] = rgb & 255;
                k++;
            }
        }
        Arrays.sort(rs);
        Arrays.sort(gs);
        Arrays.sort(bs);
        int m = rs.length / 2;
        return new int[]{rs[m], gs[m], bs[m]};
    }
}
