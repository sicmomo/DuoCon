package com.duo.gestures;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.util.Log;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Shizuku UserService running as the shell user (uid 2000), which holds MODIFY_AUDIO_ROUTING.
 * A Shizuku UserService must itself be the Binder implementation (extends the AIDL Stub); it is
 * not an Android Service and is not started through the ActivityManager.
 * It routes media audio to the requested output device via the hidden AudioManager strategy APIs
 * (the same mechanism the system Media Output switcher uses).
 */
public class AudioRouteService extends IAudioRouteService.Stub {
    private static final String TAG = "DuoAudioRoute";

    private final Context rawCtx;
    private Context cachedCtx;

    /** Default constructor (older Shizuku). */
    public AudioRouteService() {
        this.rawCtx = null;
    }

    /** Shizuku v13+ prefers the Context constructor. The Context is a minimal user-service one. */
    public AudioRouteService(Context context) {
        this.rawCtx = context;
    }

    private Context ctx() {
        if (rawCtx != null) return rawCtx;
        if (cachedCtx != null) return cachedCtx;
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Object app = at.getMethod("currentApplication").invoke(null);
            if (app instanceof Context) cachedCtx = (Context) app;
        } catch (Throwable ignored) { }
        return cachedCtx;
    }

    @Override public String setOutput(int type, String address) {
        try {
            return setOutputImpl(ctx(), type, address);
        } catch (Throwable t) {
            Log.w(TAG, "setOutput failed", t);
            return "设置输出设备失败：" + brief(t);
        }
    }

    @Override public String clearOutput() {
        try {
            return clearOutputImpl(ctx());
        } catch (Throwable t) {
            Log.w(TAG, "clearOutput failed", t);
            return "恢复自动输出失败：" + brief(t);
        }
    }

    @Override public String probe() {
        try {
            return probeImpl(ctx());
        } catch (Throwable t) {
            return "probe failed: " + brief(t);
        }
    }

    private static String brief(Throwable t) {
        Throwable c = t.getCause() != null ? t.getCause() : t;
        return c.getClass().getSimpleName() + (c.getMessage() == null ? "" : ": " + c.getMessage());
    }

    private static AudioAttributes mediaAttributes() {
        return new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build();
    }

    private static AudioManager audioManager(Context ctx) {
        if (ctx == null) return null;
        try {
            return (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Object findMediaStrategy(Class<?> apsCls) throws Exception {
        List<?> list = (List<?>) apsCls.getMethod("getAudioProductStrategies").invoke(null);
        if (list == null) return null;
        Method supports = apsCls.getMethod("supportsAudioAttributes", AudioAttributes.class);
        AudioAttributes attrs = mediaAttributes();
        for (Object s : list) {
            Object ok = supports.invoke(s, attrs);
            if (Boolean.TRUE.equals(ok)) return s;
        }
        return list.isEmpty() ? null : list.get(0);
    }

    private static AudioDeviceInfo findDevice(AudioManager am, int type, String address) {
        if (am == null) return null;
        AudioDeviceInfo firstOfType = null;
        for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            if (d.getType() != type) continue;
            if (firstOfType == null) firstOfType = d;
            if (address == null || address.isEmpty()) return d;
            String a = d.getAddress();
            if (a != null && a.equalsIgnoreCase(address)) return d;
        }
        // The address visible to the app process can differ from (or be hidden in) the shell
        // user-service process, so fall back to the only/first output of the requested type.
        return firstOfType;
    }

    private static Object buildDeviceAttributes(AudioDeviceInfo info) throws Exception {
        Class<?> adaCls = Class.forName("android.media.AudioDeviceAttributes");
        // Preferred: hidden constructor AudioDeviceAttributes(AudioDeviceInfo).
        for (Constructor<?> c : adaCls.getDeclaredConstructors()) {
            Class<?>[] p = c.getParameterTypes();
            if (p.length == 1 && p[0].isAssignableFrom(AudioDeviceInfo.class)) {
                c.setAccessible(true);
                return c.newInstance(info);
            }
        }
        // Fallback: (int role, int type, String address) / (int type, String address).
        for (Constructor<?> c : adaCls.getDeclaredConstructors()) {
            Class<?>[] p = c.getParameterTypes();
            c.setAccessible(true);
            if (p.length == 3 && p[0] == int.class && p[1] == int.class && p[2] == String.class) {
                return c.newInstance(2 /* ROLE_OUTPUT */, info.getType(), info.getAddress() == null ? "" : info.getAddress());
            }
            if (p.length == 2 && p[0] == int.class && p[1] == String.class) {
                return c.newInstance(info.getType(), info.getAddress() == null ? "" : info.getAddress());
            }
        }
        throw new NoSuchMethodException("AudioDeviceAttributes constructor not found");
    }

    private static String setOutputImpl(Context ctx, int type, String address) throws Exception {
        AudioManager am = audioManager(ctx);
        if (am == null) return "无法获取音频服务";
        AudioDeviceInfo picked = findDevice(am, type, address);
        if (picked == null) return "输出设备未连接";
        Class<?> apsCls = Class.forName("android.media.audiopolicy.AudioProductStrategy");
        Object strategy = findMediaStrategy(apsCls);
        if (strategy == null) return "找不到媒体音频策略";
        Object attrs = buildDeviceAttributes(picked);
        Method setPref = AudioManager.class.getDeclaredMethod(
                "setPreferredDevicesForStrategy", apsCls, List.class);
        setPref.setAccessible(true);
        List<Object> chosen = new ArrayList<>();
        chosen.add(attrs);
        setPref.invoke(am, strategy, chosen);
        Log.i(TAG, "setOutput type=" + type + " addr=" + address + " -> " + picked.getProductName());
        return "";
    }

    private static String clearOutputImpl(Context ctx) throws Exception {
        AudioManager am = audioManager(ctx);
        if (am == null) return "无法获取音频服务";
        Class<?> apsCls = Class.forName("android.media.audiopolicy.AudioProductStrategy");
        Object strategy = findMediaStrategy(apsCls);
        if (strategy == null) return "找不到媒体音频策略";
        // AudioManager exposes the setter as setPreferredDevicesForStrategy(strategy, list) but the
        // clearer as the singular removePreferredDeviceForStrategy(strategy) (it maps to
        // IAudioService.removePreferredDevicesForStrategy(strategyId)).
        Method rm = AudioManager.class.getDeclaredMethod("removePreferredDeviceForStrategy", apsCls);
        rm.setAccessible(true);
        rm.invoke(am, strategy);
        Log.i(TAG, "clearOutput");
        return "";
    }

    private static String probeImpl(Context ctx) throws Exception {
        AudioManager am = audioManager(ctx);
        StringBuilder sb = new StringBuilder();
        sb.append("ctx=").append(ctx == null ? "null" : ctx.getClass().getName()).append("; ");
        try {
            Class<?> apsCls = Class.forName("android.media.audiopolicy.AudioProductStrategy");
            Object strategy = findMediaStrategy(apsCls);
            sb.append("strategy=").append(strategy).append("; ");
            Method getPref = AudioManager.class.getDeclaredMethod("getPreferredDevicesForStrategy", apsCls);
            getPref.setAccessible(true);
            sb.append("preferred=").append(getPref.invoke(am, strategy));
        } catch (Throwable t) {
            sb.append("probeErr=").append(brief(t));
        }
        if (am != null) {
            sb.append("; outputs=");
            for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
                sb.append("[").append(d.getType()).append(":").append(d.getProductName())
                        .append(":").append(d.getAddress()).append("]");
            }
            sb.append("; media=");
            for (AudioDeviceInfo d : am.getAudioDevicesForAttributes(mediaAttributes())) {
                sb.append("[").append(d.getType()).append(":").append(d.getProductName())
                        .append(":").append(d.getAddress()).append("]");
            }
        }
        return sb.toString();
    }
}