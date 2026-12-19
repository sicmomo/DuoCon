package com.duo.gestures;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.provider.Settings;
import android.text.TextUtils;

import java.text.Collator;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Extra gesture action catalog:
 *  - key:&lt;KEYCODE_NAME&gt;  : inject a hardware key event on the lower display
 *  - tile:&lt;component&gt;     : click a Quick Settings TileService (system or app provided)
 *  - sys:&lt;id&gt;              : toggle a system switch or run a system shortcut via shell
 */
public final class Actions {
    private Actions() {}

    public static final String PREFIX_KEY = "key:";
    public static final String PREFIX_TILE = "tile:";
    public static final String PREFIX_SYS = "sys:";

    // ------------------------------------------------------------------ key mapping

    public static final String[] KEY_NAMES = {
            "KEYCODE_BACK", "KEYCODE_HOME", "KEYCODE_APP_SWITCH", "KEYCODE_MENU", "KEYCODE_ENTER",
            "KEYCODE_DPAD_UP", "KEYCODE_DPAD_DOWN", "KEYCODE_DPAD_LEFT", "KEYCODE_DPAD_RIGHT",
            "KEYCODE_DEL",
            "KEYCODE_VOLUME_UP", "KEYCODE_VOLUME_DOWN", "KEYCODE_VOLUME_MUTE",
            "KEYCODE_MEDIA_PLAY_PAUSE", "KEYCODE_MEDIA_NEXT", "KEYCODE_MEDIA_PREVIOUS", "KEYCODE_MEDIA_STOP",
            "KEYCODE_BRIGHTNESS_UP", "KEYCODE_BRIGHTNESS_DOWN",
            "KEYCODE_POWER", "KEYCODE_SLEEP", "KEYCODE_WAKEUP",
            "KEYCODE_CAMERA", "KEYCODE_SEARCH", "KEYCODE_SYSRQ"
    };
    public static final int[] KEY_CODES = {
            4, 3, 187, 82, 66,
            19, 20, 21, 22,
            67,
            24, 25, 164,
            85, 87, 88, 86,
            221, 220,
            26, 223, 224,
            27, 84, 120
    };
    public static final String[] KEY_LABELS = {
            "返回", "主页", "最近任务", "菜单", "确认 / 回车",
            "方向键 上", "方向键 下", "方向键 左", "方向键 右",
            "删除 / 退格",
            "音量 +", "音量 -", "静音",
            "播放 / 暂停", "下一曲", "上一曲", "停止播放",
            "亮度 +", "亮度 -",
            "电源键", "休眠 / 锁屏", "唤醒",
            "相机键", "搜索键", "系统截屏键"
    };

    // ------------------------------------------------------------------ system switches / shortcuts

    public static final class SysDef {
        public final String id;
        public final String label;
        public final String desc;
        public final boolean toggle;

        SysDef(String id, String label, String desc, boolean toggle) {
            this.id = id;
            this.label = label;
            this.desc = desc;
            this.toggle = toggle;
        }
    }

    public static final SysDef[] SYS_DEFS = {
            new SysDef("wifi", "切换 Wi‑Fi", "打开 / 关闭 Wi‑Fi", true),
            new SysDef("bt", "切换蓝牙", "打开 / 关闭蓝牙", true),
            new SysDef("airplane", "切换飞行模式", "打开 / 关闭飞行模式", true),
            new SysDef("dnd", "切换勿扰模式", "打开 / 关闭勿扰模式", true),
            new SysDef("night", "切换深色模式", "打开 / 关闭深色主题", true),
            new SysDef("rotation", "切换自动旋转", "打开 / 关闭自动旋转（关闭时锁定竖屏）", true),
            new SysDef("location", "切换定位", "打开 / 关闭系统定位总开关", true),
            new SysDef("battery_saver", "切换省电模式", "打开 / 关闭省电模式", true),
            new SysDef("screenshot", "截屏", "截取当前下屏画面并保存到相册", false),
            new SysDef("sleep", "锁屏 / 息屏", "让屏幕休眠并锁屏", false),
            new SysDef("blackout", "黑屏待机", "屏幕变黑待机，双击任意屏幕亮屏（屏幕保持最低亮度常亮，非真正息屏）", false),
            new SysDef("power_menu", "电源菜单", "长按电源键弹出电源菜单", false),
            new SysDef("notifications", "展开通知栏", "拉下系统通知栏", false),
            new SysDef("quick_settings", "展开快捷设置", "拉下系统快捷设置面板", false),
            new SysDef("collapse", "收起面板", "收起通知栏 / 快捷设置面板", false),
            new SysDef("open_settings", "打开系统设置", "在下屏打开系统设置", false)
    };

