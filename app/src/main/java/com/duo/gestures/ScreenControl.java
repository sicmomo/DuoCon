package com.duo.gestures;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioManager;

import java.io.BufferedReader;
import java.io.FileReader;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Low-level screen / app-routing / brightness / volume helpers for the 分屏助手 page.
 * Everything here that talks to the system runs as the Shizuku shell user and must be called
 * from a background thread (except the small SharedPreferences helpers).
 *
 * Verified on Retroid Pocket Duo Lite Plus (PS2 / Android 16):
 *  - single display power: `cmd display power-off <id>` / `cmd display power-reset <id>`
 *    (id 0 = upper, 2 = lower);
 *  - brightness: IDisplayManager.setBrightness(displayId, value) = binder transaction 36
 *    `service call display 36 i32 <id> f <0..1>` (display 0 and 2 both accept it);
 *  - upper volume: AudioManager STREAM_MUSIC (falls back to the vendor x3l setting on x3l ROMs);
 *  - lower volume: Settings.System `secondary_screen_volume_level` (0..15), same as the stock
 *    DualScreenAssistant volume route.
 */
public final class ScreenControl {
    private ScreenControl() {}

    public static final int MODE_BOTH = 0;
    public static final int MODE_UPPER_ONLY = 1;
    public static final int MODE_LOWER_ONLY = 2;
    public static final int MODE_BOTH_OFF = 3;

    public static final int MOVE_UPPER_TO_LOWER = 0;
    public static final int MOVE_LOWER_TO_UPPER = 1;
    public static final int MOVE_SWAP = 2;

    private static final String K_MODE = "sc_mode";
    private static final String K_BRIGHT_PREFIX = "sc_bright_";
    private static final String K_LAST_VOL_PREFIX = "sc_last_vol_";
    private static final String K_X3L = "sc_x3l";

    private static final Pattern P_STATE = Pattern.compile("\\}, state (ON|OFF)");
    private static final Pattern P_NUMBER = Pattern.compile("(\\d+(?:\\.\\d+)?)");

    /**
     * Stock long-press-Home path (verified on RP Duo Lite Plus):
     *  - the controller MCU reports a long-press on the Home button as KEY_F24 (194) on the
     *    "Retroid Pocket Controller" input device (/dev/input/event8);
     *  - the vendor daemon (pservice + DualScreenAssistant) reacts after ~0.5 s of hold and flips
     *    the secondary panel via /sys/class/backlight/panel1-backlight/bl_power ("1" = lower panel
     *    off, "0" = on), persist.sys.input.dispaly/enable and sys.temp.disabled.touch.
     *  - emulating the same KEY_F24 hold via sendevent reproduces the native toggle exactly.
     */
    private static final String NATIVE_BL_PATH = "/sys/class/backlight/panel1-backlight/bl_power";
    private static final String PROP_NATIVE_SWITCH = "persist.sys.input.dispaly";
    private static final int KEY_F24 = 194;

