package com.duo.gestures;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/**
 * 焦点描边：贴着卡片内缘的一圈细圆环（简洁版，取代原来的四角 L 形角标）。
 *
 * 两种样式：
 *   STYLE_ACCENT_WITH_SEP —— 外圈一条白色隔线 + 内圈一条青绿细环（默认，和桌面主题的青绿强调色一致）；
 *   STYLE_WHITE          —— 只有一圈白色细环（更中性）。
 *
 * 描边宽度、圆角由调用方按卡片尺寸换算传入，progress 控制淡入淡出（0..1）。
 */
public class FocusRing extends Drawable {

    public static final int STYLE_ACCENT_WITH_SEP = 1;
    public static final int STYLE_WHITE = 2;

    /** 全局样式，改这一处就能整体切换焦点样式。 */
    public static int STYLE = STYLE_ACCENT_WITH_SEP;

    /** 与分类胶囊、桌面四角选中框同色系的青绿。 */
    public static final int ACCENT = 0xFF149086;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private int accent = ACCENT;
    private float stroke = 4f;
    private float radius = 0f;
    private float progress = 1f;

    public FocusRing() {
        p.setStyle(Paint.Style.STROKE);
    }

    public void setAccent(int color) { this.accent = color; invalidateSelf(); }

    /** 主描边宽度（px）。 */
    public void setStroke(float px) { this.stroke = Math.max(1f, px); }

    /** 圆角半径（px）；<=0 时按控件尺寸自动取。 */
    public void setRadius(float r) { this.radius = r; }

    public void setProgress(float v) {
        float nv = Math.max(0f, Math.min(1f, v));
        if (nv == progress) return;
        progress = nv;
        invalidateSelf();
    }

    @Override public void draw(Canvas c) {
        Rect b = getBounds();
        int w = b.width();
        int h = b.height();
        if (w <= 0 || h <= 0 || progress <= 0.01f) return;
        float rad = radius > 0f ? radius : Math.min(w, h) * 0.11f;
        int a = Math.round(255 * progress);

        if (STYLE == STYLE_WHITE) {
            // 一圈白色细环，距边缘留一点空隙
            float sw = stroke;
            float ins = sw * 0.75f;
            strokeRing(c, b, ins, rad, sw, Color.WHITE, Math.round(a * 0.95f));
            return;
        }

        // 外圈：白色隔线（把青绿环和卡片底色分开，任何底色上都清楚）
        float sepW = Math.max(1.5f, stroke * 0.55f);
        float sepIns = sepW * 0.5f + stroke * 0.30f;
        strokeRing(c, b, sepIns, rad, sepW, Color.WHITE, Math.round(a * 0.92f));

        // 内圈：青绿细环
        float accIns = sepIns + sepW * 0.5f + stroke * 0.62f;
        strokeRing(c, b, accIns, rad, stroke, accent, a);
    }

    private void strokeRing(Canvas c, Rect b, float inset, float rad, float w,
                            int color, int alpha) {
        p.setStrokeWidth(w);
        p.setColor(color);
        p.setAlpha(alpha);
        rect.set(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset);
        float r = Math.max(0f, rad - inset * 0.65f);
        c.drawRoundRect(rect, r, r, p);
    }

    @Override public void setAlpha(int a) { p.setAlpha(a); invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter cf) { p.setColorFilter(cf); invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
