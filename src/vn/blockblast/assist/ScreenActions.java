package vn.blockblast.assist;

import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.Locale;

/**
 * Safe Popup / Ad / Redirect handler for Block Blast! (com.block.juggle):
 * - Closes corner 'X' on interstitial ads
 * - Auto-recovers from Google Play / browser ad redirects
 * - Optionally taps Replay / Play Again / No Thanks on Game Over
 * - Strictly forbids Install / Cài đặt / Download / Google Play / Shop
 */
final class ScreenActions {
    static final int KIND_REPLAY = 1;
    static final int KIND_AD_CLOSE = 2;

    static final class Target {
        final int x, y, kind;
        final String label;

        Target(int x, int y, int kind, String label) {
            this.x = x;
            this.y = y;
            this.kind = kind;
            this.label = label;
        }
    }

    static String norm(CharSequence cs) {
        return cs == null ? "" : cs.toString().trim().toLowerCase(Locale.ROOT).replace((char) 160, ' ').replaceAll("\\s+", " ");
    }

    static boolean isAdWindow(String pkgOrCls) {
        String s = norm(pkgOrCls);
        return s.endsWith(".adactivity")
                || s.contains("interstitial")
                || s.contains("rewarded")
                || s.startsWith("com.applovin.")
                || s.startsWith("com.google.android.gms.ads.")
                || s.startsWith("com.unity3d.ads.")
                || s.startsWith("com.bytedance.")
                || s.startsWith("com.mbridge.")
                || s.startsWith("com.vungle.")
                || s.startsWith("com.ironsource.")
                || s.startsWith("com.inmobi.")
                || s.startsWith("com.moloco.")
                || s.startsWith("com.fyber.")
                || s.startsWith("com.pangle.")
                || s.startsWith("sg.bigo.ads.")
                || s.startsWith("com.amazon.aps.")
                || s.startsWith("com.amazon.device.ads.")
                || s.startsWith("com.facebook.ads.")
                || s.startsWith("com.hs.adx.")
                || s.startsWith("org.cocos2dx.javascript.fillad.");
    }

    static boolean isGamePkg(String pkg) {
        String s = norm(pkg);
        return s.equals("com.blockblast.lite")
                || s.equals("com.block.juggle")
                || s.contains("blockblast")
                || s.contains("block.juggle");
    }

    /** Secondary in-game web/event/settings activities from com.blockblast.lite that can be exited with BACK. */
    static boolean isGameSecondaryActivity(String cls) {
        String s = norm(cls);
        return s.startsWith("org.cocos2dx.javascript.h5.")
                || s.startsWith("org.cocos2dx.javascript.floating.")
                || s.startsWith("org.cocos2dx.javascript.season.")
                || s.equals("org.cocos2dx.javascript.moresettingactivity")
                || s.equals("org.cocos2dx.javascript.jfeedbackactivity");
    }

    static boolean isAdRedirectPkg(String pkg) {
        String s = norm(pkg);
        return s.equals("com.android.vending")
                || s.equals("com.android.chrome")
                || s.equals("com.sec.android.app.sbrowser")
                || s.equals("com.android.browser")
                || s.equals("org.mozilla.firefox")
                || s.equals("com.microsoft.emmx")
                || s.equals("com.opera.browser")
                || s.equals("com.mi.globalbrowser")
                || s.equals("com.heytap.browser")
                || s.equals("com.vivo.browser");
    }

    static boolean isForbidden(String s) {
        return norm(s).matches(".*(install|download|cài đặt|tải xuống|watch|quảng cáo|shop|store|buy|mua|learn more|google play|revive|hồi sinh).*");
    }

    static boolean isAdCloseLabel(String s) {
        return s.equals("skip") || s.equals("skip ad") || s.equals("close") || s.equals("close ad")
                || s.equals("bỏ qua") || s.equals("đóng") || s.equals("x") || s.equals("×") || s.equals("✕")
                || s.equals("no thanks") || s.equals("không cảm ơn");
    }

    static boolean isReplayLabel(String s) {
        return s.equals("replay") || s.equals("play again") || s.equals("try again")
                || s.equals("chơi lại") || s.equals("thử lại") || s.equals("classic");
    }

    static Target findNodeTarget(AccessibilityNodeInfo root, String expectedPkg, int w, int h,
                                 boolean allowAds, boolean allowReplay) {
        if (root == null) return null;
        int[] visited = {0};
        if (allowAds) {
            Target ad = search(root, null, w, h, 0, visited, true);
            if (ad != null) return ad;
        }
        if (allowReplay) {
            visited[0] = 0;
            return search(root, expectedPkg, w, h, 0, visited, false);
        }
        return null;
    }

