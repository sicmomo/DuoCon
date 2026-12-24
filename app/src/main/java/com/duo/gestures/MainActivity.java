package com.duo.gestures;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Display;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Surface;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public class MainActivity extends Activity {

    private Prefs prefs;
    private boolean binding = false;

    private View dotA11y, dotShizuku;
    private TextView tvA11yStatus, tvShizukuStatus, tvPadStatus, tvUpperRes, tvLowerRes;
    private TextView tvHeightValue, tvHoldValue, tvBackValue, tvDoubleValue, tvPickedApp, tvShadeApps, tvEdgeSummary, tvVibrateValue, tvNotifyAccess, tvConsoleKeys;
    private Button btnA11y, btnShizuku, btnSwipeAction, btnHoldAction, btnPickApp, btnShadeApps, btnEdgeSettings, btnNotifyAccess, btnConsoleKeys, btnConsoleTheme;
    private TextView tvConsoleTheme;
    private Switch swMaster, swLower, swPill, swBack, swRecentsMove, swShade, swTopPill, swDoubleTap, swVibrate, swPanelStatus;
    private SeekBar sbHeight, sbHoldDelay, sbBackMs, sbDoubleTapMs, sbVibrate;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ShizukuExec.Listener shizukuListener = () -> ui.post(this::refreshStatus);
    private final Runnable reloadRunnable = () -> GestureService.reloadConfig();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ShizukuExec.init();
        prefs = new Prefs(this);
        setContentView(R.layout.activity_main);
        bindViews();
        wireListeners();
        loadUiFromPrefs();
        refreshDeviceInfo();
        handleOpenShortcuts(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleOpenShortcuts(intent);
    }

    /** Legacy deep link: jump straight to the app ordering dialog when "open_shortcuts" is set. */
    private void handleOpenShortcuts(Intent intent) {
        if (intent == null || !intent.getBooleanExtra("open_shortcuts", false)) return;
        intent.removeExtra("open_shortcuts");
        ui.postDelayed(() -> {
            if (!isFinishing() && !isDestroyed()) showShortcutCustomizeDialog();
        }, 350);
    }

    @Override
    protected void onStart() {
        super.onStart();
        ShizukuExec.addListener(shizukuListener);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus();
        refreshNotifyAccess();
    }

    @Override
    protected void onStop() {
        super.onStop();
        ShizukuExec.removeListener(shizukuListener);
        ui.removeCallbacks(reloadRunnable);
        GestureService.capturingConsoleKey = false;
    }

    // ------------------------------------------------------------------ setup

    private void bindViews() {
        dotA11y = findViewById(R.id.dotA11y);
        dotShizuku = findViewById(R.id.dotShizuku);
        tvA11yStatus = findViewById(R.id.tvA11yStatus);
        tvShizukuStatus = findViewById(R.id.tvShizukuStatus);
        tvPadStatus = findViewById(R.id.tvPadStatus);
        tvUpperRes = findViewById(R.id.tvUpperRes);
        tvLowerRes = findViewById(R.id.tvLowerRes);
        tvHeightValue = findViewById(R.id.tvHeightValue);
        tvHoldValue = findViewById(R.id.tvHoldValue);
        tvBackValue = findViewById(R.id.tvBackValue);
        tvDoubleValue = findViewById(R.id.tvDoubleValue);
        tvPickedApp = findViewById(R.id.tvPickedApp);
        tvShadeApps = findViewById(R.id.tvShadeApps);
        tvEdgeSummary = findViewById(R.id.tvEdgeSummary);
        tvVibrateValue = findViewById(R.id.tvVibrateValue);
        tvNotifyAccess = findViewById(R.id.tvNotifyAccess);
        tvConsoleKeys = findViewById(R.id.tvConsoleKeys);
        btnConsoleKeys = findViewById(R.id.btnConsoleKeys);
        btnA11y = findViewById(R.id.btnA11y);
        btnShizuku = findViewById(R.id.btnShizuku);
        btnSwipeAction = findViewById(R.id.btnSwipeAction);
        btnHoldAction = findViewById(R.id.btnHoldAction);
        btnPickApp = findViewById(R.id.btnPickApp);
        btnShadeApps = findViewById(R.id.btnShadeApps);
        btnEdgeSettings = findViewById(R.id.btnEdgeSettings);
                btnNotifyAccess = findViewById(R.id.btnNotifyAccess);
        swMaster = findViewById(R.id.swMaster);
        swLower = findViewById(R.id.swLower);
        swPill = findViewById(R.id.swPill);
        swBack = findViewById(R.id.swBack);
        swRecentsMove = findViewById(R.id.swRecentsMove);
        swShade = findViewById(R.id.swShade);
        swTopPill = findViewById(R.id.swTopPill);
        swDoubleTap = findViewById(R.id.swDoubleTap);
        swVibrate = findViewById(R.id.swVibrate);
        swPanelStatus = findViewById(R.id.swPanelStatus);
        btnConsoleTheme = findViewById(R.id.btnConsoleTheme);
        tvConsoleTheme = findViewById(R.id.tvConsoleTheme);
        sbHeight = findViewById(R.id.sbHeight);
        sbHoldDelay = findViewById(R.id.sbHoldDelay);
        sbBackMs = findViewById(R.id.sbBackMs);
        sbDoubleTapMs = findViewById(R.id.sbDoubleTapMs);
        sbVibrate = findViewById(R.id.sbVibrate);
    }

    private static String consoleThemeLabel(int mode) {
        if (mode == Prefs.THEME_DARK) return "深色";
        if (mode == Prefs.THEME_SYSTEM) return "跟随系统";
        return "浅色";
    }

    /** 浅色 / 深色 / 跟随系统 for the pull-down console. */
    private void pickConsoleTheme() {
        final int[] modes = {Prefs.THEME_LIGHT, Prefs.THEME_DARK, Prefs.THEME_SYSTEM};
        final String[] labels = {"浅色", "深色", "跟随系统"};
        int checked = 0;
        for (int i = 0; i < modes.length; i++) if (modes[i] == prefs.consoleTheme()) checked = i;
        new android.app.AlertDialog.Builder(this)
                .setTitle("控制台主题")
                .setSingleChoiceItems(labels, checked, (d, which) -> {
                    prefs.setConsoleTheme(modes[which]);
                    if (tvConsoleTheme != null) tvConsoleTheme.setText(labels[which]);
                    if (GestureService.instance != null) GestureService.instance.resetConsoleTheme();
                    d.dismiss();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void wireListeners() {
        swMaster.setOnCheckedChangeListener((b, v) -> { if (binding) return; prefs.setMasterEnabled(v); onConfigChanged(); });
        swLower.setOnCheckedChangeListener((b, v) -> { if (binding) return; prefs.setLowerEnabled(v); onConfigChanged(); });
        swPill.setOnCheckedChangeListener((b, v) -> { if (binding) return; prefs.setShowPill(v); onConfigChanged(); });
        swBack.setOnCheckedChangeListener((b, v) -> { if (binding) return; prefs.setBackToggleEnabled(v); refreshPadStatus(); });
        swRecentsMove.setOnCheckedChangeListener((b, v) -> {
            if (binding) return;
            prefs.setRecentsMoveEnabled(v);
        });
        swShade.setOnCheckedChangeListener((b, v) -> {
            if (binding) return;
            prefs.setShadeEnabled(v);
            onConfigChanged();
        });
        swTopPill.setOnCheckedChangeListener((b, v) -> {
            if (binding) return;
            prefs.setShowTopPill(v);
            onConfigChanged();
        });
        swPanelStatus.setOnCheckedChangeListener((b, v) -> {
            if (binding) return;
            prefs.setPanelStatusEnabled(v);
            onConfigChanged();
        });
        swDoubleTap.setOnCheckedChangeListener((b, v) -> {
            if (binding) return;
            prefs.setBackDoubleTapEnabled(v);
        });
        swVibrate.setOnCheckedChangeListener((b, v) -> {
            if (binding) return;
            prefs.setVibrateEnabled(v);
            refreshLabels();
        });

        btnSwipeAction.setOnClickListener(v -> pickAction(true));
        btnHoldAction.setOnClickListener(v -> pickAction(false));
        btnPickApp.setOnClickListener(v -> pickTargetApp());
        btnShadeApps.setOnClickListener(v -> showShortcutCustomizeDialog());
        btnConsoleTheme.setOnClickListener(v -> pickConsoleTheme());
        btnConsoleKeys.setOnClickListener(v -> showConsoleKeysDialog());
        btnEdgeSettings.setOnClickListener(v -> showEdgeGestureDialog());
                btnNotifyAccess.setOnClickListener(v -> openNotificationAccess());
        btnA11y.setOnClickListener(v -> onA11yButton());
        btnShizuku.setOnClickListener(v -> onShizukuButton());

        sbHeight.setOnSeekBarChangeListener(new SeekAdapter() {
            @Override void onUser(int progress) {
                prefs.setGestureHeightDp(20 + progress);
                refreshLabels();
                onConfigChanged();
            }
        });
        sbHoldDelay.setOnSeekBarChangeListener(new SeekAdapter() {
            @Override void onUser(int progress) {
                prefs.setHoldDelayMs(250 + progress);
                refreshLabels();
                onConfigChanged();
            }
        });
        sbBackMs.setOnSeekBarChangeListener(new SeekAdapter() {
            @Override void onUser(int progress) {
                prefs.setBackLongMs(350 + progress);
                refreshLabels();
            }
        });
        sbDoubleTapMs.setOnSeekBarChangeListener(new SeekAdapter() {
            @Override void onUser(int progress) {
                prefs.setBackDoubleTapMs(180 + progress);
                refreshLabels();
            }
        });
        sbVibrate.setOnSeekBarChangeListener(new SeekAdapter() {
            @Override void onUser(int progress) {
                prefs.setVibrateStrength(20 + progress);
                refreshLabels();
            }
        });
    }

    private abstract static class SeekAdapter implements SeekBar.OnSeekBarChangeListener {
        @Override
        public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
            if (fromUser) onUser(progress);
        }

        @Override
        public void onStartTrackingTouch(SeekBar seekBar) { }

        @Override
        public void onStopTrackingTouch(SeekBar seekBar) { }

        abstract void onUser(int progress);
    }

    private void loadUiFromPrefs() {
        binding = true;
        swMaster.setChecked(prefs.masterEnabled());
        swLower.setChecked(prefs.lowerEnabled());
        swPill.setChecked(prefs.showPill());
        swBack.setChecked(prefs.backToggleEnabled());
        swRecentsMove.setChecked(prefs.recentsMoveEnabled());
        swShade.setChecked(prefs.shadeEnabled());
        swTopPill.setChecked(prefs.showTopPill());
        swDoubleTap.setChecked(prefs.backDoubleTapEnabled());
        swVibrate.setChecked(prefs.vibrateEnabled());
        swPanelStatus.setChecked(prefs.panelStatusEnabled());
        if (tvConsoleTheme != null) tvConsoleTheme.setText(consoleThemeLabel(prefs.consoleTheme()));
        sbHeight.setProgress(prefs.gestureHeightDp() - 20);
        sbHoldDelay.setProgress(prefs.holdDelayMs() - 250);
        sbBackMs.setProgress(prefs.backLongMs() - 350);
        sbDoubleTapMs.setProgress(prefs.backDoubleTapMs() - 180);
        sbVibrate.setProgress(prefs.vibrateStrength() - 20);
        binding = false;
        refreshLabels();
    }

    private void refreshLabels() {
        tvHeightValue.setText(prefs.gestureHeightDp() + " dp");
        tvHoldValue.setText(prefs.holdDelayMs() + " ms");
        tvBackValue.setText(prefs.backLongMs() + " ms");
        tvDoubleValue.setText(prefs.backDoubleTapMs() + " ms");
        tvVibrateValue.setText(prefs.vibrateStrength() + "%");
        sbVibrate.setEnabled(prefs.vibrateEnabled());
        tvVibrateValue.setAlpha(prefs.vibrateEnabled() ? 1f : 0.45f);

        btnSwipeAction.setText(Prefs.labelOf(this, prefs.swipeAction()) + "  ▾");
        btnHoldAction.setText(Prefs.labelOf(this, prefs.holdAction()) + "  ▾");

        String comp = prefs.targetComponent();
        if (comp == null || comp.isEmpty()) {
            tvPickedApp.setText("未选择");
            tvPickedApp.setTextColor(getColor(R.color.ink2));
        } else {
            String label = prefs.targetLabel().isEmpty() ? comp : prefs.targetLabel();
            tvPickedApp.setText(label + " · " + comp);
            tvPickedApp.setTextColor(getColor(R.color.ink));
        }

        boolean launchUsed = Prefs.ACT_LAUNCH.equals(prefs.swipeAction()) || Prefs.ACT_LAUNCH.equals(prefs.holdAction());
        for (int z = 0; z < Prefs.ZONE_COUNT && !launchUsed; z++) {
            launchUsed = Prefs.ACT_LAUNCH.equals(prefs.edgeSwipeAction(z))
                    || Prefs.ACT_LAUNCH.equals(prefs.edgeHoldAction(z));
        }
        btnPickApp.setAlpha(launchUsed ? 1f : 0.55f);

        tvShadeApps.setText(AppCatalog.sortLabel(prefs.sortMode()) + " · 卡片 " + Math.round(prefs.shadeCardScale() * 100f) + "%");
        refreshConsoleKeySummary();

        refreshEdgeSummary();
    }

    private void refreshEdgeSummary() {
        int n = prefs.edgeEnabledCount();
        if (n == 0) {
            tvEdgeSummary.setText("已启用 0 / 6 个区域");
            tvEdgeSummary.setTextColor(getColor(R.color.ink2));
        } else {
            tvEdgeSummary.setText("已启用 " + n + " / 6 个区域");
            tvEdgeSummary.setTextColor(getColor(R.color.green));
        }
    }

    private void onConfigChanged() {
        refreshPadStatus();
        ui.removeCallbacks(reloadRunnable);
        ui.postDelayed(reloadRunnable, 120);
    }

    // ------------------------------------------------------------------ status

    private boolean isA11yEnabled() {
        try {
            String s = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (s != null) {
                for (String part : s.split(":")) {
                    if (part.trim().startsWith("com.duo.gestures/")) return true;
                }
            }
        } catch (Throwable ignored) { }
        return GestureService.instance != null;
    }

    private void setDot(View dot, int colorRes) {
        try {
            if (dot.getBackground() instanceof GradientDrawable) {
                ((GradientDrawable) dot.getBackground().mutate()).setColor(getColor(colorRes));
            }
        } catch (Throwable ignored) { }
    }

    private void refreshStatus() {
        boolean a11y = isA11yEnabled();
        setDot(dotA11y, a11y ? R.color.green : R.color.grayDot);
        if (a11y) {
            tvA11yStatus.setText(GestureService.instance != null ? "运行中" : "启动中…");
        } else {
            tvA11yStatus.setText("未开启");
        }
        btnA11y.setText(a11y ? "设置" : "开启");

        boolean alive = ShizukuExec.isBinderAlive();
        boolean granted = alive && ShizukuExec.hasPermission();
        if (granted) {
            setDot(dotShizuku, R.color.green);
            tvShizukuStatus.setText("已授权");
            btnShizuku.setText("已授权");
            btnShizuku.setEnabled(false);
        } else if (alive) {
            setDot(dotShizuku, R.color.amber);
            tvShizukuStatus.setText("等待授权");
            btnShizuku.setText("授权");
            btnShizuku.setEnabled(true);
        } else {
            setDot(dotShizuku, R.color.grayDot);
            tvShizukuStatus.setText("服务未运行");
            btnShizuku.setText("启动");
            btnShizuku.setEnabled(true);
        }
        refreshPadStatus();
        refreshNotifyAccess();
    }

    private void refreshNotifyAccess() {
        if (tvNotifyAccess == null || btnNotifyAccess == null) return;
        boolean on = DuoNotificationListener.isEnabled(this);
        tvNotifyAccess.setText(on ? "已授权" : "未授权");
        tvNotifyAccess.setTextColor(getColor(on ? R.color.green : R.color.ink2));
        btnNotifyAccess.setText(on ? "已授权" : "去授权");
    }

    private void openNotificationAccess() {
        try {
            if (ShizukuExec.hasPermission()) {
                Bg.post(() -> ShizukuExec.exec(
                        "am start --display " + Prefs.LOWER_DISPLAY
                                + " -a android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS", 8000));
                toast("正在打开通知使用权设置…");
            } else {
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
            }
        } catch (Throwable t) {
            toast("无法打开通知使用权设置");
        }
    }

    private void refreshPadStatus() {
        boolean a11y = isA11yEnabled();
        String s;
        int color;
        if (!prefs.masterEnabled()) {
            s = "总开关已关闭";
            color = R.color.ink2;
        } else if (!prefs.lowerEnabled()) {
            s = "手势条已停用";
            color = R.color.ink2;
        } else if (!a11y) {
            s = "需开启无障碍服务";
            color = R.color.ink2;
        } else if (GestureService.instance == null) {
            s = "服务连接中…";
            color = R.color.amber;
        } else if (!ShizukuExec.hasPermission()) {
            s = "Shizuku 未授权";
            color = R.color.amber;
        } else {
            s = prefs.shadeEnabled()
                    ? "运行中：底部上滑 · 顶部下滑控制台"
                    : "运行中：底部上滑";
            color = R.color.green;
        }
        tvPadStatus.setText(s);
        tvPadStatus.setTextColor(getColor(color));
    }

    private void refreshDeviceInfo() {
        DisplayManager dm = getSystemService(DisplayManager.class);
        if (dm == null) return;
        tvUpperRes.setText(displayDesc(dm, Prefs.UPPER_DISPLAY));
        tvLowerRes.setText(displayDesc(dm, Prefs.LOWER_DISPLAY));
    }

    private String displayDesc(DisplayManager dm, int id) {
        try {
            Display d = dm.getDisplay(id);
            if (d == null) return "未检测到 display " + id;
            Display.Mode m = d.getMode();
            int w = m.getPhysicalWidth();
            int h = m.getPhysicalHeight();
            int rot = d.getRotation();
            if (rot == Surface.ROTATION_90 || rot == Surface.ROTATION_270) {
                int t = w;
                w = h;
                h = t;
            }
            return w + " × " + h + " · display " + id;
        } catch (Throwable t) {
            return "display " + id;
        }
    }

    private void toast(String msg) {
        try {
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) { }
    }

    // ------------------------------------------------------------------ buttons

    private void onA11yButton() {
        if (isA11yEnabled()) {
            openA11ySettings();
            return;
        }
        if (ShizukuExec.hasPermission()) {
            toast("正在通过 Shizuku 开启无障碍服务…");
            Bg.post(() -> {
                String ours = "com.duo.gestures/com.duo.gestures.GestureService";
                String cur = Util.safe(ShizukuExec.exec("settings get secure enabled_accessibility_services", 5000).out).trim();
                String next;
                if (cur.isEmpty() || "null".equals(cur)) next = ours;
                else if (cur.contains("com.duo.gestures/")) next = cur;
                else next = cur + ":" + ours;
                ShizukuExec.exec("settings put secure enabled_accessibility_services '" + next + "'", 5000);
                ShizukuExec.exec("settings put secure accessibility_enabled 1", 5000);
                ui.post(() -> toast("已写入无障碍设置，等待系统连接服务…"));
                ui.postDelayed(this::refreshStatus, 700);
            });
        } else {
            toast("Shizuku 未授权，请在系统无障碍设置中手动开启「双屏手势助手」");
            openA11ySettings();
        }
    }

    private void openA11ySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        } catch (Throwable t) {
            toast("无法打开无障碍设置");
        }
    }

    private void onShizukuButton() {
        if (!ShizukuExec.isBinderAlive()) {
            toast("Shizuku 服务未运行，请先在 Shizuku 应用中启动服务");
            try {
                Intent i = getPackageManager().getLaunchIntentForPackage("moe.shizuku.privileged.api");
                if (i != null) {
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                }
            } catch (Throwable ignored) { }
            ui.postDelayed(this::refreshStatus, 1500);
            return;
        }
        if (!ShizukuExec.hasPermission()) {
            toast("请在弹出的窗口中允许 Shizuku 授权");
            ShizukuExec.requestPermission();
            ui.postDelayed(this::refreshStatus, 1200);
        }
    }

    private interface ActionPicked {
        void onPicked(String action);
    }

    private static final String CAT_KEY = "__cat_key";
    private static final String CAT_TILE = "__cat_tile";
    private static final String CAT_SYS = "__cat_sys";

    private void pickAction(final boolean swipe) {
        String cur = swipe ? prefs.swipeAction() : prefs.holdAction();
        showActionPicker(swipe ? "下屏 · 上滑动作" : "下屏 · 上滑停顿动作", cur, new ActionPicked() {
            @Override public void onPicked(String action) {
                if (swipe) prefs.setSwipeAction(action);
                else prefs.setHoldAction(action);
                refreshLabels();
                onConfigChanged();
            }
        });
    }

    /** Action picker shared by the bottom gesture strip and every edge / corner zone. */
    private void showActionPicker(final String title, final String cur, final ActionPicked cb) {
        final List<String> labels = new ArrayList<>();
        final List<String> values = new ArrayList<>();
        for (String v : Prefs.ACTION_VALUES) {
            labels.add(actionDesc(v));
            values.add(v);
        }
        labels.add("按键映射…" + (cur.startsWith(Actions.PREFIX_KEY) ? "（" + Prefs.labelOf(this, cur) + "）" : ""));
        values.add(CAT_KEY);
        labels.add("磁贴开关…" + (cur.startsWith(Actions.PREFIX_TILE) ? "（" + Prefs.labelOf(this, cur) + "）" : ""));
        values.add(CAT_TILE);
        labels.add("系统开关 / 快捷选项…" + (cur.startsWith(Actions.PREFIX_SYS) ? "（" + Prefs.labelOf(this, cur) + "）" : ""));
        values.add(CAT_SYS);

        int checked = Prefs.ACTION_VALUES.length - 1;
        for (int i = 0; i < values.size(); i++) {
            String v = values.get(i);
            if (v.equals(cur)) { checked = i; break; }
            if (CAT_KEY.equals(v) && cur.startsWith(Actions.PREFIX_KEY)) { checked = i; break; }
            if (CAT_TILE.equals(v) && cur.startsWith(Actions.PREFIX_TILE)) { checked = i; break; }
            if (CAT_SYS.equals(v) && cur.startsWith(Actions.PREFIX_SYS)) { checked = i; break; }
        }
        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle(title)
                .setSingleChoiceItems(labels.toArray(new String[0]), checked, (d, which) -> {
                    String v = values.get(which);
                    d.dismiss();
                    if (CAT_KEY.equals(v)) showKeyPicker(title, cur, cb);
                    else if (CAT_TILE.equals(v)) showTilePicker(title, cur, cb);
                    else if (CAT_SYS.equals(v)) showSysPicker(title, cur, cb);
                    else cb.onPicked(v);
                })
                .setNegativeButton("取消", null)
                .create();
        dlg.show();
        if (dlg.getWindow() != null) {
            dlg.getWindow().setLayout(
                    (int) (getResources().getDisplayMetrics().widthPixels * 0.86f),
                    WindowManager.LayoutParams.WRAP_CONTENT);
        }
    }

    private void showKeyPicker(final String title, String cur, final ActionPicked cb) {
        int checked = cur.startsWith(Actions.PREFIX_KEY)
                ? Actions.keyIndex(cur.substring(Actions.PREFIX_KEY.length())) : -1;
        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle(title + " · 按键映射")
                .setSingleChoiceItems(Actions.KEY_LABELS, checked, (d, which) -> {
                    cb.onPicked(Actions.PREFIX_KEY + Actions.KEY_NAMES[which]);
                    d.dismiss();
                })
                .setNegativeButton("取消", null)
                .create();
        dlg.show();
        if (dlg.getWindow() != null) {
            dlg.getWindow().setLayout(
                    (int) (getResources().getDisplayMetrics().widthPixels * 0.86f),
                    (int) (getResources().getDisplayMetrics().heightPixels * 0.72f));
        }
    }

    private void showSysPicker(final String title, String cur, final ActionPicked cb) {
        int checked = -1;
        String curId = cur.startsWith(Actions.PREFIX_SYS) ? cur.substring(Actions.PREFIX_SYS.length()) : null;
        String[] labels = new String[Actions.SYS_DEFS.length];
        for (int i = 0; i < Actions.SYS_DEFS.length; i++) {
            Actions.SysDef d = Actions.SYS_DEFS[i];
            labels[i] = (d.toggle ? "开关 · " : "快捷 · ") + d.label + "\n" + d.desc;
            if (curId != null && curId.equals(d.id)) checked = i;
        }
        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle(title + " · 系统开关 / 快捷选项")
                .setSingleChoiceItems(labels, checked, (d, which) -> {
                    cb.onPicked(Actions.PREFIX_SYS + Actions.SYS_DEFS[which].id);
                    d.dismiss();
                })
                .setNegativeButton("取消", null)
                .create();
        dlg.show();
        if (dlg.getWindow() != null) {
            dlg.getWindow().setLayout(
                    (int) (getResources().getDisplayMetrics().widthPixels * 0.86f),
                    (int) (getResources().getDisplayMetrics().heightPixels * 0.72f));
        }
    }

    private void showTilePicker(final String title, final String cur, final ActionPicked cb) {
        Bg.post(() -> {
            final List<Actions.TileEntry> tiles = Actions.listTiles(getApplicationContext());
            ui.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (tiles.isEmpty()) {
                    toast("未发现可用的磁贴服务");
                    return;
                }
                String curComp = cur.startsWith(Actions.PREFIX_TILE)
                        ? cur.substring(Actions.PREFIX_TILE.length()) : null;
                String[] labels = new String[tiles.size()];
                int checked = -1;
                for (int i = 0; i < tiles.size(); i++) {
                    Actions.TileEntry e = tiles.get(i);
                    StringBuilder sb = new StringBuilder();
                    sb.append(e.label);
                    if (e.appLabel != null && !e.appLabel.isEmpty() && !e.appLabel.equals(e.label)) {
                        sb.append("（").append(e.appLabel).append("）");
                    }
                    sb.append("\n").append(e.inPanel ? "已在快捷设置面板中" : "需先加入快捷设置面板");
                    labels[i] = sb.toString();
                    if (curComp != null && curComp.equals(e.component)) checked = i;
                }
                AlertDialog dlg = new AlertDialog.Builder(this)
                        .setTitle(title + " · 磁贴开关")
                        .setSingleChoiceItems(labels, checked, (d, which) -> {
                            cb.onPicked(Actions.PREFIX_TILE + tiles.get(which).component);
                            d.dismiss();
                        })
                        .setNegativeButton("取消", null)
                        .create();
                dlg.show();
                if (dlg.getWindow() != null) {
                    dlg.getWindow().setLayout(
                            (int) (getResources().getDisplayMetrics().widthPixels * 0.86f),
                            (int) (getResources().getDisplayMetrics().heightPixels * 0.72f));
                }
            });
        });
    }

    private static String actionDesc(String v) {
        switch (v) {
            case Prefs.ACT_HOME:
                return "回桌面（下屏）";
            case Prefs.ACT_BACK:
                return "返回（下屏）";
            case Prefs.ACT_UPPER_EDGE:
                return "上屏边缘默认动作（上屏返回）";
            case Prefs.ACT_RECENTS:
                return "后台应用（下屏）";
            case Prefs.ACT_FOCUS:
                return "切换屏幕焦点（上屏 ⇄ 下屏）";
            case Prefs.ACT_TOGGLE:
                return "切换到另一块屏（移动当前应用）";
            case Prefs.ACT_LAUNCH:
                return "启动指定应用";
            default:
                return "原生动作（跟随系统默认）";
        }
    }

    private void pickTargetApp() {
        Bg.post(() -> {
            final List<Shell.AppEntry> apps = Shell.getLauncherApps(getApplicationContext());
            ui.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (apps.isEmpty()) {
                    toast("没有查询到可启动的应用");
                    return;
                }
                String[] labels = new String[apps.size()];
                int checked = -1;
                String cur = prefs.targetComponent();
                for (int i = 0; i < apps.size(); i++) {
                    labels[i] = apps.get(i).label;
                    if (checked < 0 && apps.get(i).component.equals(cur)) checked = i;
                }
                AlertDialog dlg = new AlertDialog.Builder(this)
                        .setTitle("选择要启动的应用")
                        .setSingleChoiceItems(labels, checked, (d, which) -> {
                            Shell.AppEntry e = apps.get(which);
                            prefs.setTargetApp(e.component, e.label);
                            refreshLabels();
                            d.dismiss();
                        })
                        .setNegativeButton("取消", null)
                        .create();
                dlg.show();
                if (dlg.getWindow() != null) {
                    dlg.getWindow().setLayout(
                            (int) (getResources().getDisplayMetrics().widthPixels * 0.86f),
                            (int) (getResources().getDisplayMetrics().heightPixels * 0.72f));
                }
            });
        });
    }

    // ------------------------------------------------------------------ edge & corner gestures

    private void showEdgeGestureDialog() {
        final ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(true);
        sv.setScrollbarFadingEnabled(false);
        final LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        int padH = Util.dp(this, 20);
        wrap.setPadding(padH, Util.dp(this, 4), padH, Util.dp(this, 8));
        sv.addView(wrap);

        TextView hint = new TextView(this);
        hint.setText("为下屏左右边缘的上 / 中 / 下三段区域分别设置「内滑」与「内滑停顿」动作。动作为空或「原生动作」时使用系统默认行为；开启任意区域后会关闭下屏系统边缘返回，上屏不受影响。");
        hint.setTextSize(12);
        hint.setTextColor(getColor(R.color.ink2));
        hint.setLineSpacing(0f, 1.15f);
        wrap.addView(hint, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // --- hot zone sizing ---
        addEdgeSlider(wrap, "边缘宽度", "dp", prefs.edgeWidthDp(), 8, 32, new IntSetter() {
            @Override public void set(int v) { prefs.setEdgeWidthDp(v); onConfigChanged(); }
        });
        addEdgeSlider(wrap, "角落热区长度", "dp", prefs.cornerLengthDp(), 60, 160, new IntSetter() {
            @Override public void set(int v) { prefs.setCornerLengthDp(v); onConfigChanged(); }
        });

        Switch swPill = new Switch(this);
        swPill.setText("显示边缘提示条");
        swPill.setTextColor(getColor(R.color.ink));
        swPill.setTextSize(14f);
        swPill.setChecked(prefs.showEdgePill());
        swPill.setOnCheckedChangeListener((b, v) -> {
            prefs.setShowEdgePill(v);
            onConfigChanged();
        });
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        plp.topMargin = Util.dp(this, 6);
        wrap.addView(swPill, plp);

        // --- one block per zone ---
        for (int z = 0; z < Prefs.ZONE_COUNT; z++) {
            final int zone = z;
            View divider = new View(this);
            divider.setBackgroundColor(getColor(R.color.stroke));
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Util.dp(this, 1));
            dlp.topMargin = Util.dp(this, 12);
            dlp.bottomMargin = Util.dp(this, 8);
            wrap.addView(divider, dlp);

            LinearLayout head = new LinearLayout(this);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout titles = new LinearLayout(this);
            titles.setOrientation(LinearLayout.VERTICAL);
            TextView title = new TextView(this);
            title.setText(Prefs.ZONE_NAMES[zone]);
            title.setTextSize(14.5f);
            title.setTextColor(getColor(R.color.ink));
            title.setTypeface(null, android.graphics.Typeface.BOLD);
            TextView sub = new TextView(this);
            sub.setText(Prefs.ZONE_HINTS[zone]);
            sub.setTextSize(11.5f);
            sub.setTextColor(getColor(R.color.ink2));
            titles.addView(title);
            titles.addView(sub);
            head.addView(titles, new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            final Switch sw = new Switch(this);
            sw.setChecked(prefs.edgeEnabled(zone));
            head.addView(sw);
            wrap.addView(head);

            LinearLayout btnRow = new LinearLayout(this);
            btnRow.setOrientation(LinearLayout.HORIZONTAL);
            final Button bSwipe = edgeActionButton(zone, true);
            final Button bHold = edgeActionButton(zone, false);
            LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            lp1.topMargin = Util.dp(this, 6);
            lp1.setMarginEnd(Util.dp(this, 5));
            btnRow.addView(bSwipe, lp1);
            LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            lp2.topMargin = Util.dp(this, 6);
            btnRow.addView(bHold, lp2);
            wrap.addView(btnRow);

            sw.setOnCheckedChangeListener((b, v) -> {
                prefs.setEdgeEnabled(zone, v);
                bSwipe.setText(edgeActionText(true, prefs.edgeSwipeAction(zone)));
                bHold.setText(edgeActionText(false, prefs.edgeHoldAction(zone)));
                refreshEdgeSummary();
                onConfigChanged();
            });
        }

        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("边缘与角落手势")
                .setView(sv)
                .setPositiveButton("完成", null)
                .create();
        dlg.show();
        if (dlg.getWindow() != null) {
            dlg.getWindow().setLayout(
                    (int) (getResources().getDisplayMetrics().widthPixels * 0.88f),
                    (int) (getResources().getDisplayMetrics().heightPixels * 0.78f));
        }
    }

    private interface IntSetter {
        void set(int v);
    }

    private void addEdgeSlider(LinearLayout parent, String label, String unit, int value,
                               final int min, final int max, final IntSetter setter) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = Util.dp(this, 10);
        parent.addView(row, rlp);

        TextView name = new TextView(this);
        name.setText(label);
        name.setTextColor(getColor(R.color.ink));
        name.setTextSize(14f);
        row.addView(name, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        final TextView val = new TextView(this);
        val.setText(value + " " + unit);
        val.setTextColor(getColor(R.color.chipText));
        val.setTextSize(13f);
        val.setTypeface(null, android.graphics.Typeface.BOLD);
        row.addView(val);

        SeekBar sb = new SeekBar(this);
        sb.setMax(max - min);
        sb.setProgress(Math.max(0, Math.min(max - min, value - min)));
        sb.setOnSeekBarChangeListener(new SeekAdapter() {
            @Override void onUser(int progress) {
                int v = min + progress;
                val.setText(v + " " + unit);
                setter.set(v);
            }
        });
        parent.addView(sb, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    private String edgeActionText(boolean swipe, String action) {
        return (swipe ? "内滑：" : "停顿：") + Prefs.labelOf(this, action) + " ▾";
    }

    private Button edgeActionButton(final int zone, final boolean swipe) {
        final Button b = new Button(this);
        b.setText(edgeActionText(swipe, swipe ? prefs.edgeSwipeAction(zone) : prefs.edgeHoldAction(zone)));
        b.setTextSize(12.5f);
        b.setAllCaps(false);
        b.setSingleLine(true);
        b.setEllipsize(TextUtils.TruncateAt.END);
        b.setTextColor(getColor(R.color.chipText));
        b.setBackgroundResource(R.drawable.bg_btn_outline);
        int ph = Util.dp(this, 8);
        int pv = Util.dp(this, 7);
        b.setPadding(ph, pv, ph, pv);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setOnClickListener(v -> pickEdgeAction(zone, swipe, b));
        return b;
    }

    private void pickEdgeAction(final int zone, final boolean swipe, final Button btn) {
        String cur = swipe ? prefs.edgeSwipeAction(zone) : prefs.edgeHoldAction(zone);
        showActionPicker(Prefs.ZONE_NAMES[zone] + (swipe ? " · 内滑动作" : " · 内滑停顿动作"), cur, new ActionPicked() {
            @Override public void onPicked(String action) {
                if (swipe) prefs.setEdgeSwipeAction(zone, action);
                else prefs.setEdgeHoldAction(zone, action);
                btn.setText(edgeActionText(swipe, action));
                refreshEdgeSummary();
                onConfigChanged();
            }
        });
    }

    // ------------------------------------------------------------------ pull-down console hotkeys

    private static final int CAPTURE_KEY = -1;

    private void refreshConsoleKeySummary() {
        if (tvConsoleKeys == null) return;
        List<int[]> bs = prefs.consoleBindings();
        if (bs.isEmpty()) {
            tvConsoleKeys.setText("未设置");
            tvConsoleKeys.setTextColor(getColor(R.color.ink2));
            return;
        }
        List<String> parts = new ArrayList<>();
        for (int[] b : bs) {
            parts.add(Prefs.consoleModeLabel(b[1]) + " " + Prefs.consoleKeyLabel(b[0]));
        }
        tvConsoleKeys.setText(TextUtils.join(" · ", parts));
        tvConsoleKeys.setTextColor(getColor(R.color.green));
    }

    private void commitConsoleBindings(List<int[]> bindings) {
        prefs.setConsoleBindings(bindings);
        refreshConsoleKeySummary();
        onConfigChanged();
    }

    /** Add / edit several bindings at once: e.g. "长按 Select" and "短按两次 Start". */
    private void showConsoleKeysDialog() {
        final List<int[]> bindings = new ArrayList<>();
        for (int[] b : prefs.consoleBindings()) bindings.add(new int[]{b[0], b[1]});

        final ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(true);
        sv.setScrollbarFadingEnabled(false);
        final LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        int padH = Util.dp(this, 20);
        wrap.setPadding(padH, Util.dp(this, 4), padH, Util.dp(this, 8));
        sv.addView(wrap);

        TextView hint = new TextView(this);
        hint.setText("设置实体按键快捷开合控制台。可添加多组，每个按键只绑定一种触发方式；「短按」绑定会独占该键，「长按」或「短按两次」下未触发的普通短按仍会传给前台应用。");
        hint.setTextSize(12);
        hint.setTextColor(getColor(R.color.ink2));
        hint.setLineSpacing(0f, 1.15f);
        wrap.addView(hint, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        final LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams listLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        listLp.topMargin = Util.dp(this, 8);
        wrap.addView(list, listLp);

        final Runnable[] rebuild = new Runnable[1];
        rebuild[0] = () -> {
            list.removeAllViews();
            if (bindings.isEmpty()) {
                TextView empty = new TextView(MainActivity.this);
                empty.setText("尚未设置快捷键");
                empty.setTextSize(13);
                empty.setTextColor(getColor(R.color.ink2));
                int pv = Util.dp(MainActivity.this, 12);
                empty.setPadding(0, pv, 0, pv);
                list.addView(empty);
                return;
            }
            for (int i = 0; i < bindings.size(); i++) {
                final int idx = i;
                final int[] b = bindings.get(i);
                LinearLayout row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setMinimumHeight(Util.dp(MainActivity.this, 44));

                TextView name = new TextView(MainActivity.this);
                name.setText(Prefs.consoleModeLabel(b[1]) + " " + Prefs.consoleKeyLabel(b[0])
                        + "  ·  " + (b[0] < 100 ? "" : "keycode ") + b[0]);
                name.setTextSize(14f);
                name.setTextColor(getColor(R.color.ink));
                name.setSingleLine(true);
                name.setEllipsize(TextUtils.TruncateAt.END);
                row.addView(name, new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

                TextView del = new TextView(MainActivity.this);
                del.setText("✕");
                del.setTextSize(16);
                del.setGravity(Gravity.CENTER);
                del.setTextColor(getColor(R.color.chipText));
                del.setLayoutParams(new LinearLayout.LayoutParams(
                        Util.dp(MainActivity.this, 40), Util.dp(MainActivity.this, 40)));
                TypedValue out = new TypedValue();
                if (getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, out, true)) {
                    del.setBackgroundResource(out.resourceId);
                }
                del.setClickable(true);
                del.setOnClickListener(v -> {
                    bindings.remove(idx);
                    commitConsoleBindings(bindings);
                    rebuild[0].run();
                });
                row.addView(del);
                list.addView(row);
            }
        };
        rebuild[0].run();

        Button add = new Button(this);
        add.setText("＋ 添加快捷键");
        add.setTextSize(13f);
        add.setAllCaps(false);
        add.setTextColor(getColor(R.color.chipText));
        add.setBackgroundResource(R.drawable.bg_btn_outline);
        add.setOnClickListener(v -> showConsoleTriggerPicker(bindings, rebuild[0]));
        LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        addLp.topMargin = Util.dp(this, 6);
        wrap.addView(add, addLp);

        addEdgeSlider(wrap, "长按时长", "ms", prefs.consoleLongMs(), 300, 1200, new IntSetter() {
            @Override public void set(int v) { prefs.setConsoleLongMs(v); onConfigChanged(); }
        });
        addEdgeSlider(wrap, "短按两次间隔", "ms", prefs.consoleDoubleMs(), 180, 600, new IntSetter() {
            @Override public void set(int v) { prefs.setConsoleDoubleMs(v); onConfigChanged(); }
        });

        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("按键快捷打开控制台")
                .setView(sv)
                .setPositiveButton("完成", (d, w) -> {
                    commitConsoleBindings(bindings);
                    refreshLabels();
                })
                .create();
        dlg.show();
        if (dlg.getWindow() != null) {
            dlg.getWindow().setLayout(
                    (int) (getResources().getDisplayMetrics().widthPixels * 0.88f),
                    (int) (getResources().getDisplayMetrics().heightPixels * 0.8f));
        }
    }

    private void showConsoleTriggerPicker(final List<int[]> bindings, final Runnable rebuild) {
        String[] labels = {"短按", "长按", "短按两次"};
        new AlertDialog.Builder(this)
                .setTitle("选择触发方式")
                .setSingleChoiceItems(labels, -1, (d, which) -> {
                    d.dismiss();
                    showConsoleKeyPicker(Prefs.TRIG_VALUES[which], bindings, rebuild);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showConsoleKeyPicker(final int mode, final List<int[]> bindings,
                                      final Runnable rebuild) {
        final List<String> labels = new ArrayList<>();
        final List<Integer> codes = new ArrayList<>();
        for (int i = 0; i < Prefs.CONSOLE_KEY_CODES.length; i++) {
            labels.add(Prefs.CONSOLE_KEY_LABELS[i]);
            codes.add(Prefs.CONSOLE_KEY_CODES[i]);
        }
        labels.add("按下按键捕获…");
        codes.add(CAPTURE_KEY);

        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle(Prefs.consoleModeLabel(mode) + " · 选择按键")
                .setSingleChoiceItems(labels.toArray(new String[0]), -1, (d, which) -> {
                    d.dismiss();
                    int code = codes.get(which);
                    if (code == CAPTURE_KEY) {
                        showConsoleKeyCapture(mode, bindings, rebuild);
                    } else {
                        addConsoleBinding(code, mode, bindings, rebuild);
                    }
                })
                .setNegativeButton("取消", null)
                .create();
        dlg.show();
        if (dlg.getWindow() != null) {
            dlg.getWindow().setLayout(
                    (int) (getResources().getDisplayMetrics().widthPixels * 0.86f),
                    (int) (getResources().getDisplayMetrics().heightPixels * 0.72f));
        }
    }

    private void showConsoleKeyCapture(final int mode, final List<int[]> bindings,
                                        final Runnable rebuild) {
        TextView tv = new TextView(this);
        tv.setText("请按下要绑定的按键…\n\n不支持电源、音量、返回、主页、最近任务与方向键");
        tv.setTextSize(15f);
        tv.setTextColor(getColor(R.color.ink));
        tv.setGravity(Gravity.CENTER);
        int pv = Util.dp(this, 28);
        tv.setPadding(pv, pv, pv, pv);
        final AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("捕获按键")
                .setView(tv)
                .setNegativeButton("取消", null)
                .create();
        GestureService.capturingConsoleKey = true;
        dlg.setOnDismissListener(d -> GestureService.capturingConsoleKey = false);
        dlg.setOnKeyListener((dialog, keyCode, event) -> {
            if (keyCode == KeyEvent.KEYCODE_BACK) return false; // let BACK cancel the dialog
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0
                    && Prefs.isConsoleKeyAllowed(keyCode)) {
                dialog.dismiss();
                addConsoleBinding(keyCode, mode, bindings, rebuild);
            }
            return true;
        });
        dlg.show();
    }

    private void addConsoleBinding(int code, int mode, List<int[]> bindings, Runnable rebuild) {
        boolean replaced = false;
        for (int[] b : bindings) {
            if (b[0] == code) { b[1] = mode; replaced = true; break; }
        }
        if (!replaced) bindings.add(new int[]{code, mode});
        commitConsoleBindings(bindings);
        rebuild.run();
    }

    // ------------------------------------------------------------------ pull-down panel app shortcuts

    /** Sort order + custom arrangement for all apps shown in the pull-down panel. */
    private void showShortcutCustomizeDialog() {
        final List<AppCatalog.Item> items = AppCatalog.load(this, prefs);
        final List<String> order = new ArrayList<>();
        final java.util.Map<String, String> names = new java.util.HashMap<>();
        for (AppCatalog.Item it : items) {
            order.add(it.component);
            names.put(it.component, it.label);
        }

        final LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        int padH = Util.dp(this, 20);
        wrap.setPadding(padH, Util.dp(this, 4), padH, 0);

        TextView hint = new TextView(this);
        hint.setText("选择排序方式；选「自定义顺序」后，可在控制台长按拖动图标，或点下方 ↑ ↓ 调整顺序。");
        hint.setTextSize(12);
        hint.setTextColor(getColor(R.color.ink2));
        hint.setLineSpacing(0f, 1.15f);
        wrap.addView(hint, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        final LinearLayout sortRow = new LinearLayout(this);
        sortRow.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams sortLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sortLp.topMargin = Util.dp(this, 8);
        wrap.addView(sortRow, sortLp);

        final Runnable[] refreshSort = new Runnable[1];
        final Runnable[] rebuild = new Runnable[1];
        refreshSort[0] = () -> {
            sortRow.removeAllViews();
            final int perRow = 4;
            int n = AppCatalog.SORT_VALUES.length;
            for (int start = 0; start < n; start += perRow) {
                LinearLayout line = new LinearLayout(this);
                line.setOrientation(LinearLayout.HORIZONTAL);
                line.setGravity(Gravity.CENTER_VERTICAL);
                for (int i = start; i < Math.min(start + perRow, n); i++) {
                    final String mode = AppCatalog.SORT_VALUES[i];
                    boolean on = mode.equals(prefs.sortMode());
                    TextView tv = new TextView(this);
                    tv.setText(AppCatalog.SORT_LABELS[i]);
                    tv.setTextSize(11f);
                    tv.setGravity(Gravity.CENTER);
                    tv.setTextColor(on ? getColor(R.color.chipText) : getColor(R.color.ink2));
                    GradientDrawable bg = new GradientDrawable();
                    bg.setCornerRadius(Util.dp(this, 12));
                    bg.setColor(on ? 0x339DB8FF : 0x14FFFFFF);
                    tv.setBackground(bg);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                            0, Util.dp(this, 32), 1f);
                    lp.setMarginStart(Util.dp(this, 3));
                    lp.setMarginEnd(Util.dp(this, 3));
                    tv.setClickable(true);
                    tv.setOnClickListener(v -> {
                        if (AppCatalog.SORT_CUSTOM.equals(mode)
                                && (!prefs.customOrder().containsAll(order)
                                || prefs.customOrder().size() != order.size())) {
                            prefs.setCustomOrder(order);
                        }
                        prefs.setSortMode(mode);
                        refreshSort[0].run();
                    });
                    line.addView(tv, lp);
                }
                LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                if (start > 0) llp.topMargin = Util.dp(this, 4);
                sortRow.addView(line, llp);
            }
        };
        refreshSort[0].run();

        final ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(true);
        sv.setScrollbarFadingEnabled(false);
        final LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, 0, Util.dp(this, 4), Util.dp(this, 4));
        sv.addView(list);
        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Util.dp(this, 190));
        svLp.topMargin = Util.dp(this, 8);
        wrap.addView(sv, svLp);

        rebuild[0] = () -> {
            list.removeAllViews();
            if (order.isEmpty()) {
                TextView empty = new TextView(MainActivity.this);
                empty.setText("没有查询到可启动的应用");
                empty.setTextSize(13);
                empty.setTextColor(getColor(R.color.ink2));
                int pv = Util.dp(MainActivity.this, 16);
                empty.setPadding(0, pv, 0, pv);
                list.addView(empty);
            }
            for (int i = 0; i < order.size(); i++) {
                final String comp = order.get(i);
                final int idx = i;
                LinearLayout row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setMinimumHeight(Util.dp(MainActivity.this, 48));

                row.addView(styledAppIcon(comp, names.get(comp), 34));

                TextView name = new TextView(MainActivity.this);
                name.setText(names.get(comp) == null ? comp : names.get(comp));
                name.setTextSize(14.5f);
                name.setTextColor(getColor(R.color.ink));
                name.setSingleLine(true);
                name.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                nlp.setMarginStart(Util.dp(MainActivity.this, 10));
                nlp.setMarginEnd(Util.dp(MainActivity.this, 4));
                row.addView(name, nlp);

                TextView up = tileArrow("↑", idx > 0);
                up.setOnClickListener(v -> {
                    if (idx > 0) {
                        Collections.swap(order, idx, idx - 1);
                        prefs.setCustomOrder(order);
                        prefs.setSortMode(AppCatalog.SORT_CUSTOM);
                        refreshSort[0].run();
                        rebuild[0].run();
                    }
                });
                row.addView(up);

                TextView down = tileArrow("↓", idx < order.size() - 1);
                down.setOnClickListener(v -> {
                    if (idx < order.size() - 1) {
                        Collections.swap(order, idx, idx + 1);
                        prefs.setCustomOrder(order);
                        prefs.setSortMode(AppCatalog.SORT_CUSTOM);
                        refreshSort[0].run();
                        rebuild[0].run();
                    }
                });
                row.addView(down);
                list.addView(row);
            }
        };
        rebuild[0].run();

        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("应用排序（共 " + order.size() + " 个）")
                .setView(wrap)
                .setPositiveButton("完成", (d, w) -> refreshLabels())
                .create();
        dlg.show();
        if (dlg.getWindow() != null) {
            dlg.getWindow().setLayout(
                    (int) (getResources().getDisplayMetrics().widthPixels * 0.86f),
                    WindowManager.LayoutParams.WRAP_CONTENT);
        }
    }

    /** 与面板快捷卡片同款配色的小图标：圆角彩色底 + 应用图标。 */
    private View styledAppIcon(String comp, String label, int sizeDp) {
        int sz = Util.dp(this, sizeDp);
        FrameLayout box = new FrameLayout(this);
        String pkg = comp.contains("/") ? comp.substring(0, comp.indexOf('/')) : comp;
        Drawable d = null;
        try {
            ComponentName cn = ComponentName.unflattenFromString(comp);
            if (cn != null) d = getPackageManager().getActivityIcon(cn);
        } catch (Throwable ignored) { }
        if (d == null) {
            try {
                d = getPackageManager().getApplicationIcon(pkg);
            } catch (Throwable ignored) { }
        }
        Bitmap bmp = IconStyle.renderIcon(d, 96);
        int color = IconStyle.tileColor(d, bmp, label, pkg);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(sz * 0.28f);
        box.setBackground(bg);
        int pad = Math.round(sz * 0.18f);
        ImageView iv = new ImageView(this);
        iv.setImageBitmap(bmp);
        FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
        ilp.setMargins(pad, pad, pad, pad);
        box.addView(iv, ilp);
        box.setLayoutParams(new LinearLayout.LayoutParams(sz, sz));
        return box;
    }

    private void moveShortcut(String comp, int dir) {
        List<String> list = prefs.shortcuts();
        int i = list.indexOf(comp);
        int j = i + dir;
        if (i < 0 || j < 0 || j >= list.size()) return;
        Collections.swap(list, i, j);
        prefs.setShortcuts(list);
    }

    private String shortcutLabel(String comp) {
        try {
            ComponentName cn = ComponentName.unflattenFromString(comp);
            if (cn != null) {
                CharSequence cs = getPackageManager().getActivityInfo(cn, 0).loadLabel(getPackageManager());
                if (!TextUtils.isEmpty(cs)) return cs.toString();
            }
        } catch (Throwable ignored) { }
        try {
            String pkg = comp.contains("/") ? comp.substring(0, comp.indexOf('/')) : comp;
            return String.valueOf(getPackageManager().getApplicationLabel(
                    getPackageManager().getApplicationInfo(pkg, 0)));
        } catch (Throwable ignored) { }
        return comp;
    }

    private TextView tileArrow(String glyph, boolean enabled) {
        TextView tv = new TextView(this);
        tv.setText(glyph);
        tv.setTextSize(17);
        tv.setGravity(Gravity.CENTER);
        tv.setTextColor(getColor(enabled ? R.color.chipText : R.color.grayDot));
        tv.setAlpha(enabled ? 1f : 0.4f);
        tv.setEnabled(enabled);
        int s = Util.dp(this, 34);
        tv.setLayoutParams(new LinearLayout.LayoutParams(s, s));
        TypedValue out = new TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, out, true)) {
            tv.setBackgroundResource(out.resourceId);
        }
        return tv;
    }
}
