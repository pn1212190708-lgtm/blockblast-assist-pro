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

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(this, 16);
        root.setPadding(pad, dp(this, 24), pad, dp(this, 28));
        scroll.addView(root);

        // Hero card
        LinearLayout hero = card(root, INK, 0);
        text(hero, "BLOCKBLAST ASSIST   /   1.0  (SPEC-KIT)", 12, ACCENT, true, 0).setLetterSpacing(0.08f);
        text(hero, "Block Blast! Auto-Solver 8×8", 22, WHITE, true, 6);
        txtState = text(hero, "", 13, 0xFFCBD5E1, false, 4);

        btnPrimary = actionBtn(hero, "BẬT TRỢ NĂNG", ACCENT, INK, 14, v -> {
            if (BotService.live == null) {
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            } else {
                BotService.live.arm();
                Intent launch = getPackageManager().getLaunchIntentForPackage(BotService.GAME_PKG);
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(launch);
                } else {
                    Toast.makeText(this, "Chưa cài Block Blast! (com.block.juggle)", Toast.LENGTH_SHORT).show();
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

        // Drag lift calibration card
        LinearLayout liftCard = card(root, CARD, 12);
        text(liftCard, "Độ nâng ngón tay (Auto-Calibrate)", 15, INK, true, 0);
        txtLift = text(liftCard, "", 13, SUB, false, 4);
        LinearLayout lRow = new LinearLayout(this);
        lRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(-1, -2);
        llp.topMargin = dp(this, 8);
        lRow.setLayoutParams(llp);
        Button btnMinus = smallBtn("- 0.2 ô", 0xFFE2E8F0, INK, v -> adjustLift(-0.20f));
        Button btnReset = smallBtn("Mặc định (2.4)", 0xFFE2E8F0, INK, v -> {
            prefs.edit().putFloat("lift_cells", 2.40f).apply();
            refreshUi();
        });
        Button btnPlus = smallBtn("+ 0.2 ô", 0xFFE2E8F0, INK, v -> adjustLift(0.20f));
        lRow.addView(btnMinus);
        lRow.addView(btnReset);
        lRow.addView(btnPlus);
        liftCard.addView(lRow);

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
        float cur = prefs.getFloat("lift_cells", 2.40f);
        float next = Math.max(0f, Math.min(4.0f, Math.round((cur + delta) * 100f) / 100f));
        prefs.edit().putFloat("lift_cells", next).apply();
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
                ? "Trợ năng ĐÃ BẬT · Lookahead 3 khối · Sẵn sàng!"
                : "Chưa bật Trợ năng · Bấm nút bên dưới để cấp quyền");
        btnPrimary.setText(ready ? "MỞ BLOCK BLAST!" : "BẬT TRỢ NĂNG");
        btnPrimary.setBackground(shape(ready ? 0xFF22C55E : ACCENT, dp(this, 12)));

        int sp = prefs.getInt("speed", BotService.SPEED_SMART);
        for (int i = 0; i < 3; i++) {
            speedBtns[i].setBackground(shape(i == sp ? INK : 0xFFE2E8F0, dp(this, 10)));
            speedBtns[i].setTextColor(i == sp ? WHITE : INK);
        }
        float lift = prefs.getFloat("lift_cells", 2.40f);
        txtLift.setText(String.format("Độ nâng hiện tại: %.2f ô (tự động cân chỉnh nếu thả trượt)", lift));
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
