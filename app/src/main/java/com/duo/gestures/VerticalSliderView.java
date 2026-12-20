package com.duo.gestures;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

/** Large touch-friendly vertical slider used by the second pull-down quick controls. */
public class VerticalSliderView extends View {

    public interface Listener {
        /** fromUser = finger drag; done = finger released (final value). */
        void onValueChanged(int value, boolean fromUser, boolean done);
    }

    private final float density;
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private int max = 100;
    private int value = 75;
    private Listener listener;
    private boolean dragging = false;

    public VerticalSliderView(Context c) {
        super(c);
        density = c.getResources().getDisplayMetrics().density;
        trackPaint.setColor(0xFFE8ECEF);
        fillPaint.setColor(0xFF2AA79B);
        thumbPaint.setColor(0xFFFFFFFF);
        thumbStroke.setColor(0xFFD3DAE0);
        thumbStroke.setStyle(Paint.Style.STROKE);
        thumbStroke.setStrokeWidth(dp(1.2f));
        shadowPaint.setColor(0x1F000000);
        setClickable(true);
        setFocusable(true);
    }

    public void setListener(Listener l) {
        listener = l;
    }

    public void setMax(int max) {
        this.max = Math.max(1, max);
        value = clamp(value);
        invalidate();
    }

    public int getMax() {
        return max;
    }

    public void setValue(int v) {
        int nv = clamp(v);
        if (nv != value) {
            value = nv;
            invalidate();
        }
    }

    public int getValue() {
        return value;
    }

    private int clamp(int v) {
        return Math.max(0, Math.min(max, v));
    }

    private float dp(float v) {
        return v * density;
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = resolveSize((int) dp(90), widthMeasureSpec);
        int h = resolveSize((int) dp(260), heightMeasureSpec);
        setMeasuredDimension(w, h);
    }

    private float trackTop() {
        return dp(17f) + dp(6f);
    }

    private float trackBottom() {
        return Math.max(trackTop() + dp(1f), getHeight() - dp(17f) - dp(6f));
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float cx = getWidth() / 2f;
        float top = trackTop();
        float bottom = trackBottom();
        float halfTrack = dp(9f);
        float radius = halfTrack;

        rect.set(cx - halfTrack, top, cx + halfTrack, bottom);
        canvas.drawRoundRect(rect, radius, radius, trackPaint);

        float frac = value / (float) max;
        float cy = bottom - (bottom - top) * frac;
        if (bottom - cy > 0.5f) {
            rect.set(cx - halfTrack, cy, cx + halfTrack, bottom);
            float fillR = Math.min(radius, (bottom - cy) / 2f);
            canvas.drawRoundRect(rect, fillR, fillR, fillPaint);
        }

        float thumbR = dp(16f);
        canvas.drawCircle(cx, cy + dp(1.5f), thumbR + dp(1f), shadowPaint);
        canvas.drawCircle(cx, cy, thumbR, thumbPaint);
        canvas.drawCircle(cx, cy, thumbR, thumbStroke);
        // small teal centre dot for a clearer affordance
        canvas.drawCircle(cx, cy, dp(4f), fillPaint);
    }

    private int valueForY(float y) {
        float top = trackTop();
        float bottom = trackBottom();
        float t = (bottom - y) / (bottom - top);
        t = Math.max(0f, Math.min(1f, t));
        return Math.round(t * max);
    }

    private void updateFromTouch(float y, boolean done) {
        int nv = valueForY(y);
        boolean changed = nv != value;
        value = nv;
        invalidate();
        if (listener != null && (changed || done)) {
            listener.onValueChanged(value, true, done);
        }
    }

    @Override public boolean onTouchEvent(MotionEvent ev) {
        if (!isEnabled()) return false;
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                dragging = true;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                updateFromTouch(ev.getY(), false);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (dragging) updateFromTouch(ev.getY(), false);
                return true;
            case MotionEvent.ACTION_UP:
                if (dragging) {
                    dragging = false;
                    updateFromTouch(ev.getY(), true);
                    performClick();
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (dragging) {
                    dragging = false;
                    if (listener != null) listener.onValueChanged(value, true, true);
                }
                return true;
            default:
                return super.onTouchEvent(ev);
        }
    }

    @Override public boolean performClick() {
        super.performClick();
        return true;
    }
}