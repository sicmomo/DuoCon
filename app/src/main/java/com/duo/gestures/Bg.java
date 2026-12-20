package com.duo.gestures;

import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Tiny threading helper: one background worker + main-thread poster. */
public final class Bg {
    private Bg() {}

    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "duo-bg");
        t.setDaemon(true);
        return t;
    });

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public static void post(Runnable r) {
        WORKER.execute(() -> {
            try {
                r.run();
            } catch (Throwable ignored) { }
        });
    }

    public static void main(Runnable r) {
        MAIN.post(r);
    }

    public static void mainDelayed(Runnable r, long ms) {
        MAIN.postDelayed(r, ms);
    }
}
