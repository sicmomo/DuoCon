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
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/**
 * Full-screen overlay shown on the lower display listing recent app tasks.
 *  - Tap an app row  -> bring that app to the foreground (on the display where it currently lives).
 *  - Tap the optional chip on the right ("移到上屏 / 移到下屏") -> move the app to the other display.
 *  - Tap the dim area / BACK -> close.
 */
public class RecentsPanel extends FrameLayout {

    public interface Listener {
        /** Bring the app to the foreground on its current display. */
        void onForeground(Shell.RootTask task);
        /** Move the app to the other display (and bring it to the foreground there). */
        void onMove(Shell.RootTask task);
        void onDismiss();
    }

    private final Listener listener;
    private final boolean showMove;

    public RecentsPanel(Context wc, Context app, List<Shell.RootTask> tasks, boolean showMove, Listener l) {
        super(wc);
        this.listener = l;
        this.showMove = showMove;
        setClickable(true);
        setFocusable(true);
        setBackgroundColor(0xB80B1020);
        setOnClickListener(v -> l.onDismiss());

        int screenW = getResources().getDisplayMetrics().widthPixels;
        int screenH = getResources().getDisplayMetrics().heightPixels;
        int cardW = Math.min((int) (screenW * 0.68f), Util.dp(wc, 560));

        LinearLayout card = new LinearLayout(wc);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(0xF21A2033);
        cardBg.setCornerRadius(Util.dp(wc, 22));
        cardBg.setStroke(Math.max(1, Util.dp(wc, 1)), 0x33FFFFFF);
        card.setBackground(cardBg);
        int padH = Util.dp(wc, 18);
        card.setPadding(padH, Util.dp(wc, 12), padH, Util.dp(wc, 14));
        card.setClickable(true); // consume clicks so they don't dismiss

        // header
        LinearLayout header = new LinearLayout(wc);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(wc);
        title.setText("最近任务");
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(18);
        title.getPaint().setFakeBoldText(true);
        header.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView close = new TextView(wc);
        close.setText("关闭");
        close.setTextColor(0xFF9DB8FF);
        close.setTextSize(14);
        int cp = Util.dp(wc, 8);
        close.setPadding(cp, cp, cp, cp);
        close.setOnClickListener(v -> l.onDismiss());
        header.addView(close);
        card.addView(header);

        TextView sub = new TextView(wc);
        sub.setText(showMove
                ? "点按应用切到前台，右侧按钮可把它移到另一块屏"
                : "点按应用，切到前台显示");
        sub.setTextColor(0xFF94A3B8);
        sub.setTextSize(12);
        sub.setPadding(0, Util.dp(wc, 2), 0, Util.dp(wc, 6));
        card.addView(sub);

        if (tasks == null || tasks.isEmpty()) {
            TextView empty = new TextView(wc);
            empty.setText("没有可切换的应用");
            empty.setTextColor(0xFF94A3B8);
            empty.setTextSize(14);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, Util.dp(wc, 28), 0, Util.dp(wc, 28));
            card.addView(empty);
        } else {
            PackageManager pm = app.getPackageManager();
            int limit = Math.min(tasks.size(), 12);

            LinearLayout list = new LinearLayout(wc);
            list.setOrientation(LinearLayout.VERTICAL);
            for (int i = 0; i < limit; i++) {
                final Shell.RootTask t = tasks.get(i);
                list.addView(buildRow(wc, app, pm, t, l));
            }

            // Keep the card inside the screen: show at most N rows and scroll for the rest.
            int maxCardPx = screenH - 2 * Util.dp(wc, 20);
            int headerReserve = Util.dp(wc, 108); // header + subtitle + card paddings + list margins
            int rowPx = Util.dp(wc, 64);          // row (icon 38 + padding 18) + top margin 8
            int maxVisibleRows = Math.max(3, (maxCardPx - headerReserve) / rowPx);
            int listH = Math.min(limit, maxVisibleRows) * rowPx + Util.dp(wc, 4);

            ScrollView sv = new ScrollView(wc);
            sv.setVerticalScrollBarEnabled(true);
            sv.setFillViewport(false);
            sv.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
            sv.addView(list, new ScrollView.LayoutParams(
                    ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
            card.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, listH));
        }

        LayoutParams lp = new LayoutParams(cardW, LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        addView(card, lp);
    }

    private View buildRow(Context wc, Context app, PackageManager pm, final Shell.RootTask t, final Listener l) {
        LinearLayout row = new LinearLayout(wc);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int ph = Util.dp(wc, 10);
        int pv = Util.dp(wc, 9);
        row.setPadding(ph, pv, ph, pv);

        GradientDrawable rowBg = new GradientDrawable();
        rowBg.setColor(0x14FFFFFF);
        rowBg.setCornerRadius(Util.dp(wc, 14));
        row.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), rowBg, null));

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
        name.setTextColor(0xFFFFFFFF);
        name.setTextSize(15);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(name);

        TextView info = new TextView(wc);
        boolean onLower = t.displayId == Prefs.LOWER_DISPLAY;
        info.setText((onLower ? "当前在下屏" : "当前在上屏") + " · " + t.pkg);
        info.setTextColor(0xFF94A3B8);
        info.setTextSize(11.5f);
        info.setSingleLine(true);
        info.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(info);
        row.addView(texts);

        // Whole row = bring to foreground. Children are not clickable, so taps on the icon / texts
        // fall through to the row; the move chip below is clickable and consumes its own taps.
        row.setOnClickListener(v -> l.onForeground(t));

        // Optional cross-display move chip.
        if (showMove) {
            TextView move = new TextView(wc);
            move.setText(onLower ? "移到上屏" : "移到下屏");
            move.setTextColor(0xFFB9CCFF);
            move.setTextSize(12.5f);
            move.setSingleLine(true);
            move.setGravity(Gravity.CENTER);
            int mph = Util.dp(wc, 12);
            int mpv = Util.dp(wc, 7);
            move.setPadding(mph, mpv, mph, mpv);
            GradientDrawable chip = new GradientDrawable();
            chip.setColor(0x1F9DB8FF);
            chip.setCornerRadius(Util.dp(wc, 18));
            chip.setStroke(Math.max(1, Util.dp(wc, 1)), 0x669DB8FF);
            move.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), chip, null));
            move.setClickable(true);
            move.setOnClickListener(v -> l.onMove(t));
            row.addView(move);
        }

        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = Util.dp(wc, 8);
        row.setLayoutParams(rlp);
        return row;
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
            if (event.getAction() == KeyEvent.ACTION_UP) listener.onDismiss();
            return true;
        }
        return super.dispatchKeyEvent(event);
    }
}
