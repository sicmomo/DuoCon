package com.duo.gestures;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.DragEvent;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Pull-down panel shown on the lower display: a full-screen sheet with the user's app shortcuts
 * plus a live status strip (Wi-Fi, VPN, wireless debugging, active system toggles and app
 * notification icons). Notifications and quick settings are still handled by the native shade.
 */
public class ShadePanel extends FrameLayout {

    public interface Listener {
        void onDismiss();
        /**
         * Launch the selected app via the persistent bottom bar.
         * target is UPPER_DISPLAY / LOWER_DISPLAY (the user always picks the screen).
         */
        void onLaunchShortcut(String component, int target);
        /** Tapped the "添加应用" cell in the panel. */
        void onOpenSettings();
        /** Tapped the "开启通知图标" hint: open the system notification-access settings. */
        void onEnableNotificationAccess();
        /** Companion page asked for the "all files access" system screen. */
        void onOpenStorageSettings();
        /** Follow-finger swipe up: p = 1 fully open .. 0 fully collapsed, x = finger x. */
        void onCollapseMove(float p, float x);
        /** Released the swipe-up drag; dismiss = true finishes collapsing to closed. */
        void onCollapseRelease(float p, float x, boolean dismiss);
    }

    /** App shortcuts per row. */
    private static final int APP_COLS = 5;
    /** Collapsed panel shows 15 cells: 14 apps + the "展开更多" cell. */
    private static final int COLLAPSED_CELLS = 15;

    /** Corner radius of the sheet while it is being pulled down / dismissed (matches the system shade). */
    private static final float SHEET_RADIUS_DP = 30f;
    /** Maximum dimming of the app behind the sheet while it is opening. */
    private static final float SCRIM_MAX_ALPHA = 0.30f;
    /**
     * Light sheet palette, matched to the current lower-screen desktop (口袋掌游): a grey page with a
     * floating white rounded card inside it, instead of the old dark navy sheet.
     */
    /** Grey page behind the floating card (the sheet background). */
    private static final int[] PAGE_COLORS = {0xFFE7EAEE, 0xFFDCE0E5};
    /** The floating white card that holds the category row and the app grid. */
    private static final int[] SHEET_COLORS = {0xFFFEFEFE, 0xFFF5F7F8};
    /** Hairline border around the floating card. */
    private static final int SHEET_BORDER = 0xFFE2E6EA;
    /** Corner radius of the floating card, dp. */
    private static final float CARD_RADIUS_DP = 16f;
    /** Card side padding dp + outer margin dp + inner padding dp of the floating card. */
    private static final int CARD_PAD_X_DP = 8;
    private static final int CARD_MARGIN_X_DP = 6;
    private static final int INNER_PAD_X_DP = 10;
    /** Total horizontal inset from the screen edge to the grid area, dp. */
    private static final int GRID_INSET_DP = CARD_PAD_X_DP + CARD_MARGIN_X_DP + INNER_PAD_X_DP;
    /** Primary / secondary text on the light sheet. */
    private static final int TEXT_MAIN = 0xFF2A3138;
    private static final int TEXT_SUB = 0xFF6E7882;
    /** Idle capsule / chip surface. */
    private static final int SURFACE_IDLE = 0xFFEDF0F2;
    private static final int STROKE_IDLE = 0xFFD9DDE1;
    /** Teal accent (the desktop marks the focused tile with teal corner brackets). */
    private static final int ACCENT = 0xFF2AA79B;
    private static final int ACCENT_DEEP = 0xFF12857B;
    private static final int ACCENT_SOFT = 0x3322A699;
    /**
     * Every row of the collapsed grid must be fully visible, so the tile height is capped by the
     * height left over after the status strip, the category row, the launch bar and the row gaps.
     */
    private static final int VISIBLE_ROWS = 3;
    /** Fixed vertical chrome in dp: card top padding, status row, category row, launch bar, page padding. */
    private static final int CHROME_DP = 6 + 38 + 2 + 32 + 2 + 6 + 6 + 12;
    /** Vertical gap between grid rows, dp. */
    private static final int ROW_GAP_DP = 8;

    private final Context wc;
    private final Context app;
    private final Listener listener;
    private final int fallbackH;

    private LinearLayout appsPage;
    private LinearLayout topBar, timeBox, menuRow;
    private ScrollView appScroll;
    /** Both tabs live in this overlapping stack so a page switch can slide them horizontally. */
    private FrameLayout pageStack;
    private StickyTabsView tabs;
    private LinearLayout ctxHost;
    private float pageProgress = 0f;           // 0 = 全部应用 fully shown, 1 = 文档助手 fully shown
    private ValueAnimator pageAnimator;
    private VelocityTracker vt;
    private int cardPadXPx;
    private float sheetRadiusPx;
    /** Full-screen document reading: header hidden, sheet edge-to-edge (persists across collapse). */
    private boolean fullscreen = false;
    private TextView fsHint;
    private static final long FS_HINT_MS = 2800;
    /** In-console document reader ("文档助手"), a peer tab of the app grid. */
    private CompanionPanel companion;

