package com.duo.gestures;

import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Configuration;

/**
 * Collects system status shown in the pull-down panel strip (Wi-Fi, VPN, wireless debugging,
 * Bluetooth, DND, airplane mode, location, rotation lock, dark mode).
 * Shell queries run through Shizuku on a background thread; the app's own configuration is
 * read directly when Shizuku is not available.
 */
public final class StatusProbe {
    private StatusProbe() {}

    public static final class Status {
        public boolean available;
        public boolean wifiOn, wifiConnected;
        public String wifiSsid = "";
        public boolean vpnOn;
        public String vpnPkg = "", vpnLabel = "";
        public boolean wirelessDebugOn, adbConnected;
        public boolean btOn, dndOn, airplaneOn, locationOn, autoRotate, darkMode;
    }

    /** Blocking: call from a background thread. */
    public static Status probe(Context ctx) {
        Status s = new Status();
        try {
            int ui = ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
            s.darkMode = ui == Configuration.UI_MODE_NIGHT_YES;
        } catch (Throwable ignored) { }
        if (!ShizukuExec.hasPermission()) return s;

        String cmd = "WIFI=$(cmd wifi status 2>/dev/null | grep -m1 -E 'Wifi is connected');"
                + "if [ -z \"$WIFI\" ]; then WIFI=$(cmd wifi status 2>/dev/null | grep -m1 -E 'Wifi is (enabled|disabled)'); fi;"
                + "echo \"WIFI=$WIFI\";"
                + "echo \"VPN=$(dumpsys connectivity 2>/dev/null | grep -m1 -o 'VPN CONNECTED extra: VPN:[^}]*')\";"
                + "echo \"WDBG=$(settings get global adb_wifi_enabled)\";"
                + "echo \"ADB=$(dumpsys adb 2>/dev/null | grep -m1 'connected_to_adb=')\";"
                + "echo \"BT=$(settings get global bluetooth_on)\";"
                + "echo \"ZEN=$(settings get global zen_mode)\";"
                + "echo \"AIR=$(settings get global airplane_mode_on)\";"
                + "echo \"LOC=$(settings get secure location_mode)\";"
                + "echo \"ROT=$(settings get system accelerometer_rotation)\";"
                + "echo \"NIGHT=$(cmd uimode night 2>/dev/null | head -1)\"";
        ShizukuExec.Result r = ShizukuExec.exec(cmd, 5000);
        if (r.code != 0 && r.out.trim().isEmpty()) return s;
        s.available = true;

        String wifi = "", vpn = "", adbLine = "", night = "";
        for (String raw : r.out.split("\n")) {
            String line = raw.trim();
            if (line.startsWith("WIFI=")) wifi = line.substring(5).trim();
            else if (line.startsWith("VPN=")) vpn = line.substring(4).trim();
            else if (line.startsWith("WDBG=")) s.wirelessDebugOn = "1".equals(line.substring(5).trim());
            else if (line.startsWith("ADB=")) adbLine = line.substring(4).trim();
            else if (line.startsWith("BT=")) s.btOn = "1".equals(line.substring(3).trim());
            else if (line.startsWith("ZEN=")) s.dndOn = !"0".equals(line.substring(4).trim());
            else if (line.startsWith("AIR=")) s.airplaneOn = "1".equals(line.substring(4).trim());
            else if (line.startsWith("LOC=")) s.locationOn = !"0".equals(line.substring(4).trim());
            else if (line.startsWith("ROT=")) s.autoRotate = "1".equals(line.substring(4).trim());
            else if (line.startsWith("NIGHT=")) night = line.substring(6).trim();
        }

        if (wifi.startsWith("Wifi is connected to")) {
            s.wifiOn = true;
            s.wifiConnected = true;
            int q1 = wifi.indexOf('"');
            int q2 = wifi.lastIndexOf('"');
            if (q1 >= 0 && q2 > q1) {
                s.wifiSsid = wifi.substring(q1 + 1, q2);
            }
        } else if (wifi.contains("Wifi is enabled")) {
            s.wifiOn = true;
        }

        if (!vpn.isEmpty()) {
            int i = vpn.indexOf("VPN:");
            if (i >= 0) {
                s.vpnPkg = vpn.substring(i + 4).trim();
            }
            if (!s.vpnPkg.isEmpty()) {
                s.vpnOn = true;
                s.vpnLabel = s.vpnPkg;
                try {
                    PackageManager pm = ctx.getPackageManager();
                    CharSequence cs = pm.getApplicationLabel(pm.getApplicationInfo(s.vpnPkg, 0));
                    if (cs != null && cs.length() > 0) s.vpnLabel = cs.toString();
                } catch (Throwable ignored) { }
            }
        }

        s.adbConnected = adbLine.endsWith("true");
        if (!night.isEmpty()) s.darkMode = night.toLowerCase(java.util.Locale.ROOT).contains("yes");
        return s;
    }
}
