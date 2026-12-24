package com.duo.gestures;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import java.util.ArrayList;
import java.util.List;

/** Persistent settings + constants. */
public final class Prefs {
    public static final String NAME = "duo_prefs";

    /** Logical display ids on Retroid Pocket Duo (Lite / Lite Plus): upper = 0, lower = 2. */
    public static final int UPPER_DISPLAY = 0;
    public static final int LOWER_DISPLAY = 2;
    /** Panel launch target: let the app use both screens (main activity on upper + presentation on lower). */
    public static final int DISPLAY_DUAL = -1;

    // Actions
    public static final String ACT_NONE = "none";
    public static final String ACT_HOME = "home";
    public static final String ACT_BACK = "back";
    public static final String ACT_UPPER_EDGE = "upper_edge";
    public static final String ACT_RECENTS = "recents";
    public static final String ACT_FOCUS = "focus";
    public static final String ACT_TOGGLE = "toggle";
    public static final String ACT_LAUNCH = "launch";

    public static final String[] ACTION_VALUES = {ACT_HOME, ACT_BACK, ACT_UPPER_EDGE, ACT_RECENTS, ACT_FOCUS, ACT_TOGGLE, ACT_LAUNCH, ACT_NONE};
    public static final String[] ACTION_LABELS = {"回桌面", "返回", "上屏边缘默认动作", "后台应用", "切换屏幕焦点", "切换到另一块屏", "启动指定应用", "原生动作"};

    // Edge / corner gesture zones on the lower display.
    public static final int ZONE_LEFT = 0;
    public static final int ZONE_RIGHT = 1;
    public static final int ZONE_TL = 2;
    public static final int ZONE_BL = 3;
    public static final int ZONE_TR = 4;
    public static final int ZONE_BR = 5;
    public static final int ZONE_COUNT = 6;
    public static final String[] ZONE_NAMES = {"左侧边缘", "右侧边缘", "左上角", "左下角", "右上角", "右下角"};
    public static final String[] ZONE_HINTS = {
            "从左侧边缘中段向右内滑", "从右侧边缘中段向左内滑",
            "从左侧边缘上方（靠左上角）向右内滑", "从左侧边缘下方（靠左下角）向右内滑",
            "从右侧边缘上方（靠右上角）向左内滑", "从右侧边缘下方（靠右下角）向左内滑"};

    // Keys
    private static final String K_MASTER = "master_enabled";
    private static final String K_LOWER = "lower_enabled";
    private static final String K_SWIPE = "action_swipe";
    private static final String K_HOLD = "action_swipe_hold";
    private static final String K_HEIGHT = "gesture_height_dp";
    private static final String K_HOLD_DELAY = "hold_delay_ms";
    private static final String K_PILL = "show_pill";
    private static final String K_TARGET_COMP = "target_app_component";
    private static final String K_TARGET_LABEL = "target_app_label";
    private static final String K_BACK = "back_toggle_enabled";
    private static final String K_BACK_MS = "back_long_ms";
    private static final String K_A11Y_HINTED = "a11y_hinted";
    private static final String K_RECENTS_MOVE = "recents_move_enabled";
    private static final String K_SHADE = "lower_shade_enabled";
    private static final String K_SHADE_CARD_SCALE = "shade_card_scale";
    private static final String K_SHADE_SHOW_MORE = "shade_show_more";
    private static final String K_TOP_PILL = "show_top_pill";
    private static final String K_BACK_DBL = "back_double_tap_enabled";
    private static final String K_BACK_DBL_MS = "back_double_tap_ms";
    private static final String K_SHORTCUTS = "shade_shortcuts";
    private static final String K_EDGE_WIDTH = "edge_width_dp";
    private static final String K_CORNER_LEN = "corner_len_dp";
    private static final String K_EDGE_PILL = "show_edge_pill";
    private static final String K_EDGE_ENABLED = "edge_enabled_";
    private static final String K_EDGE_SWIPE = "edge_swipe_";
    private static final String K_EDGE_HOLD = "edge_hold_";
    private static final String K_VIBRATE = "vibrate_enabled";
    private static final String K_VIBRATE_STRENGTH = "vibrate_strength";
    private static final String K_PANEL_STATUS = "panel_status_enabled";
    private static final String K_SORT = "shade_sort_mode";
    private static final String K_THEME = "console_theme";
    private static final String K_ORDER = "shade_custom_order";
    private static final String K_STATS = "shade_app_stats";
    private static final String K_DUAL = "dual_screen_apps";
    private static final String K_DUAL_OFF = "dual_screen_off";
    private static final String K_CONSOLE_KEYS = "console_key_bindings";
    private static final String K_CONSOLE_LONG = "console_long_ms";
    private static final String K_CONSOLE_DOUBLE = "console_double_ms";

