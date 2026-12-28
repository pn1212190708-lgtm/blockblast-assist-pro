package vn.blockblast.assist;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {
    private static final int BG = 0xFFF1F5F9;
    private static final int CARD = 0xFFFFFFFF;
    private static final int INK = 0xFF0F172A;
    private static final int SUB = 0xFF475569;
    private static final int ACCENT = 0xFF38BDF8;
    private static final int WHITE = 0xFFFFFFFF;

    private SharedPreferences prefs;
    private TextView txtState;
    private TextView txtLift;
    private TextView txtXScale;
    private TextView txtYScale;
    private Button btnPrimary;
    private Button[] speedBtns;

    static int dp(Context ctx, int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    static GradientDrawable shape(int color, int radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radiusPx);
        return d;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("blockblast_prefs", 0);
        BotService.ensurePrefsV3(prefs);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(this, 16);
        root.setPadding(pad, dp(this, 24), pad, dp(this, 28));
        scroll.addView(root);

        // Hero card
        LinearLayout hero = card(root, INK, 0);
        text(hero, "BLOCKBLAST ASSIST   /   2.2 PRO MAX (MỌI THEME)", 12, ACCENT, true, 0).setLetterSpacing(0.08f);
        text(hero, "Block Blast! Auto-Solver 8×8", 22, WHITE, true, 6);
        txtState = text(hero, "", 13, 0xFFCBD5E1, false, 4);

        btnPrimary = actionBtn(hero, "BẬT TRỢ NĂNG", ACCENT, INK, 14, v -> {
            if (BotService.live == null) {
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            } else {
                BotService.live.arm();
                String pkg = BotService.resolveInstalledGamePkg(this);
                Intent launch = getPackageManager().getLaunchIntentForPackage(pkg);
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(launch);
                } else {
                    Toast.makeText(this, "Chưa cài Block Blast! / Block Blast Lite", Toast.LENGTH_SHORT).show();
                }
            }
        });

        // Speed selector
        LinearLayout speedCard = card(root, CARD, 12);
        text(speedCard, "Tốc độ kéo thả khối", 15, INK, true, 0);
        LinearLayout spRow = new LinearLayout(this);
        spRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
        rlp.topMargin = dp(this, 10);
        spRow.setLayoutParams(rlp);
        String[] labels = {"Chuẩn", "Nhanh", "Chậm"};
        speedBtns = new Button[3];
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            Button b = new Button(this);
            b.setText(labels[i]);
            b.setAllCaps(false);
            b.setTextSize(13f);
            b.setStateListAnimator(null);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, dp(this, 38), 1f);
            if (i > 0) blp.leftMargin = dp(this, 6);
            b.setLayoutParams(blp);
            b.setOnClickListener(v -> {
                prefs.edit().putInt("speed", idx).apply();
                refreshUi();
            });
            spRow.addView(b);
            speedBtns[i] = b;
        }
        speedCard.addView(spRow);

        // Drag calibration card (Lift + 2D X/Y Scale with closed-loop auto-calibration)
        LinearLayout liftCard = card(root, CARD, 12);
        text(liftCard, "Cân chỉnh kéo thả 2D (Auto-Calibrate)", 15, INK, true, 0);
        txtLift = text(liftCard, "", 13, SUB, false, 4);
        LinearLayout lRow = new LinearLayout(this);
        lRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(-1, -2);
        llp.topMargin = dp(this, 6);
        lRow.setLayoutParams(llp);
        lRow.addView(smallBtn("- 0.1 ô", 0xFFE2E8F0, INK, v -> adjustLift(-0.10f)));
        lRow.addView(smallBtn("Chuẩn (1.7)", 0xFFE2E8F0, INK, v -> {
            prefs.edit().putFloat("lift_cells", DragModel.DEFAULT_LIFT_CELLS).apply();
            refreshUi();
        }));
        lRow.addView(smallBtn("+ 0.1 ô", 0xFFE2E8F0, INK, v -> adjustLift(0.10f)));
        liftCard.addView(lRow);

        txtXScale = text(liftCard, "", 13, SUB, false, 10);
        LinearLayout xRow = new LinearLayout(this);
        xRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams xlp = new LinearLayout.LayoutParams(-1, -2);
        xlp.topMargin = dp(this, 6);
        xRow.setLayoutParams(xlp);
        xRow.addView(smallBtn("- 2%", 0xFFE2E8F0, INK, v -> adjustXScale(-0.02f)));
        xRow.addView(smallBtn("Chuẩn (70%)", 0xFFE2E8F0, INK, v -> {
            prefs.edit().putFloat("x_scale", DragModel.DEFAULT_X_SCALE).apply();
            refreshUi();
        }));
        xRow.addView(smallBtn("+ 2%", 0xFFE2E8F0, INK, v -> adjustXScale(0.02f)));
        liftCard.addView(xRow);

        txtYScale = text(liftCard, "", 13, SUB, false, 10);
        LinearLayout sRow = new LinearLayout(this);
        sRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.topMargin = dp(this, 6);
        sRow.setLayoutParams(slp);
        sRow.addView(smallBtn("- 2%", 0xFFE2E8F0, INK, v -> adjustYScale(-0.02f)));
        sRow.addView(smallBtn("Chuẩn (66%)", 0xFFE2E8F0, INK, v -> {
            prefs.edit().putFloat("y_scale", DragModel.DEFAULT_Y_SCALE).apply();
            refreshUi();
        }));
        sRow.addView(smallBtn("+ 2%", 0xFFE2E8F0, INK, v -> adjustYScale(0.02f)));
        liftCard.addView(sRow);

        // Switches
        LinearLayout optCard = card(root, CARD, 12);
        text(optCard, "Tự động hóa", 15, INK, true, 0);
        addSwitch(optCard, "Tự hiện thanh nổi khi mở Block Blast", "auto_bar", true);
        addSwitch(optCard, "Tự đóng quảng cáo & quay lại từ CH Play", "auto_ads", true);
        addSwitch(optCard, "Tự bấm Chơi lại khi Game Over", "auto_replay", true);

        // Diagnostic card
        LinearLayout diagCard = card(root, CARD, 12);
        text(diagCard, "Chẩn đoán Spec-Kit (Golden Dataset)", 15, INK, true, 0);
        text(diagCard, "Nếu gặp lỗi, bấm nút LƯU trên thanh nổi để lưu ảnh gốc PNG vào Pictures/BlockBlastDebug.", 12, SUB, false, 4);
        actionBtn(diagCard, "SAO CHÉP NHẬT KÝ LỖI", 0xFFE2E8F0, INK, 10, v -> {
            String logs = BotService.live == null ? "Trợ năng chưa chạy" : BotService.live.dumpLogs();
            ClipboardManager cm = getSystemService(ClipboardManager.class);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("blockblast_logs", logs));
                Toast.makeText(this, "Đã sao chép nhật ký lỗi!", Toast.LENGTH_SHORT).show();
            }
        });

        setContentView(scroll);
    }

    private void adjustLift(float delta) {
        float cur = prefs.getFloat("lift_cells", DragModel.DEFAULT_LIFT_CELLS);
        prefs.edit().putFloat("lift_cells", DragModel.clampLift(cur + delta)).apply();
        refreshUi();
    }

    private void adjustXScale(float delta) {
        float cur = prefs.getFloat("x_scale", DragModel.DEFAULT_X_SCALE);
        prefs.edit().putFloat("x_scale", DragModel.clampScale(cur + delta)).apply();
        refreshUi();
    }

    private void adjustYScale(float delta) {
        float cur = prefs.getFloat("y_scale", DragModel.DEFAULT_Y_SCALE);
        prefs.edit().putFloat("y_scale", DragModel.clampScale(cur + delta)).apply();
        refreshUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshUi();
    }

    private void refreshUi() {
        boolean ready = BotService.live != null;
        txtState.setText(ready
                ? "Trợ năng ĐÃ BẬT · Lookahead 3 khối + Tự cân chỉnh 2D X/Y!"
                : "Chưa bật Trợ năng · Bấm nút bên dưới để cấp quyền");
        btnPrimary.setText(ready ? "MỞ BLOCK BLAST!" : "BẬT TRỢ NĂNG");
        btnPrimary.setBackground(shape(ready ? 0xFF22C55E : ACCENT, dp(this, 12)));

        int sp = prefs.getInt("speed", BotService.SPEED_SMART);
        for (int i = 0; i < 3; i++) {
            speedBtns[i].setBackground(shape(i == sp ? INK : 0xFFE2E8F0, dp(this, 10)));
            speedBtns[i].setTextColor(i == sp ? WHITE : INK);
        }
        float lift = prefs.getFloat("lift_cells", DragModel.DEFAULT_LIFT_CELLS);
        float xScale = prefs.getFloat("x_scale", DragModel.DEFAULT_X_SCALE);
        float yScale = prefs.getFloat("y_scale", DragModel.DEFAULT_Y_SCALE);
        txtLift.setText(String.format("Độ nâng ngón tay: %.2f ô (chuẩn Lite = 1.70)", lift));
        txtXScale.setText(String.format("Tỉ lệ kéo ngang X: %d%% (chuẩn Lite = 70%%)", Math.round(xScale * 100f)));
        txtYScale.setText(String.format("Tỉ lệ kéo dọc Y: %d%% (chuẩn Lite = 66%%)", Math.round(yScale * 100f)));
    }

    private LinearLayout card(LinearLayout parent, int color, int topMarginDp) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        int p = dp(this, 16);
        c.setPadding(p, p, p, p);
        c.setBackground(shape(color, dp(this, 16)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(this, topMarginDp);
        c.setLayoutParams(lp);
        parent.addView(c);
        return c;
    }

    private TextView text(LinearLayout parent, String s, int sp, int color, boolean bold, int topDp) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(sp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(this, topDp);
        tv.setLayoutParams(lp);
        parent.addView(tv);
        return tv;
    }

    private Button actionBtn(LinearLayout parent, String label, int bg, int fg, int topDp, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextColor(fg);
        b.setTextSize(14f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setAllCaps(false);
        b.setStateListAnimator(null);
        b.setBackground(shape(bg, dp(this, 12)));
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(this, 46));
        lp.topMargin = dp(this, topDp);
        b.setLayoutParams(lp);
        parent.addView(b);
        return b;
    }

    private Button smallBtn(String label, int bg, int fg, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextColor(fg);
        b.setTextSize(12f);
        b.setAllCaps(false);
        b.setStateListAnimator(null);
        b.setBackground(shape(bg, dp(this, 10)));
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(this, 36), 1f);
        lp.leftMargin = dp(this, 3);
        lp.rightMargin = dp(this, 3);
        b.setLayoutParams(lp);
        return b;
    }

    private void addSwitch(LinearLayout parent, String title, String key, boolean def) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(this, 10);
        row.setLayoutParams(lp);

        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextSize(13f);
        tv.setTextColor(INK);
        tv.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1f));
        row.addView(tv);

        Switch sw = new Switch(this);
        sw.setChecked(prefs.getBoolean(key, def));
        sw.setOnCheckedChangeListener((btn, checked) -> prefs.edit().putBoolean(key, checked).apply());
        row.addView(sw);
        parent.addView(row);
    }
}