    // Two peer tabs in the header row: 0 = 全部应用 (app grid), 1 = 文档助手 (document reader).
    private static final int PAGE_APPS = 0;
    private static final int PAGE_COMPANION = 1;
    private int page = PAGE_APPS;
    /** Away from the console (closed) for this long with no touch -> leave the companion session. */
    private static final long COMPANION_IDLE_MS = 30 * 60 * 1000L;
    private boolean consoleAttached = false;
    private long lastTouchAt = SystemClock.uptimeMillis();
    private final BroadcastReceiver sleepReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent == null || intent.getAction() == null) return;
            String a = intent.getAction();
            // Device went to sleep / screensaver: end the companion session like a long idle would.
            if (Intent.ACTION_SCREEN_OFF.equals(a) || Intent.ACTION_DREAMING_STARTED.equals(a)) {
                resetCompanionSession();
            }
        }
    };
    private final Runnable companionIdleReset = new Runnable() {
        @Override public void run() {
            if (!consoleAttached) resetCompanionSession();
        }
    };
    private boolean expanded;          // true: show every app of the active category
    private boolean appDragging;       // long-press drag of a tile in custom order is in progress

    // 口袋掌游-style sort radio menu (opens from the top-right button / gamepad Y)
    private View sortMenu;
    private LinearLayout sortMenuList;
    private int sortMenuIndex;

    // Persistent bottom "上屏启动(A) / 下屏启动(X)" bar. Selecting an app only moves the corner
    // brackets; a target button (or A / X on the gamepad) launches the selected app there.
    private View targetChooser;
    /** Floating white rounded card inside the grey page (category row + grid). */
    private LinearLayout sheetBody;

    // Caches for the app grid: rendered icons/colors and the sorted catalog are reused instead of
    // re-querying PackageManager and re-rendering 256px bitmaps on every page switch / re-open.
    private static final class IconCache {
        final Bitmap bitmap;
        final int color;
        IconCache(Bitmap bitmap, int color) {
            this.bitmap = bitmap;
            this.color = color;
        }
    }
    private final Map<String, IconCache> appIcons = new HashMap<>();
    private List<AppCatalog.Item> cachedCatalog;
    private String cachedCatalogKey;
    private boolean slideLayerOn;

    // gamepad focus over the grid cells (visible highlight border)
    private final List<View> focusCells = new ArrayList<>();
    private int focusIndex = -1;
    private View dragTarget;
    private TextView tvTime, tvDate, tvBattery;
    private BatteryView batteryIcon;

    // Native status-bar layout: app notification icons on the left, system status on the right.
    private HorizontalScrollView notifyScroll, statusScroll;
    private LinearLayout sysChips, notifyChips;
    private boolean statusEnabled = true;
    private boolean statusLoading;
    private boolean chipsCompact;      // true: chips show icons only (no labels)
    private boolean fitPosted;
    private StatusProbe.Status lastStatus;

    // pull-down animation state (rounded region expanding from the finger's x position)
    private View scrim;
    private LinearLayout card;
    private float revealP = 1f;
    private float revealAnchorX = 0f;
    private boolean revealShadowOff;
    private boolean chromeApplied;
    private boolean chromeAppliedFs;

    // swipe-up-to-collapse gesture state (follows the finger)
    private boolean swipeTrack = false;
    private boolean collapseActive = false;
    private float swipeDownX, swipeDownY;
    private long swipeDownTime;
    private float collapseP = 1f;
    private float collapseX = 0f;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable statusTicker = new Runnable() {
        @Override public void run() {
            refreshStatus();
            main.postDelayed(this, 5000);
        }
    };
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            updateClock();
            main.postDelayed(this, 15000);
        }
    };
    private final BroadcastReceiver batteryReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent != null) applyBatteryIntent(intent);
        }
    };

    public ShadePanel(Context wc, Context app, Listener l) {
        super(wc);
        this.wc = wc;
        this.app = app;
        this.listener = l;
        this.fallbackH = wc.getResources().getDisplayMetrics().heightPixels;
        setFocusable(true);
        setClickable(true);

        // dim layer behind the sheet; alpha follows the pull progress (like the system shade)
        scrim = new View(wc);
        scrim.setBackgroundColor(0xFF000000);
        scrim.setAlpha(0f);
        addView(scrim, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // full-screen sheet: a grey page with a floating white rounded card on it
        final int cardPadX = Util.dp(wc, CARD_PAD_X_DP);
        card = new LinearLayout(wc);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable cardBg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, PAGE_COLORS);
        card.setBackground(cardBg);
        card.setClickable(true);
        card.setPadding(cardPadX, Util.dp(wc, 6), cardPadX, 0);
        // Let the launch bar (negative margins) draw over the sheet's side padding, edge to edge.
        card.setClipToPadding(false);
        // The WHOLE sheet slides down from the top edge: its full-width visible height grows with
        // the pull progress (bottom edge follows the finger), with rounded bottom corners that
        // flatten out as it reaches full screen. No finger-x anchored bubble reveal.
        card.setClipToOutline(true);
        card.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline outline) {
                int vw = view.getWidth();
                int vh = view.getHeight();
                if (vw <= 0 || vh <= 0) {
                    outline.setEmpty();
                    return;
                }
                float p = revealP;
                if (p >= 0.999f) {
                    outline.setRect(0, 0, vw, vh);
                    return;
                }
                float visH = Math.max(1f, vh * p);
                float r = Math.min(Util.dp(wc, SHEET_RADIUS_DP), Math.min(vw, visH) * 0.5f);
                // Top corners are pushed above the viewport so only the moving bottom edge is round.
                outline.setRoundRect(0, (int) -r, vw, (int) visH, r);
            }
        });

        // Single compact top row: time (+date) on the left, live status chips in the middle,
        // battery on the right. The strip drops its labels (then the date) if space runs out.
        statusEnabled = new Prefs(app).panelStatusEnabled();
        topBar = new LinearLayout(wc);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(Util.dp(wc, 2), 0, Util.dp(wc, 2), 0);

        timeBox = new LinearLayout(wc);
        timeBox.setOrientation(LinearLayout.HORIZONTAL);
        timeBox.setGravity(Gravity.CENTER_VERTICAL);
        tvTime = new TextView(wc);
        tvTime.setTextColor(TEXT_MAIN);
        tvTime.setTextSize(15.5f);
        tvTime.getPaint().setFakeBoldText(true);
        tvTime.setIncludeFontPadding(false);
        timeBox.addView(tvTime);
        tvDate = new TextView(wc);
        tvDate.setTextColor(TEXT_SUB);
        tvDate.setTextSize(11f);
        tvDate.setIncludeFontPadding(false);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        dlp.setMarginStart(Util.dp(wc, 7));
        timeBox.addView(tvDate, dlp);
        topBar.addView(timeBox, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // Left side: app notification icons, like the native status bar.
        notifyScroll = new HorizontalScrollView(wc);
        notifyScroll.setHorizontalScrollBarEnabled(false);
        notifyScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        notifyChips = new LinearLayout(wc);
        notifyChips.setOrientation(LinearLayout.HORIZONTAL);
        notifyChips.setGravity(Gravity.CENTER_VERTICAL);
        notifyScroll.addView(notifyChips, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER_VERTICAL));
        LinearLayout.LayoutParams notifyLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        notifyLp.setMarginStart(Util.dp(wc, 7));
        notifyLp.setMarginEnd(Util.dp(wc, 7));
        topBar.addView(notifyScroll, notifyLp);

        // Right side: system status chips (Wi-Fi / VPN / wireless debugging / active toggles).
        statusScroll = new HorizontalScrollView(wc);
        statusScroll.setHorizontalScrollBarEnabled(false);
        statusScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        statusScroll.setClipToPadding(false);
        sysChips = new LinearLayout(wc);
        sysChips.setOrientation(LinearLayout.HORIZONTAL);
        sysChips.setGravity(Gravity.CENTER_VERTICAL);
        statusScroll.addView(sysChips, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER_VERTICAL));
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT);
        statusLp.setMarginEnd(Util.dp(wc, 7));
        topBar.addView(statusScroll, statusLp);

        LinearLayout batteryBox = new LinearLayout(wc);
        batteryBox.setOrientation(LinearLayout.HORIZONTAL);
        batteryBox.setGravity(Gravity.CENTER_VERTICAL);
        batteryIcon = new BatteryView(wc);
        batteryBox.addView(batteryIcon, new LinearLayout.LayoutParams(
                Util.dp(wc, 23), Util.dp(wc, 12)));
        tvBattery = new TextView(wc);
        tvBattery.setTextColor(TEXT_MAIN);
        tvBattery.setTextSize(12.5f);
        tvBattery.getPaint().setFakeBoldText(true);
        tvBattery.setIncludeFontPadding(false);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        blp.setMarginStart(Util.dp(wc, 5));
        batteryBox.addView(tvBattery, blp);
        topBar.addView(batteryBox, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        applyTopBarMode();
        card.addView(topBar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Util.dp(wc, 38)));

        // Floating white rounded card — the desktop's inner panel: tabs + page content.
        cardPadXPx = cardPadX;
        sheetRadiusPx = Util.dp(wc, Math.round(CARD_RADIUS_DP));
        sheetBody = new LinearLayout(wc);
        sheetBody.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bodyBg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, SHEET_COLORS);
        int innerPadX = Util.dp(wc, INNER_PAD_X_DP);
        bodyBg.setCornerRadius(sheetRadiusPx);
        bodyBg.setStroke(Math.max(1, Util.dp(wc, 1)), SHEET_BORDER);
        sheetBody.setBackground(bodyBg);
        sheetBody.setPadding(innerPadX, Util.dp(wc, 6), innerPadX, Util.dp(wc, 6));
        sheetBody.setClipToOutline(true);
        sheetBody.setElevation(Util.dp(wc, 3));
        sheetBody.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), sheetRadiusPx);
            }
        });
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        bodyLp.topMargin = Util.dp(wc, 2);
        bodyLp.bottomMargin = Util.dp(wc, 6);
        bodyLp.setMarginStart(Util.dp(wc, CARD_MARGIN_X_DP));
        bodyLp.setMarginEnd(Util.dp(wc, CARD_MARGIN_X_DP));
        card.addView(sheetBody, bodyLp);

        // Header row: two peer tabs ("全部应用" | "文档助手") plus the active tab's controls.
        menuRow = new LinearLayout(wc);
        menuRow.setOrientation(LinearLayout.HORIZONTAL);
        menuRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams menuLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Util.dp(wc, 32));
        menuLp.topMargin = Util.dp(wc, 2);
        sheetBody.addView(menuRow, menuLp);

        // Horizontal page stack: the app grid and the companion reader overlap here so a tab
        // switch can slide the outgoing page out and the incoming page in side by side.
        pageStack = new FrameLayout(wc);
        pageStack.setClipChildren(true);

        // Page 0: the app grid.
        appScroll = new ScrollView(wc);
        appScroll.setVerticalScrollBarEnabled(false);
        appScroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        appsPage = new LinearLayout(wc);
        appsPage.setOrientation(LinearLayout.VERTICAL);
        appsPage.setPadding(0, Util.dp(wc, 2), 0, Util.dp(wc, 4));
        appScroll.addView(appsPage, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        pageStack.addView(appScroll, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // Page 1: "文档助手", an in-console document reader (same white sheet, so it stays above
        // any dual-screen game window on the lower display). Right-hand tab next to 全部应用.
        companion = new CompanionPanel(wc, app, new CompanionPanel.Listener() {
            @Override public void onExitCompanion() {
                showPage(PAGE_APPS);
            }

            @Override public void onOpenStorageSettings() {
                if (listener != null) listener.onOpenStorageSettings();
            }

            @Override public void onHeaderChanged() {
                if (page == PAGE_COMPANION) {
                    if (ctxHost == null) rebuildMenu();
                    else rebuildHeaderRight();
                }
            }

            @Override public void onRequestFullscreen() {
                enterFullscreen();
            }
        });
        pageStack.addView(companion, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        sheetBody.addView(pageStack, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        try {
            IntentFilter sf = new IntentFilter(Intent.ACTION_SCREEN_OFF);
            sf.addAction(Intent.ACTION_DREAMING_STARTED);
            if (Build.VERSION.SDK_INT >= 33) {
                wc.registerReceiver(sleepReceiver, sf, Context.RECEIVER_NOT_EXPORTED);
            } else {
                wc.registerReceiver(sleepReceiver, sf);
            }
        } catch (Throwable ignored) { }

        addView(card, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        rebuildMenu();
        buildAppsPage();
        updateClock();
    }

    // ------------------------------------------------------------------ top row: clock / status / battery

    /** Notifications sit left of the flexible gap, system status right of it; both hide together. */
    private void applyTopBarMode() {
        if (topBar == null || timeBox == null) return;
        int vis = statusEnabled ? View.VISIBLE : View.GONE;
        if (statusScroll != null) statusScroll.setVisibility(vis);
        if (notifyScroll != null) notifyScroll.setVisibility(vis);
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) timeBox.getLayoutParams();
        if (lp != null) {
            lp.width = statusEnabled ? LinearLayout.LayoutParams.WRAP_CONTENT : 0;
            lp.weight = statusEnabled ? 0f : 1f;
            timeBox.setLayoutParams(lp);
        }
        if (!statusEnabled && tvDate != null) tvDate.setVisibility(View.VISIBLE);
    }

    private void scheduleFit() {
        if (fitPosted || !statusEnabled) return;
        fitPosted = true;
        main.post(() -> {
            fitPosted = false;
            fitStatusRow();
        });
    }

    /**
     * Keeps everything on one row when crowded: first the system chips drop their labels and show
     * icons only, then (if still too wide) the date is removed. Extra notification icons remain
     * reachable by scrolling the left group, never pushing the right group off screen.
     */
    private void fitStatusRow() {
        if (!statusEnabled || topBar == null || sysChips == null || notifyChips == null) return;
        int avail = topBar.getWidth() - topBar.getPaddingLeft() - topBar.getPaddingRight();
        if (avail <= 0) return;
        if (contentWidth() <= avail) return;
        if (!chipsCompact) {
            chipsCompact = true;
            applyStatus();              // rebuild chips in icon-only mode
        }
        if (contentWidth() > avail && tvDate != null && tvDate.getVisibility() == View.VISIBLE) {
            tvDate.setVisibility(View.GONE);
            scheduleFit();
        }
    }

    /** Width the row would need to show all labels, date and icons without any scrolling. */
    private int contentWidth() {
        int w = 0;
        for (int i = 0; i < topBar.getChildCount(); i++) {
            View v = topBar.getChildAt(i);
            ViewGroup.LayoutParams p = v.getLayoutParams();
            int margin = p instanceof LinearLayout.LayoutParams
                    ? ((LinearLayout.LayoutParams) p).getMarginStart()
                    + ((LinearLayout.LayoutParams) p).getMarginEnd() : 0;
            if (v == notifyScroll) w += measureUnspecified(notifyChips) + margin;
            else if (v == statusScroll) w += measureUnspecified(sysChips) + margin;
            else w += measureUnspecified(v) + margin;
        }
        return w;
    }

    private int measureUnspecified(View v) {
        if (v == null) return 0;
        v.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        return v.getMeasuredWidth();
    }

    private void updateClock() {
        Calendar c = Calendar.getInstance();
        if (tvTime != null) {
            tvTime.setText(String.format(Locale.CHINA, "%02d:%02d",
                    c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE)));
        }
        if (tvDate != null) {
            String[] wd = {"周日", "周一", "周二", "周三", "周四", "周五", "周六"};
            tvDate.setText((c.get(Calendar.MONTH) + 1) + "月" + c.get(Calendar.DAY_OF_MONTH) + "日 "
                    + wd[c.get(Calendar.DAY_OF_WEEK) - 1]);
        }
    }

    private void applyBatteryIntent(Intent intent) {
        int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        int status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        boolean charging = status == BatteryManager.BATTERY_STATUS_CHARGING
                || status == BatteryManager.BATTERY_STATUS_FULL;
        int pct = (scale > 0 && level >= 0) ? Math.round(level * 100f / scale) : 0;
        pct = Math.max(0, Math.min(100, pct));
        if (tvBattery != null) tvBattery.setText(pct + "%");
        if (batteryIcon != null) batteryIcon.set(pct, charging);
    }

    /** Small outlined battery with a proportional fill; turns green while charging, red when low. */
    private static class BatteryView extends View {
        private final Paint outline = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tip = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private int pct = 0;
        private boolean charging = false;

        BatteryView(Context c) {
            super(c);
            outline.setStyle(Paint.Style.STROKE);
        }

        void set(int pct, boolean charging) {
            this.pct = Math.max(0, Math.min(100, pct));
            this.charging = charging;
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            if (w <= 0 || h <= 0) return;
            float stroke = Math.max(2f, h * 0.09f);
            outline.setStrokeWidth(stroke);
            int frameCol = charging ? 0xFF4ADE80 : 0xFF5E6873;
            outline.setColor(frameCol);
            float tipW = Math.max(2f, w * 0.10f);
            float bodyR = w - tipW;
            float rad = h * 0.26f;
            rect.set(stroke * 0.5f, stroke * 0.5f, bodyR - stroke * 0.5f, h - stroke * 0.5f);
            canvas.drawRoundRect(rect, rad, rad, outline);
            tip.setColor(frameCol);
            rect.set(bodyR + stroke * 0.5f, h * 0.30f, w, h * 0.70f);
            canvas.drawRoundRect(rect, h * 0.1f, h * 0.1f, tip);
            float pad = stroke + Math.max(1f, h * 0.04f);
            float maxW = bodyR - stroke - pad * 2f;
            float fw = maxW * Math.max(0.05f, pct / 100f);
            int fillCol = charging ? 0xFF4ADE80 : (pct <= 20 ? 0xFFF87171 : TEXT_MAIN);
            fill.setColor(fillCol);
            rect.set(pad, pad, pad + fw, h - pad);
            float fr = Math.max(1f, rad - pad * 0.6f);
            canvas.drawRoundRect(rect, fr, fr, fill);
        }
    }

    // ------------------------------------------------------------------ status strip (system + notifications)

    /** Queries system status on a background thread (Shizuku shell) and updates the chips. */
    private void refreshStatus() {
        if (!statusEnabled || statusLoading) return;
        statusLoading = true;
        Bg.post(() -> {
            StatusProbe.Status st = StatusProbe.probe(app);
            main.post(() -> {
                statusLoading = false;
                lastStatus = st;
                applyStatus();
            });
        });
    }

    private void applyStatus() {
        if (sysChips == null) return;
        scheduleFit();
        sysChips.removeAllViews();
        StatusProbe.Status st = lastStatus;
        if (st == null) return;
        if (!st.available) {
            addChip(sysChips, R.drawable.ic_st_wifi, "状态需 Shizuku 授权", false, null);
            refreshNotifications();
            return;
        }
        if (st.wifiConnected) {
            String ssid = st.wifiSsid == null ? "" : st.wifiSsid;
            if (ssid.length() > 16) ssid = ssid.substring(0, 15) + "…";
            addChip(sysChips, R.drawable.ic_st_wifi,
                    ssid.isEmpty() ? "Wi‑Fi 已连接" : "Wi‑Fi · " + ssid, true, null);
        } else if (st.wifiOn) {
            addChip(sysChips, R.drawable.ic_st_wifi, "Wi‑Fi 未连接", false, null);
        } else {
            addChip(sysChips, R.drawable.ic_st_wifi, "Wi‑Fi 已关闭", false, null);
        }
        if (st.vpnOn) {
            String label = st.vpnLabel == null || st.vpnLabel.isEmpty() ? "已连接" : st.vpnLabel;
            addChip(sysChips, R.drawable.ic_st_vpn, "VPN · " + label, true, null);
        } else {
            addChip(sysChips, R.drawable.ic_st_vpn, "VPN 未连接", false, null);
        }
        if (st.wirelessDebugOn) {
            addChip(sysChips, R.drawable.ic_st_debug,
                    st.adbConnected ? "无线调试 · 已连接" : "无线调试 · 已开启", true, null);
        } else {
            addChip(sysChips, R.drawable.ic_st_debug, "无线调试 关", false, null);
        }
        if (st.airplaneOn) addChip(sysChips, R.drawable.ic_st_airplane, "飞行模式", true, null);
        if (st.btOn) addChip(sysChips, R.drawable.ic_st_bt, "蓝牙", true, null);
        if (st.dndOn) addChip(sysChips, R.drawable.ic_st_dnd, "勿扰", true, null);
        if (st.locationOn) addChip(sysChips, R.drawable.ic_st_location, "定位", true, null);
        if (!st.autoRotate) addChip(sysChips, R.drawable.ic_st_rotate, "方向锁定", true, null);
        if (st.darkMode) addChip(sysChips, R.drawable.ic_st_night, "深色模式", true, null);
        refreshNotifications();
    }

    /** Rebuilds the app notification icon row from the notification-listener snapshot. */
    void refreshNotifications() {
        if (notifyChips == null) return;
        scheduleFit();
        notifyChips.removeAllViews();
        if (!statusEnabled) return;
        if (!DuoNotificationListener.isEnabled(app)) {
            addChip(notifyChips, R.drawable.ic_st_bell, "开启通知图标", false, v -> {
                if (listener != null) listener.onEnableNotificationAccess();
            });
            return;
        }
        List<DuoNotificationListener.Entry> list = DuoNotificationListener.snapshot();
        if (list == null || list.isEmpty()) {
            addChip(notifyChips, R.drawable.ic_st_bell, "暂无通知", false, null);
            return;
        }
        PackageManager pm = app.getPackageManager();
        for (DuoNotificationListener.Entry e : list) {
            Drawable d = null;
            try { d = e.icon.loadDrawable(app); } catch (Throwable ignored) { }
            if (d != null) {
                d = d.mutate();
                try { d.setTint(0xFF4E5A66); } catch (Throwable ignored) { }
            } else {
                try { d = pm.getApplicationIcon(e.pkg); } catch (Throwable ignored) { }
            }
            if (d == null) continue;
            ImageView iv = new ImageView(wc);
            iv.setImageDrawable(d);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(Util.dp(wc, 12));
            bg.setColor(SURFACE_IDLE);
            iv.setBackground(bg);
            int pad = Util.dp(wc, 5);
            iv.setPadding(pad, pad, pad, pad);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    Util.dp(wc, 26), Util.dp(wc, 26));
            lp.setMarginEnd(Util.dp(wc, 5));
            notifyChips.addView(iv, lp);
        }
    }

    private void addChip(LinearLayout parent, int iconRes, String text, boolean on,
                         View.OnClickListener click) {
        LinearLayout box = new LinearLayout(wc);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(Util.dp(wc, 12));
        bg.setColor(on ? ACCENT_SOFT : SURFACE_IDLE);
        box.setBackground(bg);
        int ph = Util.dp(wc, chipsCompact ? 6 : 7), pv = Util.dp(wc, 4);
        box.setPadding(ph, pv, ph, pv);
        ImageView iv = new ImageView(wc);
        iv.setImageResource(iconRes);
        iv.setImageTintList(ColorStateList.valueOf(on ? ACCENT_DEEP : TEXT_SUB));
        box.addView(iv, new LinearLayout.LayoutParams(Util.dp(wc, 13), Util.dp(wc, 13)));
        if (chipsCompact) {
            box.setContentDescription(text);
        } else {
            TextView tv = new TextView(wc);
            tv.setText(text);
            tv.setTextColor(on ? ACCENT_DEEP : TEXT_SUB);
            tv.setTextSize(11f);
            tv.setIncludeFontPadding(false);
            tv.setSingleLine(true);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            tlp.setMarginStart(Util.dp(wc, 4));
            box.addView(tv, tlp);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMarginEnd(Util.dp(wc, chipsCompact ? 4 : 6));
        if (click != null) {
            box.setClickable(true);
            box.setOnClickListener(click);
        }
        parent.addView(box, lp);
    }

    /**
     * Whole-sheet slide-down used while the top edge is being pulled down (and while a bottom
     * swipe-up collapses it again). p = 0..1 is the open progress: the sheet keeps its full width
     * and its bottom edge moves down with the finger; a small translation adds a sliding feel.
     * A dark scrim behind it fades in with p.
     */
    public void applyReveal(float p, float anchorX) {
        p = Math.max(0f, Math.min(1f, p));
        boolean changed = Math.abs(p - revealP) >= 0.0005f;
        revealP = p;
        revealAnchorX = anchorX;
        if (scrim != null) scrim.setAlpha(SCRIM_MAX_ALPHA * p);
        if (changed && card != null) {
            // While the sheet is sliding, drop the floating card's soft shadow: re-blurring it
            // behind a rounded clip every frame is the expensive part on the lower display.
            boolean shadowOff = p < 0.999f;
            if (sheetBody != null && shadowOff != revealShadowOff) {
                revealShadowOff = shadowOff;
                sheetBody.setElevation((shadowOff || fullscreen) ? 0f : Util.dp(wc, 3));
            }
            card.setTranslationY(-Util.dp(wc, 36) * (1f - p));
            card.invalidateOutline();
        }
    }

    // ------------------------------------------------------------------ header row: title + order menu

    /**
     * Header row: the two peer tabs (drawn by {@link StickyTabsView} so the teal pill can slide
     * and stretch between them) plus the right-hand controls of the active tab.
     */
    private void rebuildMenu() {
        if (menuRow == null) return;
        if (tabs == null) {
            tabs = new StickyTabsView(wc);
            tabs.setOnTabClickListener(this::onTabClicked);
            menuRow.addView(tabs, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, Util.dp(wc, 30)));
        }
        if (pageAnimator == null || !pageAnimator.isRunning()) {
                // Only snap the pill when the pages actually rest on the logical tab; while a
                // switch is being prepared (commitPageState before animatePageTo) or a drag is
                // in progress, the pill follows the page position from layoutPages() instead.
                float targetP = page == PAGE_COMPANION ? 1f : 0f;
                if (!consoleAttached || Math.abs(pageProgress - targetP) < 0.01f) {
                    tabs.setProgress(targetP);
                }
            }
        if (ctxHost == null) {
            ctxHost = new LinearLayout(wc);
            ctxHost.setOrientation(LinearLayout.HORIZONTAL);
            ctxHost.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, Util.dp(wc, 30), 1f);
            lp.setMarginStart(Util.dp(wc, 8));
            menuRow.addView(ctxHost, lp);
        }
        rebuildHeaderRight();
    }

    /** Tap on a header tab: switch page, or on the already-active 文档助手 tab go to its home. */
    private void onTabClicked(int idx) {
        if (idx == PAGE_COMPANION) {
            if (page == PAGE_COMPANION) {
                if (companion != null) companion.goHome();   // second tap: back to companion home
            } else {
                showPage(PAGE_COMPANION);
            }
        } else {
            showPage(PAGE_APPS);
        }
    }

    /** Rebuilds only the right-hand controls for the current tab (tabs themselves stay put). */
    private void rebuildHeaderRight() {
        if (ctxHost == null) return;
        ctxHost.removeAllViews();
        final boolean compPage = page == PAGE_COMPANION;
        if (compPage && companion != null) {
            // Right-hand side: this companion screen's own compact controls
            // (浏览文件 / path + ‹ / file name + ‹ + A- A+ / 全屏).
            companion.bindHeaderControls(ctxHost);
            return;
        }
        ctxHost.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        final Prefs p = new Prefs(app);
        TextView sort = tabPill("排序：" + AppCatalog.sortShort(p.sortMode()) + " ▾", false);
        sort.setBackground(strokePill(0xFFFFFFFF, STROKE_IDLE, 15));
        sort.setOnClickListener(v -> toggleSortMenu());
        ctxHost.addView(sort, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, Util.dp(wc, 30)));
    }

    /** Right-hand controls fade back in after a tab switch while the pages are sliding. */
    private void rebuildHeaderRightFade() {
        rebuildHeaderRight();
        if (ctxHost != null) {
            ctxHost.setTranslationX(0f);
            ctxHost.setAlpha(0f);
            ctxHost.animate().alpha(1f).setDuration(170).start();
        }
    }

    /** Tab pill: filled teal when selected, soft grey when not. */
    private TextView tabPill(String text, boolean active) {
        TextView tv = new TextView(wc);
        tv.setText(text);
        tv.setTextSize(12.5f);
        tv.setTextColor(active ? 0xFFFFFFFF : TEXT_MAIN);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        tv.setIncludeFontPadding(false);
        tv.getPaint().setFakeBoldText(active);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(Util.dp(wc, 15));
        bg.setColor(active ? ACCENT : SURFACE_IDLE);
        tv.setBackground(bg);
        int px = Util.dp(wc, 12);
        tv.setPadding(px, 0, px, 0);
        tv.setClickable(true);
        return tv;
    }

    private GradientDrawable strokePill(int fill, int stroke, int radiusDp) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(Util.dp(wc, radiusDp));
        bg.setColor(fill);
        bg.setStroke(Math.max(1, Util.dp(wc, 1)), stroke);
        return bg;
    }

    // ------------------------------------------------------------------ pages: 全部应用 / 文档助手

    /** Switches between the two peer tabs (animated slide) without discarding either tab's state. */
    private void showPage(int target) {
        if (target == page) return;
        commitPageState(target);
        float targetP = target == PAGE_COMPANION ? 1f : 0f;
        if (!consoleAttached || pageStack == null || pageStack.getWidth() <= 0) {
            settlePage(targetP);
        } else {
            animatePageTo(targetP);
        }
    }

    /** Applies the logical page switch (side effects) before its slide animation runs. */
    private void commitPageState(int target) {
        closeSortMenu();
        closeTargetChooser();
        int from = page;
        if (from == PAGE_COMPANION && companion != null) companion.onPageHidden();
        page = target;
        if (target == PAGE_COMPANION && companion != null) {
            companion.onConsoleShown();
        } else if (target == PAGE_APPS) {
            boolean wasExpanded = expanded;
            expanded = false;
            focusIndex = 0;
            // The app grid is kept alive between tabs; only the expanded view needs a rebuild to
            // fold back to the compact 3-row layout. Skipping the rebuild avoids re-loading icons
            // and re-creating the grid right as the slide animation starts (the old hitch).
            if (wasExpanded || appsPage.getChildCount() == 0) buildAppsPage();
            else updateFocus();
        }
        rebuildHeaderRightFade();
    }

    /**
     * Positions both pages for horizontal progress p (0 = 全部应用, 1 = 文档助手). Values slightly
     * outside 0..1 are allowed while finger-dragging past an edge (rubber band).
     */
    private void layoutPages(float p) {
        pageProgress = p;
        if (pageStack == null) return;
        int w = pageStack.getWidth();
        boolean compVis = p > 0.0005f;
        boolean appsVis = p < 0.9995f;
        if (companion != null) {
            companion.setVisibility(compVis ? View.VISIBLE : View.INVISIBLE);
            if (w > 0) companion.setTranslationX((1f - p) * w);
        }
        if (appScroll != null) {
            appScroll.setVisibility(appsVis ? View.VISIBLE : View.INVISIBLE);
            if (w > 0) appScroll.setTranslationX(-p * w);
        }
        if (tabs != null) tabs.setProgress(Math.max(0f, Math.min(1f, p)));
    }

    /** Rasterises the app grid into one hardware layer while the pages slide, so dragging does
     *  not re-record 15 custom-drawn cards every frame on the lower display's GPU. */
    private void setSlideLayer(boolean on) {
        if (slideLayerOn == on) return;
        slideLayerOn = on;
        if (appScroll != null) {
            appScroll.setLayerType(on ? View.LAYER_TYPE_HARDWARE : View.LAYER_TYPE_NONE, null);
        }
    }

    /** Snaps the pages to a resting position (no animation). */
    private void settlePage(float p) {
        cancelPageAnim();
        layoutPages(p);
        setSlideLayer(false);
    }

    private void animatePageTo(final float targetP) {
        cancelPageAnim();
        final float start = pageProgress;
        if (Math.abs(start - targetP) < 0.001f) {
            settlePage(targetP);
            return;
        }
        setSlideLayer(true);
        float dist = Math.min(1f, Math.abs(targetP - Math.max(0f, Math.min(1f, start))));
        ValueAnimator a = ValueAnimator.ofFloat(start, targetP);
        a.setDuration((long) (190 + 110 * dist));
        a.setInterpolator(new PathInterpolator(0.2f, 0.0f, 0.15f, 1f));
        a.addUpdateListener(anim -> layoutPages((float) anim.getAnimatedValue()));
        a.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (pageAnimator == animation) {
                    pageAnimator = null;
                    settlePage(targetP);
                }
            }
        });
        pageAnimator = a;
        a.start();
    }

    private void cancelPageAnim() {
        if (pageAnimator != null) {
            ValueAnimator a = pageAnimator;
            pageAnimator = null;
            a.cancel();
        }
    }

    // ------------------------------------------------------------------ full-screen reading

    /** Reader header "全屏" button: expand the open document to the whole lower display. */
    private void enterFullscreen() {
        if (fullscreen) return;
        if (companion == null || !companion.isReaderOpen()) return;
        fullscreen = true;
        applyFullscreenChrome(true);
        showFullscreenHint("从屏幕左 / 右边缘向内滑动可退出全屏");
        updateGestureExclusion();
    }

    private void exitFullscreen() {
        if (!fullscreen) return;
        fullscreen = false;
        applyFullscreenChrome(false);
        hideFullscreenHintNow();
        updateGestureExclusion();
    }

    /** Switches the sheet between the normal framed layout and edge-to-edge full-screen reading. */
    private void applyFullscreenChrome(boolean fs) {
        if (chromeApplied && chromeAppliedFs == fs) return;
        chromeApplied = true;
        chromeAppliedFs = fs;
        revealShadowOff = false;
        if (card != null) {
            int px = fs ? 0 : cardPadXPx;
            card.setPadding(px, fs ? 0 : Util.dp(wc, 6), px, 0);
        }
        if (topBar != null) topBar.setVisibility(fs ? View.GONE : View.VISIBLE);
        if (menuRow != null) menuRow.setVisibility(fs ? View.GONE : View.VISIBLE);
        if (sheetBody != null) {
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) sheetBody.getLayoutParams();
            int m = fs ? 0 : Util.dp(wc, CARD_MARGIN_X_DP);
            lp.setMarginStart(m);
            lp.setMarginEnd(m);
            lp.topMargin = fs ? 0 : Util.dp(wc, 2);
            lp.bottomMargin = fs ? 0 : Util.dp(wc, 6);
            sheetBody.setLayoutParams(lp);
            int ip = fs ? 0 : Util.dp(wc, INNER_PAD_X_DP);
            // Keep a hair of bottom padding in full-screen so the PDF page bar's rounded pills
            // are not clipped by the screen edge.
            sheetBody.setPadding(ip, fs ? 0 : Util.dp(wc, 6), ip, Util.dp(wc, 6));
            sheetRadiusPx = fs ? 0f : Util.dp(wc, Math.round(CARD_RADIUS_DP));
            GradientDrawable bg;
            if (fs) {
                bg = new GradientDrawable();
                bg.setColor(0xFFFFFFFF);
                bg.setCornerRadius(0f);
            } else {
                bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, SHEET_COLORS);
                bg.setCornerRadius(sheetRadiusPx);
                bg.setStroke(Math.max(1, Util.dp(wc, 1)), SHEET_BORDER);
            }
            sheetBody.setBackground(bg);
            sheetBody.setElevation(fs ? 0f : Util.dp(wc, 3));
            sheetBody.invalidateOutline();
        }
        if (companion != null) companion.setFullscreenChrome(fs);
    }

    private final Runnable hideFsHintRunnable = new Runnable() {
        @Override public void run() {
            if (fsHint == null) return;
            fsHint.animate().cancel();
            fsHint.animate().alpha(0f).setDuration(260).withEndAction(() -> {
                if (fsHint != null) fsHint.setVisibility(View.GONE);
            }).start();
        }
    };

    private void showFullscreenHint(String text) {
        if (fsHint == null) {
            fsHint = new TextView(wc);
            fsHint.setTextColor(0xFFFFFFFF);
            fsHint.setTextSize(12.5f);
            fsHint.setGravity(Gravity.CENTER);
            fsHint.setSingleLine(true);
            fsHint.setIncludeFontPadding(false);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xCC1F252B);
            bg.setCornerRadius(Util.dp(wc, 16));
            fsHint.setBackground(bg);
            int ph = Util.dp(wc, 14), pv = Util.dp(wc, 8);
            fsHint.setPadding(ph, pv, ph, pv);
            fsHint.setElevation(Util.dp(wc, 4));
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
            lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            lp.topMargin = Util.dp(wc, 14);
            addView(fsHint, lp);
        }
        fsHint.animate().cancel();
        fsHint.setText(text);
        fsHint.setAlpha(1f);
        fsHint.setVisibility(View.VISIBLE);
        main.removeCallbacks(hideFsHintRunnable);
        main.postDelayed(hideFsHintRunnable, FS_HINT_MS);
    }

    private void hideFullscreenHintNow() {
        main.removeCallbacks(hideFsHintRunnable);
        if (fsHint != null) {
            fsHint.animate().cancel();
            fsHint.setVisibility(View.GONE);
        }
    }

    /**
     * While reading full-screen, ask the system's edge-back gesture not to steal touches that
     * start on the left / right screen edges, so an inward swipe from either edge reliably
     * reaches this panel and exits full-screen.
     */
    private void updateGestureExclusion() {
        if (Build.VERSION.SDK_INT < 29) return;
        try {
            if (!fullscreen) {
                setSystemGestureExclusionRects(Collections.emptyList());
                return;
            }
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) {
                if (consoleAttached) post(this::updateGestureExclusion);
                return;
            }
            int ew = Util.dp(wc, 30);
            List<Rect> rs = new ArrayList<>();
            rs.add(new Rect(0, 0, ew, h));
            rs.add(new Rect(w - ew, 0, w, h));
            setSystemGestureExclusionRects(rs);
        } catch (Throwable ignored) { }
    }

    /** True when keeping the cached panel is worthwhile (an open companion document). */
    public boolean hasCompanionSession() {
        return companion != null && companion.hasSession();
    }

    /**
     * Ends the companion session: closes the open document and returns to the 全部应用 tab.
     * Called after a long untouched idle with the console closed, on screen off / standby.
     */
    private void resetCompanionSession() {
        main.removeCallbacks(companionIdleReset);
        boolean dirty = page == PAGE_COMPANION || fullscreen || (companion != null && companion.hasSession());
        if (!dirty) return;
        if (fullscreen) {
            fullscreen = false;
            applyFullscreenChrome(false);
            hideFullscreenHintNow();
            updateGestureExclusion();
        }
        cancelPageAnim();
        page = PAGE_APPS;
        if (companion != null) companion.resetSession();
        if (consoleAttached) {
            settlePage(0f);
            expanded = false;
            focusIndex = 0;
            rebuildMenu();
            buildAppsPage();
        }
    }

    /** Called by GestureService when the black-screen standby starts. */
    public void resetCompanionForStandby() {
        main.post(this::resetCompanionSession);
    }

    // ------------------------------------------------------------------ sort radio menu (口袋掌游 style)

    /** Dark rounded radio list, same six orders as the reference launcher plus custom order. */
    private void toggleSortMenu() {
        if (sortMenu != null) { closeSortMenu(); return; }
        final Prefs p = new Prefs(app);
        sortMenuIndex = 0;
        for (int i = 0; i < AppCatalog.SORT_VALUES.length; i++) {
            if (AppCatalog.SORT_VALUES[i].equals(p.sortMode())) sortMenuIndex = i;
        }

        FrameLayout overlay = new FrameLayout(wc);
        overlay.setClickable(true);
        overlay.setOnClickListener(v -> closeSortMenu());

        LinearLayout box = new LinearLayout(wc);
        box.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFFFFFFFF);
        bg.setCornerRadius(Util.dp(wc, 14));
        bg.setStroke(Math.max(1, Util.dp(wc, 1)), 0xFFD3D8DD);
        box.setBackground(bg);
        int pad = Util.dp(wc, 9);
        box.setPadding(pad, pad, pad, pad);
        box.setClickable(true);
        sortMenuList = box;

        for (int i = 0; i < AppCatalog.SORT_VALUES.length; i++) {
            final String mode = AppCatalog.SORT_VALUES[i];
            LinearLayout row = new LinearLayout(wc);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setClickable(true);
            row.setOnClickListener(v -> applySortMode(mode));

            TextView radio = new TextView(wc);
            radio.setGravity(Gravity.CENTER);
            radio.setTextColor(TEXT_MAIN);
            radio.setTextSize(11f);
            radio.setIncludeFontPadding(false);
            GradientDrawable rb = new GradientDrawable();
            rb.setShape(GradientDrawable.OVAL);
            radio.setBackground(rb);
            row.addView(radio, new LinearLayout.LayoutParams(Util.dp(wc, 19), Util.dp(wc, 19)));

            TextView tv = new TextView(wc);
            tv.setText(AppCatalog.SORT_LABELS[i]);
            tv.setTextSize(13f);
            tv.setTextColor(TEXT_MAIN);
            tv.setSingleLine(true);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            tlp.setMarginStart(Util.dp(wc, 10));
            row.addView(tv, tlp);
            int pv = Util.dp(wc, 6);
            row.setPadding(pv, pv, pv, pv);
            box.addView(row, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }

        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                Util.dp(wc, 240), FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        blp.topMargin = Util.dp(wc, 90);
        blp.setMarginEnd(Util.dp(wc, 18));
        overlay.addView(box, blp);
        addView(overlay, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        sortMenu = overlay;
        highlightSortMenu();
    }

    private void highlightSortMenu() {
        if (sortMenuList == null) return;
        for (int i = 0; i < sortMenuList.getChildCount(); i++) {
            LinearLayout row = (LinearLayout) sortMenuList.getChildAt(i);
            TextView radio = (TextView) row.getChildAt(0);
            boolean on = i == sortMenuIndex;
            GradientDrawable rb = (GradientDrawable) radio.getBackground();
            rb.setColor(on ? ACCENT : 0xFFB6C0C8);
            radio.setText(on ? "✓" : "");
            GradientDrawable sel = new GradientDrawable();
            sel.setCornerRadius(Util.dp(wc, 9));
            sel.setColor(i == sortMenuIndex ? ACCENT_SOFT : 0x00000000);
            row.setBackground(sel);
        }
    }

    private void moveSortMenu(int dir) {
        int n = AppCatalog.SORT_VALUES.length;
        sortMenuIndex = (sortMenuIndex + dir + n) % n;
        highlightSortMenu();
    }

    private void closeSortMenu() {
        if (sortMenu != null) {
            removeView(sortMenu);
            sortMenu = null;
        }
        sortMenuList = null;
    }

    private void applySortMode(String mode) {
        Prefs p = new Prefs(app);
        if (AppCatalog.SORT_CUSTOM.equals(mode)) {
            // Preserve a remembered order; only append apps that are new since it was written.
            List<String> full = new ArrayList<>();
            for (AppCatalog.Item it : AppCatalog.load(app, p)) full.add(it.component);
            List<String> saved = p.customOrder();
            if (!saved.containsAll(full) || saved.size() != full.size()) {
                List<String> merged = new ArrayList<>(saved);
                for (String c : full) if (!merged.contains(c)) merged.add(c);
                p.setCustomOrder(merged);
            }
        }
        p.setSortMode(mode);
        closeSortMenu();
        expanded = false;
        focusIndex = 0;
        rebuildMenu();
        buildAppsPage();
    }

    private void cycleSort() {
        String cur = new Prefs(app).sortMode();
        int idx = 0;
        for (int i = 0; i < AppCatalog.SORT_VALUES.length; i++) {
            if (AppCatalog.SORT_VALUES[i].equals(cur)) idx = i;
        }
        applySortMode(AppCatalog.SORT_VALUES[(idx + 1) % AppCatalog.SORT_VALUES.length]);
    }

    // ------------------------------------------------------------------ launch target (remembered)

    /** Opens an app on the chosen display and remembers that display for this app only. */
    private void launchTo(String comp, int display) {
        if (comp == null) return;
        new Prefs(app).setShadeTargetFor(comp, display);
        if (listener != null) listener.onLaunchShortcut(comp, display);
    }

    /**
     * Long-press chooser to change the screen this app opens on. Only the two large options are
     * shown, with the currently remembered screen highlighted. Drawn in-panel so it works over
     * the overlay.
     */
    private void showTargetChooser(final String comp, final String label) {
        if (targetChooser != null) { closeTargetChooser(); return; }
        final int current = new Prefs(app).shadeTargetFor(comp);
        FrameLayout overlay = new FrameLayout(wc);
        overlay.setBackgroundColor(0x66000000);
        overlay.setClickable(true);
        overlay.setOnClickListener(v -> closeTargetChooser());

        LinearLayout box = new LinearLayout(wc);
        box.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFFFFFFFF);
        bg.setCornerRadius(Util.dp(wc, 18));
        bg.setStroke(Math.max(1, Util.dp(wc, 1)), 0xFFD3D8DD);
        box.setBackground(bg);
        int pad = Util.dp(wc, 14);
        box.setPadding(pad, pad, pad, pad);
        box.setClickable(true);

        String[] names = {"打开到上屏", "打开到下屏"};
        final int[] ids = {Prefs.UPPER_DISPLAY, Prefs.LOWER_DISPLAY};
        for (int i = 0; i < 2; i++) {
            final int display = ids[i];
            boolean selected = display == current;
            TextView row = new TextView(wc);
            row.setText(names[i]);
            row.setTextSize(18f);
            row.getPaint().setFakeBoldText(selected);
            row.setTextColor(selected ? ACCENT_DEEP : TEXT_MAIN);
            row.setGravity(Gravity.CENTER);
            row.setSingleLine(true);
            row.setIncludeFontPadding(false);
            GradientDrawable rbg = new GradientDrawable();
            rbg.setCornerRadius(Util.dp(wc, 15));
            rbg.setColor(selected ? ACCENT_SOFT : 0xFFF2F4F6);
            rbg.setStroke(Math.max(1, Util.dp(wc, 1)), selected ? 0x662AA79B : 0xFFE2E6EA);
            row.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22000000), rbg, null));
            row.setClickable(true);
            row.setOnClickListener(v -> {
                closeTargetChooser();
                launchTo(comp, display);
            });
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    Util.dp(wc, 400), Util.dp(wc, 78));
            if (i > 0) rlp.topMargin = Util.dp(wc, 12);
            box.addView(row, rlp);
        }

        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        blp.gravity = Gravity.CENTER;
        overlay.addView(box, blp);
        addView(overlay, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        targetChooser = overlay;
    }

    private void closeTargetChooser() {
        if (targetChooser == null) return;
        try { removeView(targetChooser); } catch (Throwable ignored) { }
        targetChooser = null;
    }

    // ------------------------------------------------------------------ app page

    /** Cache key for the sorted launcher catalog (sort mode + custom order + usage stats). */
    private static String catalogKey(Prefs p) {
        return p.sortMode() + "|" + p.customOrder() + "|" + p.appStatsKey();
    }

    private void buildAppsPage() {
        appsPage.removeAllViews();
        focusCells.clear();
        dragTarget = null;
        final Prefs p = new Prefs(app);
        String key = catalogKey(p);
        if (cachedCatalog == null || !key.equals(cachedCatalogKey)) {
            cachedCatalog = AppCatalog.load(app, p);
            cachedCatalogKey = key;
        }
        List<AppCatalog.Item> items = cachedCatalog;
        PackageManager pm = app.getPackageManager();
        if (items.isEmpty()) {
            focusIndex = -1;
            TextView hint = new TextView(wc);
            hint.setText("没有可启动的应用");
            hint.setTextColor(TEXT_SUB);
            hint.setTextSize(12.5f);
            hint.setPadding(Util.dp(wc, 4), Util.dp(wc, 14), Util.dp(wc, 4), Util.dp(wc, 8));
            appsPage.addView(hint, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            return;
        }
        // Cards use the DuoDesktop launcher style (colored rounded card + icon + darkened name strip).
        int screenW = wc.getResources().getDisplayMetrics().widthPixels;
        int screenH = wc.getResources().getDisplayMetrics().heightPixels;
        int cellGap = Util.dp(wc, 4);
        int cellW = Math.max(1, (screenW - 2 * Util.dp(wc, GRID_INSET_DP) - 2 * APP_COLS * cellGap) / APP_COLS);
        // All VISIBLE_ROWS rows must fit without scrolling: cap the tile height by the vertical
        // space left after the status strip, category row, launch bar and the row gaps.
        int chrome = Util.dp(wc, CHROME_DP) + Util.dp(wc, ROW_GAP_DP) * (VISIBLE_ROWS - 1)
                + Util.dp(wc, 4);
        int maxCellH = Math.max(1, (screenH - chrome) / VISIBLE_ROWS);
        int cellH = Math.min(Math.round(cellW * 1.06f), maxCellH);
        boolean needMore = items.size() > COLLAPSED_CELLS - 1;
        int shown = expanded ? items.size()
                : Math.min(items.size(), COLLAPSED_CELLS - (needMore ? 1 : 0));
        List<View> cells = new ArrayList<>();
        for (int i = 0; i < shown; i++) {
            AppCatalog.Item it = items.get(i);
            cells.add(buildAppCell(pm, it.component, it.label));
        }
        if (!expanded && needMore) {
            int rest = items.size() - shown;
            cells.add(buildActionCell(cellW, "⋯", "更多 " + rest,
                    v -> { expanded = true; buildAppsPage(); }));
        }
        if (expanded) {
            cells.add(buildActionCell(cellW, "⌃", "收起",
                    v -> { expanded = false; buildAppsPage(); }));
            cells.add(buildActionCell(cellW, "☰", "设置",
                    v -> { if (listener != null) listener.onOpenSettings(); }));
        }
        focusCells.addAll(cells);
        if (focusIndex < 0) focusIndex = 0;
        if (focusIndex >= focusCells.size()) focusIndex = focusCells.size() - 1;
        int total = cells.size();
        LinearLayout row = null;
        for (int i = 0; i < total; i++) {
            if (i % APP_COLS == 0) {
                row = new LinearLayout(wc);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                if (i > 0) rlp.topMargin = Util.dp(wc, 8);
                appsPage.addView(row, rlp);
            }
            row.addView(cells.get(i), cellLp(cellGap, cellW, cellH));
        }
        int rem = total % APP_COLS;
        if (rem != 0 && row != null) {
            for (int i = rem; i < APP_COLS; i++) {
                row.addView(new View(wc), cellLp(cellGap, cellW, cellH));
            }
        }
        updateFocus();
    }

    private LinearLayout.LayoutParams cellLp(int gap, int w, int h) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, h);
        lp.setMarginStart(gap);
        lp.setMarginEnd(gap);
        return lp;
    }

    private View buildAppCell(PackageManager pm, final String comp, String label) {
        AppCardView card = new AppCardView(wc);
        String pkg = comp.contains("/") ? comp.substring(0, comp.indexOf('/')) : comp;
        IconCache ic = appIcons.get(comp);
        if (ic == null) {
            Drawable d = loadActivityIcon(pm, comp);
            Bitmap bmp = IconStyle.renderIcon(d, 256);
            int color = IconStyle.tileColor(d, bmp, label, pkg);
            ic = new IconCache(bmp, color);
            appIcons.put(comp, ic);
        }
        card.setData(ic.bitmap, ic.color, label);
        card.setTag(comp);
        // Single tap opens straight to this app's remembered screen (upper by default) and records
        // it; long-press re-opens the two-option chooser to change this app's remembered screen.
        card.setOnClickListener(v -> launchTo(comp, new Prefs(app).shadeTargetFor(comp)));
        final boolean customSort = AppCatalog.SORT_CUSTOM.equals(new Prefs(app).sortMode());
        card.setOnLongClickListener(v -> {
            if (customSort) {
                // Long-press drags an icon onto another one; the new order is persisted immediately.
                appDragging = true;
                v.startDragAndDrop(ClipData.newPlainText("duo_app", comp),
                        new View.DragShadowBuilder(v), comp, 0);
            } else {
                showTargetChooser(comp, label);
            }
            return true;
        });
        if (customSort) {
            card.setOnDragListener((v, ev) -> onAppDrag(v, ev, comp));
        }
        return card;
    }

    private boolean onAppDrag(View v, DragEvent ev, String comp) {
        switch (ev.getAction()) {
            case DragEvent.ACTION_DRAG_STARTED:
                return ev.getLocalState() instanceof String;
            case DragEvent.ACTION_DRAG_ENTERED:
                dragTarget = v;
                updateFocus();
                return true;
            case DragEvent.ACTION_DRAG_EXITED:
                if (dragTarget == v) dragTarget = null;
                updateFocus();
                return true;
            case DragEvent.ACTION_DROP: {
                Object state = ev.getLocalState();
                if (state instanceof String) reorderCustom((String) state, comp);
                dragTarget = null;
                updateFocus();
                return true;
            }
            case DragEvent.ACTION_DRAG_ENDED:
                dragTarget = null;
                appDragging = false;
                updateFocus();
                return true;
            default:
                return true;
        }
    }

    /** Moves src right before dst in the persisted custom order (full app list, not just this tab). */
    private void reorderCustom(String src, String dst) {
        if (src == null || dst == null || src.equals(dst)) return;
        Prefs p = new Prefs(app);
        List<String> order = new ArrayList<>();
        for (AppCatalog.Item it : AppCatalog.load(app, p)) order.add(it.component);
        int from = order.indexOf(src);
        if (from < 0 || !order.contains(dst)) return;
        order.remove(from);
        int to = order.indexOf(dst);
        order.add(to < 0 ? order.size() : to, src);
        p.setCustomOrder(order);
        p.setSortMode(AppCatalog.SORT_CUSTOM);
        buildAppsPage();
    }

    private View buildActionCell(int cellW, String glyph, String label, View.OnClickListener click) {
        LinearLayout box = new LinearLayout(wc);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(SURFACE_IDLE);
        bg.setCornerRadius(24f / 218f * cellW);
        bg.setStroke(Math.max(1, Util.dp(wc, 2)), 0xFFB9C2CA, Util.dp(wc, 5), Util.dp(wc, 4));
        box.setBackground(new RippleDrawable(ColorStateList.valueOf(0x1A000000), bg, null));
        box.setTag(bg);
        box.setClickable(true);

        TextView plus = new TextView(wc);
        plus.setText(glyph);
        plus.setTextColor(TEXT_SUB);
        plus.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, cellW * 0.24f);
        plus.setGravity(Gravity.CENTER);
        plus.setIncludeFontPadding(false);
        box.addView(plus);

        TextView tv = new TextView(wc);
        tv.setText(label);
        tv.setTextColor(TEXT_SUB);
        tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, cellW * 30f / 218f);
        tv.setSingleLine(true);
        tv.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        llp.topMargin = Util.dp(wc, 4);
        box.addView(tv, llp);

        box.setOnClickListener(click);
        return box;
    }

    // ------------------------------------------------------------------ gamepad focus highlight

    /** The console no longer draws a selection frame: every tile is a plain touch target. */
    private void setCellHighlight(View v, boolean on) {
        if (v instanceof AppCardView) ((AppCardView) v).setHighlighted(false);
    }

    private void updateFocus() {
        for (int i = 0; i < focusCells.size(); i++) {
            View v = focusCells.get(i);
            setCellHighlight(v, i == focusIndex || v == dragTarget);
        }
    }

    private void moveFocus(int delta) {
        if (focusCells.isEmpty() || delta == 0) return;
        if (focusIndex < 0) focusIndex = 0;
        focusIndex = Math.max(0, Math.min(focusCells.size() - 1, focusIndex + delta));
        updateFocus();
        ensureFocusVisible();
    }

    private void activateFocus() {
        if (focusIndex >= 0 && focusIndex < focusCells.size()) {
            focusCells.get(focusIndex).performClick();
        }
    }

    /** Scrolls the grid so the gamepad-selected cell is fully visible when the list is expanded. */
    private void ensureFocusVisible() {
        if (appScroll == null || focusIndex < 0 || focusIndex >= focusCells.size()) return;
        View v = focusCells.get(focusIndex);
        if (!(v.getParent() instanceof View)) return;
        View row = (View) v.getParent();
        int top = row.getTop() + v.getTop();
        int bottom = top + v.getHeight();
        int sy = appScroll.getScrollY();
        int vh = appScroll.getHeight();
        int pad = Util.dp(wc, 10);
        int target = sy;
        if (top < sy + pad) target = Math.max(0, top - pad);
        else if (bottom > sy + vh - pad) target = bottom - vh + pad;
        if (target != sy) appScroll.smoothScrollTo(0, target);
    }

    private static Drawable loadActivityIcon(PackageManager pm, String comp) {
        try {
            ComponentName cn = ComponentName.unflattenFromString(comp);
            if (cn != null) return pm.getActivityIcon(cn);
        } catch (Throwable ignored) { }
        try {
            String pkg = comp.contains("/") ? comp.substring(0, comp.indexOf('/')) : comp;
            return pm.getApplicationIcon(pkg);
        } catch (Throwable ignored) { }
        return null;
    }

    private static String loadActivityLabel(PackageManager pm, String comp) {
        try {
            ComponentName cn = ComponentName.unflattenFromString(comp);
            if (cn != null) {
                CharSequence cs = pm.getActivityInfo(cn, 0).loadLabel(pm);
                if (!TextUtils.isEmpty(cs)) return cs.toString();
            }
        } catch (Throwable ignored) { }
        try {
            String pkg = comp.contains("/") ? comp.substring(0, comp.indexOf('/')) : comp;
            return String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)));
        } catch (Throwable ignored) { }
        return comp;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        consoleAttached = true;
        lastTouchAt = SystemClock.uptimeMillis();
        main.removeCallbacks(companionIdleReset);
        closeSortMenu();
        cancelPageAnim();
        horizActive = false;
        horizTrack = false;
        collapseActive = false;
        swipeTrack = false;
        edgeTrack = false;
        edgeActive = false;
        // The panel view is cached and reused: the grid always starts from the compact 3-row
        // layout again, while the selected tab and (on the companion tab) the open document are
        // kept until a long idle or device sleep ends the session. A full-screen document stays
        // full-screen across collapses as long as the document was not closed.
        boolean wasExpanded = expanded;
        expanded = false;
        focusIndex = 0;
        setSlideLayer(false);
        horizActive = false;
        if (fullscreen && (companion == null || !companion.isReaderOpen())) fullscreen = false;
        applyFullscreenChrome(fullscreen);
        updateClock();
        if (page == PAGE_COMPANION && companion != null) {
            // Refresh the companion screen after the first frame so window attach stays cheap;
            // existing content is already on screen and the open document / reader is untouched.
            final CompanionPanel cp = companion;
            main.post(() -> {
                if (consoleAttached && companion == cp && page == PAGE_COMPANION) cp.onConsoleShown();
            });
        }
        rebuildMenu();
        // Reuse the existing grid when nothing that changes it happened: rebuilding it reloads
        // every app icon and re-renders bitmaps on the main thread during the pull-down reveal.
        boolean needGrid = wasExpanded || appsPage.getChildCount() == 0 || cachedCatalog == null
                || !catalogKey(new Prefs(app)).equals(cachedCatalogKey);
        if (needGrid) buildAppsPage();
        else updateFocus();
        settlePage(page == PAGE_COMPANION ? 1f : 0f);
        if (fullscreen) {
            if (fsHint != null) fsHint.setVisibility(View.GONE);
            post(this::updateGestureExclusion);
        }
        main.removeCallbacks(ticker);
        main.postDelayed(ticker, 15000);
        statusEnabled = new Prefs(app).panelStatusEnabled();
        applyTopBarMode();
        main.removeCallbacks(statusTicker);
        if (statusEnabled) {
            // Status chips and notification icons are built after the first frame; blocking the
            // window attach for icon loading was a visible hitch when the console was pulled down.
            main.post(() -> {
                if (consoleAttached && statusEnabled) {
                    refreshStatus();
                    refreshNotifications();
                }
            });
            main.postDelayed(statusTicker, 5000);
        } else if (sysChips != null) {
            sysChips.removeAllViews();
            notifyChips.removeAllViews();
        }
        try {
            IntentFilter f = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
            Intent sticky = Build.VERSION.SDK_INT >= 33
                    ? wc.registerReceiver(batteryReceiver, f, Context.RECEIVER_NOT_EXPORTED)
                    : wc.registerReceiver(batteryReceiver, f);
            if (sticky != null) applyBatteryIntent(sticky);
        } catch (Throwable ignored) { }
    }

    @Override
    protected void onDetachedFromWindow() {
        consoleAttached = false;
        closeSortMenu();
        cancelPageAnim();
        setSlideLayer(false);
        horizActive = false;
        horizTrack = false;
        main.removeCallbacks(hideFsHintRunnable);
        if (vt != null) { vt.recycle(); vt = null; }
        main.removeCallbacks(ticker);
        main.removeCallbacks(statusTicker);
        // Console collapsed: remember the reading position but keep the document loaded so the
        // next pull-down resumes exactly where it was (full-screen state included). A long
        // untouched idle ends the session and drops back to the plain 全部应用 tab.
        if (companion != null) companion.onConsoleHidden();
        main.removeCallbacks(companionIdleReset);
        long due = lastTouchAt + COMPANION_IDLE_MS;
        main.postDelayed(companionIdleReset, Math.max(0L, due - SystemClock.uptimeMillis()));
        try { wc.unregisterReceiver(batteryReceiver); } catch (Throwable ignored) { }
        super.onDetachedFromWindow();
    }

    private static final float SWIPE_PAGE_START = 14f;   // dp of horizontal travel before tracking
    private static final float SWIPE_PAGE_COMMIT = 56f;  // dp needed on release to switch tabs
    private boolean horizTrack = false;
    private boolean horizActive = false;
    private float dragBaseP = 0f;

    // full-screen exit: inward swipe starting at the left / right screen edge
    private int edgeDir = 0;          // +1 = from left edge (swipe right), -1 = from right edge
    private boolean edgeTrack = false;
    private boolean edgeActive = false;
    private boolean edgeDone = false;

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (ev != null) {
            int act = ev.getActionMasked();
            if (act == MotionEvent.ACTION_DOWN) {
                lastTouchAt = SystemClock.uptimeMillis();
                if (vt == null) vt = VelocityTracker.obtain(); else vt.clear();
                vt.addMovement(ev);
            } else if (vt != null) {
                vt.addMovement(ev);
            }
        }
        boolean r = super.dispatchTouchEvent(ev);
        if (ev != null && (ev.getActionMasked() == MotionEvent.ACTION_UP
                || ev.getActionMasked() == MotionEvent.ACTION_CANCEL)) {
            if (vt != null) { vt.recycle(); vt = null; }
        }
        return r;
    }

    /**
     * Follow-finger gestures: swipe-up collapse from the bottom strip; horizontal page drag
     * between 全部应用 / 文档助手 (pages follow the finger, then settle with an animation); and,
     * in full-screen reading, an inward swipe from the left / right edge to leave full-screen.
     */
    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                swipeDownX = ev.getX();
                swipeDownY = ev.getY();
                swipeDownTime = SystemClock.uptimeMillis();
                collapseActive = false;
                horizActive = false;
                edgeTrack = false;
                edgeActive = false;
                edgeDone = false;
                edgeDir = 0;
                dragBaseP = pageProgress;
                // Only a swipe-up starting in the bottom strip retracts the whole console,
                // in every state (collapsed, expanded, drag-to-reorder). Everywhere else the
                // gesture belongs to the grid (scroll / drag / tap), never to the collapse.
                int h = getHeight();
                int bottomZone = Math.max(Util.dp(wc, 64), (int) (h * 0.09f));
                swipeTrack = sortMenu == null && h > 0 && swipeDownY >= h - bottomZone;
                // In full-screen reading, a touch starting on the left / right edge may be an
                // inward swipe that leaves full-screen.
                int wpx = getWidth();
                if (fullscreen && wpx > 0) {
                    float zone = Util.dp(wc, 30);
                    if (swipeDownX <= zone) { edgeDir = 1; edgeTrack = true; }
                    else if (swipeDownX >= wpx - zone) { edgeDir = -1; edgeTrack = true; }
                }
                // A horizontal drag slides between the 全部应用 / 文档助手 pages (not in full-screen).
                horizTrack = !fullscreen && sortMenu == null && targetChooser == null && !appDragging
                        && pageAnimator == null;
                return false;

            case MotionEvent.ACTION_MOVE:
                if (edgeTrack && fullscreen) {
                    float edx = (ev.getX() - swipeDownX) * edgeDir;
                    float edy = Math.abs(ev.getY() - swipeDownY);
                    if (edx > Util.dp(wc, 12) && edx > edy * 1.4f) {
                        edgeTrack = false;
                        edgeActive = true;
                        swipeTrack = false;
                        horizTrack = false;
                        return true;
                    }
                }
                if (horizTrack && !collapseActive) {
                    float hdx = ev.getX() - swipeDownX;
                    float hdy = ev.getY() - swipeDownY;
                    if (Math.abs(hdx) > Util.dp(wc, (int) SWIPE_PAGE_START)
                            && Math.abs(hdx) > Math.abs(hdy) * 1.5f) {
                        horizTrack = false;
                        horizActive = true;
                        swipeTrack = false;
                        cancelPageAnim();
                        setSlideLayer(true);
                        dragBaseP = pageProgress;
                        return true;
                    }
                }
                if (swipeTrack) {
                    float dy = swipeDownY - ev.getY();
                    float dx = Math.abs(ev.getX() - swipeDownX);
                    // use a threshold below the child ScrollView's touch slop so this gesture wins
                    // before the page starts scrolling and disallows parent interception
                    int slop = Math.max(4, ViewConfiguration.get(wc).getScaledTouchSlop() / 2);
                    if (dy >= slop && dy > dx * 0.8f) {
                        swipeTrack = false;
                        collapseActive = true;
                        collapseX = ev.getX();
                        collapseP = progressFor(ev.getY());
                        if (listener != null) listener.onCollapseMove(collapseP, collapseX);
                        return true;
                    }
                }
                return false;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                swipeTrack = false;
                horizTrack = false;
                edgeTrack = false;
                return false;

            default:
                return false;
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (edgeActive) {
            int act = ev.getActionMasked();
            if (act == MotionEvent.ACTION_MOVE) {
                float edx = (ev.getX() - swipeDownX) * edgeDir;
                if (!edgeDone && edx >= Util.dp(wc, 52)) {
                    edgeDone = true;
                    exitFullscreen();
                }
            } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                edgeActive = false;
                edgeDone = false;
            }
            return true;
        }
        if (horizActive) {
            int act = ev.getActionMasked();
            final int pw = pageStack != null ? pageStack.getWidth() : 0;
            if (act == MotionEvent.ACTION_MOVE) {
                if (pw > 0) {
                    float dx = ev.getX() - swipeDownX;
                    float np = dragBaseP - dx / (float) pw;
                    if (np < 0f) np *= 0.22f;                 // rubber band past the left page
                    else if (np > 1f) np = 1f + (np - 1f) * 0.22f;  // past the right page
                    layoutPages(np);
                }
                return true;
            }
            if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                horizActive = false;
                float dx = ev.getX() - swipeDownX;
                float vx = 0f;
                if (vt != null) {
                    vt.computeCurrentVelocity(1000);
                    vx = vt.getXVelocity();
                }
                float raw = pageProgress;
                float base = Math.max(0f, Math.min(1f, dragBaseP));
                float travel = raw - base;
                float density = wc.getResources().getDisplayMetrics().density;
                int desired;
                if (raw <= -0.01f) {
                    desired = PAGE_APPS;                      // pulled past the left edge: spring back
                } else if (raw >= 1.01f) {
                    desired = PAGE_COMPANION;                 // pulled past the right edge: spring back
                } else if (travel <= -0.28f) {
                    desired = PAGE_APPS;                      // dragged far enough to the right
                } else if (travel >= 0.28f) {
                    desired = PAGE_COMPANION;                 // dragged far enough to the left
                } else if (Math.abs(travel) < 0.001f) {
                    desired = page;
                } else {
                    desired = raw > 0.5f ? PAGE_COMPANION : PAGE_APPS;
                }
                // A quick flick switches even before a third of the page has travelled.
                if (act == MotionEvent.ACTION_UP) {
                    float fling = 340f * density;
                    if (vx > fling) desired = PAGE_APPS;
                    else if (vx < -fling) desired = PAGE_COMPANION;
                }
                if (act == MotionEvent.ACTION_CANCEL) desired = page;
                if (desired != page) commitPageState(desired);
                animatePageTo(desired == PAGE_COMPANION ? 1f : 0f);
                return true;
            }
            return true;
        }
        if (!collapseActive) return super.onTouchEvent(ev);
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_MOVE: {
                collapseX = ev.getX();
                collapseP = progressFor(ev.getY());
                if (listener != null) listener.onCollapseMove(collapseP, collapseX);
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                collapseActive = false;
                float p = progressFor(ev.getY());
                collapseP = p;
                boolean cancelled = ev.getActionMasked() == MotionEvent.ACTION_CANCEL;
                long elapsed = SystemClock.uptimeMillis() - swipeDownTime;
                float dy = swipeDownY - ev.getY();
                boolean flick = elapsed < 220 && dy > Util.dp(wc, 24);
                boolean dismiss = !cancelled && (p <= 0.78f || flick);
                if (listener != null) listener.onCollapseRelease(p, ev.getX(), dismiss);
                return true;
            }
            default:
                return true;
        }
    }

    private float progressFor(float fingerY) {
        int h = getHeight() > 0 ? getHeight() : fallbackH;
        if (h <= 0) return 1f;
        float dy = swipeDownY - fingerY;
        return Math.max(0f, Math.min(1f, 1f - dy / h));
    }

    /** No stick auto-repeat any more; kept as the panel's teardown hook. */
    public void stopStick() {
        closeTargetChooser();
    }

    /**
     * The console has no gamepad navigation any more, but generic motion from the pad is still
     * swallowed here: an accessibility overlay receiving joystick motion makes the platform dim
     * the whole screen (that is the old "screen goes darker" bug), so these events are dropped.
     */
    @Override
    public boolean dispatchGenericMotionEvent(android.view.MotionEvent event) {
        if (event != null
                && (event.getSource() & android.view.InputDevice.SOURCE_CLASS_JOYSTICK) != 0) {
            return true;
        }
        return super.dispatchGenericMotionEvent(event);
    }

    /** Touch-only console: pad keys are not handled here at all, they belong to the focus display. */
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        return false;
    }
}
