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
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.text.TextUtils;
import android.view.DragEvent;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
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
        /**
         * An HTML document input wants / no longer wants text entry. The host shows or removes a
         * small focusable input window on the lower display while true.
         */
        void onConsoleImeFocus(boolean focused, String value, String hint, int topPx);
        /** 后台应用 moved an app and wants the console to hide, leaving focus on focusDisplay. */
        void onHideConsoleRequested(int focusDisplay);
    }

    /** Design card width (dp) at 100% scale; rows and columns adapt to the real screen size. */
    private static final float BASE_CARD_DP = 110.0f;
    /** User adjustable card scale bounds. */
    private static final float MIN_CARD_SCALE = 0.70f;
    private static final float MAX_CARD_SCALE = 1.40f;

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
    private static final int SHEET_BORDER_LIGHT = 0xFFE2E6EA;
    /** Corner radius of the floating card, dp. */
    private static final float CARD_RADIUS_DP = 16f;
    /** Card side padding dp + outer margin dp + inner padding dp of the floating card. */
    private static final int CARD_PAD_X_DP = 8;
    private static final int CARD_MARGIN_X_DP = 6;
    private static final int INNER_PAD_X_DP = 10;
    /** Total horizontal inset from the screen edge to the grid area, dp. */
    private static final int GRID_INSET_DP = CARD_PAD_X_DP + CARD_MARGIN_X_DP + INNER_PAD_X_DP;
    /** Primary / secondary text on the sheet. */
    private static final int TEXT_MAIN_LIGHT = 0xFF2A3138;
    private static final int TEXT_SUB_LIGHT = 0xFF6E7882;
    /** Idle capsule / chip surface. */
    private static final int SURFACE_IDLE_LIGHT = 0xFFEDF0F2;
    private static final int STROKE_IDLE_LIGHT = 0xFFD9DDE1;
    /** Teal accent (the desktop marks the focused tile with teal corner brackets). */
    private static final int ACCENT = 0xFF2AA79B;
    private static final int ACCENT_SOFT = 0x3322A699;

    // ---- resolved palette: filled in the constructor from Prefs.consoleDark() ----
    private final boolean dark;
    private int[] pageColors;
    private int[] sheetColors;
    private int TEXT_MAIN, TEXT_SUB, SURFACE_IDLE, STROKE_IDLE, SHEET_BORDER, ACCENT_DEEP;
    private int CARD_BG, ROW_BG, SUBTLE_BG;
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
    /** Recent apps page (tab 0): a compact list of the most recently used apps. */
    private View recentAppsView;
    /** Both tabs live in this overlapping stack so a page switch can slide them horizontally. */
    private FrameLayout pageStack;
    private StickyTabsView tabs;
    private LinearLayout ctxHost;
    private float pageProgress = 0f;           // 0 = 后台应用, 1 = 所有应用, 2 = 文档浏览
    private ValueAnimator pageAnimator;
    private VelocityTracker vt;
    private int cardPadXPx;
    private float sheetRadiusPx;
    /** Full-screen document reading: header hidden, sheet edge-to-edge (persists across collapse). */
    private boolean fullscreen = false;
    private TextView fsHint;
    private static final long FS_HINT_MS = 2800;
    /** In-console document reader ("文档浏览"), a peer tab of the app grid. */
    private CompanionPanel companion;

    // Second pull-down quick controls: brightness (双屏 / 上屏 / 下屏), volume + mute,
    // media transport and sound-output device selection.
    private FrameLayout quickRoot;
    private VerticalSliderView quickBrightBoth, quickBrightUp, quickBrightLow, quickVolSlider;
    private VerticalSliderView quickVolUpSlider, quickVolLowSlider;
    private TextView quickVolUpVal, quickVolLowVal, quickVolGlobalVal;
    private TextView quickBrightBothVal, quickBrightUpVal, quickBrightLowVal;
    private TextView quickVolVal, quickVolMute, quickVolWarn;
    private TextView quickMediaTitle, quickMediaSub, quickMediaState, quickMediaPlay;
    private TextView quickTransportPlay, quickTransportPause;
    private LinearLayout quickShizukuBanner;
    private LinearLayout quickOutputChips;
    private boolean quickOpen = false;
    private boolean quickTrack = false;
    private boolean quickActive = false;
    private boolean quickDismissTrack = false;
    // Follow-finger animation state: second pull-down reveals the quick panel
    // proportionally to the finger drag, then settles on release.
    private boolean quickFollowing = false;
    private float quickFollowBaseY = 0f;
    private boolean quickBrightTracking = false;
    private boolean quickVolTracking = false;
    private int quickBrightUpper = 75;
    private int quickBrightLower = 75;
    private int quickBrightBothCur = 75;
    private int quickVolMax = 15;
    private int quickVolCur = 5;
    private boolean quickVolMuted = false;
    private boolean quickVolDisc = false;
    private String quickDiscLabel = "";
    private int quickBrightGen = 0;
    private int quickAudioGen = 0;
    private int quickMediaGen = 0;
    private int quickPendingBrightBoth = -1;
    private int quickPendingBrightUp = -1;
    private int quickPendingBrightLow = -1;
    private int quickPendingVol = -1;
    private MediaControl.State quickMediaObj = new MediaControl.State();
    private boolean quickAudioBusy = false;
    private String quickSelPref = AudioControl.KEY_AUTO;
    private final List<AudioControl.Device> quickAudioDevices = new ArrayList<>();
    private String quickOutputMsg = null;
    private final Runnable quickBrightTask;
    private final Runnable quickVolTask;
    private final Runnable quickAudioListener;
    private final Runnable quickMediaRefreshTask;
    private final Runnable quickOutputMsgClear;
    private final Runnable quickMediaPoller = new Runnable() {
        @Override public void run() {
            if (!quickOpen || !consoleAttached) return;
            refreshQuickMedia();
            main.postDelayed(this, 1500);
        }
    };

    // Three peer tabs in the header row: 0 = 后台应用, 1 = 所有应用, 2 = 文档浏览.
    private static final int PAGE_RECENT = 0;
    private static final int PAGE_APPS = 1;
    private static final int PAGE_COMPANION = 2;
    private static final int PAGE_COUNT = 3;
    private static final int PAGE_LAST = PAGE_COUNT - 1;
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
    /** True while the 所有应用 page shows the "最近安装" (newest installs) one-screen view. */
    private boolean recentInstalled;

    private boolean appDragging;       // long-press drag of a tile in custom order is in progress

    // 口袋掌游-style sort radio menu (opens from the top-right button / gamepad Y)
    private View sortMenu;
    private LinearLayout sortMenuList;
    private int sortMenuIndex;
    /** Card-size popup (slider + presets) and its live value label. */
    private FrameLayout sizeMenu;
    private SeekBar sizeSeek;
    private TextView sizeValue;
    private TextView[] sizePresetViews;
    private Switch sizeMoreSwitch;
    private final Runnable sizeApplyRunnable = new Runnable() {
        @Override public void run() {
            if (consoleAttached) buildAppsPage();
        }
    };
    /** Last grid geometry key; if screen metrics or card scale change the grid is rebuilt. */
    private String gridLayoutKey;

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
    private TextView tvTime;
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
        this.dark = new Prefs(app).consoleDark();
        if (dark) {
            pageColors = new int[]{0xFF121517, 0xFF0E1113};
            sheetColors = new int[]{0xFF1E2226, 0xFF1A1E22};
            SHEET_BORDER = 0xFF2E3439;
            TEXT_MAIN = 0xFFE8EBEE;
            TEXT_SUB = 0xFF9AA3AB;
            SURFACE_IDLE = 0xFF262B30;
            STROKE_IDLE = 0xFF333A40;
            ACCENT_DEEP = 0xFF4FD1C5;
            CARD_BG = 0xFF1E2226;
            ROW_BG = 0xFF262B30;
            SUBTLE_BG = 0xFF2C3238;
        } else {
            pageColors = PAGE_COLORS;
            sheetColors = SHEET_COLORS;
            SHEET_BORDER = SHEET_BORDER_LIGHT;
            TEXT_MAIN = TEXT_MAIN_LIGHT;
            TEXT_SUB = TEXT_SUB_LIGHT;
            SURFACE_IDLE = SURFACE_IDLE_LIGHT;
            STROKE_IDLE = STROKE_IDLE_LIGHT;
            ACCENT_DEEP = 0xFF12857B;
            CARD_BG = 0xFFFFFFFF;
            ROW_BG = 0xFFF7F8F9;
            SUBTLE_BG = 0xFFF2F4F6;
        }
        this.quickBrightTask = () -> {
            final int both = quickPendingBrightBoth;
            final int up = quickPendingBrightUp;
            final int low = quickPendingBrightLow;
            quickPendingBrightBoth = quickPendingBrightUp = quickPendingBrightLow = -1;
            if (both >= 0) {
                Bg.post(() -> ScreenControl.applyBrightnessBoth(app, both));
            } else {
                if (up >= 0) Bg.post(() -> ScreenControl.applyBrightness(app, Prefs.UPPER_DISPLAY, up));
                if (low >= 0) Bg.post(() -> ScreenControl.applyBrightness(app, Prefs.LOWER_DISPLAY, low));
            }
        };
        this.quickVolTask = () -> {
            final int v = quickPendingVol;
            quickPendingVol = -1;
            if (v < 0) return;
            AudioControl.setBaseVolume(app, v);
        };
        this.quickAudioListener = () -> {
            if (consoleAttached && quickOpen && !quickVolTracking) refreshQuickAudio();
        };
        this.quickMediaRefreshTask = () -> {
            if (quickOpen) refreshQuickMedia();
        };
        this.quickOutputMsgClear = () -> {
            quickOutputMsg = null;
            applyQuickWarnText();
        };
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
                GradientDrawable.Orientation.TOP_BOTTOM, pageColors);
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
        batteryIcon = new BatteryView(wc, dark);
        // The percentage is drawn inside the outline (iOS style), so the pill is wider than a
        // bare icon and the separate text label is gone.
        batteryBox.addView(batteryIcon, new LinearLayout.LayoutParams(
                Util.dp(wc, 42), Util.dp(wc, 17)));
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
                GradientDrawable.Orientation.TOP_BOTTOM, sheetColors);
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

        // Thin hint bar below the tabs: tells the user they can pull down again from the
        // top to reveal the quick-control panel. Auto-hides once the quick panel has been
        // opened at least once (stored in SharedPreferences).
        TextView pullHint = new TextView(wc);
        pullHint.setText("⌄ 顶部再次下拉展开快捷控制");
        pullHint.setTextSize(11f);
        pullHint.setTextColor(TEXT_SUB);
        pullHint.setGravity(Gravity.CENTER);
        pullHint.setPadding(0, Util.dp(wc, 2), 0, Util.dp(wc, 2));
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        pullHint.setId(View.generateViewId());
        sheetBody.addView(pullHint, hintLp);
        // Hide the hint if the user has already discovered the pull-down.
        if (app.getSharedPreferences("duo", android.content.Context.MODE_PRIVATE)
                .getBoolean("quickPullHintDismissed", false)) {
            pullHint.setVisibility(View.GONE);
        }

        // Horizontal page stack: the background apps page, app grid and companion reader
        // overlap here so a tab switch can fade the outgoing page out and the incoming one in.
        pageStack = new FrameLayout(wc);
        pageStack.setClipChildren(true);

        // Page 0: 后台应用 (background apps). Built on demand in rebuildRecentApps().
        recentAppsView = buildRecentAppsPage();
        pageStack.addView(recentAppsView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // Page 1: the app grid.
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

            @Override public void onHtmlInputFocus(boolean focused, String value, String hint, int topPx) {
                if (listener != null) {
                    listener.onConsoleImeFocus(focused, focused ? value : null, focused ? hint : null, topPx);
                }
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

        buildQuickPanel();

        rebuildMenu();
        buildAppsPage();
        updateClock();
    }

    /** Text typed in the native input bar: mirror it into the focused document field. */
    public void syncHtmlInput(String text) {
        if (companion != null) companion.syncHtmlInput(text);
    }

    /** The native input bar was dismissed (done / back / outside tap): blur the document field. */
    public void dismissHtmlInput() {
        if (companion != null) companion.blurHtmlInput();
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
    }

    private void applyBatteryIntent(Intent intent) {
        int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        int status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        boolean charging = status == BatteryManager.BATTERY_STATUS_CHARGING
                || status == BatteryManager.BATTERY_STATUS_FULL;
        int pct = (scale > 0 && level >= 0) ? Math.round(level * 100f / scale) : 0;
        pct = Math.max(0, Math.min(100, pct));
        if (batteryIcon != null) batteryIcon.set(pct, charging);
    }

    /**
     * Outlined battery whose proportional fill doubles as the backdrop for the percentage number,
     * iOS style: the digits sit inside the cell instead of next to it.
     */
    private static class BatteryView extends View {
        private final Paint outline = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tip = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final boolean dark;
        private int pct = 0;
        private boolean charging = false;

        BatteryView(Context c, boolean dark) {
            super(c);
            this.dark = dark;
            outline.setStyle(Paint.Style.STROKE);
            text.setTextAlign(Paint.Align.CENTER);
            text.setFakeBoldText(true);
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
            // The cell keeps a full-width base so the digits never sit on a bare background, and
            // the level is shown as a same-hue bar. Colours follow the theme: on dark sheets the
            // number is light, on light sheets it is dark.
            final boolean low = pct <= 20;
            final int accent = low ? 0xFFE5484D : (charging ? 0xFF1FB765 : (dark ? 0xFF7C858D : 0xFF8A939B));
            final int baseCol = dark ? 0xFF2A3036 : 0xFFEDF0F2;
            // Bar opacity differs per theme so the digits keep a strong contrast in both:
            // dark sheets get saturated bars with white digits, light sheets get pale bars
            // with dark digits.
            final int barCol = low ? (dark ? 0xCCE5484D : 0x33E5484D)
                    : (charging ? (dark ? 0xCC1FB765 : 0x551FB765)
                    : (dark ? 0x3DFFFFFF : 0xFFFFFFFF));
            final int textCol = dark ? 0xFFFFFFFF
                    : (low ? 0xFFB3261E : (charging ? 0xFF0B6B2E : 0xFF2A3138));

            float stroke = Math.max(2f, h * 0.10f);
            outline.setStrokeWidth(stroke);
            outline.setColor(accent);
            float tipW = Math.max(2f, w * 0.07f);
            float bodyR = w - tipW;
            float rad = h * 0.28f;
            rect.set(stroke * 0.5f, stroke * 0.5f, bodyR - stroke * 0.5f, h - stroke * 0.5f);
            canvas.drawRoundRect(rect, rad, rad, outline);
            tip.setColor(accent);
            rect.set(bodyR + stroke * 0.5f, h * 0.30f, w, h * 0.70f);
            canvas.drawRoundRect(rect, h * 0.1f, h * 0.1f, tip);

            // Full-width base first, then the proportional level bar on top of it.
            float pad = stroke + Math.max(1f, h * 0.06f);
            float innerR = bodyR - pad;
            float maxW = Math.max(1f, innerR - pad);
            float fr = Math.max(1f, rad - pad * 0.6f);
            fill.setColor(baseCol);
            rect.set(pad, pad, innerR, h - pad);
            canvas.drawRoundRect(rect, fr, fr, fill);

            float fw = maxW * Math.max(0f, pct / 100f);
            if (fw > 0.6f) {
                fill.setColor(barCol);
                rect.set(pad, pad, pad + fw, h - pad);
                canvas.drawRoundRect(rect, fr, fr, fill);
            }

            text.setTextSize(h * 0.64f);
            text.setColor(textCol);
            float baseline = (h - (text.descent() + text.ascent())) * 0.5f;
            canvas.drawText(String.valueOf(pct), (stroke + bodyR - stroke) * 0.5f, baseline, text);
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
     * Header row: the three peer tabs (drawn by {@link StickyTabsView} so the teal pill can slide
     * and stretch between them) plus the right-hand controls of the active tab.
     */
    private void rebuildMenu() {
        if (menuRow == null) return;
        if (tabs == null) {
            tabs = new StickyTabsView(wc);
            tabs.setDark(dark);
            tabs.setOnTabClickListener(this::onTabClicked);
            menuRow.addView(tabs, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, Util.dp(wc, 30)));
        }
        if (pageAnimator == null || !pageAnimator.isRunning()) {
                // Only snap the pill when the pages actually rest on the logical tab; while a
                // switch is being prepared (commitPageState before animatePageTo) or a drag is
                // in progress, the pill follows the page position from layoutPages() instead.
                float targetP = (float) page;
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

    /** Tap on a header tab: switch page, or on the already-active 文档浏览 tab go to its home. */
    private void onTabClicked(int idx) {
        if (idx == PAGE_COMPANION) {
            if (page == PAGE_COMPANION) {
                if (companion != null) companion.goHome();   // second tap: back to companion home
            } else {
                showPage(PAGE_COMPANION);
            }
        } else if (idx == PAGE_RECENT) {
            showPage(PAGE_RECENT);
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
        if (page == PAGE_RECENT) {
            // 后台应用: single "全部关闭" action aligned with the tab row, like 所有应用's chips.
            ctxHost.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            TextView closeAll = tabPill("全部关闭", false);
            closeAll.setTextColor(0xFFC0453B);
            closeAll.setBackground(strokePill(dark ? 0x2EC0453B : 0xFFFDF2F1,
                    dark ? 0x66F0C7C3 : 0xFFF0C7C3, 15));
            closeAll.setOnClickListener(v -> closeAllRecentTasks());
            ctxHost.addView(closeAll, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, Util.dp(wc, 30)));
            return;
        }
        ctxHost.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        final Prefs p = new Prefs(app);
        // 最近安装: newest-installed apps in a single screen, last cell returns to 所有应用.
        TextView recent = tabPill("最近安装", recentInstalled);
        if (!recentInstalled) recent.setBackground(strokePill(CARD_BG, STROKE_IDLE, 15));
        recent.setOnClickListener(v -> {
            recentInstalled = !recentInstalled;
            expanded = false;
            focusIndex = 0;
            buildAppsPage();
            rebuildHeaderRight();
        });
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, Util.dp(wc, 30));
        rlp.setMarginEnd(Util.dp(wc, 6));
        ctxHost.addView(recent, rlp);
        TextView cardSize = tabPill("卡片 ▾", false);
        cardSize.setBackground(strokePill(CARD_BG, STROKE_IDLE, 15));
        cardSize.setOnClickListener(v -> toggleSizeMenu());
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, Util.dp(wc, 30));
        clp.setMarginEnd(Util.dp(wc, 6));
        ctxHost.addView(cardSize, clp);
        TextView sort = tabPill("排序：" + AppCatalog.sortShort(p.sortMode()) + " ▾", false);
        sort.setBackground(strokePill(CARD_BG, STROKE_IDLE, 15));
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

    /** Switches between the peer tabs (animated slide) without discarding any tab's state. */
    private void showPage(int target) {
        if (target == page) return;
        commitPageState(target);
        float targetP = (float) target;
        if (!consoleAttached || pageStack == null || pageStack.getWidth() <= 0) {
            settlePage(targetP);
        } else {
            animatePageTo(targetP);
        }
    }

    /** Called by CompanionPanel to show/hide the centered document title bar. */
    public void setCompanionTitle(String title) {
        // Deprecated — title bar removed; kept as a no-op for source compatibility.
    }

    /** Applies the logical page switch (side effects) before its slide animation runs. */
    private void commitPageState(int target) {
        closeSortMenu();
        closeSizeMenu();
        closeTargetChooser();
        int from = page;
        if (from == PAGE_COMPANION && companion != null) companion.onPageHidden();
        page = target;
        if (target == PAGE_COMPANION && companion != null) {
            companion.onConsoleShown();
        } else if (target == PAGE_RECENT) {
            // Refresh the recent-apps list each time the tab is shown.
            Bg.post(() -> {
                List<Shell.RootTask> tasks = Shell.getAppTasks();
                main.post(() -> {
                    if (recentAppsView != null) rebuildRecentList(tasks);
                });
            });
        } else if (target == PAGE_APPS) {
            boolean wasExpanded = expanded || recentInstalled;
            expanded = false;
            recentInstalled = false;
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
     * Positions all three pages for horizontal progress p (0 = 后台应用, 1 = 所有应用,
     * 2 = 文档浏览). Values slightly outside 0..2 are allowed while finger-dragging
     * past an edge (rubber band).
     */
    private void layoutPages(float p) {
        pageProgress = p;
        if (pageStack == null) return;
        // Fade-based page switch: only the active page is shown (no horizontal translation).
        // WebView (companion) never gets translated — no per-frame re-composite, no stutter.
        int active = Math.round(p);
        if (active < 0) active = 0;
        if (active > PAGE_LAST) active = PAGE_LAST;
        boolean recentVis = (active == PAGE_RECENT);
        boolean appsVis = (active == PAGE_APPS);
        boolean compVis = (active == PAGE_COMPANION);
        if (recentAppsView != null) {
            recentAppsView.setAlpha(1f);
            recentAppsView.setVisibility(recentVis ? View.VISIBLE : View.INVISIBLE);
        }
        if (appScroll != null) {
            appScroll.setAlpha(1f);
            appScroll.setVisibility(appsVis ? View.VISIBLE : View.INVISIBLE);
        }
        if (companion != null) {
            companion.setAlpha(1f);
            companion.setVisibility(compVis ? View.VISIBLE : View.INVISIBLE);
        }
        if (tabs != null) tabs.setProgress(p);
    }

    /** Rasterises the heavy pages into hardware layers while they slide, so dragging does
     *  not re-record every custom-drawn card each frame on the lower display's GPU. */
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
        // Order matters: flip slideLayerOn off FIRST so layoutPages() runs with the
        // correct "not sliding" flag — otherwise the WebView companion stays INVISIBLE.
        setSlideLayer(false);
        layoutPages(p);
    }

    private void animatePageTo(final float targetP) {
        cancelPageAnim();
        final int target = Math.max(0, Math.min(PAGE_LAST, Math.round(targetP)));
        // Note: the logical page is already switched (page == target) by the time this runs,
        // so the outgoing page is taken from pageProgress (the last settled position).
        final int from = Math.max(0, Math.min(PAGE_LAST, Math.round(pageProgress)));
        if (from == target) {
            settlePage(targetP);
            return;
        }
        // Quick fade: outgoing page fades out while the incoming page fades in.
        // Pure alpha animation — no layout/translation, so the WebView is never re-composited.
        final View prevView = pageViewForPage(from);
        final View nextView = pageViewForPage(target);
        if (prevView != null) {
            prevView.setVisibility(View.VISIBLE);
            prevView.setAlpha(1f);
        }
        if (nextView != null) {
            nextView.setVisibility(View.VISIBLE);
            nextView.setAlpha(0f);
        }
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(170);
        a.setInterpolator(new DecelerateInterpolator());
        a.addUpdateListener(anim -> {
            float t = (float) anim.getAnimatedValue();
            if (prevView != null) prevView.setAlpha(1f - t);
            if (nextView != null) nextView.setAlpha(t);
        });
        a.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (pageAnimator == animation) {
                    pageAnimator = null;
                    if (prevView != null) {
                        prevView.setAlpha(1f);
                        prevView.setVisibility(View.INVISIBLE);
                    }
                    if (nextView != null) nextView.setAlpha(1f);
                    settlePage(targetP);
                }
            }
        });
        pageAnimator = a;
        a.start();
    }

    /** Returns the view for the given page index, or null. */
    private View pageViewForPage(int idx) {
        switch (idx) {
            case PAGE_RECENT: return recentAppsView;
            case PAGE_APPS: return appScroll;
            case PAGE_COMPANION: return companion;
            default: return null;
        }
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
                bg.setColor(sheetColors[0]);
                bg.setCornerRadius(0f);
            } else {
                bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, sheetColors);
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
     * Ends the companion session: closes the open document and returns to the 应用 tab.
     * Called after a long untouched idle with the console closed, on screen off.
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
            settlePage(1f);
            expanded = false;
            focusIndex = 0;
            rebuildMenu();
            buildAppsPage();
        }
    }

    // ------------------------------------------------------------------ sort radio menu (口袋掌游 style)

    /** Dark rounded radio list, same six orders as the reference launcher plus custom order. */
    private void toggleSortMenu() {
        closeSizeMenu();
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
        bg.setColor(CARD_BG);
        bg.setCornerRadius(Util.dp(wc, 14));
        bg.setStroke(Math.max(1, Util.dp(wc, 1)), SHEET_BORDER);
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

    // ------------------------------------------------------------------ card-size popup

    private void toggleSizeMenu() {
        closeSortMenu();
        if (sizeMenu != null) { closeSizeMenu(); return; }
        final Prefs p = new Prefs(app);
        float scale = p.shadeCardScale();

        FrameLayout overlay = new FrameLayout(wc);
        overlay.setClickable(true);
        overlay.setOnClickListener(v -> closeSizeMenu());

        LinearLayout box = new LinearLayout(wc);
        box.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(CARD_BG);
        bg.setCornerRadius(Util.dp(wc, 14));
        bg.setStroke(Math.max(1, Util.dp(wc, 1)), SHEET_BORDER);
        box.setBackground(bg);
        int pad = Util.dp(wc, 12);
        box.setPadding(pad, pad, pad, pad);
        box.setClickable(true);

        LinearLayout head = new LinearLayout(wc);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(wc);
        title.setText("卡片大小");
        title.setTextSize(13.5f);
        title.setTextColor(TEXT_MAIN);
        title.getPaint().setFakeBoldText(true);
        title.setSingleLine(true);
        title.setIncludeFontPadding(false);
        head.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        sizeValue = new TextView(wc);
        sizeValue.setTextColor(ACCENT_DEEP);
        sizeValue.setTextSize(11.5f);
        sizeValue.setGravity(Gravity.END);
        sizeValue.setSingleLine(true);
        sizeValue.setIncludeFontPadding(false);
        head.addView(sizeValue, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        box.addView(head);

        LinearLayout ctr = new LinearLayout(wc);
        ctr.setOrientation(LinearLayout.HORIZONTAL);
        ctr.setGravity(Gravity.CENTER_VERTICAL);
        ctr.setPadding(0, Util.dp(wc, 8), 0, 0);
        TextView minus = sizeControl("−");
        minus.setOnClickListener(v -> stepCardScale(-0.05f));
        ctr.addView(minus, new LinearLayout.LayoutParams(Util.dp(wc, 42), Util.dp(wc, 38)));
        sizeSeek = new SeekBar(wc);
        sizeSeek.setMax(Math.round((MAX_CARD_SCALE - MIN_CARD_SCALE) * 100f));
        sizeSeek.setProgressTintList(ColorStateList.valueOf(ACCENT));
        sizeSeek.setThumbTintList(ColorStateList.valueOf(ACCENT));
        sizeSeek.setProgress(Math.round((scale - MIN_CARD_SCALE) * 100f));
        sizeSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) applyCardScale(MIN_CARD_SCALE + progress * 0.01f, false);
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { }
            @Override public void onStopTrackingTouch(SeekBar seekBar) {
                applyCardScale(MIN_CARD_SCALE + seekBar.getProgress() * 0.01f, false);
            }
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        slp.setMarginStart(Util.dp(wc, 4));
        slp.setMarginEnd(Util.dp(wc, 4));
        ctr.addView(sizeSeek, slp);
        TextView plus = sizeControl("＋");
        plus.setOnClickListener(v -> stepCardScale(0.05f));
        ctr.addView(plus, new LinearLayout.LayoutParams(Util.dp(wc, 42), Util.dp(wc, 38)));
        box.addView(ctr);

        LinearLayout presets = new LinearLayout(wc);
        presets.setOrientation(LinearLayout.HORIZONTAL);
        presets.setPadding(0, Util.dp(wc, 8), 0, 0);
        final float[] presetScales = {0.75f, 1.0f, 1.20f};
        String[] presetLabels = {"小", "标准", "大"};
        sizePresetViews = new TextView[presetLabels.length];
        for (int i = 0; i < presetLabels.length; i++) {
            final float target = presetScales[i];
            TextView chip = new TextView(wc);
            chip.setText(presetLabels[i]);
            chip.setTextSize(12.5f);
            chip.setGravity(Gravity.CENTER);
            chip.setSingleLine(true);
            chip.setIncludeFontPadding(false);
            chip.setClickable(true);
            chip.setOnClickListener(v -> applyCardScale(target, true));
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                    0, Util.dp(wc, 34), 1f);
            if (i > 0) plp.setMarginStart(Util.dp(wc, 6));
            presets.addView(chip, plp);
            sizePresetViews[i] = chip;
        }
        box.addView(presets);

        LinearLayout moreRow = new LinearLayout(wc);
        moreRow.setOrientation(LinearLayout.HORIZONTAL);
        moreRow.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable moreBg = new GradientDrawable();
        moreBg.setColor(SUBTLE_BG);
        moreBg.setCornerRadius(Util.dp(wc, 10));
        moreRow.setBackground(moreBg);
        moreRow.setPadding(Util.dp(wc, 10), Util.dp(wc, 7), Util.dp(wc, 8), Util.dp(wc, 7));
        LinearLayout moreText = new LinearLayout(wc);
        moreText.setOrientation(LinearLayout.VERTICAL);
        TextView moreTitle = new TextView(wc);
        moreTitle.setText("显示「更多」入口");
        moreTitle.setTextSize(12.5f);
        moreTitle.setTextColor(TEXT_MAIN);
        moreTitle.setSingleLine(true);
        moreTitle.setIncludeFontPadding(false);
        moreText.addView(moreTitle);
        TextView moreSub = new TextView(wc);
        moreSub.setText("关闭后直接显示全部应用");
        moreSub.setTextSize(10.5f);
        moreSub.setTextColor(TEXT_SUB);
        moreSub.setSingleLine(true);
        moreSub.setIncludeFontPadding(false);
        LinearLayout.LayoutParams mslp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        mslp.topMargin = Util.dp(wc, 3);
        moreText.addView(moreSub, mslp);
        moreRow.addView(moreText, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Switch moreSwitch = new Switch(wc);
        moreSwitch.setChecked(p.shadeShowMore());
        ColorStateList thumbTint = new ColorStateList(
                new int[][]{ {android.R.attr.state_checked}, {-android.R.attr.state_checked} },
                new int[]{ACCENT, 0xFFFFFFFF});
        ColorStateList trackTint = new ColorStateList(
                new int[][]{ {android.R.attr.state_checked}, {-android.R.attr.state_checked} },
                new int[]{0x802AA79B, 0xFFC7D0D8});
        moreSwitch.setThumbTintList(thumbTint);
        moreSwitch.setTrackTintList(trackTint);
        moreSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> applyShowMore(isChecked));
        moreRow.addView(moreSwitch, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        moreRow.setOnClickListener(v -> moreSwitch.toggle());
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = Util.dp(wc, 8);
        box.addView(moreRow, mlp);
        sizeMoreSwitch = moreSwitch;

        TextView hint = new TextView(wc);
        hint.setText("行列数随屏幕分辨率与卡片大小自动调整");
        hint.setTextSize(10.5f);
        hint.setTextColor(TEXT_SUB);
        hint.setPadding(0, Util.dp(wc, 8), 0, 0);
        box.addView(hint);

        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                Util.dp(wc, 316), FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        blp.topMargin = Util.dp(wc, 90);
        blp.setMarginEnd(Util.dp(wc, 18));
        overlay.addView(box, blp);
        addView(overlay, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        sizeMenu = overlay;
        updateSizeMenu(scale);
    }

    private TextView sizeControl(String text) {
        TextView b = new TextView(wc);
        b.setText(text);
        b.setTextSize(18f);
        b.setTextColor(ACCENT_DEEP);
        b.setGravity(Gravity.CENTER);
        b.setIncludeFontPadding(false);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(Util.dp(wc, 10));
        bg.setColor(SURFACE_IDLE);
        bg.setStroke(Math.max(1, Util.dp(wc, 1)), STROKE_IDLE);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x1A000000), bg, null));
        b.setClickable(true);
        return b;
    }

    private void stepCardScale(float delta) {
        applyCardScale(new Prefs(app).shadeCardScale() + delta, true);
    }

    private void applyCardScale(float scale, boolean syncSeek) {
        scale = Math.max(MIN_CARD_SCALE, Math.min(MAX_CARD_SCALE, scale));
        new Prefs(app).setShadeCardScale(scale);
        if (syncSeek && sizeSeek != null) {
            sizeSeek.setProgress(Math.round((scale - MIN_CARD_SCALE) * 100f));
        }
        updateSizeMenu(scale);
        main.removeCallbacks(sizeApplyRunnable);
        main.postDelayed(sizeApplyRunnable, 40);
    }

    private void updateSizeMenu(float scale) {
        if (sizeValue == null) return;
        GridMetrics gm = computeGridMetrics(new Prefs(app));
        sizeValue.setText(Math.round(scale * 100) + "% · " + gm.cols + " 列 × " + gm.rows + " 行");
        if (sizePresetViews == null) return;
        final float[] presetScales = {0.75f, 1.0f, 1.20f};
        for (int i = 0; i < sizePresetViews.length && i < presetScales.length; i++) {
            TextView chip = sizePresetViews[i];
            if (chip == null) continue;
            boolean on = Math.abs(scale - presetScales[i]) < 0.025f;
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(Util.dp(wc, 11));
            bg.setColor(on ? ACCENT_SOFT : SUBTLE_BG);
            bg.setStroke(Math.max(1, Util.dp(wc, 1)), on ? 0x662AA79B : STROKE_IDLE);
            chip.setBackground(new RippleDrawable(ColorStateList.valueOf(0x1A000000), bg, null));
            chip.setTextColor(on ? ACCENT_DEEP : TEXT_MAIN);
            chip.getPaint().setFakeBoldText(on);
        }
    }

    private void applyShowMore(boolean show) {
        new Prefs(app).setShadeShowMore(show);
        expanded = false;
        focusIndex = 0;
        if (consoleAttached) buildAppsPage();
    }

    private void closeSizeMenu() {
        main.removeCallbacks(sizeApplyRunnable);
        if (sizeMenu != null) {
            removeView(sizeMenu);
            sizeMenu = null;
        }
        sizeSeek = null;
        sizeValue = null;
        sizePresetViews = null;
        sizeMoreSwitch = null;
        if (consoleAttached && !gridLayoutKey(new Prefs(app)).equals(gridLayoutKey)) {
            buildAppsPage();
        }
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
        recentInstalled = false;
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
        bg.setColor(CARD_BG);
        bg.setCornerRadius(Util.dp(wc, 18));
        bg.setStroke(Math.max(1, Util.dp(wc, 1)), SHEET_BORDER);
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
            rbg.setColor(selected ? ACCENT_SOFT : SUBTLE_BG);
            rbg.setStroke(Math.max(1, Util.dp(wc, 1)), selected ? 0x662AA79B : STROKE_IDLE);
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

    /** Builds the 后台应用 page: embeds the same task list style as RecentsPanel. */
    private View buildRecentAppsPage() {
        LinearLayout page = new LinearLayout(wc);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(Util.dp(wc, 4), Util.dp(wc, 2), Util.dp(wc, 4), Util.dp(wc, 4));
        page.setBackgroundColor(0x00000000);

        ScrollView scroll = new ScrollView(wc);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        scroll.addView(page, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));

        Bg.post(() -> {
            List<Shell.RootTask> tasks = Shell.getAppTasks();
            main.post(() -> rebuildRecentList(tasks));
        });
        return scroll;
    }

    /** Rebuilds the recent-apps list body with the given tasks (called on the main thread). */
    private void rebuildRecentList(List<Shell.RootTask> tasks) {
        if (!(recentAppsView instanceof ScrollView)) return;
        ScrollView scroll = (ScrollView) recentAppsView;
        if (scroll.getChildCount() == 0 || !(scroll.getChildAt(0) instanceof LinearLayout)) return;
        LinearLayout page = (LinearLayout) scroll.getChildAt(0);
        page.removeAllViews();
        if (tasks == null || tasks.isEmpty()) {
            // Distinguish "Shizuku not running" from "genuinely no recent tasks" — the latter
            // is rare on a daily-driver device, the former is the usual cause of an empty list.
            boolean shizukuDown = !ShizukuExec.isBinderAlive() || !ShizukuExec.hasPermission();
            TextView empty = new TextView(wc);
            empty.setTextColor(shizukuDown ? 0xFFB45309 : TEXT_SUB);
            empty.setTextSize(13.5f);
            empty.setGravity(Gravity.CENTER);
            empty.setLineSpacing(0f, 1.25f);
            int pad = Util.dp(wc, 20);
            empty.setPadding(pad, Util.dp(wc, 32), pad, Util.dp(wc, 32));
            LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            elp.setMarginStart(Util.dp(wc, 8));
            elp.setMarginEnd(Util.dp(wc, 8));
            if (shizukuDown) {
                empty.setText("⚠ 需要 Shizuku 授权才能读取后台应用\n\n请打开 Shizuku App 启动服务并授权，然后回到这里下拉刷新。");
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(dark ? 0xFF33270F : 0xFFFFF4E5);
                bg.setCornerRadius(Util.dp(wc, 14));
                bg.setStroke(Math.max(1, Util.dp(wc, 1)), dark ? 0xFF6B5324 : 0xFFE7B676);
                empty.setBackground(bg);
            } else {
                empty.setText("没有后台应用\n\n打开几个应用后再回到这里查看");
            }
            page.addView(empty, elp);
            return;
        }
        boolean showMove = new Prefs(app).recentsMoveEnabled();
        PackageManager pm = app.getPackageManager();
        int limit = Math.min(tasks.size(), 20);
        for (int i = 0; i < limit; i++) {
            Shell.RootTask t = tasks.get(i);
            if (t == null || t.component == null) continue;
            View row = buildRecentTaskRow(t, pm, showMove);
            page.addView(row);
        }
    }

    /** Removes every background task, then refreshes the list (empty result shows the hint). */
    private void closeAllRecentTasks() {
        Bg.post(() -> {
            List<Shell.RootTask> tasks = Shell.getAppTasks();
            if (tasks != null) {
                for (Shell.RootTask t : tasks) {
                    if (t != null) Shell.removeTask(t);
                }
            }
            try { Thread.sleep(320); } catch (InterruptedException ignored) { }
            List<Shell.RootTask> after = Shell.getAppTasks();
            main.post(() -> rebuildRecentList(after));
        });
    }

    /** One recent-task row: real app icon + name + display info + move chip + close chip. */
    private View buildRecentTaskRow(final Shell.RootTask t, PackageManager pm, boolean showMove) {
        LinearLayout row = new LinearLayout(wc);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int ph = Util.dp(wc, 10);
        int pv = Util.dp(wc, 9);
        row.setPadding(ph, pv, ph, pv);

        GradientDrawable rowBg = new GradientDrawable();
        rowBg.setColor(ROW_BG);
        rowBg.setCornerRadius(Util.dp(wc, 14));
        row.setBackground(rowBg);

        ImageView icon = new ImageView(wc);
        int isz = Util.dp(wc, 52);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        try {
            android.graphics.drawable.Drawable d = pm.getApplicationIcon(t.pkg);
            icon.setImageDrawable(d);
        } catch (Throwable ignored) { }
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(isz, isz);
        ilp.setMarginEnd(Util.dp(wc, 4));
        row.addView(icon, ilp);

        LinearLayout texts = new LinearLayout(wc);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tlp.setMarginStart(Util.dp(wc, 14));
        tlp.setMarginEnd(Util.dp(wc, 8));
        texts.setLayoutParams(tlp);

        TextView name = new TextView(wc);
        name.setText(t.label(app));
        name.setTextColor(TEXT_MAIN);
        name.setTextSize(15f);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(name);

        TextView info = new TextView(wc);
        boolean onLower = t.displayId == Prefs.LOWER_DISPLAY;
        info.setText((onLower ? "当前在下屏" : "当前在上屏") + " · " + t.pkg);
        info.setTextColor(TEXT_SUB);
        info.setTextSize(11.5f);
        info.setSingleLine(true);
        info.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(info);
        row.addView(texts);

        // Tap row = bring to foreground.
        row.setOnClickListener(v -> {
            Shell.bringToFront(t);
            if (listener != null) listener.onHideConsoleRequested(t.displayId);
        });

        // Cross-display move chip.
        if (showMove) {
            TextView move = new TextView(wc);
            move.setText(onLower ? "移到上屏" : "移到下屏");
            move.setTextColor(ACCENT_DEEP);
            move.setTextSize(12.5f);
            move.setSingleLine(true);
            move.setGravity(Gravity.CENTER);
            move.setIncludeFontPadding(false);
            move.setPadding(Util.dp(wc, 12), Util.dp(wc, 7), Util.dp(wc, 12), Util.dp(wc, 7));
            GradientDrawable chip = new GradientDrawable();
            chip.setColor(0x3322A699);
            chip.setCornerRadius(Util.dp(wc, 18));
            chip.setStroke(Math.max(1, Util.dp(wc, 1)), 0x662AA79B);
            move.setBackground(chip);
            move.setClickable(true);
            move.setOnClickListener(v -> {
                int target = Shell.otherDisplay(t.displayId);
                Shell.moveStack(t.rootId, target);
                // Wait a moment for the async stack move, then refresh the list.
                Bg.post(() -> {
                    try { Thread.sleep(300); } catch (InterruptedException ignored) { }
                    List<Shell.RootTask> tasks = Shell.getAppTasks();
                    main.post(() -> rebuildRecentList(tasks));
                });
            });
            row.addView(move);
        }

        // Round ✕ chip: close this task.
        TextView kill = new TextView(wc);
        kill.setText("✕");
        kill.setTextColor(0xFFC0453B);
        kill.setTextSize(13f);
        kill.setSingleLine(true);
        kill.setGravity(Gravity.CENTER);
        int ksz = Util.dp(wc, 30);
        GradientDrawable killBg = new GradientDrawable();
        killBg.setShape(GradientDrawable.OVAL);
        killBg.setColor(0x1FF87171);
        killBg.setStroke(Math.max(1, Util.dp(wc, 1)), 0x66F87171);
        kill.setBackground(killBg);
        kill.setClickable(true);
        kill.setOnClickListener(v -> {
            Shell.removeTask(t);
            Bg.post(() -> {
                List<Shell.RootTask> tasks = Shell.getAppTasks();
                main.post(() -> rebuildRecentList(tasks));
            });
        });
        LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(ksz, ksz);
        klp.setMarginStart(Util.dp(wc, 6));
        row.addView(kill, klp);

        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = Util.dp(wc, 6);
        row.setLayoutParams(rlp);
        return row;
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
        PackageManager pm = app.getPackageManager();
        List<AppCatalog.Item> items = recentInstalled
                ? sortByInstallTime(pm, cachedCatalog) : cachedCatalog;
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
        // The grid is resolution-adaptive: the user's card scale sets the target card width, then
        // columns and rows are computed from the real screen size so the grid always fills the page.
        GridMetrics gm = computeGridMetrics(p);
        gridLayoutKey = gridLayoutKey(p);
        int cellGap = gm.gap, cellW = gm.cellW, cellH = gm.cellH, cols = gm.cols;
        int cellCapacity = gm.count;
        List<View> cells = new ArrayList<>();
        if (recentInstalled) {
            // One screen only: the newest installs plus a trailing "返回" cell back to 所有应用.
            int shown = Math.min(items.size(), Math.max(1, cellCapacity - 1));
            for (int i = 0; i < shown; i++) {
                AppCatalog.Item it = items.get(i);
                cells.add(buildAppCell(pm, it.component, it.label));
            }
            cells.add(buildActionCell(cellW, "‹", "返回",
                    v -> { recentInstalled = false; buildAppsPage(); rebuildHeaderRight(); }));
        } else {
            boolean showMore = p.shadeShowMore();
            boolean needMore = showMore && items.size() > cellCapacity - 1;
            int shown = (!showMore || expanded) ? items.size()
                    : Math.min(items.size(), cellCapacity - (needMore ? 1 : 0));
            for (int i = 0; i < shown; i++) {
                AppCatalog.Item it = items.get(i);
                cells.add(buildAppCell(pm, it.component, it.label));
            }
            if (showMore && !expanded && needMore) {
                int rest = items.size() - shown;
                // The last cell of the collapsed page is always the "更多" entry.
                cells.add(buildActionCell(cellW, "⋯", "更多 " + rest,
                        v -> { expanded = true; buildAppsPage(); }));
            }
            if (showMore && expanded) {
                cells.add(buildActionCell(cellW, "⌃", "收起",
                        v -> { expanded = false; buildAppsPage(); }));
                cells.add(buildActionCell(cellW, "☰", "设置",
                        v -> { if (listener != null) listener.onOpenSettings(); }));
            } else if (!showMore) {
                // Without the "更多" entry every app is shown directly; keep a Settings tile at the end.
                cells.add(buildActionCell(cellW, "☰", "设置",
                        v -> { if (listener != null) listener.onOpenSettings(); }));
            }
        }
        focusCells.addAll(cells);
        if (focusIndex < 0) focusIndex = 0;
        if (focusIndex >= focusCells.size()) focusIndex = focusCells.size() - 1;
        int total = cells.size();
        if (!expanded && gm.topPad > 0) {
            View spacer = new View(wc);
            appsPage.addView(spacer, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, gm.topPad));
        }
        int rowCount = (total + cols - 1) / cols;
        for (int r = 0; r < rowCount; r++) {
            LinearLayout row = new LinearLayout(wc);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(gm.leftPad, 0, gm.leftPad, 0);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            if (r > 0) rlp.topMargin = Util.dp(wc, ROW_GAP_DP);
            appsPage.addView(row, rlp);
            for (int c = 0; c < cols; c++) {
                if (c > 0 && cellGap > 0) {
                    View gapView = new View(wc);
                    row.addView(gapView, new LinearLayout.LayoutParams(cellGap, cellH));
                }
                int idx = r * cols + c;
                if (idx < total) {
                    row.addView(cells.get(idx), new LinearLayout.LayoutParams(cellW, cellH));
                } else {
                    row.addView(new View(wc), new LinearLayout.LayoutParams(cellW, cellH));
                }
            }
        }
        updateFocus();
    }

    /** Resolution-adaptive grid geometry for the current screen and saved card scale. */
    private static final class GridMetrics {
        final int cols, rows, cellW, cellH, gap, count;
        final int leftPad, topPad;
        GridMetrics(int cols, int rows, int cellW, int cellH, int gap, int leftPad, int topPad) {
            this.cols = cols;
            this.rows = rows;
            this.cellW = cellW;
            this.cellH = cellH;
            this.gap = gap;
            this.leftPad = leftPad;
            this.topPad = topPad;
            this.count = cols * rows;
        }
    }

    private GridMetrics computeGridMetrics(Prefs p) {
        float density = wc.getResources().getDisplayMetrics().density;
        int screenW = wc.getResources().getDisplayMetrics().widthPixels;
        int screenH = wc.getResources().getDisplayMetrics().heightPixels;
        int gap = Util.dp(wc, 4);
        int inset = Util.dp(wc, GRID_INSET_DP);
        float scale = Math.max(MIN_CARD_SCALE, Math.min(MAX_CARD_SCALE, p.shadeCardScale()));
        // The card keeps its own exact size for every scale step (continuous zoom), rather than
        // being stretched to fill whatever is left over. Columns/rows are the maximum that fit.
        int cellW = Math.max(1, Math.round(BASE_CARD_DP * scale * density));
        int cellH = Math.max(1, Math.round(cellW * 1.06f));
        int availW = Math.max(1, screenW - 2 * inset);
        int cols = (int) Math.floor(availW / (float) (cellW + 2 * gap));
        cols = Math.max(2, Math.min(10, cols));
        int maxW = (availW - 2 * gap * cols) / cols;
        if (maxW > 0 && cellW > maxW) {
            cellW = maxW;
            cellH = Math.max(1, Math.round(cellW * 1.06f));
        }
        int availH = Math.max(1, screenH - Util.dp(wc, CHROME_DP));
        int rowGap = Util.dp(wc, ROW_GAP_DP);
        int rows = (int) Math.floor((availH + rowGap) / (float) (cellH + rowGap));
        rows = Math.max(1, Math.min(8, rows));

        // The outer edge distance always follows the standard 100% card size: never push smaller
        // or larger cards away from the screen edges. Extra horizontal space is shared between
        // columns instead of becoming a wider side margin.
        int stdCellW = Math.max(1, Math.round(BASE_CARD_DP * density));
        int stdCellH = Math.max(1, Math.round(stdCellW * 1.06f));
        int stdCols = Math.max(2, Math.min(10,
                (int) Math.floor(availW / (float) (stdCellW + 2 * gap))));
        int stdMaxW = (availW - 2 * gap * stdCols) / stdCols;
        if (stdMaxW > 0 && stdCellW > stdMaxW) {
            stdCellW = stdMaxW;
            stdCellH = Math.max(1, Math.round(stdCellW * 1.06f));
        }
        int stdLeft = Math.max(0, (availW - stdCols * (stdCellW + 2 * gap)) / 2);
        int edge = stdLeft + gap;
        int stdRows = Math.max(1, Math.min(8,
                (int) Math.floor((availH + rowGap) / (float) (stdCellH + rowGap))));
        int stdUsedH = stdRows * stdCellH + (stdRows - 1) * rowGap;
        int stdTop = Math.max(0, (availH - stdUsedH) / 2);

        int innerTotal = Math.max(0, availW - 2 * edge - cols * cellW);
        int hGap = cols > 1 ? innerTotal / (cols - 1) : 0;
        int usedW = 2 * edge + cols * cellW + (cols - 1) * hGap;
        int leftPad = edge + Math.max(0, (availW - usedW) / 2);
        int usedH = rows * cellH + (rows - 1) * rowGap;
        int topPad = Math.min(stdTop, Math.max(0, (availH - usedH) / 2));
        return new GridMetrics(cols, rows, cellW, cellH, hGap, leftPad, topPad);
    }

    private String gridLayoutKey(Prefs p) {
        android.util.DisplayMetrics dm = wc.getResources().getDisplayMetrics();
        return dm.widthPixels + "x" + dm.heightPixels + "@" + dm.density
                + "|" + p.shadeCardScale() + "|" + p.shadeShowMore();
    }

    /** Apps ordered by first-install time, newest first (the 最近安装 one-screen grid). */
    private List<AppCatalog.Item> sortByInstallTime(PackageManager pm, List<AppCatalog.Item> src) {
        List<AppCatalog.Item> out = new ArrayList<>(src);
        final Map<String, Long> times = new HashMap<>();
        for (AppCatalog.Item it : out) {
            long t = 0L;
            try {
                t = pm.getPackageInfo(it.pkg(), 0).firstInstallTime;
            } catch (Throwable ignored) { }
            times.put(it.component, t);
        }
        out.sort((a, b) -> {
            long ta = times.containsKey(a.component) ? times.get(a.component) : 0L;
            long tb = times.containsKey(b.component) ? times.get(b.component) : 0L;
            if (ta != tb) return Long.compare(tb, ta);
            return a.label.compareTo(b.label);
        });
        return out;
    }

    private View buildAppCell(PackageManager pm, final String comp, String label) {        AppCardView card = new AppCardView(wc);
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
        AudioControl.addListener(quickAudioListener);
        hideQuickPanel(false);
        main.removeCallbacks(companionIdleReset);
        closeSortMenu();
        closeSizeMenu();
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
        boolean wasExpanded = expanded || recentInstalled;
        expanded = false;
        recentInstalled = false;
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
        } else if (page == PAGE_RECENT) {
            // Refresh the background-apps list each time the console is shown.
            Bg.post(() -> {
                List<Shell.RootTask> tasks = Shell.getAppTasks();
                main.post(() -> {
                    if (consoleAttached && page == PAGE_RECENT && recentAppsView != null) {
                        rebuildRecentList(tasks);
                    }
                });
            });
        }
        rebuildMenu();
        // Reuse the existing grid when nothing that changes it happened: rebuilding it reloads
        // every app icon and re-renders bitmaps on the main thread during the pull-down reveal.
        boolean needGrid = wasExpanded || appsPage.getChildCount() == 0 || cachedCatalog == null
                || !catalogKey(new Prefs(app)).equals(cachedCatalogKey)
                || gridLayoutKey == null
                || !gridLayoutKey(new Prefs(app)).equals(gridLayoutKey);
        if (needGrid) buildAppsPage();
        else updateFocus();
        settlePage((float) page);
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
        AudioControl.removeListener(quickAudioListener);
        hideQuickPanel(false);
        closeSortMenu();
        closeSizeMenu();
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
        // Closing the document field first also dismisses the native input window.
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

    // ------------------------------------------------------------------ quick controls (second pull-down)

    private TextView quickText(String text, float size, int color, boolean bold) {
        TextView t = new TextView(wc);
        t.setText(text);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        if (bold) t.getPaint().setFakeBoldText(true);
        return t;
    }

    private LinearLayout quickCard() {
        LinearLayout card = new LinearLayout(wc);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(CARD_BG);
        bg.setCornerRadius(Util.dp(wc, 20));
        bg.setStroke(Math.max(1, Util.dp(wc, 1)), SHEET_BORDER);
        card.setBackground(bg);
        card.setElevation(Util.dp(wc, 3));
        int p = Util.dp(wc, 14);
        card.setPadding(p, p, p, p);
        return card;
    }

    private GradientDrawable quickPillBg(boolean soft) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(Util.dp(wc, 14));
        g.setColor(soft ? ACCENT_SOFT : CARD_BG);
        if (!soft) g.setStroke(Math.max(1, Util.dp(wc, 1)), SHEET_BORDER);
        return g;
    }

