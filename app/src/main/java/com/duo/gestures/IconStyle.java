package com.duo.gestures;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;

/**
 * 图标卡片样式（与 DuoDesktop 桌面启动器保持一致）：
 * 卡片底色优先取自适应图标的背景色，否则从图标像素里提取最显眼的鲜艳色；
 * 部分系统应用使用固定底色，保证观感统一。
 */
public final class IconStyle {

    private IconStyle() { }

    public static final int CARD_BORDER = 0xFF33879F;   // #33879F
    public static final int CARD_TEXT = 0xFFFFFFFF;
    public static final int CARD_DARK_TEXT = 0xFF9FC2CB;

    /** 把应用图标绘制成正方形位图（保留自适应图标的遮罩形状）。 */
    public static Bitmap renderIcon(Drawable d, int size) {
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        if (d != null) {
            try {
                d.setBounds(0, 0, size, size);
                d.draw(c);
            } catch (Exception ignored) { }
        }
        return bmp;
    }

    /** 卡片底色：自适应图标取背景色；否则从图标像素里提取最显眼的鲜艳色。 */
    public static int tileColor(Drawable icon, Bitmap iconBmp, String label, String pkg) {
        int override = overrideColor(pkg);
        if (override != 0) return override;
        if (icon instanceof AdaptiveIconDrawable) {
            Drawable bg = ((AdaptiveIconDrawable) icon).getBackground();
            if (bg instanceof ColorDrawable) {
                int c = ((ColorDrawable) bg).getColor();
                if (isGoodTileColor(c)) return c;
            }
        }
        int dom = dominantColor(iconBmp);
        if (dom != 0) return dom;

        // 兜底：按包名生成一个稳定的饱和色
        float hue = Math.abs((String.valueOf(pkg) + String.valueOf(label)).hashCode() * 37) % 360;
        return Color.HSVToColor(new float[]{hue, 0.70f, 0.90f});
    }

    /** 名称条底色 = 卡片底色 x 0.35。 */
    public static int stripColor(int tileColor) {
        return Color.rgb(
                (int) (Color.red(tileColor) * 0.35f),
                (int) (Color.green(tileColor) * 0.35f),
                (int) (Color.blue(tileColor) * 0.35f));
    }

    /** 与参考桌面（口袋掌游）一致的卡片底色，保证系统应用等观感统一。 */
    private static int overrideColor(String pkg) {
        switch (String.valueOf(pkg)) {
            case "com.android.settings":          return 0xFFF80000;
            case "com.android.deskclock":         return 0xFF0000F8;
            case "com.android.gallery3d":         return 0xFF00F8F8;
            case "com.android.music":             return 0xFFF89800;
            case "com.android.soundrecorder":     return 0xFFF82020;
            case "com.android.calendar":          return 0xFFF81040;
            case "com.android.documentsui":       return 0xFF4080E8;
            case "com.CYT.duobrowser":            return 0xFF8068C0;
            case "com.netease.cloudmusic.iot":    return 0xFFF81008;
            case "io.github.azaharplus.android":  return 0xFFA01818;
            case "jianghu.duo":                   return 0xFFD01018;
            case "com.sdlpal.sdlpal":             return 0xFFD06050;
            case "com.youdian.youdian_app":       return 0xFFE84030;
            case "com.duo.gestures":              return 0xFF2858E0;
            default:                              return 0;
        }
    }

    private static boolean isGoodTileColor(int c) {
        if (Color.alpha(c) < 200) return false;
        float[] hsv = new float[3];
        Color.colorToHSV(c, hsv);
        if (hsv[2] < 0.28f) return false;
        if (hsv[1] < 0.16f) return false;
        if (hsv[2] > 0.94f && hsv[1] < 0.20f) return false; // 近白
        return true;
    }

    private static int dominantColor(Bitmap bmp) {
        if (bmp == null) return 0;
        final int w = bmp.getWidth();
        final int h = bmp.getHeight();
        int[] buckets = new int[4096];
        long[] sr = new long[4096];
        long[] sg = new long[4096];
        long[] sb = new long[4096];

        for (int y = 0; y < h; y += 2) {
            for (int x = 0; x < w; x += 2) {
                int c = bmp.getPixel(x, y);
                if (Color.alpha(c) < 200) continue;
                float[] hsv = new float[3];
                Color.colorToHSV(c, hsv);
                if (hsv[2] < 0.28f || hsv[1] < 0.22f) continue; // 排除暗色 / 白灰
                int r = Color.red(c);
                int g = Color.green(c);
                int b = Color.blue(c);
                int idx = ((r >> 4) << 8) | ((g >> 4) << 4) | (b >> 4);
                buckets[idx]++;
                sr[idx] += r;
                sg[idx] += g;
                sb[idx] += b;
            }
        }

        int best = -1;
        int bestCount = 0;
        for (int i = 0; i < 4096; i++) {
            if (buckets[i] > bestCount) {
                bestCount = buckets[i];
                best = i;
            }
        }
        if (best < 0 || bestCount < 4) return 0;

        int r = (int) (sr[best] / bestCount);
        int g = (int) (sg[best] / bestCount);
        int b = (int) (sb[best] / bestCount);
        int color = Color.rgb(r, g, b);

        // 提一点饱和度和亮度，让卡片底色更接近参考图里的鲜亮感
        float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        hsv[1] = Math.min(1f, hsv[1] * 1.20f + 0.05f);
        hsv[2] = Math.min(1f, hsv[2] * 1.10f);
        if (hsv[2] < 0.78f) hsv[2] = 0.78f;
        return Color.HSVToColor(hsv);
    }

    /** 超宽文字截断并加省略号。 */
    public static String fitText(String text, float maxW, android.graphics.Paint p) {
        if (text == null) return "";
        if (p.measureText(text) <= maxW) return text;
        String ell = "...";
        String t = text;
        while (t.length() > 1 && p.measureText(t + ell) > maxW) {
            t = t.substring(0, t.length() - 1);
        }
        return t + ell;
    }
}
