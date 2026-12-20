package com.duo.gestures;

import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.view.KeyEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Media session information + transport controls for the quick controls panel.
 *
 * Reading: `dumpsys media_session` via Shizuku gives the active media button session (package,
 * PlaybackState, metadata description) without needing NotificationListener access.
 * Control: the same media key path as a hardware/Bluetooth key via `input keyevent`
 * (KEYCODE_MEDIA_PREVIOUS 88 / PLAY_PAUSE 85 / NEXT 87), with AudioManager.dispatchMediaKeyEvent
 * as a fallback when Shizuku is not authorised.
 */
public final class MediaControl {
    private MediaControl() {}

    public static final int KEY_PREVIOUS = KeyEvent.KEYCODE_MEDIA_PREVIOUS;   // 88
    public static final int KEY_PLAY_PAUSE = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE; // 85
    public static final int KEY_NEXT = KeyEvent.KEYCODE_MEDIA_NEXT;           // 87
    /** One-directional keys — only take effect when the session is in the matching state. */
    public static final int KEY_PLAY = KeyEvent.KEYCODE_MEDIA_PLAY;   // 126
    public static final int KEY_PAUSE = KeyEvent.KEYCODE_MEDIA_PAUSE; // 127

    public static final class State {
        public boolean hasSession = false;
        /** PlaybackState state: 2 = PAUSED, 3 = PLAYING, 6 = BUFFERING, ... */
        public int playState = 0;
        public String title = "";
        public String artist = "";
        public String pkg = "";
        public String appLabel = "";

        public boolean playing() {
            return playState == 3 || playState == 6;
        }
    }

    private static final Pattern P_STATE = Pattern.compile(
            "state=PlaybackState \\{state=(?:[A-Z_]+\\((\\d+)\\)|(\\d+))");
    private static final Pattern P_META = Pattern.compile("metadata: size=\\d+, description=(.*)$");

    private static final class Block {
        String tag = "";
        String pkg = "";
        int playState = 0;
        String description = "";
    }

    /** Reads the active media session (blocking; call from a background thread). */
    public static State readState(Context c) {
        State st = new State();
        if (!ShizukuExec.hasPermission()) return st;
        ShizukuExec.Result r = ShizukuExec.exec("dumpsys media_session", 4000);
        if (r == null || r.code != 0 || r.out == null || r.out.isEmpty()) return st;

        String[] lines = r.out.split("\n");
        String buttonTag = null;
        List<Block> blocks = new ArrayList<>();
        Block cur = null;
        boolean inStack = false;
        for (String raw : lines) {
            String line = raw.trim();
            if (line.startsWith("Sessions Stack")) {
                inStack = true;
                continue;
            }
            if (!inStack) {
                int mi = line.indexOf("Media button session is ");
                if (mi >= 0) {
                    String tag = line.substring(mi + "Media button session is ".length());
                    int u = tag.lastIndexOf(" (userId=");
                    if (u > 0) tag = tag.substring(0, u);
                    if (!"null".equals(tag.trim()) && !tag.trim().isEmpty()) buttonTag = tag.trim();
                }
                continue;
            }
            if (line.startsWith("Audio playback") || line.startsWith("Media session config")) break;
            // A new session block header ends with "(userId=N)" and carries the session id with '/'.
            if (line.endsWith(")") && line.contains("(userId=") && line.contains("/")) {
                cur = new Block();
                String id = line.substring(0, line.lastIndexOf(" (userId="));
                if (id.startsWith("SessionTag ")) id = id.substring("SessionTag ".length());
                cur.tag = id.trim();
                blocks.add(cur);
                continue;
            }
            if (cur == null) continue;
            if (line.startsWith("package=")) {
                cur.pkg = line.substring("package=".length()).trim();
            } else if (line.startsWith("state=PlaybackState")) {
                Matcher m = P_STATE.matcher(line);
                if (m.find()) {
                    String g = m.group(1) != null ? m.group(1) : m.group(2);
                    try { cur.playState = Integer.parseInt(g); } catch (Throwable ignored) { }
                }
            } else if (line.startsWith("metadata:")) {
                Matcher m = P_META.matcher(line);
                if (m.find()) cur.description = m.group(1).trim();
            }
        }

        Block pick = null;
        if (buttonTag != null) {
            for (Block b : blocks) {
                if (buttonTag.equals(b.tag)) { pick = b; break; }
            }
        }
        if (pick == null) {
            for (Block b : blocks) {
                if (b.playState == 3 && !b.pkg.isEmpty()) { pick = b; break; }
            }
        }
        if (pick == null) {
            for (Block b : blocks) {
                if (!b.description.isEmpty() || !b.pkg.isEmpty()) { pick = b; break; }
            }
        }
        if (pick == null) return st;

        st.hasSession = true;
        st.playState = pick.playState;
        st.pkg = pick.pkg;
        st.appLabel = appLabelOf(c, pick.pkg);
        parseDescription(pick.description, st);
        return st;
    }

    private static void parseDescription(String desc, State st) {
        if (desc == null || desc.isEmpty() || "null".equals(desc)) return;
        String[] parts = desc.split(", ");
        if (parts.length > 0 && !"null".equals(parts[0].trim())) st.title = parts[0].trim();
        if (parts.length > 1 && !"null".equals(parts[1].trim())) st.artist = parts[1].trim();
    }

    private static String appLabelOf(Context c, String pkg) {
        if (pkg == null || pkg.isEmpty()) return "";
        try {
            PackageManager pm = c.getApplicationContext().getPackageManager();
            CharSequence cs = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0));
            return cs == null ? pkg : cs.toString();
        } catch (Throwable t) {
            return pkg;
        }
    }

    /** Sends a media transport key (KEY_PREVIOUS / KEY_PLAY_PAUSE / KEY_NEXT). */
    public static void sendKey(Context c, int keyCode) {
        final Context app = c.getApplicationContext();
        if (ShizukuExec.hasPermission()) {
            // Dispatch on a fresh thread, NOT the shared Bg executor. Bg runs blocking
            // `dumpsys media_session` polls that can take up to 4s; queueing an input keyevent
            // behind them made taps feel dead for seconds. A tiny dedicated thread is fine
            // because `input keyevent` itself returns almost immediately.
            Thread t = new Thread(() -> {
                try { ShizukuExec.exec("input keyevent " + keyCode, 3000); }
                catch (Throwable ignored) { }
            }, "media-key");
            t.setDaemon(true);
            t.start();
            return;
        }
        try {
            AudioManager am = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, keyCode));
                am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, keyCode));
            }
        } catch (Throwable ignored) { }
    }
}