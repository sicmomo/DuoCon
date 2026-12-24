package com.duo.gestures;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

/**
 * The console's three peer tabs ("后台应用" | "所有应用" | "文档浏览") drawn by hand
 * so the teal selection pill can behave like a sticky drop: it travels between the tabs with the
 * page position and, while in transit, stretches into a thin-waisted bridge that visually glues
 * the tabs together before pinching off over the destination tab.
 *
 * The indicator position is driven from outside through {@link #setProgress(float)} (0..2) so a
 * finger drag on the pages and a tab-switch animation both keep the pill glued to the content.
 */
public class StickyTabsView extends View {

    public interface OnTabClick {
        void onTabClick(int index);
    }

    private static final int TEXT_DARK = 0xFF2A3138;
    private static final int TEXT_LIGHT = 0xFFFFFFFF;
    private static final int SURFACE_IDLE = 0xFFEDF0F2;
    private static final int ACCENT = 0xFF2AA79B;
    private static final int TEXT_DARK_DARK = 0xFFE8EBEE;
    private static final int SURFACE_IDLE_DARK = 0xFF262B30;

    /** Idle pill / label colours, swapped when the console runs the dark palette. */
    private int textIdle = TEXT_DARK;
    private int surfaceIdle = SURFACE_IDLE;

    private final String[] labels = {"后台应用", "所有应用", "文档浏览"};
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path indPath = new Path();
    private final RectF arcRect = new RectF();
    private final RectF indRect = new RectF();
    private final RectF[] tabRects = {new RectF(), new RectF(), new RectF()};
    private final float[] tabWidths = new float[3];
    private final float padH, gap, stretchPx, textSizePx;
    private final int heightPx;
    private final int touchSlop;

    /** 0 = 后台应用, 1 = 所有应用, 2 = 文档浏览; values in between = mid transition. */
    private float progress = 0f;
    private OnTabClick clickListener;
    private int downTab = -1;
    private float downX, downY;

    public StickyTabsView(Context c) {
        super(c);
        float d = c.getResources().getDisplayMetrics().density;
        heightPx = Math.round(30 * d);
        padH = 12 * d;
        gap = 6 * d;
        stretchPx = 18 * d;
        textSizePx = 12.5f * c.getResources().getDisplayMetrics().scaledDensity;
        textPaint.setTextSize(textSizePx);
        textPaint.setFakeBoldText(true);
        pillPaint.setStyle(Paint.Style.FILL);
        touchSlop = ViewConfiguration.get(c).getScaledTouchSlop();
        setClickable(true);
    }

    public void setOnTabClickListener(OnTabClick l) {
        clickListener = l;
    }

    /** Console palette: dark idle pills with light labels. */
    public void setDark(boolean dark) {
        textIdle = dark ? TEXT_DARK_DARK : TEXT_DARK;
        surfaceIdle = dark ? SURFACE_IDLE_DARK : SURFACE_IDLE;
        invalidate();
    }

    /** Indicator position 0..2 (values outside are clamped). */
    public void setProgress(float p) {
        p = Math.max(0f, Math.min(labels.length - 1, p));
        if (Math.abs(p - progress) < 0.0004f) return;
        progress = p;
        invalidate();
    }

    public float getProgress() {
        return progress;
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        textPaint.setFakeBoldText(true);
        float total = 0f;
        for (int i = 0; i < labels.length; i++) {
            tabWidths[i] = textPaint.measureText(labels[i]) + 2f * padH;
            total += tabWidths[i];
            if (i > 0) total += gap;
        }
        int w = Math.round(total + 0.5f);
        setMeasuredDimension(resolveSize(w, widthSpec), resolveSize(heightPx, heightSpec));
        layoutTabRects();
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        layoutTabRects();
    }

