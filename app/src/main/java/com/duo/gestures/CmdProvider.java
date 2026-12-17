package com.duo.gestures;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;
import android.provider.Settings;
import android.text.TextUtils;

/**
 * Shell-only diagnostic entry point (adb / Shizuku, uid 2000), used during development:
 *   adb shell content call --uri content://com.duo.gestures.cmd --method state
 *   adb shell content call --uri content://com.duo.gestures.cmd --method exec --arg "am stack list"
 * Calls from any other uid are rejected.
 */
public class CmdProvider extends ContentProvider {

    private static final String[] METHODS = {"state", "reqperm", "a11y_on", "exec"};

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        Bundle out = new Bundle();
        int uid = Binder.getCallingUid();
        if (uid != Process.SHELL_UID && uid != Process.ROOT_UID) {
            out.putString("error", "forbidden uid " + uid);
            return out;
        }
        final android.content.Context app = getContext().getApplicationContext();
        switch (method == null ? "" : method) {
            case "state": {
                LogBus.init(app);
                String a11y = null;
                try {
                    a11y = Settings.Secure.getString(app.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
                } catch (Throwable ignored) { }
                Prefs p = new Prefs(app);
                String s = "a11yEnabled=" + (!TextUtils.isEmpty(a11y) && a11y.contains("com.duo.gestures/"))
                        + " shizukuAlive=" + ShizukuExec.isBinderAlive()
                        + " shizukuGranted=" + ShizukuExec.hasPermission()
                        + " serviceRunning=" + (GestureService.instance != null)
                        + " master=" + p.masterEnabled()
                        + " lower=" + p.lowerEnabled()
                        + " swipe=" + p.swipeAction()
                        + " hold=" + p.holdAction();
                LogBus.add("STATE " + s);
                out.putString("result", s);
                break;
            }
            case "reqperm":
                LogBus.init(app);
                ShizukuExec.requestPermission();
                out.putString("result", "requested");
                break;
            case "a11y_on": {
                LogBus.init(app);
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
                out.putString("result", "scheduled");
                break;
            }
            case "exec": {
                LogBus.init(app);
                final String sh = arg;
                if (sh == null) {
                    out.putString("error", "missing --arg command");
                    break;
                }
                LogBus.add("诊断 EXEC: " + sh);
                Bg.post(() -> {
                    ShizukuExec.Result r = ShizukuExec.exec(sh, 8000);
                    LogBus.add("EXEC 结果 code=" + r.code
                            + " out=" + Util.safe(r.out).trim().replace("\n", " ⏎ ")
                            + " err=" + Util.safe(r.err).trim().replace("\n", " ⏎ "));
                });
                out.putString("result", "scheduled");
                break;
            }
            default:
                out.putString("error", "unknown method; supported: " + TextUtils.join(",", METHODS));
                break;
        }
        return out;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public String getType(Uri uri) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
