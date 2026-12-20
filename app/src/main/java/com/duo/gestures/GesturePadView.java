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
 * Recognises: swipe up (release) and swipe up + hold (finger stays still after crossing the threshold).
 * While dragging it reports progress / threshold crossings to the service for haptic feedback.
 */
public class GesturePadView extends View {
    public interface Callback {
        /** Finger started moving inside the strip (first move after DOWN). */
        void onDragStart();
        /** Drag update: progress 0..1 (1 = action threshold reached), finger position in view coords. */
        void onDragMove(float progress, float x, float y, boolean crossed);
        /** Hold timer progress 0..1 while the finger stays still past the threshold. */
        void onHoldProgress(float holdProgress);
        /** Hold completed while the finger is still down. */
        void onHoldFire();
        /** Finger lifted (or cancelled). holdFired means onHoldFire already ran for this gesture. */
        void onDragEnd(boolean crossed, boolean holdFired);
        void onDragCancel();
        /**
         * Plain tap (down + up, no drag): the strip never consumes it visually, so the service
         * replays it to whatever app sits underneath at the same spot.
         */
        void onTap(float x, float y);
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
    private final float moveSlop;
    private final float holdSlop;
    /** Movement allowed for a release to still count as a tap on the app below. */
    private final float tapSlop;

    private float downX;
    private float downY;
    private long downTime;
    private int activePointerId = -1;
    private boolean dragActive;
    private boolean crossed;
    private boolean holdFired;
    private float progress;
    private float threshold;
    private float holdStart;
    private float holdProgress;
    private float anchorY;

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

    public GesturePadView(Context c, boolean showPill, int holdDelayMs, Callback cb) {
        super(c);
        this.callback = cb;
        this.showPill = showPill;
        this.holdDelayMs = Math.max(120, holdDelayMs);
        this.pillW = Util.dp(c, 120);
        this.pillH = Math.max(Util.dp(c, 5), 5f);
        this.pillBottom = Util.dp(c, 8);
        this.moveSlop = Util.dp(c, 3);
        this.holdSlop = Util.dp(c, 8);
        this.tapSlop = Util.dp(c, 12);
        pillFill.setColor(0xE6FFFFFF);
        pillStroke.setStyle(Paint.Style.STROKE);
        pillStroke.setStrokeWidth(Math.max(1f, Util.dp(c, 1) * 0.8f));
        pillStroke.setColor(0x590F172A);
        setClickable(true);
        // Same as TopPullView: strip the default translucent dark backdrop so the bottom gesture
        // sensor doesn't show up as a faint grey bar along the very bottom edge.
        setBackgroundColor(android.graphics.Color.TRANSPARENT);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        threshold = Math.max(Util.dp(getContext(), 32), h * 0.85f);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (!showPill) return;
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;
        float cx = w / 2f;
        // On the lower screen the window is only ~6dp tall (a thin bottom-edge band). A pill
        // can't fit inside it — skip the static pill and rely on the drag "tail" for feedback.
        boolean thinWindow = h < pillBottom + pillH + 4;
        float cy = h - pillBottom - pillH / 2f;

        // While dragging, grow a vertical progress "tail" from the bottom edge upward so the
        // user can see the gesture being recognised. The tail grows with progress regardless of
        // whether we can also draw a static pill.
        if (dragActive && progress > 0.01f) {
            float tailH = progress * h * 6f;
            if (tailH > 1f) {
                RectF tail = new RectF(
                        cx - pillW * 0.18f, h - tailH,
                        cx + pillW * 0.18f, h);
                Paint tailPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                tailPaint.setColor(crossed ? 0xFF2AA79B : 0x66FFFFFF);
                tailPaint.setAlpha((int) (200 * progress));
                canvas.drawRoundRect(tail, pillW * 0.18f, pillW * 0.18f, tailPaint);
            }
        }

        if (thinWindow) return;

        pillRect.set(cx - pillW / 2f, cy - pillH / 2f, cx + pillW / 2f, cy + pillH / 2f);
        // Crossed state: pill turns teal so the user knows releasing will fire the action.
        if (crossed) {
            pillFill.setColor(0xFF2AA79B);
            pillFill.setAlpha(230);
        } else {
            pillFill.setColor(0xFFFFFFFF);
            float base = dragActive ? 0.62f : 0.72f;
            pillFill.setAlpha((int) (255 * (base + 0.28f * progress)));
        }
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
                activePointerId = e.getPointerId(0);
                dragActive = false;
                crossed = false;
                holdFired = false;
                progress = 0f;
                holdProgress = 0f;
                anchorY = downY;
                if (threshold <= 0) {
                    threshold = Math.max(Util.dp(getContext(), 24), getHeight() * 0.85f);
                }
                invalidate();
                return true;

            case MotionEvent.ACTION_MOVE: {
                int idx = e.findPointerIndex(activePointerId);
                if (idx < 0) idx = 0;
                float x = e.getX(idx);
                float y = e.getY(idx);
                float dy = downY - y;
                float dx = Math.abs(x - downX);

                if (!dragActive) {
                    if (Math.abs(dy) < moveSlop && dx < moveSlop) return true;
                    dragActive = true;
                    if (callback != null) callback.onDragStart();
                }

                boolean wasCrossed = crossed;
                if (!crossed) {
                    crossed = dy >= threshold && dy > dx * 0.7f;
                } else {
                    crossed = dy >= threshold * 0.62f && dy > dx * 0.7f;
                }
                progress = Math.min(1f, Math.max(0f, dy / Math.max(1f, threshold)));

                if (crossed && !wasCrossed) {
                    holdStart = SystemClock.uptimeMillis();
                    holdProgress = 0f;
                    anchorY = y;
                    removeCallbacks(holdTicker);
                    postOnAnimation(holdTicker);
                } else if (!crossed && wasCrossed) {
                    removeCallbacks(holdTicker);
                    holdProgress = 0f;
                } else if (crossed && !holdFired) {
                    // Finger kept moving after crossing the threshold: restart the stillness timer.
                    if (Math.abs(y - anchorY) >= holdSlop) {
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
                int upIdx = e.findPointerIndex(activePointerId);
                if (upIdx < 0) upIdx = 0;
                if (!dragActive) {
                    // A tap on the strip is not a gesture: hand it over so the app below keeps
                    // receiving taps along the very bottom edge of the screen.
                    if (callback != null) callback.onTap(e.getX(upIdx), e.getY(upIdx));
                    reset();
                    return true;
                }
                int idx = upIdx;
                float x = e.getX(idx);
                float y = e.getY(idx);
                float dy = downY - y;
                float dx = Math.abs(x - downX);
                boolean up = dy >= threshold && dy > dx * 0.7f;
                boolean fired = holdFired;
                dragActive = false;
                // A finger that barely moved and did not reach the threshold is still a tap on
                // whatever sits under the strip, so hand it back instead of swallowing it.
                boolean tapLike = !up && !fired
                        && Math.max(Math.abs(dy), dx) <= tapSlop
                        && (SystemClock.uptimeMillis() - downTime) <= 450;
                if (tapLike) {
                    if (callback != null) callback.onTap(x, y);
                    reset();
                    return true;
                }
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
