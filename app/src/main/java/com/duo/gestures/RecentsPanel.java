package com.duo.gestures;

import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * Full-screen overlay shown on the lower display listing recent app tasks.
 *  - Tap an app row  -> bring that app to the foreground (on the display where it currently lives).
 *  - Tap the optional chip on the right ("移到上屏 / 移到下屏") -> move the app to the other display.
 *  - Tap the round ✕ chip -> close (remove) that task.
 *  - Tap "全部关闭" in the header -> close every listed task.
 *  - Tap the dim area / BACK -> close the panel (with a short scale/fade animation).
 */
public class RecentsPanel extends FrameLayout {

    // Palette matched to the pull-down console: grey page, floating white card, teal accent.
    private static final int TEXT_MAIN_LIGHT = 0xFF2A3138;
    private static final int TEXT_SUB_LIGHT = 0xFF6E7882;
    private static final int SURFACE_IDLE_LIGHT = 0xFFEDF0F2;
    private static final int SURFACE_ROW_LIGHT = 0xFFF4F6F8;
    private int TEXT_MAIN, TEXT_SUB, SURFACE_IDLE, SURFACE_ROW;
    private int[] sheetColors;
    private static final int SHEET_BORDER_LIGHT = 0xFFE2E6EA;
    private int SHEET_BORDER;
    private static final int ACCENT = 0xFF2AA79B;
    private static final int ACCENT_DEEP = 0xFF12857B;
    private static final int ACCENT_SOFT = 0x3322A699;
    private static final int SOFT_RED = 0xFFC0453B;
    private static final int[] SHEET_COLORS = {0xFFFEFEFE, 0xFFF5F7F8};
    private static final int[] SHEET_COLORS_DARK = {0xFF1E2226, 0xFF1A1E22};

    public interface Listener {
        /** Bring the app to the foreground on its current display. */
        void onForeground(Shell.RootTask task);
        /** Move the app to the other display (and bring it to the foreground there). */
        void onMove(Shell.RootTask task);
        /** Close (remove) one task from recents; the panel stays open and refreshes afterwards. */
        void onCloseTask(Shell.RootTask task);
        /** Close every task currently listed; the panel stays open and refreshes afterwards. */
        void onCloseAll();
        /** Called after the close animation finished (or immediately for non-animated dismiss). */
        void onDismiss();
    }

    private final Listener listener;
    private final boolean showMove;
    private final Context app;
    private final View scrim;
    private final LinearLayout card;
    private final LinearLayout content;
    private final TextView btnCloseAll;
    private final int screenW;
    private final int screenH;
    private final int cardW;

    private List<Shell.RootTask> tasks = new ArrayList<>();
    private boolean dismissing;
    private boolean opened;

