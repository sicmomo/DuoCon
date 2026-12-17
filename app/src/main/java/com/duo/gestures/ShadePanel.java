package com.duo.gestures;

import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Pull-down panel shown on the lower display: quick settings tiles + brightness + notifications.
 * It is the lower screen's counterpart of the system notification shade on the upper screen.
 */
public class ShadePanel extends FrameLayout {

    public interface Listener {
        void onDismiss();
        void onToggleTile(String tileId, boolean turnOn);
        void onSetBrightness(int value);
        void onOpenNotification(NotificationCollector.Notif n);
        void onDismissNotification(NotificationCollector.Notif n);
        void onClearNotifications();
        void onRequestNotifAccess();
    }

    public static final String TILE_WIFI = "wifi";
    public static final String TILE_BT = "bt";
    public static final String TILE_DND = "dnd";
    public static final String TILE_AIR = "airplane";
    public static final String TILE_ROTATE = "rotate";
    public static final String TILE_DARK = "dark";
    public static final String TILE_LOCATION = "location";
    public static final String TILE_STAYAWAKE = "stayawake";

    private static class Tile {
        GradientDrawable bg;
        TextView state;
        boolean on;
    }

    private final Context wc;
    private final Context app;
    private final Listener listener;

    private final TextView tvTime;
    private final TextView tvDate;
    private final TextView tvBrightness;
    private final SeekBar sbBrightness;
    private final TextView tvNotifCount;
    private final TextView btnClearAll;
    private final TextView tvNotifHint;
    private final LinearLayout notifContainer;
    private final Map<String, Tile> tiles = new LinkedHashMap<>();

