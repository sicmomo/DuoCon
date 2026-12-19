package com.duo.gestures;

import android.content.pm.PackageManager;
import android.os.ParcelFileDescriptor;

import java.io.ByteArrayOutputStream;
import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import moe.shizuku.server.IRemoteProcess;
import moe.shizuku.server.IShizukuService;
import rikka.shizuku.Shizuku;

/**
 * Thin wrapper around Shizuku used to run privileged shell commands
 * (input key events, activity manager commands) as the shell user (uid 2000).
 */
public final class ShizukuExec {
    private ShizukuExec() {}

    public static final int REQ_PERMISSION = 5001;

    public interface Listener {
        void onShizukuStateChanged();
    }

    public static final class Result {
        public final int code;
        public final String out;
        public final String err;

        public Result(int code, String out, String err) {
            this.code = code;
            this.out = out == null ? "" : out;
            this.err = err == null ? "" : err;
        }
    }

    private static final List<Listener> LISTENERS = new CopyOnWriteArrayList<>();
    private static boolean initialized = false;

    public static synchronized void init() {
        if (initialized) return;
        initialized = true;
        try {
            Shizuku.addBinderReceivedListenerSticky(() -> notifyListeners());
            Shizuku.addBinderDeadListener(() -> notifyListeners());
            Shizuku.addRequestPermissionResultListener((requestCode, grantResult) -> notifyListeners());
        } catch (Throwable ignored) {
        }
    }

    private static void notifyListeners() {
        for (Listener l : LISTENERS) {
            try { l.onShizukuStateChanged(); } catch (Throwable ignored) { }
        }
    }

    public static void addListener(Listener l) {
        if (l != null && !LISTENERS.contains(l)) LISTENERS.add(l);
    }

    public static void removeListener(Listener l) {
        LISTENERS.remove(l);
    }

    public static boolean isBinderAlive() {
        try { return Shizuku.pingBinder(); } catch (Throwable t) { return false; }
    }

    public static boolean hasPermission() {
        if (!isBinderAlive()) return false;
        try { return Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED; } catch (Throwable t) { return false; }
    }

    public static void requestPermission() {
        try {
            Shizuku.requestPermission(REQ_PERMISSION);
        } catch (Throwable ignored) {
        }
    }

    /** Obtains the IShizukuService proxy (the same instance the library itself uses). */
    private static IShizukuService service() throws Exception {
        Method m = Shizuku.class.getDeclaredMethod("requireService");
        m.setAccessible(true);
        return (IShizukuService) m.invoke(null);
    }

    /** Runs a shell command through Shizuku. Blocking: call from a background thread. */
    public static Result exec(String cmd, int timeoutMs) {
        if (!hasPermission()) return new Result(-2, "", "Shizuku 未授权");
        try {
            IRemoteProcess p = service().newProcess(new String[]{"sh", "-c", cmd}, null, null);
            String out = readAll(p.getInputStream());
            String err = readAll(p.getErrorStream());
            int code = p.waitFor();
            return new Result(code, out, err);
        } catch (Throwable t) {
            return new Result(-1, "", t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    public static Result exec(String cmd) {
        return exec(cmd, 8000);
    }

    /**
     * Starts a long-lived shell process (e.g. {@code cat /dev/input/event8}) and hands it back so
     * the caller can stream its stdout. The caller owns the process and must destroy it.
     */
    public static IRemoteProcess open(String cmd) throws Exception {
        if (!hasPermission()) throw new IllegalStateException("Shizuku 未授权");
        return service().newProcess(new String[]{"sh", "-c", cmd}, null, null);
    }

    private static String readAll(ParcelFileDescriptor pfd) throws Exception {
        if (pfd == null) return "";
        try (ParcelFileDescriptor.AutoCloseInputStream in = new ParcelFileDescriptor.AutoCloseInputStream(pfd)) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toString("UTF-8");
        }
    }
}
