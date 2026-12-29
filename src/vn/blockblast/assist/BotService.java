package vn.blockblast.assist;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.app.KeyguardManager;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Path;
import android.hardware.HardwareBuffer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

public class BotService extends AccessibilityService {
    static final String GAME_PKG = "com.blockblast.lite";
    static final String[] GAME_PKGS = {"com.blockblast.lite", "com.block.juggle"};
    static BotService live;

    static final int SPEED_SMART = 0;
    static final int SPEED_TURBO = 1;
    static final int SPEED_SAFE = 2;

    static String resolveInstalledGamePkg(android.content.Context ctx) {
        for (String pkg : GAME_PKGS) {
            if (ctx.getPackageManager().getLaunchIntentForPackage(pkg) != null) {
                return pkg;
            }
        }
        return GAME_PKG;
    }

    private WindowManager wm;
    private SharedPreferences prefs;
    private LinearLayout overlay;
    private WindowManager.LayoutParams overlayLp;
    private Button btnPlay;
    private TextView txtStatus;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();

    private volatile int[] pixelBuf;
    private boolean running;
    private boolean scanOnly;
    private boolean userHidden;
    private int epoch;

    private BoardReader.State lastStable;
    private BoardReader.State lastActed;
    private BoardReader.Piece lastPiece;
    private int lastMoveRow;
    private int lastMoveCol;
    private int lastLinesCleared;
    private float activeLift;
    private float activeXScale;
    private float activeYScale;
    private volatile int[] lockedBoardRect;
    private int[] candidateBoardRect;
    private volatile String lastWindowCls = "";
    private int sameStateRetries;
    private int liftIdx;
    private int movesDone;
    private volatile int comboStreak;
    private int movesWithoutClear;
    private int missingFrames;
    private int awayCount;
    private int adRedirectRetries;
    private long lastInGameMs;
    private long absentSinceMs;
    private long lastActionTapMs;
    private long nextShotMs;

    private String statusMsg = "Sẵn sàng";
    private final String[] logRing = new String[40];
    private int logHead;

    void logEvent(String msg) {
        long sec = (SystemClock.uptimeMillis() / 1000L) % 10000L;
        logRing[logHead % logRing.length] = "[" + sec + "s] " + msg;
        logHead++;
    }

    String dumpLogs() {
        StringBuilder sb = new StringBuilder();
        int count = Math.min(logHead, logRing.length);
        int start = logHead - count;
        for (int i = start; i < logHead; i++) {
            sb.append(logRing[i % logRing.length]).append('\n');
        }
        return sb.length() == 0 ? "Chưa có nhật ký" : sb.toString();
    }

    private final Runnable tick = this::captureFrame;
    private final Runnable refreshTask = this::refreshOverlayVisibility;

