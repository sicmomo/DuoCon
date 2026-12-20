package com.duo.gestures;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * 分屏助手: secondary-panel toggle (performed by replaying the stock long-press Home key so the
 * vendor dual-screen service toggles the panel exactly like the hardware shortcut), input focus
 * and foreground-app transfer between screens. Brightness, volume, media controls and output
 * device selection live in the quick controls opened by pulling down again on the console.
 */
public class ScreenPanel extends ScrollView {

    public interface Listener {
        /** Moves the hardware input focus to the chosen display (upper 0 / lower 2). */
        void onFocusDisplay(int displayId);
        /** Remember the focus display after a mode / transfer action. */
        void onRememberFocus(int displayId);
        /** Console should close (and restore input focus to focusDisplay) so the app move is visible. */
        void onHideConsole(int focusDisplay);
    }

    private static final int TEXT_MAIN = 0xFF2A3138;
    private static final int TEXT_SUB = 0xFF6E7882;
    private static final int SURFACE_IDLE = 0xFFEDF0F2;
    private static final int STROKE_IDLE = 0xFFD9DDE1;
    private static final int ACCENT = 0xFF2AA79B;
    private static final int ACCENT_DEEP = 0xFF12857B;
    private static final int ACCENT_SOFT = 0x3322A699;
    private static final int CARD_BG = 0xFFF9FAFB;
    private static final int CARD_STROKE = 0xFFE4E8EC;
    private static final int WARN = 0xFFB45309;
    private static final int WARN_BG = 0xFFFFF4E5;

    private static final String DEFAULT_HINT = "按两次返回键切换焦点，长按返回键流转";

    private final Context wc;
    private final Context app;
    private final Listener listener;
    private final LinearLayout root;
    private final Handler main = new Handler(Looper.getMainLooper());

    private TextView banner, hintLine;
    private TextView powerUpperBtn, powerLowerBtn, powerSub, powerWarn;
    private TextView focusUp, focusLow;
    private TextView[] moveBtns;

    private boolean busy = false;
    private boolean available = true;
    private int mode = ScreenControl.MODE_BOTH;
    private int focusDisplay = Prefs.UPPER_DISPLAY;
    private int refreshGen = 0;

    private final Runnable hideStatusRunnable = new Runnable() {
        @Override public void run() {
            if (hintLine != null) {
                hintLine.setText(DEFAULT_HINT);
                hintLine.setTextColor(TEXT_SUB);
            }
        }
    };

    public ScreenPanel(Context wc, Context app, Listener l) {
        super(wc);
        this.wc = wc;
        this.app = app;
        this.listener = l;
        setFillViewport(false);
        setVerticalScrollBarEnabled(false);
        setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        setClipToPadding(false);
        setPadding(0, 0, 0, dp(2));

        root = new LinearLayout(wc);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(0, dp(2), 0, dp(12));
        addView(root, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));