    public static SysDef findSys(String id) {
        if (id == null) return null;
        for (SysDef d : SYS_DEFS) {
            if (d.id.equals(id)) return d;
        }
        return null;
    }

    // ------------------------------------------------------------------ quick settings tiles

    public static final class TileEntry {
        public String component;
        public String label;
        public String appLabel;
        public boolean inPanel;
    }

    private static final String QS_TILE_ACTION = "android.service.quicksettings.action.QS_TILE";
    private static final Map<String, String> TILE_LABEL_CACHE = new HashMap<>();

    /** All installed TileService components (system / app provided), sorted by label. */
    public static List<TileEntry> listTiles(Context ctx) {
        List<TileEntry> out = new ArrayList<>();
        PackageManager pm = ctx.getPackageManager();
        List<ResolveInfo> ris;
        try {
            ris = pm.queryIntentServices(new Intent(QS_TILE_ACTION), PackageManager.GET_META_DATA);
        } catch (Throwable t) {
            return out;
        }
        Set<String> seen = new HashSet<>();
        Set<String> panel = panelTileComponents(ctx);
        for (ResolveInfo ri : ris) {
            if (ri == null || ri.serviceInfo == null) continue;
            ServiceInfo si = ri.serviceInfo;
            String pkg = si.packageName;
            String cls = si.name;
            if (TextUtils.isEmpty(pkg) || TextUtils.isEmpty(cls)) continue;
            String comp = pkg + "/" + cls;
            if (!seen.add(comp)) continue;
            TileEntry e = new TileEntry();
            e.component = comp;
            CharSequence tl = null;
            try { tl = ri.loadLabel(pm); } catch (Throwable ignored) { }
            e.label = tl == null ? "" : tl.toString().trim();
            try {
                CharSequence al = si.applicationInfo == null ? null : si.applicationInfo.loadLabel(pm);
                e.appLabel = al == null ? pkg : al.toString().trim();
            } catch (Throwable t) {
                e.appLabel = pkg;
            }
            if (e.label.isEmpty()) e.label = e.appLabel;
            e.inPanel = panel.contains(comp);
            out.add(e);
        }
        final Collator collator = Collator.getInstance(Locale.CHINA);
        out.sort((a, b) -> collator.compare(a.label + a.component, b.label + b.component));
        return out;
    }

    /** Components currently present in the Quick Settings panel (Settings.Secure "sysui_qs_tiles"). */
    public static Set<String> panelTileComponents(Context ctx) {
        Set<String> out = new HashSet<>();
        try {
            String raw = Settings.Secure.getString(ctx.getContentResolver(), "sysui_qs_tiles");
            if (raw == null) return out;
            for (String spec : raw.split(",")) {
                String s = spec.trim();
                if (!s.startsWith("custom(") || !s.endsWith(")")) continue;
                String inner = s.substring("custom(".length(), s.length() - 1).trim();
                ComponentName cn = ComponentName.unflattenFromString(inner);
                if (cn != null) out.add(cn.getPackageName() + "/" + cn.getClassName());
            }
        } catch (Throwable ignored) { }
        return out;
    }

    public static String tileLabel(Context ctx, String component) {
        if (component == null) return "";
        synchronized (TILE_LABEL_CACHE) {
            String cached = TILE_LABEL_CACHE.get(component);
            if (cached != null) return cached;
        }
        String label = null;
        try {
            ComponentName cn = ComponentName.unflattenFromString(component);
            if (cn != null) {
                PackageManager pm = ctx.getPackageManager();
                ServiceInfo si = pm.getServiceInfo(cn, 0);
                CharSequence cs = si.loadLabel(pm);
                if (cs != null) label = cs.toString().trim();
            }
        } catch (Throwable ignored) { }
        if (label == null || label.isEmpty()) label = "磁贴";
        synchronized (TILE_LABEL_CACHE) {
            TILE_LABEL_CACHE.put(component, label);
        }
        return label;
    }

    // ------------------------------------------------------------------ validation / labels