    private void layoutTabRects() {
        float w = getMeasuredWidth();
        float h = heightPx;
        // Recompute the widths from the current paint so the rects are right after onMeasure.
        textPaint.setFakeBoldText(true);
        for (int i = 0; i < labels.length; i++) {
            tabWidths[i] = textPaint.measureText(labels[i]) + 2f * padH;
        }
        float total = 0f;
        for (int i = 0; i < labels.length; i++) {
            total += tabWidths[i];
            if (i > 0) total += gap;
        }
        float x = Math.max(0f, (w - total) * 0.5f);
        for (int i = 0; i < labels.length; i++) {
            tabRects[i].set(x, 0f, x + tabWidths[i], h);
            x += tabWidths[i] + gap;
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        final float h = getHeight();
        final float w = getWidth();
        if (w <= 0 || h <= 0) return;
        final float r = h * 0.5f;

        // Inactive base pills.
        pillPaint.setColor(surfaceIdle);
        for (int i = 0; i < tabRects.length; i++) {
            canvas.drawRoundRect(tabRects[i], r, r, pillPaint);
        }

        // Sticky indicator geometry: travel between the two tab centres that bracket the current
        // progress, widening into a bridge mid-switch.
        final int last = tabRects.length - 1;
        final float p = Math.max(0f, Math.min((float) last, progress));
        final int from = Math.min(last - 1, (int) Math.floor(p));
        final float t = Math.max(0f, Math.min(1f, p - from));
        final float neck = (float) Math.sin(Math.PI * t);       // 0 at both ends, 1 mid-switch
        final float cA = tabRects[from].centerX();
        final float cB = tabRects[from + 1].centerX();
        float cx = cA + (cB - cA) * t;
        float baseW = tabRects[from].width()
                + (tabRects[from + 1].width() - tabRects[from].width()) * t;
        float iw = Math.min(w, baseW + stretchPx * neck);
        float left = cx - iw * 0.5f;
        float right = cx + iw * 0.5f;
        if (left < 0f) { right -= left; left = 0f; }
        if (right > w) { left -= (right - w); right = w; }
        if (left < 0f) left = 0f;
        indRect.set(left, 0f, right, h);

        buildIndicatorPath(left, right, 0f, h, neck);
        pillPaint.setColor(ACCENT);
        canvas.drawPath(indPath, pillPaint);

        // Labels: a tab's text turns white (and bold) as the teal pill covers it.
        final float cy = h * 0.5f;
        for (int i = 0; i < tabRects.length; i++) {
            RectF tr = tabRects[i];
            float overlap = Math.max(0f, Math.min(right, tr.right) - Math.max(left, tr.left));
            float frac = tr.width() > 0 ? overlap / tr.width() : 0f;
            float light = Math.max(0f, Math.min(1f, (frac - 0.34f) / 0.42f));
            textPaint.setColor(blend(textIdle, TEXT_LIGHT, light));
            textPaint.setFakeBoldText(light > 0.5f);
            float tw = textPaint.measureText(labels[i]);
            float baseline = cy - (textPaint.descent() + textPaint.ascent()) * 0.5f;
            canvas.drawText(labels[i], tr.centerX() - tw * 0.5f, baseline, textPaint);
        }
    }

    /**
     * Capsule with a concave waist: two semicircular caps joined by cubic edges that sag inward
     * by {@code dip}. neck = 0 gives a plain rounded pill; neck near 1 gives the thin "gooey"
     * bridge between the tabs.
     */
    private void buildIndicatorPath(float left, float right, float top, float bottom, float neck) {
        indPath.reset();
        float h = bottom - top;
        float r = h * 0.5f;
        if (right - left < 2f * r) r = Math.max(0.5f, (right - left) * 0.5f);
        final float x1 = left + r;        // left cap centre x
        final float x2 = right - r;       // right cap centre x
        final float dip = r * 0.46f * neck;
        final float k = (x2 - x1) * 0.34f;

        indPath.moveTo(x1, top);
        indPath.cubicTo(x1 + k, top + dip * 1.35f, x2 - k, top + dip * 1.35f, x2, top);
        arcRect.set(right - 2f * r, top, right, bottom);
        indPath.arcTo(arcRect, -90f, 180f, false);
        indPath.cubicTo(x2 - k, bottom - dip * 1.35f, x1 + k, bottom - dip * 1.35f, x1, bottom);
        arcRect.set(left, top, left + 2f * r, bottom);
        indPath.arcTo(arcRect, 90f, 180f, false);
        indPath.close();
    }

    private static int blend(int from, int to, float f) {
        f = Math.max(0f, Math.min(1f, f));
        int a = (int) (Color.alpha(from) + (Color.alpha(to) - Color.alpha(from)) * f);
        int r = (int) (Color.red(from) + (Color.red(to) - Color.red(from)) * f);
        int g = (int) (Color.green(from) + (Color.green(to) - Color.green(from)) * f);
        int b = (int) (Color.blue(from) + (Color.blue(to) - Color.blue(from)) * f);
        return Color.argb(a, r, g, b);
    }

    private int hitTab(float x, float y) {
        if (y < 0 || y > getHeight()) return -1;
        for (int i = 0; i < tabRects.length; i++) {
            if (tabRects[i].contains(x, y)) return i;
        }
        return -1;
    }

    @Override public boolean onTouchEvent(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downTab = hitTab(ev.getX(), ev.getY());
                downX = ev.getX();
                downY = ev.getY();
                return downTab >= 0;
            case MotionEvent.ACTION_UP: {
                int tab = downTab;
                downTab = -1;
                if (tab >= 0 && hitTab(ev.getX(), ev.getY()) == tab
                        && Math.abs(ev.getX() - downX) <= touchSlop * 1.5f
                        && Math.abs(ev.getY() - downY) <= touchSlop * 1.5f) {
                    playSoundEffect(android.view.SoundEffectConstants.CLICK);
                    if (clickListener != null) clickListener.onTabClick(tab);
                }
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                downTab = -1;
                return true;
            default:
                return downTab >= 0;
        }
    }

    @Override public boolean performClick() {
        return super.performClick();
    }
}