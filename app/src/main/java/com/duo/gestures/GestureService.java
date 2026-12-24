package com.duo.gestures;

import android.accessibilityservice.AccessibilityService;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.animation.DecelerateInterpolator;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * Accessibility service that
 *  1) attaches a bottom gesture strip and a top pull-down strip on the LOWER display,
 *  2) shows a self-drawn pull-down panel with app shortcuts on the lower display,
 *  3) turns a long press of the physical BACK key into "move current app to the other display",
 *  4) turns a double tap of the physical BACK key into "switch the focused display" with a visual cue.
 */
public class GestureService extends AccessibilityService {
    public static volatile GestureService instance;

    private final Handler main = new Handler(Looper.getMainLooper());
    private DisplayManager displayManager;

    /** True when overlay windows are created with createWindowContext(display, ...); false = createDisplayContext. */
    private boolean overlayViaWindowContext = true;

    private WindowManager padWm;
    private GesturePadView padView;
    private WindowManager.LayoutParams padLp;
    private boolean padTouchEnabled = true;
    /** Height of the lower display in px, used to map pad-local tap coordinates back to the screen. */
    private int padScreenH;
    /** Uptime of the last tap replayed to the app below, used to ignore our own injected events. */
    private long lastPadTapForwardAt;
    private WindowManager topWm;
    private TopPullView topPullView;
    private WindowManager.LayoutParams topPullLp;
    private int topPullRestoredH = -1;
    private final List<WindowManager> edgeWms = new ArrayList<>();
    private final List<View> edgeViews = new ArrayList<>();
    private String appliedPadKey = "init";
    /** Last value written to Settings.Global.second_disable_back_gesture ("1"/"0"), null if unknown. */
    private String secondBackApplied = null;
    private final ShizukuExec.Listener shizukuListener = () -> main.post(() -> {
        ensureSecondBackSetting(true);
        AudioRoute.ensureBound();
    });