    public static final class State {
        public boolean available;
        public boolean x3l;
        public int mode = MODE_BOTH;
        public int focusDisplay = Prefs.UPPER_DISPLAY;
        public int brightUpper = 75;
        public int brightLower = 75;
        public int volUpper = 5;
        public int volLower = 5;
        public int volUpperMax = 15;
        public int volLowerMax = 15;
    }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE);
    }

    public static int savedMode(Context c) {
        int m = sp(c).getInt(K_MODE, MODE_BOTH);
        return (m == MODE_UPPER_ONLY || m == MODE_LOWER_ONLY) ? m : MODE_BOTH;
    }

    /** True while the user chose 仅上屏 and the lower screen is therefore dark. */
    public static boolean isLowerOnlyOff(Context c) {
        return savedMode(c) == MODE_UPPER_ONLY;
    }

    public static int savedBrightness(Context c, int displayId) {
        String key = K_BRIGHT_PREFIX + displayId;
        int v = sp(c).getInt(key, 75);
        return Math.max(1, Math.min(100, v));
    }

    private static void storeBrightness(Context c, int displayId, int pct) {
        sp(c).edit().putInt(K_BRIGHT_PREFIX + displayId, clamp(pct, 1, 100)).apply();
    }

    public static int lastVolume(Context c, int displayId, int def) {
        int v = sp(c).getInt(K_LAST_VOL_PREFIX + displayId, def);
        return clamp(v, 1, 15);
    }

    public static void saveLastVolume(Context c, int displayId, int v) {
        if (v > 0) sp(c).edit().putInt(K_LAST_VOL_PREFIX + displayId, clamp(v, 1, 15)).apply();
    }

    /** Writes the lower screen's speaker level setting (0..15). Blocking; call from a bg thread. */
    public static void setLowerVolumeSetting(Context c, int v) {
        if (!ShizukuExec.hasPermission()) return;
        boolean x3l = sp(c).getBoolean(K_X3L, false);
        String key = x3l ? "secondary_screen_volume_level_for_x3l" : "secondary_screen_volume_level";
        ShizukuExec.exec("settings put system " + key + " " + clamp(v, 0, 15), 3000);
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    // ------------------------------------------------------------------ state query

    /** Reads the live screen mode, focus, brightness and volume values (blocking). */
    public static State readState(Context c) {
        State s = new State();
        if (!ShizukuExec.hasPermission()) {
            s.available = false;
            s.mode = savedMode(c);
            s.brightUpper = savedBrightness(c, Prefs.UPPER_DISPLAY);
            s.brightLower = savedBrightness(c, Prefs.LOWER_DISPLAY);
            s.volUpper = lastVolume(c, Prefs.UPPER_DISPLAY, 5);
            s.volLower = lastVolume(c, Prefs.LOWER_DISPLAY, 5);
            return s;
        }
        s.available = true;
        String cmd = "echo __D__; dumpsys display | grep -E 'DisplayDeviceInfo\\{\"内置屏幕'; "
                + "echo __B__; cmd display get-brightness 0; cmd display get-brightness 2; "
                + "echo __S__; settings get system main_screen_volume_level_for_x3l; "
                + "settings get system secondary_screen_volume_level_for_x3l; "
                + "settings get system secondary_screen_volume_level; "
                + "echo __F__; dumpsys input 2>/dev/null | grep -m1 FocusedDisplayId";
        ShizukuExec.Result r = ShizukuExec.exec(cmd, 8000);
        if (r.code != 0 && r.out.isEmpty()) {
            s.available = false;
            s.mode = savedMode(c);
            return s;
        }

        // --- display power states
        String dSec = section(r.out, "__D__", "__B__");
        boolean upperFound = false, lowerFound = false;
        boolean upperOn = true, lowerOn = true;
        for (String raw : dSec.split("\n")) {
            String line = raw.trim();
            if (!line.contains("DisplayDeviceInfo")) continue;
            Matcher m = P_STATE.matcher(line);
            if (!m.find()) continue;
            boolean on = "ON".equals(m.group(1));
            if (line.contains("内置屏幕#2")) { lowerFound = true; lowerOn = on; }
            else if (line.contains("内置屏幕")) { upperFound = true; upperOn = on; }
        }
        if (upperFound && lowerFound) {
            boolean nativeOff = isNativeLowerOff();
            boolean lowerReallyOff = !lowerOn || nativeOff;
            if (upperOn && lowerReallyOff) s.mode = MODE_UPPER_ONLY;
            else if (!upperOn && lowerOn && !nativeOff) s.mode = MODE_LOWER_ONLY;
            else s.mode = MODE_BOTH;
            // Keep the remembered mode aligned with what the displays actually show (for example
            // after a reboot, when both panels are back on even though 仅上屏 was stored, or after
            // the stock long-press-Home toggle which only flips the panel backlight node).
            sp(c).edit().putInt(K_MODE, s.mode).apply();
        } else {
            s.mode = isNativeLowerOff() ? MODE_UPPER_ONLY : savedMode(c);
        }

        // --- brightness
        String bSec = section(r.out, "__B__", "__S__").trim();
        String[] bLines = bSec.split("\n");
        s.brightUpper = parseBrightness(bLines.length > 0 ? bLines[0] : "", savedBrightness(c, Prefs.UPPER_DISPLAY));
        s.brightLower = parseBrightness(bLines.length > 1 ? bLines[1] : "", savedBrightness(c, Prefs.LOWER_DISPLAY));

        // --- volumes
        String sSec = section(r.out, "__S__", "__F__").trim();
        String[] sLines = sSec.split("\n");
        String x3lMain = sLines.length > 0 ? sLines[0].trim() : "null";
        String x3lSec = sLines.length > 1 ? sLines[1].trim() : "null";
        String normalSec = sLines.length > 2 ? sLines[2].trim() : "null";
        s.x3l = isInt(x3lMain) || isInt(x3lSec);
        sp(c).edit().putBoolean(K_X3L, s.x3l).apply();

        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        if (s.x3l) {
            s.volUpperMax = 15;
            s.volLowerMax = 15;
            s.volUpper = clamp(parseInt(x3lMain, lastVolume(c, Prefs.UPPER_DISPLAY, 5)), 0, s.volUpperMax);
            s.volLower = clamp(parseInt(x3lSec, lastVolume(c, Prefs.LOWER_DISPLAY, 5)), 0, s.volLowerMax);
        } else {
            if (am != null) {
                s.volUpperMax = Math.max(1, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
                s.volUpper = clamp(am.getStreamVolume(AudioManager.STREAM_MUSIC), 0, s.volUpperMax);
            } else {
                s.volUpperMax = 15;
                s.volUpper = lastVolume(c, Prefs.UPPER_DISPLAY, 5);
            }
            s.volLowerMax = 15;
            s.volLower = clamp(parseInt(normalSec, lastVolume(c, Prefs.LOWER_DISPLAY, 5)), 0, s.volLowerMax);
        }

        // --- focused display
        String fSec = section(r.out, "__F__", null);
        int fd = parseFocus(fSec);
        s.focusDisplay = (fd == Prefs.LOWER_DISPLAY) ? Prefs.LOWER_DISPLAY : Prefs.UPPER_DISPLAY;
        return s;
    }

    private static String section(String out, String start, String end) {
        int i = out.indexOf(start);
        if (i < 0) return "";
        i += start.length();
        int j = end == null ? out.length() : out.indexOf(end, i);
        if (j < 0) j = out.length();
        return out.substring(i, j);
    }

    private static int parseBrightness(String line, int fallback) {
        Matcher m = P_NUMBER.matcher(line == null ? "" : line);
        if (!m.find()) return fallback;
        try {
            float f = Float.parseFloat(m.group(1));
            if (f > 1.5f) f = f / 100f;       // in case an OEM reports 0..255 / 0..100
            return clamp(Math.round(f * 100f), 1, 100);
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static int parseFocus(String text) {
        if (text == null) return -1;
        int i = text.indexOf("FocusedDisplayId");
        if (i < 0) return -1;
        int j = i + "FocusedDisplayId".length();
        while (j < text.length() && (text.charAt(j) == ':' || text.charAt(j) == ' ' || text.charAt(j) == '=')) j++;
        int start = j;
        while (j < text.length() && Character.isDigit(text.charAt(j)) && j - start < 3) j++;
        if (j == start) return -1;
        try { return Integer.parseInt(text.substring(start, j)); } catch (Throwable ignored) { return -1; }
    }

    private static boolean isInt(String s) {
        if (s == null) return false;
        s = s.trim();
        if (s.isEmpty() || "null".equals(s)) return false;
        for (int i = 0; i < s.length(); i++) if (!Character.isDigit(s.charAt(i))) return false;
        return true;
    }

    private static int parseInt(String s, int def) {
        if (!isInt(s)) return def;
        try { return Integer.parseInt(s.trim()); } catch (Throwable ignored) { return def; }
    }

    // ------------------------------------------------------------------ native lower-panel toggle

    /**
     * Reads the vendor secondary-panel power switch without any shell call:
     * "1" = lower panel powered off, "0" = lower panel on, null = unknown.
     */
    public static String readNativeLowerSwitch() {
        try (BufferedReader br = new BufferedReader(new FileReader(NATIVE_BL_PATH))) {
            String s = br.readLine();
            if (s != null) {
                s = s.trim();
                if ("0".equals(s) || "1".equals(s)) return s;
            }
        } catch (Throwable ignored) { }
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            java.lang.reflect.Method m = sp.getMethod("get", String.class, String.class);
            Object v = m.invoke(null, PROP_NATIVE_SWITCH, "");
            if (v != null) {
                String s = String.valueOf(v).trim();
                if ("0".equals(s) || "1".equals(s)) return s;
            }
        } catch (Throwable ignored) { }
        return null;
    }

    public static boolean isNativeLowerOff() {
        return "1".equals(readNativeLowerSwitch());
    }

    /** Locates the controller input node (Retroid Pocket Controller -> /dev/input/eventN). */
    static String findControllerEventNode() {
        try (BufferedReader br = new BufferedReader(new FileReader("/proc/bus/input/devices"))) {
            String line;
            boolean match = false;
            while ((line = br.readLine()) != null) {
                if (line.startsWith("N: Name=")) {
                    match = line.contains("Retroid Pocket Controller");
                } else if (match && line.startsWith("H: Handlers=")) {
                    for (String tok : line.substring("H: Handlers=".length()).trim().split("\\s+")) {
                        if (tok.startsWith("event")) return "/dev/input/" + tok;
                    }
                }
            }
        } catch (Throwable ignored) { }
        return null;
    }

    /**
     * Replays the stock long-press-Home sequence (hold KEY_F24 on the controller input device) so
     * the vendor service performs the exact native 关闭/点亮副屏 toggle. Blocking.
     */
    public static boolean toggleLowerNative() {
        if (!ShizukuExec.hasPermission()) return false;
        String node = findControllerEventNode();
        if (node == null) node = "/dev/input/event8";
        ShizukuExec.Result r = ShizukuExec.exec(
                "sendevent " + node + " 1 " + KEY_F24 + " 1; sendevent " + node + " 0 0 0; sleep 1.2; "
                        + "sendevent " + node + " 1 " + KEY_F24 + " 0; sendevent " + node + " 0 0 0",
                6000);
        return r != null && r.code == 0;
    }

    /** Replays long-press-Home and waits until the secondary panel switch really flips. Blocking. */
    public static boolean toggleLowerNativeAndWait() {
        if (!ShizukuExec.hasPermission()) return false;
        String before = readNativeLowerSwitch();
        boolean ok = toggleLowerNative();
        if (!ok) return false;
        if (before == null) {
            sleep(300);
            return true;
        }
        for (int i = 0; i < 12; i++) {
            String now = readNativeLowerSwitch();
            if (now != null && !now.equals(before)) return true;
            sleep(100);
        }
        return false;
    }

    // ------------------------------------------------------------------ screen mode

    /** Applies 仅上屏 / 仅下屏 / 双屏亮屏 / 双屏全关 and remembers the chosen mode. Blocking. */
    public static boolean applyMode(Context c, int targetMode) {
        if (!ShizukuExec.hasPermission()) return false;
        int prev = savedMode(c);
        boolean ok;
        if (targetMode == MODE_UPPER_ONLY) {
            if (isLowerPanelOff(c)) {
                sp(c).edit().putInt(K_MODE, targetMode).apply();
                return true;
            }
            int b = readBrightness(c, Prefs.LOWER_DISPLAY);
            if (b > 0) storeBrightness(c, Prefs.LOWER_DISPLAY, b);
            if (readNativeLowerSwitch() != null && toggleLowerNativeAndWait()) {
                sp(c).edit().putInt(K_MODE, targetMode).apply();
                return true;
            }
            ShizukuExec.exec("cmd display power-off " + Prefs.LOWER_DISPLAY, 4000);
            sleep(120);
            ShizukuExec.exec("input -d " + Prefs.UPPER_DISPLAY + " keyevent 0", 3000);
            ok = true;
        } else if (targetMode == MODE_LOWER_ONLY) {
            if (isNativeLowerOff()) toggleLowerNativeAndWait();
            int b = readBrightness(c, Prefs.UPPER_DISPLAY);
            if (b > 0) storeBrightness(c, Prefs.UPPER_DISPLAY, b);
            ShizukuExec.exec("cmd display power-off " + Prefs.UPPER_DISPLAY, 4000);
            sleep(120);
            ok = true;
        } else if (targetMode == MODE_BOTH_OFF) {
            // "双屏关闭": turn the upper (default) display off, but keep the lower display on
            // at minimum brightness. Why not power the lower panel off too? Because once the
            // upper display is off, Android suspends the whole input subsystem — /dev/input
            // goes silent, accessibility stops delivering events, and the only way back is the
            // lid hall-switch. Keeping the lower panel alive (dimmed) keeps its touch controller
            // running, so a single tap on the lower screen can wake the upper panel back up.
            int b = readBrightness(c, Prefs.LOWER_DISPLAY);
            if (b > 0) storeBrightness(c, Prefs.LOWER_DISPLAY, b);
            applyBrightnessNow(c, Prefs.LOWER_DISPLAY, 0);          // minimum brightness, panel stays on
            int bu = readBrightness(c, Prefs.UPPER_DISPLAY);
            if (bu > 0) storeBrightness(c, Prefs.UPPER_DISPLAY, bu);
            ShizukuExec.exec("cmd display power-off " + Prefs.UPPER_DISPLAY, 4000);
            sleep(120);
            ok = true;
        } else {
            // Waking up (any mode != BOTH_OFF): power the upper display back on and restore both
            // panels' brightness.
            if (isNativeLowerOff()) {
                ok = toggleLowerNativeAndWait();
            } else if (prev == MODE_BOTH_OFF || prev == MODE_LOWER_ONLY) {
                ShizukuExec.exec("cmd display power-reset " + Prefs.UPPER_DISPLAY, 4000);
                sleep(150);
                applyBrightnessNow(c, Prefs.UPPER_DISPLAY, savedBrightness(c, Prefs.UPPER_DISPLAY));
                if (prev == MODE_BOTH_OFF) {
                    applyBrightnessNow(c, Prefs.LOWER_DISPLAY, savedBrightness(c, Prefs.LOWER_DISPLAY));
                }
                ok = true;
            } else if (prev == MODE_UPPER_ONLY || isLowerPanelOff(c)) {
                ShizukuExec.exec("cmd display power-reset " + Prefs.LOWER_DISPLAY, 4000);
                sleep(150);
                applyBrightnessNow(c, Prefs.LOWER_DISPLAY, savedBrightness(c, Prefs.LOWER_DISPLAY));
                ok = true;
            } else {
                ok = true;
            }
        }
        sp(c).edit().putInt(K_MODE, targetMode).apply();
        return ok;
    }

    /**
     * Wakes the lower screen while the console's 仅上屏 mode is active, restoring its remembered
     * brightness and returning to 双屏亮屏. Called from the console hotkey handler.
     */
    public static boolean wakeLowerFromUpperOnly(Context c) {
        if (!isLowerPanelOff(c)) return false;
        if (isNativeLowerOff() && toggleLowerNativeAndWait()) {
            sp(c).edit().putInt(K_MODE, MODE_BOTH).apply();
            return true;
        }
        ShizukuExec.exec("cmd display power-reset " + Prefs.LOWER_DISPLAY, 4000);
        sleep(120);
        applyBrightnessNow(c, Prefs.LOWER_DISPLAY, savedBrightness(c, Prefs.LOWER_DISPLAY));
        sp(c).edit().putInt(K_MODE, MODE_BOTH).apply();
        return true;
    }

    /** Cheap check used by the console hotkey (no shell call): true when the lower panel is dark. */
    public static boolean isLowerPanelOffFast(Context c) {
        String sw = readNativeLowerSwitch();
        if ("1".equals(sw)) return true;
        try {
            android.hardware.display.DisplayManager dm = (android.hardware.display.DisplayManager)
                    c.getSystemService(Context.DISPLAY_SERVICE);
            android.view.Display d = dm != null ? dm.getDisplay(Prefs.LOWER_DISPLAY) : null;
            if (d != null) {
                int st = d.getState();
                if (st == android.view.Display.STATE_OFF || st == android.view.Display.STATE_DOZE) return true;
            }
        } catch (Throwable ignored) { }
        // Only trust the remembered mode when the vendor switch cannot be read at all.
        return sw == null && savedMode(c) == MODE_UPPER_ONLY;
    }

    /** True when the lower panel is currently dark (also catches the native long-press-Home toggle). */
    public static boolean isLowerPanelOff(Context c) {
        if ("1".equals(readNativeLowerSwitch())) return true;
        if (isLowerPanelOffFast(c)) return true;
        if (!ShizukuExec.hasPermission()) return false;
        ShizukuExec.Result r = ShizukuExec.exec(
                "dumpsys display | grep -E 'DisplayDeviceInfo\\{\"内置屏幕'", 4000);
        if (r == null || r.out == null) return false;
        for (String raw : r.out.split("\n")) {
            String line = raw.trim();
            if (!line.contains("DisplayDeviceInfo") || !line.contains("内置屏幕#2")) continue;
            Matcher m = P_STATE.matcher(line);
            if (m.find() && "OFF".equals(m.group(1))) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ brightness

    /** Reads a display's current brightness (1..100), or -1 when unavailable. Blocking. */
    public static int readBrightness(Context c, int displayId) {
        ShizukuExec.Result r = ShizukuExec.exec("cmd display get-brightness " + displayId, 3000);
        Matcher m = P_NUMBER.matcher(r.out);
        if (!m.find()) return -1;
        try {
            float f = Float.parseFloat(m.group(1));
            if (f > 1.5f) f = f / 100f;
            return Math.round(f * 100f);
        } catch (Throwable ignored) {
            return -1;
        }
    }

    private static String brightnessValue(int pct) {
        return String.format(Locale.US, "%.2f", clamp(pct, 1, 100) / 100f);
    }

    private static void applyBrightnessNow(Context c, int displayId, int pct) {
        pct = clamp(pct, 1, 100);
        storeBrightness(c, displayId, pct);
        ShizukuExec.exec("service call display 36 i32 " + displayId + " f " + brightnessValue(pct), 4000);
    }

    /** Sets one screen's brightness (1..100%). Blocking. */
    public static boolean applyBrightness(Context c, int displayId, int pct) {
        if (!ShizukuExec.hasPermission()) return false;
        applyBrightnessNow(c, displayId, pct);
        return true;
    }

    /** Sets both screens to the same brightness (1..100%). Blocking. */
    public static boolean applyBrightnessBoth(Context c, int pct) {
        if (!ShizukuExec.hasPermission()) return false;
        pct = clamp(pct, 1, 100);
        storeBrightness(c, Prefs.UPPER_DISPLAY, pct);
        storeBrightness(c, Prefs.LOWER_DISPLAY, pct);
        String v = brightnessValue(pct);
        ShizukuExec.exec("service call display 36 i32 0 f " + v
                + "; service call display 36 i32 2 f " + v, 5000);
        return true;
    }

    // ------------------------------------------------------------------ volume

    /** Sets one screen's media volume. which = Prefs.UPPER_DISPLAY or Prefs.LOWER_DISPLAY. Blocking. */
    public static boolean applyVolume(Context c, int which, int value) {
        if (!ShizukuExec.hasPermission()) return false;
        boolean x3l = sp(c).getBoolean(K_X3L, false);
        if (which == Prefs.UPPER_DISPLAY) {
            int v = clamp(value, 0, 15);
            if (x3l) {
                ShizukuExec.exec("settings put system main_screen_volume_level_for_x3l " + v, 3000);
                saveLastVolume(c, which, v);
                return true;
            }
            AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                try {
                    int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, clamp(v, 0, max), 0);
                    // Verify it actually took effect; if the ROM blocks app-level volume writes,
                    // fall back to the media_session shell command.
                    int now = am.getStreamVolume(AudioManager.STREAM_MUSIC);
                    if (now == clamp(v, 0, max)) {
                        saveLastVolume(c, which, v);
                        return true;
                    }
                } catch (Throwable ignored) { }
            }
            ShizukuExec.exec("cmd media_session volume --stream 3 --set " + v, 3000);
            saveLastVolume(c, which, v);
            return true;
        }
        String key = x3l ? "secondary_screen_volume_level_for_x3l" : "secondary_screen_volume_level";
        int v = clamp(value, 0, 15);
        ShizukuExec.exec("settings put system " + key + " " + v, 3000);
        saveLastVolume(c, which, v);
        return true;
    }

    // ------------------------------------------------------------------ app task moving

    /**
     * Moves the foreground app between the two displays. Returns null on success, or a short
     * user-facing message on failure. Blocking.
     */
    public static String moveApps(Context c, int op) {
        if (!ShizukuExec.hasPermission()) return "需要 Shizuku 授权才能移动应用";
        Shell.RootTask upper = Shell.getTopVisibleAppTask(Prefs.UPPER_DISPLAY);
        Shell.RootTask lower = Shell.getTopVisibleAppTask(Prefs.LOWER_DISPLAY);
        if (op == MOVE_UPPER_TO_LOWER) {
            if (upper == null) return "上屏当前是桌面，没有可移动的应用";
            if (!Shell.moveStack(upper.rootId, Prefs.LOWER_DISPLAY)) return "移动失败，请重试";
            return null;
        }
        if (op == MOVE_LOWER_TO_UPPER) {
            if (lower == null) return "下屏当前是桌面，没有可移动的应用";
            if (!Shell.moveStack(lower.rootId, Prefs.UPPER_DISPLAY)) return "移动失败，请重试";
            return null;
        }
        // swap
        if (upper == null && lower == null) return "两块屏当前都是桌面";
        if (upper != null && lower != null) {
            if (upper.rootId == lower.rootId) return "两块屏显示的是同一个应用";
            if (!Shell.moveStack(upper.rootId, Prefs.LOWER_DISPLAY)) return "移动失败，请重试";
            if (!Shell.moveStack(lower.rootId, Prefs.UPPER_DISPLAY)) return "移动失败，部分完成";
        } else if (upper != null) {
            if (!Shell.moveStack(upper.rootId, Prefs.LOWER_DISPLAY)) return "移动失败，请重试";
        } else {
            if (!Shell.moveStack(lower.rootId, Prefs.UPPER_DISPLAY)) return "移动失败，请重试";
        }
        sleep(100);
        return null;
    }
}