    public RecentsPanel(Context wc, Context app, List<Shell.RootTask> tasks, boolean showMove, Listener l) {
        super(wc);
        this.listener = l;
        this.showMove = showMove;
        this.app = app;
        setClickable(true);
        setFocusable(true);

        screenW = getResources().getDisplayMetrics().widthPixels;
        screenH = getResources().getDisplayMetrics().heightPixels;
        cardW = Math.min((int) (screenW * 0.68f), Util.dp(wc, 560));

        boolean dark = new Prefs(app).consoleDark();
        if (dark) {
            TEXT_MAIN = 0xFFE8EBEE;
            TEXT_SUB = 0xFF9AA3AB;
            SURFACE_IDLE = 0xFF262B30;
            SURFACE_ROW = 0xFF20252A;
            SHEET_BORDER = 0xFF2E3439;
            sheetColors = SHEET_COLORS_DARK;
        } else {
            TEXT_MAIN = TEXT_MAIN_LIGHT;
            TEXT_SUB = TEXT_SUB_LIGHT;
            SURFACE_IDLE = SURFACE_IDLE_LIGHT;
            SURFACE_ROW = SURFACE_ROW_LIGHT;
            SHEET_BORDER = SHEET_BORDER_LIGHT;
            sheetColors = SHEET_COLORS;
        }

        // Dim layer behind the card; tapping it closes the panel.
        scrim = new View(wc);
        scrim.setBackgroundColor(0x66000000);
        scrim.setOnClickListener(v -> dismissAnimated());
        addView(scrim, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        card = new LinearLayout(wc);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable cardBg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, sheetColors);
        float cardRadius = Util.dp(wc, 20);
        cardBg.setCornerRadius(cardRadius);
        cardBg.setStroke(Math.max(1, Util.dp(wc, 1)), SHEET_BORDER);
        card.setBackground(cardBg);
        card.setElevation(Util.dp(wc, 5));
        card.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View view, android.graphics.Outline outline) {
                if (view.getWidth() > 0 && view.getHeight() > 0) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), cardRadius);
                }
            }
        });
        int padH = Util.dp(wc, 16);
        card.setPadding(padH, Util.dp(wc, 12), padH, Util.dp(wc, 14));
        card.setClickable(true); // consume clicks so they don't dismiss

        // header: title + "全部关闭" + "关闭"
        LinearLayout header = new LinearLayout(wc);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(wc);
        title.setText("后台应用");
        title.setTextColor(TEXT_MAIN);
        title.setTextSize(18);
        title.getPaint().setFakeBoldText(true);
        header.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        int bp = Util.dp(wc, 12);
        int bpv = Util.dp(wc, 6);
        btnCloseAll = new TextView(wc);
        btnCloseAll.setText("全部关闭");
        btnCloseAll.setTextColor(SOFT_RED);
        btnCloseAll.setTextSize(12.5f);
        btnCloseAll.setSingleLine(true);
        btnCloseAll.setGravity(Gravity.CENTER);
        btnCloseAll.setIncludeFontPadding(false);
        GradientDrawable closeAllBg = new GradientDrawable();
        closeAllBg.setCornerRadius(Util.dp(wc, 15));
        closeAllBg.setColor(0xFFFDF2F1);
        closeAllBg.setStroke(Math.max(1, Util.dp(wc, 1)), 0xFFF0C7C3);
        btnCloseAll.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22C0453B), closeAllBg, null));
        btnCloseAll.setPadding(bp, bpv, bp, bpv);
        btnCloseAll.setOnClickListener(v -> {
            if (tasks.isEmpty()) return;
            btnCloseAll.setEnabled(false);
            btnCloseAll.setAlpha(0.4f);
            l.onCloseAll();
        });
        LinearLayout.LayoutParams calp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, Util.dp(wc, 30));
        calp.setMarginStart(Util.dp(wc, 6));
        header.addView(btnCloseAll, calp);

        TextView close = new TextView(wc);
        close.setText("关闭");
        close.setTextColor(0xFFFFFFFF);
        close.setTextSize(12.5f);
        close.setSingleLine(true);
        close.setGravity(Gravity.CENTER);
        close.setIncludeFontPadding(false);
        GradientDrawable closeBg = new GradientDrawable();
        closeBg.setCornerRadius(Util.dp(wc, 15));
        closeBg.setColor(ACCENT);
        closeBg.setStroke(Math.max(1, Util.dp(wc, 1)), 0xFF7FD3C7);
        close.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), closeBg, null));
        close.setPadding(Util.dp(wc, 14), bpv, Util.dp(wc, 14), bpv);
        close.setOnClickListener(v -> dismissAnimated());
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, Util.dp(wc, 30));
        clp.setMarginStart(Util.dp(wc, 6));
        header.addView(close, clp);
        card.addView(header);

        TextView sub = new TextView(wc);
        sub.setText(showMove
                ? "点按应用切到前台，右侧可移到另一块屏或关闭任务"
                : "点按应用切到前台，右侧 ✕ 可关闭任务");
        sub.setTextColor(TEXT_SUB);
        sub.setTextSize(12);
        sub.setPadding(0, Util.dp(wc, 6), 0, Util.dp(wc, 6));
        card.addView(sub);

        content = new LinearLayout(wc);
        content.setOrientation(LinearLayout.VERTICAL);
        card.addView(content, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        addView(card, new LayoutParams(cardW, LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        setTasks(tasks);
    }

    /** Replaces the task list (used on refresh after closing tasks). */
    public void setTasks(List<Shell.RootTask> newTasks) {
        tasks = newTasks == null ? new ArrayList<>() : new ArrayList<>(newTasks);
        content.removeAllViews();

        boolean empty = tasks.isEmpty();
        btnCloseAll.setEnabled(!empty);
        btnCloseAll.setAlpha(empty ? 0.35f : 1f);

        if (empty) {
            TextView tv = new TextView(app);
            tv.setText("没有可切换的应用");
            tv.setTextColor(TEXT_SUB);
            tv.setTextSize(14);
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(0, Util.dp(app, 28), 0, Util.dp(app, 28));
            content.addView(tv, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        } else {
            PackageManager pm = app.getPackageManager();
            int limit = Math.min(tasks.size(), 12);

            LinearLayout list = new LinearLayout(app);
            list.setOrientation(LinearLayout.VERTICAL);
            for (int i = 0; i < limit; i++) {
                final Shell.RootTask t = tasks.get(i);
                list.addView(buildRow(app, pm, t));
            }

            // Keep the card inside the screen: show at most N rows and scroll for the rest.
            int maxCardPx = screenH - 2 * Util.dp(app, 20);
            int headerReserve = Util.dp(app, 108); // header + subtitle + card paddings + list margins
            int rowPx = Util.dp(app, 64);          // row (icon 38 + padding 18) + top margin 8
            int maxVisibleRows = Math.max(3, (maxCardPx - headerReserve) / rowPx);
            int listH = Math.min(limit, maxVisibleRows) * rowPx + Util.dp(app, 4);

            ScrollView sv = new ScrollView(app);
            sv.setVerticalScrollBarEnabled(true);
            sv.setFillViewport(false);
            sv.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
            sv.addView(list, new ScrollView.LayoutParams(
                    ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
            content.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, listH));
        }

        if (opened) {
            // Refresh after closing a task: quick fade so the list swap does not feel abrupt.
            content.setAlpha(0f);
            content.animate().alpha(1f).setDuration(150).start();
        }
    }

    /** Plays the open animation (call after the panel has been attached to the window manager). */
    public void open() {
        if (opened) return;
        opened = true;
        scrim.setAlpha(0f);
        card.setAlpha(0f);
        card.setScaleX(0.88f);
        card.setScaleY(0.88f);
        card.setTranslationY(Util.dp(app, 22));
        DecelerateInterpolator dec = new DecelerateInterpolator();
        scrim.animate().alpha(1f).setDuration(200).setInterpolator(dec).start();
        card.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                .setDuration(210).setInterpolator(dec).start();
    }

    /** Animated close; finishes by calling listener.onDismiss(). */
    public void dismissAnimated() {
        if (dismissing) return;
        dismissing = true;
        DecelerateInterpolator dec = new DecelerateInterpolator();
        scrim.animate().alpha(0f).setDuration(140).setInterpolator(dec).start();
        card.animate().alpha(0f).scaleX(0.94f).scaleY(0.94f).translationY(Util.dp(app, 12))
                .setDuration(140).setInterpolator(dec)
                .withEndAction(() -> listener.onDismiss()).start();
    }

    private View buildRow(Context wc, PackageManager pm, final Shell.RootTask t) {
        LinearLayout row = new LinearLayout(wc);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int ph = Util.dp(wc, 10);
        int pv = Util.dp(wc, 9);
        row.setPadding(ph, pv, ph, pv);

        GradientDrawable rowBg = new GradientDrawable();
        rowBg.setColor(SURFACE_ROW);
        rowBg.setCornerRadius(Util.dp(wc, 14));
        row.setBackground(new RippleDrawable(ColorStateList.valueOf(0x1F000000), rowBg, null));

        ImageView icon = new ImageView(wc);
        int isz = Util.dp(wc, 38);
        try {
            Drawable d = pm.getApplicationIcon(t.pkg);
            icon.setImageDrawable(d);
        } catch (Throwable ignored) { }
        row.addView(icon, new LinearLayout.LayoutParams(isz, isz));

        LinearLayout texts = new LinearLayout(wc);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tlp.setMarginStart(Util.dp(wc, 12));
        tlp.setMarginEnd(Util.dp(wc, 8));
        texts.setLayoutParams(tlp);

        TextView name = new TextView(wc);
        name.setText(t.label(app));
        name.setTextColor(TEXT_MAIN);
        name.setTextSize(15);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(name);

        TextView info = new TextView(wc);
        boolean onLower = t.displayId == Prefs.LOWER_DISPLAY;
        info.setText((onLower ? "当前在下屏" : "当前在上屏") + " · " + t.pkg);
        info.setTextColor(TEXT_SUB);
        info.setTextSize(11.5f);
        info.setSingleLine(true);
        info.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(info);
        row.addView(texts);

        // Whole row = bring to foreground. Children are not clickable, so taps on the icon / texts
        // fall through to the row; the chips below are clickable and consume their own taps.
        row.setOnClickListener(v -> listener.onForeground(t));

        // Optional cross-display move chip.
        if (showMove) {
            TextView move = new TextView(wc);
            move.setText(onLower ? "移到上屏" : "移到下屏");
            move.setTextColor(ACCENT_DEEP);
            move.setTextSize(12.5f);
            move.setSingleLine(true);
            move.setGravity(Gravity.CENTER);
            move.setIncludeFontPadding(false);
            int mph = Util.dp(wc, 12);
            int mpv = Util.dp(wc, 7);
            move.setPadding(mph, mpv, mph, mpv);
            GradientDrawable chip = new GradientDrawable();
            chip.setColor(ACCENT_SOFT);
            chip.setCornerRadius(Util.dp(wc, 18));
            chip.setStroke(Math.max(1, Util.dp(wc, 1)), 0x662AA79B);
            move.setBackground(new RippleDrawable(ColorStateList.valueOf(0x332AA79B), chip, null));
            move.setClickable(true);
            move.setOnClickListener(v -> listener.onMove(t));
            row.addView(move);
        }

        // Round ✕ chip: close (remove) this task.
        TextView kill = new TextView(wc);
        kill.setText("✕");
        kill.setTextColor(SOFT_RED);
        kill.setTextSize(13f);
        kill.setSingleLine(true);
        kill.setGravity(Gravity.CENTER);
        int ksz = Util.dp(wc, 30);
        GradientDrawable killBg = new GradientDrawable();
        killBg.setShape(GradientDrawable.OVAL);
        killBg.setColor(0x1FF87171);
        killBg.setStroke(Math.max(1, Util.dp(wc, 1)), 0x66F87171);
        kill.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33F87171), killBg, null));
        kill.setClickable(true);
        kill.setContentDescription("关闭任务");
        kill.setOnClickListener(v -> {
            row.setEnabled(false);
            row.animate().alpha(0.35f).setDuration(120).start();
            listener.onCloseTask(t);
        });
        LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(ksz, ksz);
        klp.setMarginStart(Util.dp(wc, 6));
        row.addView(kill, klp);

        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = Util.dp(wc, 8);
        row.setLayoutParams(rlp);
        return row;
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
            if (event.getAction() == KeyEvent.ACTION_UP) dismissAnimated();
            return true;
        }
        return super.dispatchKeyEvent(event);
    }
}