    private static Target search(AccessibilityNodeInfo node, String expectedPkg, int w, int h,
                                 int depth, int[] visited, boolean forAd) {
        if (node == null || depth > 14 || visited[0] > 160) return null;
        visited[0]++;
        if (expectedPkg != null) {
            String np = norm(node.getPackageName());
            if (!expectedPkg.equals(np) && !isGamePkg(np)) return null;
        }
        if (node.isVisibleToUser() && node.isEnabled()) {
            String text = norm(node.getText());
            String desc = norm(node.getContentDescription());
            if (!isForbidden(text) && !isForbidden(desc)) {
                Rect r = new Rect();
                node.getBoundsInScreen(r);
                if (!r.isEmpty()) {
                    if (forAd && (isAdCloseLabel(text) || isAdCloseLabel(desc))
                            && r.centerY() < h * 0.24f && (r.centerX() < w * 0.25f || r.centerX() > w * 0.75f)) {
                        return new Target(r.centerX(), r.centerY(), KIND_AD_CLOSE, text.isEmpty() ? desc : text);
                    }
                    if (!forAd && (isReplayLabel(text) || isReplayLabel(desc))
                            && r.centerY() > h * 0.45f && r.centerY() < h * 0.88f) {
                        return new Target(r.centerX(), r.centerY(), KIND_REPLAY, text.isEmpty() ? desc : text);
                    }
                }
            }
        }
        int cnt = Math.min(node.getChildCount(), 50);
        for (int i = 0; i < cnt && visited[0] <= 160; i++) {
            AccessibilityNodeInfo ch = node.getChild(i);
            if (ch != null) {
                try {
                    Target t = search(ch, expectedPkg, w, h, depth + 1, visited, forAd);
                    if (t != null) return t;
                } finally {
                    ch.recycle();
                }
            }
        }
        return null;
    }

    static Target findCornerCloseX(BoardReader.Pixels px) {
        int w = px.w, h = px.h;
        int yStart = (int) (h * 0.015f);
        int yEnd = (int) (h * 0.20f);
        int[][] zones = {{(int) (w * 0.81f), (int) (w * 0.99f)}, {(int) (w * 0.01f), (int) (w * 0.19f)}};
        for (int[] z : zones) {
            Target t = scanZoneForX(px, z[0], yStart, z[1], yEnd, true);
            if (t != null) return t;
            t = scanZoneForX(px, z[0], yStart, z[1], yEnd, false);
            if (t != null) return t;
        }
        return null;
    }

    private static Target scanZoneForX(BoardReader.Pixels px, int x0, int y0, int x1, int y1, boolean bright) {
        int w = px.w, zw = x1 - x0, zh = y1 - y0;
        if (zw < 20 || zh < 20) return null;
        boolean[] mask = new boolean[zw * zh];
        for (int y = 0; y < zh; y++) {
            int row = (y0 + y) * w, mRow = y * zw;
            for (int x = 0; x < zw; x++) {
                int rgb = px.data[row + x0 + x];
                int r = (rgb >> 16) & 255, g = (rgb >> 8) & 255, b = rgb & 255;
                int lum = r * 3 + g * 6 + b;
                mask[mRow + x] = bright ? (lum > 1750 && Math.min(r, Math.min(g, b)) > 150) : (lum < 750);
            }
        }
        boolean[] vis = new boolean[zw * zh];
        int[] q = new int[zw * zh];
        int minSz = Math.max(12, Math.min(px.w, px.h) / 55);
        int maxSz = Math.min(px.w, px.h) / 11;
        for (int i = 0; i < mask.length; i++) {
            if (!mask[i] || vis[i]) continue;
            int head = 0, tail = 0;
            q[tail++] = i;
            vis[i] = true;
            int minX = i % zw, maxX = minX, minY = i / zw, maxY = minY;
            while (head < tail) {
                int p = q[head++];
                int x = p % zw, y = p / zw;
                if (x < minX) minX = x;
                if (x > maxX) maxX = x;
                if (y < minY) minY = y;
                if (y > maxY) maxY = y;
                for (int dy = -1; dy <= 1; dy++) {
                    int ny = y + dy;
                    if (ny < 0 || ny >= zh) continue;
                    for (int dx = -1; dx <= 1; dx++) {
                        int nx = x + dx;
                        if (nx < 0 || nx >= zw) continue;
                        int np = ny * zw + nx;
                        if (mask[np] && !vis[np]) { vis[np] = true; q[tail++] = np; }
                    }
                }
            }
            int bw = maxX - minX + 1, bh = maxY - minY + 1;
            if (bw < minSz || bh < minSz || bw > maxSz || bh > maxSz) continue;
            if (bw < bh * 0.78f || bw > bh * 1.28f) continue;
            float area = bw * bh;
            if (tail < area * 0.14f || tail > area * 0.62f) continue;
            int onDiag = 0, d1Mask = 0, d2Mask = 0, center = 0;
            for (int k = 0; k < tail; k++) {
                float fx = ((q[k] % zw) - minX + 0.5f) / bw;
                float fy = ((q[k] / zw) - minY + 0.5f) / bh;
                float d1 = Math.abs(fx - fy);
                float d2 = Math.abs(fx + fy - 1.0f);
                if (Math.min(d1, d2) < 0.22f) onDiag++;
                int bin = Math.min(9, (int) (fx * 10f));
                if (d1 < 0.13f) d1Mask |= (1 << bin);
                if (d2 < 0.13f) d2Mask |= (1 << bin);
                if (Math.abs(fx - 0.5f) < 0.15f && Math.abs(fy - 0.5f) < 0.15f) center++;
            }
            if (onDiag >= tail * 0.88f && Integer.bitCount(d1Mask) >= 8 && Integer.bitCount(d2Mask) >= 8 && center >= 1) {
                return new Target(x0 + (minX + maxX) / 2, y0 + (minY + maxY) / 2, KIND_AD_CLOSE, "×");
            }
        }
        return null;
    }
}