    private final Runnable watchdog = () -> {
        if (running && !scanOnly) {
            epoch++;
            status("Kết nối lại màn hình…");
            schedule(900);
        } else if (running) {
            stopBot("Quá thời gian quét");
        }
    };

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            if (BotService.live != BotService.this) return;
            refreshOverlayVisibility();
            main.postDelayed(this, running ? 750L : 950L);
        }
    };

    boolean isRunning() { return running; }
    boolean isOverlayVisible() { return overlay != null; }

    void arm() {
        userHidden = false;
        main.postDelayed(refreshTask, 200L);
    }

    float getLiftCells() {
        return prefs == null ? DragModel.DEFAULT_LIFT_CELLS : prefs.getFloat("lift_cells", DragModel.DEFAULT_LIFT_CELLS);
    }

    float getXScale() {
        return prefs == null ? DragModel.DEFAULT_X_SCALE : prefs.getFloat("x_scale", DragModel.DEFAULT_X_SCALE);
    }

    float getYScale() {
        return prefs == null ? DragModel.DEFAULT_Y_SCALE : prefs.getFloat("y_scale", DragModel.DEFAULT_Y_SCALE);
    }

    static void ensurePrefsV3(SharedPreferences p) {
        if (p != null && p.getInt("prefs_ver", 1) < 3) {
            p.edit()
                    .putInt("prefs_ver", 3)
                    .putFloat("lift_cells", DragModel.DEFAULT_LIFT_CELLS)
                    .putFloat("x_scale", DragModel.DEFAULT_X_SCALE)
                    .putFloat("y_scale", DragModel.DEFAULT_Y_SCALE)
                    .apply();
        }
    }

    @Override
    public void onServiceConnected() {
        super.onServiceConnected();
        live = this;
        wm = getSystemService(WindowManager.class);
        prefs = getSharedPreferences("blockblast_prefs", 0);
        ensurePrefsV3(prefs);
        main.removeCallbacks(poll);
        main.post(poll);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            if (event.getClassName() != null) {
                lastWindowCls = event.getClassName().toString();
            }
            main.removeCallbacks(refreshTask);
            main.postDelayed(refreshTask, 80L);
        }
    }

    private boolean isIgnoredSystemPkg(String pkg) {
        return pkg.isEmpty()
                || pkg.equals(getPackageName())
                || pkg.equals("com.android.systemui")
                || pkg.contains("inputmethod")
                || pkg.contains("keyboard")
                || pkg.contains("gboard");
    }

    String currentForegroundPkg() {
        KeyguardManager km = getSystemService(KeyguardManager.class);
        if (km != null && km.isKeyguardLocked()) return "__LOCKED__";
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root != null) {
                String p = ScreenActions.norm(root.getPackageName());
                root.recycle();
                if (!isIgnoredSystemPkg(p)) return p;
            }
            List<AccessibilityWindowInfo> wins = getWindows();
            try {
                for (AccessibilityWindowInfo w : wins) {
                    if (w.getType() == AccessibilityWindowInfo.TYPE_APPLICATION && w.isFocused()) {
                        AccessibilityNodeInfo r = w.getRoot();
                        if (r != null) {
                            String p = ScreenActions.norm(r.getPackageName());
                            r.recycle();
                            if (!isIgnoredSystemPkg(p)) return p;
                        }
                    }
                }
            } finally {
                for (AccessibilityWindowInfo w : wins) w.recycle();
            }
        } catch (Exception ignored) {}
        return "";
    }

    private boolean isTargetGame(String pkg) {
        return ScreenActions.isGamePkg(pkg);
    }

    private boolean isRecoverableAdRedirect(String pkg) {
        if (!running || scanOnly) return false;
        boolean autoAds = prefs == null || prefs.getBoolean("auto_ads", true);
        if (!autoAds || !ScreenActions.isAdRedirectPkg(pkg)) return false;
        return lastInGameMs > 0L && (SystemClock.uptimeMillis() - lastInGameMs) < 25000L;
    }

    private boolean isGameOrAdForeground(String pkg) {
        if (isTargetGame(pkg)) return true;
        boolean autoAds = prefs == null || prefs.getBoolean("auto_ads", true);
        if (autoAds && ScreenActions.isAdWindow(pkg)) return true;
        return isRecoverableAdRedirect(pkg);
    }

    private void refreshOverlayVisibility() {
        if (wm == null || live != this) return;
        boolean autoBar = prefs == null || prefs.getBoolean("auto_bar", true);
        String pkg = currentForegroundPkg();
        if (isGameOrAdForeground(pkg)) {
            if (!ScreenActions.isAdRedirectPkg(pkg)) lastInGameMs = SystemClock.uptimeMillis();
            absentSinceMs = 0L;
            if (autoBar && !userHidden && overlay == null) showOverlay();
            return;
        }
        if ("__LOCKED__".equals(pkg) || (!pkg.isEmpty() && !isGameOrAdForeground(pkg))) {
            long now = SystemClock.uptimeMillis();
            if (absentSinceMs == 0L) absentSinceMs = now;
            if (now - absentSinceMs >= 2600L) {
                if (running) stopBot("Đã rời game · " + movesDone + " nước");
                if (autoBar) {
                    hideOverlay();
                    userHidden = false;
                }
            }
        }
    }

    AccessibilityNodeInfo foregroundRoot() {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root != null && !getPackageName().equals(ScreenActions.norm(root.getPackageName()))) return root;
            if (root != null) root.recycle();
        } catch (Exception ignored) {}
        return null;
    }

    void showOverlay() {
        if (wm == null || overlay != null) return;
        overlay = new LinearLayout(this);
        overlay.setOrientation(LinearLayout.VERTICAL);
        int pad = MainActivity.dp(this, 5);
        overlay.setPadding(pad, pad, pad, pad);
        overlay.setBackground(MainActivity.shape(0xE8131B36, MainActivity.dp(this, 14)));

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER);

        btnPlay = makeBtn("CHƠI", 0xFF38BDF8, 0xFF0B132B, 66, v -> {
            if (!running) startBot(false);
            else stopBot("Đã dừng · " + movesDone + " nước");
        });
        if (running) {
            btnPlay.setText("DỪNG");
            btnPlay.setBackground(MainActivity.shape(0xFFF87171, MainActivity.dp(this, 9)));
        }
        row.addView(btnPlay);

        row.addView(makeBtn("QUÉT", 0xFFE2E8F0, 0xFF0B132B, 54, v -> {
            if (running) stopBot("Dừng để quét");
            startBot(true);
        }));

        row.addView(makeBtn("LƯU", 0xFF334155, 0xFFE2E8F0, 44, v -> captureDebugSnapshot()));

        Button close = makeBtn("×", 0xFF1E293B, 0xFFFFFFFF, 34, v -> {
            stopBot("Đã ẩn thanh nổi");
            userHidden = true;
            hideOverlay();
        });
        close.setTextSize(19f);
        row.addView(close);

        overlay.addView(row);

        txtStatus = new TextView(this);
        txtStatus.setTextSize(11f);
        txtStatus.setTextColor(0xFFFFFFFF);
        txtStatus.setGravity(Gravity.CENTER);
        txtStatus.setMaxLines(2);
        txtStatus.setPadding(0, MainActivity.dp(this, 3), 0, 0);
        txtStatus.setText(statusMsg);
        overlay.addView(txtStatus, new LinearLayout.LayoutParams(MainActivity.dp(this, 212), -2));

        overlayLp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                -3);
        overlayLp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        overlayLp.y = MainActivity.dp(this, 8);

        txtStatus.setOnTouchListener(new View.OnTouchListener() {
            private int startX, startY;
            private float touchX, touchY;
            @Override
            public boolean onTouch(View v, MotionEvent e) {
                if (overlayLp == null || overlay == null) return false;
                switch (e.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        startX = overlayLp.x;
                        startY = overlayLp.y;
                        touchX = e.getRawX();
                        touchY = e.getRawY();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        overlayLp.x = startX + Math.round(e.getRawX() - touchX);
                        overlayLp.y = startY + Math.round(e.getRawY() - touchY);
                        try { wm.updateViewLayout(overlay, overlayLp); } catch (RuntimeException ignored) {}
                        return true;
                }
                return false;
            }
        });

        try {
            wm.addView(overlay, overlayLp);
        } catch (RuntimeException e) {
            overlay = null; btnPlay = null; txtStatus = null;
        }
    }

    void hideOverlay() {
        if (overlay != null && wm != null) {
            try { wm.removeView(overlay); } catch (RuntimeException ignored) {}
        }
        overlay = null; btnPlay = null; txtStatus = null;
    }

    private Button makeBtn(String text, int bg, int fg, int widthDp, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(fg);
        b.setTextSize(12f);
        b.setAllCaps(false);
        b.setMinWidth(0); b.setMinHeight(0);
        b.setMinimumWidth(0); b.setMinimumHeight(0);
        b.setPadding(0, 0, 0, 0);
        b.setStateListAnimator(null);
        b.setBackground(MainActivity.shape(bg, MainActivity.dp(this, 9)));
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MainActivity.dp(this, widthDp), MainActivity.dp(this, 34));
        lp.setMargins(MainActivity.dp(this, 2), 0, MainActivity.dp(this, 2), 0);
        b.setLayoutParams(lp);
        return b;
    }

    void status(String msg) {
        if (!msg.equals(statusMsg)) logEvent(msg);
        statusMsg = msg;
        if (txtStatus != null) txtStatus.setText(msg);
    }

    void startBot(boolean scan) {
        String pkg = currentForegroundPkg();
        if ("__LOCKED__".equals(pkg)) {
            status("Hãy mở khóa màn hình");
            return;
        }
        epoch++;
        running = true;
        scanOnly = scan;
        lastStable = null;
        lastActed = null;
        lastPiece = null;
        lockedBoardRect = null;
        candidateBoardRect = null;
        sameStateRetries = 0;
        liftIdx = 0;
        movesDone = 0;
        comboStreak = 0;
        movesWithoutClear = 0;
        missingFrames = 0;
        awayCount = 0;
        adRedirectRetries = 0;
        lastInGameMs = SystemClock.uptimeMillis();
        if (btnPlay != null) {
            btnPlay.setText("DỪNG");
            btnPlay.setBackground(MainActivity.shape(0xFFF87171, MainActivity.dp(this, 9)));
        }
        status(scan ? "Đang quét bàn 8×8…" : "Đang tìm nước tối ưu…");
        schedule(45);
    }

    void stopBot(String msg) {
        epoch++;
        running = false;
        scanOnly = false;
        lastStable = null;
        lastActed = null;
        lastPiece = null;
        lockedBoardRect = null;
        candidateBoardRect = null;
        comboStreak = 0;
        movesWithoutClear = 0;
        awayCount = 0;
        adRedirectRetries = 0;
        main.removeCallbacks(tick);
        main.removeCallbacks(watchdog);
        pixelBuf = null;
        if (btnPlay != null) {
            btnPlay.setText("CHƠI");
            btnPlay.setBackground(MainActivity.shape(0xFF38BDF8, MainActivity.dp(this, 9)));
        }
        status(msg);
        if (prefs != null) prefs.edit().putString("last", msg).apply();
    }

    private void schedule(int delayMs) {
        if (!running) return;
        main.removeCallbacks(watchdog);
        main.removeCallbacks(tick);
        long wait = Math.max(delayMs, nextShotMs - SystemClock.uptimeMillis());
        main.postDelayed(tick, wait);
    }

    private boolean isActive(int token) {
        return running && token == epoch && live == this;
    }

    private void captureFrame() {
        if (!running) return;
        final int token = epoch;
        String curPkg = currentForegroundPkg();
        if ("__LOCKED__".equals(curPkg)) {
            stopBot("Màn hình khóa · " + movesDone + " nước");
            return;
        }
        if (isRecoverableAdRedirect(curPkg)) {
            adRedirectRetries++;
            if (adRedirectRetries == 1) {
                status("Quay lại game từ quảng cáo…");
                performGlobalAction(GLOBAL_ACTION_BACK);
                schedule(850);
                return;
            } else if (adRedirectRetries <= 6) {
                status("Mở lại Block Blast…");
                try {
                    Intent launch = getPackageManager().getLaunchIntentForPackage(resolveInstalledGamePkg(this));
                    if (launch != null) {
                        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
                        startActivity(launch);
                    }
                } catch (Exception ignored) {}
                schedule(1000);
                return;
            }
            stopBot("Đã rời game · " + movesDone + " nước");
            return;
        }
        if (!curPkg.isEmpty() && !isGameOrAdForeground(curPkg)) {
            awayCount++;
            if (awayCount >= 4) {
                stopBot("Đã rời game · " + movesDone + " nước");
                return;
            }
            schedule(600);
            return;
        }
        awayCount = 0;
        adRedirectRetries = 0;
        if (!curPkg.isEmpty()) lastInGameMs = SystemClock.uptimeMillis();

        main.removeCallbacks(watchdog);
        main.postDelayed(watchdog, 8000L);
        nextShotMs = SystemClock.uptimeMillis() + 340L;
        try {
            takeScreenshot(0, getMainExecutor(), new AccessibilityService.TakeScreenshotCallback() {
                @Override
                public void onSuccess(AccessibilityService.ScreenshotResult result) {
                    if (!isActive(token)) {
                        result.getHardwareBuffer().close();
                        return;
                    }
                    try {
                        worker.execute(() -> processScreenshot(result, token));
                    } catch (RejectedExecutionException e) {
                        result.getHardwareBuffer().close();
                    }
                }

                @Override
                public void onFailure(int errorCode) {
                    if (!isActive(token)) return;
                    if (errorCode == 3) schedule(480);
                    else if (scanOnly) stopBot("Không chụp được màn hình");
                    else schedule(650);
                }
            });
        } catch (RuntimeException e) {
            stopBot("Thiếu quyền chụp màn hình");
        }
    }

    private void processScreenshot(AccessibilityService.ScreenshotResult result, int token) {
        Bitmap hw = null;
        Bitmap copy = null;
        try (HardwareBuffer hb = result.getHardwareBuffer()) {
            hw = Bitmap.wrapHardwareBuffer(hb, result.getColorSpace());
            if (hw == null) throw new IllegalStateException();
            copy = hw.copy(Bitmap.Config.ARGB_8888, false);
            if (copy == null) throw new IllegalStateException();

            int w = copy.getWidth(), h = copy.getHeight();
            int[] buf = pixelBuf;
            if (buf == null || buf.length != w * h) {
                buf = new int[w * h];
                pixelBuf = buf;
            }
            copy.getPixels(buf, 0, w, 0, 0, w, h);

            long t0 = SystemClock.elapsedRealtimeNanos();
            BoardReader.Pixels px = new BoardReader.Pixels(buf, w, h);
            BoardReader.State state = BoardReader.read(px, lockedBoardRect);
            long t1 = SystemClock.elapsedRealtimeNanos();
            BlockSolver.Move best = (state != null) ? BlockSolver.solve(state, comboStreak) : null;
            long t2 = SystemClock.elapsedRealtimeNanos();

            boolean autoAds = prefs == null || prefs.getBoolean("auto_ads", true);
            ScreenActions.Target visualAd = (state == null && !scanOnly && autoAds)
                    ? ScreenActions.findCornerCloseX(px) : null;
            long readMs = (t1 - t0) / 1_000_000L;
            long solveMs = (t2 - t1) / 1_000_000L;
            if (readMs + solveMs > 100L) {
                logEvent("PERF slow: read=" + readMs + "ms solve=" + solveMs + "ms");
            }
            Arrays.fill(buf, 0);

            main.post(() -> {
                if (isActive(token)) {
                    onAnalysisResult(state, best, visualAd, w, h, token);
                }
            });
        } catch (Exception | OutOfMemoryError e) {
            pixelBuf = null;
            main.post(() -> {
                if (isActive(token)) {
                    if (scanOnly) stopBot("Lỗi đọc màn hình");
                    else schedule(650);
                }
            });
        } finally {
            if (copy != null) copy.recycle();
            if (hw != null) hw.recycle();
        }
    }

    private void onAnalysisResult(BoardReader.State state, BlockSolver.Move move,
                                  ScreenActions.Target visualAd, int w, int h, int token) {
        if (state == null) {
            lastStable = null;
            lastActed = null;
            if (scanOnly) {
                stopBot("Chưa thấy bàn 8×8");
                return;
            }
            missingFrames++;
            boolean autoAds = prefs == null || prefs.getBoolean("auto_ads", true);
            boolean autoReplay = prefs == null || prefs.getBoolean("auto_replay", true);
            if (autoAds && missingFrames >= 2
                    && ScreenActions.isGameSecondaryActivity(lastWindowCls)
                    && SystemClock.uptimeMillis() - lastActionTapMs > 1400L) {
                lastActionTapMs = SystemClock.uptimeMillis();
                status("Thoát màn phụ sự kiện…");
                performGlobalAction(GLOBAL_ACTION_BACK);
                schedule(850);
                return;
            }
            if ((autoAds || autoReplay) && missingFrames >= 2 && SystemClock.uptimeMillis() - lastActionTapMs > 1400L) {
                ScreenActions.Target target = null;
                AccessibilityNodeInfo root = foregroundRoot();
                if (root != null) {
                    try {
                        target = ScreenActions.findNodeTarget(root, GAME_PKG, w, h, autoAds, autoReplay);
                    } finally {
                        root.recycle();
                    }
                }
                if (target == null) target = visualAd;
                if (target != null && !overlayContains(target.x, target.y)) {
                    lastActionTapMs = SystemClock.uptimeMillis();
                    status(target.kind == ScreenActions.KIND_AD_CLOSE
                            ? "Đóng quảng cáo (" + target.label + ")"
                            : "Bấm " + target.label);
                    dispatchTap(target.x, target.y, token, 950);
                    return;
                }
            }
            status("Chờ bàn cờ…");
            schedule(420);
            return;
        }

        missingFrames = 0;

        // Lock exact 8x8 board geometry after 2 consecutive consistent square detections
        if (lockedBoardRect == null) {
            int bw = state.boardRight - state.boardLeft + 1;
            int bh = state.boardBottom - state.boardTop + 1;
            if (Math.abs(bw - bh) <= 14) {
                int[] curRect = {state.boardLeft, state.boardTop, state.boardRight, state.boardBottom, w, h};
                if (candidateBoardRect != null
                        && candidateBoardRect[4] == w && candidateBoardRect[5] == h
                        && Math.abs(curRect[0] - candidateBoardRect[0]) <= 10
                        && Math.abs(curRect[1] - candidateBoardRect[1]) <= 10
                        && Math.abs(curRect[2] - candidateBoardRect[2]) <= 10
                        && Math.abs(curRect[3] - candidateBoardRect[3]) <= 10) {
                    lockedBoardRect = curRect;
                    logEvent("Khóa khung bàn 8×8: (" + curRect[0] + "," + curRect[1] + ")-(" + curRect[2] + "," + curRect[3] + ")");
                } else {
                    candidateBoardRect = curRect;
                }
            }
        }

        if (scanOnly) {
            if (move == null) {
                stopBot("Bàn " + state.filledCount + "/64 · " + state.pieces.length + " khối · Hết nước");
            } else {
                stopBot("Bàn " + state.filledCount + "/64 · " + state.pieces.length + " khối → #"
                        + (move.pieceIdx + 1) + " (" + (move.row + 1) + "," + (move.col + 1) + ")");
            }
            return;
        }

        if (move == null) {
            status("Hết nước đi · Chờ Game Over…");
            schedule(700);
            return;
        }

        // Closed-loop 2D auto-calibration: verify exact landing (row, col) after board changes!
        if (lastActed != null && !state.sameBoard(lastActed)) {
            if (lastLinesCleared > 0) {
                comboStreak++;
                movesWithoutClear = 0;
            } else {
                movesWithoutClear++;
                if (movesWithoutClear >= 3) comboStreak = 0;
            }
            if (sameStateRetries > 0 && prefs != null) {
                prefs.edit()
                        .putFloat("lift_cells", activeLift)
                        .putFloat("x_scale", activeXScale)
                        .putFloat("y_scale", activeYScale)
                        .apply();
                logEvent("Khóa thông số 2D: nâng=" + activeLift
                        + " X=" + Math.round(activeXScale * 100) + "% Y=" + Math.round(activeYScale * 100) + "%");
            } else if (lastPiece != null && lastLinesCleared == 0 && prefs != null) {
                DragModel.Calibration cal = DragModel.refineFromLanding(
                        lastActed, state.boardMask, lastPiece,
                        lastMoveRow, lastMoveCol, activeLift, activeXScale, activeYScale);
                if (cal.adjusted) {
                    prefs.edit()
                            .putFloat("lift_cells", cal.liftCells)
                            .putFloat("x_scale", cal.xScale)
                            .putFloat("y_scale", cal.yScale)
                            .apply();
                    logEvent("Tự hiệu chỉnh 2D: rơi (" + (cal.actualRow + 1) + "," + (cal.actualCol + 1)
                            + ") ≠ (" + (lastMoveRow + 1) + "," + (lastMoveCol + 1)
                            + ") → nâng=" + cal.liftCells
                            + " X=" + Math.round(cal.xScale * 100) + "% Y=" + Math.round(cal.yScale * 100) + "%");
                }
            }
            lastActed = null;
            lastPiece = null;
            sameStateRetries = 0;
        }

        int speed = prefs == null ? SPEED_SMART : prefs.getInt("speed", SPEED_SMART);
        if (speed != SPEED_TURBO && !state.sameBoard(lastStable)) {
            lastStable = state;
            status("Đọc " + state.filledCount + "/64 ô · " + state.pieces.length + " khối");
            schedule(speed == SPEED_SMART ? 160 : 260);
            return;
        }

        float liftCells = getLiftCells();
        float xScale = getXScale();
        float yScale = getYScale();
        if (lastActed != null && state.sameBoard(lastActed)) {
            sameStateRetries++;
            float[] cand = DragModel.SNAPBACK_CANDIDATES[liftIdx % DragModel.SNAPBACK_CANDIDATES.length];
            liftIdx = (liftIdx + 1) % DragModel.SNAPBACK_CANDIDATES.length;
            liftCells = cand[0];
            xScale = cand[1];
            yScale = cand[2];
            status("Tự cân chỉnh (" + liftCells + " · " + Math.round(xScale * 100) + "%/" + Math.round(yScale * 100) + "%)…");
        } else {
            lastActed = state;
            sameStateRetries = 0;
        }

        BoardReader.Piece p = state.pieces[move.pieceIdx];
        activeLift = liftCells;
        activeXScale = xScale;
        activeYScale = yScale;
        lastPiece = p;
        lastMoveRow = move.row;
        lastMoveCol = move.col;
        lastLinesCleared = move.linesCleared;

        int baseDragMs = (speed == SPEED_TURBO) ? 440 : (speed == SPEED_SAFE ? 880 : 620);
        int holdMs = (speed == SPEED_TURBO) ? 55 : 95;
        DragModel.Plan plan = DragModel.compute(state, p, move.row, move.col,
                liftCells, xScale, yScale, baseDragMs, holdMs, w, h);
        lastStable = null;

        movesDone++;
        String clearTag = move.linesCleared > 0 ? (" · Xóa " + move.linesCleared + " hàng!") : "";
        status("Đặt #" + (move.pieceIdx + 1) + " → (" + (move.row + 1) + "," + (move.col + 1) + ")" + clearTag);

        int settleMs = move.linesCleared > 0
                ? (speed == SPEED_TURBO ? 680 : 1050)
                : (speed == SPEED_TURBO ? 380 : 560);
        dispatchDrag(plan, token, settleMs);
    }

    private void dispatchDrag(DragModel.Plan plan, int token, int afterDelayMs) {
        if (overlayContains(plan.startX, plan.startY)) {
            status("Hãy kéo thanh nổi lên trên");
            schedule(600);
            return;
        }
        Path movePath = new Path();
        movePath.moveTo(plan.startX, plan.startY);
        movePath.lineTo(plan.dstX, plan.dstY);
        final GestureDescription.StrokeDescription moveStroke =
                new GestureDescription.StrokeDescription(movePath, 0L, plan.moveMs, plan.holdMs > 0);
        GestureDescription.Builder b = new GestureDescription.Builder();
        b.addStroke(moveStroke);
        dispatchGesture(b.build(), new AccessibilityService.GestureResultCallback() {
            @Override
            public void onCompleted(GestureDescription gestureDescription) {
                if (!isActive(token)) return;
                if (plan.holdMs <= 0) {
                    schedule(afterDelayMs);
                    return;
                }
                // Brief stationary dwell at target so Cocos2d-x snaps ghost preview with zero inertia overshoot
                Path holdPath = new Path();
                holdPath.moveTo(plan.dstX, plan.dstY);
                holdPath.lineTo(plan.dstX, plan.dstY + 0.5f);
                GestureDescription.Builder hb = new GestureDescription.Builder();
                hb.addStroke(moveStroke.continueStroke(holdPath, 0L, plan.holdMs, false));
                dispatchGesture(hb.build(), new AccessibilityService.GestureResultCallback() {
                    @Override
                    public void onCompleted(GestureDescription gd) {
                        if (isActive(token)) schedule(afterDelayMs);
                    }

                    @Override
                    public void onCancelled(GestureDescription gd) {
                        if (isActive(token)) schedule(480);
                    }
                }, main);
            }

            @Override
            public void onCancelled(GestureDescription gestureDescription) {
                if (isActive(token)) schedule(480);
            }
        }, main);
    }

    private void dispatchTap(int x, int y, int token, int afterDelayMs) {
        Path p = new Path();
        p.moveTo(x, y);
        GestureDescription.Builder b = new GestureDescription.Builder();
        b.addStroke(new GestureDescription.StrokeDescription(p, 0L, 45L));
        dispatchGesture(b.build(), new AccessibilityService.GestureResultCallback() {
            @Override
            public void onCompleted(GestureDescription gestureDescription) {
                if (isActive(token)) schedule(afterDelayMs);
            }

            @Override
            public void onCancelled(GestureDescription gestureDescription) {
                if (isActive(token)) schedule(550);
            }
        }, main);
    }

    private void captureDebugSnapshot() {
        status("Đang lưu ảnh Debug…");
        try {
            takeScreenshot(0, getMainExecutor(), new AccessibilityService.TakeScreenshotCallback() {
                @Override
                public void onSuccess(AccessibilityService.ScreenshotResult result) {
                    try {
                        worker.execute(() -> {
                            Bitmap hw = null, copy = null;
                            try (HardwareBuffer hb = result.getHardwareBuffer()) {
                                hw = Bitmap.wrapHardwareBuffer(hb, result.getColorSpace());
                                if (hw == null) throw new IllegalStateException();
                                copy = hw.copy(Bitmap.Config.ARGB_8888, false);
                                if (copy == null) throw new IllegalStateException();
                                String fname = "bb_debug_" + (System.currentTimeMillis() / 1000L) + ".png";
                                ContentValues cv = new ContentValues();
                                cv.put(MediaStore.Images.Media.DISPLAY_NAME, fname);
                                cv.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
                                cv.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/BlockBlastDebug");
                                Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
                                if (uri != null) {
                                    try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                                        if (os != null) copy.compress(Bitmap.CompressFormat.PNG, 100, os);
                                    }
                                    main.post(() -> status("Đã lưu: Pictures/BlockBlastDebug"));
                                } else {
                                    main.post(() -> status("Không lưu được ảnh Debug"));
                                }
                            } catch (Exception e) {
                                main.post(() -> status("Lỗi lưu ảnh Debug"));
                            } finally {
                                if (copy != null) copy.recycle();
                                if (hw != null) hw.recycle();
                            }
                        });
                    } catch (RejectedExecutionException e) {
                        result.getHardwareBuffer().close();
                    }
                }

                @Override
                public void onFailure(int errorCode) {
                    status("Chụp ảnh Debug thất bại");
                }
            });
        } catch (RuntimeException e) {
            status("Thiếu quyền chụp màn hình");
        }
    }

    private boolean overlayContains(int x, int y) {
        if (overlay == null) return false;
        int[] loc = new int[2];
        overlay.getLocationOnScreen(loc);
        return x >= loc[0] && x < loc[0] + overlay.getWidth()
                && y >= loc[1] && y < loc[1] + overlay.getHeight();
    }

    @Override
    public void onInterrupt() { stopBot("Trợ năng bị ngắt"); }

    @Override
    public void onDestroy() {
        stopBot("Đã tắt trợ năng");
        hideOverlay();
        main.removeCallbacksAndMessages(null);
        worker.shutdown();
        if (live == this) live = null;
        super.onDestroy();
    }
}
