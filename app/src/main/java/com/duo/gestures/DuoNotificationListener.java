package com.duo.gestures;

import android.app.Notification;
import android.content.Context;
import android.graphics.drawable.Icon;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Optional notification access: keeps a snapshot of the active app notification small icons so the
 * pull-down panel can show them next to the system status chips. Requires the user to enable
 * "通知使用权" for this app in system settings.
 */
public class DuoNotificationListener extends NotificationListenerService {

    public static final class Entry {
        public final String pkg;
        public final Icon icon;
        public final long time;

        Entry(String pkg, Icon icon, long time) {
            this.pkg = pkg;
            this.icon = icon;
            this.time = time;
        }
    }

    private static final int MAX_ICONS = 12;
    private static volatile List<Entry> snapshot = new ArrayList<>();

    public static List<Entry> snapshot() {
        return snapshot;
    }

    /** True when the system binds our notification listener (user granted notification access). */
    public static boolean isEnabled(Context c) {
        try {
            String s = Settings.Secure.getString(c.getContentResolver(),
                    "enabled_notification_listeners");
            if (s == null) return false;
            String me = c.getPackageName();
            for (String part : s.split(":")) {
                if (part.startsWith(me + "/")) return true;
            }
        } catch (Throwable ignored) { }
        return false;
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        refresh();
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        refresh();
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        refresh();
    }

    private void refresh() {
        List<Entry> out = new ArrayList<>();
        try {
            StatusBarNotification[] arr = getActiveNotifications();
            if (arr != null) {
                List<StatusBarNotification> list = new ArrayList<>();
                for (StatusBarNotification sbn : arr) {
                    if (sbn == null || sbn.getNotification() == null) continue;
                    if ((sbn.getNotification().flags & Notification.FLAG_GROUP_SUMMARY) != 0) continue;
                    if (getPackageName().equals(sbn.getPackageName())) continue;
                    if (sbn.getNotification().getSmallIcon() == null) continue;
                    list.add(sbn);
                }
                Collections.sort(list, (a, b) -> Long.compare(b.getPostTime(), a.getPostTime()));
                Map<String, Entry> seen = new LinkedHashMap<>();
                for (StatusBarNotification sbn : list) {
                    String pkg = sbn.getPackageName();
                    if (seen.containsKey(pkg)) continue;
                    seen.put(pkg, new Entry(pkg, sbn.getNotification().getSmallIcon(), sbn.getPostTime()));
                    if (seen.size() >= MAX_ICONS) break;
                }
                out.addAll(seen.values());
            }
        } catch (Throwable ignored) { }
        snapshot = out;
        GestureService.onNotificationIconsChanged();
    }
}