    /** Unified media volume / output routing / headphone-disconnect mute safeguard. */
    private AudioManager audioManager;
    private final AudioDeviceCallback audioDeviceCallback = new AudioDeviceCallback() {
        @Override public void onAudioDevicesAdded(AudioDeviceInfo[] addedDevices) {
            try { AudioControl.onDevicesAdded(GestureService.this, addedDevices); } catch (Throwable ignored) { }
        }

        @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] removedDevices) {
            try { AudioControl.onDevicesRemoved(GestureService.this, removedDevices); } catch (Throwable ignored) { }
        }
    };

    private WindowManager recentsWm;
    private RecentsPanel recentsPanel;

    private WindowManager shadeWm;
    private ShadePanel shadePanel;
    private WindowManager.LayoutParams shadeLp;
    /** Detached panel kept for instant re-attach so the follow-finger drag never waits for layout. */
    /**
     * Console theme changed in settings: the palette is resolved when the panel is built, so drop
     * the cached panel and let the next pull-down re-create it with the new colours.
     */
    public void resetConsoleTheme() {
        Bg.main(() -> {
            if (shadePanel != null) hideShade();
            cachedShade = null;
            cachedShadeKey = "";
        });
    }

    private ShadePanel cachedShade;
    private String cachedShadeKey = "";
    private boolean shadeDragActive;
    private boolean shadePrepared;
    private float shadeDragP;
    /** Floating EditText bar shown while typing into an HTML document input. */
    private HtmlInputBar htmlInputBar;
    private WindowManager htmlInputWm;


    // Active gesture state (bottom pad or an edge / corner strip): haptic feedback replaces the
    // old ring overlay, and the swipe / hold actions are kept here until the gesture resolves.
    private boolean gestureActive;
    private boolean gestureCrossed;
    private String gestureSwipeAction = Prefs.ACT_NONE;
    private String gestureHoldAction = Prefs.ACT_NONE;
    private Vibrator vibrator;

    private WindowManager focusWm;
    private FocusEffectView focusView;
    private final Runnable focusCleanupRunnable = () -> hideFocusEffect();

    private final List<Runnable> flashCleanups = new ArrayList<>();

    // Physical BACK key tracking.
    //  - Long press: fires as soon as the key has been held for backLongMs (no need to wait for release).
    //  - Short press: delivered as BACK after waiting backDoubleTapMs, so that a quick second tap can be
    //    recognised as a double tap (focus switch) instead of reaching the app.
    private long backDownTime = -1;
    private boolean backFired = false;
    private boolean singlePending = false;
    private boolean doubleCandidate = false;

    // Custom hotkeys that open / close the pull-down panel (short press, long press, double press).
    /** Set while the settings screen is capturing a new hotkey: do not eat the pressed key. */
    public static volatile boolean capturingConsoleKey;
    private final java.util.Map<Integer, ConsoleKeyState> consoleStates = new java.util.HashMap<>();
    private String consoleConfigKey = "init";
    /** Ignore our own replayed short press so a long-press binding still lets the key work natively. */
    private int replaySuppressCode = -1;
    private long replaySuppressUntil = 0;

    private static final class ConsoleKeyState {
        final int code;
        int mode;
        long downTime = -1;
        int downDisplay = -1;
        boolean longFired;
        boolean pendingSingle;
        Runnable longRunnable;
        Runnable singleRunnable;

        ConsoleKeyState(int code, int mode) {
            this.code = code;
            this.mode = mode;
        }
    }

    private final Runnable backHoldRunnable = new Runnable() {
        @Override public void run() {
            if (backDownTime < 0 || backFired) return;
            Prefs p = new Prefs(GestureService.this);
            if (!p.masterEnabled() || !p.backToggleEnabled()) return;
            backFired = true;
            Bg.post(GestureService.this::onBackLongPress);
        }
    };

    private final Runnable singleBackRunnable = new Runnable() {
        @Override public void run() {
            if (!singlePending) return;
            singlePending = false;
            Bg.post(() -> deliverSingleBack(-1));
        }
    };

    private final Runnable reloadRunnable = new Runnable() {
        @Override public void run() { attachLowerPad(); }
    };

    private final Runnable secondBackReapplyRunnable = () -> ensureSecondBackSetting(true);

    private final DisplayManager.DisplayListener displayListener = new DisplayManager.DisplayListener() {
        @Override public void onDisplayAdded(int displayId) { schedulePadReload(); }

        @Override public void onDisplayRemoved(int displayId) {
            schedulePadReload();
            if (displayId == Prefs.LOWER_DISPLAY) {
                Bg.main(() -> {
                    hideRecents();
                    hideShade();
                    cancelGesture();
                });
            }
            if (displayId == Prefs.UPPER_DISPLAY || displayId == Prefs.LOWER_DISPLAY) {
                Bg.main(GestureService.this::hideFocusEffect);
            }
        }

        @Override public void onDisplayChanged(int displayId) {
            if (displayId == Prefs.LOWER_DISPLAY) {
                schedulePadReload();
                scheduleSecondBackReapply();
            }
        }
    };

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        vibrator = (Vibrator) getSystemService(VIBRATOR_SERVICE);
        ShizukuExec.init();
        ShizukuExec.addListener(shizukuListener);
        AudioControl.init(this);
        audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (audioManager != null) {
            try { audioManager.registerAudioDeviceCallback(audioDeviceCallback, main); } catch (Throwable ignored) { }
        }
        Bg.post(() -> {
            try {
                if (ShizukuExec.hasPermission()) AudioRoute.probe();
            } catch (Throwable ignored) { }
        });
        displayManager = getSystemService(DisplayManager.class);
        if (displayManager != null) {
            try { displayManager.registerDisplayListener(displayListener, main); } catch (Throwable ignored) { }
        }
        attachLowerPad();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        scheduleSecondBackReapply();
    }

    @Override
    public void onDestroy() {
        cleanup();
        if (instance == this) instance = null;
        super.onDestroy();
    }

    private void cleanup() {
        if (displayManager != null) {
            try { displayManager.unregisterDisplayListener(displayListener); } catch (Throwable ignored) { }
        }
        ShizukuExec.removeListener(shizukuListener);
        if (audioManager != null) {
            try { audioManager.unregisterAudioDeviceCallback(audioDeviceCallback); } catch (Throwable ignored) { }
        }
        restoreSecondBackGesture();
        main.removeCallbacksAndMessages(null);
        backDownTime = -1;
        backFired = false;
        singlePending = false;
        doubleCandidate = false;
        removePad();
        hideRecents();
        hideShade();
        cancelGesture();
        for (ConsoleKeyState s : consoleStates.values()) clearConsoleState(s);
        consoleStates.clear();
        consoleConfigKey = "init";
        cachedShade = null;
        hideFocusEffect();
        for (Runnable r : new ArrayList<>(flashCleanups)) {
            try { r.run(); } catch (Throwable ignored) { }
        }
        flashCleanups.clear();
        appliedPadKey = "init";
    }

    /** Called by the main screen after settings changed. */
    public static void reloadConfig() {
        final GestureService s = instance;
        if (s != null) s.main.post(s::attachLowerPad);
    }

    private void schedulePadReload() {
        main.removeCallbacks(reloadRunnable);
        main.postDelayed(reloadRunnable, 300);
    }

    // ------------------------------------------------------------------ lower display gesture strip

    private Context overlayContext(Display d, boolean viaWindowContext) {
        if (viaWindowContext) {
            return createWindowContext(d, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, null);
        }
        return createDisplayContext(d);
    }

    private void attachLowerPad() {
        if (instance != this) return;
        Prefs p = new Prefs(this);
        syncConsoleKeys(p);
        boolean want = p.masterEnabled() && p.lowerEnabled();
        Display d = displayManager != null ? displayManager.getDisplay(Prefs.LOWER_DISPLAY) : null;
        String key = want + "|" + p.gestureHeightDp() + "|" + p.holdDelayMs() + "|" + p.showPill()
                + "|" + p.swipeAction() + "|" + p.holdAction()
                + "|" + p.shadeEnabled() + "|" + p.showTopPill()
                + "|" + p.edgeConfigKey()
                + "|" + (d != null ? d.getRotation() : -1) + "|" + overlayViaWindowContext;
        if (key.equals(appliedPadKey)) return;
        appliedPadKey = key;

        removePad();
        if (!want) {
            ensureSecondBackSetting(false);
            return;
        }
        if (d == null) return;

        try {
            attachPadOn(d, p, overlayViaWindowContext);
        } catch (Throwable t1) {
            if (overlayViaWindowContext) {
                try {
                    attachPadOn(d, p, false);
                    overlayViaWindowContext = false;
                } catch (Throwable t2) {
                    // keep the previous working mode; nothing else we can do here
                }
            }
        }
    }

    private void attachPadOn(Display d, Prefs p, boolean viaWindowContext) {
        Context wc = overlayContext(d, viaWindowContext);
        WindowManager wm = wc.getSystemService(WindowManager.class);
        if (wm == null) throw new IllegalStateException("WindowManager unavailable");

        DisplayMetrics dm = new DisplayMetrics();
        d.getRealMetrics(dm);
        int screenW = dm.widthPixels;
        int screenH = dm.heightPixels;
        int edgePx = Math.max(1, Util.dp(wc, p.edgeWidthDp()));
        // Upper / lower edge segments (the corner-adjacent parts along the left / right edge).
        int cornerLen = Math.max(1, Math.min(Util.dp(wc, p.cornerLengthDp()), screenH * 2 / 5));

        boolean onLower = d.getDisplayId() == Prefs.LOWER_DISPLAY;
        // The lower screen runs the secondary-display launcher (HomeLowerDesktopActivity) whose
        // app icons sit flush against the left / right edges and four corners. Every edge strip
        // we put there eats those icons. The user's gesture habit on the lower screen is
        // "swipe inward from the bottom edge" only — so on the lower display we skip ALL edge
        // hot zones (LEFT / RIGHT / TL / BL / TR / BR) and keep just the bottom strip.
        boolean zLeft = !onLower && zoneActive(p, Prefs.ZONE_LEFT);
        boolean zRight = !onLower && zoneActive(p, Prefs.ZONE_RIGHT);
        boolean zTl = !onLower && zoneActive(p, Prefs.ZONE_TL);
        boolean zBl = !onLower && zoneActive(p, Prefs.ZONE_BL);
        boolean zTr = !onLower && zoneActive(p, Prefs.ZONE_TR);
        boolean zBr = !onLower && zoneActive(p, Prefs.ZONE_BR);

        // Bottom gesture strip: keep clear of the lower edge hot zones.
        GesturePadView pad = new GesturePadView(wc, p.showPill(), p.holdDelayMs(), new GesturePadView.Callback() {
            @Override public void onDragStart() {
                Prefs cur = new Prefs(GestureService.this);
                beginGesture(false, cur.swipeAction(), cur.holdAction());
            }

            @Override public void onDragMove(float progress, float x, float y, boolean crossed) {
                updateGesture(crossed);
            }

            @Override public void onHoldProgress(float holdProgress) {
            }

            @Override public void onHoldFire() {
                onGestureHoldFire();
            }

            @Override public void onDragEnd(boolean crossed, boolean holdFired) {
                endGesture(crossed, holdFired);
            }

            @Override public void onDragCancel() {
                cancelGesture();
            }

            @Override public void onTap(float x, float y) {
                forwardPadTap(x, y);
            }
        });

        int padLeft = zBl ? edgePx : 0;
        int padRight = zBr ? edgePx : 0;
        int padWFull = Math.max(1, screenW - padLeft - padRight);
        // The lower screen hosts apps with buttons/icons near the very bottom edge (game controls,
        // bottom nav bars, floating action buttons). A 20dp-high gesture strip eats those.
        // User's habit is "swipe inward from the bottom edge" — so the trigger zone only needs to
        // be a thin band along the very bottom edge. On the lower display we:
        //   - shrink height from 20dp down to 12dp (only the very edge, no UI overlap)
        //   - keep only the middle 50% of the width, so the left / right 25% strips stay clear
        //     for app buttons that live along the bottom edge
        // The upper display keeps its normal full-width strip.
        int padHdp = onLower ? 12 : p.gestureHeightDp();
        int padW = onLower ? Math.round(padWFull * 0.5f) : padWFull;
        int padXMargin = (padWFull - padW) / 2;
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                padW,
                Util.dp(wc, padHdp),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.BOTTOM | Gravity.START;
        lp.x = padLeft + padXMargin;
        lp.setTitle("DuoGesturePad");
        wm.addView(pad, lp);

        padWm = wm;
        padView = pad;
        padLp = lp;
        padScreenH = screenH;
        padTouchEnabled = true;

        // Top pull-down strip for the lower pull-down panel (same overlay window manager).
        if (p.shadeEnabled()) {
            try {
                TopPullView pull = new TopPullView(wc, p.showTopPill(), new TopPullView.Callback() {
                    @Override public void onPullStart(float x) {
                        // ACTION_DOWN is consumed inside the 24dp strip — Android then routes all
                        // subsequent MOVE/UP events to this window automatically, even if the
                        // finger drags far below the strip. No dynamic resize needed.
                        prepareShade(x);
                    }

                    @Override public void onPullMove(float dy, float x) {
                        onTopPullMove(dy, x);
                    }

                    @Override public void onPullRelease(float dy, float x, boolean cancelled) {
                        onTopPullRelease(dy, x, cancelled);
                    }

                    @Override public void onPullCancel() {
                        cancelPreparedShade();
                    }
                });
                int topLeft = zTl ? edgePx : 0;
                int topRight = zTr ? edgePx : 0;
                int topWFull = Math.max(1, screenW - topLeft - topRight);
                // Window is only 12dp tall at the very top of the lower display, full width.
                // Android routes all subsequent MOVE/UP events to this window once ACTION_DOWN
                // is consumed, so fast drags never lose events. Touches outside the 12dp band
                // never reach this window — they go straight to the app below.
                int topW = topWFull;
                int topXMargin = 0;
                WindowManager.LayoutParams tlp = new WindowManager.LayoutParams(
                        topW,
                        Util.dp(wc, 12),
                        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                        PixelFormat.TRANSLUCENT);
                tlp.gravity = Gravity.TOP | Gravity.START;
                tlp.x = topLeft + topXMargin;
                tlp.setTitle("DuoTopPull");
                wm.addView(pull, tlp);
                topWm = wm;
                topPullView = pull;
                topPullLp = tlp;
                topPullRestoredH = Util.dp(wc, 12);
            } catch (Throwable ignored) {
            }
        }

        // Edge hot zones: thin strips hugging the left / right edge. The upper and lower parts near
        // the right-angle corners (TL / BL / TR / BR) are strips along the edge, and the middle
        // segment (LEFT / RIGHT) fills the space between whichever corner segments are active.
        int edgeTop = zTl ? cornerLen : 0;
        int edgeBottom = zBl ? cornerLen : 0;
        int edgeH = Math.max(1, screenH - edgeTop - edgeBottom);
        if (zLeft) {
            addEdgeSegment(wc, wm, p, Prefs.ZONE_LEFT,
                    0, edgeTop, edgePx, edgeH);
        }
        if (zRight) {
            addEdgeSegment(wc, wm, p, Prefs.ZONE_RIGHT,
                    screenW - edgePx, edgeTop, edgePx, edgeH);
        }
        if (zTl) addEdgeSegment(wc, wm, p, Prefs.ZONE_TL, 0, 0, edgePx, cornerLen);
        if (zBl) addEdgeSegment(wc, wm, p, Prefs.ZONE_BL, 0, screenH - cornerLen, edgePx, cornerLen);
        if (zTr) addEdgeSegment(wc, wm, p, Prefs.ZONE_TR, screenW - edgePx, 0, edgePx, cornerLen);
        if (zBr) addEdgeSegment(wc, wm, p, Prefs.ZONE_BR, screenW - edgePx, screenH - cornerLen, edgePx, cornerLen);

        // Edge / corner zones overlap the system edge-back gesture area on the lower display:
        // turn that system gesture off for the secondary display only (upper stays native).
        ensureSecondBackSetting(true);

        // Warm up the cached panel off the gesture path so the very first pull-down already follows the finger.
        Bg.post(this::prebuildShade);
    }

    /**
     * SystemUI reads Settings.Global "second_disable_back_gesture" to decide whether the secondary
     * display should intercept left/right edge swipes as the system back gesture. Disabling it only
     * while at least one edge / corner zone is active lets our overlay receive those touches
     * without affecting the upper display.
     */
    /**
     * Re-applies the flag shortly after a configuration change (dark mode, rotation, display
     * change, ...) because SystemUI may rebuild its navigation bar / edge-back handler and only
     * picks the flag up again when the setting value changes.
     */
    public static void scheduleSecondBackReapply() {
        final GestureService s = instance;
        if (s == null) return;
        s.main.removeCallbacks(s.secondBackReapplyRunnable);
        s.main.postDelayed(s.secondBackReapplyRunnable, 700);
        s.main.postDelayed(s.secondBackReapplyRunnable, 1800);
    }

    private void ensureSecondBackSetting(boolean force) {
        final Prefs p = new Prefs(this);
        final boolean want = p.masterEnabled() && p.lowerEnabled() && p.edgeEnabledCount() > 0;
        final String wantStr = want ? "1" : "0";
        if (!force && wantStr.equals(secondBackApplied)) return;
        if (!want && "0".equals(secondBackApplied)) return;
        secondBackApplied = wantStr;
        Bg.post(() -> {
            if (!ShizukuExec.hasPermission()) {
                main.post(() -> secondBackApplied = null);
                return;
            }
            final String cmd;
            if (want) {
                // SystemUI reacts to value changes; bouncing 0 -> 1 makes sure its edge-back
                // handler picks the flag up again after SystemUI / navigation bar re-creation.
                cmd = "settings put global second_disable_back_gesture 0; sleep 0.1; "
                        + "settings put global second_disable_back_gesture 1";
            } else {
                cmd = "settings put global second_disable_back_gesture 0";
            }
            ShizukuExec.Result r = ShizukuExec.exec(cmd, 6000);
            if (r.code != 0) main.post(() -> secondBackApplied = null);
        });
    }

    private void restoreSecondBackGesture() {
        if (!"1".equals(secondBackApplied)) return;
        secondBackApplied = "0";
        Bg.post(() -> {
            if (ShizukuExec.hasPermission()) {
                ShizukuExec.exec("settings put global second_disable_back_gesture 0", 5000);
            }
        });
    }

    /** Every enabled zone gets a window: unconfigured slots fall back to the native Back action. */
    private static boolean zoneActive(Prefs p, int zone) {
        return p.edgeEnabled(zone);
    }

    private void addEdgeSegment(Context wc, WindowManager wm, Prefs p, final int zone,
                                final int x, final int y, int width, int height) {
        try {
            EdgeGestureView v = new EdgeGestureView(wc, zone, p.showEdgePill(), p.holdDelayMs(),
                    new GesturePadView.Callback() {
                        @Override public void onDragStart() {
                            Prefs cur = new Prefs(GestureService.this);
                            beginGesture(true, cur.edgeSwipeAction(zone), cur.edgeHoldAction(zone));
                        }

                        @Override public void onDragMove(float progress, float fx, float fy, boolean crossed) {
                            updateGesture(crossed);
                        }

                        @Override public void onHoldProgress(float holdProgress) {
                        }

                        @Override public void onHoldFire() {
                            onGestureHoldFire();
                        }

                        @Override public void onDragEnd(boolean crossed, boolean holdFired) {
                            endGesture(crossed, holdFired);
                        }

                        @Override public void onDragCancel() {
                            cancelGesture();
                        }

                        @Override public void onTap(float fx, float fy) {
                            // Edge strips keep their old behaviour: a tap there is simply ignored.
                        }
                    });
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    width,
                    height,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.x = x;
            lp.y = y;
            lp.setTitle("DuoEdgeZone" + zone);
            wm.addView(v, lp);
            edgeWms.add(wm);
            edgeViews.add(v);
        } catch (Throwable ignored) {
        }
    }

    /** Builds and keeps a detached panel ready so attaching it during a drag costs almost nothing. */
    private void prebuildShade() {
        if (shadePanel != null || cachedShade != null) return;
        Prefs p = new Prefs(this);
        if (!p.masterEnabled() || !p.shadeEnabled()) return;
        Display d = displayManager != null ? displayManager.getDisplay(Prefs.LOWER_DISPLAY) : null;
        if (d == null) return;
        try {
            Context wc = overlayContext(d, overlayViaWindowContext);
            cachedShade = buildShadePanel(wc);
            cachedShadeKey = shadeConfigKey();
        } catch (Throwable ignored) { }
    }

    private void removePad() {
        if (padView != null && padWm != null) {
            try { padWm.removeViewImmediate(padView); } catch (Throwable ignored) { }
        }
        padView = null;
        padWm = null;
        padLp = null;
        padTouchEnabled = true;
        padScreenH = 0;
        if (topPullView != null && topWm != null) {
            try { topWm.removeViewImmediate(topPullView); } catch (Throwable ignored) { }
        }
        topPullView = null;
        topWm = null;
        for (int i = 0; i < edgeViews.size(); i++) {
            View v = edgeViews.get(i);
            WindowManager w = i < edgeWms.size() ? edgeWms.get(i) : null;
            if (v != null && w != null) {
                try { w.removeViewImmediate(v); } catch (Throwable ignored) { }
            }
        }
        edgeViews.clear();
        edgeWms.clear();
    }

    // ------------------------------------------------------------------ gestures -> actions

    /**
     * Starts tracking one gesture (bottom strip or an edge / corner strip).
     * Slots that are not configured (ACT_NONE) resolve to the native action of that gesture.
     */
    private void beginGesture(boolean edge, String swipeAction, String holdAction) {
        gestureActive = true;
        gestureCrossed = false;
        gestureSwipeAction = Prefs.resolveAction(edge, false, swipeAction);
        gestureHoldAction = Prefs.resolveAction(edge, true, holdAction);
    }

    /** Called on every drag update; gives a short tick when the finger first crosses the threshold. */
    private void updateGesture(boolean crossed) {
        if (!gestureActive) return;
        if (crossed && !gestureCrossed) hapticTick();
        gestureCrossed = crossed;
    }

    private void onGestureHoldFire() {
        if (!gestureActive) return;
        gestureActive = false;
        final String action = gestureHoldAction;
        if (action != null && !Prefs.ACT_NONE.equals(action)) {
            hapticHold();
            Bg.post(() -> performAction(action, Prefs.LOWER_DISPLAY));
        }
    }

    private void endGesture(boolean crossed, boolean holdFired) {
        if (!gestureActive) return;
        gestureActive = false;
        final String action = gestureSwipeAction;
        if (crossed && !holdFired && action != null && !Prefs.ACT_NONE.equals(action)) {
            hapticRelease();
            Bg.post(() -> performAction(action, Prefs.LOWER_DISPLAY));
        }
    }

    private void cancelGesture() {
        gestureActive = false;
        gestureCrossed = false;
    }

    // ------------------------------------------------------------------ haptic feedback

    private void hapticTick() {
        vibrateOneShot(22, 180);
    }

    private void hapticRelease() {
        vibrateOneShot(38, 255);
    }

    private void hapticHold() {
        if (vibrator == null || !vibrator.hasVibrator()) return;
        Prefs p = new Prefs(this);
        if (!p.vibrateEnabled()) return;
        int strength = p.vibrateStrength();
        int amp = Math.max(1, Math.min(255, 255 * strength / 100));
        long on = Math.max(10, 45 * (60 + strength * 40 / 100) / 100);
        long gap = Math.max(20, 55 * (60 + strength * 40 / 100) / 100);
        try {
            vibrator.vibrate(VibrationEffect.createWaveform(
                    new long[]{0, on, gap, on}, new int[]{0, amp, 0, amp}, -1));
        } catch (Throwable ignored) { }
    }

    private void vibrateOneShot(int ms, int baseAmplitude) {
        if (vibrator == null || !vibrator.hasVibrator()) return;
        Prefs p = new Prefs(this);
        if (!p.vibrateEnabled()) return;
        int strength = p.vibrateStrength();
        int dur = Math.max(8, ms * (60 + strength * 40 / 100) / 100);
        int amp = Math.max(1, Math.min(255, baseAmplitude * strength / 100));
        try {
            // Pass the explicit amplitude even when hasAmplitudeControl() reports false:
            // some vibrators (including this handheld) still honour effect amplitudes.
            vibrator.vibrate(VibrationEffect.createOneShot(dur, amp));
        } catch (Throwable ignored) { }
    }

    // ------------------------------------------------------------------ lower pull-down panel (app shortcuts)

    /** Finger touched the top strip: attach the cached panel at reveal 0 off the drag path. */
    private void prepareShade(float x) {
        if (shadePanel != null || shadeDragActive || !shadeEnabledNow()) return;
        shadeDragP = 0f;
        if (attachShade(0f, x)) shadePrepared = true;
    }

    private boolean shadeEnabledNow() {
        Prefs p = new Prefs(this);
        return p.masterEnabled() && p.shadeEnabled();
    }

    /** A plain tap on the top strip without dragging: drop the warmed-up panel immediately. */
    private void cancelPreparedShade() {
        if (!shadePrepared) return;
        shadePrepared = false;
        shadeDragActive = false;
        shadeDragP = 0f;
        if (shadePanel != null) hideShade();
    }

    /** Follow-finger drag: the panel is already attached from onPullStart, so MOVE only reveals it. */
    private void onTopPullMove(float dy, float x) {
        if (!shadeDragActive) {
            if (shadePanel != null && !shadePrepared) return;
            shadeDragActive = true;
            shadePrepared = false;
        }
        // Bottom edge of the whole sheet follows the finger (slightly accelerated so a 3/4
        // screen drag fully opens it), instead of a short flick revealing a rounded bubble.
        float openDist = Math.max(1f, shadeHeight() * 0.75f);
        float p = Math.max(0f, Math.min(1f, dy / openDist));
        shadeDragP = p;
        if (shadePanel == null) {
            if (p <= 0.005f) return;
            attachShade(p, x);
        } else {
            shadePanel.applyReveal(p, x);
        }
    }

    private void onTopPullRelease(float dy, float x, boolean cancelled) {
        if (!shadeDragActive) return;
        shadeDragActive = false;
        shadePrepared = false;
        if (shadePanel == null) return;
        boolean open = !cancelled && shadeDragP >= 0.25f;
        animateShade(open ? 1f : 0f, x, open);
    }

    private void animateShade(float target, final float anchorX, final boolean open) {
        final ShadePanel panel = shadePanel;
        if (panel == null) return;
        final float from = shadeDragP;
        if (open && from >= 0.999f) {
            panel.applyReveal(1f, anchorX);
            enableShadeTouch();
            return;
        }
        ValueAnimator va = ValueAnimator.ofFloat(from, target);
        va.setDuration(open ? 155 : 120);
        va.setInterpolator(new DecelerateInterpolator());
        va.addUpdateListener(a -> {
            if (shadePanel == panel) panel.applyReveal((Float) a.getAnimatedValue(), anchorX);
        });
        va.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (shadePanel != panel) return;
                if (open) {
                    panel.applyReveal(1f, anchorX);
                    enableShadeTouch();
                } else {
                    hideShade();
                }
            }
        });
        va.start();
    }

    /** Makes the fully-open panel touchable; while dragging it stays pass-through so the drag stream is not cancelled. */
    private void enableShadeTouch() {
        if (shadePanel == null || shadeWm == null || shadeLp == null) return;
        if ((shadeLp.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0) return;
        shadeLp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        try { shadeWm.updateViewLayout(shadePanel, shadeLp); } catch (Throwable ignored) { }
    }

    void showShade() {
        if (shadePanel != null) {
            hideShade();
            return;
        }
        if (recentsPanel != null) hideRecents();
        attachShade(1f, shadeWidth() / 2f);
    }

    private int shadeWidth() {
        Display d = displayManager != null ? displayManager.getDisplay(Prefs.LOWER_DISPLAY) : null;
        if (d != null) {
            DisplayMetrics dm = new DisplayMetrics();
            d.getRealMetrics(dm);
            return dm.widthPixels;
        }
        return getResources().getDisplayMetrics().widthPixels;
    }

    private int shadeHeight() {
        Display d = displayManager != null ? displayManager.getDisplay(Prefs.LOWER_DISPLAY) : null;
        if (d != null) {
            DisplayMetrics dm = new DisplayMetrics();
            d.getRealMetrics(dm);
            return dm.heightPixels;
        }
        return getResources().getDisplayMetrics().heightPixels;
    }

    /** Signature of the user-configurable panel content; a mismatch rebuilds the cached panel. */
    private String shadeConfigKey() {
        Prefs p = new Prefs(this);
        return p.shortcuts() + "|" + p.panelStatusEnabled()
                + "|" + p.sortMode() + "|" + p.customOrder() + "|" + p.appStatsKey()
                + "|" + p.dualScreenKey();
    }

    /** Called by the notification listener when the active notification set changes. */
    static void onNotificationIconsChanged() {
        final GestureService s = instance;
        if (s == null) return;
        s.main.post(() -> {
            if (s.shadePanel != null) s.shadePanel.refreshNotifications();
        });
    }

    /**
     * A tap that lands on the always-on bottom strip belongs to the app underneath: the strip only
     * exists to recognise upward swipes, so replay the tap through the shell on the same display.
     */
    private void forwardPadTap(float vx, float vy) {
        if (padView == null || padLp == null || padScreenH <= 0) return;
        if (shadePanel != null) return;
        long now = android.os.SystemClock.uptimeMillis();
        if (now - lastPadTapForwardAt < 700) return;   // guard against replaying our own injection
        Prefs p = new Prefs(this);
        if (!p.masterEnabled() || !p.lowerEnabled()) return;
        if (!ShizukuExec.hasPermission()) return;
        if (padView.getHeight() <= 0) return;
        final int sx = Math.round(padLp.x + vx);
        final int sy = Math.round(padScreenH - padView.getHeight() + vy);
        if (sx < 0 || sy < 0) return;
        lastPadTapForwardAt = now;
        // The injected tap must not land on this very window: drop touchability until it has been
        // delivered to the app below, then restore it.
        setPadTouchEnabled(false);
        Bg.post(() -> ShizukuExec.exec("input -d " + Prefs.LOWER_DISPLAY + " tap " + sx + " " + sy, 4000));
        main.postDelayed(() -> {
            if (shadePanel == null) setPadTouchEnabled(true);
        }, 420);
    }

    /**
     * While the pull-down panel is on screen its own bottom-swipe handling retracts the panel,
     * so the always-on gesture strip must stop eating touches there (it would steal taps on the
     * "上屏启动 / 下屏启动" bar and on the bottom rows of the app grid).
     */
    private void setPadTouchEnabled(boolean enabled) {
        if (padTouchEnabled == enabled) return;
        padTouchEnabled = enabled;
        if (padView == null || padWm == null || padLp == null) return;
        int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
        if (!enabled) flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        padLp.flags = flags;
        try { padWm.updateViewLayout(padView, padLp); } catch (Throwable ignored) { }
    }

    /** Attaches the cached panel (or builds one) and positions it at reveal progress p around x. */
    private boolean attachShade(float p, float x) {
        setPadTouchEnabled(false);
        if (shadePanel != null) {
            shadePanel.applyReveal(p, x);
            return true;
        }
        Display d = displayManager != null ? displayManager.getDisplay(Prefs.LOWER_DISPLAY) : null;
        if (d == null) return false;
        try {
            Context wc = overlayContext(d, overlayViaWindowContext);
            WindowManager wm = wc.getSystemService(WindowManager.class);
            if (wm == null) throw new IllegalStateException("WindowManager unavailable");

            String key = shadeConfigKey();
            ShadePanel panel = cachedShade;
            // A cached panel with an open companion document is reused even if the grid config
            // changed (onAttachedToWindow rebuilds the grid from the current prefs), so the
            // document the user was reading is never thrown away by an unrelated prefs change.
            if (panel == null || (!key.equals(cachedShadeKey) && !panel.hasCompanionSession())) {
                panel = buildShadePanel(wc);
            }

            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    // NOT_FOCUSABLE is essential: a focusable overlay on the lower display flips the
                    // system's single FocusedDisplayId from 0 to 2, and it never flips back after the
                    // console closes, so the upper screen stops receiving gamepad input entirely.
                    // The console is touch-only, so keys are simply released to the focus display,
                    // and BACK is forwarded to the panel to close it.
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            // The companion reader hosts a WebView (HTML documents); overlay windows
                            // added through WindowManager are software-drawn unless this flag is set.
                            | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
                            | (p < 0.999f ? WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE : 0),
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.setTitle("DuoShadePanel");
            wm.addView(panel, lp);
            cachedShade = null;
            shadeWm = wm;
            shadePanel = panel;
            shadeLp = lp;
            panel.applyReveal(p, x);
            // Touch-only console: the stick reader is intentionally not started here.
            rememberFocusDisplay();
            return true;
        } catch (Throwable t) {
            android.util.Log.e("DuoGestures", "attachShade failed", t);
            shadePanel = null;
            shadeWm = null;
            return false;
        }
    }

    private ShadePanel buildShadePanel(Context wc) {
        return new ShadePanel(wc, this, new ShadePanel.Listener() {
                @Override public void onDismiss() {
                    hideShade();
                }

                @Override public void onLaunchShortcut(final String component,
                                                       final int target) {
                    new Prefs(GestureService.this).recordAppUse(component);
                    hideShade();
                    Bg.post(() -> launchShortcut(component, target));
                }

                @Override public void onOpenSettings() {
                    hideShade();
                    Bg.post(() -> {
                        clearLowerPresentationBlocker(getPackageName());
                        ShizukuExec.exec(
                                "am start --display " + Prefs.LOWER_DISPLAY
                                        + " -n com.duo.gestures/.MainActivity", 8000);
                    });
                }

                @Override public void onEnableNotificationAccess() {
                    hideShade();
                    Bg.post(() -> {
                        if (ShizukuExec.hasPermission()) {
                            clearLowerPresentationBlocker(getPackageName());
                            ShizukuExec.exec(
                                    "am start --display " + Prefs.LOWER_DISPLAY
                                            + " -a android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS", 8000);
                        } else {
                            try {
                                Intent i = new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS");
                                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                                startActivity(i);
                            } catch (Throwable ignored) { }
                        }
                    });
                }

                @Override public void onOpenStorageSettings() {
                    hideShade();
                    Bg.post(() -> {
                        if (ShizukuExec.hasPermission()) {
                            clearLowerPresentationBlocker(getPackageName());
                            ShizukuExec.exec(
                                    "am start --display " + Prefs.LOWER_DISPLAY
                                            + " -a android.settings.MANAGE_APP_ALL_FILES_ACCESS_PERMISSION"
                                            + " -d package:" + getPackageName(), 8000);
                        } else {
                            try {
                                Intent i = new Intent("android.settings.MANAGE_APP_ALL_FILES_ACCESS_PERMISSION");
                                i.setData(android.net.Uri.parse("package:" + getPackageName()));
                                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                                startActivity(i);
                            } catch (Throwable ignored) { }
                        }
                    });
                }

                @Override public void onCollapseMove(float p, float x) {
                    if (shadePanel != null) shadePanel.applyReveal(p, x);
                }

                @Override public void onCollapseRelease(float p, float x, boolean dismiss) {
                    if (shadePanel == null) return;
                    if (!dismiss) {
                        // release without enough distance: spring back to fully open
                        shadeDragP = p;
                        animateShade(1f, x, true);
                        return;
                    }
                    shadeDragP = p;
                    animateShade(0f, x, false);
                }

                @Override public void onConsoleImeFocus(boolean focused, String value, String hint, int topPx) {
                    if (focused) showHtmlInputBar(value, hint, topPx);
                    else closeHtmlInputBar(true);
                }

                @Override public void onHideConsoleRequested(int focusDisplay) {
                    // hideShade() restores the remembered focus; point it at the screen that now
                    // owns the moved app so controller input follows the app.
                    shadeFocusDisplay = focusDisplay;
                    hideShade();
                }
            });
    }

    /**
     * The console overlay must stay FLAG_NOT_FOCUSABLE so it never steals gamepad input from the
     * upper screen, but then a WebView inside it cannot open the IME. For an HTML document field
     * we therefore put a small focusable overlay bar (a real EditText) on top of the console;
     * typed text is mirrored into the document's focused field by JavaScript. When editing ends
     * the bar is removed and gamepad focus is sent back to the display that owned it.
     */
    private void showHtmlInputBar(String value, String hint, int topPx) {
        closeHtmlInputBar(false);
        Display d = displayManager != null ? displayManager.getDisplay(Prefs.LOWER_DISPLAY) : null;
        if (d == null) return;
        try {
            Context wc = overlayContext(d, overlayViaWindowContext);
            WindowManager wm = wc.getSystemService(WindowManager.class);
            if (wm == null) return;
            HtmlInputBar bar = new HtmlInputBar(wc, new HtmlInputBar.Callback() {
                @Override public void onText(String text) {
                    if (shadePanel != null) shadePanel.syncHtmlInput(text);
                }

                @Override public void onDone() {
                    if (shadePanel != null) shadePanel.dismissHtmlInput();
                    // Safety net: if the JS blur callback never arrives, still drop the bar.
                    main.postDelayed(() -> {
                        if (htmlInputBar != null) closeHtmlInputBar(true);
                    }, 260);
                }
            });
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                    | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING;
            lp.setTitle("DuoHtmlInput");
            bar.setInitial(value, hint);
            if (topPx >= 0) bar.setBarTopPx(topPx);
            wm.addView(bar, lp);
            htmlInputBar = bar;
            htmlInputWm = wm;
            // The IME only starts on the input-focused display: move focus to the lower screen
            // first (inert KEYCODE_UNKNOWN addressed at display 2), then request the keyboard.
            Bg.post(() -> {
                ShizukuExec.exec("input -d " + Prefs.LOWER_DISPLAY + " keyevent 0", 4000);
                main.post(() -> {
                    if (htmlInputBar == bar) bar.showIme();
                });
            });
        } catch (Throwable t) {
            android.util.Log.w("DuoGestures", "showHtmlInputBar failed", t);
            htmlInputBar = null;
            htmlInputWm = null;
        }
    }

    private void closeHtmlInputBar(boolean restoreFocus) {
        HtmlInputBar bar = htmlInputBar;
        WindowManager wm = htmlInputWm;
        htmlInputBar = null;
        htmlInputWm = null;
        if (bar != null) {
            try { bar.hideIme(); } catch (Throwable ignored) { }
            if (wm != null) {
                try { wm.removeViewImmediate(bar); } catch (Throwable ignored) { }
            }
        }
        if (restoreFocus) {
            final int want = shadeFocusDisplay >= 0 ? shadeFocusDisplay : Prefs.UPPER_DISPLAY;
            main.postDelayed(() -> Bg.post(() -> {
                if (readFocusedDisplay() == want) return;
                ShizukuExec.exec("input -d " + want + " keyevent 0", 4000);
            }), 80);
        }
    }

    /** No gamepad navigation exists any more; this only lets the panel drop its own overlays. */
    private void stopStickReader() {
        ShadePanel p = shadePanel;
        if (p != null) {
            try { p.stopStick(); } catch (Throwable ignored) { }
        }
    }

    private void hideShade() {
        stopStickReader();
        closeHtmlInputBar(false);
        if (shadePanel != null) {
            if (shadeWm != null) {
                try { shadeWm.removeViewImmediate(shadePanel); } catch (Throwable ignored) { }
            }
            cachedShade = shadePanel;
            cachedShadeKey = shadeConfigKey();
        }
        shadePanel = null;
        shadeWm = null;
        shadeLp = null;
        shadeDragActive = false;
        shadePrepared = false;
        shadeDragP = 0f;
        setPadTouchEnabled(true);
        restoreFocusDisplay();
    }

    /** Display that owned the system keyboard focus when the console was opened; -1 = unknown. */
    private int shadeFocusDisplay = -1;

    private static int parseFocusedDisplay(String out) {
        if (out == null) return -1;
        int i = out.indexOf("FocusedDisplayId");
        if (i < 0) return -1;
        int j = i + "FocusedDisplayId".length();
        while (j < out.length() && (out.charAt(j) == ':' || out.charAt(j) == ' ' || out.charAt(j) == '=')) j++;
        int start = j;
        while (j < out.length() && Character.isDigit(out.charAt(j)) && j - start < 3) j++;
        if (j == start) return -1;
        try { return Integer.parseInt(out.substring(start, j)); } catch (Throwable t) { return -1; }
    }

    private static int readFocusedDisplay() {
        try {
            ShizukuExec.Result r = ShizukuExec.exec(
                    "dumpsys input 2>/dev/null | grep -m1 FocusedDisplayId", 5000);
            return r == null ? -1 : parseFocusedDisplay(r.out);
        } catch (Throwable t) {
            return -1;
        }
    }

    /** Snapshot the focused display before the console takes over, so closing can put it back. */
    private void rememberFocusDisplay() {
        shadeFocusDisplay = -1;
        Bg.post(() -> shadeFocusDisplay = readFocusedDisplay());
    }

    /**
     * Puts the system keyboard focus back on the display it was on before the console opened.
     * The framework has a single FocusedDisplayId; the window manager re-evaluates it whenever the
     * overlay's key stream is handled and ends up pinned to the lower display, which silently
     * kills every gamepad key on the upper screen. A key event addressed at a display makes the
     * dispatcher adopt that display, and KEYCODE_UNKNOWN is inert for apps, so it only moves focus.
     */
    private void restoreFocusDisplay() {
        final int want = shadeFocusDisplay;
        shadeFocusDisplay = -1;
        if (want < 0) return;
        Bg.post(() -> {
            if (readFocusedDisplay() == want) return;
            ShizukuExec.exec("input -d " + want + " keyevent 0", 4000);
        });
    }

    /** Tapped an app shortcut: bring its app to the foreground on the lower display. */
    /**
     * Dual-screen games such as Peanuts Native add a TYPE_PRESENTATION window on the lower
     * display; its layer is above all normal app windows, so any app opened underneath is hidden.
     * The presentation is tied to its host activity's visibility: once the host is no longer
     * visible the window is hidden automatically, while the game process and its task stay alive
     * in the background (recents). So send the host's display home instead of killing the game.
     */
    private void clearLowerPresentationBlocker(String targetPkg) {
        List<String> blockers = Shell.presentationPackagesOnDisplay(Prefs.LOWER_DISPLAY);
        boolean sentHome = false;
        for (String pkg : blockers) {
            if (pkg == null || pkg.equals(getPackageName()) || pkg.equals(targetPkg)) continue;
            // Remember any app that owns a presentation window: its next launch from the panel
            // will use the dual-screen path even when its name does not match the heuristics.
            new Prefs(GestureService.this).addDualScreenApp(pkg);
            List<Integer> displays = new ArrayList<>();
            for (Shell.RootTask t : Shell.getRootTasks()) {
                if (pkg.equals(t.pkg) && t.displayId >= 0 && !displays.contains(t.displayId)) {
                    displays.add(t.displayId);
                }
            }
            if (displays.isEmpty()) {
                // Host display could not be resolved: background both screens as a fallback.
                displays.add(Prefs.UPPER_DISPLAY);
                displays.add(Prefs.LOWER_DISPLAY);
            }
            boolean ok = false;
            for (int d : displays) {
                if (Shell.home(d)) ok = true;
            }
            if (ok) sentHome = true;
        }
        if (sentHome) {
            // Wait for the presentation window to actually leave the screen (usually < 500ms).
            for (int i = 0; i < 10; i++) {
                try { Thread.sleep(150); } catch (InterruptedException ignored) { }
                if (!hasForeignPresentation(targetPkg)) break;
            }
        }
    }

    /** True when some other package still has a visible presentation window on the lower display. */
    private boolean hasForeignPresentation(String targetPkg) {
        for (String p : Shell.presentationPackagesOnDisplay(Prefs.LOWER_DISPLAY)) {
            if (p != null && !p.equals(getPackageName()) && !p.equals(targetPkg)) return true;
        }
        return false;
    }

    /**
     * Displays hosting a visible companion (TYPE_PRESENTATION) window on the lower display.
     *
     * Such a window is NOT_FOCUSABLE and sits on top of the secondary launcher, so key events
     * injected with `input -d 2 keyevent ...` are delivered to the launcher and swallowed:
     * swiping up on the lower screen cannot go home and edge Back cannot reach the game, while
     * the upper screen (where the game activity actually lives) works normally. Sending the key
     * to the host display backgrounds the whole task and its companion window disappears.
     */
    private List<Integer> companionHostDisplays() {
        List<Integer> out = new ArrayList<>();
        List<String> pkgs = Shell.presentationPackagesOnDisplay(Prefs.LOWER_DISPLAY);
        boolean found = false;
        if (!pkgs.isEmpty()) {
            List<Shell.RootTask> tasks = Shell.getRootTasks();
            for (String pkg : pkgs) {
                if (pkg == null || pkg.equals(getPackageName())) continue;
                found = true;
                // Learning: the next launch from the panel will use the dual-screen path even
                // when the app name does not match the heuristics.
                new Prefs(this).addDualScreenApp(pkg);
                for (Shell.RootTask t : tasks) {
                    if (pkg.equals(t.pkg) && t.displayId >= 0 && !out.contains(t.displayId)) {
                        out.add(t.displayId);
                    }
                }
            }
        }
        if (found && out.isEmpty()) {
            // Host display could not be resolved: background both screens as a fallback.
            out.add(Prefs.UPPER_DISPLAY);
            out.add(Prefs.LOWER_DISPLAY);
        }
        return out;
    }

    /** Home on the gesture display, plus the host display of any visible companion window. */
    private boolean homeWithCompanion(int displayId) {
        boolean ok = Shell.home(displayId);
        if (displayId != Prefs.LOWER_DISPLAY) return ok;
        for (int d : companionHostDisplays()) {
            if (d != displayId && Shell.home(d)) ok = true;
        }
        scheduleStraySearchDismiss();
        return ok;
    }

    /**
     * A swipe-up can leave a stray tap on the launcher's search box, and its IME often appears
     * only after Home has been injected. Recheck twice and dismiss it with BACK, which the IME
     * consumes itself so the app underneath never navigates back.
     */
    private void scheduleStraySearchDismiss() {
        main.postDelayed(() -> Bg.post(this::dismissStraySearchInput), 300);
        main.postDelayed(() -> Bg.post(this::dismissStraySearchInput), 850);
    }

    private void dismissStraySearchInput() {
        ShizukuExec.Result ime = ShizukuExec.exec(
                "dumpsys input_method | grep -m1 'mInputShown=true'", 5000);
        if (ime.code == 0 && ime.out.contains("mInputShown=true")) {
            ShizukuExec.exec("input -d " + Prefs.LOWER_DISPLAY + " keyevent 4", 5000);
        }
    }

    /**
     * Opens an app on exactly the display the user picked in the panel's "打开到" menu.
     *
     * The other display is never touched: no HOME to a companion-window host, no cross-display
     * task move. If this app already owns a task on the target display it is simply brought
     * forward; otherwise a new task is started there while the task on the other display keeps
     * running untouched (both screens can show different apps at the same time).
     */
    private void openOnDisplay(String pkg, String component, int displayId) {
        // A running dual-screen game keeps a TYPE_PRESENTATION window on the lower display and
        // that layer is above every normal app window, so an app started underneath it would be
        // invisible. Background the companion's host first (the game task stays in recents) so
        // the app the user just picked is actually on screen.
        if (displayId == Prefs.LOWER_DISPLAY && hasForeignPresentation(pkg)) {
            clearLowerPresentationBlocker(pkg);
        }
        for (Shell.RootTask t : Shell.getRootTasks()) {
            if (pkg == null || !pkg.equals(t.pkg) || !Shell.isToggleableTask(t)) continue;
            if (t.displayId == displayId) {
                Shell.bringToDisplay(t, displayId);
                return;
            }
        }
        if (component != null) Shell.launchOnDisplay(component, displayId);
    }

    private void launchShortcut(String component, int target) {
        if (component == null || !component.contains("/")) return;
        String pkg = component.substring(0, component.indexOf('/'));
        if (target == Prefs.DISPLAY_DUAL) {
            new Prefs(this).addDualScreenApp(pkg);
            openDualScreen(pkg, component);
        } else if (target == Prefs.UPPER_DISPLAY || target == Prefs.LOWER_DISPLAY) {
            openOnDisplay(pkg, component, target);
        }
    }

    /**
     * Dual-screen apps must start their main activity on the upper (default) display: the app
     * then attaches a TYPE_PRESENTATION companion window to the lower display, so both screens
     * are used. Starting with --display 2 puts the main activity on the lower display instead
     * and no presentation is created (Peanuts Native etc. only ever show on one screen).
     */
    private void openDualScreen(String pkg, String component) {
        clearLowerPresentationBlocker(pkg);
        List<Shell.RootTask> tasks = Shell.getRootTasks();
        for (Shell.RootTask t : tasks) {
            if (pkg.equals(t.pkg) && Shell.isToggleableTask(t)
                    && t.displayId == Prefs.UPPER_DISPLAY) {
                Shell.bringToDisplay(t, Prefs.UPPER_DISPLAY);
                return;
            }
        }
        // A leftover task on the lower display (e.g. launched by an older build) must go back
        // to the upper display first, otherwise the app has no presentation display to use.
        for (Shell.RootTask t : tasks) {
            if (pkg.equals(t.pkg) && Shell.isToggleableTask(t)
                    && t.displayId == Prefs.LOWER_DISPLAY) {
                Shell.moveStack(t.rootId, Prefs.UPPER_DISPLAY);
                break;
            }
        }
        Shell.launchOnDisplay(component, Prefs.UPPER_DISPLAY);
    }

    private void performAction(String action, int displayId) {
        if (action == null) return;
        String msg = null;

        // Most gesture actions shell out to `am` / `input` / `cmd` — they all silently fail
        // when Shizuku isn't running. Surface that as a single, obvious error instead of
        // letting every action report its own vague "XX失败".
        if (!ShizukuExec.isBinderAlive() || !ShizukuExec.hasPermission()) {
            flash(displayId, "⚠ 需要 Shizuku 授权才能执行手势");
            return;
        }

        if (action.startsWith(Actions.PREFIX_KEY)
                || action.startsWith(Actions.PREFIX_TILE)
                || action.startsWith(Actions.PREFIX_SYS)) {
            msg = Actions.run(this, action, displayId);
        } else {
            Prefs p = new Prefs(this);
            switch (action) {
                case Prefs.ACT_NONE:
                    break;
                case Prefs.ACT_HOME:
                    // Success needs no toast (the screen already changed); only surface failure.
                    msg = homeWithCompanion(displayId) ? null : "回桌面失败";
                    break;
                case Prefs.ACT_BACK:
                    msg = Shell.back(displayId) ? "返回" : "返回失败";
                    break;
                case Prefs.ACT_UPPER_EDGE:
                    msg = Shell.back(Prefs.UPPER_DISPLAY) ? "上屏返回" : "上屏返回失败";
                    break;
                case Prefs.ACT_RECENTS:
                    Bg.main(this::showRecents);
                    break;
                case Prefs.ACT_FOCUS:
                    msg = switchFocus() ? null : "切换焦点失败"; // focus effect shows its own badge
                    break;
                case Prefs.ACT_TOGGLE:
                    toggleFromDisplay(focusedDisplay()); // moves the app on the focused screen; has its own prompt
                    break;
                case Prefs.ACT_LAUNCH: {
                    String comp = p.targetComponent();
                    if (comp == null || comp.isEmpty()) {
                        msg = "未选择要启动的应用";
                        break;
                    }
                    String label = p.targetLabel().isEmpty() ? comp : p.targetLabel();
                    msg = Shell.launchOnDisplay(comp, displayId) ? "启动 · " + label : "启动失败 · " + label;
                    break;
                }
                default:
                    break;
            }
        }
        if (msg != null && !msg.isEmpty()) flash(displayId, msg);
    }

    /** The display that currently holds input focus (falls back to the lower display, then upper). */
    private int focusedDisplay() {
        Shell.Focus f = Shell.getFocus();
        int src = f.topFocusedDisplay;
        if (src != Prefs.UPPER_DISPLAY && src != Prefs.LOWER_DISPLAY) {
            src = f.focusPkg.get(Prefs.LOWER_DISPLAY) != null ? Prefs.LOWER_DISPLAY : Prefs.UPPER_DISPLAY;
        }
        return src;
    }

    /** Moves the top app of sourceDisplay to the other display. */
    private void toggleFromDisplay(int sourceDisplay) {
        int target = sourceDisplay == Prefs.UPPER_DISPLAY ? Prefs.LOWER_DISPLAY : Prefs.UPPER_DISPLAY;
        Shell.Focus focus = Shell.getFocus();
        Shell.RootTask top = Shell.getTopAppTask(sourceDisplay, focus);
        String srcName = Util.displayName(sourceDisplay);
        String dstName = Util.displayName(target);
        if (top == null) {
            flash(sourceDisplay, srcName + "当前是桌面");
            return;
        }
        String label = top.label(this);
        if (Shell.moveStack(top.rootId, target)) {
            flash(target, label + " 已切到" + dstName);
        } else {
            flash(sourceDisplay, "切换失败");
        }
    }

    // ------------------------------------------------------------------ custom recents on lower display

    void showRecents() {
        if (recentsPanel != null) {
            recentsPanel.dismissAnimated();
            return;
        }
        Bg.post(() -> {
            final List<Shell.RootTask> tasks = Shell.getAppTasks();
            Bg.main(() -> buildRecents(tasks));
        });
    }

    private void buildRecents(List<Shell.RootTask> tasks) {
        if (instance != this || recentsPanel != null) return;
        Display d = displayManager != null ? displayManager.getDisplay(Prefs.LOWER_DISPLAY) : null;
        if (d == null) return;
        try {
            Context wc = overlayContext(d, overlayViaWindowContext);
            WindowManager wm = wc.getSystemService(WindowManager.class);
            if (wm == null) throw new IllegalStateException("WindowManager unavailable");

            RecentsPanel panel = new RecentsPanel(wc, this, tasks, new Prefs(this).recentsMoveEnabled(), new RecentsPanel.Listener() {
                @Override public void onForeground(Shell.RootTask t) {
                    hideRecents();
                    Bg.post(() -> foregroundRecent(t));
                }

                @Override public void onMove(Shell.RootTask t) {
                    hideRecents();
                    Bg.post(() -> moveRecent(t));
                }

                @Override public void onCloseTask(Shell.RootTask t) {
                    closeRecent(t);
                }

                @Override public void onCloseAll() {
                    closeAllRecents();
                }

                @Override public void onDismiss() {
                    hideRecents();
                }
            });

            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.setTitle("DuoRecentsPanel");
            wm.addView(panel, lp);
            recentsWm = wm;
            recentsPanel = panel;
            panel.open();
        } catch (Throwable t) {
            recentsPanel = null;
            recentsWm = null;
        }
    }

    private void hideRecents() {
        if (recentsPanel != null && recentsWm != null) {
            try { recentsWm.removeViewImmediate(recentsPanel); } catch (Throwable ignored) { }
        }
        recentsPanel = null;
        recentsWm = null;
    }

    /** Close one task from the recents panel; the panel stays open unless it was the last one. */
    void closeRecent(final Shell.RootTask t) {
        if (t == null) return;
        Bg.post(() -> {
            Shell.removeTask(t);
            // Give the shell command a moment so the refresh below already reflects the removal.
            try { Thread.sleep(280); } catch (InterruptedException ignored) { }
            refreshRecents();
        });
    }

    /** Close every app task listed in recents; an empty list closes the panel too. */
    void closeAllRecents() {
        Bg.post(() -> {
            for (Shell.RootTask t : Shell.getAppTasks()) Shell.removeTask(t);
            try { Thread.sleep(320); } catch (InterruptedException ignored) { }
            refreshRecents();
        });
    }

    /** Re-reads the task list off the main thread and updates the open panel. */
    private void refreshRecents() {
        final List<Shell.RootTask> tasks = Shell.getAppTasks();
        Bg.main(() -> {
            if (tasks == null || tasks.isEmpty()) {
                // Nothing left to show: dismiss the panel instead of leaving an empty sheet.
                hideRecents();
                return;
            }
            if (recentsPanel != null) recentsPanel.setTasks(tasks);
        });
    }

    /** Tap on an app row: bring it to the foreground on the display where it currently lives. */
    void foregroundRecent(Shell.RootTask t) {
        // Also clear a foreign presentation overlay when returning to an upper-display app:
        // dual-screen games keep their task on display 0 while their companion window sits on
        // display 2, which would otherwise cover the app the user just switched to.
        clearLowerPresentationBlocker(t.pkg);
        Shell.bringToFront(t);
    }

    /** Tap on the optional chip: move the app to the other display. */
    void moveRecent(Shell.RootTask t) {
        int target = Shell.otherDisplay(t.displayId);
        if (target == Prefs.LOWER_DISPLAY) clearLowerPresentationBlocker(t.pkg);
        Shell.moveStack(t.rootId, target);
    }

    // ------------------------------------------------------------------ physical BACK key: long press = move app, double tap = switch focus

    // ------------------------------------------------------------------ custom hotkey -> pull-down console

    /** Rebuilds the per-key state machine whenever the settings change. */
    private void syncConsoleKeys(Prefs p) {
        String key = p.consoleKeyConfig() + "|" + p.masterEnabled() + "|" + p.shadeEnabled();
        if (key.equals(consoleConfigKey)) return;
        consoleConfigKey = key;
        for (ConsoleKeyState s : consoleStates.values()) clearConsoleState(s);
        consoleStates.clear();
        if (!p.masterEnabled() || !p.shadeEnabled()) return;
        for (int[] b : p.consoleBindings()) {
            consoleStates.put(b[0], new ConsoleKeyState(b[0], b[1]));
        }
    }

    private void clearConsoleState(ConsoleKeyState s) {
        if (s.longRunnable != null) main.removeCallbacks(s.longRunnable);
        if (s.singleRunnable != null) main.removeCallbacks(s.singleRunnable);
        s.longRunnable = null;
        s.singleRunnable = null;
        s.downTime = -1;
        s.downDisplay = -1;
        s.longFired = false;
        s.pendingSingle = false;
    }

    /** Re-sends a short press to the focused app when it was only held for a short-press gesture. */
    private void replayShortKey(int code, int displayHint) {
        int d = displayHint;
        if (d != Prefs.UPPER_DISPLAY && d != Prefs.LOWER_DISPLAY) {
            Shell.Focus f = Shell.getFocus();
            d = f.topFocusedDisplay;
            if (d != Prefs.UPPER_DISPLAY && d != Prefs.LOWER_DISPLAY) d = Prefs.UPPER_DISPLAY;
        }
        final int target = d;
        replaySuppressCode = code;
        replaySuppressUntil = SystemClock.uptimeMillis() + 600;
        Bg.post(() -> Shell.keyEvent(target, code));
    }

    private void cancelConsoleDouble(ConsoleKeyState s) {
        if (s.singleRunnable != null) main.removeCallbacks(s.singleRunnable);
        s.singleRunnable = null;
        s.pendingSingle = false;
    }

    /** Open the console when it is hidden, close it when it is already on screen. */
    private void toggleConsole() {
        // 分屏助手's 仅上屏 mode powers the lower display off and moves input focus to the upper
        // screen. The panel may still be attached behind the dark screen, so the console hotkey
        // wakes the lower screen (restoring its saved brightness) instead of trying to toggle a
        // console the user cannot see.
        if (ScreenControl.isLowerPanelOffFast(this)) {
            Bg.post(() -> {
                boolean woke = ScreenControl.wakeLowerFromUpperOnly(GestureService.this);
                main.post(() -> {
                    if (woke) {
                        // 仅上屏 moved focus to the upper screen and waking the lower panel keeps
                        // it there; make sure closing the console later does not restore the old one.
                        shadeFocusDisplay = Prefs.UPPER_DISPLAY;
                        if (shadePanel == null) {
                            showShade();
                        } else {
                            shadePanel.applyReveal(1f, shadeWidth() / 2f);
                            enableShadeTouch();
                        }
                    }
                });
            });
            return;
        }
        if (shadePanel != null) hideShade();
        else showShade();
    }

    /**
     * Handles one hardware key that the user bound to the console. The original key event is
     * consumed, but for long-press / double-press bindings a plain short press is replayed to the
     * focused app afterwards, so binding a long press does not break the key's native short press.
     */
    private boolean handleConsoleKey(KeyEvent event, final ConsoleKeyState s, Prefs p) {
        int action = event.getAction();
        if (action == KeyEvent.ACTION_DOWN) {
            if (s.mode == Prefs.TRIG_SINGLE) {
                if (event.getRepeatCount() == 0) {
                    toggleConsole();
                    hapticRelease();
                }
            } else if (s.mode == Prefs.TRIG_LONG) {
                if (event.getRepeatCount() == 0) {
                    s.downTime = event.getEventTime();
                    s.downDisplay = -1;
                    s.longFired = false;
                    if (s.longRunnable != null) main.removeCallbacks(s.longRunnable);
                    final ConsoleKeyState fs = s;
                    s.longRunnable = () -> {
                        if (fs.downTime < 0 || fs.longFired) return;
                        fs.longFired = true;
                        toggleConsole();
                        hapticRelease();
                    };
                    main.postDelayed(s.longRunnable, p.consoleLongMs());
                } else if (!s.longFired && s.downTime >= 0
                        && event.getEventTime() - s.downTime >= p.consoleLongMs()
                        && s.longRunnable != null) {
                    // Key repeat arrived after the threshold but before the timer ran: fire now.
                    main.removeCallbacks(s.longRunnable);
                    s.longRunnable.run();
                }
            } else if (event.getRepeatCount() == 0) {
                // TRIG_DOUBLE: decide on the release, consume DOWN right away.
                s.downTime = event.getEventTime();
                s.downDisplay = -1;
            }
            return true;
        }
        if (action == KeyEvent.ACTION_UP) {
            if (s.mode == Prefs.TRIG_LONG) {
                if (s.longRunnable != null) main.removeCallbacks(s.longRunnable);
                s.longRunnable = null;
                boolean fired = s.longFired;
                long down = s.downTime;
                int disp = s.downDisplay;
                s.downTime = -1;
                s.downDisplay = -1;
                s.longFired = false;
                if (!fired && down >= 0) {
                    long held = event.getEventTime() - down;
                    if (held >= p.consoleLongMs()) {
                        // Released right at the threshold before the timer ran: treat as the long press.
                        toggleConsole();
                        hapticRelease();
                    } else {
                        replayShortKey(s.code, disp);
                    }
                }
            } else if (s.mode == Prefs.TRIG_DOUBLE) {
                long now = event.getEventTime();
                long down = s.downTime;
                int disp = s.downDisplay;
                s.downTime = -1;
                s.downDisplay = -1;
                if (down < 0 || now - down > Math.max(600, p.consoleDoubleMs() * 2)) {
                    cancelConsoleDouble(s);   // held too long to count as a short press
                } else if (s.pendingSingle) {
                    if (s.singleRunnable != null) main.removeCallbacks(s.singleRunnable);
                    s.singleRunnable = null;
                    s.pendingSingle = false;
                    toggleConsole();
                    hapticRelease();
                } else {
                    cancelConsoleDouble(s);
                    s.pendingSingle = true;
                    final ConsoleKeyState fs = s;
                    s.singleRunnable = () -> {
                        boolean wasPending = fs.pendingSingle;
                        fs.pendingSingle = false;
                        fs.singleRunnable = null;
                        if (wasPending) replayShortKey(fs.code, disp);
                    };
                    main.postDelayed(s.singleRunnable, p.consoleDoubleMs());
                }
            }
            return true; // also swallow the UP of a single press
        }
        return true;
    }


    @Override
    public boolean onKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        // While the "capture key" dialog is waiting for a key press, let every hardware key reach
        // that dialog untouched: it records the key code, and BACK cancels it. Otherwise a bound
        // hotkey would be swallowed here and could never be re-captured or cancelled with B/BACK.
        if (capturingConsoleKey) return false;
        // A short press replayed by ourselves must go straight to the app without re-entering the
        // hotkey state machine (otherwise long-press / double-press bindings would loop forever).
        if (code == replaySuppressCode && SystemClock.uptimeMillis() < replaySuppressUntil) {
            return false;
        }
        final Prefs keyPrefs = new Prefs(this);
        // Custom console hotkeys take priority over the panel's own key handling and the BACK
        // state machine, so even a key such as A / B / X / L1 can be bound to open the console.
        syncConsoleKeys(keyPrefs);
        ConsoleKeyState cs = consoleStates.get(code);
        if (cs != null) {
            if (code == KeyEvent.KEYCODE_BACK) clearBackState();
            return handleConsoleKey(event, cs, keyPrefs);
        }
        // This service requests flagRequestFilterKeyEvents, so every hardware gamepad key reaches
        // onKeyEvent BEFORE the window dispatcher. While the shade is open, forward navigation keys
        // (including BACK, which the gamepad B button may map to) straight to the panel and consume
        // them. Otherwise the FIRST D-pad press after pulling the shade down is spent on the
        // overlay window's initial focus transfer: selection does not move and the window below
        // visibly dims; only the second press reaches dispatchKeyEvent. Consuming here also means
        // the key is never delivered to the app underneath, and the physical BACK state machine
        // (long press / double tap) stays out of the way while the console is open.

        if (code != KeyEvent.KEYCODE_BACK) return false;
        Prefs p = keyPrefs;
        if (!p.masterEnabled() || !p.backToggleEnabled() || !ShizukuExec.hasPermission()) {
            // Without Shizuku a delayed single BACK cannot be re-injected, so keep pure pass-through.
            clearBackState();
            return false;
        }

        final int action = event.getAction();
        if (action == KeyEvent.ACTION_DOWN) {
            if (event.getRepeatCount() == 0) {
                long now = event.getEventTime();
                if (singlePending && p.backDoubleTapEnabled()) {
                    // Second press inside the double-tap window: hold the single BACK until release.
                    main.removeCallbacks(singleBackRunnable);
                    singlePending = false;
                    doubleCandidate = true;
                } else {
                    doubleCandidate = false;
                }
                backDownTime = now;
                backFired = false;
                main.removeCallbacks(backHoldRunnable);
                main.postDelayed(backHoldRunnable, p.backLongMs());
            } else if (!backFired && backDownTime >= 0 && event.getEventTime() - backDownTime >= p.backLongMs()) {
                // Key repeat arrived after the threshold but before the timer ran: fire now.
                main.removeCallbacks(backHoldRunnable);
                backHoldRunnable.run();
            }
            return true; // consume DOWN: a short press is re-injected after the double-tap decision
        }

        if (action == KeyEvent.ACTION_UP) {
            main.removeCallbacks(backHoldRunnable);
            boolean fired = backFired;
            long down = backDownTime;
            backDownTime = -1;
            backFired = false;
            if (fired) {
                doubleCandidate = false;
                return true; // swallow the release of a long press so the app does not also go back
            }
            if (down < 0) return true;
            if (doubleCandidate) {
                doubleCandidate = false;
                Bg.post(this::onBackDoubleTap);
                return true;
            }
            if (p.backDoubleTapEnabled()) {
                singlePending = true;
                main.removeCallbacks(singleBackRunnable);
                main.postDelayed(singleBackRunnable, p.backDoubleTapMs());
            } else {
                Bg.post(() -> deliverSingleBack(-1));
            }
            return true;
        }
        return false;
    }

    private void clearBackState() {
        main.removeCallbacks(backHoldRunnable);
        main.removeCallbacks(singleBackRunnable);
        backDownTime = -1;
        backFired = false;
        singlePending = false;
        doubleCandidate = false;
    }

    /** Delivers a short BACK press to the focused display (the event's display when known). */
    private void deliverSingleBack(int displayHint) {
        int d = displayHint;
        if (d != Prefs.UPPER_DISPLAY && d != Prefs.LOWER_DISPLAY) {
            Shell.Focus f = Shell.getFocus();
            d = f.topFocusedDisplay;
            if (d != Prefs.UPPER_DISPLAY && d != Prefs.LOWER_DISPLAY) d = Prefs.UPPER_DISPLAY;
        }
        Shell.back(d);
    }

    void onBackLongPress() {
        toggleFromDisplay(focusedDisplay());
    }

    /** Double tap of BACK: move system focus to the other display and show the focus effect there. */
    void onBackDoubleTap() {
        switchFocus();
    }

    /** Moves the system input focus to the other display and shows the focus effect there. */
    private boolean switchFocus() {
        Shell.Focus f = Shell.getFocus();
        int cur = f.topFocusedDisplay;
        if (cur != Prefs.UPPER_DISPLAY && cur != Prefs.LOWER_DISPLAY) cur = Prefs.UPPER_DISPLAY;
        int target = Shell.otherDisplay(cur);
        if (Shell.focusDisplay(target)) {
            Bg.main(() -> showFocusEffect(target));
            return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ focus switch visual effect

    private void showFocusEffect(int displayId) {
        if (instance != this) return;
        // The full-screen glowing border is noisy when the user is already looking at the display
        // they just tapped (mostly the lower one). Only paint it when the focus moves AWAY from
        // where the user is currently looking — i.e. to the upper display. On the lower display
        // we rely on the top flash toast alone to communicate the switch.
        if (displayId == Prefs.LOWER_DISPLAY) {
            flash(displayId, "焦点已切到下屏");
            return;
        }
        hideFocusEffect();
        try {
            Display d = displayManager != null ? displayManager.getDisplay(displayId) : null;
            if (d == null) return;
            Context wc = overlayContext(d, overlayViaWindowContext);
            WindowManager wm = wc.getSystemService(WindowManager.class);
            if (wm == null) return;
            FocusEffectView view = new FocusEffectView(wc, displayId);
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.setTitle("DuoFocusEffect");
            wm.addView(view, lp);
            focusWm = wm;
            focusView = view;
            view.start(1180);
            main.removeCallbacks(focusCleanupRunnable);
            main.postDelayed(focusCleanupRunnable, 1450);
        } catch (Throwable ignored) {
        }
    }

    private void hideFocusEffect() {
        main.removeCallbacks(focusCleanupRunnable);
        if (focusView != null) {
            try { focusView.cancel(); } catch (Throwable ignored) { }
            if (focusWm != null) {
                try { focusWm.removeViewImmediate(focusView); } catch (Throwable ignored) { }
            }
        }
        focusView = null;
        focusWm = null;
    }

    // ------------------------------------------------------------------ small toast-like overlay

    private void flash(int displayId, String text) {
        Bg.main(() -> {
            if (instance != this) return;
            // Only one prompt at a time: a new action replaces the previous one.
            for (Runnable r : new ArrayList<>(flashCleanups)) {
                try { r.run(); } catch (Throwable ignored) { }
            }
            flashCleanups.clear();
            try {
                Display d = displayManager != null ? displayManager.getDisplay(displayId) : null;
                if (d == null) return;
                Context wc = overlayContext(d, overlayViaWindowContext);
                WindowManager wm = wc.getSystemService(WindowManager.class);
                if (wm == null) return;

                TextView tv = new TextView(wc);
                tv.setText(text);
                tv.setTextColor(0xFFFFFFFF);
                tv.setTextSize(15);
                tv.setGravity(Gravity.CENTER);
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(0xE6111827);
                bg.setCornerRadius(Util.dp(wc, 22));
                tv.setBackground(bg);
                int ph = Util.dp(wc, 22);
                int pv = Util.dp(wc, 10);
                tv.setPadding(ph, pv, ph, pv);
                tv.setAlpha(0f);

                WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                        WindowManager.LayoutParams.WRAP_CONTENT,
                        WindowManager.LayoutParams.WRAP_CONTENT,
                        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                        PixelFormat.TRANSLUCENT);
                lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
                lp.y = Util.dp(wc, 40);
                lp.setTitle("DuoFlash");
                wm.addView(tv, lp);
                tv.animate().alpha(1f).setDuration(110).start();

                Runnable cleanup = () -> {
                    try { tv.animate().cancel(); } catch (Throwable ignored) { }
                    try { wm.removeViewImmediate(tv); } catch (Throwable ignored) { }
                };
                flashCleanups.add(cleanup);
                main.postDelayed(() -> {
                    try {
                        tv.animate().alpha(0f).setDuration(200).withEndAction(() -> {
                            flashCleanups.remove(cleanup);
                            cleanup.run();
                        }).start();
                    } catch (Throwable ignored) {
                        flashCleanups.remove(cleanup);
                        cleanup.run();
                    }
                }, 1250);
            } catch (Throwable ignored) {
                // a failed visual cue must never break the action itself
            }
        });
    }
}