private int clamp100(int v) {
        return Math.max(1, Math.min(100, v));
    }

    private GradientDrawable quickChipBg(boolean selected, boolean warn) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(Util.dp(wc, 14));
        if (warn) {
            g.setColor(0xFFFFF4E5);
            g.setStroke(Math.max(1, Util.dp(wc, 1)), 0xFFE7B676);
        } else if (selected) {
            g.setColor(ACCENT_SOFT);
            g.setStroke(Math.max(Math.round(Util.dp(wc, 1.2f)), 2), ACCENT);
        } else {
            g.setColor(SURFACE_IDLE);
            g.setStroke(Math.max(1, Util.dp(wc, 1)), STROKE_IDLE);
        }
        return g;
    }

    private void buildQuickPanel() {
        quickRoot = new FrameLayout(wc);
        quickRoot.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, pageColors));
        quickRoot.setClickable(true);
        quickRoot.setVisibility(View.GONE);

        LinearLayout wrap = new LinearLayout(wc);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(Util.dp(wc, 8), Util.dp(wc, 8), Util.dp(wc, 8), Util.dp(wc, 8));

        // Shizuku warning banner — shown at the very top whenever Shizuku isn't running,
        // because almost every control in this panel (screen power, brightness, cross-screen
        // moves, media transport) silently degrades without it.
        quickShizukuBanner = buildShizukuBanner();
        wrap.addView(quickShizukuBanner, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // Header: title + 返回 pill.
        LinearLayout header = new LinearLayout(wc);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titleBox = new LinearLayout(wc);
        titleBox.setOrientation(LinearLayout.VERTICAL);
        titleBox.setPadding(Util.dp(wc, 4), 0, 0, 0);
        titleBox.addView(quickText("快捷控制", 21f, TEXT_MAIN, true));
        TextView headSub = quickText("亮度 · 声音", 11.5f, TEXT_SUB, false);
        LinearLayout.LayoutParams hsubLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        hsubLp.topMargin = Util.dp(wc, 3);
        titleBox.addView(headSub, hsubLp);
        header.addView(titleBox, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView backPill = quickText("返回", 13.5f, ACCENT_DEEP, true);
        backPill.setGravity(Gravity.CENTER);
        backPill.setBackground(quickPillBg(true));
        backPill.setPadding(Util.dp(wc, 18), Util.dp(wc, 9), Util.dp(wc, 18), Util.dp(wc, 9));
        backPill.setClickable(true);
        backPill.setOnClickListener(v -> hideQuickPanel(true));
        header.addView(backPill, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        wrap.addView(header, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // Three cards across the top: 亮度 (3 sliders) | 音量 | 媒体播放.
        LinearLayout row = new LinearLayout(wc);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        rowLp.topMargin = Util.dp(wc, 10);
        wrap.addView(row, rowLp);

        // ---- 亮度: 双屏 / 上屏 / 下屏 三条竖排滑杆
        LinearLayout bright = quickCard();
        int bpad = Util.dp(wc, 10);
        bright.setPadding(bpad, Util.dp(wc, 12), bpad, bpad);
        bright.addView(quickText("亮度", 16f, TEXT_MAIN, true), new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout bCols = new LinearLayout(wc);
        bCols.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams bcolsLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        bcolsLp.topMargin = Util.dp(wc, 4);
        bright.addView(bCols, bcolsLp);
        bCols.addView(quickBrightCol("双屏", 0), new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.MATCH_PARENT, 1f));
        bCols.addView(quickBrightCol("上屏", 1), new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.MATCH_PARENT, 1f));
        bCols.addView(quickBrightCol("下屏", 2), new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.MATCH_PARENT, 1f));

        LinearLayout.LayoutParams brightLp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.MATCH_PARENT, 1.03f);
        brightLp.setMarginEnd(Util.dp(wc, 6));
        row.addView(bright, brightLp);

        // ---- 声音（全局音量 + 上屏/下屏音量 + 声音输出）
        LinearLayout volCard = quickCard();
        volCard.setPadding(Util.dp(wc, 10), Util.dp(wc, 12), Util.dp(wc, 10), Util.dp(wc, 10));

        // Header: 声音 title + mute pill
        LinearLayout volHead = new LinearLayout(wc);
        volHead.setOrientation(LinearLayout.HORIZONTAL);
        volHead.setGravity(Gravity.CENTER_VERTICAL);
        volHead.addView(quickText("声音", 16f, TEXT_MAIN, true), new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        quickVolMute = quickText("静音", 13.5f, ACCENT_DEEP, true);
        quickVolMute.setGravity(Gravity.CENTER);
        quickVolMute.setBackground(quickPillBg(true));
        quickVolMute.setPadding(Util.dp(wc, 14), Util.dp(wc, 8), Util.dp(wc, 14), Util.dp(wc, 8));
        quickVolMute.setClickable(true);
        quickVolMute.setOnClickListener(v -> {
            if (quickVolDisc) {
                refreshQuickAudio();
                return;
            }
            AudioControl.toggleMute(app);
            refreshQuickAudio();
        });
        volHead.addView(quickVolMute, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        volCard.addView(volHead, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // Volume row: global + upper + lower sliders side by side
        LinearLayout volRow = new LinearLayout(wc);
        volRow.setOrientation(LinearLayout.HORIZONTAL);
        volRow.setGravity(Gravity.BOTTOM);
        LinearLayout.LayoutParams volRowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        volRowLp.topMargin = Util.dp(wc, 6);
        volCard.addView(volRow, volRowLp);

        // Upper screen volume slider
        quickVolUpSlider = new VerticalSliderView(wc);
        quickVolUpSlider.setMax(15);
        quickVolUpSlider.setContentDescription("上屏媒体音量");
        quickVolUpSlider.setListener((value, fromUser, done) -> {
            if (!fromUser) return;
            Bg.post(() -> ScreenControl.applyVolume(app, Prefs.UPPER_DISPLAY, value));
            if (done) refreshQuickAudio();
        });
        LinearLayout colUp = quickVolCol("上屏", quickVolUpSlider);
        quickVolUpVal = (TextView) colUp.getChildAt(colUp.getChildCount() - 1);
        volRow.addView(colUp, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.MATCH_PARENT, 1f));

        // Lower screen volume slider
        quickVolLowSlider = new VerticalSliderView(wc);
        quickVolLowSlider.setMax(15);
        quickVolLowSlider.setContentDescription("下屏媒体音量");
        quickVolLowSlider.setListener((value, fromUser, done) -> {
            if (!fromUser) return;
            Bg.post(() -> ScreenControl.applyVolume(app, Prefs.LOWER_DISPLAY, value));
            if (done) refreshQuickAudio();
        });
        LinearLayout colLow = quickVolCol("下屏", quickVolLowSlider);
        quickVolLowVal = (TextView) colLow.getChildAt(colLow.getChildCount() - 1);
        LinearLayout.LayoutParams colLowLp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        colLowLp.setMarginStart(Util.dp(wc, 6));
        volRow.addView(colLow, colLowLp);

        // Global volume slider (rightmost)
        quickVolSlider = new VerticalSliderView(wc);
        quickVolSlider.setMax(15);
        quickVolSlider.setContentDescription("全局媒体音量");
        LinearLayout colGlobal = quickVolCol("全局", quickVolSlider);
        quickVolGlobalVal = (TextView) colGlobal.getChildAt(colGlobal.getChildCount() - 1);
        LinearLayout.LayoutParams colGlobalLp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        colGlobalLp.setMarginStart(Util.dp(wc, 6));
        volRow.addView(colGlobal, colGlobalLp);

        // Warning text (disconnect / mute info)
        quickVolWarn = quickText("", 9.5f, 0xFFB45309, true);
        quickVolWarn.setGravity(Gravity.CENTER);
        quickVolWarn.setMaxLines(4);
        quickVolWarn.setVisibility(View.GONE);
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        wlp.topMargin = Util.dp(wc, 4);
        volCard.addView(quickVolWarn, wlp);

        LinearLayout.LayoutParams volCardLp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.MATCH_PARENT, 1.3f);
        row.addView(volCard, volCardLp);

        // ---- 声音输出: full-width slim card below the two cards
        LinearLayout outCard = new LinearLayout(wc);
        outCard.setOrientation(LinearLayout.HORIZONTAL);
        outCard.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable outBg = new GradientDrawable();
        outBg.setColor(CARD_BG);
        outBg.setCornerRadius(Util.dp(wc, 18));
        outBg.setStroke(Math.max(1, Util.dp(wc, 1)), SHEET_BORDER);
        outCard.setBackground(outBg);
        outCard.setElevation(Util.dp(wc, 3));
        outCard.setPadding(Util.dp(wc, 14), Util.dp(wc, 8), Util.dp(wc, 10), Util.dp(wc, 8));

        TextView outTitle = quickText("声音输出", 14f, TEXT_MAIN, true);
        outCard.addView(outTitle, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        HorizontalScrollView outScroll = new HorizontalScrollView(wc);
        outScroll.setHorizontalScrollBarEnabled(false);
        outScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        quickOutputChips = new LinearLayout(wc);
        quickOutputChips.setOrientation(LinearLayout.HORIZONTAL);
        quickOutputChips.setGravity(Gravity.CENTER_VERTICAL);
        outScroll.addView(quickOutputChips, new HorizontalScrollView.LayoutParams(
                HorizontalScrollView.LayoutParams.WRAP_CONTENT, HorizontalScrollView.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        scrollLp.setMarginStart(Util.dp(wc, 12));
        outCard.addView(outScroll, scrollLp);

        // Media transport buttons (right side): prev + play + pause + next.
        // Play and pause are both visible at all times — no icon flipping, no stale-state
        // flicker. They send one-directional keys (KEYCODE_MEDIA_PLAY / KEYCODE_MEDIA_PAUSE)
        // so each only acts when the session is in the matching state. A 480ms background poll
        // dims whichever one is not the current action, purely as a visual hint.
        LinearLayout mediaBtns = new LinearLayout(wc);
        mediaBtns.setOrientation(LinearLayout.HORIZONTAL);
        mediaBtns.setGravity(Gravity.CENTER_VERTICAL);
        TextView prevBtn = quickText("⏮", 16f, ACCENT_DEEP, true);
        prevBtn.setGravity(Gravity.CENTER);
        prevBtn.setPadding(Util.dp(wc, 10), Util.dp(wc, 6), Util.dp(wc, 10), Util.dp(wc, 6));
        prevBtn.setClickable(true);
        prevBtn.setOnClickListener(v -> onQuickMediaKey(MediaControl.KEY_PREVIOUS));
        mediaBtns.addView(prevBtn);
        quickTransportPlay = quickText("▶", 16f, ACCENT_DEEP, true);
        quickTransportPlay.setGravity(Gravity.CENTER);
        quickTransportPlay.setPadding(Util.dp(wc, 10), Util.dp(wc, 6), Util.dp(wc, 10), Util.dp(wc, 6));
        quickTransportPlay.setClickable(true);
        quickTransportPlay.setOnClickListener(v -> onQuickMediaKey(MediaControl.KEY_PLAY));
        LinearLayout.LayoutParams ppLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ppLp.setMarginStart(Util.dp(wc, 4));
        mediaBtns.addView(quickTransportPlay, ppLp);
        quickTransportPause = quickText("⏸", 16f, ACCENT_DEEP, true);
        quickTransportPause.setGravity(Gravity.CENTER);
        quickTransportPause.setPadding(Util.dp(wc, 10), Util.dp(wc, 6), Util.dp(wc, 10), Util.dp(wc, 6));
        quickTransportPause.setClickable(true);
        quickTransportPause.setOnClickListener(v -> onQuickMediaKey(MediaControl.KEY_PAUSE));
        LinearLayout.LayoutParams paLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        paLp.setMarginStart(Util.dp(wc, 2));
        mediaBtns.addView(quickTransportPause, paLp);
        TextView nextBtn = quickText("⏭", 16f, ACCENT_DEEP, true);
        nextBtn.setGravity(Gravity.CENTER);
        nextBtn.setPadding(Util.dp(wc, 10), Util.dp(wc, 6), Util.dp(wc, 10), Util.dp(wc, 6));
        nextBtn.setClickable(true);
        nextBtn.setOnClickListener(v -> onQuickMediaKey(MediaControl.KEY_NEXT));
        LinearLayout.LayoutParams nextLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        nextLp.setMarginStart(Util.dp(wc, 4));
        mediaBtns.addView(nextBtn, nextLp);
        LinearLayout.LayoutParams mediaLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        mediaLp.setMarginStart(Util.dp(wc, 8));
        outCard.addView(mediaBtns, mediaLp);

        LinearLayout.LayoutParams outLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        outLp.topMargin = Util.dp(wc, 8);
        wrap.addView(outCard, outLp);

        // Footer hint (also a wide, forgiving area for the swipe-up-to-dismiss gesture).
        TextView foot = quickText("上滑返回控制台 · 下次在控制台顶部再次下滑可打开", 10.5f, TEXT_SUB, false);
        foot.setGravity(Gravity.CENTER);
        foot.setPadding(0, Util.dp(wc, 7), 0, Util.dp(wc, 4));
        wrap.addView(foot, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        quickRoot.addView(wrap, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        addView(quickRoot, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        quickVolSlider.setListener((value, fromUser, done) -> {
            if (!fromUser || !quickOpen) return;
            quickVolTracking = !done;
            quickAudioGen++;
            quickVolCur = value;
            quickVolMuted = value == 0;
            if (value > 0) {
                quickVolDisc = false;
            }
            if (quickVolGlobalVal != null) {
                int pct = (int) Math.round(value * 100.0 / quickVolMax);
                quickVolGlobalVal.setText(pct + "%");
            }
            updateQuickMuteBtn();
            applyQuickWarnText();
            if (value > 0) {
                // Chips reflect the cleared disconnect guard too.
                rebuildQuickOutputChips();
            }
            quickPendingVol = value;
            main.removeCallbacks(quickVolTask);
            main.postDelayed(quickVolTask, done ? 0 : 60);
        });
    }

    private LinearLayout quickBrightCol(String label, final int which) {
        LinearLayout col = new LinearLayout(wc);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView lab = quickText(label, 12.5f, TEXT_MAIN, true);
        lab.setGravity(Gravity.CENTER);
        col.addView(lab, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        VerticalSliderView sv = new VerticalSliderView(wc);
        sv.setMax(100);
        sv.setContentDescription(label + "亮度");
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        slp.topMargin = Util.dp(wc, 3);
        slp.bottomMargin = Util.dp(wc, 3);
        col.addView(sv, slp);
        TextView val = quickText("75%", 13.5f, ACCENT_DEEP, true);
        val.setGravity(Gravity.CENTER);
        col.addView(val, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        if (which == 0) { quickBrightBoth = sv; quickBrightBothVal = val; }
        else if (which == 1) { quickBrightUp = sv; quickBrightUpVal = val; }
        else { quickBrightLow = sv; quickBrightLowVal = val; }
        sv.setListener((value, fromUser, done) -> onQuickBrightChanged(which, value, fromUser, done));
        return col;
    }

    /** Builds a vertical volume slider column with label + slider + percentage value. */
    private LinearLayout quickVolCol(String label, VerticalSliderView sv) {
        LinearLayout col = new LinearLayout(wc);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView lab = quickText(label, 12.5f, TEXT_MAIN, true);
        lab.setGravity(Gravity.CENTER);
        col.addView(lab, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        slp.topMargin = Util.dp(wc, 3);
        slp.bottomMargin = Util.dp(wc, 3);
        col.addView(sv, slp);
        TextView val = quickText("40%", 13.5f, ACCENT_DEEP, true);
        val.setGravity(Gravity.CENTER);
        col.addView(val, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return col;
    }

    private void onQuickBrightChanged(int which, int value, boolean fromUser, boolean done) {
        if (!fromUser || !quickOpen) return;
        quickBrightTracking = !done;
        quickBrightGen++;
        if (which == 0) {
            quickBrightBothCur = value;
            quickBrightUpper = value;
            quickBrightLower = value;
            quickPendingBrightBoth = value;
            quickPendingBrightUp = -1;
            quickPendingBrightLow = -1;
        } else if (which == 1) {
            quickBrightUpper = value;
            quickBrightBothCur = Math.round((quickBrightUpper + quickBrightLower) / 2f);
            quickPendingBrightBoth = -1;
            quickPendingBrightUp = value;
            quickPendingBrightLow = -1;
        } else {
            quickBrightLower = value;
            quickBrightBothCur = Math.round((quickBrightUpper + quickBrightLower) / 2f);
            quickPendingBrightBoth = -1;
            quickPendingBrightUp = -1;
            quickPendingBrightLow = value;
        }
        setQuickBrightViews();
        main.removeCallbacks(quickBrightTask);
        main.postDelayed(quickBrightTask, done ? 0 : 70);
    }

    private void setQuickBrightViews() {
        if (quickBrightBoth != null) quickBrightBoth.setValue(quickBrightBothCur);
        if (quickBrightUp != null) quickBrightUp.setValue(quickBrightUpper);
        if (quickBrightLow != null) quickBrightLow.setValue(quickBrightLower);
        if (quickBrightBothVal != null) quickBrightBothVal.setText(quickBrightBothCur + "%");
        if (quickBrightUpVal != null) quickBrightUpVal.setText(quickBrightUpper + "%");
        if (quickBrightLowVal != null) quickBrightLowVal.setText(quickBrightLower + "%");
    }

    private TextView quickMediaBtn(String label, boolean primary) {
        TextView b = quickText(label, 12.5f, primary ? ACCENT_DEEP : TEXT_MAIN, primary);
        b.setGravity(Gravity.CENTER);
        b.setSingleLine(true);
        b.setIncludeFontPadding(false);
        b.setClickable(true);
        b.setBackground(quickChipBg(primary, false));
        b.setPadding(Util.dp(wc, 4), 0, Util.dp(wc, 4), 0);
        return b;
    }

    private void updateQuickMuteBtn() {
        if (quickVolMute == null) return;
        quickVolMute.setText(quickVolDisc ? "已静音" : (quickVolMuted ? "恢复" : "静音"));
        quickVolMute.setAlpha(quickVolDisc ? 0.7f : 1f);
    }

    private void applyQuickWarnText() {
        if (quickVolWarn == null) return;
        if (quickOutputMsg != null && !quickOutputMsg.isEmpty()) {
            quickVolWarn.setVisibility(View.VISIBLE);
            quickVolWarn.setText(quickOutputMsg);
            return;
        }
        if (quickVolDisc) {
            String label = quickDiscLabel.isEmpty() ? "耳机" : quickDiscLabel;
            quickVolWarn.setVisibility(View.VISIBLE);
            quickVolWarn.setText(label + "已断开\n已停止播放 · 扬声器已静音");
        } else {
            quickVolWarn.setVisibility(View.GONE);
        }
    }

    private void showQuickPanel() {
        // Legacy instant-open path (kept for callers that don't want follow-finger).
        if (quickOpen || quickRoot == null || !consoleAttached) return;
        beginQuickFollow(swipeDownY);
        settleQuickPanelOpen();
    }

    /**
     * Enter follow-finger mode: prepare the quick panel data and show it hidden just
     * above the console, so the next MOVE events translate it down proportionally.
     */
    private void beginQuickFollow(float startY) {
        if (quickOpen || quickRoot == null || !consoleAttached) return;
        closeSortMenu();
        closeSizeMenu();
        closeTargetChooser();
        quickOpen = true;
        quickTrack = false;
        quickDismissTrack = false;
        quickBrightTracking = false;
        quickVolTracking = false;
        quickOutputMsg = null;

        // Immediately show the last known values; live values are read right after.
        quickBrightUpper = clamp100(ScreenControl.savedBrightness(app, Prefs.UPPER_DISPLAY));
        quickBrightLower = clamp100(ScreenControl.savedBrightness(app, Prefs.LOWER_DISPLAY));
        quickBrightBothCur = Math.round((quickBrightUpper + quickBrightLower) / 2f);
        setQuickBrightViews();

        quickVolMax = Math.max(1, AudioControl.maxVolume(app));
        quickVolSlider.setMax(quickVolMax);
        quickVolDisc = AudioControl.isDisconnectMuted(app);
        quickDiscLabel = "";
        quickVolMuted = quickVolDisc || AudioControl.isManualMuted(app);
        quickVolCur = quickVolMuted ? 0 : AudioControl.baseVolume(app);
        quickVolSlider.setValue(quickVolCur);
        if (quickVolGlobalVal != null) {
            int pct = (int) Math.round(quickVolCur * 100.0 / quickVolMax);
            quickVolGlobalVal.setText(pct + "%");
        }
        updateQuickMuteBtn();
        applyQuickWarnText();

        // Media: placeholder first, then live session info from dumpsys media_session.
        quickMediaObj = new MediaControl.State();
        applyQuickMedia(quickMediaObj);

        // Show panel hidden just above its resting position; MOVE events will slide it in.
        quickRoot.animate().cancel();
        quickRoot.setVisibility(View.VISIBLE);
        quickFollowing = true;
        quickFollowBaseY = startY;
        float hiddenOffset = -Util.dp(wc, 240);
        quickRoot.setAlpha(0f);
        quickRoot.setTranslationY(hiddenOffset);

        refreshQuickBrightness();
        refreshQuickAudio();
        refreshQuickMedia();
        main.removeCallbacks(quickMediaPoller);
        main.postDelayed(quickMediaPoller, 1600);
    }

    /**
     * Settle the quick panel into its fully-open resting position with a short animation.
     */
    private void settleQuickPanelOpen() {
        if (quickRoot == null) return;
        // The user has discovered the pull-down; hide the hint bar for future visits.
        app.getSharedPreferences("duo", android.content.Context.MODE_PRIVATE)
                .edit().putBoolean("quickPullHintDismissed", true).apply();
        if (sheetBody != null) {
            for (int i = 0; i < sheetBody.getChildCount(); i++) {
                View child = sheetBody.getChildAt(i);
                if (child instanceof TextView && "⌄ 顶部再次下拉展开快捷控制".contentEquals(((TextView) child).getText())) {
                    child.setVisibility(View.GONE);
                }
            }
        }
        quickRoot.animate().cancel();
        quickRoot.animate().alpha(1f).translationY(0f)
                .setDuration(180)
                .setInterpolator(new android.view.animation.DecelerateInterpolator())
                .start();
    }

    /**
     * Reject the follow gesture: slide the quick panel back up and hide it.
     */
    private void cancelQuickPanelFollow() {
        if (quickRoot == null) return;
        quickOpen = false;
        quickRoot.animate().cancel();
        quickRoot.animate().alpha(0f).translationY(-Util.dp(wc, 240))
                .setDuration(140)
                .setInterpolator(new android.view.animation.AccelerateInterpolator())
                .withEndAction(() -> {
                    if (!quickOpen && quickRoot != null) quickRoot.setVisibility(View.GONE);
                })
                .start();
        main.removeCallbacks(quickMediaPoller);
    }

    private void hideQuickPanel(boolean animate) {
        if (quickRoot == null) return;
        boolean wasOpen = quickOpen;
        quickOpen = false;
        quickTrack = false;
        quickActive = false;
        quickDismissTrack = false;
        quickBrightTracking = false;
        quickVolTracking = false;
        main.removeCallbacks(quickMediaPoller);
        main.removeCallbacks(quickMediaRefreshTask);
        main.removeCallbacks(quickOutputMsgClear);
        quickRoot.animate().cancel();
        if (!animate || !wasOpen) {
            quickRoot.setVisibility(View.GONE);
            return;
        }
        quickRoot.animate().alpha(0f).translationY(-Util.dp(wc, 14))
                .setDuration(130)
                .setInterpolator(new android.view.animation.AccelerateInterpolator())
                .withEndAction(() -> {
                    if (!quickOpen && quickRoot != null) quickRoot.setVisibility(View.GONE);
                }).start();
    }

    private void refreshQuickBrightness() {
        if (!quickOpen || quickRoot == null) return;
        final int gen = ++quickBrightGen;
        Bg.post(() -> {
            int b0 = ScreenControl.readBrightness(app, Prefs.UPPER_DISPLAY);
            int b2 = ScreenControl.readBrightness(app, Prefs.LOWER_DISPLAY);
            main.post(() -> {
                if (!quickOpen || gen != quickBrightGen || quickBrightTracking) return;
                if (b0 > 0) quickBrightUpper = clamp100(b0);
                if (b2 > 0) quickBrightLower = clamp100(b2);
                quickBrightBothCur = Math.round((quickBrightUpper + quickBrightLower) / 2f);
                setQuickBrightViews();
            });
        });
    }

    private void refreshQuickAudio() {
        if (!quickOpen || quickRoot == null) return;
        final int gen = ++quickAudioGen;
        Bg.post(() -> {
            final AudioControl.State st = AudioControl.readState(app);
            final ScreenControl.State scState = ScreenControl.readState(app);
            main.post(() -> {
                if (!quickOpen || gen != quickAudioGen) return;
                applyQuickAudio(st, scState);
            });
        });
    }

    private void applyQuickAudio(AudioControl.State st, ScreenControl.State scState) {
        quickVolMax = Math.max(1, st.max);
        quickVolDisc = st.disconnectMuted;
        quickDiscLabel = st.disconnectLabel == null ? "" : st.disconnectLabel;
        quickVolMuted = st.muted;
        if (quickVolSlider != null) {
            quickVolSlider.setMax(quickVolMax);
            if (!quickVolTracking) {
                quickVolCur = st.muted ? 0 : st.volume;
                quickVolSlider.setValue(quickVolCur);
            }
            if (quickVolGlobalVal != null) {
                int pct = (int) Math.round(quickVolCur * 100.0 / quickVolMax);
                quickVolGlobalVal.setText(pct + "%");
            }
        }
        // Upper/lower screen volume (real values from ScreenControl)
        if (quickVolUpSlider != null && scState != null) {
            quickVolUpSlider.setMax(scState.volUpperMax);
            quickVolUpSlider.setValue(scState.volUpper);
            if (quickVolUpVal != null) {
                int pct = (int) Math.round(scState.volUpper * 100.0 / Math.max(1, scState.volUpperMax));
                quickVolUpVal.setText(pct + "%");
            }
        }
        if (quickVolLowSlider != null && scState != null) {
            quickVolLowSlider.setMax(scState.volLowerMax);
            quickVolLowSlider.setValue(scState.volLower);
            if (quickVolLowVal != null) {
                int pct = (int) Math.round(scState.volLower * 100.0 / Math.max(1, scState.volLowerMax));
                quickVolLowVal.setText(pct + "%");
            }
        }
        updateQuickMuteBtn();
        applyQuickWarnText();
        quickSelPref = st.selectedPref == null ? AudioControl.KEY_AUTO : st.selectedPref;
        quickAudioDevices.clear();
        if (st.devices != null) quickAudioDevices.addAll(st.devices);
        rebuildQuickOutputChips();
    }

    private void rebuildQuickOutputChips() {
        if (quickOutputChips == null) return;
        quickOutputChips.removeAllViews();
        List<String[]> entries = new ArrayList<>(); // {key, label, warn}
        entries.add(new String[]{AudioControl.KEY_AUTO, "自动", "0"});
        boolean selectedExternalConnected = false;
        for (AudioControl.Device d : quickAudioDevices) {
            if (d.type == android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) continue;
            String label = d.label;
            if (!d.name.isEmpty() && !d.name.equals(label)) label = label + " · " + d.name;
            if (label.length() > 10) label = label.substring(0, 9) + "…";
            if (d.key().equals(quickSelPref)) selectedExternalConnected = true;
            entries.add(new String[]{d.key(), label, "0"});
        }
        // Keep the speaker available even when the device list is empty (e.g. no Shizuku yet).
        entries.add(1, new String[]{AudioControl.KEY_SPEAKER, "扬声器", "0"});
        if (quickVolDisc && !AudioControl.KEY_AUTO.equals(quickSelPref)
                && !AudioControl.KEY_SPEAKER.equals(quickSelPref) && !selectedExternalConnected) {
            String label = quickDiscLabel.isEmpty() ? "耳机" : quickDiscLabel;
            entries.add(new String[]{quickSelPref, label + "（已断开）", "1"});
        }
        for (int i = 0; i < entries.size(); i++) {
            String[] e = entries.get(i);
            final String key = e[0];
            final boolean warn = "1".equals(e[2]);
            final boolean selected = key.equals(quickSelPref) && !warn;
            TextView chip = quickText(e[1], 12.5f,
                    warn ? 0xFFB45309 : (selected ? ACCENT_DEEP : TEXT_MAIN), selected || warn);
            chip.setGravity(Gravity.CENTER);
            chip.setSingleLine(true);
            chip.setIncludeFontPadding(false);
            chip.setClickable(true);
            chip.setMinHeight(Util.dp(wc, 38));
            chip.setPadding(Util.dp(wc, 12), Util.dp(wc, 7), Util.dp(wc, 12), Util.dp(wc, 7));
            chip.setBackground(quickChipBg(selected, warn));
            chip.setOnClickListener(v -> quickPickOutput(key, warn));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.setMarginStart(Util.dp(wc, 7));
            quickOutputChips.addView(chip, lp);
        }
    }

    private void quickPickOutput(final String key, boolean warn) {
        if (quickAudioBusy) return;
        if (warn) {
            showQuickOutputMsg("耳机已断开，重新连接后会自动恢复");
            return;
        }
        if (!ShizukuExec.hasPermission()) {
            showQuickOutputMsg("需要 Shizuku 授权才能切换输出设备");
            return;
        }
        if (key.equals(quickSelPref) && !quickVolDisc) return;
        quickAudioBusy = true;
        showQuickOutputMsg("正在切换输出设备…");
        AudioControl.selectOutput(app, key, err -> {
            quickAudioBusy = false;
            if (err != null && !err.isEmpty()) showQuickOutputMsg(err);
            else showQuickOutputMsg("输出设备已切换");
            refreshQuickAudio();
        });
    }

    private void showQuickOutputMsg(String msg) {
        quickOutputMsg = msg;
        applyQuickWarnText();
        main.removeCallbacks(quickOutputMsgClear);
        main.postDelayed(quickOutputMsgClear, 2200);
    }

    // ---- media card

    private void applyQuickMedia(MediaControl.State st) {
        quickMediaObj = st;
        boolean has = st.hasSession;
        boolean playing = has && st.playing();
        String title;
        String sub;
        if (has) {
            title = st.title.isEmpty() ? (st.appLabel.isEmpty() ? "媒体会话" : st.appLabel) : st.title;
            sub = st.appLabel == null ? "" : st.appLabel;
            if (!st.artist.isEmpty()) sub = sub.isEmpty() ? st.artist : sub + " · " + st.artist;
            if (sub.isEmpty()) sub = playing ? "正在播放" : "已暂停";
        } else {
            title = "暂无正在播放的媒体";
            sub = "在上屏播放音乐或视频后可在这里控制";
        }
        if (quickMediaTitle != null) quickMediaTitle.setText(title);
        if (quickMediaSub != null) quickMediaSub.setText(sub);
        if (quickMediaState != null) {
            quickMediaState.setText(!has ? "未播放" : (playing ? "正在播放" : "已暂停"));
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(Util.dp(wc, 10));
            g.setColor(playing ? ACCENT_SOFT : SURFACE_IDLE);
            quickMediaState.setBackground(g);
            quickMediaState.setTextColor(playing ? ACCENT_DEEP : TEXT_SUB);
        }
        if (quickMediaPlay != null) {
            quickMediaPlay.setText(playing ? "暂停" : "播放");
        }
        if (quickTransportPlay != null && quickTransportPause != null) {
            // Both buttons are always visible; just dim the one that isn't the current action
            // so the user gets a hint without us having to flip icons around.
            quickTransportPlay.setAlpha(!has ? 0.6f : (playing ? 0.35f : 1f));
            quickTransportPause.setAlpha(!has ? 0.6f : (playing ? 1f : 0.35f));
        }
    }

    private void refreshQuickMedia() {
        if (!quickOpen || quickRoot == null) return;
        refreshShizukuBanner();
        final int gen = ++quickMediaGen;
        Bg.post(() -> {
            final MediaControl.State st = MediaControl.readState(app);
            main.post(() -> {
                if (!quickOpen || gen != quickMediaGen) return;
                applyQuickMedia(st);
            });
        });
    }

    private void onQuickMediaKey(int keyCode) {
        if (!quickOpen) return;
        // Fire the key straight away — no optimistic icon flipping needed, play/pause are
        // both visible as permanent buttons. A background poll after 480ms refreshes which
        // of the two is dimmed to match the real playback state.
        MediaControl.sendKey(app, keyCode);
        main.removeCallbacks(quickMediaRefreshTask);
        main.postDelayed(quickMediaRefreshTask, 480);
    }

    // ---- Shizuku banner

    /** Builds the orange warning card shown at the top of the quick panel when Shizuku is off. */
    private LinearLayout buildShizukuBanner() {
        LinearLayout card = new LinearLayout(wc);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFFFFF3D6);
        bg.setCornerRadius(Util.dp(wc, 14));
        bg.setStroke(Math.max(1, Util.dp(wc, 1)), 0xFFE7C67A);
        card.setBackground(bg);
        int ph = Util.dp(wc, 14);
        int pv = Util.dp(wc, 10);
        card.setPadding(ph, pv, ph, pv);

        TextView title = quickText("⚠ Shizuku 未启动", 15f, 0xFF8A5A12, true);
        card.addView(title);

        TextView body = quickText(
                "双屏开关、亮度、跨屏流转、媒体键等大部分功能需要 Shizuku 授权。请打开 Shizuku App 启动服务，然后回到这里点「授权」。",
                11.5f, 0xFF8A5A12, false);
        body.setLineSpacing(0f, 1.2f);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        blp.topMargin = Util.dp(wc, 6);
        card.addView(body, blp);

        LinearLayout btnRow = new LinearLayout(wc);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams brlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        brlp.topMargin = Util.dp(wc, 10);
        card.addView(btnRow, brlp);

        TextView open = quickText("打开 Shizuku", 13f, 0xFFFFFFFF, true);
        open.setGravity(Gravity.CENTER);
        open.setClickable(true);
        GradientDrawable obg = new GradientDrawable();
        obg.setColor(0xFFB45309);
        obg.setCornerRadius(Util.dp(wc, 10));
        open.setBackground(obg);
        open.setPadding(Util.dp(wc, 14), Util.dp(wc, 8), Util.dp(wc, 14), Util.dp(wc, 8));
        open.setOnClickListener(v -> {
            try {
                Intent i = app.getPackageManager().getLaunchIntentForPackage("moe.shizuku.privileged.api");
                if (i != null) {
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    app.startActivity(i);
                }
            } catch (Throwable ignored) { }
        });
        btnRow.addView(open, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView dismiss = quickText("知道了", 13f, 0xFF8A5A12, false);
        dismiss.setGravity(Gravity.CENTER);
        dismiss.setClickable(true);
        GradientDrawable dbg = new GradientDrawable();
        dbg.setColor(0x00000000);
        dbg.setStroke(Math.max(1, Util.dp(wc, 1)), 0xFFE7C67A);
        dbg.setCornerRadius(Util.dp(wc, 10));
        dismiss.setBackground(dbg);
        dismiss.setPadding(Util.dp(wc, 14), Util.dp(wc, 8), Util.dp(wc, 14), Util.dp(wc, 8));
        dismiss.setOnClickListener(v -> card.setVisibility(View.GONE));
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        dLp.setMarginStart(Util.dp(wc, 8));
        btnRow.addView(dismiss, dLp);

        card.setVisibility(View.GONE);
        return card;
    }

    /** Show / hide the banner based on the current Shizuku state. */
    private void refreshShizukuBanner() {
        if (quickShizukuBanner == null) return;
        boolean alive = ShizukuExec.isBinderAlive();
        boolean granted = alive && ShizukuExec.hasPermission();
        // Only nag when Shizuku isn't running at all (alive=false). If it's alive but not
        // yet granted, the MainActivity row already prompts — don't double-nag here.
        quickShizukuBanner.setVisibility(!alive ? View.VISIBLE : View.GONE);
    }

    private boolean pointInQuickSlider(float x, float y) {
        return pointInView(quickBrightBoth, x, y) || pointInView(quickBrightUp, x, y)
                || pointInView(quickBrightLow, x, y) || pointInView(quickVolSlider, x, y);
    }

    private boolean pointInView(View v, float x, float y) {
        if (v == null || v.getVisibility() != View.VISIBLE) return false;
        Rect r = new Rect();
        v.getDrawingRect(r);
        offsetDescendantRectToMyCoords(v, r);
        return r.contains((int) x, (int) y);
    }

    /** True when the current page's content is scrolled to its very top (or is not scrollable). */
    private boolean pageContentAtTop() {
        switch (page) {
            case PAGE_RECENT:
                return recentAppsView instanceof ScrollView
                        && ((ScrollView) recentAppsView).getScrollY() <= 0;
            case PAGE_APPS:
                return appScroll != null && appScroll.getScrollY() <= 0;
            case PAGE_COMPANION:
                return companion == null || companion.isContentAtTop();
            default:
                return false;
        }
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
                quickTrack = false;
                quickActive = false;
                quickDismissTrack = false;
                dragBaseP = pageProgress;
                if (quickOpen) {
                    // Quick controls are open: only vertical sliders / buttons handle touches;
                    // a swipe up starting on any non-slider area dismisses the menu.
                    quickDismissTrack = !pointInQuickSlider(ev.getX(), ev.getY());
                    swipeTrack = false;
                    horizTrack = false;
                    return false;
                }
                // Only a swipe-up starting in the bottom strip retracts the whole console,
                // in every state (collapsed, expanded, drag-to-reorder). Everywhere else the
                // gesture belongs to the grid (scroll / drag / tap), never to the collapse.
                int h = getHeight();
                int bottomZone = Math.max(Util.dp(wc, 64), (int) (h * 0.09f));
                swipeTrack = sortMenu == null && sizeMenu == null && h > 0 && swipeDownY >= h - bottomZone;
                // In full-screen reading, a touch starting on the left / right edge may be an
                // inward swipe that leaves full-screen.
                int wpx = getWidth();
                if (fullscreen && wpx > 0) {
                    float zone = Util.dp(wc, 30);
                    if (swipeDownX <= zone) { edgeDir = 1; edgeTrack = true; }
                    else if (swipeDownX >= wpx - zone) { edgeDir = -1; edgeTrack = true; }
                }
                // A horizontal drag slides between the 全部应用 / 文档助手 pages (not in full-screen).
                horizTrack = !fullscreen && sortMenu == null && sizeMenu == null && targetChooser == null && !appDragging
                        && pageAnimator == null;
                // A second pull-down (from the console header/tabs, or from the top of any page's
                // content when it is already scrolled to the top) opens the quick controls.
                boolean clean = sortMenu == null && sizeMenu == null && targetChooser == null
                        && !appDragging && pageAnimator == null && !swipeTrack;
                // 文档浏览 only listens along its own header row (status bar + tab row / reader
                // toolbar); anything below that is the document body and must stay inert.
                int topZone = Util.dp(wc, page == PAGE_COMPANION ? 96 : 118);
                boolean fromTopChrome = swipeDownY <= topZone;
                // Pull-down opens the quick controls from the header area on every page. The
                // document page only answers inside that header band: a drag that starts in the
                // document body belongs to the document (or does nothing) and must not open them.
                boolean contentAtTop = !fullscreen && pageContentAtTop();
                quickTrack = clean && (fromTopChrome
                        || (page != PAGE_COMPANION && contentAtTop));
                return false;

            case MotionEvent.ACTION_MOVE:
                if (quickOpen) {
                    if (quickDismissTrack) {
                        float up = swipeDownY - ev.getY();
                        float dx = Math.abs(ev.getX() - swipeDownX);
                        if (up > Util.dp(wc, 26) && up > dx * 1.1f) {
                            quickDismissTrack = false;
                            quickActive = true;
                            hideQuickPanel(true);
                            return true;
                        }
                    }
                    return false;
                }
                if (quickTrack && !appDragging) {
                    float qdy = ev.getY() - swipeDownY;
                    float qdx = Math.abs(ev.getX() - swipeDownX);
                    if (qdy > Util.dp(wc, 14) && qdy > qdx * 1.15f) {
                        quickTrack = false;
                        quickActive = true;
                        swipeTrack = false;
                        horizTrack = false;
                        edgeTrack = false;
                        // Start follow-finger mode: reveal the quick panel proportionally
                        // to the remaining drag, then settle on release.
                        beginQuickFollow(ev.getY());
                        return true;
                    }
                }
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
                quickTrack = false;
                quickDismissTrack = false;
                return false;

            default:
                return false;
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (quickActive) {
            int act = ev.getActionMasked();
            if (act == MotionEvent.ACTION_MOVE && quickFollowing) {
                // Follow finger: translate the quick panel downward by the extra drag.
                float extraDy = ev.getY() - quickFollowBaseY;
                float hiddenOffset = -Util.dp(wc, 240); // fully hidden above the panel
                float reveal = Math.max(0, Math.min(-hiddenOffset, extraDy));
                if (quickRoot != null) {
                    quickRoot.setTranslationY(hiddenOffset + reveal);
                    quickRoot.setAlpha(Math.max(0f, Math.min(1f, reveal / (-hiddenOffset))));
                }
                return true;
            }
            if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                quickActive = false;
                if (quickFollowing) {
                    quickFollowing = false;
                    float extraDy = ev.getY() - quickFollowBaseY;
                    // Reveal more than half the hidden offset → expand; otherwise collapse.
                    boolean expand = extraDy > Util.dp(wc, 120) || act == MotionEvent.ACTION_CANCEL && false;
                    if (expand) {
                        settleQuickPanelOpen();
                    } else {
                        cancelQuickPanelFollow();
                    }
                }
            }
            return true;
        }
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
                // No follow-finger layout: just track the raw drag distance.
                // Pages switch on release (no horizontal translation, WebView stays untouched).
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
                float density = wc.getResources().getDisplayMetrics().density;
                int desired = page;
                // Edge guard: at the leftmost page, a rightward swipe goes nowhere;
                // at the rightmost page, a leftward swipe goes nowhere.
                boolean atLeftEdge = (page == PAGE_RECENT);
                boolean atRightEdge = (page == PAGE_LAST);
                // Distance threshold: dragged ~40dp horizontally → switch page.
                float dist = Math.abs(dx);
                float thresh = Util.dp(wc, 40);
                if (act == MotionEvent.ACTION_CANCEL) {
                    desired = page;
                } else if (atLeftEdge && dx > 0) {
                    desired = page;                              // already at leftmost
                } else if (atRightEdge && dx < 0) {
                    desired = page;                              // already at rightmost
                } else if (vx > 340f * density) {
                    desired = Math.max(PAGE_RECENT, page - 1);   // quick flick left
                } else if (vx < -340f * density) {
                    desired = Math.min(PAGE_LAST, page + 1);     // quick flick right
                } else if (dist > thresh) {
                    desired = (dx < 0) ? Math.min(PAGE_LAST, page + 1)
                                       : Math.max(PAGE_RECENT, page - 1);
                }
                if (desired != page) {
                    commitPageState(desired);
                    animatePageTo((float) desired);
                } else {
                    settlePage((float) desired);
                }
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
