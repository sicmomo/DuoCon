package com.duo.gestures;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

/**
 * Bottom gesture strip rendered as an accessibility overlay on the lower display.
 * Recognises: swipe up (release) and swipe up + hold.
 */
public class GesturePadView extends View {
    public interface Callback {
        void onSwipeUp();
        void onSwipeUpHold();
    }

    private final Callback callback;
    private final boolean showPill;
    private final long holdDelayMs;

    private final Paint pillFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF pillRect = new RectF();
    private final float pillW;
    private final float pillH;
    private final float pillBottom;

    private float downX;
    private float downY;
    private long downTime;
    private boolean crossed;
    private boolean holdFired;
    private float progress;
    private float threshold;

    public GesturePadView(Context c, boolean showPill, int holdDelayMs, Callback cb) {
        super(c);
        this.callback = cb;
        this.showPill = showPill;
        this.holdDelayMs = holdDelayMs;
        this.pillW = Util.dp(c, 108);
        this.pillH = Math.max(Util.dp(c, 4), 4f);
        this.pillBottom = Util.dp(c, 7);
        pillFill.setColor(0xE6FFFFFF);
        pillStroke.setStyle(Paint.Style.STROKE);
        pillStroke.setStrokeWidth(Math.max(1f, Util.dp(c, 1) * 0.8f));
        pillStroke.setColor(0x590F172A);
        setClickable(true);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        threshold = Math.max(Util.dp(getContext(), 22), h * 0.9f);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (!showPill) return;
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;
        float cx = w / 2f;
        float cy = h - pillBottom - pillH / 2f;
        pillRect.set(cx - pillW / 2f, cy - pillH / 2f, cx + pillW / 2f, cy + pillH / 2f);
        pillFill.setAlpha((int) (255 * (0.72f + 0.28f * progress)));
        float r = pillH / 2f;
        canvas.drawRoundRect(pillRect, r, r, pillFill);
        canvas.drawRoundRect(pillRect, r, r, pillStroke);
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX();
                downY = e.getY();
                downTime = SystemClock.uptimeMillis();
                crossed = false;
                holdFired = false;
                progress = 0f;
                if (threshold <= 0) {
                    threshold = Math.max(Util.dp(getContext(), 22), getHeight() * 0.9f);
                }
                invalidate();
                return true;

            case MotionEvent.ACTION_MOVE: {
                float dy = downY - e.getY();
                float dx = Math.abs(e.getX() - downX);
                if (!crossed && dy >= threshold && dy > dx * 0.7f) {
                    crossed = true;
                }
                if (crossed) {
                    progress = Math.min(1f, Math.max(0f, dy / (threshold * 1.4f)));
                    if (!holdFired && SystemClock.uptimeMillis() - downTime >= holdDelayMs) {
                        holdFired = true;
                        if (callback != null) callback.onSwipeUpHold();
                    }
                    invalidate();
                }
                return true;
            }

            case MotionEvent.ACTION_UP: {
                float dy = downY - e.getY();
                float dx = Math.abs(e.getX() - downX);
                boolean up = dy >= threshold && dy > dx * 0.7f;
                if (!holdFired && up) {
                    if (SystemClock.uptimeMillis() - downTime >= holdDelayMs) {
                        holdFired = true;
                        if (callback != null) callback.onSwipeUpHold();
                    } else {
                        if (callback != null) callback.onSwipeUp();
                    }
                }
                reset();
                return true;
            }

            case MotionEvent.ACTION_CANCEL:
                reset();
                return true;

            default:
                return super.onTouchEvent(e);
        }
    }

    private void reset() {
        crossed = false;
        holdFired = false;
        progress = 0f;
        invalidate();
    }
}
