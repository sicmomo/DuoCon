package com.duo.gestures;

import android.content.ComponentName;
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
        public boolean visible;  // its top task is currently visible on screen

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
    private static final Pattern P_VISIBLE = Pattern.compile("\\bvisible=(true|false)\\b");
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
                    Matcher vm = P_VISIBLE.matcher(l);
                    if (vm.find()) cur.visible = "true".equals(vm.group(1));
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

    /** Recent app tasks ordered by z-order, with the apps currently on screen (foreground) first. */
    public static List<RootTask> getAppTasks() {
        List<RootTask> all = getRootTasks();
        List<RootTask> sorted = new ArrayList<>(all.size());
        List<RootTask> foreground = new ArrayList<>();
        List<RootTask> background = new ArrayList<>();
        // Both displays can each have one foreground app; keep visible tasks ahead of background ones.
        for (RootTask t : all) {
            if (!isAppTask(t)) continue;
            if (t.visible) foreground.add(t); else background.add(t);
        }
        sorted.addAll(foreground);
        sorted.addAll(background);
        List<RootTask> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (RootTask t : sorted) {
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

    /**
     * Top-most app root task living on the given display, ignoring which window currently has
     * input focus. Unlike {@link #getTopAppTask(int, Focus)} this still finds the app underneath
     * our non-focusable console overlay (the overlay has focus there, but is not a root task).
     */
    public static RootTask getTopVisibleAppTask(int displayId) {
        List<RootTask> tasks = getRootTasks();
        // Prefer the task that is actually visible on that screen. Never fall back to a hidden
        // background task: moving an invisible task looks like the button did nothing at all.
        for (RootTask t : tasks) {
            if (t.displayId == displayId && t.visible && isToggleableTask(t)) return t;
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

    /** Injects one key press (down + up) to the given display, used to replay a short press. */
    public static boolean keyEvent(int displayId, int keyCode) {
        ShizukuExec.Result r = ShizukuExec.exec(
                "input -d " + displayId + " keyevent " + keyCode, 5000);
        return r.code == 0;
    }

    public static boolean moveStack(int rootId, int targetDisplay) {
        ShizukuExec.Result r = ShizukuExec.exec("am display move-stack " + rootId + " " + targetDisplay, 8000);
        return r.code == 0 && !r.out.contains("Exception") && !r.err.contains("Exception");
    }

    public static boolean launchOnDisplay(String component, int displayId) {
        ShizukuExec.Result r = ShizukuExec.exec("am start --display " + displayId + " -n " + component, 8000);
        boolean failed = r.out.contains("Error") || r.err.contains("Exception") || r.out.contains("Exception");
        if (r.code != 0 || failed) return false;
        String pkg = component == null ? null : component.substring(0, Math.max(0, component.indexOf('/')));
        // A task that already existed on the other display is only *moved* here by `am start
        // --display`: the system drops it below whatever opaque task already sits on that display
        // (e.g. a secondary-home launcher), so it is launched but never shown. Bring it to the
        // front of this display's area when that happened.
        boolean visible = false;
        for (int i = 0; i < 3 && !visible; i++) {
            if (i > 0) sleep(220);
            visible = isTaskVisibleOnDisplay(pkg, displayId);
        }
        if (!visible) {
            ShizukuExec.exec("am start --display " + displayId
                    + " --activity-reorder-to-front -n " + component, 8000);
        }
        return true;
    }

    /**
     * True when a task of the given package sits on the given display and the system reports it as
     * visible. An existing task that was just moved to this display reports visible=false while an
     * opaque window above it (a secondary-home launcher, a presentation, …) keeps it covered.
     */
    public static boolean isTaskVisibleOnDisplay(String pkg, int displayId) {
        if (pkg == null || pkg.isEmpty()) return false;
        ShizukuExec.Result r = ShizukuExec.exec(
                "dumpsys activity activities | grep -E 'Display #|^  *\\* Task'", 8000);
        if (r.out == null || r.out.isEmpty()) return false;
        int display = -1;
        for (String raw : r.out.split("\n")) {
            String l = raw.trim();
            if (l.startsWith("Display #")) {
                int i = "Display #".length();
                int j = i;
                while (j < l.length() && Character.isDigit(l.charAt(j))) j++;
                display = j > i ? Integer.parseInt(l.substring(i, j)) : -1;
                continue;
            }
            if (display != displayId || !l.startsWith("* Task{")) continue;
            if (!l.contains(" " + pkg + " ") && !l.contains(":" + pkg + " ")) continue;
            if (l.contains("visible=true")) return true;
        }
        return false;
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Launcher activity of a package. After an app navigates into an inner activity (e.g. a game)
     * the stack's topActivity is usually not exported, so `am start -n topActivity` fails with a
     * SecurityException. Reordering the exported launcher activity brings the whole task forward.
     */
    public static String launcherComponent(String pkg) {
        if (pkg == null || pkg.isEmpty()) return null;
        ShizukuExec.Result r = ShizukuExec.exec(
                "cmd package resolve-activity --brief -a android.intent.action.MAIN "
                        + "-c android.intent.category.LAUNCHER " + pkg, 5000);
        if (r.out == null) return null;
        for (String raw : r.out.split("\n")) {
            String s = raw.trim();
            if (s.startsWith(pkg + "/") && s.length() > pkg.length() + 1) return s;
        }
        return null;
    }

    public static boolean bringToDisplay(RootTask t, int displayId) {
        if (t == null || t.component == null) return false;
        if (t.displayId == displayId) {
            String comp = t.component;
            String launcher = launcherComponent(t.pkg);
            if (launcher != null) comp = launcher;
            ShizukuExec.Result r = ShizukuExec.exec(
                    "am start --display " + displayId + " --activity-reorder-to-front -n " + comp, 8000);
            boolean failed = r.out.contains("Error") || r.err.contains("Exception") || r.out.contains("Exception");
            return r.code == 0 && !failed;
        }
        return moveStack(t.rootId, displayId);
    }

    /** The display id of the other screen (0 <-> 2, anything else falls back to the lower display). */
    public static int otherDisplay(int displayId) {
        return displayId == Prefs.UPPER_DISPLAY ? Prefs.LOWER_DISPLAY : Prefs.UPPER_DISPLAY;
    }

    /** True when the task with the given root id currently lives on the given display. */
    public static boolean isTaskOnDisplay(int rootId, int displayId) {
        for (RootTask t : getRootTasks()) {
            if (t.rootId == rootId) return t.displayId == displayId;
        }
        return false;
    }

    /** True when both component strings point at the same package + activity class. */
    public static boolean sameActivity(String compA, String compB) {
        try {
            ComponentName a = ComponentName.unflattenFromString(Util.safe(compA));
            ComponentName b = ComponentName.unflattenFromString(Util.safe(compB));
            return a != null && b != null
                    && a.getPackageName().equals(b.getPackageName())
                    && a.getClassName().equals(b.getClassName());
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Packages that own a visible PRESENTATION window on the given display. Such windows sit above
     * every normal app window, so apps launched underneath stay hidden (e.g. dual-screen games
     * like Peanuts Native draw their companion UI on the lower display this way).
     */
    public static List<String> presentationPackagesOnDisplay(int displayId) {
        List<String> out = new ArrayList<>();
        ShizukuExec.Result r = ShizukuExec.exec(
                "dumpsys window windows | grep -E 'Window #|mDisplayId=|package=|mAttrs=|isOnScreen='", 8000);
        int disp = -1;
        String pkg = null;
        boolean pres = false;
        boolean on = false;
        for (String raw : r.out.split("\n")) {
            String l = raw.trim();
            if (l.startsWith("Window #")) {
                if (pres && on && disp == displayId && pkg != null && !out.contains(pkg)) out.add(pkg);
                disp = -1;
                pkg = null;
                pres = false;
                on = false;
                continue;
            }
            int di = l.indexOf("mDisplayId=");
            if (di >= 0) {
                int i = di + "mDisplayId=".length();
                int j = i;
                while (j < l.length() && Character.isDigit(l.charAt(j))) j++;
                if (j > i) {
                    try { disp = Integer.parseInt(l.substring(i, j)); } catch (Throwable ignored) { }
                }
                continue;
            }
            int pi = l.indexOf("package=");
            if (pi >= 0) {
                int i = pi + "package=".length();
                int j = i;
                while (j < l.length() && l.charAt(j) != ' ' && l.charAt(j) != '\t') j++;
                if (j > i) pkg = l.substring(i, j);
                continue;
            }
            if (l.contains("mAttrs=") && l.contains("ty=PRESENTATION")) {
                pres = true;
                continue;
            }
            if (l.startsWith("isOnScreen=true")) on = true;
        }
        if (pres && on && disp == displayId && pkg != null && !out.contains(pkg)) out.add(pkg);
        return out;
    }

    /** Brings an existing task to the foreground on the display where it currently lives. */
    public static boolean bringToFront(RootTask t) {
        if (t == null || t.component == null) return false;
        return bringToDisplay(t, t.displayId);
    }

    /**
     * Removes the task from recents (same effect as swiping it away on the system recents screen).
     * On this platform the root task id equals the task id for normal app tasks.
     */
    public static boolean removeTask(RootTask t) {
        if (t == null || t.rootId <= 0) return false;
        ShizukuExec.Result r = ShizukuExec.exec("am stack remove " + t.rootId, 8000);
        boolean failed = r.out.contains("Exception") || r.err.contains("Exception") || r.out.contains("Error");
        return r.code == 0 && !failed;
    }

    // ------------------------------------------------------------------ focus display

    /**
     * Makes the given display the system's top-focused display (the one that receives physical
     * controller / key input). A harmless KEYCODE_UNKNOWN injected on that display is enough for
     * the input dispatcher to move focus there, without any app-visible side effect.
     */
    public static boolean focusDisplay(int displayId) {
        ShizukuExec.Result r = ShizukuExec.exec("input -d " + displayId + " keyevent 0", 5000);
        return r.code == 0;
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
