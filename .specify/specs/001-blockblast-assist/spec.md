# Feature Spec: BlockBlast Assist Pro (v1.0)

## Target Game
- **App:** Block Blast! (`com.block.juggle`)
- **Board:** 8×8 grid (`long` 64-bit bitmask, bit `r * 8 + c`).
- **Tray:** 1 to 3 polyomino pieces (`1×1` up to `5×5`), mini-cell scale `≈ 0.438 × boardCell`.

## User Stories
- **US-1 (Board & Piece Vision):** Accurately detect the 8×8 board box, occupied vs empty cells (ignoring dark translucent tutorial ghost previews and white tutorial hands), and all 1–3 tray pieces with their exact cell shapes and screen centers.
- **US-2 (3-Piece Permutation Lookahead Solver):** Evaluate all `N!` placement orders of the 1–3 tray pieces using 64-bit bitwise clearing (`ROW_MASKS[8]`, `COL_MASKS[8]`) and a survival-first heuristic (multi-line clears, 3×3 open space preservation, hole/roughness minimization).
- **US-3 (Self-Calibrating Drag-and-Drop Execution):** Drag the chosen piece from `(piece.cx, piece.cy)` to `(targetCx, targetCy + liftCells * cellH)` with smooth hold-and-release; auto-calibrate `liftCells` if the piece snaps back.
- **US-4 (Ad Recovery & 1-Tap Debug Snapshot):** Auto-close corner `×` ads, auto-recover from Play Store redirects, and provide a 1-tap `LƯU` button saving raw PNGs to `Pictures/BlockBlastDebug/`.

## Success Criteria
- Real tutorial fixture (`Screenshot_20261228-160255.png`): reads exact cross board (`28` filled cells, center 2×2 empty despite ghost preview + white hand!), detects `2×2` blue tray piece, and chooses `(row=3, col=3)` clearing **4 lines (2 rows + 2 cols)** simultaneously!
- Synthetic 3-piece lookahead test: proves solver reorders pieces (placing piece #2 first to clear a row so piece #1 can fit!) instead of greedy single-piece failure.
- Engine latency `< 25ms` per frame.