    // The strip only needs to sit inside the system gesture area at the very bottom; anything
    // taller ends up covering the bottom rows of whatever app runs on the lower screen.
    public static final int DEFAULT_HEIGHT_DP = 20;
    public static final int DEFAULT_HOLD_DELAY_MS = 420;
    public static final int DEFAULT_BACK_MS = 550;
    public static final int DEFAULT_BACK_DBL_MS = 300;
    public static final int DEFAULT_EDGE_WIDTH_DP = 16;
    public static final int DEFAULT_CORNER_LEN_DP = 120;
    public static final int DEFAULT_CONSOLE_LONG_MS = 500;
    public static final int DEFAULT_CONSOLE_DOUBLE_MS = 300;

    // Console (pull-down panel) hotkey trigger modes.
    public static final int TRIG_SINGLE = 1;
    public static final int TRIG_LONG = 2;
    public static final int TRIG_DOUBLE = 3;
    public static final int[] TRIG_VALUES = {TRIG_SINGLE, TRIG_LONG, TRIG_DOUBLE};
    public static final String[] TRIG_LABELS = {"短按", "长按", "短按两次"};

    /** Gamepad keys offered directly in the picker. */
    public static final int[] CONSOLE_KEY_CODES = {
            android.view.KeyEvent.KEYCODE_BUTTON_SELECT,
            android.view.KeyEvent.KEYCODE_BUTTON_START,
            android.view.KeyEvent.KEYCODE_BUTTON_MODE,
            android.view.KeyEvent.KEYCODE_BUTTON_L1,
            android.view.KeyEvent.KEYCODE_BUTTON_R1,
            android.view.KeyEvent.KEYCODE_BUTTON_L2,
            android.view.KeyEvent.KEYCODE_BUTTON_R2,
            android.view.KeyEvent.KEYCODE_BUTTON_A,
            android.view.KeyEvent.KEYCODE_BUTTON_B,
            android.view.KeyEvent.KEYCODE_BUTTON_X,
            android.view.KeyEvent.KEYCODE_BUTTON_Y,
            android.view.KeyEvent.KEYCODE_BUTTON_C,
            android.view.KeyEvent.KEYCODE_BUTTON_Z,
            android.view.KeyEvent.KEYCODE_BUTTON_THUMBL,
            android.view.KeyEvent.KEYCODE_BUTTON_THUMBR
    };
    public static final String[] CONSOLE_KEY_LABELS = {
            "Select", "Start", "Mode（主页键）", "L1", "R1", "L2", "R2",
            "A", "B", "X", "Y", "C", "Z", "左摇杆按下", "右摇杆按下"
    };

    private final SharedPreferences sp;
    private final Context ctx;

