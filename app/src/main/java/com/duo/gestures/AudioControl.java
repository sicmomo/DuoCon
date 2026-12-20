package com.duo.gestures;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Unified (both screens together) media volume, output-device selection and the "headphones
 * disconnected -> never fall back to the speaker, mute it instead" safeguard.
 *
 * Output routing itself runs in {@link AudioRouteService} (Shizuku UserService, shell uid) because
 * the hidden strategy routing API needs MODIFY_AUDIO_ROUTING. Volume + mute use the public
 * AudioManager (MODIFY_AUDIO_SETTINGS) and sync the lower screen's speaker level setting.
 */
public final class AudioControl {
    private AudioControl() {}

    public static final String KEY_AUTO = "auto";
    public static final String KEY_SPEAKER = "2|";

    private static final String K_BASE = "audio_base_vol";
    private static final String K_MUTED = "audio_muted";
    private static final String K_OUTPUT = "audio_output_key";
    private static final String K_ACTIVE = "audio_active_key";
    private static final String K_DISC_MUTED = "audio_disc_muted";
    private static final String K_DISC_KEY = "audio_disc_key";
    private static final String K_DISC_LABEL = "audio_disc_label";

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final List<Runnable> LISTENERS = new CopyOnWriteArrayList<>();

    public static final class Device {
        public final int type;
        public final String address;
        public final String name;
        public final String label;
        public final boolean connected;

        Device(int type, String address, String name, String label, boolean connected) {
            this.type = type;
            this.address = address == null ? "" : address;
            this.name = name == null ? "" : name;
            this.label = label == null ? "" : label;
            this.connected = connected;
        }

        public String key() {
            return type + "|" + address;
        }
    }

    public static final class State {
        public int volume = 5;
        public int max = 15;
        /** True when sound is silenced by manual mute or by the disconnect safeguard. */
        public boolean muted = false;
        public boolean disconnectMuted = false;
        public String disconnectLabel = "";
        public String selectedPref = KEY_AUTO;
        public String activeKey = "";
        public final List<Device> devices = new ArrayList<>();
    }

