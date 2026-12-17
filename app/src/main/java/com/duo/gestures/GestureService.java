package com.duo.gestures;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Display;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * Accessibility service that
 *  1) attaches a bottom gesture strip and a top pull-down strip on the LOWER display,
 *  2) shows a self-drawn pull-down panel (quick settings + notifications) on the lower display,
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
    private WindowManager topWm;
    private TopPullView topPullView;
    private String appliedPadKey = "init";

    private WindowManager recentsWm;
    private RecentsPanel recentsPanel;

    private WindowManager shadeWm;
    private ShadePanel shadePanel;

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

    private final Runnable backHoldRunnable = new Runnable() {
        @Override public void run() {
            if (backDownTime < 0 || backFired) return;
            Prefs p = new Prefs(GestureService.this);
            if (!p.masterEnabled() || !p.backToggleEnabled()) return;
            backFired = true;
            LogBus.add("返回键长按 " + p.backLongMs() + "ms：切换当前应用所在屏幕");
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

    private final Runnable notifListener = () -> main.post(() -> {
        if (shadePanel != null) shadePanel.refreshNotifs();
    });

    private final Runnable reloadRunnable = new Runnable() {
        @Override public void run() { attachLowerPad(); }
    };

    private final DisplayManager.DisplayListener displayListener = new DisplayManager.DisplayListener() {
        @Override public void onDisplayAdded(int displayId) { schedulePadReload(); }

        @Override public void onDisplayRemoved(int displayId) {
            schedulePadReload();
            if (displayId == Prefs.LOWER_DISPLAY) {
                Bg.main(() -> {
                    hideRecents();
                    hideShade();
                });
            }
            if (displayId == Prefs.UPPER_DISPLAY || displayId == Prefs.LOWER_DISPLAY) {
                Bg.main(GestureService.this::hideFocusEffect);
            }
        }

        @Override public void onDisplayChanged(int displayId) {
            if (displayId == Prefs.LOWER_DISPLAY) schedulePadReload();
        }
    };

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        LogBus.init(this);
        instance = this;
        displayManager = getSystemService(DisplayManager.class);
        if (displayManager != null) {
            try { displayManager.registerDisplayListener(displayListener, main); } catch (Throwable ignored) { }
        }
        LogBus.add("无障碍服务已连接");
        NotificationCollector.addListener(notifListener);
        attachLowerPad();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // Not used: the service only draws overlays and filters key events.
    }

    @Override
    public void onInterrupt() {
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
        main.removeCallbacksAndMessages(null);
        backDownTime = -1;
        backFired = false;
        singlePending = false;
        doubleCandidate = false;
        NotificationCollector.removeListener(notifListener);
        removePad();
        hideRecents();
        hideShade();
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
        boolean want = p.masterEnabled() && p.lowerEnabled();
        Display d = displayManager != null ? displayManager.getDisplay(Prefs.LOWER_DISPLAY) : null;
        String key = want + "|" + p.gestureHeightDp() + "|" + p.holdDelayMs() + "|" + p.showPill()
                + "|" + p.swipeAction() + "|" + p.holdAction()
                + "|" + p.shadeEnabled() + "|" + p.showTopPill()
                + "|" + (d != null ? d.getRotation() : -1) + "|" + overlayViaWindowContext;
        if (key.equals(appliedPadKey)) return;
        appliedPadKey = key;

        removePad();
        if (!want) {
            LogBus.add("下屏手势条：已停止");
            return;
        }
        if (d == null) {
            LogBus.add("下屏手势条：未找到下屏（display " + Prefs.LOWER_DISPLAY + "）");
            return;
        }

        try {
            attachPadOn(d, p, overlayViaWindowContext);
        } catch (Throwable t1) {
            if (overlayViaWindowContext) {
                try {
                    attachPadOn(d, p, false);
                    overlayViaWindowContext = false;
                } catch (Throwable t2) {
                    LogBus.add("下屏手势条挂载失败：" + shortErr(t1) + " / " + shortErr(t2));
                }
            } else {
                LogBus.add("下屏手势条挂载失败：" + shortErr(t1));
            }
        }
    }

    private void attachPadOn(Display d, Prefs p, boolean viaWindowContext) {
        Context wc = overlayContext(d, viaWindowContext);
        WindowManager wm = wc.getSystemService(WindowManager.class);
        if (wm == null) throw new IllegalStateException("WindowManager unavailable");

        GesturePadView pad = new GesturePadView(wc, p.showPill(), p.holdDelayMs(), new GesturePadView.Callback() {
            @Override public void onSwipeUp() { onPadGesture(false); }
            @Override public void onSwipeUpHold() { onPadGesture(true); }
        });

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                Util.dp(wc, p.gestureHeightDp()),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.BOTTOM | Gravity.START;
        lp.setTitle("DuoGesturePad");
        wm.addView(pad, lp);

        padWm = wm;
        padView = pad;

        // Top pull-down strip for the lower pull-down panel (same overlay window manager).
        if (p.shadeEnabled()) {
            try {
                TopPullView pull = new TopPullView(wc, p.showTopPill(), this::onTopPull);
                WindowManager.LayoutParams tlp = new WindowManager.LayoutParams(
                        WindowManager.LayoutParams.MATCH_PARENT,
                        Util.dp(wc, 24),
                        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                        PixelFormat.TRANSLUCENT);
                tlp.gravity = Gravity.TOP | Gravity.START;
                tlp.setTitle("DuoTopPull");
                wm.addView(pull, tlp);
                topWm = wm;
                topPullView = pull;
            } catch (Throwable t) {
                LogBus.add("顶部下拉条挂载失败：" + shortErr(t));
            }
        }

        LogBus.add("下屏手势条已挂载（" + (viaWindowContext ? "窗口上下文" : "显示上下文") + "，高度 "
                + p.gestureHeightDp() + "dp，上滑=" + Prefs.labelOf(p.swipeAction())
                + "，上滑停顿=" + Prefs.labelOf(p.holdAction())
                + "，顶部下拉菜单=" + (p.shadeEnabled() ? "开" : "关") + "）");
    }

    private void removePad() {
        if (padView != null && padWm != null) {
            try { padWm.removeViewImmediate(padView); } catch (Throwable ignored) { }
        }
        padView = null;
        padWm = null;
        if (topPullView != null && topWm != null) {
            try { topWm.removeViewImmediate(topPullView); } catch (Throwable ignored) { }
        }
        topPullView = null;
        topWm = null;
    }

    // ------------------------------------------------------------------ gestures -> actions

    void onPadGesture(boolean hold) {
        final Prefs p = new Prefs(this);
        final String action = hold ? p.holdAction() : p.swipeAction();
        Bg.post(() -> performAction(action, Prefs.LOWER_DISPLAY));
    }

    /** Diagnostic only. */
    void debugPadGesture(boolean hold) {
        onPadGesture(hold);
    }

    /** Diagnostic only. */
    void debugShowRecents() {
        main.post(this::showRecents);
    }

    /** Diagnostic only. */
    void debugShowShade() {
        main.post(this::showShade);
    }

    // ------------------------------------------------------------------ lower pull-down panel (quick settings + notifications)

    void onTopPull() {
        LogBus.add("下屏：顶部下滑");
        main.post(this::showShade);
    }

    void showShade() {
        if (shadePanel != null) {
            hideShade();
            return;
        }
        if (recentsPanel != null) hideRecents();
        Bg.post(() -> {
            final Shell.QuickState qs = Shell.getQuickState();
            Bg.main(() -> buildShade(qs));
        });
    }

    private void buildShade(Shell.QuickState qs) {
        if (instance != this || shadePanel != null) return;
        Display d = displayManager != null ? displayManager.getDisplay(Prefs.LOWER_DISPLAY) : null;
        if (d == null) {
            LogBus.add("下拉菜单：未找到下屏");
            return;
        }
        try {
            Context wc = overlayContext(d, overlayViaWindowContext);
            WindowManager wm = wc.getSystemService(WindowManager.class);
            if (wm == null) throw new IllegalStateException("WindowManager unavailable");

            ShadePanel panel = new ShadePanel(wc, this, qs, new ShadePanel.Listener() {
                @Override public void onDismiss() {
                    hideShade();
                }

                @Override public void onToggleTile(final String id, final boolean turnOn) {
                    LogBus.add("下拉菜单：" + Shell.tileLabel(id) + " → " + (turnOn ? "开" : "关"));
                    Bg.post(() -> {
                        boolean ok = Shell.setQuickTile(id, turnOn);
                        if (!ok) LogBus.add("下拉菜单：" + Shell.tileLabel(id) + " 切换失败");
                        final Shell.QuickState s = Shell.getQuickState();
                        Bg.main(() -> {
                            if (shadePanel != null) shadePanel.setQuickState(s);
                        });
                    });
                }

                @Override public void onSetBrightness(final int value) {
                    LogBus.add("下拉菜单：亮度 → " + Math.round(value * 100f / 255f) + "%");
                    Bg.post(() -> {
                        boolean ok = Shell.setBrightness(value);
                        if (!ok) LogBus.add("下拉菜单：亮度设置失败");
                    });
                }

                @Override public void onOpenNotification(final NotificationCollector.Notif n) {
                    hideShade();
                    Bg.post(() -> openNotificationOnLower(n));
                }

                @Override public void onDismissNotification(final NotificationCollector.Notif n) {
                    NotificationCollector.cancel(n.key);
                    LogBus.add("下拉菜单：清除通知「" + n.title + "」");
                    main.post(() -> {
                        if (shadePanel != null) shadePanel.refreshNotifs();
                    });
                }

                @Override public void onClearNotifications() {
                    int c = NotificationCollector.cancelAll();
                    LogBus.add("下拉菜单：清除全部通知（" + c + " 条）");
                    main.post(() -> {
                        if (shadePanel != null) shadePanel.refreshNotifs();
                    });
                }

                @Override public void onRequestNotifAccess() {
                    LogBus.add("下拉菜单：正在开启通知读取权限…");
                    Bg.post(() -> {
                        boolean ok = ShizukuExec.hasPermission() && Shell.grantNotifListener();
                        if (ok) {
                            LogBus.add("下拉菜单：通知读取权限已开启");
                        } else {
                            LogBus.add("下拉菜单：无法自动开启，请在系统设置中允许「双屏手势」读取通知");
                            try {
                                Intent i = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
                                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                                startActivity(i);
                            } catch (Throwable ignored) { }
                        }
                        main.postDelayed(() -> {
                            if (shadePanel != null) shadePanel.refreshNotifs();
                        }, 900);
                    });
                }
            });

            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.setTitle("DuoShadePanel");
            wm.addView(panel, lp);
            shadeWm = wm;
            shadePanel = panel;
            LogBus.add("下拉菜单：已打开");
        } catch (Throwable t) {
            LogBus.add("下拉菜单打开失败：" + shortErr(t));
            shadePanel = null;
            shadeWm = null;
        }
    }

    private void hideShade() {
        if (shadePanel != null) {
            LogBus.add("下拉菜单：已关闭");
            if (shadeWm != null) {
                try { shadeWm.removeViewImmediate(shadePanel); } catch (Throwable ignored) { }
            }
        }
        shadePanel = null;
        shadeWm = null;
    }

    /** Tapped a notification: bring its app to the lower display (moves the task if needed). */
    private void openNotificationOnLower(NotificationCollector.Notif n) {
        if (n == null) return;
        for (Shell.RootTask t : Shell.getRootTasks()) {
            if (n.pkg.equals(t.pkg) && Shell.isToggleableTask(t)) {
                if (Shell.bringToDisplay(t, Prefs.LOWER_DISPLAY)) {
                    LogBus.add("下拉菜单：打开 " + n.appLabel + " → 下屏");
                } else {
                    LogBus.add("下拉菜单：打开 " + n.appLabel + " 失败");
                }
                return;
            }
        }
        String comp = Shell.launcherComponentFor(this, n.pkg);
        if (comp != null && Shell.launchOnDisplay(comp, Prefs.LOWER_DISPLAY)) {
            LogBus.add("下拉菜单：打开 " + n.appLabel + " → 下屏");
        } else {
            LogBus.add("下拉菜单：应用 " + n.appLabel + " 无法启动");
        }
    }

    private void performAction(String action, int displayId) {
        Prefs p = new Prefs(this);
        switch (action) {
            case Prefs.ACT_NONE:
                break;
            case Prefs.ACT_HOME:
                if (Shell.home(displayId)) LogBus.add(Util.displayName(displayId) + "：回桌面");
                else LogBus.add(Util.displayName(displayId) + "：回桌面失败（请检查 Shizuku 授权）");
                break;
            case Prefs.ACT_BACK:
                if (Shell.back(displayId)) LogBus.add(Util.displayName(displayId) + "：返回");
                else LogBus.add(Util.displayName(displayId) + "：返回失败（请检查 Shizuku 授权）");
                break;
            case Prefs.ACT_RECENTS:
                LogBus.add("下屏：最近任务");
                Bg.main(this::showRecents);
                break;
            case Prefs.ACT_TOGGLE:
                toggleFromDisplay(displayId);
                break;
            case Prefs.ACT_LAUNCH: {
                String comp = p.targetComponent();
                if (comp == null || comp.isEmpty()) {
                    LogBus.add("尚未选择“启动指定应用”的 App，动作已跳过");
                    break;
                }
                String label = p.targetLabel().isEmpty() ? comp : p.targetLabel();
                if (Shell.launchOnDisplay(comp, displayId)) LogBus.add(Util.displayName(displayId) + "：启动 " + label);
                else LogBus.add("启动应用失败：" + comp);
                break;
            }
            default:
                break;
        }
    }

    /** Moves the top app of sourceDisplay to the other display. */
    private void toggleFromDisplay(int sourceDisplay) {
        int target = sourceDisplay == Prefs.UPPER_DISPLAY ? Prefs.LOWER_DISPLAY : Prefs.UPPER_DISPLAY;
        Shell.Focus focus = Shell.getFocus();
        Shell.RootTask top = Shell.getTopAppTask(sourceDisplay, focus);
        String srcName = Util.displayName(sourceDisplay);
        String dstName = Util.displayName(target);
        if (top == null) {
            LogBus.add("切屏：" + srcName + "当前是桌面，没有可切换的应用");
            flash(sourceDisplay, srcName + "当前是桌面");
            return;
        }
        String label = top.label(this);
        if (Shell.moveStack(top.rootId, target)) {
            LogBus.add("切屏：" + label + "  " + srcName + " → " + dstName);
            flash(target, label + " 已切到" + dstName);
        } else {
            LogBus.add("切屏：移动 " + label + " 失败");
            flash(sourceDisplay, "切换失败");
        }
    }

    // ------------------------------------------------------------------ custom recents on lower display

    void showRecents() {
        if (recentsPanel != null) {
            hideRecents();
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
        if (d == null) {
            LogBus.add("最近任务：未找到下屏");
            return;
        }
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
        } catch (Throwable t) {
            LogBus.add("最近任务面板打开失败：" + shortErr(t));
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

    /** Tap on an app row: bring it to the foreground on the display where it currently lives. */
    void foregroundRecent(Shell.RootTask t) {
        String label = t.label(this);
        if (Shell.bringToFront(t)) {
            LogBus.add("最近任务：" + label + " 切到前台（" + Util.displayName(t.displayId) + "）");
        } else {
            LogBus.add("最近任务：把 " + label + " 切到前台失败");
        }
    }

    /** Tap on the optional chip: move the app to the other display. */
    void moveRecent(Shell.RootTask t) {
        String label = t.label(this);
        int target = Shell.otherDisplay(t.displayId);
        if (Shell.moveStack(t.rootId, target)) {
            LogBus.add("最近任务：" + label + " " + Util.displayName(t.displayId) + " → " + Util.displayName(target));
        } else {
            LogBus.add("最近任务：把 " + label + " 移到" + Util.displayName(target) + "失败");
        }
    }

    // ------------------------------------------------------------------ physical BACK key: long press = move app, double tap = switch focus

    @Override
    public boolean onKeyEvent(KeyEvent event) {
        if (event.getKeyCode() != KeyEvent.KEYCODE_BACK) return false;
        Prefs p = new Prefs(this);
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
                LogBus.add("返回键双击：切换屏幕焦点");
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
        if (Shell.back(d)) LogBus.add("返回键：短按返回（" + Util.displayName(d) + "）");
        else LogBus.add("返回键：短按返回失败（请检查 Shizuku 授权）");
    }

    /** Diagnostic only: feeds a synthetic BACK press/release (with real timing) through onKeyEvent. */
    void debugBackHold(final long holdMs) {
        main.post(() -> {
            long now = SystemClock.uptimeMillis();
            KeyEvent down = new KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, 0);
            onKeyEvent(down);
            main.postDelayed(() -> {
                long t = SystemClock.uptimeMillis();
                KeyEvent up = new KeyEvent(now, t, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK, 0);
                boolean consumed = onKeyEvent(up);
                LogBus.add("诊断：模拟返回键按住 " + holdMs + "ms，松开时 up consumed=" + consumed);
            }, holdMs);
        });
    }

    /** Diagnostic only: a single short tap. */
    void debugBackTap() {
        main.post(() -> {
            long now = SystemClock.uptimeMillis();
            onKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, 0));
            onKeyEvent(new KeyEvent(now, now + 60, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK, 0));
            LogBus.add("诊断：模拟返回键单击");
        });
    }

    /** Diagnostic only: two quick short taps (~120 ms apart). */
    void debugBackDoubleTap() {
        main.post(() -> {
            long now = SystemClock.uptimeMillis();
            onKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, 0));
            onKeyEvent(new KeyEvent(now, now + 60, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK, 0));
            main.postDelayed(() -> {
                long t = SystemClock.uptimeMillis();
                onKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, 0));
                onKeyEvent(new KeyEvent(t, t + 60, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK, 0));
                LogBus.add("诊断：模拟返回键双击");
            }, 120);
        });
    }

    void onBackLongPress() {
        Shell.Focus f = Shell.getFocus();
        int src = f.topFocusedDisplay;
        if (src != Prefs.UPPER_DISPLAY && src != Prefs.LOWER_DISPLAY) {
            src = f.focusPkg.get(Prefs.LOWER_DISPLAY) != null ? Prefs.LOWER_DISPLAY : Prefs.UPPER_DISPLAY;
        }
        toggleFromDisplay(src);
    }

    /** Double tap of BACK: move system focus to the other display and show the focus effect there. */
    void onBackDoubleTap() {
        Shell.Focus f = Shell.getFocus();
        int cur = f.topFocusedDisplay;
        if (cur != Prefs.UPPER_DISPLAY && cur != Prefs.LOWER_DISPLAY) cur = Prefs.UPPER_DISPLAY;
        int target = Shell.otherDisplay(cur);
        if (Shell.focusDisplay(target)) {
            LogBus.add("屏幕焦点：" + Util.displayName(cur) + " → " + Util.displayName(target));
            Bg.main(() -> showFocusEffect(target));
        } else {
            LogBus.add("屏幕焦点：切换失败（请检查 Shizuku 授权）");
        }
    }

    // ------------------------------------------------------------------ focus switch visual effect

    private void showFocusEffect(int displayId) {
        if (instance != this) return;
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
        } catch (Throwable t) {
            LogBus.add("焦点特效显示失败：" + shortErr(t));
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
            try {
                Display d = displayManager != null ? displayManager.getDisplay(displayId) : null;
                if (d == null) return;
                Context wc = overlayContext(d, overlayViaWindowContext);
                WindowManager wm = wc.getSystemService(WindowManager.class);
                if (wm == null) return;

                TextView tv = new TextView(wc);
                tv.setText(text);
                tv.setTextColor(0xFFFFFFFF);
                tv.setTextSize(14);
                tv.setGravity(Gravity.CENTER);
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(0xE6111827);
                bg.setCornerRadius(Util.dp(wc, 22));
                tv.setBackground(bg);
                int ph = Util.dp(wc, 20);
                int pv = Util.dp(wc, 9);
                tv.setPadding(ph, pv, ph, pv);

                WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                        WindowManager.LayoutParams.WRAP_CONTENT,
                        WindowManager.LayoutParams.WRAP_CONTENT,
                        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                        PixelFormat.TRANSLUCENT);
                lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
                lp.y = Util.dp(wc, 96);
                lp.setTitle("DuoFlash");
                wm.addView(tv, lp);

                Runnable cleanup = () -> {
                    try { wm.removeViewImmediate(tv); } catch (Throwable ignored) { }
                };
                flashCleanups.add(cleanup);
                main.postDelayed(() -> {
                    flashCleanups.remove(cleanup);
                    cleanup.run();
                }, 1500);
            } catch (Throwable ignored) {
                // a failed visual cue must never break the action itself
            }
        });
    }

    private static String shortErr(Throwable t) {
        if (t == null) return "unknown";
        String m = t.getMessage();
        return t.getClass().getSimpleName() + (m == null ? "" : (": " + m));
    }
}
