package com.duo.gestures;

import android.content.Context;
import android.util.TypedValue;

/** Small shared helpers. */
public final class Util {
    private Util() {}

    public static int dp(Context c, float dp) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp, c.getResources().getDisplayMetrics()));
    }

    public static float sp(Context c, float sp) {
        return TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP, sp, c.getResources().getDisplayMetrics());
    }

    public static String displayName(int displayId) {
        if (displayId == Prefs.UPPER_DISPLAY) return "上屏";
        if (displayId == Prefs.LOWER_DISPLAY) return "下屏";
        return "屏幕 " + displayId;
    }

    public static String safe(String s) {
        return s == null ? "" : s;
    }
}
