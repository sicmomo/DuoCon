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
            } catch (Throwable t) {
                LogBus.add("后台任务异常：" + t.getClass().getSimpleName() + " " + t.getMessage());
            }
        });
    }

    public static void main(Runnable r) {
        MAIN.post(r);
    }
}