    public Prefs(Context c) {
        ctx = c.getApplicationContext();
        sp = ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE);
        // Category tabs were dropped (the panel is one flat list); drop the stale key as well.
        if (sp.contains("shade_category")) sp.edit().remove("shade_category").apply();
    }

    /** Console theme: 0 = light, 1 = dark, 2 = follow the system dark mode. */
    public static final int THEME_LIGHT = 0;
    public static final int THEME_DARK = 1;
    public static final int THEME_SYSTEM = 2;

    public int consoleTheme() {
        return Math.max(0, Math.min(THEME_SYSTEM, sp.getInt(K_THEME, THEME_LIGHT)));
    }

    public void setConsoleTheme(int mode) {
        sp.edit().putInt(K_THEME, Math.max(0, Math.min(THEME_SYSTEM, mode))).apply();
    }

    /** True when the console should paint its dark palette right now. */
    public boolean consoleDark() {
        int mode = consoleTheme();
        if (mode == THEME_DARK) return true;
        if (mode == THEME_SYSTEM) {
            int ui = ctx.getResources().getConfiguration().uiMode
                    & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
            return ui == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        }
        return false;
    }

    public boolean masterEnabled() { return sp.getBoolean(K_MASTER, true); }
    public void setMasterEnabled(boolean v) { sp.edit().putBoolean(K_MASTER, v).apply(); }

    public boolean lowerEnabled() { return sp.getBoolean(K_LOWER, true); }
    public void setLowerEnabled(boolean v) { sp.edit().putBoolean(K_LOWER, v).apply(); }

    public String swipeAction() { return normalizeAction(sp.getString(K_SWIPE, ACT_HOME)); }
    public void setSwipeAction(String v) { sp.edit().putString(K_SWIPE, v).apply(); }

    public String holdAction() { return normalizeAction(sp.getString(K_HOLD, ACT_RECENTS)); }
    public void setHoldAction(String v) { sp.edit().putString(K_HOLD, v).apply(); }

    public int gestureHeightDp() { return clamp(sp.getInt(K_HEIGHT, DEFAULT_HEIGHT_DP), 20, 64); }
    public void setGestureHeightDp(int v) { sp.edit().putInt(K_HEIGHT, clamp(v, 20, 64)).apply(); }

    public int holdDelayMs() { return clamp(sp.getInt(K_HOLD_DELAY, DEFAULT_HOLD_DELAY_MS), 250, 750); }
    public void setHoldDelayMs(int v) { sp.edit().putInt(K_HOLD_DELAY, clamp(v, 250, 750)).apply(); }

    public boolean showPill() { return sp.getBoolean(K_PILL, true); }
    public void setShowPill(boolean v) { sp.edit().putBoolean(K_PILL, v).apply(); }

    /** Haptic feedback during gestures. */
    public boolean vibrateEnabled() { return sp.getBoolean(K_VIBRATE, true); }
    public void setVibrateEnabled(boolean v) { sp.edit().putBoolean(K_VIBRATE, v).apply(); }

    /** Haptic strength in percent (20..100). */
    public int vibrateStrength() { return clamp(sp.getInt(K_VIBRATE_STRENGTH, 100), 20, 100); }
    public void setVibrateStrength(int v) { sp.edit().putInt(K_VIBRATE_STRENGTH, clamp(v, 20, 100)).apply(); }

    public String targetComponent() { return sp.getString(K_TARGET_COMP, ""); }
    public String targetLabel() { return sp.getString(K_TARGET_LABEL, ""); }
    public void setTargetApp(String component, String label) {
        sp.edit().putString(K_TARGET_COMP, component == null ? "" : component)
                .putString(K_TARGET_LABEL, label == null ? "" : label).apply();
    }

    public boolean backToggleEnabled() { return sp.getBoolean(K_BACK, true); }
    public void setBackToggleEnabled(boolean v) { sp.edit().putBoolean(K_BACK, v).apply(); }

    public int backLongMs() { return clamp(sp.getInt(K_BACK_MS, DEFAULT_BACK_MS), 350, 1000); }
    public void setBackLongMs(int v) { sp.edit().putInt(K_BACK_MS, clamp(v, 350, 1000)).apply(); }

    public boolean a11yHintShown() { return sp.getBoolean(K_A11Y_HINTED, false); }
    public void setA11yHintShown() { sp.edit().putBoolean(K_A11Y_HINTED, true).apply(); }

    /** Whether the recents panel shows the optional "移到上屏/下屏" button on each row. */
    public boolean recentsMoveEnabled() { return sp.getBoolean(K_RECENTS_MOVE, true); }
    public void setRecentsMoveEnabled(boolean v) { sp.edit().putBoolean(K_RECENTS_MOVE, v).apply(); }

    /** Lower display pull-down panel (app shortcuts). */
    public boolean shadeEnabled() { return sp.getBoolean(K_SHADE, true); }
    public void setShadeEnabled(boolean v) { sp.edit().putBoolean(K_SHADE, v).apply(); }
    /** Console card size scale: 0.70 (small) .. 1.00 (standard) .. 1.40 (large). */
    public float shadeCardScale() {
        return clamp(sp.getFloat(K_SHADE_CARD_SCALE, 1f), 0.70f, 1.40f);
    }
    public void setShadeCardScale(float v) {
        sp.edit().putFloat(K_SHADE_CARD_SCALE, clamp(v, 0.70f, 1.40f)).apply();
    }
    /** Whether the last cell of the collapsed app grid is the "更多" entry (off = show every app). */
    public boolean shadeShowMore() { return sp.getBoolean(K_SHADE_SHOW_MORE, true); }
    public void setShadeShowMore(boolean v) { sp.edit().putBoolean(K_SHADE_SHOW_MORE, v).apply(); }

    /** Small handle pill at the very top of the lower display hinting the pull-down gesture. */
    public boolean showTopPill() { return sp.getBoolean(K_TOP_PILL, true); }
    public void setShowTopPill(boolean v) { sp.edit().putBoolean(K_TOP_PILL, v).apply(); }

    /** Show the live system status chips + app notification icons in the pull-down panel. */
    public boolean panelStatusEnabled() { return sp.getBoolean(K_PANEL_STATUS, true); }
    public void setPanelStatusEnabled(boolean v) { sp.edit().putBoolean(K_PANEL_STATUS, v).apply(); }

    /** Remembered console launch screen for one app: 0 = upper (default), 1 = lower. */
    public int shadeTargetFor(String comp) {
        if (comp == null) return UPPER_DISPLAY;
        return clamp(sp.getInt("shade_app_display_" + comp, UPPER_DISPLAY), 0, LOWER_DISPLAY);
    }
    public void setShadeTargetFor(String comp, int display) {
        if (comp == null) return;
        sp.edit().putInt("shade_app_display_" + comp, clamp(display, 0, LOWER_DISPLAY)).apply();
    }

    /** Double-tap BACK switches the focused display (upper <-> lower). */
    public boolean backDoubleTapEnabled() { return sp.getBoolean(K_BACK_DBL, true); }
    public void setBackDoubleTapEnabled(boolean v) { sp.edit().putBoolean(K_BACK_DBL, v).apply(); }

    /** Max gap between the two taps (also the delay before a single BACK is delivered). */
    public int backDoubleTapMs() { return clamp(sp.getInt(K_BACK_DBL_MS, DEFAULT_BACK_DBL_MS), 180, 500); }
    public void setBackDoubleTapMs(int v) { sp.edit().putInt(K_BACK_DBL_MS, clamp(v, 180, 500)).apply(); }

    // -------- edge / corner gestures on the lower display (opt-in, one zone at a time) --------

    public boolean edgeEnabled(int zone) {
        if (!isValidZone(zone)) return false;
        return sp.getBoolean(K_EDGE_ENABLED + zone, false);
    }

    public void setEdgeEnabled(int zone, boolean v) {
        if (!isValidZone(zone)) return;
        sp.edit().putBoolean(K_EDGE_ENABLED + zone, v).apply();
    }

    /** Action when the inward swipe is released past the threshold. Defaults to Back. */
    public String edgeSwipeAction(int zone) {
        if (!isValidZone(zone)) return ACT_NONE;
        return normalizeAction(sp.getString(K_EDGE_SWIPE + zone, ACT_BACK));
    }

    public void setEdgeSwipeAction(int zone, String v) {
        if (!isValidZone(zone)) return;
        sp.edit().putString(K_EDGE_SWIPE + zone, normalizeAction(v)).apply();
    }

    /** Action when the finger holds still after crossing the inward threshold. Defaults to none. */
    public String edgeHoldAction(int zone) {
        if (!isValidZone(zone)) return ACT_NONE;
        return normalizeAction(sp.getString(K_EDGE_HOLD + zone, ACT_NONE));
    }

    public void setEdgeHoldAction(int zone, String v) {
        if (!isValidZone(zone)) return;
        sp.edit().putString(K_EDGE_HOLD + zone, normalizeAction(v)).apply();
    }

    /** Thickness of the left / right edge hot zones in dp. */
    public int edgeWidthDp() { return clamp(sp.getInt(K_EDGE_WIDTH, DEFAULT_EDGE_WIDTH_DP), 8, 32); }
    public void setEdgeWidthDp(int v) { sp.edit().putInt(K_EDGE_WIDTH, clamp(v, 8, 32)).apply(); }

    /** Length (along the edge) of the upper / lower corner-adjacent hot zones in dp. */
    public int cornerLengthDp() { return clamp(sp.getInt(K_CORNER_LEN, DEFAULT_CORNER_LEN_DP), 60, 160); }
    public void setCornerLengthDp(int v) { sp.edit().putInt(K_CORNER_LEN, clamp(v, 60, 160)).apply(); }

    public boolean showEdgePill() { return sp.getBoolean(K_EDGE_PILL, true); }
    public void setShowEdgePill(boolean v) { sp.edit().putBoolean(K_EDGE_PILL, v).apply(); }

    public static boolean isValidZone(int zone) {
        return zone >= 0 && zone < ZONE_COUNT;
    }

    /** Signature of all edge / corner settings so the service can rebuild the hot zones on change. */
    public String edgeConfigKey() {
        StringBuilder sb = new StringBuilder();
        sb.append(edgeWidthDp()).append(',').append(cornerLengthDp()).append(',').append(showEdgePill());
        for (int i = 0; i < ZONE_COUNT; i++) {
            sb.append('|').append(edgeEnabled(i) ? '1' : '0')
                    .append(edgeSwipeAction(i)).append(':').append(edgeHoldAction(i));
        }
        return sb.toString();
    }

    /** Number of edge / corner zones that are enabled (an enabled zone always performs its native action at minimum). */
    public int edgeEnabledCount() {
        int n = 0;
        for (int i = 0; i < ZONE_COUNT; i++) {
            if (edgeEnabled(i)) n++;
        }
        return n;
    }

    /**
     * Native (system-default) action of a gesture slot when it is not configured / set to 原生动作:
     *  - bottom strip swipe up        -> Home
     *  - bottom strip swipe up + hold -> Recents
     *  - edge inward swipe            -> Back
     *  - edge inward swipe + hold     -> Back
     */
    public static String nativeAction(boolean edge, boolean hold) {
        if (edge) return ACT_BACK;
        return hold ? ACT_RECENTS : ACT_HOME;
    }

    /** Resolves a configured action; ACT_NONE means "use the native action of this gesture". */
    public static String resolveAction(boolean edge, boolean hold, String action) {
        if (action == null || ACT_NONE.equals(action)) return nativeAction(edge, hold);
        return action;
    }

    // -------- lower pull-down panel app shortcuts (customisable) --------

    /** Shortcut components ("pkg/cls") shown in the panel, in display order. */
    public List<String> shortcuts() {
        List<String> out = new ArrayList<>();
        String raw = sp.getString(K_SHORTCUTS, "");
        if (raw != null) {
            for (String part : raw.split("\n")) {
                String comp = part.trim();
                if (comp.contains("/") && !out.contains(comp)) out.add(comp);
            }
        }
        return out;
    }

    public void setShortcuts(List<String> comps) {
        List<String> out = new ArrayList<>();
        if (comps != null) {
            for (String raw : comps) {
                String comp = raw == null ? "" : raw.trim();
                if (comp.contains("/") && !out.contains(comp)) out.add(comp);
            }
        }
        sp.edit().putString(K_SHORTCUTS, TextUtils.join("\n", out)).apply();
    }

    public void addShortcuts(List<String> comps) {
        List<String> cur = shortcuts();
        if (comps != null) {
            for (String raw : comps) {
                String comp = raw == null ? "" : raw.trim();
                if (comp.contains("/") && !cur.contains(comp)) cur.add(comp);
            }
        }
        setShortcuts(cur);
    }

    public void removeShortcut(String comp) {
        List<String> cur = shortcuts();
        if (cur.remove(comp)) setShortcuts(cur);
    }

    // -------- pull-down panel: sort mode, custom order --------

    /** Order used for the panel's app grid (name ascending / descending / custom). */
    public String sortMode() {
        String v = sp.getString(K_SORT, AppCatalog.SORT_NAME_ASC);
        for (String s : AppCatalog.SORT_VALUES) if (s.equals(v)) return s;
        return AppCatalog.SORT_NAME_ASC;
    }

    public void setSortMode(String v) {
        sp.edit().putString(K_SORT, v == null ? AppCatalog.SORT_NAME_ASC : v).apply();
    }

    /**
     * Custom order of app components. Legacy installs did not have this key: their old
     * shortcut list is used as the starting order, with the remaining apps appended by name.
     */
    public List<String> customOrder() {
        String raw = sp.getString(K_ORDER, null);
        if (raw == null) return shortcuts();
        List<String> out = new ArrayList<>();
        for (String part : raw.split("\n")) {
            String comp = part.trim();
            if (comp.contains("/") && !out.contains(comp)) out.add(comp);
        }
        return out;
    }

    public void setCustomOrder(List<String> comps) {
        List<String> out = new ArrayList<>();
        if (comps != null) {
            for (String raw : comps) {
                String comp = raw == null ? "" : raw.trim();
                if (comp.contains("/") && !out.contains(comp)) out.add(comp);
            }
        }
        sp.edit().putString(K_ORDER, TextUtils.join("\n", out)).apply();
    }

    /** component -> { lastUsedMillis, useCount }, driving the recent-use / launch-count orders. */
    public java.util.Map<String, long[]> appStats() {
        java.util.Map<String, long[]> out = new java.util.HashMap<>();
        String raw = sp.getString(K_STATS, "");
        if (raw == null || raw.isEmpty()) return out;
        for (String line : raw.split("\n")) {
            String[] f = line.trim().split("\\|");
            if (f.length < 3 || !f[0].contains("/")) continue;
            try {
                out.put(f[0], new long[]{Long.parseLong(f[1]), Long.parseLong(f[2])});
            } catch (Throwable ignored) { }
        }
        return out;
    }

    public void setAppStats(java.util.Map<String, long[]> stats) {
        StringBuilder sb = new StringBuilder();
        if (stats != null) {
            for (java.util.Map.Entry<String, long[]> e : stats.entrySet()) {
                long[] s = e.getValue();
                if (s == null || s.length < 2) continue;
                if (sb.length() > 0) sb.append('\n');
                sb.append(e.getKey()).append('|').append(s[0]).append('|').append(s[1]);
            }
        }
        sp.edit().putString(K_STATS, sb.toString()).apply();
    }

    /** Called every time an app is launched from the panel. */
    public void recordAppUse(String comp) {
        if (comp == null || !comp.contains("/")) return;
        java.util.Map<String, long[]> stats = appStats();
        long[] s = stats.get(comp);
        if (s == null) s = new long[]{0, 0};
        s[0] = System.currentTimeMillis();
        s[1] = s[1] + 1;
        stats.put(comp, s);
        setAppStats(stats);
    }

    /** Compact signature of the recorded usage, used to rebuild the cached panel after a launch. */
    public String appStatsKey() {
        return sp.getString(K_STATS, "");
    }

    // -------- console: game companion (in-console document reader) --------

    private static final String K_COMP_DOCS = "companion_docs";
    private static final String K_COMP_FONT = "companion_font_pct";
    private static final String K_COMP_POS = "companion_pos";
    public static final int DEFAULT_COMP_FONT_PCT = 100;

    /** Recently opened companion documents (absolute paths), newest first. */
    public List<String> companionDocs() {
        List<String> out = new ArrayList<>();
        String raw = sp.getString(K_COMP_DOCS, "");
        if (raw == null || raw.isEmpty()) return out;
        for (String line : raw.split("\n")) {
            String p = line.trim();
            if (!p.isEmpty() && !out.contains(p)) out.add(p);
        }
        return out;
    }

    private void setCompanionDocs(List<String> docs) {
        List<String> out = new ArrayList<>();
        if (docs != null) {
            for (String d : docs) {
                String p = d == null ? "" : d.trim();
                if (!p.isEmpty() && !out.contains(p)) out.add(p);
            }
        }
        sp.edit().putString(K_COMP_DOCS, TextUtils.join("\n", out)).apply();
    }

    public void addCompanionDoc(String path) {
        if (path == null || path.isEmpty()) return;
        List<String> list = companionDocs();
        list.remove(path);
        list.add(0, path);
        while (list.size() > 30) list.remove(list.size() - 1);
        setCompanionDocs(list);
    }

    public void removeCompanionDoc(String path) {
        List<String> list = companionDocs();
        if (list.remove(path)) setCompanionDocs(list);
    }

    /** Text zoom for the companion reader, percent (txt / html). */
    public int companionFontPct() {
        return clamp(sp.getInt(K_COMP_FONT, DEFAULT_COMP_FONT_PCT), 70, 200);
    }

    public void setCompanionFontPct(int v) {
        sp.edit().putInt(K_COMP_FONT, clamp(v, 70, 200)).apply();
    }

    /** Remembered reading position (0..1 of the scroll range) for a document path. */
    public float companionPos(String path) {
        String raw = sp.getString(K_COMP_POS, "");
        if (raw == null || raw.isEmpty() || path == null) return 0f;
        for (String line : raw.split("\n")) {
            int i = line.lastIndexOf('|');
            if (i <= 0) continue;
            if (line.substring(0, i).equals(path)) {
                try {
                    return Math.max(0f, Math.min(1f, Float.parseFloat(line.substring(i + 1))));
                } catch (Throwable ignored) { }
            }
        }
        return 0f;
    }

    public void setCompanionPos(String path, float frac) {
        if (path == null || path.isEmpty()) return;
        frac = Math.max(0f, Math.min(1f, frac));
        String raw = sp.getString(K_COMP_POS, "");
        StringBuilder sb = new StringBuilder();
        boolean found = false;
        if (raw != null && !raw.isEmpty()) {
            for (String line : raw.split("\n")) {
                int i = line.lastIndexOf('|');
                if (i <= 0) continue;
                if (line.substring(0, i).equals(path)) {
                    found = true;
                    line = path + "|" + frac;
                }
                if (sb.length() > 0) sb.append('\n');
                sb.append(line);
            }
        }
        if (!found) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(path).append('|').append(frac);
        }
        sp.edit().putString(K_COMP_POS, sb.toString()).apply();
    }

    /**
     * Extra packages the user (or the runtime presentation detector) marked as dual-screen.
     * These are launched on the upper display so their presentation window fills the lower one.
     */
    public java.util.Set<String> dualScreenApps() {
        return stringSet(K_DUAL);
    }

    public void setDualScreenApps(java.util.Collection<String> pkgs) {
        putStringSet(K_DUAL, pkgs);
    }

    /** True when newly added (used to rebuild the cached shade panel). */
    public boolean addDualScreenApp(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        java.util.Set<String> set = dualScreenApps();
        if (!set.add(pkg)) return false;
        putStringSet(K_DUAL, set);
        return true;
    }

    /** Packages explicitly excluded from dual-screen launch, overriding the name heuristic. */
    public java.util.Set<String> dualScreenOff() {
        return stringSet(K_DUAL_OFF);
    }

    public void setDualScreenOff(java.util.Collection<String> pkgs) {
        putStringSet(K_DUAL_OFF, pkgs);
    }

    public String dualScreenKey() {
        return sp.getString(K_DUAL, "") + "|" + sp.getString(K_DUAL_OFF, "");
    }

    private java.util.Set<String> stringSet(String key) {
        java.util.Set<String> out = new java.util.HashSet<>();
        String raw = sp.getString(key, "");
        if (raw == null || raw.isEmpty()) return out;
        for (String s : raw.split("\n")) {
            String v = s.trim();
            if (!v.isEmpty()) out.add(v);
        }
        return out;
    }

    private void putStringSet(String key, java.util.Collection<String> vals) {
        java.util.List<String> out = new ArrayList<>();
        if (vals != null) {
            for (String v : vals) {
                String s = v == null ? "" : v.trim();
                if (!s.isEmpty() && !out.contains(s)) out.add(s);
            }
        }
        java.util.Collections.sort(out);
        sp.edit().putString(key, TextUtils.join("\n", out)).apply();
    }

    // -------- pull-down panel: custom hotkeys --------

    /**
     * Hotkeys that open (or close) the pull-down panel. Each entry is {keyCode, triggerMode},
     * stored as "code:mode" lines. One key can only have one trigger; the list is kept short.
     */
    public List<int[]> consoleBindings() {
        List<int[]> out = new ArrayList<>();
        String raw = sp.getString(K_CONSOLE_KEYS, "");
        if (raw == null || raw.isEmpty()) return out;
        java.util.Set<Integer> seen = new java.util.HashSet<>();
        for (String line : raw.split("\n")) {
            String[] f = line.trim().split(":");
            if (f.length < 2) continue;
            try {
                int code = Integer.parseInt(f[0]);
                int mode = Integer.parseInt(f[1]);
                if (!isConsoleKeyAllowed(code) || !isValidTrigger(mode) || !seen.add(code)) continue;
                out.add(new int[]{code, mode});
            } catch (Throwable ignored) { }
        }
        return out;
    }

    public void setConsoleBindings(List<int[]> bindings) {
        StringBuilder sb = new StringBuilder();
        java.util.Set<Integer> seen = new java.util.HashSet<>();
        if (bindings != null) {
            for (int[] b : bindings) {
                if (b == null || b.length < 2 || !isConsoleKeyAllowed(b[0])
                        || !isValidTrigger(b[1]) || !seen.add(b[0])) continue;
                if (sb.length() > 0) sb.append('\n');
                sb.append(b[0]).append(':').append(b[1]);
            }
        }
        sp.edit().putString(K_CONSOLE_KEYS, sb.toString()).apply();
    }

    public int consoleLongMs() { return clamp(sp.getInt(K_CONSOLE_LONG, DEFAULT_CONSOLE_LONG_MS), 300, 1200); }
    public void setConsoleLongMs(int v) { sp.edit().putInt(K_CONSOLE_LONG, clamp(v, 300, 1200)).apply(); }

    public int consoleDoubleMs() { return clamp(sp.getInt(K_CONSOLE_DOUBLE, DEFAULT_CONSOLE_DOUBLE_MS), 180, 600); }
    public void setConsoleDoubleMs(int v) { sp.edit().putInt(K_CONSOLE_DOUBLE, clamp(v, 180, 600)).apply(); }

    /** Everything the service needs to decide whether to rebuild its hotkey state machine. */
    public String consoleKeyConfig() {
        return sp.getString(K_CONSOLE_KEYS, "") + "|" + consoleLongMs() + "|" + consoleDoubleMs();
    }

    public static boolean isValidTrigger(int mode) {
        return mode == TRIG_SINGLE || mode == TRIG_LONG || mode == TRIG_DOUBLE;
    }

    /** Keys that must stay available to the system (and would break the panel's own navigation). */
    public static boolean isConsoleKeyAllowed(int code) {
        if (code <= 0 || code > 288) return false;
        switch (code) {
            case android.view.KeyEvent.KEYCODE_BACK:
            case android.view.KeyEvent.KEYCODE_HOME:
            case android.view.KeyEvent.KEYCODE_APP_SWITCH:
            case android.view.KeyEvent.KEYCODE_POWER:
            case android.view.KeyEvent.KEYCODE_VOLUME_UP:
            case android.view.KeyEvent.KEYCODE_VOLUME_DOWN:
            case android.view.KeyEvent.KEYCODE_VOLUME_MUTE:
            case android.view.KeyEvent.KEYCODE_DPAD_UP:
            case android.view.KeyEvent.KEYCODE_DPAD_DOWN:
            case android.view.KeyEvent.KEYCODE_DPAD_LEFT:
            case android.view.KeyEvent.KEYCODE_DPAD_RIGHT:
            case android.view.KeyEvent.KEYCODE_DPAD_CENTER:
                return false;
            default:
                return true;
        }
    }

    public static String consoleKeyLabel(int code) {
        for (int i = 0; i < CONSOLE_KEY_CODES.length; i++) {
            if (CONSOLE_KEY_CODES[i] == code) return CONSOLE_KEY_LABELS[i];
        }
        String name = android.view.KeyEvent.keyCodeToString(code);
        return name == null ? String.valueOf(code) : name;
    }

    public static String consoleModeLabel(int mode) {
        for (int i = 0; i < TRIG_VALUES.length; i++) {
            if (TRIG_VALUES[i] == mode) return TRIG_LABELS[i];
        }
        return TRIG_LABELS[0];
    }

    // -------- helpers --------
    public static String normalizeAction(String v) {
        if (v == null) return ACT_NONE;
        for (String a : ACTION_VALUES) if (a.equals(v)) return v;
        if (Actions.isValidAction(v)) return v;
        return ACT_NONE;
    }

    public static String labelOf(Context c, String action) {
        for (int i = 0; i < ACTION_VALUES.length; i++) {
            if (ACTION_VALUES[i].equals(action)) return ACTION_LABELS[i];
        }
        if (Actions.isValidAction(action)) return Actions.label(c, action);
        return ACTION_LABELS[ACTION_LABELS.length - 1];
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
