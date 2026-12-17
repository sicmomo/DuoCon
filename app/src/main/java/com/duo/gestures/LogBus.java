package com.duo.gestures;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

/** In-memory ring buffer of human readable log lines shown on the main screen (mirrored to a file for debugging). */
public final class LogBus {
    private LogBus() {}

    private static final int MAX = 260;
    private static final LinkedList<String> LINES = new LinkedList<>();
    private static final List<Runnable> LISTENERS = new CopyOnWriteArrayList<>();
    private static final SimpleDateFormat FMT = new SimpleDateFormat("HH:mm:ss", Locale.US);
    private static volatile File mirror;

    public static void init(Context c) {
        try {
            File dir = c.getApplicationContext().getExternalFilesDir(null);
            if (dir != null) mirror = new File(dir, "duo.log");
        } catch (Throwable ignored) { }
    }

    public static void add(String msg) {
        String line;
        synchronized (LogBus.class) {
            line = FMT.format(new Date()) + "  " + msg;
            LINES.add(line);
            while (LINES.size() > MAX) LINES.removeFirst();
            File f = mirror;
            if (f != null) {
                try (FileOutputStream out = new FileOutputStream(f, true)) {
                    out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
                } catch (Throwable ignored) { }
            }
        }
        for (Runnable r : LISTENERS) {
            try { r.run(); } catch (Throwable ignored) { }
        }
    }

    public static String dump() {
        synchronized (LogBus.class) {
            if (LINES.isEmpty()) return "";
            StringBuilder sb = new StringBuilder();
            for (String l : LINES) sb.append(l).append('\n');
            return sb.toString();
        }
    }

    public static void clear() {
        synchronized (LogBus.class) { LINES.clear(); }
        for (Runnable r : LISTENERS) {
            try { r.run(); } catch (Throwable ignored) { }
        }
    }

    public static void addListener(Runnable r) {
        if (r != null && !LISTENERS.contains(r)) LISTENERS.add(r);
    }

    public static void removeListener(Runnable r) {
        LISTENERS.remove(r);
    }
}
