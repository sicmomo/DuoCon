package com.duo.gestures;

import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Display;
import android.view.Gravity;
import android.view.Surface;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.materialswitch.MaterialSwitch;

import java.util.Collections;
import java.util.List;

public class MainActivity extends AppCompatActivity {

    private Prefs prefs;
    private boolean binding = false;

    private View dotA11y, dotShizuku;
    private TextView tvA11yStatus, tvShizukuStatus, tvPadStatus, tvUpperRes, tvLowerRes;
    private TextView tvHeightValue, tvHoldValue, tvBackValue, tvDoubleValue, tvPickedApp, tvLog, tvShadeTiles;
    private MaterialButton btnA11y, btnShizuku, btnSwipeAction, btnHoldAction, btnPickApp, btnClearLog, btnShadeTiles;
    private MaterialSwitch swMaster, swLower, swPill, swBack, swRecentsMove, swShade, swTopPill, swDoubleTap;
    private SeekBar sbHeight, sbHoldDelay, sbBackMs, sbDoubleTapMs;
    private ScrollView scrollLog;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable logListener = () -> ui.post(this::refreshLog);
    private final ShizukuExec.Listener shizukuListener = () -> ui.post(this::refreshStatus);
    private final Runnable reloadRunnable = () -> GestureService.reloadConfig();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LogBus.init(this);
        ShizukuExec.init();
        prefs = new Prefs(this);
        setContentView(R.layout.activity_main);
        bindViews();
        wireListeners();
        loadUiFromPrefs();
        refreshDeviceInfo();
    }

    @Override
    protected void onStart() {
        super.onStart();
        LogBus.addListener(logListener);
        ShizukuExec.addListener(shizukuListener);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus();
        refreshLog();
    }

    @Override
    protected void onStop() {
        super.onStop();
        LogBus.removeListener(logListener);
        ShizukuExec.removeListener(shizukuListener);
        ui.removeCallbacks(reloadRunnable);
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
        tvShadeTiles = findViewById(R.id.tvShadeTiles);
        tvLog = findViewById(R.id.tvLog);
        btnA11y = findViewById(R.id.btnA11y);
        btnShizuku = findViewById(R.id.btnShizuku);
        btnSwipeAction = findViewById(R.id.btnSwipeAction);
        btnHoldAction = findViewById(R.id.btnHoldAction);
        btnPickApp = findViewById(R.id.btnPickApp);
        btnClearLog = findViewById(R.id.btnClearLog);
        btnShadeTiles = findViewById(R.id.btnShadeTiles);
        swMaster = findViewById(R.id.swMaster);
        swLower = findViewById(R.id.swLower);
        swPill = findViewById(R.id.swPill);
        swBack = findViewById(R.id.swBack);
        swRecentsMove = findViewById(R.id.swRecentsMove);
        swShade = findViewById(R.id.swShade);
        swTopPill = findViewById(R.id.swTopPill);
        swDoubleTap = findViewById(R.id.swDoubleTap);
        sbHeight = findViewById(R.id.sbHeight);
        sbHoldDelay = findViewById(R.id.sbHoldDelay);
        sbBackMs = findViewById(R.id.sbBackMs);
        sbDoubleTapMs = findViewById(R.id.sbDoubleTapMs);
        scrollLog = findViewById(R.id.scrollLog);
    }

    private void wireListeners() {
        swMaster.setOnCheckedChangeListener((b, v) -> { if (binding) return; prefs.setMasterEnabled(v); onConfigChanged(); });
        swLower.setOnCheckedChangeListener((b, v) -> { if (binding) return; prefs.setLowerEnabled(v); onConfigChanged(); });
        swPill.setOnCheckedChangeListener((b, v) -> { if (binding) return; prefs.setShowPill(v); onConfigChanged(); });
        swBack.setOnCheckedChangeListener((b, v) -> { if (binding) return; prefs.setBackToggleEnabled(v); refreshPadStatus(); });
        swRecentsMove.setOnCheckedChangeListener((b, v) -> {
            if (binding) return;
            prefs.setRecentsMoveEnabled(v);
            LogBus.add(v ? "最近任务：已开启「移到上屏/下屏」按钮" : "最近任务：已隐藏「移到上屏/下屏」按钮");
        });
        swShade.setOnCheckedChangeListener((b, v) -> {
            if (binding) return;
            prefs.setShadeEnabled(v);
            LogBus.add(v ? "下屏下拉菜单：已开启" : "下屏下拉菜单：已关闭");
            onConfigChanged();
        });
        swTopPill.setOnCheckedChangeListener((b, v) -> {
            if (binding) return;
            prefs.setShowTopPill(v);
            onConfigChanged();
        });
        swDoubleTap.setOnCheckedChangeListener((b, v) -> {
            if (binding) return;
            prefs.setBackDoubleTapEnabled(v);
            LogBus.add(v ? "返回键：已开启双击切换屏幕焦点" : "返回键：已关闭双击切换屏幕焦点");
        });

        btnSwipeAction.setOnClickListener(v -> pickAction(true));
        btnHoldAction.setOnClickListener(v -> pickAction(false));
        btnPickApp.setOnClickListener(v -> pickTargetApp());
        btnShadeTiles.setOnClickListener(v -> showTileCustomizeDialog());
        btnClearLog.setOnClickListener(v -> LogBus.clear());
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
        sbHeight.setProgress(prefs.gestureHeightDp() - 20);
        sbHoldDelay.setProgress(prefs.holdDelayMs() - 250);
        sbBackMs.setProgress(prefs.backLongMs() - 350);
        sbDoubleTapMs.setProgress(prefs.backDoubleTapMs() - 180);
        binding = false;
        refreshLabels();
    }

    private void refreshLabels() {
        tvHeightValue.setText(prefs.gestureHeightDp() + " dp");
        tvHoldValue.setText(prefs.holdDelayMs() + " ms");
        tvBackValue.setText(prefs.backLongMs() + " ms");
        tvDoubleValue.setText(prefs.backDoubleTapMs() + " ms");

        btnSwipeAction.setText(Prefs.labelOf(prefs.swipeAction()) + "  ▾");
        btnHoldAction.setText(Prefs.labelOf(prefs.holdAction()) + "  ▾");

        String comp = prefs.targetComponent();
        if (comp == null || comp.isEmpty()) {
            tvPickedApp.setText("未选择（动作为“启动指定应用”时生效）");
            tvPickedApp.setTextColor(getColor(R.color.ink2));
        } else {
            String label = prefs.targetLabel().isEmpty() ? comp : prefs.targetLabel();
            tvPickedApp.setText(label + " · " + comp);
            tvPickedApp.setTextColor(getColor(R.color.ink));
        }

        boolean launchUsed = Prefs.ACT_LAUNCH.equals(prefs.swipeAction()) || Prefs.ACT_LAUNCH.equals(prefs.holdAction());
        btnPickApp.setAlpha(launchUsed ? 1f : 0.55f);

        int tileCount = prefs.enabledTiles().size();
        int tileTotal = Shell.ALL_TILE_IDS.length;
        if (tileCount == 0) {
            tvShadeTiles.setText("已全部隐藏 · 面板只保留亮度与通知");
        } else {
            tvShadeTiles.setText("已启用 " + tileCount + "/" + tileTotal + " 项 · 每行 4 个");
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
            tvA11yStatus.setText(GestureService.instance != null ? "已开启 · 服务运行中" : "已开启 · 服务启动中…");
        } else {
            tvA11yStatus.setText("未开启，下屏手势条与返回键长按尚未生效");
        }
        btnA11y.setText(a11y ? "设置" : "开启");

        boolean alive = ShizukuExec.isBinderAlive();
        boolean granted = alive && ShizukuExec.hasPermission();
        if (granted) {
            setDot(dotShizuku, R.color.green);
            tvShizukuStatus.setText("已授权 · 可执行跨屏指令");
            btnShizuku.setText("已授权");
            btnShizuku.setEnabled(false);
        } else if (alive) {
            setDot(dotShizuku, R.color.amber);
            tvShizukuStatus.setText("服务运行中 · 等待授权");
            btnShizuku.setText("授权");
            btnShizuku.setEnabled(true);
        } else {
            setDot(dotShizuku, R.color.grayDot);
            tvShizukuStatus.setText("未运行 · 请先启动 Shizuku 服务");
            btnShizuku.setText("启动");
            btnShizuku.setEnabled(true);
        }
        refreshPadStatus();
    }

    private void refreshPadStatus() {
        boolean a11y = isA11yEnabled();
        String s;
        int color;
        if (!prefs.masterEnabled()) {
            s = "总开关已关闭";
            color = R.color.ink2;
        } else if (!prefs.lowerEnabled()) {
            s = "下屏手势条已停用";
            color = R.color.ink2;
        } else if (!a11y) {
            s = "等待开启无障碍服务";
            color = R.color.ink2;
        } else if (GestureService.instance == null) {
            s = "无障碍已开启，服务连接中…";
            color = R.color.amber;
        } else if (!ShizukuExec.hasPermission()) {
            s = "手势条运行中，Shizuku 未授权时手势动作无法执行";
            color = R.color.amber;
        } else {
            s = prefs.shadeEnabled()
                    ? "手势条运行中：下屏底部上滑，顶部下滑打开下拉菜单"
                    : "手势条运行中：在下屏底部上滑即可使用";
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

    private void refreshLog() {
        String s = LogBus.dump();
        tvLog.setText(s.isEmpty() ? "暂无日志" : s);
        scrollLog.post(() -> scrollLog.fullScroll(View.FOCUS_DOWN));
    }

    // ------------------------------------------------------------------ buttons

    private void onA11yButton() {
        if (isA11yEnabled()) {
            openA11ySettings();
            return;
        }
        if (ShizukuExec.hasPermission()) {
            LogBus.add("正在通过 Shizuku 开启无障碍服务…");
            Bg.post(() -> {
                String ours = "com.duo.gestures/com.duo.gestures.GestureService";
                String cur = Util.safe(ShizukuExec.exec("settings get secure enabled_accessibility_services", 5000).out).trim();
                String next;
                if (cur.isEmpty() || "null".equals(cur)) next = ours;
                else if (cur.contains("com.duo.gestures/")) next = cur;
                else next = cur + ":" + ours;
                ShizukuExec.exec("settings put secure enabled_accessibility_services '" + next + "'", 5000);
                ShizukuExec.exec("settings put secure accessibility_enabled 1", 5000);
                LogBus.add("已写入无障碍设置，等待系统连接服务…");
                ui.postDelayed(this::refreshStatus, 700);
            });
        } else {
            LogBus.add("Shizuku 未授权，打开系统无障碍设置手动开启「双屏手势」");
            openA11ySettings();
        }
    }

    private void openA11ySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        } catch (Throwable t) {
            LogBus.add("无法打开无障碍设置：" + t.getClass().getSimpleName());
        }
    }

    private void onShizukuButton() {
        if (!ShizukuExec.isBinderAlive()) {
            LogBus.add("Shizuku 服务未运行：请打开 Shizuku 应用并通过无线调试/ADB 启动服务");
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
            LogBus.add("请求 Shizuku 授权，请在弹出的窗口中允许…");
            ShizukuExec.requestPermission();
            ui.postDelayed(this::refreshStatus, 1200);
        }
    }

    private void pickAction(final boolean swipe) {
        String cur = swipe ? prefs.swipeAction() : prefs.holdAction();
        int checked = Prefs.indexOf(cur);
        String[] labels = new String[Prefs.ACTION_VALUES.length];
        for (int i = 0; i < labels.length; i++) labels[i] = actionDesc(Prefs.ACTION_VALUES[i]);
        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle(swipe ? "下屏 · 上滑动作" : "下屏 · 上滑停顿动作")
                .setSingleChoiceItems(labels, checked, (d, which) -> {
                    if (swipe) prefs.setSwipeAction(Prefs.ACTION_VALUES[which]);
                    else prefs.setHoldAction(Prefs.ACTION_VALUES[which]);
                    refreshLabels();
                    onConfigChanged();
                    d.dismiss();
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

    private static String actionDesc(String v) {
        switch (v) {
            case Prefs.ACT_HOME:
                return "回桌面（回到下屏桌面）";
            case Prefs.ACT_BACK:
                return "返回（下屏返回上一级）";
            case Prefs.ACT_RECENTS:
                return "最近任务（在下屏弹出任务卡片）";
            case Prefs.ACT_TOGGLE:
                return "切换到另一块屏（当前应用移到上屏）";
            case Prefs.ACT_LAUNCH:
                return "启动指定应用（在下屏打开所选 App）";
            default:
                return "无操作";
        }
    }

    private void pickTargetApp() {
        Bg.post(() -> {
            final List<Shell.AppEntry> apps = Shell.getLauncherApps(getApplicationContext());
            ui.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (apps.isEmpty()) {
                    LogBus.add("没有查询到可启动的应用");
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

    // ------------------------------------------------------------------ pull-down panel tiles

    private void showTileCustomizeDialog() {
        final LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        int padH = Util.dp(this, 20);
        wrap.setPadding(padH, Util.dp(this, 4), padH, 0);

        TextView hint = new TextView(this);
        hint.setText("打开要在面板中显示的磁贴，用 ↑ ↓ 调整顺序；面板每行显示 4 项。");
        hint.setTextSize(12);
        hint.setTextColor(getColor(R.color.ink2));
        hint.setLineSpacing(0f, 1.15f);
        wrap.addView(hint, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        final ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(true);
        sv.setScrollbarFadingEnabled(false);
        final LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, 0, Util.dp(this, 4), Util.dp(this, 4));
        sv.addView(list);
        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Util.dp(this, 250));
        svLp.topMargin = Util.dp(this, 6);
        wrap.addView(sv, svLp);

        final Runnable[] rebuild = new Runnable[1];
        rebuild[0] = new Runnable() {
            @Override public void run() {
                list.removeAllViews();
                List<String> order = prefs.tileOrder();
                for (int i = 0; i < order.size(); i++) {
                    final String id = order.get(i);
                    final int idx = i;
                    LinearLayout row = new LinearLayout(MainActivity.this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setMinimumHeight(Util.dp(MainActivity.this, 44));

                    TextView name = new TextView(MainActivity.this);
                    name.setText(Shell.tileLabel(id));
                    name.setTextSize(14.5f);
                    name.setTextColor(getColor(R.color.ink));
                    row.addView(name, new LinearLayout.LayoutParams(
                            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

                    TextView up = tileArrow("↑", idx > 0);
                    up.setOnClickListener(v -> {
                        moveTile(id, -1);
                        rebuild[0].run();
                    });
                    row.addView(up);

                    TextView down = tileArrow("↓", idx < order.size() - 1);
                    down.setOnClickListener(v -> {
                        moveTile(id, 1);
                        rebuild[0].run();
                    });
                    row.addView(down);

                    MaterialSwitch sw = new MaterialSwitch(MainActivity.this);
                    sw.setChecked(prefs.isTileEnabled(id));
                    sw.setOnCheckedChangeListener((b, checked) -> {
                        prefs.setTileEnabled(id, checked);
                        refreshLabels();
                        LogBus.add("下拉菜单磁贴：" + Shell.tileLabel(id) + (checked ? " 已显示" : " 已隐藏"));
                    });
                    LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                    swLp.setMarginStart(Util.dp(MainActivity.this, 4));
                    row.addView(sw, swLp);

                    list.addView(row);
                }
            }
        };
        rebuild[0].run();

        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("自定义下拉菜单磁贴")
                .setView(wrap)
                .setPositiveButton("完成", null)
                .setNeutralButton("恢复默认", null)
                .create();
        dlg.show();
        dlg.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            prefs.resetTiles();
            refreshLabels();
            LogBus.add("下拉菜单磁贴：已恢复默认");
            rebuild[0].run();
        });
        if (dlg.getWindow() != null) {
            dlg.getWindow().setLayout(
                    (int) (getResources().getDisplayMetrics().widthPixels * 0.86f),
                    WindowManager.LayoutParams.WRAP_CONTENT);
        }
    }

    private void moveTile(String id, int dir) {
        List<String> order = prefs.tileOrder();
        int i = order.indexOf(id);
        int j = i + dir;
        if (i < 0 || j < 0 || j >= order.size()) return;
        Collections.swap(order, i, j);
        prefs.setTileOrder(order);
        LogBus.add("下拉菜单磁贴：" + Shell.tileLabel(id) + (dir < 0 ? " 上移" : " 下移"));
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