    public interface RouteCallback {
        void onDone(String error);
    }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE);
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    public static void addListener(Runnable r) {
        if (r != null && !LISTENERS.contains(r)) LISTENERS.add(r);
    }

    public static void removeListener(Runnable r) {
        LISTENERS.remove(r);
    }

    /** Re-reads UI-bound listeners on the main thread. */
    public static void notifyChanged() {
        notifyListeners();
    }

    private static void notifyListeners() {
        MAIN.post(() -> {
            for (Runnable r : LISTENERS) {
                try { r.run(); } catch (Throwable ignored) { }
            }
        });
    }

    public static AudioAttributes mediaAttributes() {
        return new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build();
    }

    private static AudioManager am(Context c) {
        return (AudioManager) c.getApplicationContext().getSystemService(Context.AUDIO_SERVICE);
    }

    private static boolean isExternalType(int type) {
        switch (type) {
            case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP:
            case AudioDeviceInfo.TYPE_BLUETOOTH_SCO:
            case AudioDeviceInfo.TYPE_BLE_HEADSET:
            case AudioDeviceInfo.TYPE_BLE_SPEAKER:
            case AudioDeviceInfo.TYPE_BLE_BROADCAST:
            case AudioDeviceInfo.TYPE_WIRED_HEADSET:
            case AudioDeviceInfo.TYPE_WIRED_HEADPHONES:
            case AudioDeviceInfo.TYPE_USB_HEADSET:
            case AudioDeviceInfo.TYPE_USB_DEVICE:
            case AudioDeviceInfo.TYPE_AUX_LINE:
            case AudioDeviceInfo.TYPE_LINE_ANALOG:
                return true;
            default:
                return false;
        }
    }

    private static String typeLabel(int type) {
        switch (type) {
            case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP:
            case AudioDeviceInfo.TYPE_BLE_HEADSET:
                return "蓝牙耳机";
            case AudioDeviceInfo.TYPE_BLE_SPEAKER:
            case AudioDeviceInfo.TYPE_BLE_BROADCAST:
                return "蓝牙音箱";
            case AudioDeviceInfo.TYPE_BLUETOOTH_SCO:
                return "蓝牙通话";
            case AudioDeviceInfo.TYPE_WIRED_HEADSET:
            case AudioDeviceInfo.TYPE_WIRED_HEADPHONES:
                return "有线耳机";
            case AudioDeviceInfo.TYPE_USB_HEADSET:
            case AudioDeviceInfo.TYPE_USB_DEVICE:
                return "USB 音频";
            case AudioDeviceInfo.TYPE_AUX_LINE:
            case AudioDeviceInfo.TYPE_LINE_ANALOG:
                return "外接音频";
            default:
                return "音频设备";
        }
    }

    private static String keyOf(AudioDeviceInfo d) {
        String addr = d.getAddress() == null ? "" : d.getAddress();
        return d.getType() + "|" + addr;
    }

    /** Builds the output-device list: 内置扬声器 first, then connected external outputs. */
    public static List<Device> listDevices(Context c) {
        List<Device> out = new ArrayList<>();
        AudioManager m = am(c);
        if (m == null) {
            out.add(new Device(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, "", "", "扬声器", true));
            return out;
        }
        boolean speakerFound = false;
        List<Device> ext = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        try {
            for (AudioDeviceInfo d : m.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
                if (d == null) continue;
                int type = d.getType();
                if (type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) {
                    if (!speakerFound) {
                        speakerFound = true;
                        out.add(new Device(type, "", d.getProductName() == null ? "" : d.getProductName().toString(),
                                "扬声器", true));
                    }
                    continue;
                }
                // Bluetooth SCO is the call/communication route; media output selection only lists A2DP/BLE
                // headsets and speakers so users don't see two chips for the same earbuds.
                if (!isExternalType(type) || type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) continue;
                String key = keyOf(d);
                if (!seen.add(key)) continue;
                String prod = d.getProductName() == null ? "" : d.getProductName().toString().trim();
                ext.add(new Device(type, d.getAddress(), prod, typeLabel(type), true));
            }
        } catch (Throwable ignored) { }
        if (!speakerFound) {
            out.add(0, new Device(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, "", "", "扬声器", true));
        }
        // If several external devices share one generic label, tell them apart by product name.
        for (int i = 0; i < ext.size(); i++) {
            Device d = ext.get(i);
            int same = 0;
            for (Device o : ext) if (o.label.equals(d.label)) same++;
            String label = d.label;
            if (same > 1 && !d.name.isEmpty() && !d.name.equalsIgnoreCase(d.label)) {
                label = d.label + " · " + d.name;
            }
            out.add(new Device(d.type, d.address, d.name, label, true));
        }
        return out;
    }

    /** Key of the output device currently carrying the media strategy. */
    public static String activeOutputKey(Context c) {
        AudioManager m = am(c);
        if (m == null) return "";
        try {
            AudioAttributes attrs = mediaAttributes();
            String fallback = "";
            for (AudioDeviceInfo d : m.getAudioDevicesForAttributes(attrs)) {
                if (d == null) continue;
                String k = keyOf(d);
                if (d.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) {
                    if (fallback.isEmpty()) fallback = k;
                } else if (isExternalType(d.getType())) {
                    return k;
                }
            }
            return fallback;
        } catch (Throwable ignored) {
            return "";
        }
    }

    public static void captureActiveOutput(Context c) {
        String k = activeOutputKey(c);
        if (!k.isEmpty()) sp(c).edit().putString(K_ACTIVE, k).apply();
    }

    public static void init(Context c) {
        AudioRoute.init(c);
        Bg.post(() -> {
            captureActiveOutput(c);
            enforcePreferredOutput(c);
        });
        // Once any preferred-route re-application has settled, make the active output match our
        // remembered unified volume (per-device volume tables can be stale, e.g. 0 after a mute).
        Bg.mainDelayed(() -> {
            applyEffectiveVolume(c);
            captureActiveOutput(c);
            notifyListeners();
        }, 600);
    }

    /**
     * Re-applies an explicit output-device choice. The system re-routes media to a newly connected
     * Bluetooth headset (and clears strategy preferences when its audio service restarts), so an
     * explicit choice such as 扬声器 or a specific headset must be reasserted on device changes and
     * after service start. KEY_AUTO leaves routing entirely to the system.
     */
    static void enforcePreferredOutput(Context c) {
        SharedPreferences p = sp(c);
        if (p.getBoolean(K_DISC_MUTED, false)) return;
        String pref = p.getString(K_OUTPUT, KEY_AUTO);
        if (pref == null || KEY_AUTO.equals(pref)) return;
        int type = typeOfKey(pref);
        if (type < 0) return;
        boolean targetConnected = KEY_SPEAKER.equals(pref);
        if (!targetConnected) {
            for (Device d : listDevices(c)) {
                if (d.key().equals(pref)) { targetConnected = true; break; }
            }
        }
        if (!targetConnected) return;
        AudioRoute.setOutput(type, addressOfKey(pref), null);
    }

    private static int maxVol(Context c) {
        AudioManager m = am(c);
        int max = m != null ? m.getStreamMaxVolume(AudioManager.STREAM_MUSIC) : 15;
        return Math.max(1, max);
    }

    public static int maxVolume(Context c) {
        return maxVol(c);
    }

    /** Stops whatever media is playing (sent before muting so nothing continues silently). */
    private static void stopMediaPlayback(final Context c) {
        AudioManager m = am(c);
        if (m != null) {
            try {
                long now = android.os.SystemClock.uptimeMillis();
                m.dispatchMediaKeyEvent(new android.view.KeyEvent(now, now,
                        android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_MEDIA_PAUSE, 0));
                m.dispatchMediaKeyEvent(new android.view.KeyEvent(now, now,
                        android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_MEDIA_PAUSE, 0));
            } catch (Throwable ignored) { }
        }
        // Also send the media pause key through Shizuku: on some ROMs dispatchMediaKeyEvent from a
        // normal app is ignored, while a shell-injected key always reaches the active player.
        Bg.post(() -> {
            if (ShizukuExec.hasPermission()) {
                ShizukuExec.exec("input keyevent 127", 1800);
            }
        });
    }

    public static int baseVolume(Context c) {
        int v = sp(c).getInt(K_BASE, 5);
        return clamp(v, 1, maxVol(c));
    }

    public static boolean isManualMuted(Context c) {
        return sp(c).getBoolean(K_MUTED, false);
    }

    public static boolean isDisconnectMuted(Context c) {
        return sp(c).getBoolean(K_DISC_MUTED, false);
    }

    public static State readState(Context c) {
        State s = new State();
        AudioManager m = am(c);
        s.max = maxVol(c);
        s.devices.addAll(listDevices(c));
        SharedPreferences p = sp(c);
        s.disconnectMuted = p.getBoolean(K_DISC_MUTED, false);
        s.disconnectLabel = p.getString(K_DISC_LABEL, "");
        s.selectedPref = p.getString(K_OUTPUT, KEY_AUTO);
        if (m != null) {
            s.volume = clamp(m.getStreamVolume(AudioManager.STREAM_MUSIC), 0, s.max);
            boolean sysMute = false;
            try { sysMute = m.isStreamMute(AudioManager.STREAM_MUSIC); } catch (Throwable ignored) { }
            s.muted = s.volume == 0 || sysMute || s.disconnectMuted || p.getBoolean(K_MUTED, false);
        }
        s.activeKey = activeOutputKey(c);
        if (!s.activeKey.isEmpty()) p.edit().putString(K_ACTIVE, s.activeKey).apply();
        return s;
    }

    public static int effectiveTarget(Context c) {
        SharedPreferences p = sp(c);
        if (p.getBoolean(K_DISC_MUTED, false) || p.getBoolean(K_MUTED, false)) return 0;
        return baseVolume(c);
    }

    /** Immediately writes the media volume to the AudioManager (upper) and asynchronously syncs lower. */
    public static void applyVolumeNow(Context c, int v) {
        AudioManager m = am(c);
        final int max = maxVol(c);
        final int level = clamp(v, 0, max);
        if (m != null) {
            try {
                if (level > 0) {
                    try { m.setStreamMute(AudioManager.STREAM_MUSIC, false); } catch (Throwable ignored) { }
                    m.setStreamVolume(AudioManager.STREAM_MUSIC, level, 0);
                    int now = m.getStreamVolume(AudioManager.STREAM_MUSIC);
                    if (now != level) m.setStreamVolume(AudioManager.STREAM_MUSIC, level, 0);
                } else {
                    m.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0);
                }
            } catch (Throwable ignored) { }
        }
        final Context app = c.getApplicationContext();
        Bg.post(() -> ScreenControl.setLowerVolumeSetting(app, clamp(level, 0, 15)));
    }

    public static void applyEffectiveVolume(Context c) {
        applyVolumeNow(c, effectiveTarget(c));
    }

    /** Master slider / step: sets the shared media volume for both screens. */
    public static void setBaseVolume(Context c, int v) {
        int max = maxVol(c);
        int level = clamp(v, 0, max);
        SharedPreferences.Editor e = sp(c).edit();
        boolean wasDisc = sp(c).getBoolean(K_DISC_MUTED, false);
        if (level <= 0) {
            e.putBoolean(K_MUTED, true);
        } else {
            e.putBoolean(K_MUTED, false);
            e.putInt(K_BASE, clamp(level, 1, max));
            if (wasDisc) {
                // The user explicitly raised the volume while headphones were disconnected:
                // treat this as choosing the speaker, clearing the disconnect mute safeguard.
                e.putBoolean(K_DISC_MUTED, false);
                e.putString(K_DISC_KEY, "");
                e.putString(K_DISC_LABEL, "");
                e.putString(K_OUTPUT, KEY_SPEAKER);
            }
        }
        e.apply();
        if (level > 0) {
            if (wasDisc) {
                // Make sure system routing also stays on the speaker after the guard is cleared.
                AudioRoute.setOutput(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, "", null);
            }
            applyVolumeNow(c, level);
        } else {
            applyVolumeNow(c, 0);
        }
        notifyListeners();
    }

    /** Mute button: toggles manual mute; ignored while the disconnect safeguard holds the mute. */
    public static void toggleMute(Context c) {
        SharedPreferences p = sp(c);
        if (p.getBoolean(K_DISC_MUTED, false)) return;
        boolean muted = p.getBoolean(K_MUTED, false);
        if (!muted) {
            p.edit().putBoolean(K_MUTED, true).apply();
            applyVolumeNow(c, 0);
        } else {
            p.edit().putBoolean(K_MUTED, false).apply();
            applyEffectiveVolume(c);
        }
        notifyListeners();
    }

    private static void clearDisconnectGuard(Context c, SharedPreferences.Editor e, boolean unmute) {
        if (!sp(c).getBoolean(K_DISC_MUTED, false)) return;
        e.putBoolean(K_DISC_MUTED, false);
        e.putString(K_DISC_KEY, "");
        e.putString(K_DISC_LABEL, "");
        if (unmute) e.putBoolean(K_MUTED, false);
    }

    /**
     * User picked an output chip. key = "auto", "2|", or "<type>|<address>".
     * Also clears the disconnect safeguard (and restores sound) because this is an explicit choice.
     */
    public static void selectOutput(Context c, final String key, final RouteCallback cb) {
        if (!ShizukuExec.hasPermission()) {
            if (cb != null) cb.onDone("需要 Shizuku 授权才能切换输出设备");
            return;
        }
        final SharedPreferences p = sp(c);
        final boolean wasDisc = p.getBoolean(K_DISC_MUTED, false);
        final boolean wasMuted = p.getBoolean(K_MUTED, false);
        final String oldPref = p.getString(K_OUTPUT, KEY_AUTO);
        // Optimistic clear of the guard; restore if routing fails.
        SharedPreferences.Editor e = p.edit();
        clearDisconnectGuard(c, e, true);
        e.apply();
        RouteCallback done = err -> {
            MAIN.post(() -> {
                if (err == null || err.isEmpty()) {
                    p.edit().putString(K_OUTPUT, key).apply();
                    if (wasDisc) {
                        p.edit().putBoolean(K_MUTED, false).apply();
                        applyEffectiveVolume(c);
                    }
                    // Keep the remembered active route in sync with the new preference, so a later
                    // removal of some other external device cannot trigger a false disconnect mute.
                    Bg.mainDelayed(() -> {
                        // Each output keeps its own volume table (the speaker may still be at 0
                        // from the disconnect safeguard), so re-apply the unified volume now
                        // that the new route is active.
                        applyEffectiveVolume(c);
                        captureActiveOutput(c);
                        notifyListeners();
                    }, 350);
                    notifyListeners();
                    if (cb != null) cb.onDone("");
                } else {
                    // Roll back the guard if routing failed.
                    if (wasDisc) {
                        p.edit().putBoolean(K_DISC_MUTED, true)
                                .putBoolean(K_MUTED, wasMuted)
                                .putString(K_OUTPUT, oldPref).apply();
                    }
                    notifyListeners();
                    if (cb != null) cb.onDone(err);
                }
            });
        };
        if (KEY_AUTO.equals(key)) {
            AudioRoute.clearOutput(err -> done.onDone(err));
        } else {
            int type = typeOfKey(key);
            if (type < 0) {
                if (cb != null) cb.onDone("无效的输出设备");
                return;
            }
            AudioRoute.setOutput(type, addressOfKey(key), err -> done.onDone(err));
        }
    }

    private static String addressOfKey(String key) {
        if (key == null) return "";
        int bar = key.indexOf('|');
        return bar < 0 ? "" : key.substring(bar + 1);
    }

    private static int typeOfKey(String key) {
        if (key == null) return -1;
        int bar = key.indexOf('|');
        if (bar <= 0) return -1;
        try { return Integer.parseInt(key.substring(0, bar)); } catch (Throwable ignored) { return -1; }
    }

    // ------------------------------------------------------------------ device hotplug guard

    public static void onDevicesRemoved(Context c, AudioDeviceInfo[] removed) {
        if (removed == null || removed.length == 0) return;
        SharedPreferences p = sp(c);
        String active = p.getString(K_ACTIVE, "");
        String pref = p.getString(K_OUTPUT, KEY_AUTO);
        String matchKey = null, matchLabel = null;
        for (AudioDeviceInfo d : removed) {
            if (d == null || !isExternalType(d.getType())) continue;
            String k = keyOf(d);
            if (k.equals(active) || k.equals(pref)) {
                matchKey = k;
                AudioManager m = am(c);
                matchLabel = typeLabel(d.getType());
                break;
            }
        }
        if (matchKey == null) return;
        boolean already = p.getBoolean(K_DISC_MUTED, false);
        p.edit().putBoolean(K_DISC_MUTED, true)
                .putString(K_DISC_KEY, matchKey)
                .putString(K_DISC_LABEL, matchLabel).apply();
        // Do NOT route to the speaker: stop the playing media, mute it immediately and keep it
        // silent until the user explicitly chooses an output or the headphones come back.
        stopMediaPlayback(c);
        AudioManager m = am(c);
        if (m != null) {
            try { m.setStreamMute(AudioManager.STREAM_MUSIC, true); } catch (Throwable ignored) { }
        }
        applyVolumeNow(c, 0);
        try {
            if (m != null) m.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0);
        } catch (Throwable ignored) { }
        if (!already) notifyListeners();
    }

    public static void onDevicesAdded(Context c, AudioDeviceInfo[] added) {
        if (added == null) return;
        final Context app = c.getApplicationContext();
        SharedPreferences p = sp(c);
        boolean isBack = false;
        if (p.getBoolean(K_DISC_MUTED, false)) {
            String want = p.getString(K_DISC_KEY, "");
            for (AudioDeviceInfo d : added) {
                if (d == null || !isExternalType(d.getType())) continue;
                if (keyOf(d).equals(want)) { isBack = true; break; }
            }
        }
        if (isBack) {
            String pref = p.getString(K_OUTPUT, KEY_AUTO);
            p.edit().putBoolean(K_DISC_MUTED, false)
                    .putString(K_DISC_KEY, "")
                    .putString(K_DISC_LABEL, "").apply();
            // If the user had selected this device explicitly, make sure routing points at it again.
            if (!KEY_AUTO.equals(pref) && !KEY_SPEAKER.equals(pref) && pref.contains("|")) {
                AudioRoute.setOutput(typeOfKey(pref), addressOfKey(pref), null);
            }
            applyEffectiveVolume(app);
            notifyListeners();
        }
        // A newly connected headset must not override an explicit 扬声器 choice (and a selected
        // headset must become the route again when it comes back).
        enforcePreferredOutput(app);
        // After the routing settles, re-apply the unified volume to whichever output is active
        // (Bluetooth keeps its own per-device volume, so reconnecting would otherwise restore
        // its old level) and remember what media is actually using now.
        Bg.mainDelayed(() -> {
            applyEffectiveVolume(app);
            captureActiveOutput(app);
            notifyListeners();
        }, 450);
    }
}