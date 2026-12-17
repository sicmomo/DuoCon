package com.duo.gestures;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses ActivityManager / WindowManager dumps and issues per-display commands via Shizuku.
 * All methods are blocking and must be called from a background thread.
 */
public final class Shell {
    private Shell() {}

    /** Packages that are never treated as "an app" (launchers, system UI). */
    private static final Set<String> SYSTEM_PKGS = new HashSet<>(Arrays.asList(
            "com.android.launcher3", "com.retroidpocket.gamelauncher", "com.android.systemui", "android"));

    /** Additionally excluded from the recents panel. */
    private static final Set<String> RECENTS_EXCLUDED = new HashSet<>(SYSTEM_PKGS);
    static { RECENTS_EXCLUDED.add("com.duo.gestures"); }

    public static class RootTask {
        public int rootId;
        public int displayId;
        public String type = "";
        public int taskId = -1;
        public String pkg;
        public String cls;
        public String component; // pkg/cls

        public String label(Context c) {
            if (pkg == null) return "未知应用";
            try {
                PackageManager pm = c.getPackageManager();
                return String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)));
            } catch (Throwable t) {
                return pkg;
            }
        }
    }

    public static class Focus {
        public int topFocusedDisplay = -1;
        public final Map<Integer, String> focusPkg = new HashMap<>();
        public final Map<Integer, String> focusCls = new HashMap<>();
    }

    public static class AppEntry {
        public String label;
        public String component;
    }

    private static final Pattern P_ROOT = Pattern.compile("^RootTask id=(\\d+)\\b.*\\bdisplayId=(\\d+)");
    private static final Pattern P_TYPE = Pattern.compile("mActivityType=([A-Za-z_]+)");
    private static final Pattern P_TASK = Pattern.compile("taskId=(\\d+):\\s+(\\S+)\\s+bounds=.*?topActivity=ComponentInfo\\{([^/}]+)/([^}]*)\\}");
    private static final Pattern P_DISPLAY = Pattern.compile("Display: mDisplayId=(\\d+)");
    private static final Pattern P_FOCUS = Pattern.compile("mCurrentFocus=Window\\{[0-9a-f]+\\s+u\\d+\\s+([^/}\\s]+)/([^}\\s]+)\\}");
    private static final Pattern P_TOP = Pattern.compile("mTopFocusedDisplayId=(-?\\d+)");

    /** Parses `am stack list` into root tasks (one entry per RootTask, with its first task's app). */
    public static List<RootTask> getRootTasks() {
        List<RootTask> list = new ArrayList<>();
        ShizukuExec.Result r = ShizukuExec.exec("am stack list", 8000);
        if (r.out.isEmpty()) return list;
        RootTask cur = null;
        for (String raw : r.out.split("\n")) {
            String l = raw.trim();
            if (l.isEmpty()) continue;
            if (l.startsWith("RootTask id=")) {
                Matcher m = P_ROOT.matcher(l);
                if (m.find()) {
                    cur = new RootTask();
                    cur.rootId = Integer.parseInt(m.group(1));
                    cur.displayId = Integer.parseInt(m.group(2));
                    list.add(cur);
                }
                continue;
            }
            if (cur == null) continue;
            if (cur.type.isEmpty() && l.startsWith("configuration=")) {
                Matcher tm = P_TYPE.matcher(l);
                if (tm.find()) cur.type = tm.group(1);
                continue;
            }
            if (cur.taskId == -1 && l.startsWith("taskId=")) {
                Matcher km = P_TASK.matcher(l);
                if (km.find()) {
                    cur.taskId = Integer.parseInt(km.group(1));
                    cur.pkg = km.group(3);
                    cur.cls = km.group(4);
                    cur.component = cur.pkg + "/" + cur.cls;
                }
            }
        }
        return list;
    }

    /** A normal full-screen app task (excludes home, recents, system tasks). */
    public static boolean isAppTask(RootTask t) {
        return t != null && "standard".equals(t.type) && t.component != null && t.pkg != null
                && !RECENTS_EXCLUDED.contains(t.pkg);
    }

    public static boolean isToggleableTask(RootTask t) {
        return t != null && "standard".equals(t.type) && t.component != null && t.pkg != null
                && !SYSTEM_PKGS.contains(t.pkg);
    }

    /** Recent app tasks ordered by z-order (top-most first), one per package. */
    public static List<RootTask> getAppTasks() {
        List<RootTask> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (RootTask t : getRootTasks()) {
            if (!isAppTask(t)) continue;
            if (seen.add(t.pkg)) out.add(t);
        }
        return out;
    }

    public static Focus getFocus() {
        Focus f = new Focus();
        ShizukuExec.Result r = ShizukuExec.exec(
                "dumpsys window | grep -E 'Display: mDisplayId=|mCurrentFocus=|mTopFocusedDisplayId=' | head -24", 8000);
        int curDisplay = -1;
        for (String raw : r.out.split("\n")) {
            String l = raw.trim();
            Matcher dm = P_DISPLAY.matcher(l);
            if (dm.find()) {
                curDisplay = Integer.parseInt(dm.group(1));
                continue;
            }
            Matcher fm = P_FOCUS.matcher(l);
            if (fm.find() && curDisplay >= 0) {
                f.focusPkg.put(curDisplay, fm.group(1));
                f.focusCls.put(curDisplay, fm.group(2));
                continue;
            }
            Matcher tm = P_TOP.matcher(l);
            if (tm.find()) f.topFocusedDisplay = Integer.parseInt(tm.group(1));
        }
        return f;
    }

    /** The app task currently shown on top of the given display, or null when that display shows home. */
    public static RootTask getTopAppTask(int displayId, Focus focus) {
        List<RootTask> tasks = getRootTasks();
        String fp = focus != null ? focus.focusPkg.get(displayId) : null;
        if (fp != null) {
            for (RootTask t : tasks) {
                if (t.displayId == displayId && isToggleableTask(t) && fp.equals(t.pkg)) return t;
            }
            return null; // focused window belongs to a launcher / system window
        }
        for (RootTask t : tasks) {
            if (t.displayId == displayId && isAppTask(t)) return t;
        }
        return null;
    }

    public static boolean home(int displayId) {
        ShizukuExec.Result r = ShizukuExec.exec("input -d " + displayId + " keyevent 3", 5000);
        return r.code == 0;
    }

    public static boolean back(int displayId) {
        ShizukuExec.Result r = ShizukuExec.exec("input -d " + displayId + " keyevent 4", 5000);
        return r.code == 0;
    }

    public static boolean moveStack(int rootId, int targetDisplay) {
        ShizukuExec.Result r = ShizukuExec.exec("am display move-stack " + rootId + " " + targetDisplay, 8000);
        return r.code == 0 && !r.out.contains("Exception") && !r.err.contains("Exception");
    }

    public static boolean launchOnDisplay(String component, int displayId) {
        ShizukuExec.Result r = ShizukuExec.exec("am start --display " + displayId + " -n " + component, 8000);
        boolean failed = r.out.contains("Error") || r.err.contains("Exception") || r.out.contains("Exception");
        return r.code == 0 && !failed;
    }

    public static boolean bringToDisplay(RootTask t, int displayId) {
        if (t == null || t.component == null) return false;
        if (t.displayId == displayId) {
            ShizukuExec.Result r = ShizukuExec.exec(
                    "am start --display " + displayId + " --activity-reorder-to-front -n " + t.component, 8000);
            boolean failed = r.out.contains("Error") || r.err.contains("Exception") || r.out.contains("Exception");
            return r.code == 0 && !failed;
        }
        return moveStack(t.rootId, displayId);
    }

    /** The display id of the other screen (0 <-> 2, anything else falls back to the lower display). */
    public static int otherDisplay(int displayId) {
        return displayId == Prefs.UPPER_DISPLAY ? Prefs.LOWER_DISPLAY : Prefs.UPPER_DISPLAY;
    }

    /** Brings an existing task to the foreground on the display where it currently lives. */
    public static boolean bringToFront(RootTask t) {
        if (t == null || t.component == null) return false;
        return bringToDisplay(t, t.displayId);
    }

    /** Moves a task to the other screen (and brings it to the foreground there). */
    public static boolean moveToOtherDisplay(RootTask t) {
        if (t == null) return false;
        return moveStack(t.rootId, otherDisplay(t.displayId));
    }

    // ------------------------------------------------------------------ focus display / quick settings / notifications

    /**
     * Makes the given display the system's top-focused display (the one that receives physical
     * controller / key input). A harmless KEYCODE_UNKNOWN injected on that display is enough for
     * the input dispatcher to move focus there, without any app-visible side effect.
     */
    public static boolean focusDisplay(int displayId) {
        ShizukuExec.Result r = ShizukuExec.exec("input -d " + displayId + " keyevent 0", 5000);
        return r.code == 0;
    }

    /** All quick tiles that can be placed on the lower pull-down panel, in default order. */
    public static final String[] ALL_TILE_IDS = {
            "wifi", "bt", "dnd", "airplane", "rotate", "dark", "location", "stayawake"
    };

    public static boolean isKnownTile(String id) {
        if (id == null) return false;
        for (String t : ALL_TILE_IDS) if (t.equals(id)) return true;
        return false;
    }

    public static class QuickState {
        public boolean wifi;
        public boolean bluetooth;
        public boolean dnd;
        public boolean airplane;
        public boolean autoRotate;
        public boolean darkMode;
        public boolean location;
        public boolean stayAwake;
        public int brightness = 128;
    }

    public static QuickState getQuickState() {
        QuickState s = new QuickState();
        ShizukuExec.Result r = ShizukuExec.exec(
                "echo wifi=$(settings get global wifi_on);"
                        + "echo bt=$(settings get global bluetooth_on);"
                        + "echo dnd=$(settings get global zen_mode);"
                        + "echo air=$(settings get global airplane_mode_on);"
                        + "echo rot=$(settings get system accelerometer_rotation);"
                        + "echo dark=$(settings get secure ui_night_mode);"
                        + "echo loc=$(settings get secure location_mode);"
                        + "echo stay=$(settings get global stay_on_while_plugged_in);"
                        + "echo bright=$(settings get system screen_brightness)", 6000);
        Map<String, String> m = new HashMap<>();
        for (String raw : r.out.split("\n")) {
            int i = raw.indexOf('=');
            if (i > 0) m.put(raw.substring(0, i).trim(), raw.substring(i + 1).trim());
        }
        s.wifi = "1".equals(m.get("wifi"));
        s.bluetooth = "1".equals(m.get("bt"));
        String dnd = m.get("dnd");
        s.dnd = dnd != null && !"null".equals(dnd) && !"0".equals(dnd);
        s.airplane = "1".equals(m.get("air"));
        s.autoRotate = !"0".equals(m.get("rot"));
        s.darkMode = "2".equals(m.get("dark"));
        String loc = m.get("loc");
        s.location = loc != null && !"null".equals(loc) && !"0".equals(loc);
        String stay = m.get("stay");
        s.stayAwake = stay != null && !"null".equals(stay) && !"0".equals(stay);
        try {
            s.brightness = Math.max(0, Math.min(255, Integer.parseInt(m.get("bright"))));
        } catch (Throwable ignored) { }
        return s;
    }

    /** Toggles one quick-settings tile; id is one of ALL_TILE_IDS. */
    public static boolean setQuickTile(String id, boolean on) {
        String cmd;
        switch (Util.safe(id)) {
            case "wifi":
                cmd = "cmd wifi set-wifi-enabled " + (on ? "enabled" : "disabled");
                break;
            case "bt":
                cmd = "cmd bluetooth_manager " + (on ? "enable" : "disable");
                break;
            case "dnd":
                cmd = "cmd notification set_dnd " + (on ? "on" : "off");
                break;
            case "airplane":
                cmd = "cmd connectivity airplane-mode " + (on ? "enable" : "disable");
                break;
            case "rotate":
                cmd = "settings put system accelerometer_rotation " + (on ? "1" : "0");
                break;
            case "dark":
                cmd = "cmd uimode night " + (on ? "yes" : "no");
                break;
            case "location":
                cmd = "cmd location set-location-enabled " + (on ? "true" : "false");
                break;
            case "stayawake":
                cmd = "settings put global stay_on_while_plugged_in " + (on ? "7" : "0");
                break;
            default:
                return false;
        }
        return ok(ShizukuExec.exec(cmd, 8000));
    }

    public static String tileLabel(String id) {
        switch (Util.safe(id)) {
            case "wifi":
                return "Wi-Fi";
            case "bt":
                return "蓝牙";
            case "dnd":
                return "勿扰模式";
            case "airplane":
                return "飞行模式";
            case "rotate":
                return "自动旋转";
            case "dark":
                return "深色模式";
            case "location":
                return "定位";
            case "stayawake":
                return "充电常亮";
            default:
                return id;
        }
    }

    public static boolean setBrightness(int value) {
        int v = Math.max(1, Math.min(255, value));
        return ok(ShizukuExec.exec(
                "settings put system screen_brightness_mode 0; settings put system screen_brightness " + v, 5000));
    }

    public static boolean grantNotifListener() {
        return ok(ShizukuExec.exec(
                "cmd notification allow_listener " + NotificationCollector.COMPONENT, 8000));
    }

    /** Component of the package's launcher activity, or null when it has none. */
    public static String launcherComponentFor(Context ctx, String pkg) {
        if (pkg == null) return null;
        try {
            Intent i = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
            if (i == null || i.getComponent() == null) return null;
            return i.getComponent().getPackageName() + "/" + i.getComponent().getClassName();
        } catch (Throwable t) {
            return null;
        }
    }

    private static boolean ok(ShizukuExec.Result r) {
        if (r == null || r.code != 0) return false;
        String o = Util.safe(r.out);
        String e = Util.safe(r.err);
        return !o.contains("Error") && !o.contains("Exception") && !e.contains("Exception");
    }

    /** Installed launcher apps for the "launch app" action picker. */
    public static List<AppEntry> getLauncherApps(Context ctx) {
        List<AppEntry> out = new ArrayList<>();
        PackageManager pm = ctx.getPackageManager();
        Intent i = new Intent(Intent.ACTION_MAIN, null);
        i.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> ris;
        try {
            ris = pm.queryIntentActivities(i, 0);
        } catch (Throwable t) {
            return out;
        }
        Set<String> seen = new HashSet<>();
        for (ResolveInfo ri : ris) {
            if (ri == null || ri.activityInfo == null) continue;
            String pkg = ri.activityInfo.packageName;
            if ("com.duo.gestures".equals(pkg)) continue;
            String comp = pkg + "/" + ri.activityInfo.name;
            if (!seen.add(comp)) continue;
            AppEntry e = new AppEntry();
            e.component = comp;
            CharSequence cs = ri.loadLabel(pm);
            e.label = cs == null ? pkg : cs.toString();
            out.add(e);
        }
        final Collator collator = Collator.getInstance(Locale.CHINA);
        out.sort((a, b) -> collator.compare(a.label, b.label));
        return out;
    }
}
