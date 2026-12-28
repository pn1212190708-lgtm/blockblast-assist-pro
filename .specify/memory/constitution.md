# BlockBlast Assist Pro — Project Constitution (Spec Kit)

## Core Principles
1. **Spec-Driven & Eval-First:** Every vision rule, solver heuristic, and UI detector MUST be verified on desktop JVM via `tests/vn/blockblast/assist/VerifyAll.java` before building any APK.
2. **3-Layer Isolation:** Capture (`BotService`), Pure-Java Engine (`BoardReader`, `BlockSolver`, `ScreenActions`), and Overlay UI (`MainActivity`, floating bar) remain strictly decoupled.
3. **Latency Budget:** Total engine frame time (`BoardReader.read + BlockSolver.solve`) MUST stay under `100ms` (target `< 25ms`) on 720×1600 screenshots.
4. **Closed-Loop Drag Calibration:** Never rely on a single hardcoded finger-lift offset across all devices. Auto-calibrate `liftCells` if a drag snaps back and persist the working value.
5. **Ad & Payment Safety:** Never tap `Cài đặt`, `Install`, `Download`, `Google Play`, or paid IAP buttons. Always auto-recover from Google Play / browser ad redirects.
6. **Zero-Regression Release Gate:** `./build.sh` runs `VerifyAll` (real screenshot + synthetic 3-piece lookahead + multi-line clear + latency gate) before `d8` / `zipalign` / `apksigner`.