    public static boolean isValidAction(String action) {
        if (action == null) return false;
        if (action.startsWith(PREFIX_KEY)) {
            return keyIndex(action.substring(PREFIX_KEY.length())) >= 0;
        }
        if (action.startsWith(PREFIX_SYS)) {
            return findSys(action.substring(PREFIX_SYS.length())) != null;
        }
        if (action.startsWith(PREFIX_TILE)) {
            String comp = action.substring(PREFIX_TILE.length());
            return ComponentName.unflattenFromString(comp) != null;
        }
        return false;
    }

    public static int keyIndex(String name) {
        if (name == null) return -1;
        for (int i = 0; i < KEY_NAMES.length; i++) {
            if (KEY_NAMES[i].equals(name)) return i;
        }
        return -1;
    }

    public static String keyNameOf(int code) {
        for (int i = 0; i < KEY_CODES.length; i++) {
            if (KEY_CODES[i] == code) return KEY_NAMES[i];
        }
        return null;
    }

    /** Human readable label for a key: / tile: / sys: action. */
    public static String label(Context ctx, String action) {
        if (action == null) return "原生动作";
        if (action.startsWith(PREFIX_KEY)) {
            int idx = keyIndex(action.substring(PREFIX_KEY.length()));
            return "按键 · " + (idx >= 0 ? KEY_LABELS[idx] : "未知按键");
        }
        if (action.startsWith(PREFIX_SYS)) {
            SysDef d = findSys(action.substring(PREFIX_SYS.length()));
            return "系统 · " + (d != null ? d.label : "未知选项");
        }
        if (action.startsWith(PREFIX_TILE)) {
            return "磁贴 · " + tileLabel(ctx, action.substring(PREFIX_TILE.length()));
        }
        return "原生动作";
    }

    // ------------------------------------------------------------------ execution (blocking: background thread)

    /**
     * Runs an action and returns a short feedback message to show on the lower display
     * (null when no prompt is appropriate, e.g. the screen is about to turn off).
     */
    public static String run(Context ctx, String action, int displayId) {
        if (action == null) return null;
        // Blackout standby is an in-app overlay action and needs no Shizuku permission.
        if (action.equals(PREFIX_SYS + "blackout")) {
            GestureService.enterBlackoutFromAction();
            return null;
        }
        if (!ShizukuExec.hasPermission()) return "需要 Shizuku 授权";
        if (action.startsWith(PREFIX_KEY)) {
            return runKey(action.substring(PREFIX_KEY.length()), displayId);
        }
        if (action.startsWith(PREFIX_TILE)) {
            return runTile(ctx, action.substring(PREFIX_TILE.length()));
        }
        if (action.startsWith(PREFIX_SYS)) {
            return runSys(action.substring(PREFIX_SYS.length()), displayId);
        }
        return null;
    }

    private static String runKey(String name, int displayId) {
        int idx = keyIndex(name);
        if (idx < 0) return null;
        int code = KEY_CODES[idx];
        String cmd = displayId >= 0
                ? "input -d " + displayId + " keyevent " + code
                : "input keyevent " + code;
        ShizukuExec.Result r = ShizukuExec.exec(cmd, 5000);
        String label = "按键 · " + KEY_LABELS[idx];
        return r.code == 0 ? label : label + "（失败）";
    }

    private static String runTile(Context ctx, String component) {
        if (ComponentName.unflattenFromString(component) == null) return null;
        String label = ctx != null ? tileLabel(ctx, component) : "磁贴";
        if (ctx != null && !panelTileComponents(ctx).contains(component)) {
            return "磁贴 · " + label + "（未加入快捷设置面板）";
        }
        ShizukuExec.Result r = ShizukuExec.exec("cmd statusbar click-tile " + component, 5000);
        return r.code == 0 ? "磁贴 · " + label : "磁贴 · " + label + "（点击失败）";
    }

    private static String read(String cmd) {
        ShizukuExec.Result r = ShizukuExec.exec(cmd, 4000);
        return r.out == null ? "" : r.out.trim();
    }

    private static String onOff(String label, boolean on) {
        return label + (on ? " 已开启" : " 已关闭");
    }

