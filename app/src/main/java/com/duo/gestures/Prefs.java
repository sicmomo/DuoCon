package com.duo.gestures;

import android.content.Context;
import android.content.SharedPreferences;

/** Persistent settings + constants. */
public final class Prefs {
    public static final String NAME = "duo_prefs";

    /** Logical display ids on Retroid Pocket Duo (Lite / Lite Plus): upper = 0, lower = 2. */
    public static final int UPPER_DISPLAY = 0;
    public static final int LOWER_DISPLAY = 2;

    // Actions
    public static final String ACT_NONE = "none";
    public static final String ACT_HOME = "home";
    public static final String ACT_BACK = "back";
    public static final String ACT_RECENTS = "recents";
    public static final String ACT_TOGGLE = "toggle";
    public static final String ACT_LAUNCH = "launch";

    public static final String[] ACTION_VALUES = {ACT_HOME, ACT_BACK, ACT_RECENTS, ACT_TOGGLE, ACT_LAUNCH, ACT_NONE};
    public static final String[] ACTION_LABELS = {"回桌面", "返回", "最近任务", "切换到另一块屏", "启动指定应用", "无操作"};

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
    private static final String K_TOP_PILL = "show_top_pill";
    private static final String K_BACK_DBL = "back_double_tap_enabled";
    private static final String K_BACK_DBL_MS = "back_double_tap_ms";

    public static final int DEFAULT_HEIGHT_DP = 30;
    public static final int DEFAULT_HOLD_DELAY_MS = 420;
    public static final int DEFAULT_BACK_MS = 550;
    public static final int DEFAULT_BACK_DBL_MS = 300;

    private final SharedPreferences sp;

    public Prefs(Context c) {
        sp = c.getApplicationContext().getSharedPreferences(NAME, Context.MODE_PRIVATE);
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

    /** Lower display pull-down panel (quick tiles + notifications). */
    public boolean shadeEnabled() { return sp.getBoolean(K_SHADE, true); }
    public void setShadeEnabled(boolean v) { sp.edit().putBoolean(K_SHADE, v).apply(); }

    /** Small handle pill at the very top of the lower display hinting the pull-down gesture. */
    public boolean showTopPill() { return sp.getBoolean(K_TOP_PILL, true); }
    public void setShowTopPill(boolean v) { sp.edit().putBoolean(K_TOP_PILL, v).apply(); }

    /** Double-tap BACK switches the focused display (upper <-> lower). */
    public boolean backDoubleTapEnabled() { return sp.getBoolean(K_BACK_DBL, true); }
    public void setBackDoubleTapEnabled(boolean v) { sp.edit().putBoolean(K_BACK_DBL, v).apply(); }

    /** Max gap between the two taps (also the delay before a single BACK is delivered). */
    public int backDoubleTapMs() { return clamp(sp.getInt(K_BACK_DBL_MS, DEFAULT_BACK_DBL_MS), 180, 500); }
    public void setBackDoubleTapMs(int v) { sp.edit().putInt(K_BACK_DBL_MS, clamp(v, 180, 500)).apply(); }

    // -------- helpers --------
    public static String normalizeAction(String v) {
        if (v == null) return ACT_NONE;
        for (String a : ACTION_VALUES) if (a.equals(v)) return v;
        return ACT_NONE;
    }

    public static String labelOf(String action) {
        for (int i = 0; i < ACTION_VALUES.length; i++) {
            if (ACTION_VALUES[i].equals(action)) return ACTION_LABELS[i];
        }
        return ACTION_LABELS[ACTION_LABELS.length - 1];
    }

    public static int indexOf(String action) {
        for (int i = 0; i < ACTION_VALUES.length; i++) {
            if (ACTION_VALUES[i].equals(action)) return i;
        }
        return ACTION_VALUES.length - 1;
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
