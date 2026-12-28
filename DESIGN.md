# DESIGN.md — BlockBlast Assist Pro (v1.0)

## 1. 3-Layer Architecture
1. **Capture & Execution (`BotService.java`):** `AccessibilityService.takeScreenshot()` → reused `int[] pixelBuf` → `dispatchGesture()` smooth drag-and-drop with closed-loop `liftCells` auto-calibration + MediaStore `Pictures/BlockBlastDebug/` lossless PNG exporter.
2. **Pure-Java Engine (`BoardReader.java`, `BlockSolver.java`, `ScreenActions.java`):**
   - `BoardReader`: Dynamic outer-BG detection, 8×8 dark-navy board localization, 64-bit `long boardMask` (robust against tutorial ghost preview & white hand), 3-slot tray connected-component piece quantization (`miniCell = 0.438 * boardCell`).
   - `BlockSolver`: 64-bit bitwise 3-piece full-permutation (`3! = 6` orders) beam-search lookahead solver optimizing survival, multi-line combos, 3×3 open regions, and zero trapped holes.
   - `ScreenActions`: Corner `×` ad closer, bottom-banner-safe ad marker filter, Play Store / browser redirect matcher, and Replay/No-Thanks detector.
3. **Overlay & Control UI (`MainActivity.java`, `BotService.java`):**
   - Floating bar (`CHƠI/DỪNG`, `QUÉT`, `LƯU`, `×`) + lift offset fine-tuning (`- / +`) + diagnostic log viewer.

## 2. Latency Budget
- `BoardReader.read()`: `< 15 ms`
- `BlockSolver.solve()` (all 3 pieces, all 6 orders): `< 30 ms`
- **Total Engine Frame Time:** `< 50 ms` (hard ceiling `120 ms`).
