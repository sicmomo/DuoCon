package com.duo.gestures;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.provider.Settings;
import android.text.TextUtils;

import java.util.Arrays;

/**
 * Shell-only diagnostic entry point (adb / Shizuku, uid 2000), used during development:
 *   adb shell am broadcast -a com.duo.gestures.CMD --es cmd state
 *   adb shell am broadcast -a com.duo.gestures.CMD --es cmd exec --es sh "am stack list"
 *   adb shell am broadcast -a com.duo.gestures.CMD --es cmd reqperm
 * Broadcasts from any other uid are ignored.
 */
public class CmdReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        int uid = getSentFromUid();
        // adb shell broadcasts arrive with uid -1 (unknown sender) or 2000; root is 0.
        if (uid != 2000 && uid != 0 && uid != -1) {
            LogBus.add("忽略来自 uid " + uid + " 的调试指令");
            return;
        }
        final Context app = context.getApplicationContext();
        LogBus.init(app);
        String cmd = intent.getStringExtra("cmd");
        if (cmd == null) return;
        switch (cmd) {
            case "state": {
                String a11y = null;
                try {
                    a11y = Settings.Secure.getString(app.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
                } catch (Throwable ignored) { }
                Prefs p = new Prefs(app);
                LogBus.add("STATE a11yEnabled=" + (!TextUtils.isEmpty(a11y) && a11y.contains("com.duo.gestures/"))
                        + " shizukuAlive=" + ShizukuExec.isBinderAlive()
                        + " shizukuGranted=" + ShizukuExec.hasPermission()
                        + " serviceRunning=" + (GestureService.instance != null)
                        + " master=" + p.masterEnabled()
                        + " lower=" + p.lowerEnabled()
                        + " swipe=" + p.swipeAction()
                        + " hold=" + p.holdAction()
                        + " back=" + p.backToggleEnabled()
                        + " shade=" + p.shadeEnabled()
                        + " topPill=" + p.showTopPill()
                        + " tiles=" + TextUtils.join(",", p.enabledTiles())
                        + " tileOrder=" + TextUtils.join(",", p.tileOrder())
                        + " dbl=" + p.backDoubleTapEnabled()
                        + " dblMs=" + p.backDoubleTapMs()
                        + " focusDisplay=" + Shell.getFocus().topFocusedDisplay
                        + " notifAccess=" + NotificationCollector.hasAccess(app)
                        + " notifConnected=" + NotificationCollector.isConnected()
                        + " notifCount=" + NotificationCollector.getNotifs().size());
                break;
            }
            case "shade": {
                final GestureService svc = GestureService.instance;
                if (svc == null) LogBus.add("诊断：无障碍服务未运行");
                else svc.debugShowShade();
                break;
            }
            case "backtap": {
                final GestureService svc = GestureService.instance;
                if (svc == null) LogBus.add("诊断：无障碍服务未运行");
                else svc.debugBackTap();
                break;
            }
            case "dbltap": {
                final GestureService svc = GestureService.instance;
                if (svc == null) {
                    LogBus.add("诊断：无障碍服务未运行");
                } else {
                    LogBus.add("诊断：模拟返回键双击");
                    svc.debugBackDoubleTap();
                }
                break;
            }
            case "focus": {
                final GestureService svc = GestureService.instance;
                if (svc == null) {
                    LogBus.add("诊断：无障碍服务未运行");
                } else {
                    Bg.post(svc::onBackDoubleTap);
                }
                break;
            }
            case "notifgrant": {
                Bg.post(() -> {
                    boolean ok = Shell.grantNotifListener();
                    LogBus.add("诊断：开启通知读取权限 → " + ok);
                });
                break;
            }
            case "tile": {
                // tile --es id wifi --es v on|off
                final String id = intent.getStringExtra("id");
                final boolean on = "on".equals(intent.getStringExtra("v"));
                Bg.post(() -> {
                    boolean ok = Shell.setQuickTile(id, on);
                    LogBus.add("诊断：快捷开关 " + id + " → " + on + " ok=" + ok);
                });
                break;
            }
            case "tiles": {
                // tiles --es order wifi,bt,... --es enabled wifi,dark,... --es reset 1
                Prefs p = new Prefs(app);
                if ("1".equals(intent.getStringExtra("reset"))) {
                    p.resetTiles();
                    LogBus.add("诊断：下拉菜单磁贴已恢复默认");
                }
                String order = intent.getStringExtra("order");
                if (order != null) {
                    p.setTileOrder(Arrays.asList(order.split(",")));
                }
                String enabled = intent.getStringExtra("enabled");
                if (enabled != null) {
                    p.setEnabledTiles(Arrays.asList(enabled.split(",")));
                }
                LogBus.add("诊断：下拉菜单磁贴 enabled=" + p.enabledTiles()
                        + " order=" + p.tileOrder());
                break;
            }
            case "reqperm":
                LogBus.add("诊断：请求 Shizuku 授权");
                ShizukuExec.requestPermission();
                break;
            case "a11y_on":
                Bg.post(() -> {
                    String ours = "com.duo.gestures/com.duo.gestures.GestureService";
                    String cur = Util.safe(ShizukuExec.exec("settings get secure enabled_accessibility_services", 5000).out).trim();
                    String next;
                    if (cur.isEmpty() || "null".equals(cur)) next = ours;
                    else if (cur.contains("com.duo.gestures/")) next = cur;
                    else next = cur + ":" + ours;
                    ShizukuExec.exec("settings put secure enabled_accessibility_services '" + next + "'", 5000);
                    ShizukuExec.exec("settings put secure accessibility_enabled 1", 5000);
                    LogBus.add("诊断：已写入无障碍服务设置 → " + next);
                });
                break;
            case "a11y_off":
                Bg.post(() -> {
                    String cur = Util.safe(ShizukuExec.exec("settings get secure enabled_accessibility_services", 5000).out).trim();
                    String next = cur.replace(":com.duo.gestures/com.duo.gestures.GestureService", "")
                            .replace("com.duo.gestures/com.duo.gestures.GestureService", "");
                    ShizukuExec.exec("settings put secure enabled_accessibility_services '" + next + "'", 5000);
                    LogBus.add("诊断：已移除无障碍服务 → " + next);
                });
                break;
            case "exec": {
                final String sh = intent.getStringExtra("sh");
                if (sh == null) break;
                LogBus.add("诊断 EXEC: " + sh);
                Bg.post(() -> {
                    ShizukuExec.Result r = ShizukuExec.exec(sh, 8000);
                    LogBus.add("EXEC 结果 code=" + r.code
                            + " out=" + Util.safe(r.out).trim().replace("\n", " ⏎ ")
                            + " err=" + Util.safe(r.err).trim().replace("\n", " ⏎ "));
                });
                break;
            }
            case "pad": {
                // simulate the lower-display gesture strip: pad --es g swipe|hold
                String g = intent.getStringExtra("g");
                final GestureService svc = GestureService.instance;
                if (svc == null) {
                    LogBus.add("诊断：无障碍服务未运行，无法模拟手势");
                } else {
                    LogBus.add("诊断：模拟下屏手势 " + g);
                    svc.debugPadGesture("hold".equals(g));
                }
                break;
            }
            case "toggle": {
                final GestureService svc = GestureService.instance;
                if (svc == null) {
                    LogBus.add("诊断：无障碍服务未运行，无法切屏");
                } else {
                    LogBus.add("诊断：切换当前焦点屏的应用");
                    Bg.post(svc::onBackLongPress);
                }
                break;
            }
            case "recents": {
                final GestureService svc = GestureService.instance;
                if (svc == null) LogBus.add("诊断：无障碍服务未运行");
                else svc.debugShowRecents();
                break;
            }
            case "pick": {
                // simulate a recents row action without touching the panel:
                //   pick --es pkg <package> --es act fg|move
                final GestureService svc = GestureService.instance;
                String pkg = intent.getStringExtra("pkg");
                final boolean move = "move".equals(intent.getStringExtra("act"));
                if (svc == null || pkg == null) {
                    LogBus.add("诊断：pick 需要服务运行与 pkg");
                    break;
                }
                LogBus.add("诊断：模拟最近任务 " + (move ? "移动 " : "切前台 ") + pkg);
                Bg.post(() -> {
                    for (Shell.RootTask t : Shell.getRootTasks()) {
                        if (pkg.equals(t.pkg) && Shell.isAppTask(t)) {
                            if (move) svc.moveRecent(t);
                            else svc.foregroundRecent(t);
                            return;
                        }
                    }
                    LogBus.add("诊断：未找到应用任务 " + pkg);
                });
                break;
            }
            case "backlong": {
                // simulate a BACK key hold of the given milliseconds through the real onKeyEvent logic
                final GestureService svc = GestureService.instance;
                if (svc == null) {
                    LogBus.add("诊断：无障碍服务未运行");
                    break;
                }
                long ms = 700;
                try { ms = Long.parseLong(Util.safe(intent.getStringExtra("ms")).trim()); } catch (Throwable ignored) { }
                LogBus.add("诊断：模拟返回键按住 " + ms + "ms（含真实释放时机）");
                svc.debugBackHold(ms);
                break;
            }
            default:
                LogBus.add("未知诊断指令：" + cmd);
                break;
        }
    }
}
