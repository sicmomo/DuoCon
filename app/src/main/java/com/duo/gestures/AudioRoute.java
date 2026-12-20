package com.duo.gestures;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

import rikka.shizuku.Shizuku;

/**
 * Client side of {@link AudioRouteService}. Binds a Shizuku UserService once Shizuku is granted
 * and forwards output-route requests to it on a background thread.
 */
public final class AudioRoute {
    private static final String TAG = "DuoAudioRoute";

    public interface Callback {
        /** Runs on the main thread. error == "" means success. */
        void onDone(String error);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static Context appCtx;
    private static IAudioRouteService svc;
    private static boolean binding;
    private static final class Pending {
        final Runnable task;
        final Runnable timeout;
        Pending(Runnable task, Runnable timeout) { this.task = task; this.timeout = timeout; }
    }
    private static final List<Pending> PENDING = new ArrayList<>();

    private static final ServiceConnection CONN = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            List<Pending> todo;
            synchronized (AudioRoute.class) {
                binding = false;
                try {
                    svc = IAudioRouteService.Stub.asInterface(binder);
                } catch (Throwable t) {
                    svc = null;
                }
                todo = new ArrayList<>(PENDING);
                PENDING.clear();
            }
            if (svc != null) {
                for (Pending p : todo) Bg.post(p.task);
            } else {
                for (Pending p : todo) if (p.timeout != null) p.timeout.run();
            }
        }

        @Override public void onServiceDisconnected(ComponentName name) {
            synchronized (AudioRoute.class) {
                svc = null;
                binding = false;
            }
        }

        @Override public void onBindingDied(ComponentName name) {
            synchronized (AudioRoute.class) {
                svc = null;
                binding = false;
            }
        }
    };

    private AudioRoute() {}

    /** Safe to call from the main thread (e.g. GestureService.onCreate). */
    public static void init(Context ctx) {
        if (ctx == null) return;
        synchronized (AudioRoute.class) {
            if (appCtx == null) appCtx = ctx.getApplicationContext();
        }
        ensureBound();
    }

    public static void ensureBound() {
        synchronized (AudioRoute.class) {
            if (svc != null) {
                try {
                    if (svc.asBinder().isBinderAlive()) return;
                } catch (Throwable ignored) { }
                svc = null;
            }
            if (binding) return;
            if (appCtx == null) return;
            if (!ShizukuExec.hasPermission()) return;
            binding = true;
        }
        try {
            Shizuku.UserServiceArgs args = new Shizuku.UserServiceArgs(
                    new ComponentName(appCtx, AudioRouteService.class))
                    .tag("duo_audio_route")
                    .processNameSuffix("audio_route")
                    .daemon(false)
                    .debuggable(false)
                    .version(4);
            Shizuku.bindUserService(args, CONN);
        } catch (Throwable t) {
            Log.w(TAG, "bindUserService failed", t);
            List<Pending> lost;
            synchronized (AudioRoute.class) {
                binding = false;
                lost = new ArrayList<>(PENDING);
                PENDING.clear();
            }
            for (Pending p : lost) {
                if (p.timeout != null) MAIN.post(p.timeout);
            }
        }
    }

    public static void reset() {
        synchronized (AudioRoute.class) {
            svc = null;
            binding = false;
        }
    }

    private static void runWhenReady(final Runnable task, final Runnable timeout) {
        boolean ready;
        synchronized (AudioRoute.class) {
            ready = svc != null;
            if (!ready) {
                final Pending p = new Pending(task, timeout);
                PENDING.add(p);
                MAIN.postDelayed(() -> {
                    boolean removed;
                    synchronized (AudioRoute.class) {
                        removed = PENDING.remove(p);
                        if (svc == null) binding = false;
                    }
                    if (removed && timeout != null) timeout.run();
                }, 2600);
            }
        }
        if (ready) {
            Bg.post(task);
        } else {
            ensureBound();
        }
    }

    /** Routes media audio to the given output device. callback on main thread. */
    public static void setOutput(final int type, final String address, final Callback cb) {
        if (!ShizukuExec.hasPermission()) {
            MAIN.post(() -> { if (cb != null) cb.onDone("需要 Shizuku 授权才能切换输出设备"); });
            return;
        }
        runWhenReady(() -> {
            IAudioRouteService s;
            synchronized (AudioRoute.class) { s = svc; }
            String err;
            if (s == null) {
                err = "音频服务尚未就绪，请稍后重试";
            } else {
                try {
                    err = s.setOutput(type, address == null ? "" : address);
                    if (err == null) err = "";
                } catch (Throwable t) {
                    err = "设置输出设备失败：" + t.getClass().getSimpleName();
                }
            }
            final String msg = err;
            MAIN.post(() -> { if (cb != null) cb.onDone(msg); });
        }, () -> MAIN.post(() -> { if (cb != null) cb.onDone("音频服务启动超时，请重试"); }));
    }

    /** Clears our routing override (system default). */
    public static void clearOutput(final Callback cb) {
        if (!ShizukuExec.hasPermission()) {
            MAIN.post(() -> { if (cb != null) cb.onDone("需要 Shizuku 授权才能切换输出设备"); });
            return;
        }
        runWhenReady(() -> {
            IAudioRouteService s;
            synchronized (AudioRoute.class) { s = svc; }
            String err;
            if (s == null) {
                err = "音频服务尚未就绪，请稍后重试";
            } else {
                try {
                    err = s.clearOutput();
                    if (err == null) err = "";
                } catch (Throwable t) {
                    err = "恢复自动输出失败：" + t.getClass().getSimpleName();
                }
            }
            final String msg = err;
            MAIN.post(() -> { if (cb != null) cb.onDone(msg); });
        }, () -> MAIN.post(() -> { if (cb != null) cb.onDone("音频服务启动超时，请重试"); }));
    }

    public static void probe() {
        runWhenReady(() -> {
            IAudioRouteService s;
            synchronized (AudioRoute.class) { s = svc; }
            if (s == null) return;
            try { Log.i(TAG, "probe: " + s.probe()); } catch (Throwable ignored) { }
        }, null);
    }
}