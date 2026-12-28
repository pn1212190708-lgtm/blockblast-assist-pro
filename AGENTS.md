# AGENTS.md — BlockBlast Assist Pro Rules

Read `DESIGN.md` and `.specify/memory/constitution.md` before editing code.

1. Keep `BoardReader`, `BlockSolver`, and `ScreenActions` (visual paths) 100% pure Java so `VerifyAll.java` runs on desktop JVM without Android runtime.
2. Every bug fix MUST add its raw PNG to `tests/fixtures/` and an assertion in `tests/vn/blockblast/assist/VerifyAll.java`.
3. Never ship an APK unless `./build.sh` passes 100% of Golden Dataset + synthetic solver tests and `apksigner verify`.
4. Always sign with the persistent keystore (`KEYSTORE_PATH=/home/antigravity/watersort_work/blockblast.keystore`) and bump `versionCode`/`versionName`.