    private static String runSys(String id, int displayId) {
        switch (id) {
            case "wifi": {
                boolean on = "1".equals(read("settings get global wifi_on"));
                ShizukuExec.Result r = ShizukuExec.exec("cmd wifi set-wifi-enabled " + (on ? "disabled" : "enabled"), 6000);
                return r.code == 0 ? onOff("Wi‑Fi", !on) : "Wi‑Fi 切换失败";
            }
            case "bt": {
                boolean on = "1".equals(read("settings get global bluetooth_on"));
                ShizukuExec.Result r = ShizukuExec.exec("cmd bluetooth_manager " + (on ? "disable" : "enable"), 6000);
                return r.code == 0 ? onOff("蓝牙", !on) : "蓝牙切换失败";
            }
            case "airplane": {
                boolean on = "1".equals(read("settings get global airplane_mode_on"));
                ShizukuExec.Result r = ShizukuExec.exec("cmd connectivity airplane-mode " + (on ? "disable" : "enable"), 6000);
                return r.code == 0 ? onOff("飞行模式", !on) : "飞行模式切换失败";
            }
            case "dnd": {
                boolean on = !"0".equals(read("settings get global zen_mode"));
                ShizukuExec.Result r = ShizukuExec.exec("cmd notification set_dnd " + (on ? "off" : "on"), 4000);
                return r.code == 0 ? onOff("勿扰模式", !on) : "勿扰模式切换失败";
            }
            case "night": {
                boolean on = read("cmd uimode night").toLowerCase(Locale.ROOT).contains("yes");
                ShizukuExec.Result r = ShizukuExec.exec("cmd uimode night " + (on ? "no" : "yes"), 4000);
                GestureService.scheduleSecondBackReapply();
                return r.code == 0 ? onOff("深色模式", !on) : "深色模式切换失败";
            }
            case "rotation": {
                boolean on = "1".equals(read("settings get system accelerometer_rotation"));
                ShizukuExec.Result r;
                if (on) {
                    r = ShizukuExec.exec("settings put system accelerometer_rotation 0; settings put system user_rotation 0", 4000);
                } else {
                    r = ShizukuExec.exec("settings put system accelerometer_rotation 1", 4000);
                }
                GestureService.scheduleSecondBackReapply();
                if (r.code != 0) return "自动旋转切换失败";
                return on ? "自动旋转 已关闭（锁定竖屏）" : "自动旋转 已开启";
            }
            case "location": {
                boolean on = read("cmd location is-location-enabled").toLowerCase(Locale.ROOT).contains("true");
                ShizukuExec.Result r = ShizukuExec.exec("cmd location set-location-enabled " + (on ? "false" : "true"), 4000);
                return r.code == 0 ? onOff("定位", !on) : "定位切换失败";
            }
            case "battery_saver": {
                boolean on = "1".equals(read("settings get global low_power"));
                ShizukuExec.Result r = ShizukuExec.exec("cmd power set-mode " + (on ? "0" : "1"), 4000);
                return r.code == 0 ? onOff("省电模式", !on) : "省电模式切换失败";
            }
            case "screenshot": {
                String cmd = displayId >= 0
                        ? "input -d " + displayId + " keyevent 120"
                        : "input keyevent 120";
                ShizukuExec.Result r = ShizukuExec.exec(cmd, 5000);
                return r.code == 0 ? "已截屏" : "截屏失败";
            }
            case "sleep":
                ShizukuExec.exec("input keyevent 223", 3000);
                return null;
            case "blackout":
                GestureService.enterBlackoutFromAction();
                return null;
            case "power_menu":
                ShizukuExec.exec("input keyevent --longpress 26", 4000);
                return null;
            case "notifications": {
                ShizukuExec.Result r = ShizukuExec.exec("cmd statusbar expand-notifications", 3000);
                return r.code == 0 ? "通知栏" : "操作失败";
            }
            case "quick_settings": {
                ShizukuExec.Result r = ShizukuExec.exec("cmd statusbar expand-settings", 3000);
                return r.code == 0 ? "快捷设置" : "操作失败";
            }
            case "collapse": {
                ShizukuExec.Result r = ShizukuExec.exec("cmd statusbar collapse", 3000);
                return r.code == 0 ? "已收起面板" : "操作失败";
            }
            case "open_settings": {
                String cmd = displayId >= 0
                        ? "am start --display " + displayId + " -a android.settings.SETTINGS"
                        : "am start -a android.settings.SETTINGS";
                ShizukuExec.Result r = ShizukuExec.exec(cmd, 6000);
                return r.code == 0 ? "已打开系统设置" : "打开设置失败";
            }
            default:
                return null;
        }
    }
}
