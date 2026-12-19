package com.duo.gestures;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import java.util.Collections;

/**
 * Invisible overlay hot zone for one segment of the left / right edge of the lower display.
 * Recognises an inward swipe (release) and an inward swipe + hold (finger stays still past the
 * threshold), reporting progress with the same callback contract as {@link GesturePadView}.
 *
 * Zones are strips hugging the left or right edge: the middle edge (left / right) and the upper /
 * lower parts of each edge near the right-angle corners (TL / BL / TR / BR).
 */
public class EdgeGestureView extends View {
    private final int zone;
    private final GesturePadView.Callback callback;
    private final boolean showPill;
    private final long holdDelayMs;

    private final Paint pillFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF pillRect = new RectF();
    private final float moveSlop;
    private final float holdSlop;

    private float downX;
    private float downY;
    private float anchorX;
    private float anchorY;
    private int activePointerId = -1;
    private boolean dragActive;
    private boolean crossed;
    private boolean holdFired;
    private float progress;
    private float threshold;
    private float holdStart;
    private float holdProgress;

    private final Runnable holdTicker = new Runnable() {
        @Override public void run() {
            if (!dragActive || !crossed || holdFired) return;
            long now = SystemClock.uptimeMillis();
            holdProgress = Math.min(1f, Math.max(0f, (now - holdStart) / (float) holdDelayMs));
            if (callback != null) callback.onHoldProgress(holdProgress);
            if (holdProgress >= 1f) {
                holdFired = true;
                if (callback != null) callback.onHoldFire();
                return;
            }
            postOnAnimation(this);
        }
    };

    public EdgeGestureView(Context c, int zone, boolean showPill, int holdDelayMs,
                           GesturePadView.Callback cb) {
        super(c);
        this.zone = zone;
        this.callback = cb;
        this.showPill = showPill;
        this.holdDelayMs = Math.max(120, holdDelayMs);
        this.moveSlop = Util.dp(c, 3);
        this.holdSlop = Util.dp(c, 8);
        pillFill.setColor(0xE6FFFFFF);
        pillStroke.setStyle(Paint.Style.STROKE);
        pillStroke.setStrokeWidth(Math.max(1f, Util.dp(c, 1) * 0.8f));
        pillStroke.setColor(0x590F172A);
        setClickable(true);
    }

    /** Left-side zones (left edge, top-left, bottom-left) swipe right; right-side zones swipe left. */
    private boolean isLeftSide() {
        return zone == Prefs.ZONE_LEFT || zone == Prefs.ZONE_TL || zone == Prefs.ZONE_BL;
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        // Edge hot zones overlap the system's edge-back gesture area; ask the system to keep
        // sending those touches to this overlay instead of treating them as a system gesture.
        try {
            int w = getWidth();
            int h = getHeight();
            if (w > 0 && h > 0) {
                setSystemGestureExclusionRects(Collections.singletonList(new Rect(0, 0, w, h)));
            }
        } catch (Throwable ignored) { }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        computeThreshold(w);
    }

    private void computeThreshold(int width) {
        threshold = Math.max(Util.dp(getContext(), 30), width * 1.8f);
    }

    /** Inward travel (px) for the current pointer position. */
    private float inward(float x) {
        float dx = x - downX;
        return isLeftSide() ? dx : -dx;
    }

    private boolean reached(float in, float perp, float factor) {
        if (in < threshold * factor) return false;
        return in > Math.abs(perp) * 0.7f;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (!showPill) return;
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;
        int alpha = (int) (255 * (0.62f + 0.30f * progress));
        float pw = Math.max(Util.dp(getContext(), 4), 4f);
        float ph = Math.min(Util.dp(getContext(), 56), h * 0.32f);
        float cx = isLeftSide() ? Util.dp(getContext(), 7) : w - Util.dp(getContext(), 7);
        float cy = h / 2f;
        pillRect.set(cx - pw / 2f, cy - ph / 2f, cx + pw / 2f, cy + ph / 2f);
        pillFill.setAlpha(alpha);
        float rr = pw / 2f;
        canvas.drawRoundRect(pillRect, rr, rr, pillFill);
        canvas.drawRoundRect(pillRect, rr, rr, pillStroke);
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX();
                downY = e.getY();
                anchorX = downX;
                anchorY = downY;
                activePointerId = e.getPointerId(0);
                dragActive = false;
                crossed = false;
                holdFired = false;
                progress = 0f;
                holdProgress = 0f;
                if (threshold <= 0) computeThreshold(getWidth());
                invalidate();
                return true;

            case MotionEvent.ACTION_MOVE: {
                int idx = e.findPointerIndex(activePointerId);
                if (idx < 0) idx = 0;
                float x = e.getX(idx);
                float y = e.getY(idx);
                float in = inward(x);
                float perp = y - downY;

                if (!dragActive) {
                    if (Math.abs(x - downX) < moveSlop && Math.abs(y - downY) < moveSlop) return true;
                    dragActive = true;
                    if (callback != null) callback.onDragStart();
                }

                boolean wasCrossed = crossed;
                crossed = reached(in, perp, wasCrossed ? 0.62f : 1f);
                progress = Math.min(1f, Math.max(0f, in / Math.max(1f, threshold)));

                if (crossed && !wasCrossed) {
                    holdStart = SystemClock.uptimeMillis();
                    holdProgress = 0f;
                    anchorX = x;
                    anchorY = y;
                    removeCallbacks(holdTicker);
                    postOnAnimation(holdTicker);
                } else if (!crossed && wasCrossed) {
                    removeCallbacks(holdTicker);
                    holdProgress = 0f;
                } else if (crossed && !holdFired) {
                    // Finger kept moving after crossing the threshold: restart the stillness timer.
                    if (Math.abs(x - anchorX) >= holdSlop || Math.abs(y - anchorY) >= holdSlop) {
                        anchorX = x;
                        anchorY = y;
                        holdStart = SystemClock.uptimeMillis();
                        holdProgress = 0f;
                    }
                }

                if (callback != null) callback.onDragMove(progress, x, y, crossed);
                invalidate();
                return true;
            }

            case MotionEvent.ACTION_UP: {
                removeCallbacks(holdTicker);
                if (!dragActive) {
                    reset();
                    return true;
                }
                int idx = e.findPointerIndex(activePointerId);
                if (idx < 0) idx = 0;
                float x = e.getX(idx);
                float y = e.getY(idx);
                boolean up = reached(inward(x), y - downY, 1f);
                boolean fired = holdFired;
                dragActive = false;
                if (callback != null) callback.onDragEnd(up, fired);
                reset();
                return true;
            }

            case MotionEvent.ACTION_CANCEL: {
                removeCallbacks(holdTicker);
                boolean wasActive = dragActive;
                dragActive = false;
                if (wasActive && callback != null) callback.onDragCancel();
                reset();
                return true;
            }

            default:
                return super.onTouchEvent(e);
        }
    }

    private void reset() {
        removeCallbacks(holdTicker);
        dragActive = false;
        crossed = false;
        holdFired = false;
        progress = 0f;
        holdProgress = 0f;
        activePointerId = -1;
        invalidate();
    }
}
