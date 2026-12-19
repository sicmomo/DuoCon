package com.duo.gestures;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/**
 * 焦点角标：四段圆头圆弧组成的青绿角标，样式参照「口袋掌游」桌面的选中框
 * （选中项四角各一段粗圆角标，浮在图标外侧、留一圈空隙，颜色 #42CFB0）。
 *
 * 只画角、不封闭四边，所以比整圈描边轻，也不会盖住图标内容。
 */
public class FocusBrackets extends Drawable {

    /** 与口袋掌游一致的青绿。 */
    public static final int COLOR = 0xFF42CFB0;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();
    private float progress = 1f;
    private float stroke = 7.5f;
    private float radius = 30f;
    private float inset = 1f;
    private int color = COLOR;

    public FocusBrackets() {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
    }

    public void setColor(int c) { color = c; invalidateSelf(); }

    /** 角标粗细（px）。 */
    public void setStroke(float px) { stroke = Math.max(1f, px); }

    /** 四角的圆弧半径（px）。 */
    public void setRadius(float px) { radius = Math.max(1f, px); }

    /** 角标距控件边缘的距离（px）。 */
    public void setInset(float px) { inset = Math.max(0f, px); }

    public void setProgress(float v) {
        float nv = Math.max(0f, Math.min(1f, v));
        if (nv == progress) return;
        progress = nv;
        invalidateSelf();
    }

    @Override public void draw(Canvas c) {
        if (progress <= 0.01f) return;
        Rect b = getBounds();
        float w = b.width();
        float h = b.height();
        if (w <= 0 || h <= 0) return;
        float r = Math.min(radius, Math.min(w, h) * 0.45f);
        float i = inset + stroke * 0.5f;

        p.setStrokeWidth(stroke);
        p.setColor(color);
        p.setAlpha(Math.round(255 * progress));

        float l = b.left + i + r;
        float t = b.top + i + r;
        float rr = b.right - i - r;
        float bb = b.bottom - i - r;

        // 左上 180°→270°
        oval.set(l - r, t - r, l + r, t + r);
        c.drawArc(oval, 180f, 90f, false, p);
        // 右上 270°→360°
        oval.set(rr - r, t - r, rr + r, t + r);
        c.drawArc(oval, 270f, 90f, false, p);
        // 右下 0°→90°
        oval.set(rr - r, bb - r, rr + r, bb + r);
        c.drawArc(oval, 0f, 90f, false, p);
        // 左下 90°→180°
        oval.set(l - r, bb - r, l + r, bb + r);
        c.drawArc(oval, 90f, 90f, false, p);
    }

    @Override public void setAlpha(int a) { p.setAlpha(a); invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter cf) { p.setColorFilter(cf); invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