        buildBanner();
        buildPowerSection();
        buildFocusSection();
        buildMoveSection();
        setModeViews();
        setFocusViews();
    }

    @Override protected void onDetachedFromWindow() {
        main.removeCallbacks(hideStatusRunnable);
        super.onDetachedFromWindow();
    }

    private int dp(int v) {
        return Util.dp(wc, v);
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    // ------------------------------------------------------------------ construction

    private LinearLayout makeCard(String title, String subtitle) {
        LinearLayout card = new LinearLayout(wc);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(CARD_BG);
        bg.setCornerRadius(dp(16));
        bg.setStroke(Math.max(1, dp(1)), CARD_STROKE);
        card.setBackground(bg);
        card.setPadding(dp(14), dp(12), dp(14), dp(14));

        TextView t = new TextView(wc);
        t.setText(title);
        t.setTextColor(TEXT_MAIN);
        t.setTextSize(16f);
        t.getPaint().setFakeBoldText(true);
        t.setIncludeFontPadding(false);
        card.addView(t);

        if (subtitle != null && !subtitle.isEmpty()) {
            TextView s = new TextView(wc);
            s.setText(subtitle);
            s.setTextColor(TEXT_SUB);
            s.setTextSize(11.5f);
            s.setIncludeFontPadding(false);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(3);
            card.addView(s, lp);
        }
        return card;
    }

    private LinearLayout.LayoutParams cardLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        return lp;
    }

    private GradientDrawable pillBg(boolean selected, boolean warn, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(radiusDp));
        if (warn) {
            g.setColor(WARN_BG);
            g.setStroke(Math.max(1, dp(1)), 0xFFE7B676);
        } else if (selected) {
            g.setColor(ACCENT_SOFT);
            g.setStroke(Math.max(2, dp(2)), ACCENT);
        } else {
            g.setColor(SURFACE_IDLE);
            g.setStroke(Math.max(1, dp(1)), STROKE_IDLE);
        }
        return g;
    }

    private void buildBanner() {
        banner = new TextView(wc);
        banner.setText("分屏控制需要 Shizuku 授权，请回到主界面完成授权后重试");
        banner.setTextColor(0xFF8A5A12);
        banner.setTextSize(11.5f);
        banner.setIncludeFontPadding(false);
        banner.setPadding(dp(10), dp(8), dp(10), dp(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFFFFF3D6);
        bg.setCornerRadius(dp(10));
        bg.setStroke(Math.max(1, dp(1)), 0xFFE7C67A);
        banner.setBackground(bg);
        banner.setVisibility(View.GONE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        root.addView(banner, lp);
    }

    private void buildPowerSection() {
        LinearLayout card = makeCard("屏幕开关", "分别控制上屏或下屏的点亮与关闭");

        // Two buttons in a row: 上屏 | 下屏
        LinearLayout powerRow = new LinearLayout(wc);
        powerRow.setOrientation(LinearLayout.HORIZONTAL);
        powerRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams proLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        proLp.topMargin = dp(12);
        card.addView(powerRow, proLp);

        powerUpperBtn = makePowerBtn("上屏");
        powerLowerBtn = makePowerBtn("下屏");
        powerRow.addView(powerUpperBtn, new LinearLayout.LayoutParams(0, dp(52), 1f));
        powerRow.addView(powerLowerBtn, new LinearLayout.LayoutParams(0, dp(52), 1f) {{ setMarginStart(dp(6)); }});

        powerUpperBtn.setOnClickListener(v -> toggleUpperPanel());
        powerLowerBtn.setOnClickListener(v -> toggleLowerPanel());

        powerSub = new TextView(wc);
        powerSub.setTextColor(TEXT_SUB);
        powerSub.setTextSize(11.5f);
        powerSub.setIncludeFontPadding(false);
        powerSub.setText("关闭下屏后，可长按 HOME 键点亮");
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(8);
        card.addView(powerSub, slp);

        powerWarn = new TextView(wc);
        powerWarn.setTextColor(WARN);
        powerWarn.setTextSize(11.5f);
        powerWarn.setIncludeFontPadding(false);
        powerWarn.setPadding(dp(10), dp(8), dp(10), dp(8));
        powerWarn.setText("上屏已关闭：再关下屏会进入省电模式，输入全部无响应；需重新合盖/开盖唤醒，再长按 HOME 点亮下屏。");
        GradientDrawable wbg = new GradientDrawable();
        wbg.setColor(WARN_BG);
        wbg.setCornerRadius(dp(10));
        wbg.setStroke(Math.max(1, dp(1)), 0xFFE7B676);
        powerWarn.setBackground(wbg);
        powerWarn.setVisibility(View.GONE);
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        wlp.topMargin = dp(8);
        card.addView(powerWarn, wlp);

        root.addView(card, cardLp());
    }

    private TextView makePowerBtn(String label) {
        TextView b = new TextView(wc);
        b.setTextSize(14.5f);
        b.getPaint().setFakeBoldText(true);
        b.setIncludeFontPadding(false);
        b.setGravity(Gravity.CENTER);
        b.setTextColor(0xFFFFFFFF);
        b.setClickable(true);
        b.setMinHeight(dp(52));
        b.setPadding(dp(6), dp(8), dp(6), dp(8));
        return b;
    }

    private void buildFocusSection() {
        LinearLayout card = makeCard("输入焦点", null);
        LinearLayout row = new LinearLayout(wc);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(10);

        focusUp = makePill("上屏", 16f);
        focusLow = makePill("下屏", 16f);
        LinearLayout.LayoutParams p1 = new LinearLayout.LayoutParams(0, dp(52), 1f);
        p1.setMarginEnd(dp(6));
        LinearLayout.LayoutParams p2 = new LinearLayout.LayoutParams(0, dp(52), 1f);
        p2.setMarginStart(dp(6));
        row.addView(focusUp, p1);
        row.addView(focusLow, p2);
        card.addView(row, rlp);
        root.addView(card, cardLp());

        focusUp.setOnClickListener(v -> focusTo(Prefs.UPPER_DISPLAY));
        focusLow.setOnClickListener(v -> focusTo(Prefs.LOWER_DISPLAY));
    }

    private void buildMoveSection() {
        LinearLayout card = makeCard("应用流转", null);

        LinearLayout row = new LinearLayout(wc);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(10);

        String[] labels = {"上屏 → 下屏", "下屏 → 上屏", "上下互换"};
        moveBtns = new TextView[3];
        for (int i = 0; i < 3; i++) {
            final int op = i;
            TextView b = makePill(labels[i], 13.5f);
            b.setMinHeight(dp(50));
            stylePill(b, false, false);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(50), 1f);
            if (i > 0) lp.setMarginStart(dp(5));
            if (i < 2) lp.setMarginEnd(dp(5));
            b.setOnClickListener(v -> runMove(op));
            moveBtns[i] = b;
            row.addView(b, lp);
        }
        card.addView(row, rlp);

        hintLine = new TextView(wc);
        hintLine.setTextColor(TEXT_SUB);
        hintLine.setTextSize(11.5f);
        hintLine.setIncludeFontPadding(false);
        hintLine.setText(DEFAULT_HINT);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = dp(8);
        card.addView(hintLine, hlp);
        root.addView(card, cardLp());
    }

    private TextView makePill(String label, float textSize) {
        TextView b = new TextView(wc);
        b.setText(label);
        b.setTextSize(textSize);
        b.setIncludeFontPadding(false);
        b.setGravity(Gravity.CENTER);
        b.setSingleLine(true);
        b.setClickable(true);
        b.setPadding(dp(8), dp(8), dp(8), dp(8));
        return b;
    }

    // ------------------------------------------------------------------ display / focus

    private void setModeViews() {
        boolean upperOn = mode != ScreenControl.MODE_LOWER_ONLY;
        boolean lowerOn = mode != ScreenControl.MODE_UPPER_ONLY;
        applyPowerBtn(powerUpperBtn, upperOn, "关闭上屏", "点亮上屏");
        applyPowerBtn(powerLowerBtn, lowerOn, "关闭下屏", "点亮下屏");
        if (powerSub != null) {
            powerSub.setText("关闭下屏后，可长按 HOME 键点亮");
        }
        // Warn only when upper is off but lower is still on — the user is one tap away from
        // powering the whole machine into low-power standby (input subsystem suspended).
        if (powerWarn != null) {
            powerWarn.setVisibility(!upperOn && lowerOn ? View.VISIBLE : View.GONE);
        }
    }

    private void applyPowerBtn(TextView btn, boolean isOn, String onLabel, String offLabel) {
        if (btn == null) return;
        btn.setText(isOn ? onLabel : offLabel);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(12));
        if (isOn) {
            // Currently ON: solid teal fill, white text — clicking will turn it OFF.
            bg.setColor(ACCENT);
            btn.setTextColor(0xFFFFFFFF);
        } else {
            // Currently OFF: light grey fill, dark text — clicking will turn it ON.
            bg.setColor(0xFFF0F2F4);
            bg.setStroke(Math.max(1, dp(1)), 0xFFD0D5DA);
            btn.setTextColor(TEXT_MAIN);
        }
        btn.setBackground(bg);
        btn.setEnabled(!busy);
        btn.setAlpha(busy ? 0.6f : 1f);
    }

    private void setFocusViews() {
        stylePill(focusUp, focusDisplay == Prefs.UPPER_DISPLAY, false);
        stylePill(focusLow, focusDisplay == Prefs.LOWER_DISPLAY, false);
    }

    private void stylePill(TextView v, boolean selected, boolean warn) {
        if (v == null) return;
        v.setBackground(pillBg(selected, warn, 14));
        v.setTextColor(warn ? WARN : (selected ? ACCENT_DEEP : TEXT_MAIN));
        v.getPaint().setFakeBoldText(selected || warn);
    }

    private void focusTo(int displayId) {
        if (busy) return;
        focusDisplay = displayId;
        setFocusViews();
        if (listener != null) {
            listener.onRememberFocus(displayId);
            listener.onFocusDisplay(displayId);
        }
        flashStatus(displayId == Prefs.UPPER_DISPLAY ? "输入焦点已切到上屏" : "输入焦点已切到下屏", false);
    }

    private void toggleUpperPanel() {
        if (busy) return;
        final boolean upperOn = mode != ScreenControl.MODE_LOWER_ONLY;
        trackBegin("正在" + (upperOn ? "关闭上屏" : "点亮上屏") + "…");
        Bg.post(() -> {
            boolean ok = ScreenControl.applyMode(app,
                    upperOn ? ScreenControl.MODE_LOWER_ONLY : ScreenControl.MODE_BOTH);
            final boolean success = ok;
            main.post(() -> {
                trackEnd();
                if (!success) {
                    flashStatus("需要 Shizuku 授权才能控制屏幕", true);
                    return;
                }
                if (upperOn) {
                    mode = ScreenControl.MODE_LOWER_ONLY;
                    setModeViews();
                    if (listener != null) {
                        listener.onRememberFocus(Prefs.LOWER_DISPLAY);
                        listener.onHideConsole(Prefs.LOWER_DISPLAY);
                    }
                } else {
                    mode = ScreenControl.MODE_BOTH;
                    focusDisplay = Prefs.UPPER_DISPLAY;
                    setModeViews();
                    setFocusViews();
                    flashStatus("上屏已点亮", false);
                    refresh();
                }
            });
        });
    }

    private void toggleLowerPanel() {
        if (busy) return;
        final boolean lowerOn = mode != ScreenControl.MODE_UPPER_ONLY;
        trackBegin("正在" + (lowerOn ? "关闭下屏" : "点亮下屏") + "…");
        Bg.post(() -> {
            boolean ok;
            // Prefer the stock long-press-Home path (KEY_F24 on the controller input device) so the
            // vendor dual-screen service performs the exact native toggle; fall back to the display
            // power command if the vendor switch/key node is unavailable.
            if (ScreenControl.readNativeLowerSwitch() != null) {
                ok = ScreenControl.toggleLowerNativeAndWait();
                if (!ok) {
                    ok = ScreenControl.applyMode(app,
                            lowerOn ? ScreenControl.MODE_UPPER_ONLY : ScreenControl.MODE_BOTH);
                }
            } else {
                ok = ScreenControl.applyMode(app,
                        lowerOn ? ScreenControl.MODE_UPPER_ONLY : ScreenControl.MODE_BOTH);
            }
            final boolean success = ok;
            main.post(() -> {
                trackEnd();
                if (!success) {
                    flashStatus("需要 Shizuku 授权才能控制屏幕", true);
                    return;
                }
                if (lowerOn) {
                    mode = ScreenControl.MODE_UPPER_ONLY;
                    setModeViews();
                    if (listener != null) {
                        listener.onRememberFocus(Prefs.UPPER_DISPLAY);
                        listener.onHideConsole(Prefs.UPPER_DISPLAY);
                    }
                } else {
                    mode = ScreenControl.MODE_BOTH;
                    focusDisplay = Prefs.UPPER_DISPLAY;
                    setModeViews();
                    setFocusViews();
                    flashStatus("下屏已点亮", false);
                    refresh();
                }
            });
        });
    }

    // ------------------------------------------------------------------ move apps

    private void runMove(final int op) {
        if (busy) return;
        if (!ShizukuExec.hasPermission()) {
            flashStatus("需要 Shizuku 授权才能移动应用", true);
            return;
        }
        setBusy(true);
        if (hintLine != null) {
            hintLine.setText("正在移动应用…");
            hintLine.setTextColor(TEXT_SUB);
        }
        Bg.post(() -> {
            final String err = ScreenControl.moveApps(app, op);
            main.post(() -> {
                setBusy(false);
                if (err != null) {
                    flashStatus(err, true);
                    return;
                }
                int target;
                if (op == ScreenControl.MOVE_UPPER_TO_LOWER) target = Prefs.LOWER_DISPLAY;
                else if (op == ScreenControl.MOVE_LOWER_TO_UPPER) target = Prefs.UPPER_DISPLAY;
                else target = focusDisplay;
                focusDisplay = target;
                setFocusViews();
                // Clear the "正在移动应用…" progress text so it never lingers next time the page is shown.
                if (hintLine != null) {
                    hintLine.setText(DEFAULT_HINT);
                    hintLine.setTextColor(TEXT_SUB);
                }
                if (listener != null) {
                    listener.onRememberFocus(target);
                    listener.onHideConsole(target);
                }
            });
        });
    }

    private void setBusy(boolean b) {
        busy = b;
        if (moveBtns != null) {
            for (TextView v : moveBtns) {
                v.setEnabled(!b);
                v.setAlpha(b ? 0.55f : 1f);
            }
        }
        setModeViews();
    }

    private void trackBegin(String text) {
        setBusy(true);
        if (hintLine != null) {
            hintLine.setText(text);
            hintLine.setTextColor(TEXT_SUB);
        }
    }

    private void trackEnd() {
        setBusy(false);
        flashStatus(DEFAULT_HINT, false);
    }

    private void flashStatus(String msg, boolean warn) {
        if (hintLine == null) return;
        hintLine.setText(msg);
        hintLine.setTextColor(warn ? WARN : ACCENT_DEEP);
        main.removeCallbacks(hideStatusRunnable);
        main.postDelayed(hideStatusRunnable, 2400);
    }

    // ------------------------------------------------------------------ refresh

    /** Called each time the 分屏助手 tab is shown in the console. */
    public void onConsoleShown() {
        refresh();
    }

    public void refresh() {
        final int gen = ++refreshGen;
        final boolean hasPerm = ShizukuExec.hasPermission();
        available = hasPerm;
        banner.setVisibility(hasPerm ? View.GONE : View.VISIBLE);
        if (!hasPerm) return;
        Bg.post(() -> {
            final ScreenControl.State s = ScreenControl.readState(app);
            main.post(() -> {
                if (gen != refreshGen) return;
                available = s.available;
                banner.setVisibility(s.available ? View.GONE : View.VISIBLE);
                mode = s.mode;
                focusDisplay = s.focusDisplay;
                setModeViews();
                setFocusViews();
            });
        });
    }
}