    private int brightnessValue = 128;
    private boolean sbTouching = false;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            updateClock();
            main.postDelayed(this, 15000);
        }
    };
    private final Runnable notifListener = () -> {
        if (Looper.myLooper() == Looper.getMainLooper()) refreshNotifs();
        else main.post(this::refreshNotifs);
    };

    public ShadePanel(Context wc, Context app, Shell.QuickState state, Listener l) {
        super(wc);
        this.wc = wc;
        this.app = app;
        this.listener = l;
        setFocusable(true);
        setClickable(true);

        int screenW = wc.getResources().getDisplayMetrics().widthPixels;
        int screenH = wc.getResources().getDisplayMetrics().heightPixels;

        // scrim
        View scrim = new View(wc);
        scrim.setBackgroundColor(0x99000000);
        scrim.setOnClickListener(v -> l.onDismiss());
        addView(scrim, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // card
        LinearLayout card = new LinearLayout(wc);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(0xF5161D2E);
        cardBg.setCornerRadius(Util.dp(wc, 24));
        cardBg.setStroke(Math.max(1, Util.dp(wc, 1)), 0x33FFFFFF);
        card.setBackground(cardBg);
        card.setClickable(true);
        card.setPadding(Util.dp(wc, 14), Util.dp(wc, 8), Util.dp(wc, 14), Util.dp(wc, 10));

        // top drag handle
        View handle = new View(wc);
        GradientDrawable hb = new GradientDrawable();
        hb.setColor(0x59FFFFFF);
        hb.setCornerRadius(Util.dp(wc, 2));
        handle.setBackground(hb);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(Util.dp(wc, 36), Util.dp(wc, 4));
        hlp.gravity = Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = Util.dp(wc, 10);
        card.addView(handle, hlp);

        // header: clock + date + close
        LinearLayout header = new LinearLayout(wc);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout clockCol = new LinearLayout(wc);
        clockCol.setOrientation(LinearLayout.VERTICAL);
        tvTime = new TextView(wc);
        tvTime.setTextColor(0xFFFFFFFF);
        tvTime.setTextSize(26);
        tvTime.getPaint().setFakeBoldText(true);
        tvTime.setIncludeFontPadding(false);
        clockCol.addView(tvTime);

        tvDate = new TextView(wc);
        tvDate.setTextColor(0xFF94A3B8);
        tvDate.setTextSize(11.5f);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = Util.dp(wc, 2);
        clockCol.addView(tvDate, dlp);
        header.addView(clockCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView close = new TextView(wc);
        close.setText("收起");
        close.setTextColor(0xFFB9CCFF);
        close.setTextSize(13.5f);
        GradientDrawable closeBg = new GradientDrawable();
        closeBg.setColor(0x1F9DB8FF);
        closeBg.setCornerRadius(Util.dp(wc, 18));
        closeBg.setStroke(Math.max(1, Util.dp(wc, 1)), 0x4D9DB8FF);
        close.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), closeBg, null));
        int cph = Util.dp(wc, 14);
        int cpv = Util.dp(wc, 7);
        close.setPadding(cph, cpv, cph, cpv);
        close.setOnClickListener(v -> l.onDismiss());
        header.addView(close);
        card.addView(header);

        // scrollable content
        ScrollView sv = new ScrollView(wc);
        sv.setVerticalScrollBarEnabled(false);
        sv.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        int scrollH = Math.max(Util.dp(wc, 220), screenH - Util.dp(wc, 130));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, scrollH);
        slp.topMargin = Util.dp(wc, 8);
        card.addView(sv, slp);

        LinearLayout content = new LinearLayout(wc);
        content.setOrientation(LinearLayout.VERTICAL);
        sv.addView(content, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));

        // quick tiles: customisable order / visibility (Prefs), 4 tiles per row
        List<String> tileIds = new Prefs(app).enabledTiles();
        if (!tileIds.isEmpty()) {
            LinearLayout grid = new LinearLayout(wc);
            grid.setOrientation(LinearLayout.VERTICAL);
            LinearLayout row = null;
            for (int i = 0; i < tileIds.size(); i++) {
                String id = tileIds.get(i);
                if (i % 4 == 0) {
                    row = new LinearLayout(wc);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                    if (i > 0) rlp.topMargin = Util.dp(wc, 8);
                    grid.addView(row, rlp);
                }
                row.addView(buildTile(id, Shell.tileLabel(id)), tileLp());
            }
            // pad the last row with empty cells so every tile keeps the same width
            int rem = tileIds.size() % 4;
            if (rem != 0) {
                for (int i = rem; i < 4; i++) row.addView(new View(wc), tileLp());
            }
            content.addView(grid, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }

        // brightness
        LinearLayout brightRow = new LinearLayout(wc);
        brightRow.setOrientation(LinearLayout.HORIZONTAL);
        brightRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams brlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        brlp.topMargin = Util.dp(wc, 12);
        brightRow.setLayoutParams(brlp);

        TextView brightLabel = new TextView(wc);
        brightLabel.setText("亮度");
        brightLabel.setTextColor(0xFFCBD5E1);
        brightLabel.setTextSize(13);
        brightRow.addView(brightLabel);

        sbBrightness = new SeekBar(wc);
        sbBrightness.setMax(100);
        sbBrightness.setProgressTintList(ColorStateList.valueOf(0xFF5B8CFF));
        sbBrightness.setThumbTintList(ColorStateList.valueOf(0xFF9DB8FF));
        sbBrightness.setProgressBackgroundTintList(ColorStateList.valueOf(0x33FFFFFF));
        LinearLayout.LayoutParams sblp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        sblp.setMarginStart(Util.dp(wc, 8));
        sblp.setMarginEnd(Util.dp(wc, 4));
        brightRow.addView(sbBrightness, sblp);

        tvBrightness = new TextView(wc);
        tvBrightness.setTextColor(0xFFCBD5E1);
        tvBrightness.setTextSize(12.5f);
        tvBrightness.setGravity(Gravity.END);
        tvBrightness.setMinWidth(Util.dp(wc, 38));
        brightRow.addView(tvBrightness);
        content.addView(brightRow);

        sbBrightness.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!fromUser) return;
                brightnessValue = Math.round(progress * 255f / 100f);
                tvBrightness.setText(progress + "%");
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { sbTouching = true; }
            @Override public void onStopTrackingTouch(SeekBar seekBar) {
                sbTouching = false;
                if (listener != null) listener.onSetBrightness(brightnessValue);
            }
        });

        // divider
        View divider = new View(wc);
        divider.setBackgroundColor(0x1FFFFFFF);
        LinearLayout.LayoutParams divlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, Util.dp(wc, 1)));
        divlp.topMargin = Util.dp(wc, 10);
        divlp.bottomMargin = Util.dp(wc, 8);
        content.addView(divider, divlp);

        // notifications header
        LinearLayout notifHeader = new LinearLayout(wc);
        notifHeader.setOrientation(LinearLayout.HORIZONTAL);
        notifHeader.setGravity(Gravity.CENTER_VERTICAL);

        TextView notifTitle = new TextView(wc);
        notifTitle.setText("通知");
        notifTitle.setTextColor(0xFFFFFFFF);
        notifTitle.setTextSize(14);
        notifTitle.getPaint().setFakeBoldText(true);
        notifHeader.addView(notifTitle);

        tvNotifCount = new TextView(wc);
        tvNotifCount.setTextColor(0xFF94A3B8);
        tvNotifCount.setTextSize(12);
        notifHeader.addView(tvNotifCount);

        View hSpacer = new View(wc);
        notifHeader.addView(hSpacer, new LinearLayout.LayoutParams(0, 1, 1f));

        btnClearAll = new TextView(wc);
        btnClearAll.setText("全部清除");
        btnClearAll.setTextColor(0xFF9DB8FF);
        btnClearAll.setTextSize(12.5f);
        int bph = Util.dp(wc, 8);
        int bpv = Util.dp(wc, 4);
        btnClearAll.setPadding(bph, bpv, bph, bpv);
        btnClearAll.setOnClickListener(v -> { if (listener != null) listener.onClearNotifications(); });
        notifHeader.addView(btnClearAll);
        content.addView(notifHeader);

        // access hint (clickable)
        tvNotifHint = new TextView(wc);
        tvNotifHint.setText("尚未开启通知读取权限 · 点此开启");
        tvNotifHint.setTextColor(0xFFF5C36B);
        tvNotifHint.setTextSize(12.5f);
        GradientDrawable hintBg = new GradientDrawable();
        hintBg.setColor(0x1FF5A524);
        hintBg.setCornerRadius(Util.dp(wc, 12));
        tvNotifHint.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), hintBg, null));
        int hph = Util.dp(wc, 12);
        int hpv = Util.dp(wc, 9);
        tvNotifHint.setPadding(hph, hpv, hph, hpv);
        tvNotifHint.setOnClickListener(v -> { if (listener != null) listener.onRequestNotifAccess(); });
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        hintLp.topMargin = Util.dp(wc, 8);
        content.addView(tvNotifHint, hintLp);

        notifContainer = new LinearLayout(wc);
        notifContainer.setOrientation(LinearLayout.VERTICAL);
        content.addView(notifContainer, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LayoutParams cardLp = new LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        cardLp.leftMargin = Util.dp(wc, 8);
        cardLp.rightMargin = Util.dp(wc, 8);
        cardLp.topMargin = Util.dp(wc, 8);
        addView(card, cardLp);

        setQuickState(state);
        refreshNotifs();
        updateClock();

        // slide-in animation
        card.setTranslationY(-Util.dp(wc, 36));
        card.setAlpha(0f);
        card.animate().translationY(0f).alpha(1f).setDuration(190)
                .setInterpolator(new DecelerateInterpolator()).start();
        scrim.setAlpha(0f);
        scrim.animate().alpha(1f).setDuration(160).start();
    }

    private LinearLayout.LayoutParams tileLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMarginStart(Util.dp(wc, 4));
        lp.setMarginEnd(Util.dp(wc, 4));
        return lp;
    }

    private View buildTile(final String id, String title) {
        LinearLayout box = new LinearLayout(wc);
        box.setOrientation(LinearLayout.VERTICAL);
        int ph = Util.dp(wc, 12);
        int pv = Util.dp(wc, 10);
        box.setPadding(ph, pv, ph, pv);

        final GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x1FFFFFFF);
        bg.setCornerRadius(Util.dp(wc, 16));
        box.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), bg, null));
        box.setClickable(true);

        TextView name = new TextView(wc);
        name.setText(title);
        name.setTextColor(0xFFFFFFFF);
        name.setTextSize(13.5f);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.getPaint().setFakeBoldText(true);
        box.addView(name);

        TextView state = new TextView(wc);
        state.setTextColor(0xFF94A3B8);
        state.setTextSize(11f);
        state.setSingleLine(true);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        slp.topMargin = Util.dp(wc, 2);
        box.addView(state, slp);

        final Tile t = new Tile();
        t.bg = bg;
        t.state = state;
        tiles.put(id, t);

        box.setOnClickListener(v -> {
            boolean next = !t.on;
            applyTile(id, next);
            if (listener != null) listener.onToggleTile(id, next);
        });
        return box;
    }

    private void applyTile(String id, boolean on) {
        Tile t = tiles.get(id);
        if (t == null) return;
        t.on = on;
        t.bg.setColor(on ? 0xFF2E63F0 : 0x1FFFFFFF);
        t.state.setText(on ? "已开启" : "已关闭");
        t.state.setTextColor(on ? 0xD9FFFFFF : 0xFF94A3B8);
    }

    /** Applies freshly read system state to all tiles and the brightness slider. */
    public void setQuickState(Shell.QuickState s) {
        if (s == null) return;
        applyTile(TILE_WIFI, s.wifi);
        applyTile(TILE_BT, s.bluetooth);
        applyTile(TILE_DND, s.dnd);
        applyTile(TILE_AIR, s.airplane);
        applyTile(TILE_ROTATE, s.autoRotate);
        applyTile(TILE_DARK, s.darkMode);
        applyTile(TILE_LOCATION, s.location);
        applyTile(TILE_STAYAWAKE, s.stayAwake);
        brightnessValue = s.brightness;
        if (!sbTouching) {
            int p = Math.round(s.brightness * 100f / 255f);
            sbBrightness.setProgress(p);
            tvBrightness.setText(p + "%");
        }
    }

    private void updateClock() {
        Calendar c = Calendar.getInstance();
        tvTime.setText(String.format(Locale.CHINA, "%02d:%02d",
                c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE)));
        String[] wd = {"周日", "周一", "周二", "周三", "周四", "周五", "周六"};
        tvDate.setText((c.get(Calendar.MONTH) + 1) + "月" + c.get(Calendar.DAY_OF_MONTH) + "日 "
                + wd[c.get(Calendar.DAY_OF_WEEK) - 1]);
    }

    public void refreshNotifs() {
        if (notifContainer == null) return;
        notifContainer.removeAllViews();

        boolean access = NotificationCollector.hasAccess(app);
        boolean connected = NotificationCollector.isConnected();
        List<NotificationCollector.Notif> list = NotificationCollector.getNotifs();

        tvNotifCount.setText(list.isEmpty() ? "" : " · " + list.size());
        btnClearAll.setVisibility(list.isEmpty() ? View.GONE : View.VISIBLE);
        tvNotifHint.setVisibility(access ? View.GONE : View.VISIBLE);

        if (list.isEmpty()) {
            TextView empty = new TextView(wc);
            empty.setText(access && !connected ? "通知服务连接中…" : "暂无通知");
            empty.setTextColor(0xFF94A3B8);
            empty.setTextSize(13);
            empty.setGravity(Gravity.CENTER);
            int ep = Util.dp(wc, 24);
            empty.setPadding(0, ep, 0, ep);
            notifContainer.addView(empty, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            return;
        }

        PackageManager pm = app.getPackageManager();
        int limit = Math.min(list.size(), 12);
        for (int i = 0; i < limit; i++) {
            notifContainer.addView(buildNotifRow(pm, list.get(i)));
        }
    }

    private View buildNotifRow(PackageManager pm, final NotificationCollector.Notif n) {
        LinearLayout row = new LinearLayout(wc);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int ph = Util.dp(wc, 10);
        int pv = Util.dp(wc, 8);
        row.setPadding(ph, pv, ph, pv);

        GradientDrawable rowBg = new GradientDrawable();
        rowBg.setColor(0x14FFFFFF);
        rowBg.setCornerRadius(Util.dp(wc, 14));
        row.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), rowBg, null));
        row.setClickable(true);
        row.setOnClickListener(v -> { if (listener != null) listener.onOpenNotification(n); });

        ImageView icon = new ImageView(wc);
        int isz = Util.dp(wc, 32);
        try {
            Drawable d = pm.getApplicationIcon(n.pkg);
            icon.setImageDrawable(d);
        } catch (Throwable ignored) { }
        row.addView(icon, new LinearLayout.LayoutParams(isz, isz));

        LinearLayout texts = new LinearLayout(wc);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tlp.setMarginStart(Util.dp(wc, 10));
        tlp.setMarginEnd(Util.dp(wc, 6));
        row.addView(texts, tlp);

        TextView title = new TextView(wc);
        title.setText(TextUtils.isEmpty(n.title) ? n.appLabel : n.title);
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(14);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(title);

        if (!TextUtils.isEmpty(n.text)) {
            TextView body = new TextView(wc);
            body.setText(n.text);
            body.setTextColor(0xFFCBD5E1);
            body.setTextSize(12);
            body.setMaxLines(2);
            body.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            blp.topMargin = Util.dp(wc, 1);
            texts.addView(body, blp);
        }

        String time = new SimpleDateFormat("HH:mm", Locale.CHINA).format(new Date(n.time));
        TextView meta = new TextView(wc);
        meta.setText(n.appLabel + " · " + time);
        meta.setTextColor(0xFF94A3B8);
        meta.setTextSize(11f);
        meta.setSingleLine(true);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = Util.dp(wc, 2);
        texts.addView(meta, mlp);

        TextView dismiss = new TextView(wc);
        dismiss.setText("×");
        dismiss.setTextColor(0xFF94A3B8);
        dismiss.setTextSize(18);
        dismiss.setGravity(Gravity.CENTER);
        int dp = Util.dp(wc, 10);
        dismiss.setPadding(dp, dp, dp, dp);
        dismiss.setClickable(true);
        dismiss.setOnClickListener(v -> {
            if (listener != null) listener.onDismissNotification(n);
        });
        row.addView(dismiss);

        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = Util.dp(wc, 7);
        row.setLayoutParams(rlp);
        return row;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        NotificationCollector.addListener(notifListener);
        main.removeCallbacks(ticker);
        main.postDelayed(ticker, 15000);
        refreshNotifs();
    }

    @Override
    protected void onDetachedFromWindow() {
        main.removeCallbacks(ticker);
        NotificationCollector.removeListener(notifListener);
        super.onDetachedFromWindow();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
            if (event.getAction() == KeyEvent.ACTION_UP && listener != null) listener.onDismiss();
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    /** Diagnostic only. */
    void debugTapTileForTest(String id, boolean on) {
        applyTile(id, on);
    }
}
