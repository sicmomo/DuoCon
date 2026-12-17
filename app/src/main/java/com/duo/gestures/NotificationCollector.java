package com.duo.gestures;

import android.app.Notification;
import android.content.Context;
import android.os.Bundle;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Reads active notifications for the lower pull-down panel.
 * Access is granted through the system notification-listener permission, which the app can turn on
 * via Shizuku (`cmd notification allow_listener ...`) or the system settings page.
 */
public class NotificationCollector extends NotificationListenerService {

    public static final String COMPONENT = "com.duo.gestures/com.duo.gestures.NotificationCollector";

    public static class Notif {
        public String key;
        public String pkg;
        public String appLabel;
        public String title;
        public String text;
        public long time;
    }

    public static volatile NotificationCollector instance;

    private static final List<Notif> ITEMS = new ArrayList<>();
    private static final List<Runnable> LISTENERS = new CopyOnWriteArrayList<>();

    // ------------------------------------------------------------------ service callbacks

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        instance = this;
        rebuild();
        LogBus.add("通知读取服务已连接");
        notifyChanged();
    }

    @Override
    public void onListenerDisconnected() {
        if (instance == this) instance = null;
        synchronized (ITEMS) {
            ITEMS.clear();
        }
        LogBus.add("通知读取服务已断开");
        notifyChanged();
        super.onListenerDisconnected();
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null) return;
        Notif n = from(this, sbn);
        synchronized (ITEMS) {
            removeKey(sbn.getKey());
            if (n != null) ITEMS.add(n);
            sortLocked();
        }
        notifyChanged();
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        if (sbn == null) return;
        synchronized (ITEMS) {
            removeKey(sbn.getKey());
        }
        notifyChanged();
    }

    // ------------------------------------------------------------------ static helpers

    private static void removeKey(String key) {
        for (int i = ITEMS.size() - 1; i >= 0; i--) {
            if (TextUtils.equals(ITEMS.get(i).key, key)) ITEMS.remove(i);
        }
    }

    private static void sortLocked() {
        Collections.sort(ITEMS, (a, b) -> Long.compare(b.time, a.time));
        while (ITEMS.size() > 30) ITEMS.remove(ITEMS.size() - 1);
    }

    private void rebuild() {
        List<Notif> fresh = new ArrayList<>();
        try {
            StatusBarNotification[] active = getActiveNotifications();
            if (active != null) {
                for (StatusBarNotification sbn : active) {
                    Notif n = from(this, sbn);
                    if (n != null) fresh.add(n);
                }
            }
        } catch (Throwable ignored) { }
        synchronized (ITEMS) {
            ITEMS.clear();
            ITEMS.addAll(fresh);
            sortLocked();
        }
    }

    private static Notif from(Context ctx, StatusBarNotification sbn) {
        try {
            Notification n = sbn.getNotification();
            if (n == null) return null;
            if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return null;
            String pkg = sbn.getPackageName();
            if (pkg == null || "com.duo.gestures".equals(pkg) || "android".equals(pkg)) return null;
            if (n.extras == null) return null;

            Notif x = new Notif();
            x.key = sbn.getKey();
            x.pkg = pkg;
            x.time = sbn.getPostTime();
            x.appLabel = appLabel(ctx, pkg);
            Bundle ex = n.extras;
            CharSequence t = ex.getCharSequence(Notification.EXTRA_TITLE);
            CharSequence tx = ex.getCharSequence(Notification.EXTRA_TEXT);
            if (TextUtils.isEmpty(tx)) tx = ex.getCharSequence(Notification.EXTRA_BIG_TEXT);
            if (TextUtils.isEmpty(tx)) tx = ex.getCharSequence(Notification.EXTRA_SUMMARY_TEXT);
            x.title = TextUtils.isEmpty(t) ? x.appLabel : t.toString();
            x.text = tx == null ? "" : tx.toString();
            return x;
        } catch (Throwable t) {
            return null;
        }
    }

    private static String appLabel(Context ctx, String pkg) {
        try {
            return String.valueOf(ctx.getPackageManager().getApplicationLabel(
                    ctx.getPackageManager().getApplicationInfo(pkg, 0)));
        } catch (Throwable t) {
            return pkg;
        }
    }

    /** Snapshot of active notifications, newest first. */
    public static List<Notif> getNotifs() {
        synchronized (ITEMS) {
            return new ArrayList<>(ITEMS);
        }
    }

    public static void addListener(Runnable r) {
        if (r != null && !LISTENERS.contains(r)) LISTENERS.add(r);
    }

    public static void removeListener(Runnable r) {
        LISTENERS.remove(r);
    }

    private static void notifyChanged() {
        for (Runnable r : LISTENERS) {
            try { r.run(); } catch (Throwable ignored) { }
        }
    }

    /** True when the notification-listener access is enabled (even if the service is still binding). */
    public static boolean hasAccess(Context ctx) {
        if (instance != null) return true;
        try {
            String s = Settings.Secure.getString(ctx.getContentResolver(), "enabled_notification_listeners");
            return s != null && (s.contains(COMPONENT) || s.contains("com.duo.gestures/com.duo.gestures.NotificationCollector"));
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean isConnected() {
        return instance != null;
    }

    public static void cancel(String key) {
        NotificationCollector s = instance;
        if (s == null || key == null) return;
        try { s.cancelNotification(key); } catch (Throwable ignored) { }
    }

    /** Cancels all currently shown notifications; returns how many were attempted. */
    public static int cancelAll() {
        NotificationCollector s = instance;
        if (s == null) return 0;
        List<Notif> list = getNotifs();
        int n = 0;
        for (Notif x : list) {
            try {
                s.cancelNotification(x.key);
                n++;
            } catch (Throwable ignored) { }
        }
        return n;
    }

}
